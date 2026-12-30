package io.tripventory.compose.platform

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.BluetoothLeAdvertiser
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import java.util.UUID

private val nearbyServiceUuid: ParcelUuid = ParcelUuid(UUID.fromString(FlightNearbyProtocol.SERVICE_UUID))
private val nearbyHandler = Handler(Looper.getMainLooper())
private var activeAdvertiser: BluetoothLeAdvertiser? = null
private var activeAdvertiseCallback: AdvertiseCallback? = null
private var activeScanner: BluetoothLeScanner? = null
private var activeScanCallback: ScanCallback? = null
private var advertiseTimeout: Runnable? = null
private var scanTimeout: Runnable? = null

private fun hasBleAdvertisePermission(context: Context): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
        context.checkSelfPermission(Manifest.permission.BLUETOOTH_ADVERTISE) == PackageManager.PERMISSION_GRANTED

private fun hasBleScanPermission(context: Context): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
        context.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED

private fun hexToBytes(hex: String): ByteArray {
    val clean = hex.trim().lowercase()
    return ByteArray(clean.length / 2) { i ->
        clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
    }
}

private fun bytesToHex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

actual fun flightNearbySupported(): Boolean {
    val activity = AndroidFlightShareHost.currentActivity() ?: return false
    return activity.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)
}

@SuppressLint("MissingPermission")
actual fun startFlightNearbyAdvertising(tokenHex: String, onStatus: (NearbyRadioStatus) -> Unit) {
    stopFlightNearbyAdvertising()
    val activity = AndroidFlightShareHost.currentActivity() ?: run {
        onStatus(NearbyRadioStatus.UNSUPPORTED)
        return
    }
    val manager = activity.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    val adapter = manager?.adapter ?: run {
        onStatus(NearbyRadioStatus.UNSUPPORTED)
        return
    }
    if (!adapter.isEnabled) {
        onStatus(NearbyRadioStatus.BLUETOOTH_OFF)
        return
    }
    if (!hasBleAdvertisePermission(activity)) {
        onStatus(NearbyRadioStatus.PERMISSION_DENIED)
        return
    }
    val advertiser = adapter.bluetoothLeAdvertiser ?: run {
        onStatus(NearbyRadioStatus.UNSUPPORTED)
        return
    }
    val payload = runCatching { hexToBytes(tokenHex) }.getOrNull()?.takeIf { it.size == 16 } ?: run {
        onStatus(NearbyRadioStatus.FAILED)
        return
    }
    val settings = AdvertiseSettings.Builder()
        .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
        .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_LOW)
        .setConnectable(false)
        .setTimeout(FlightNearbyProtocol.MAX_WINDOW_SECONDS * 1000)
        .build()
    // Broadcast ONLY the service UUID and opaque 16-byte rotating token — zero device name or identity.
    val data = AdvertiseData.Builder()
        .setIncludeDeviceName(false)
        .setIncludeTxPowerLevel(false)
        .addServiceUuid(nearbyServiceUuid)
        .addServiceData(nearbyServiceUuid, payload)
        .build()
    val callback = object : AdvertiseCallback() {
        override fun onStartSuccess(settingsInEffect: AdvertiseSettings?) {
            onStatus(NearbyRadioStatus.ACTIVE)
        }
        override fun onStartFailure(errorCode: Int) {
            onStatus(NearbyRadioStatus.FAILED)
        }
    }
    activeAdvertiser = advertiser
    activeAdvertiseCallback = callback
    val timeout = Runnable { stopFlightNearbyAdvertising(); onStatus(NearbyRadioStatus.IDLE) }
    advertiseTimeout = timeout
    nearbyHandler.postDelayed(timeout, FlightNearbyProtocol.MAX_WINDOW_SECONDS * 1000L)
    runCatching { advertiser.startAdvertising(settings, data, callback) }
        .onFailure { stopFlightNearbyAdvertising(); onStatus(NearbyRadioStatus.FAILED) }
}

@SuppressLint("MissingPermission")
actual fun stopFlightNearbyAdvertising() {
    advertiseTimeout?.let(nearbyHandler::removeCallbacks)
    advertiseTimeout = null
    val cb = activeAdvertiseCallback
    val adv = activeAdvertiser
    activeAdvertiseCallback = null
    activeAdvertiser = null
    if (cb != null && adv != null) {
        runCatching { adv.stopAdvertising(cb) }
    }
}

@SuppressLint("MissingPermission")
actual fun startFlightNearbyScanning(
    onHostFound: (DiscoveredNearbyHost) -> Unit,
    onStatus: (NearbyRadioStatus) -> Unit,
) {
    stopFlightNearbyScanning()
    val activity = AndroidFlightShareHost.currentActivity() ?: run {
        onStatus(NearbyRadioStatus.UNSUPPORTED)
        return
    }
    val manager = activity.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    val adapter = manager?.adapter ?: run {
        onStatus(NearbyRadioStatus.UNSUPPORTED)
        return
    }
    if (!adapter.isEnabled) {
        onStatus(NearbyRadioStatus.BLUETOOTH_OFF)
        return
    }
    if (!hasBleScanPermission(activity)) {
        onStatus(NearbyRadioStatus.PERMISSION_DENIED)
        return
    }
    val scanner = adapter.bluetoothLeScanner ?: run {
        onStatus(NearbyRadioStatus.UNSUPPORTED)
        return
    }
    val filter = ScanFilter.Builder().setServiceUuid(nearbyServiceUuid).build()
    val settings = ScanSettings.Builder()
        .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
        .build()
    val seen = mutableSetOf<String>()
    val callback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult?) {
            val bytes = result?.scanRecord?.getServiceData(nearbyServiceUuid) ?: return
            if (bytes.size != 16) return
            val hex = bytesToHex(bytes)
            if (seen.add(hex)) {
                onHostFound(DiscoveredNearbyHost(hex, System.currentTimeMillis()))
            }
        }
        override fun onScanFailed(errorCode: Int) {
            onStatus(NearbyRadioStatus.FAILED)
        }
    }
    activeScanner = scanner
    activeScanCallback = callback
    val timeout = Runnable { stopFlightNearbyScanning(); onStatus(NearbyRadioStatus.IDLE) }
    scanTimeout = timeout
    nearbyHandler.postDelayed(timeout, FlightNearbyProtocol.MAX_WINDOW_SECONDS * 1000L)
    runCatching {
        scanner.startScan(listOf(filter), settings, callback)
        onStatus(NearbyRadioStatus.ACTIVE)
    }.onFailure {
        stopFlightNearbyScanning()
        onStatus(NearbyRadioStatus.FAILED)
    }
}

@SuppressLint("MissingPermission")
actual fun stopFlightNearbyScanning() {
    scanTimeout?.let(nearbyHandler::removeCallbacks)
    scanTimeout = null
    val cb = activeScanCallback
    val scanner = activeScanner
    activeScanCallback = null
    activeScanner = null
    if (cb != null && scanner != null) {
        runCatching { scanner.stopScan(cb) }
    }
}
