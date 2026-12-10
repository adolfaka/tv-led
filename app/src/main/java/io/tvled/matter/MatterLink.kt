package io.tvled.matter

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.Log
import chip.devicecontroller.AttestationInfo
import chip.devicecontroller.ChipClusters
import chip.devicecontroller.ChipDeviceController
import chip.devicecontroller.CommissionParameters
import chip.devicecontroller.ControllerParams
import chip.devicecontroller.NetworkCredentials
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
import matter.onboardingpayload.DiscoveryCapability
import matter.onboardingpayload.OnboardingPayload
import matter.onboardingpayload.OnboardingPayloadParser
import matter.onboardingpayload.QRCodeOnboardingPayloadGenerator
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
 * joins it in one of two ways: with the code of a commissioning window another admin opened (Google Home, Apple
 * Home, …), on the LAN; or new (reset), over Bluetooth with the code on its box, TV LED giving it the Wi-Fi. Yandex
 * can't open windows for other apps, so a light only in Yandex is reset, joined over Bluetooth, then shared to
 * Yandex from TV LED.
 *
 * Only arm devices: the Matter SDK is a native library, built for armeabi-v7a and arm64-v8a (see tools/build_matter.sh).
 */
class MatterLink private constructor(context: Context) : MatterApi {
    private val app = context.applicationContext
    private val controller: ChipDeviceController
    private val ble = AndroidBleManager(app)
    /** One commissioning at a time: the controller has one completion listener. */
    private val pairing = Mutex()

