package io.tripventory.compose.platform

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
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
import io.tripventory.shared.flight.share.FlightNearbyWireCodec
import java.util.ArrayDeque
import java.util.UUID

private val nearbyServiceJavaUuid: UUID = UUID.fromString(FlightNearbyProtocol.SERVICE_UUID)
private val nearbyCharJavaUuid: UUID = UUID.fromString(FlightNearbyProtocol.TOKEN_CHARACTERISTIC_UUID)
private val nearbyServiceParcelUuid: ParcelUuid = ParcelUuid(nearbyServiceJavaUuid)
private val nearbyHandler = Handler(Looper.getMainLooper())

// Host state guarded by advertiseGeneration to drop late callbacks.
private var advertiseGeneration: Int = 0
private var activeGattServer: BluetoothGattServer? = null
private var activeAdvertiser: BluetoothLeAdvertiser? = null
private var activeAdvertiseCallback: AdvertiseCallback? = null
private var activeWirePayload: ByteArray? = null
private var advertiseTimeout: Runnable? = null

// Client state guarded by scanGeneration to drop late callbacks.
private var scanGeneration: Int = 0
private var activeScanner: BluetoothLeScanner? = null
private var activeScanCallback: ScanCallback? = null
private var scanTimeout: Runnable? = null
private val pendingDevices: ArrayDeque<BluetoothDevice> = ArrayDeque()
private val inFlightGatts: MutableMap<String, BluetoothGatt> = mutableMapOf()
private val readTimeouts: MutableMap<String, Runnable> = mutableMapOf()
private val seenDeviceCooldownMs: MutableMap<String, Long> = mutableMapOf()
private val emittedTokens: MutableSet<String> = mutableSetOf()
private var activeHostFoundCallback: ((DiscoveredNearbyHost) -> Unit)? = null

private const val DEVICE_COOLDOWN_MS = 10_000L

private fun hasBleAdvertisePermissions(context: Context): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.S || (
        context.checkSelfPermission(Manifest.permission.BLUETOOTH_ADVERTISE) == PackageManager.PERMISSION_GRANTED &&
            context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        )

private fun hasBleScanPermissions(context: Context): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.S || (
        context.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED &&
            context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        )

actual fun flightNearbySupported(): Boolean {
    val activity = AndroidFlightShareHost.currentActivity() ?: return false
    return activity.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)
}

