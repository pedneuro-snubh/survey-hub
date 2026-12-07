package org.surveyhub.transport

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertisingSet
import android.bluetooth.le.AdvertisingSetCallback
import android.bluetooth.le.AdvertisingSetParameters
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.ParcelUuid
import android.util.Log
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import org.surveyhub.protocol.Beacon
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import android.bluetooth.le.ScanResult as BleScanResult

private const val TAG = "BleTransport"

private fun primaryPhy(phy: Phy) = when (phy) {
    Phy.LE_CODED -> BluetoothDevice.PHY_LE_CODED
    else -> BluetoothDevice.PHY_LE_1M // primary must be 1M or Coded (never 2M)
}

private fun secondaryPhy(phy: Phy) = when (phy) {
    Phy.LE_1M -> BluetoothDevice.PHY_LE_1M
    Phy.LE_2M -> BluetoothDevice.PHY_LE_2M
    Phy.LE_CODED -> BluetoothDevice.PHY_LE_CODED
}

/**
 * Real BLE peripheral (Patient): extended-advertises the beacon via
 * `startAdvertisingSet`. GATT server (roster-write / submission-read /
 * ack-write) is filled in the next milestone.
 */
class BlePeripheral(context: Context) : Peripheral {
    private val appContext = context.applicationContext
    private val adapter = context.getSystemService(BluetoothManager::class.java).adapter
    private var activeCallback: AdvertisingSetCallback? = null
    private var gattServer: GattServerHost? = null

    @SuppressLint("MissingPermission")
    override suspend fun startAdvertising(beacon: Beacon, phy: Phy): Unit =
        suspendCancellableCoroutine { cont ->
            val advertiser = adapter?.bluetoothLeAdvertiser
                ?: return@suspendCancellableCoroutine cont.resumeWithException(
                    IllegalStateException("no BluetoothLeAdvertiser (BT off?)"),
                )
            val params = AdvertisingSetParameters.Builder()
                .setLegacyMode(false)
                .setConnectable(true)
                .setScannable(false)
                .setInterval(AdvertisingSetParameters.INTERVAL_MEDIUM)
                .setTxPowerLevel(AdvertisingSetParameters.TX_POWER_HIGH)
                .setPrimaryPhy(primaryPhy(phy))
                .setSecondaryPhy(secondaryPhy(phy))
                .build()
            val data = AdvertiseData.Builder()
                .setIncludeDeviceName(false)
                .addServiceUuid(ParcelUuid(BleUuids.SERVICE))
                .addServiceData(ParcelUuid(BleUuids.SERVICE), BeaconCodec.toServiceData(beacon))
                .build()
            val cb = object : AdvertisingSetCallback() {
                override fun onAdvertisingSetStarted(set: AdvertisingSet?, txPower: Int, status: Int) {
                    if (status == ADVERTISE_SUCCESS) {
                        Log.i(TAG, "advertising started dev=${beacon.deviceId} txPower=$txPower")
                        if (cont.isActive) cont.resume(Unit)
                    } else if (cont.isActive) {
                        cont.resumeWithException(IllegalStateException("startAdvertisingSet status=$status"))
                    }
                }
            }
            activeCallback = cb
            advertiser.startAdvertisingSet(params, data, null, null, null, cb)
            cont.invokeOnCancellation { runCatching { advertiser.stopAdvertisingSet(cb) } }
        }

    @SuppressLint("MissingPermission")
    override suspend fun stopAdvertising() {
        val advertiser = adapter?.bluetoothLeAdvertiser ?: return
        activeCallback?.let { runCatching { advertiser.stopAdvertisingSet(it) } }
        activeCallback = null
    }

    override fun attachServer(server: GattServer) {
        gattServer?.close()
        gattServer = GattServerHost(appContext, server).also { it.open() }
    }

    /** Stop advertising and tear down the GATT server. Call when the owner is destroyed. */
    @SuppressLint("MissingPermission")
    fun close() {
        activeCallback?.let { cb -> runCatching { adapter?.bluetoothLeAdvertiser?.stopAdvertisingSet(cb) } }
        activeCallback = null
        gattServer?.close()
        gattServer = null
    }
}

/**
 * Real BLE central (Hub): scans for the service UUID and decodes each beacon's
 * service data. Connect + GATT client is the next milestone.
 */
class BleCentral(context: Context) : Central {
    private val appContext = context.applicationContext
    private val adapter = context.getSystemService(BluetoothManager::class.java).adapter

    /** deviceId -> the advertising device, populated while scanning so connect() can find it. */
    private val discovered = java.util.concurrent.ConcurrentHashMap<Int, android.bluetooth.BluetoothDevice>()

    @SuppressLint("MissingPermission")
    override fun scan(): Flow<ScanResult> = callbackFlow {
        val scanner = adapter?.bluetoothLeScanner
            ?: throw IllegalStateException("no BluetoothLeScanner (BT off?)")
        val filter = ScanFilter.Builder()
            .setServiceUuid(ParcelUuid(BleUuids.SERVICE))
            .build()
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .setLegacy(false) // receive extended advertisements
            .setPhy(ScanSettings.PHY_LE_ALL_SUPPORTED)
            .build()
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: BleScanResult) {
                val sd = result.scanRecord?.getServiceData(ParcelUuid(BleUuids.SERVICE)) ?: return
                if (sd.size >= BeaconCodec.SIZE) {
                    val beacon = BeaconCodec.fromServiceData(sd)
                    discovered[beacon.deviceId] = result.device
                    trySend(ScanResult(beacon, result.rssi))
                }
            }

            override fun onScanFailed(errorCode: Int) {
                close(IllegalStateException("scan failed: $errorCode"))
            }
        }
        Log.i(TAG, "scan starting")
        scanner.startScan(listOf(filter), settings, cb)
        awaitClose {
            Log.i(TAG, "scan stopping")
            runCatching { scanner.stopScan(cb) }
        }
    }

    override suspend fun connect(deviceId: Int, phy: Phy): GattConnection {
        val device = discovered[deviceId]
            ?: throw IllegalStateException("deviceId=$deviceId not seen in scan; scan before connecting")
        return BleGattConnection.open(appContext, device, deviceId, phy)
    }
}
