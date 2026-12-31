package io.tripventory.compose.platform

import io.tripventory.shared.flight.share.FlightNearbyWireCodec
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCSignatureOverride
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.CoreBluetooth.CBAdvertisementDataServiceUUIDsKey
import platform.CoreBluetooth.CBAttributePermissionsReadable
import platform.CoreBluetooth.CBCentralManager
import platform.CoreBluetooth.CBCentralManagerDelegateProtocol
import platform.CoreBluetooth.CBCharacteristic
import platform.CoreBluetooth.CBCharacteristicPropertyRead
import platform.CoreBluetooth.CBManagerStatePoweredOff
import platform.CoreBluetooth.CBManagerStatePoweredOn
import platform.CoreBluetooth.CBManagerStateUnauthorized
import platform.CoreBluetooth.CBManagerStateUnsupported
import platform.CoreBluetooth.CBMutableCharacteristic
import platform.CoreBluetooth.CBMutableService
import platform.CoreBluetooth.CBPeripheral
import platform.CoreBluetooth.CBPeripheralDelegateProtocol
import platform.CoreBluetooth.CBPeripheralManager
import platform.CoreBluetooth.CBPeripheralManagerDelegateProtocol
import platform.CoreBluetooth.CBService
import platform.CoreBluetooth.CBUUID
import platform.Foundation.NSData
import platform.Foundation.NSDate
import platform.Foundation.NSError
import platform.Foundation.NSNumber
import platform.Foundation.NSTimer
import platform.Foundation.create
import platform.Foundation.timeIntervalSince1970
import platform.darwin.NSObject
import platform.posix.memcpy

@OptIn(ExperimentalForeignApi::class)
private fun ByteArray.toNsData(): NSData = usePinned { pinned ->
    NSData.create(bytes = pinned.addressOf(0), length = size.toULong())
}

@OptIn(ExperimentalForeignApi::class)
private fun NSData.toByteArray(): ByteArray {
    val len = length.toInt()
    if (len <= 0) return ByteArray(0)
    val out = ByteArray(len)
    val src = bytes ?: return ByteArray(0)
    out.usePinned { pinned ->
        memcpy(pinned.addressOf(0), src, len.toULong())
    }
    return out
}

// Host state guarded by advertiseGeneration to ignore late callbacks.
private var advertiseGeneration: Int = 0
private var peripheralManager: CBPeripheralManager? = null
private var peripheralManagerDelegate: NSObject? = null
private var advertiseTimer: NSTimer? = null

// Client state guarded by scanGeneration to ignore late callbacks.
private var scanGeneration: Int = 0
private var centralManager: CBCentralManager? = null
private var centralDelegate: NSObject? = null
private var scanTimer: NSTimer? = null
private val retainedPeripherals: MutableMap<String, CBPeripheral> = mutableMapOf()
private val peripheralDelegates: MutableMap<String, NSObject> = mutableMapOf()
private val readTimers: MutableMap<String, NSTimer> = mutableMapOf()
private val seenCooldownMs: MutableMap<String, Long> = mutableMapOf()
private val emittedTokens: MutableSet<String> = mutableSetOf()
private const val PERIPHERAL_COOLDOWN_MS = 10_000L

private fun nowEpochMs(): Long = (NSDate().timeIntervalSince1970 * 1000.0).toLong()

actual fun flightNearbySupported(): Boolean = true