@SuppressLint("MissingPermission")
actual fun startFlightNearbyAdvertising(
    tokenHex: String,
    symbolKey: String,
    matchNumber: String,
    onStatus: (NearbyRadioStatus) -> Unit,
) {
    stopFlightNearbyAdvertising()
    val gen = ++advertiseGeneration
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
    if (!hasBleAdvertisePermissions(activity)) {
        onStatus(NearbyRadioStatus.PERMISSION_DENIED)
        return
    }
    if (!adapter.isMultipleAdvertisementSupported) {
        onStatus(NearbyRadioStatus.UNSUPPORTED)
        return
    }
    val advertiser = adapter.bluetoothLeAdvertiser ?: run {
        onStatus(NearbyRadioStatus.UNSUPPORTED)
        return
    }
    val payload = FlightNearbyWireCodec.encode(tokenHex, symbolKey, matchNumber) ?: run {
        onStatus(NearbyRadioStatus.FAILED)
        return
    }
    activeWirePayload = payload

    val gattServerCallback = object : BluetoothGattServerCallback() {
        override fun onServiceAdded(status: Int, service: BluetoothGattService?) {
            nearbyHandler.post {
                if (gen != advertiseGeneration) return@post
                if (status != BluetoothGatt.GATT_SUCCESS || service?.uuid != nearbyServiceJavaUuid) {
                    stopFlightNearbyAdvertising()
                    onStatus(NearbyRadioStatus.FAILED)
                    return@post
                }
                // Advertise ONLY the 128-bit service UUID (legacy connectable packet = 21 bytes <= 31 bytes).
                // Zero device name, TX power, route, account ID, or identity payload.
                val settings = AdvertiseSettings.Builder()
                    .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
                    .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_LOW)
                    .setConnectable(true)
                    .setTimeout(FlightNearbyProtocol.MAX_WINDOW_SECONDS * 1000)
                    .build()
                val data = AdvertiseData.Builder()
                    .setIncludeDeviceName(false)
                    .setIncludeTxPowerLevel(false)
                    .addServiceUuid(nearbyServiceParcelUuid)
                    .build()
                val advCb = object : AdvertiseCallback() {
                    override fun onStartSuccess(settingsInEffect: AdvertiseSettings?) {
                        nearbyHandler.post {
                            if (gen == advertiseGeneration) onStatus(NearbyRadioStatus.ACTIVE)
                        }
                    }

                    override fun onStartFailure(errorCode: Int) {
                        nearbyHandler.post {
                            if (gen == advertiseGeneration) {
                                stopFlightNearbyAdvertising()
                                onStatus(NearbyRadioStatus.FAILED)
                            }
                        }
                    }
                }
                activeAdvertiser = advertiser
                activeAdvertiseCallback = advCb
                val timeout = Runnable {
                    if (gen == advertiseGeneration) {
                        stopFlightNearbyAdvertising()
                        onStatus(NearbyRadioStatus.IDLE)
                    }
                }
                advertiseTimeout = timeout
                nearbyHandler.postDelayed(timeout, FlightNearbyProtocol.MAX_WINDOW_SECONDS * 1000L)
                runCatching { advertiser.startAdvertising(settings, data, advCb) }
                    .onFailure {
                        stopFlightNearbyAdvertising()
                        onStatus(NearbyRadioStatus.FAILED)
                    }
            }
        }

        override fun onCharacteristicReadRequest(
            device: BluetoothDevice?,
            requestId: Int,
            offset: Int,
            characteristic: BluetoothGattCharacteristic?,
        ) {
            val server = activeGattServer ?: return
            val remote = device ?: return
            if (gen != advertiseGeneration || characteristic?.uuid != nearbyCharJavaUuid) {
                runCatching { server.sendResponse(remote, requestId, BluetoothGatt.GATT_READ_NOT_PERMITTED, offset, null) }
                return
            }
            val bytes = activeWirePayload
            if (bytes == null || offset < 0 || offset > bytes.size) {
                runCatching { server.sendResponse(remote, requestId, BluetoothGatt.GATT_INVALID_OFFSET, offset, null) }
                return
            }
            val slice = bytes.copyOfRange(offset, bytes.size)
            runCatching { server.sendResponse(remote, requestId, BluetoothGatt.GATT_SUCCESS, offset, slice) }
        }
    }

    val server = runCatching { manager.openGattServer(activity, gattServerCallback) }.getOrNull() ?: run {
        activeWirePayload = null
        onStatus(NearbyRadioStatus.FAILED)
        return
    }
    val characteristic = BluetoothGattCharacteristic(
        nearbyCharJavaUuid,
        BluetoothGattCharacteristic.PROPERTY_READ,
        BluetoothGattCharacteristic.PERMISSION_READ,
    )
    val service = BluetoothGattService(nearbyServiceJavaUuid, BluetoothGattService.SERVICE_TYPE_PRIMARY).apply {
        addCharacteristic(characteristic)
    }
    activeGattServer = server
    if (!runCatching { server.addService(service) }.getOrDefault(false)) {
        stopFlightNearbyAdvertising()
        onStatus(NearbyRadioStatus.FAILED)
    }
}

@SuppressLint("MissingPermission")
actual fun stopFlightNearbyAdvertising() {
    advertiseGeneration++
    advertiseTimeout?.let(nearbyHandler::removeCallbacks)
    advertiseTimeout = null
    activeWirePayload = null
    val cb = activeAdvertiseCallback
    val adv = activeAdvertiser
    activeAdvertiseCallback = null
    activeAdvertiser = null
    if (cb != null && adv != null) {
        runCatching { adv.stopAdvertising(cb) }
    }
    val server = activeGattServer
    activeGattServer = null
    if (server != null) {
        runCatching { server.clearServices() }
        runCatching { server.close() }
    }
}

