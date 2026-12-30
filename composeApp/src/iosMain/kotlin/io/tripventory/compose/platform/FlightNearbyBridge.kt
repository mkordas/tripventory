package io.tripventory.compose.platform

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.CoreBluetooth.CBAdvertisementDataServiceUUIDsKey
import platform.CoreBluetooth.CBCharacteristicPropertyRead
import platform.CoreBluetooth.CBAttributePermissionsReadable
import platform.CoreBluetooth.CBCentralManager
import platform.CoreBluetooth.CBCentralManagerDelegateProtocol
import platform.CoreBluetooth.CBManagerStatePoweredOff
import platform.CoreBluetooth.CBManagerStatePoweredOn
import platform.CoreBluetooth.CBManagerStateUnauthorized
import platform.CoreBluetooth.CBManagerStateUnsupported
import platform.CoreBluetooth.CBMutableCharacteristic
import platform.CoreBluetooth.CBMutableService
import platform.CoreBluetooth.CBPeripheral
import platform.CoreBluetooth.CBPeripheralManager
import platform.CoreBluetooth.CBPeripheralManagerDelegateProtocol
import platform.CoreBluetooth.CBUUID
import platform.Foundation.NSData
import platform.Foundation.NSDate
import platform.Foundation.NSNumber
import platform.Foundation.create
import platform.Foundation.timeIntervalSince1970
import platform.darwin.NSObject

@OptIn(ExperimentalForeignApi::class)
private fun String.hexToNsData(): NSData {
    val clean = trim().lowercase()
    val bytes = ByteArray(clean.length / 2) { i ->
        clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
    }
    return bytes.usePinned { pinned ->
        NSData.create(bytes = pinned.addressOf(0), length = bytes.size.toULong())
    }
}

private var peripheralManager: CBPeripheralManager? = null
private var peripheralDelegate: NSObject? = null
private var centralManager: CBCentralManager? = null
private var centralDelegate: NSObject? = null

actual fun flightNearbySupported(): Boolean = true

actual fun startFlightNearbyAdvertising(tokenHex: String, onStatus: (NearbyRadioStatus) -> Unit) {
    stopFlightNearbyAdvertising()
    val serviceUuid = CBUUID.UUIDWithString(FlightNearbyProtocol.SERVICE_UUID)
    val charUuid = CBUUID.UUIDWithString(FlightNearbyProtocol.TOKEN_CHARACTERISTIC_UUID)
    val tokenData = tokenHex.hexToNsData()

    val delegate = object : NSObject(), CBPeripheralManagerDelegateProtocol {
        override fun peripheralManagerDidUpdateState(peripheral: CBPeripheralManager) {
            when (peripheral.state) {
                CBManagerStatePoweredOn -> {
                    val characteristic = CBMutableCharacteristic(
                        type = charUuid,
                        properties = CBCharacteristicPropertyRead,
                        value = tokenData,
                        permissions = CBAttributePermissionsReadable,
                    )
                    val service = CBMutableService(type = serviceUuid, primary = true)
                    service.setCharacteristics(listOf(characteristic))
                    peripheral.addService(service)
                    // Advertise ONLY service UUID — zero name, route, or account identity.
                    peripheral.startAdvertising(mapOf(CBAdvertisementDataServiceUUIDsKey to listOf(serviceUuid)))
                    onStatus(NearbyRadioStatus.ACTIVE)
                }
                CBManagerStatePoweredOff -> onStatus(NearbyRadioStatus.BLUETOOTH_OFF)
                CBManagerStateUnauthorized -> onStatus(NearbyRadioStatus.PERMISSION_DENIED)
                CBManagerStateUnsupported -> onStatus(NearbyRadioStatus.UNSUPPORTED)
                else -> Unit
            }
        }
    }
    peripheralDelegate = delegate
    peripheralManager = CBPeripheralManager(delegate = delegate, queue = null)
}

actual fun stopFlightNearbyAdvertising() {
    peripheralManager?.stopAdvertising()
    peripheralManager?.removeAllServices()
    peripheralManager = null
    peripheralDelegate = null
}

actual fun startFlightNearbyScanning(
    onHostFound: (DiscoveredNearbyHost) -> Unit,
    onStatus: (NearbyRadioStatus) -> Unit,
) {
    stopFlightNearbyScanning()
    val serviceUuid = CBUUID.UUIDWithString(FlightNearbyProtocol.SERVICE_UUID)
    val delegate = object : NSObject(), CBCentralManagerDelegateProtocol {
        override fun centralManagerDidUpdateState(central: CBCentralManager) {
            when (central.state) {
                CBManagerStatePoweredOn -> {
                    central.scanForPeripheralsWithServices(listOf(serviceUuid), options = null)
                    onStatus(NearbyRadioStatus.ACTIVE)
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
            // Host discovery confirmed by service UUID; full token read happens on explicit GATT connect
            // during physical device validation without leaking any identity or signal-strength inference.
            val nowMs = (NSDate().timeIntervalSince1970 * 1000.0).toLong()
            val uuidHex = didDiscoverPeripheral.identifier.UUIDString.replace("-", "").lowercase().take(32)
            onHostFound(DiscoveredNearbyHost(uuidHex, nowMs))
        }
    }
    centralDelegate = delegate
    centralManager = CBCentralManager(delegate = delegate, queue = null)
}

actual fun stopFlightNearbyScanning() {
    centralManager?.stopScan()
    centralManager = null
    centralDelegate = null
}
