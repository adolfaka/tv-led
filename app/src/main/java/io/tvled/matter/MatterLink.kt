package io.tvled.matter

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import chip.devicecontroller.AttestationInfo
import chip.devicecontroller.ChipClusters
import chip.devicecontroller.ChipDeviceController
import chip.devicecontroller.CommissionParameters
import chip.devicecontroller.ControllerParams
import chip.devicecontroller.DeviceAttestationDelegate
import chip.devicecontroller.GetConnectedDeviceCallbackJni.GetConnectedDeviceCallback
import chip.devicecontroller.OpenCommissioningCallback
import chip.platform.AndroidBleManager
import chip.platform.AndroidChipPlatform
import chip.platform.AndroidNfcCommissioningManager
import chip.platform.ChipMdnsCallbackImpl
import chip.platform.DiagnosticDataProviderImpl
import chip.platform.NsdManagerServiceBrowser
import chip.platform.NsdManagerServiceResolver
import chip.platform.PreferencesConfigurationManager
import chip.platform.PreferencesKeyValueStoreManager
import io.tvled.data.MatterLight
import matter.onboardingpayload.OnboardingPayloadParser
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.Optional
import kotlin.random.Random

/**
 * Local control of lights over Matter, as one more admin of each light.
 *
 * TV LED keeps a fabric of its own (its root key stays in the app's private storage, never in backups). A light
 * joins it with a pairing code from a commissioning window that another admin opened (the Matter test app,
 * Google Home, Apple Home, …): on the LAN, no Bluetooth. Yandex can't open such windows, so a light only in Yandex
 * must first be commissioned elsewhere and then shared to Yandex and to TV LED.
 *
 * Only arm devices: the Matter SDK is a native library, built for armeabi-v7a (see tools/build_matter.sh).
 */
class MatterLink private constructor(context: Context) {
    private val app = context.applicationContext
    private val controller: ChipDeviceController
    /** One commissioning at a time: the controller has one completion listener. */
    private val pairing = Mutex()

    init {
        ChipDeviceController.loadJni()
        AndroidChipPlatform(
            AndroidBleManager(app),
            AndroidNfcCommissioningManager(),
            PreferencesKeyValueStoreManager(app),
            PreferencesConfigurationManager(app),
            NsdManagerServiceResolver(app, NsdManagerServiceResolver.NsdManagerResolverAvailState()),
            NsdManagerServiceBrowser(app),
            ChipMdnsCallbackImpl(),
            DiagnosticDataProviderImpl(app),
        )
        controller = ChipDeviceController(
            ControllerParams.newBuilder().setControllerVendorId(VENDOR_ID).build(),
        )
        // The test trust store doesn't know the vendors' certificates. The person typed the code of a window an
        // admin of the light opened, so the light is the one they mean: go on, and log what attestation said.
        controller.setDeviceAttestationDelegate(ATTESTATION_WAIT_S, object : DeviceAttestationDelegate {
            override fun onDeviceAttestationCompleted(devicePtr: Long, info: AttestationInfo?, errorCode: Long) {
                Log.i(TAG, "attestation: ${if (errorCode == 0L) "ok" else "error $errorCode, going on"}")
                // Not from this callback: the SDK holds its lock here (the Matter test app also goes on from the UI thread).
                Handler(Looper.getMainLooper()).post {
                    runCatching { controller.continueCommissioning(devicePtr, true) }
                        .onFailure { Log.w(TAG, "continue after attestation: ${it.message}") }
                }
            }
        })
    }