    init {
        ChipDeviceController.loadJni()
        AndroidChipPlatform(
            ble,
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
     * Joins the light behind [code] (11 or 21 digits, or an MT:… QR text), whose window another admin opened on
     * the LAN, to TV LED's fabric and finds its color endpoint. Throws [MatterException] with what went wrong.
     */
    override suspend fun commission(code: String): MatterLight = pairing.withLock {
        val payload = parse(code)
        val (short, long) = discriminators(payload)
        val target = findCommissionable(app, short, long, FIND_TIMEOUT_MS)
            ?: throw MatterException("no light is waiting for pairing: is the window still open?", hint = MatterException.Hint.NOT_FOUND)
        pair("found at ${target.host}:${target.port}") { node ->
            controller.pairDeviceWithAddress(
                node, target.host, target.port, target.discriminator, payload.setupPinCode,
                CommissionParameters.Builder().build(),
            )
        }
    }

    /**
     * Joins a new (or reset) light over Bluetooth, with the [code] from its box or its QR code, and gives it the
     * Wi-Fi network [ssid] with [password] (which only goes to the light, inside the encrypted pairing session).
     * Needs Bluetooth on and the permission to scan for it. Throws [MatterException] with what went wrong.
     */
    override suspend fun commissionNew(code: String, ssid: String, password: String, progress: (Stage) -> Unit): MatterLight = pairing.withLock {
        val payload = parse(code)
        val (short, long) = discriminators(payload)
        if (Ble.adapter(app)?.isEnabled != true) throw MatterException("Bluetooth is off", hint = MatterException.Hint.BLUETOOTH_OFF)
        progress(Stage.FIND)
        val device = Ble.find(app, short, long, BLE_FIND_TIMEOUT_MS)
            ?: throw MatterException("no light is waiting for pairing over Bluetooth", hint = MatterException.Hint.NOT_FOUND_BLE)
        progress(Stage.CONNECT)
        releaseBle() // the SDK keeps one Bluetooth pairing and refuses another until told the last is over
        val connection = Ble.connect(app, device, ble, BLE_CONNECT_TIMEOUT_MS)
            ?: throw MatterException("couldn't connect to the light over Bluetooth", hint = MatterException.Hint.BLE_CONNECT)
        progress(Stage.SECURE)
        try {
            pair("Bluetooth connected", progress) { node ->
                val wifi = NetworkCredentials.forWiFi(NetworkCredentials.WiFiCredentials(ssid, password))
                controller.pairDeviceThroughBLE(
                    connection.gatt, connection.id, node, payload.setupPinCode,
                    CommissionParameters.Builder().setNetworkCredentials(wifi).build(),
                )
            }
        } finally {
            connection.close()
            ble.removeConnection(connection.id)
            releaseBle()
        }
    }

    /** Tells the SDK its Bluetooth pairing is over (we hold the connection, so it never hears of it otherwise). */
    private fun releaseBle() = runCatching { controller.close() }

    private fun parse(code: String): OnboardingPayload = runCatching {
        val c = code.trim()
        if (c.startsWith("MT:")) OnboardingPayloadParser().parseQrCode(c)
        else OnboardingPayloadParser().parseManualPairingCode(c.filter { it.isDigit() })
    }.getOrElse { throw MatterException("this isn't a Matter pairing code", it) }

    /** (short, long): an 11-digit code carries only the short discriminator, a QR code the long one. */
    private fun discriminators(p: OnboardingPayload): Pair<Int?, Int?> =
        if (p.hasShortDiscriminator) p.getShortDiscriminatorValue() to null else null to p.getLongDiscriminatorValue()

    /**
     * Runs one commissioning ([start] begins it for a fresh node id), waits for it, and reads what the light is.
     * [first] is the first step for the error message.
     */
    private suspend fun pair(first: String, progress: (Stage) -> Unit = {}, start: (Long) -> Unit): MatterLight {
        val node = Random.nextLong(FIRST_NODE, LAST_NODE)
        val done = CompletableDeferred<Long>()
        // The TV's log may be closed to apps (Yandex's firmware): the steps go into the error message.
        val steps = java.util.concurrent.ConcurrentLinkedDeque<String>()
        fun step(s: String) { Log.i(TAG, s); steps.add(s); while (steps.size > 4) steps.pollFirst() }
        controller.setCompletionListener(object : CompletionAdapter() {
            override fun onPairingComplete(errorCode: Long) = step("pairing: $errorCode")
            override fun onCommissioningStageStart(nodeId: Long, stage: String?) {
                step("stage $stage")
                Stage.of(stage)?.let(progress)
            }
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
        step(first)
        start(node)
        val error = try {
            withTimeout(COMMISSION_TIMEOUT_MS) { done.await() }
        } catch (e: TimeoutCancellationException) {
            runCatching { controller.stopDevicePairing(node) }
            throw MatterException("the light stopped answering (${steps.joinToString(" → ")})", e)
        }
        if (error != 0L) {
            val wifi = steps.any { "WiFi" in it } && steps.none { "FindOperational" in it }
            throw MatterException(
                "commissioning failed: error $error (${steps.joinToString(" → ")})",
                hint = if (wifi) MatterException.Hint.WIFI else null,
            )
        }
        val ptr = connect(node)
        val endpoint = colorEndpoint(ptr) ?: throw MatterException("the device has no color light")
        val features = read { cb -> ChipClusters.ColorControlCluster(ptr, endpoint).readFeatureMapAttribute(cb) }
        return MatterLight(node, endpoint, hs = features and 1L != 0L).also { Log.i(TAG, "light: $it") }
    }

    /**
     * Opens a 15-minute commissioning window on the light for another app (Yandex…): its manual code, and the text
     * of a QR code to scan, with the light's vendor and product (the SDK leaves them out) where it says them.
     */
    override suspend fun share(light: MatterLight): ShareCode {
        val ptr = connect(light.node)
        val opened = runCatching { openWindow(ptr) }
        // A light keeps one window at a time and says Busy while it's open: close it (its code dies) and open anew.
        val (manual, qr) = opened.getOrNull() ?: run {
            Log.i(TAG, "share: ${opened.exceptionOrNull()?.message}; closing the open window")
            runCatching { revoke(ptr) }.onFailure { Log.w(TAG, "revoke: ${it.message}") }
            openWindow(ptr)
        }
        return ShareCode(manual, qr?.let { runCatching { withProduct(ptr, it) }.getOrDefault(it) })
    }

    /** Closes the light's open commissioning window. */
    private suspend fun revoke(ptr: Long) = call { cb ->
        ChipClusters.AdministratorCommissioningCluster(ptr, 0).revokeCommissioning(cb, TIMED_INVOKE_MS)
    }

    private suspend fun openWindow(ptr: Long): Pair<String, String?> {
        val pin = Random.nextLong(10_000_001, 99_999_998)
        return suspendCancellableCoroutine { c ->
            controller.openPairingWindowWithPINCallback(
                ptr, SHARE_WINDOW_S, PBKDF_ITERATIONS, Random.nextInt(0, 4096), pin,
                object : OpenCommissioningCallback {
                    override fun onSuccess(deviceId: Long, manualPairingCode: String?, qrCode: String?) =
                        c.ok(manualPairingCode.orEmpty() to qrCode)
                    override fun onError(status: Int, deviceId: Long) =
                        c.fail(MatterException("the light refused to open a window: $status"))
                },
            )
        }
    }

    /** The QR text [qr] with the light's vendor and product, as on its box: some apps want them. */
    private suspend fun withProduct(ptr: Long, qr: String): String {
        val p = OnboardingPayloadParser().parseQrCode(qr)
        val info = ChipClusters.BasicInformationCluster(ptr, 0)
        p.vendorId = readInt { cb -> info.readVendorIDAttribute(cb) }
        p.productId = readInt { cb -> info.readProductIDAttribute(cb) }
        p.discoveryCapabilities.add(DiscoveryCapability.ON_NETWORK)
        return QRCodeOnboardingPayloadGenerator(p).payloadBase38Representation()
    }

    /** Removes TV LED from the light's admins. Best effort: the light may be gone already. */
    override suspend fun forget(light: MatterLight) {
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
    override suspend fun set(light: MatterLight, on: Boolean, hue: Int, saturation: Int, brightness: Int, transitionMs: Int) {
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

    /** Sets the light to a white of [kelvin] at [brightness] 1–100, reaching it in [transitionMs]. */
    override suspend fun white(light: MatterLight, kelvin: Int, brightness: Int, transitionMs: Int) {
        val ptr = connect(light.node)
        val ep = light.endpoint
        val t = (transitionMs / 100).coerceIn(0, 100)
        val level = (brightness.coerceIn(1, 100) * 254 + 50) / 100
        call { cb -> ChipClusters.LevelControlCluster(ptr, ep).moveToLevelWithOnOff(cb, level.coerceIn(1, 254), t, 0, 0) }
        val (x, y) = ColorXy.fromKelvin(kelvin)
        call { cb -> ChipClusters.ColorControlCluster(ptr, ep).moveToColor(cb, x, y, t, 0, 0) }
    }

    /** How the light is now: to put it back when the backlight stops. */
    override suspend fun state(light: MatterLight): MatterState {
        val ptr = connect(light.node)
        val ep = light.endpoint
        val on: Boolean = withTimeout(COMMAND_TIMEOUT_MS) {
            suspendCancellableCoroutine { c ->
                ChipClusters.OnOffCluster(ptr, ep).readOnOffAttribute(object : ChipClusters.BooleanAttributeCallback {
                    override fun onSuccess(value: Boolean) = c.ok(value)
                    override fun onError(ex: Exception) = c.fail(MatterException(ex.message ?: "error", ex))
                })
            }
        }
        val level: Int = withTimeout(COMMAND_TIMEOUT_MS) {
            suspendCancellableCoroutine { c ->
                ChipClusters.LevelControlCluster(ptr, ep).readCurrentLevelAttribute(
                    object : ChipClusters.LevelControlCluster.CurrentLevelAttributeCallback {
                        override fun onSuccess(value: Int?) = c.ok(value ?: 254)
                        override fun onError(ex: Exception) = c.fail(MatterException(ex.message ?: "error", ex))
                    },
                )
            }
        }
        val color = ChipClusters.ColorControlCluster(ptr, ep)
        val mode = readInt { color.readColorModeAttribute(it) }
        val (a, b) = when (mode) {
            0 -> readInt { color.readCurrentHueAttribute(it) } to readInt { color.readCurrentSaturationAttribute(it) }
            1 -> readInt { color.readCurrentXAttribute(it) } to readInt { color.readCurrentYAttribute(it) }
            else -> readInt { color.readColorTemperatureMiredsAttribute(it) } to 0
        }
        return MatterState(on, level, mode, a, b)
    }

    /** Puts the light back as [state] says. */
    override suspend fun restore(light: MatterLight, state: MatterState) {
        val ptr = connect(light.node)
        val ep = light.endpoint
        if (!state.on) {
            call { cb -> ChipClusters.OnOffCluster(ptr, ep).off(cb) }
            return
        }
        call { cb -> ChipClusters.LevelControlCluster(ptr, ep).moveToLevelWithOnOff(cb, state.level.coerceIn(1, 254), 5, 0, 0) }
        val color = ChipClusters.ColorControlCluster(ptr, ep)
        when (state.mode) {
            0 -> call { cb -> color.moveToHueAndSaturation(cb, state.a, state.b, 5, 0, 0) }
            1 -> call { cb -> color.moveToColor(cb, state.a, state.b, 5, 0, 0) }
            else -> call { cb -> color.moveToColorTemperature(cb, state.a, 5, 0, 0) }
        }
    }

    override suspend fun identify(light: MatterLight, seconds: Int) {
        val ptr = connect(light.node)
        call { cb -> ChipClusters.IdentifyCluster(ptr, light.endpoint).identify(cb, seconds) }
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

    private suspend fun readInt(block: (ChipClusters.IntegerAttributeCallback) -> Unit): Int = withTimeout(COMMAND_TIMEOUT_MS) {
        suspendCancellableCoroutine { c ->
            block(object : ChipClusters.IntegerAttributeCallback {
                override fun onSuccess(value: Int) = c.ok(value)
                override fun onError(ex: Exception) = c.fail(MatterException(ex.message ?: "error", ex))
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
        private const val COMMISSION_TIMEOUT_MS = 180_000L
        private const val BLE_FIND_TIMEOUT_MS = 30_000L
        private const val BLE_CONNECT_TIMEOUT_MS = 20_000L
        private const val CONNECT_TIMEOUT_MS = 15_000L
        private const val COMMAND_TIMEOUT_MS = 5_000L
        /** How long a code for another app works: the window's time, in seconds. */
        const val SHARE_WINDOW_S = 900
        private const val TIMED_INVOKE_MS = 10_000
        private const val PBKDF_ITERATIONS = 1000L
        private const val FIRST_NODE = 0x1000L
        private const val LAST_NODE = 0xFFFF_FFEFL

        // Holds the application context only, which lives as long as the process.
        @SuppressLint("StaticFieldLeak")
        @Volatile private var instance: MatterLink? = null
        /** The SDK failed to start once: don't try again in this process. */
        @Volatile private var broken = false

        /**
         * Whether this device can run the Matter SDK: it is built for 32- and 64-bit ARM, and the app's process must
         * be one of them (a 64-bit TV runs the app as 64-bit, a 32-bit one as 32-bit).
         */
        val supported: Boolean get() =
            if (Process.is64Bit()) "arm64-v8a" in Build.SUPPORTED_64_BIT_ABIS else "armeabi-v7a" in Build.SUPPORTED_32_BIT_ABIS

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

/**
 * What went wrong, for the log and the details; [hint] names the usual causes, for the screen to say in the
 * person's language what to do.
 */
class MatterException(message: String, cause: Throwable? = null, val hint: Hint? = null) : Exception(message, cause) {
    enum class Hint { BLUETOOTH_OFF, NOT_FOUND, NOT_FOUND_BLE, BLE_CONNECT, WIFI }
}

/**
 * A light's state over Matter: on, level (1–254) and color as its color mode keeps it: 0 hue and saturation
 * ([a], [b]), 1 x and y, 2 color temperature in mireds ([a]).
 */
data class MatterState(val on: Boolean, val level: Int, val mode: Int, val a: Int, val b: Int)

/** A commissioning window for another app: the code to type, and the text of the QR code to scan. */
data class ShareCode(val manual: String, val qr: String?)

/** Where joining a new light over Bluetooth is, for the screen. */
enum class Stage {
    FIND, CONNECT, SECURE, WIFI, JOIN, SHARE;

    companion object {
        /** The SDK's commissioning stage, as one of these: null while it stays in the same step. */
        fun of(sdk: String?): Stage? = when {
            sdk == null -> null
            "WiFi" in sdk || "NetworkSetup" in sdk || "NetworkEnable" in sdk -> WIFI
            sdk.startsWith("FindOperational") || sdk == "SendComplete" -> JOIN
            else -> null
        }
    }
}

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