actual fun startFlightNearbyAdvertising(
    tokenHex: String,
    symbolKey: String,
    matchNumber: String,
    onStatus: (NearbyRadioStatus) -> Unit,
) {
    stopFlightNearbyAdvertising()
    val gen = ++advertiseGeneration
    val wireBytes = FlightNearbyWireCodec.encode(tokenHex, symbolKey, matchNumber) ?: run {
        onStatus(NearbyRadioStatus.FAILED)
        return
    }
    val serviceUuid = CBUUID.UUIDWithString(FlightNearbyProtocol.SERVICE_UUID)
    val charUuid = CBUUID.UUIDWithString(FlightNearbyProtocol.TOKEN_CHARACTERISTIC_UUID)
    val wireData = wireBytes.toNsData()

    val delegate = object : NSObject(), CBPeripheralManagerDelegateProtocol {
        override fun peripheralManagerDidUpdateState(peripheral: CBPeripheralManager) {
            if (gen != advertiseGeneration) return
            when (peripheral.state) {
                CBManagerStatePoweredOn -> {
                    val characteristic = CBMutableCharacteristic(
                        type = charUuid,
                        properties = CBCharacteristicPropertyRead,
                        value = wireData,
                        permissions = CBAttributePermissionsReadable,
                    )
                    val service = CBMutableService(type = serviceUuid, primary = true)
                    service.setCharacteristics(listOf(characteristic))
                    peripheral.addService(service)
                }
                CBManagerStatePoweredOff -> onStatus(NearbyRadioStatus.BLUETOOTH_OFF)
                CBManagerStateUnauthorized -> onStatus(NearbyRadioStatus.PERMISSION_DENIED)
                CBManagerStateUnsupported -> onStatus(NearbyRadioStatus.UNSUPPORTED)
                else -> Unit
            }
        }

        override fun peripheralManager(peripheral: CBPeripheralManager, didAddService: CBService, error: NSError?) {
            if (gen != advertiseGeneration) return
            if (error != null) {
                stopFlightNearbyAdvertising()
                onStatus(NearbyRadioStatus.FAILED)
                return
            }
            // Start advertising ONLY after the GATT service is registered.
            // Advertise ONLY service UUID — zero device name, route, or account identity.
            peripheral.startAdvertising(mapOf(CBAdvertisementDataServiceUUIDsKey to listOf(serviceUuid)))
        }

        override fun peripheralManagerDidStartAdvertising(peripheral: CBPeripheralManager, error: NSError?) {
            if (gen != advertiseGeneration) return
            if (error != null) {
                stopFlightNearbyAdvertising()
                onStatus(NearbyRadioStatus.FAILED)
                return
            }
            onStatus(NearbyRadioStatus.ACTIVE)
            advertiseTimer?.invalidate()
            advertiseTimer = NSTimer.scheduledTimerWithTimeInterval(
                interval = FlightNearbyProtocol.MAX_WINDOW_SECONDS.toDouble(),
                repeats = false,
            ) { _ ->
                if (gen == advertiseGeneration) {
                    stopFlightNearbyAdvertising()
                    onStatus(NearbyRadioStatus.IDLE)
                }
            }
        }
    }
    peripheralManagerDelegate = delegate
    peripheralManager = CBPeripheralManager(delegate = delegate, queue = null)
}

actual fun stopFlightNearbyAdvertising() {
    advertiseGeneration++
    advertiseTimer?.invalidate()
    advertiseTimer = null
    peripheralManager?.stopAdvertising()
    peripheralManager?.removeAllServices()
    peripheralManager = null
    peripheralManagerDelegate = null
}