    /**
     * Joins the light behind [code] (11 or 21 digits, or an MT:… QR text) to TV LED's fabric and finds its color
     * endpoint. Throws [MatterException] with what went wrong.
     */
    suspend fun commission(code: String): MatterLight = pairing.withLock {
        val node = Random.nextLong(FIRST_NODE, LAST_NODE)
        val done = CompletableDeferred<Long>()
        // The TV's log may be closed to apps (Yandex's firmware): the steps go into the error message.
        val steps = java.util.concurrent.ConcurrentLinkedDeque<String>()
        fun step(s: String) { Log.i(TAG, s); steps.add(s); while (steps.size > 4) steps.pollFirst() }
        controller.setCompletionListener(object : CompletionAdapter() {
            override fun onPairingComplete(errorCode: Long) = step("pairing: $errorCode")
            override fun onCommissioningStageStart(nodeId: Long, stage: String?) = step("stage $stage")
            override fun onCommissioningStatusUpdate(nodeId: Long, stage: String?, errorCode: Long) {
                if (errorCode != 0L) step("stage $stage: error $errorCode")
            }
            override fun onReadCommissioningInfo(vendorId: Int, productId: Int, wifiEndpointId: Int, threadEndpointId: Int) =
                step("device %04x:%04x".format(vendorId, productId))
            override fun onCommissioningComplete(nodeId: Long, errorCode: Long) {
                Log.i(TAG, "commissioning of ${nodeId.toString(16)}: $errorCode")
                done.complete(errorCode)
            }
            override fun onError(error: Throwable) {
                Log.w(TAG, "commissioning error", error)
                done.completeExceptionally(MatterException("commissioning: ${error.message}", error))
            }
        })
        val payload = runCatching {
            val c = code.trim()
            if (c.startsWith("MT:")) OnboardingPayloadParser().parseQrCode(c) else OnboardingPayloadParser().parseManualPairingCode(c)
        }.getOrElse { throw MatterException("this isn't a Matter pairing code", it) }
        val short = if (payload.hasShortDiscriminator) payload.getShortDiscriminatorValue() else null
        val long = if (payload.hasShortDiscriminator) null else payload.getLongDiscriminatorValue()
        val target = findCommissionable(app, short, long, FIND_TIMEOUT_MS)
            ?: throw MatterException("no light is waiting for pairing: is the window still open?")
        step("found at ${target.host}:${target.port}")
        controller.pairDeviceWithAddress(
            node, target.host, target.port, target.discriminator, payload.setupPinCode, CommissionParameters.Builder().build(),
        )
        val error = try {
            withTimeout(COMMISSION_TIMEOUT_MS) { done.await() }
        } catch (e: TimeoutCancellationException) {
            controller.stopDevicePairing(node)
            throw MatterException("the light stopped answering (${steps.joinToString(" → ")})", e)
        }
        if (error != 0L) throw MatterException("commissioning failed: error $error (${steps.joinToString(" → ")})")
        val ptr = connect(node)
        val endpoint = colorEndpoint(ptr) ?: throw MatterException("the device has no color light")
        val features = read { cb -> ChipClusters.ColorControlCluster(ptr, endpoint).readFeatureMapAttribute(cb) }
        MatterLight(node, endpoint, hs = features and 1L != 0L).also { Log.i(TAG, "light: $it") }
    }

    /** Opens a 3-minute commissioning window on the light for another app (Yandex…); returns its manual code. */
    suspend fun share(light: MatterLight): String {
        val ptr = connect(light.node)
        val pin = Random.nextLong(10_000_001, 99_999_998)
        return suspendCancellableCoroutine { c ->
            controller.openPairingWindowWithPINCallback(
                ptr, SHARE_WINDOW_S, PBKDF_ITERATIONS, Random.nextInt(0, 4096), pin,
                object : OpenCommissioningCallback {
                    override fun onSuccess(deviceId: Long, manualPairingCode: String?, qrCode: String?) =
                        c.ok(manualPairingCode ?: "")
                    override fun onError(status: Int, deviceId: Long) =
                        c.fail(MatterException("the light refused to open a window: $status"))
                },
            )
        }
    }

