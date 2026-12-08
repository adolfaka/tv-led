package io.tvled.matter

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.ParcelUuid
import android.util.Log
import chip.platform.AndroidBleManager
import chip.platform.BleCallback
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/**
 * A new light over Bluetooth: one that was reset, or never set up, announces itself with the Matter service
 * (0xFFF6) and its discriminator. The app holds the permissions by the time these run (the screen asks first).
 */
@SuppressLint("MissingPermission")
internal object Ble {
    private const val TAG = "Matter"
    private val SERVICE: ParcelUuid = ParcelUuid.fromString("0000FFF6-0000-1000-8000-00805F9B34FB")

    fun adapter(context: Context): BluetoothAdapter? =
        context.getSystemService(BluetoothManager::class.java)?.adapter

    /**
     * Finds the light waiting for pairing whose discriminator matches [short] (the top 4 bits, from an 11-digit
     * code) or [long] (all 12, from a QR code). Scans without a filter: some TVs' Bluetooth chips drop
     * advertisements a service data filter should let through.
     */
    suspend fun find(context: Context, short: Int?, long: Int?, timeoutMs: Long): BluetoothDevice? {
        val scanner = adapter(context)?.bluetoothLeScanner ?: return null
        val found = CompletableDeferred<BluetoothDevice?>()
        val callback = object : ScanCallback() {
            override fun onScanResult(type: Int, r: ScanResult) {
                val data = r.scanRecord?.getServiceData(SERVICE) ?: return
                if (data.size < 3 || data[0].toInt() != 0) return // opcode 0: commissionable
                val d = (data[1].toInt() and 0xFF) or ((data[2].toInt() and 0x0F) shl 8)
                Log.i(TAG, "Bluetooth: a light waiting for pairing, D=$d")
                val match = when {
                    long != null -> d == long
                    short != null -> d shr 8 == short
                    else -> true
                }
                if (match) found.complete(r.device)
            }
            override fun onScanFailed(errorCode: Int) {
                Log.w(TAG, "Bluetooth scan failed: $errorCode")
                found.complete(null)
            }
        }
        scanner.startScan(null, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), callback)
        return try {
            withTimeoutOrNull(timeoutMs) { found.await() }
        } finally {
            runCatching { scanner.stopScan(callback) }
        }
    }

    /**
     * Connects to [device] for the SDK: GATT events go to [manager]'s own callback, and this returns once the
     * services are known and the MTU is set, which is when the SDK can start its BTP session. Returns the
     * connection and the id the SDK knows it by.
     */
    suspend fun connect(context: Context, device: BluetoothDevice, manager: AndroidBleManager, timeoutMs: Long): Connection? {
        val ready = CompletableDeferred<Boolean>()
        val sdk = manager.callback
        val callback = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(g: BluetoothGatt, status: Int, state: Int) {
                sdk.onConnectionStateChange(g, status, state)
                when {
                    state == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS -> g.discoverServices()
                    state == BluetoothProfile.STATE_DISCONNECTED -> ready.complete(false)
                }
            }
            override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
                sdk.onServicesDiscovered(g, status)
                if (status == BluetoothGatt.GATT_SUCCESS) g.requestMtu(247) else ready.complete(false)
            }
            override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
                sdk.onMtuChanged(g, mtu, status)
                ready.complete(true)
            }
            // The SDK takes the old callbacks, without the value (Android 13 added variants with it).
            @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
            override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) =
                sdk.onCharacteristicChanged(g, c)
            @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
            override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) =
                sdk.onCharacteristicRead(g, c, status)
            override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) =
                sdk.onCharacteristicWrite(g, c, status)
            @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
            override fun onDescriptorRead(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) =
                sdk.onDescriptorRead(g, d, status)
            override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) =
                sdk.onDescriptorWrite(g, d, status)
            override fun onReadRemoteRssi(g: BluetoothGatt, rssi: Int, status: Int) = sdk.onReadRemoteRssi(g, rssi, status)
            override fun onReliableWriteCompleted(g: BluetoothGatt, status: Int) = sdk.onReliableWriteCompleted(g, status)
        }
        val gatt = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE) ?: return null
        val id = manager.addConnection(gatt)
        val connection = Connection(gatt, id)
        manager.setBleCallback(connection)
        val ok = withTimeoutOrNull(timeoutMs) { ready.await() } == true
        if (!ok) connection.close()
        return connection.takeIf { ok }
    }

    /** A Bluetooth connection the SDK uses for commissioning; closed when the SDK is done with it. */
    class Connection(val gatt: BluetoothGatt, val id: Int) : BleCallback {
        @Volatile private var closed = false
        fun close() {
            if (closed) return
            closed = true
            runCatching { gatt.disconnect(); gatt.close() }
        }
        override fun onCloseBleComplete(connId: Int) = close()
        override fun onNotifyChipConnectionClosed(connId: Int) = close()
    }
}