actual fun startFlightNearbyScanning(
    onHostFound: (DiscoveredNearbyHost) -> Unit,
    onStatus: (NearbyRadioStatus) -> Unit,
) {
    stopFlightNearbyScanning()
    val gen = ++scanGeneration
    val serviceUuid = CBUUID.UUIDWithString(FlightNearbyProtocol.SERVICE_UUID)
    val charUuid = CBUUID.UUIDWithString(FlightNearbyProtocol.TOKEN_CHARACTERISTIC_UUID)
    seenCooldownMs.clear()
    emittedTokens.clear()

    val delegate = object : NSObject(), CBCentralManagerDelegateProtocol {
        override fun centralManagerDidUpdateState(central: CBCentralManager) {
            if (gen != scanGeneration) return
            when (central.state) {
                CBManagerStatePoweredOn -> {
                    central.scanForPeripheralsWithServices(listOf(serviceUuid), options = null)
                    onStatus(NearbyRadioStatus.ACTIVE)
                    scanTimer?.invalidate()
                    scanTimer = NSTimer.scheduledTimerWithTimeInterval(
                        interval = FlightNearbyProtocol.MAX_WINDOW_SECONDS.toDouble(),
                        repeats = false,
                    ) { _ ->
                        if (gen == scanGeneration) {
                            stopFlightNearbyScanning()
                            onStatus(NearbyRadioStatus.IDLE)
                        }
                    }
                }
                CBManagerStatePoweredOff -> onStatus(NearbyRadioStatus.BLUETOOTH_OFF)
                CBManagerStateUnauthorized -> onStatus(NearbyRadioStatus.PERMISSION_DENIED)
                CBManagerStateUnsupported -> onStatus(NearbyRadioStatus.UNSUPPORTED)
                else -> Unit
            }
        }

        override fun centralManager(
            central: CBCentralManager,
            didDiscoverPeripheral: CBPeripheral,
            advertisementData: Map<Any?, *>,
            RSSI: NSNumber,
        ) {
            if (gen != scanGeneration) return
            val id = didDiscoverPeripheral.identifier.UUIDString
            val now = nowEpochMs()
            val last = seenCooldownMs[id]
            if (last != null && now - last < PERIPHERAL_COOLDOWN_MS) return
            if (id in retainedPeripherals) return
            if (retainedPeripherals.size >= FlightNearbyProtocol.MAX_CONCURRENT_GATT_READS) return

            seenCooldownMs[id] = now
            retainedPeripherals[id] = didDiscoverPeripheral
            val pDelegate = object : NSObject(), CBPeripheralDelegateProtocol {
                override fun peripheral(peripheral: CBPeripheral, didDiscoverServices: NSError?) {
                    if (gen != scanGeneration) {
                        releasePeripheral(id, central)
                        return
                    }
                    if (didDiscoverServices != null) {
                        releasePeripheral(id, central)
                        return
                    }
                    val service = (peripheral.services as? List<*>)
                        ?.filterIsInstance<CBService>()
                        ?.firstOrNull { it.UUID == serviceUuid }
                    if (service == null) {
                        releasePeripheral(id, central)
                        return
                    }
                    peripheral.discoverCharacteristics(listOf(charUuid), forService = service)
                }

                override fun peripheral(
                    peripheral: CBPeripheral,
                    didDiscoverCharacteristicsForService: CBService,
                    error: NSError?,
                ) {
                    if (gen != scanGeneration || error != null) {
                        releasePeripheral(id, central)
                        return
                    }
                    val ch = (didDiscoverCharacteristicsForService.characteristics as? List<*>)
                        ?.filterIsInstance<CBCharacteristic>()
                        ?.firstOrNull { it.UUID == charUuid }
                    if (ch == null) {
                        releasePeripheral(id, central)
                        return
                    }
                    peripheral.readValueForCharacteristic(ch)
                }

                override fun peripheral(
                    peripheral: CBPeripheral,
                    didUpdateValueForCharacteristic: CBCharacteristic,
                    error: NSError?,
                ) {
                    if (gen == scanGeneration && error == null && didUpdateValueForCharacteristic.UUID == charUuid) {
                        val bytes = didUpdateValueForCharacteristic.value?.toByteArray()
                        // NEVER substitute peripheral.identifier.UUIDString — validate exact 20-byte server frame.
                        val frame = FlightNearbyWireCodec.decode(bytes)
                        if (frame != null && emittedTokens.add(frame.tokenHex)) {
                            onHostFound(
                                DiscoveredNearbyHost(
                                    tokenHex = frame.tokenHex,
                                    symbolKey = frame.symbolKey,
                                    matchNumber = frame.matchNumber,
                                    discoveredAtEpochMillis = nowEpochMs(),
                                ),
                            )
                        }
                    }
                    releasePeripheral(id, central)
                }
            }
            peripheralDelegates[id] = pDelegate
            didDiscoverPeripheral.delegate = pDelegate
            readTimers[id] = NSTimer.scheduledTimerWithTimeInterval(
                interval = FlightNearbyProtocol.PER_DEVICE_READ_TIMEOUT_MS / 1000.0,
                repeats = false,
            ) { _ ->
                if (gen == scanGeneration) releasePeripheral(id, central)
            }
            central.connectPeripheral(didDiscoverPeripheral, options = null)
        }

        override fun centralManager(central: CBCentralManager, didConnectPeripheral: CBPeripheral) {
            if (gen != scanGeneration) {
                releasePeripheral(didConnectPeripheral.identifier.UUIDString, central)
                return
            }
            didConnectPeripheral.discoverServices(listOf(serviceUuid))
        }

        @ObjCSignatureOverride
        override fun centralManager(
            central: CBCentralManager,
            didFailToConnectPeripheral: CBPeripheral,
            error: NSError?,
        ) {
            releasePeripheral(didFailToConnectPeripheral.identifier.UUIDString, central)
        }

        @ObjCSignatureOverride
        override fun centralManager(
            central: CBCentralManager,
            didDisconnectPeripheral: CBPeripheral,
            error: NSError?,
        ) {
            releasePeripheral(didDisconnectPeripheral.identifier.UUIDString, central)
        }
    }
    centralDelegate = delegate
    centralManager = CBCentralManager(delegate = delegate, queue = null)
}

private fun releasePeripheral(id: String, central: CBCentralManager?) {
    readTimers.remove(id)?.invalidate()
    val peripheral = retainedPeripherals.remove(id)
    peripheralDelegates.remove(id)
    if (peripheral != null) {
        peripheral.delegate = null
        central?.cancelPeripheralConnection(peripheral)
    }
}

actual fun stopFlightNearbyScanning() {
    scanGeneration++
    scanTimer?.invalidate()
    scanTimer = null
    val central = centralManager
    readTimers.values.forEach { it.invalidate() }
    readTimers.clear()
    val ids = retainedPeripherals.keys.toList()
    ids.forEach { releasePeripheral(it, central) }
    central?.stopScan()
    centralManager = null
    centralDelegate = null
}