    /** Removes TV LED from the light's admins. Best effort: the light may be gone already. */
    suspend fun forget(light: MatterLight) {
        runCatching {
            val ptr = connect(light.node)
            val creds = ChipClusters.OperationalCredentialsCluster(ptr, 0)
            val index: Int = withTimeout(COMMAND_TIMEOUT_MS) {
                suspendCancellableCoroutine { c ->
                    creds.readCurrentFabricIndexAttribute(object : ChipClusters.IntegerAttributeCallback {
                        override fun onSuccess(value: Int) = c.ok(value)
                        override fun onError(ex: Exception) = c.fail(MatterException(ex.message ?: "error", ex))
                    })
                }
            }
            withTimeout(COMMAND_TIMEOUT_MS) {
                suspendCancellableCoroutine { c ->
                    creds.removeFabric(object : ChipClusters.OperationalCredentialsCluster.NOCResponseCallback {
                        override fun onSuccess(statusCode: Int, fabricIndex: Optional<Int>, debugText: Optional<String>) = c.ok(Unit)
                        override fun onError(error: Exception) = c.fail(MatterException(error.message ?: "error", error))
                    }, index)
                }
            }
            Log.i(TAG, "left ${light.node.toString(16)}")
        }.onFailure { Log.w(TAG, "forget ${light.node.toString(16)}: ${it.message}") }
    }

    /**
     * Sets the light: off, or on with [hue] 0–360, [saturation] 0–100 and [brightness] 1–100, reaching it in
     * [transitionMs] (the light fades on its own).
     */
    suspend fun set(light: MatterLight, on: Boolean, hue: Int, saturation: Int, brightness: Int, transitionMs: Int) {
        val ptr = connect(light.node)
        val ep = light.endpoint
        val t = (transitionMs / 100).coerceIn(0, 100)
        if (!on) {
            call { cb -> ChipClusters.OnOffCluster(ptr, ep).off(cb) }
            return
        }
        val level = (brightness.coerceIn(1, 100) * 254 + 50) / 100
        call { cb -> ChipClusters.LevelControlCluster(ptr, ep).moveToLevelWithOnOff(cb, level.coerceIn(1, 254), t, 0, 0) }
        if (light.hs) {
            val h = (hue.mod(360) * 254 + 180) / 360
            val s = (saturation.coerceIn(0, 100) * 254 + 50) / 100
            call { cb -> ChipClusters.ColorControlCluster(ptr, ep).moveToHueAndSaturation(cb, h, s, t, 0, 0) }
        } else {
            val (x, y) = ColorXy.fromHs(hue, saturation)
            call { cb -> ChipClusters.ColorControlCluster(ptr, ep).moveToColor(cb, x, y, t, 0, 0) }
        }
    }

    /** A session with [node] (CASE, kept by the SDK between calls). */
    private suspend fun connect(node: Long): Long = withTimeout(CONNECT_TIMEOUT_MS) {
        suspendCancellableCoroutine { c ->
            controller.getConnectedDevicePointer(node, object : GetConnectedDeviceCallback {
                override fun onDeviceConnected(devicePointer: Long) = c.ok(devicePointer)
                override fun onConnectionFailure(nodeId: Long, error: Exception) =
                    c.fail(MatterException("can't reach the light: ${error.message}", error))
            })
        }
    }

    /** The first endpoint with a Color Control server (endpoint 0's parts, in order). */
    private suspend fun colorEndpoint(ptr: Long): Int? {
        val parts: List<Int> = suspendCancellableCoroutine { c ->
            ChipClusters.DescriptorCluster(ptr, 0).readPartsListAttribute(
                object : ChipClusters.DescriptorCluster.PartsListAttributeCallback {
                    override fun onSuccess(value: List<Int>) = c.ok(value)
                    override fun onError(ex: Exception) = c.fail(MatterException("descriptor: ${ex.message}", ex))
                },
            )
        }
        for (ep in parts) {
            val servers: List<Long> = suspendCancellableCoroutine { c ->
                ChipClusters.DescriptorCluster(ptr, ep).readServerListAttribute(
                    object : ChipClusters.DescriptorCluster.ServerListAttributeCallback {
                        override fun onSuccess(value: List<Long>) = c.ok(value)
                        override fun onError(ex: Exception) = c.fail(MatterException("descriptor: ${ex.message}", ex))
                    },
                )
            }
            if (ChipClusters.ColorControlCluster.CLUSTER_ID in servers) return ep
        }
        return null
    }

