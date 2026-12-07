package org.surveyhub.transport

import kotlinx.coroutines.flow.Flow
import org.surveyhub.protocol.Beacon

/**
 * BLE abstraction so both apps run end-to-end over an in-process
 * [LoopbackTransport] fake in JVM tests, with real BLE as one implementation
 * ([BlePeripheral]/[BleCentral]). Values crossing a [GattConnection] are opaque
 * sealed+CBOR blobs; framing to the MTU happens inside the transport.
 */

/** Preferred PHY. BLE requests it; the loopback ignores it. */
enum class Phy { LE_1M, LE_2M, LE_CODED }

/** The GATT characteristics of the SurveyHub service. */
enum class Characteristic {
    /** Hub -> Patient: push the roster. */
    ROSTER,

    /** Patient -> Hub: drain pending submissions. */
    SUBMISSION,

    /** Hub -> Patient: confirm ingested txn ids. */
    ACK,
}

data class ScanResult(val beacon: Beacon, val rssi: Int)

/**
 * Patient-side backing for the GATT server characteristics. The transport
 * invokes these when the Hub reads/writes; the real Patient app
 * implements them against Room.
 */
interface GattServer {
    suspend fun readSubmission(): ByteArray
    suspend fun writeRoster(value: ByteArray)
    suspend fun writeAck(value: ByteArray)
}

/** Peripheral role (Patient): advertise a beacon and host the GATT server. */
interface Peripheral {
    suspend fun startAdvertising(beacon: Beacon, phy: Phy = Phy.LE_1M)
    suspend fun stopAdvertising()
    fun attachServer(server: GattServer)
}

/** A live GATT connection held by the central. */
interface GattConnection {
    val deviceId: Int
    val mtu: Int
    suspend fun read(ch: Characteristic): ByteArray
    suspend fun write(ch: Characteristic, value: ByteArray)
    suspend fun disconnect()
}

/** Central role (Hub): scan for beacons and connect to a peripheral. */
interface Central {
    fun scan(): Flow<ScanResult>
    suspend fun connect(deviceId: Int, phy: Phy = Phy.LE_2M): GattConnection
}

/** Thrown when a transfer loses frames and cannot be reassembled (never silent). */
class TransferLostException(message: String) : Exception(message)