@SuppressLint("MissingPermission")
actual fun startFlightNearbyScanning(
    onHostFound: (DiscoveredNearbyHost) -> Unit,
    onStatus: (NearbyRadioStatus) -> Unit,
) {
    stopFlightNearbyScanning()
    val gen = ++scanGeneration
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
    if (!hasBleScanPermissions(activity)) {
        onStatus(NearbyRadioStatus.PERMISSION_DENIED)
        return
    }
    val scanner = adapter.bluetoothLeScanner ?: run {
        onStatus(NearbyRadioStatus.UNSUPPORTED)
        return
    }
    activeHostFoundCallback = onHostFound
    seenDeviceCooldownMs.clear()
    emittedTokens.clear()
    pendingDevices.clear()

    val filter = ScanFilter.Builder().setServiceUuid(nearbyServiceParcelUuid).build()
    val settings = ScanSettings.Builder()
        .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
        .build()

    val callback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult?) {
            val device = result?.device ?: return
            nearbyHandler.post {
                if (gen != scanGeneration) return@post
                val addr = device.address ?: return@post
                val now = System.currentTimeMillis()
                val last = seenDeviceCooldownMs[addr]
                if (last != null && now - last < DEVICE_COOLDOWN_MS) return@post
                if (addr in inFlightGatts || pendingDevices.any { it.address == addr }) return@post
                seenDeviceCooldownMs[addr] = now
                pendingDevices.addLast(device)
                pumpGattQueue(activity, gen)
            }
        }

        override fun onScanFailed(errorCode: Int) {
            nearbyHandler.post {
                if (gen == scanGeneration) {
                    stopFlightNearbyScanning()
                    onStatus(NearbyRadioStatus.FAILED)
                }
            }
        }
    }

    activeScanner = scanner
    activeScanCallback = callback
    val timeout = Runnable {
        if (gen == scanGeneration) {
            stopFlightNearbyScanning()
            onStatus(NearbyRadioStatus.IDLE)
        }
    }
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
private fun pumpGattQueue(context: Context, gen: Int) {
    if (gen != scanGeneration) return
    while (inFlightGatts.size < FlightNearbyProtocol.MAX_CONCURRENT_GATT_READS && pendingDevices.isNotEmpty()) {
        val device = pendingDevices.removeFirst()
        val addr = device.address ?: continue
        val timeout = Runnable {
            if (gen == scanGeneration) closeGattFor(addr, context, gen)
        }
        readTimeouts[addr] = timeout
        nearbyHandler.postDelayed(timeout, FlightNearbyProtocol.PER_DEVICE_READ_TIMEOUT_MS)

        val cb = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                nearbyHandler.post {
                    if (gen != scanGeneration) {
                        runCatching { gatt.disconnect(); gatt.close() }
                        return@post
                    }
                    if (status == BluetoothGatt.GATT_SUCCESS && newState == BluetoothProfile.STATE_CONNECTED) {
                        if (!runCatching { gatt.discoverServices() }.getOrDefault(false)) {
                            closeGattFor(addr, context, gen)
                        }
                    } else if (newState == BluetoothProfile.STATE_DISCONNECTED || status != BluetoothGatt.GATT_SUCCESS) {
                        closeGattFor(addr, context, gen)
                    }
                }
            }

            override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                nearbyHandler.post {
                    if (gen != scanGeneration) {
                        runCatching { gatt.disconnect(); gatt.close() }
                        return@post
                    }
                    val ch = if (status == BluetoothGatt.GATT_SUCCESS) {
                        gatt.getService(nearbyServiceJavaUuid)?.getCharacteristic(nearbyCharJavaUuid)
                    } else null
                    if (ch == null || !runCatching { gatt.readCharacteristic(ch) }.getOrDefault(false)) {
                        closeGattFor(addr, context, gen)
                    }
                }
            }

            @Deprecated("Used on API < 33")
            override fun onCharacteristicRead(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return
                val bytes = if (status == BluetoothGatt.GATT_SUCCESS) characteristic.value else null
                handleReadResult(addr, bytes, context, gen)
            }

            override fun onCharacteristicRead(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                value: ByteArray,
                status: Int,
            ) {
                val bytes = if (status == BluetoothGatt.GATT_SUCCESS) value else null
                handleReadResult(addr, bytes, context, gen)
            }
        }

        val gatt = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                device.connectGatt(context, false, cb, BluetoothDevice.TRANSPORT_LE)
            } else {
                device.connectGatt(context, false, cb)
            }
        }.getOrNull()
        if (gatt == null) {
            readTimeouts.remove(addr)?.let(nearbyHandler::removeCallbacks)
        } else {
            inFlightGatts[addr] = gatt
        }
    }
}

private fun handleReadResult(addr: String, bytes: ByteArray?, context: Context, gen: Int) {
    nearbyHandler.post {
        if (gen == scanGeneration) {
            val frame = FlightNearbyWireCodec.decode(bytes)
            if (frame != null && emittedTokens.add(frame.tokenHex)) {
                activeHostFoundCallback?.invoke(
                    DiscoveredNearbyHost(
                        tokenHex = frame.tokenHex,
                        symbolKey = frame.symbolKey,
                        matchNumber = frame.matchNumber,
                        discoveredAtEpochMillis = System.currentTimeMillis(),
                    ),
                )
            }
        }
        closeGattFor(addr, context, gen)
    }
}

@SuppressLint("MissingPermission")
private fun closeGattFor(addr: String, context: Context, gen: Int) {
    readTimeouts.remove(addr)?.let(nearbyHandler::removeCallbacks)
    inFlightGatts.remove(addr)?.let { gatt ->
        runCatching { gatt.disconnect() }
        runCatching { gatt.close() }
    }
    if (gen == scanGeneration) pumpGattQueue(context, gen)
}

@SuppressLint("MissingPermission")
actual fun stopFlightNearbyScanning() {
    scanGeneration++
    scanTimeout?.let(nearbyHandler::removeCallbacks)
    scanTimeout = null
    activeHostFoundCallback = null
    pendingDevices.clear()
    readTimeouts.values.forEach(nearbyHandler::removeCallbacks)
    readTimeouts.clear()
    inFlightGatts.values.forEach { gatt ->
        runCatching { gatt.disconnect() }
        runCatching { gatt.close() }
    }
    inFlightGatts.clear()
    val cb = activeScanCallback
    val scanner = activeScanner
    activeScanCallback = null
    activeScanner = null
    if (cb != null && scanner != null) {
        runCatching { scanner.stopScan(cb) }
    }
}