    private suspend fun call(block: (ChipClusters.DefaultClusterCallback) -> Unit) = withTimeout(COMMAND_TIMEOUT_MS) {
        suspendCancellableCoroutine { c ->
            block(object : ChipClusters.DefaultClusterCallback {
                override fun onSuccess() = c.ok(Unit)
                override fun onError(error: Exception) = c.fail(MatterException(error.message ?: "error", error))
            })
        }
    }

    private suspend fun read(block: (ChipClusters.LongAttributeCallback) -> Unit): Long = withTimeout(COMMAND_TIMEOUT_MS) {
        suspendCancellableCoroutine { c ->
            block(object : ChipClusters.LongAttributeCallback {
                override fun onSuccess(value: Long) = c.ok(value)
                override fun onError(ex: Exception) = c.fail(MatterException(ex.message ?: "error", ex))
            })
        }
    }

    companion object {
        private const val TAG = "Matter"
        /** A test vendor id: TV LED has no vendor id of its own. */
        private const val VENDOR_ID = 0xFFF4
        private const val ATTESTATION_WAIT_S = 600
        private const val FIND_TIMEOUT_MS = 30_000L
        private const val COMMISSION_TIMEOUT_MS = 120_000L
        private const val CONNECT_TIMEOUT_MS = 15_000L
        private const val COMMAND_TIMEOUT_MS = 5_000L
        private const val SHARE_WINDOW_S = 180
        private const val PBKDF_ITERATIONS = 1000L
        private const val FIRST_NODE = 0x1000L
        private const val LAST_NODE = 0xFFFF_FFEFL

        // Holds the application context only, which lives as long as the process.
        @SuppressLint("StaticFieldLeak")
        @Volatile private var instance: MatterLink? = null
        /** The SDK failed to start once: don't try again in this process. */
        @Volatile private var broken = false

        /** Whether this device can run the Matter SDK (it is built for 32-bit ARM). */
        val supported: Boolean get() = "armeabi-v7a" in Build.SUPPORTED_ABIS

        /** The link, started on first use; null where Matter can't run or the SDK fails to start. */
        fun get(context: Context): MatterLink? {
            if (!supported || broken) return null
            instance?.let { return it }
            return synchronized(this) {
                instance ?: runCatching { MatterLink(context) }
                    .onFailure { broken = true; Log.w(TAG, "Matter unavailable", it) }
                    .getOrNull()?.also { instance = it }
            }
        }
    }
}

class MatterException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Callbacks may come late (after a timeout) or twice: only the first, while still waited for, counts. */
private fun <T> CancellableContinuation<T>.ok(value: T) { if (isActive) resumeWith(Result.success(value)) }
private fun <T> CancellableContinuation<T>.fail(e: Throwable) { if (isActive) resumeWith(Result.failure(e)) }

/** The listener with nothing to do: commission() overrides what it waits for. */
private open class CompletionAdapter : ChipDeviceController.CompletionListener {
    override fun onConnectDeviceComplete() = Unit
    override fun onStatusUpdate(status: Int) = Unit
    override fun onPairingComplete(errorCode: Long) = Unit
    override fun onPairingDeleted(errorCode: Long) = Unit
    override fun onCommissioningComplete(nodeId: Long, errorCode: Long) = Unit
    override fun onReadCommissioningInfo(vendorId: Int, productId: Int, wifiEndpointId: Int, threadEndpointId: Int) = Unit
    override fun onCommissioningStatusUpdate(nodeId: Long, stage: String?, errorCode: Long) = Unit
    override fun onCommissioningStageStart(nodeId: Long, stage: String?) = Unit
    override fun onNotifyChipConnectionClosed() = Unit
    override fun onCloseBleComplete() = Unit
    override fun onError(error: Throwable) = Unit
    override fun onOpCSRGenerationComplete(csr: ByteArray?) = Unit
    override fun onICDRegistrationInfoRequired() = Unit
    override fun onICDRegistrationComplete(errorCode: Long, icdDeviceInfo: chip.devicecontroller.ICDDeviceInfo?) = Unit
}
