package org.surveyhub.transport

import org.surveyhub.protocol.Beacon
import java.util.UUID

/** The SurveyHub GATT service + its three characteristics. */
object BleUuids {
    val SERVICE: UUID = UUID.fromString("0000feed-0000-1000-8000-00805f9b34fb")
    val ROSTER: UUID = UUID.fromString("0000fe01-0000-1000-8000-00805f9b34fb")
    val SUBMISSION: UUID = UUID.fromString("0000fe02-0000-1000-8000-00805f9b34fb")
    val ACK: UUID = UUID.fromString("0000fe03-0000-1000-8000-00805f9b34fb")

    fun of(ch: Characteristic): UUID = when (ch) {
        Characteristic.ROSTER -> ROSTER
        Characteristic.SUBMISSION -> SUBMISSION
        Characteristic.ACK -> ACK
    }
}

/**
 * Packs the beacon into a 5-byte service-data blob
 * `deviceId ‖ flags ‖ rosterVersion ‖ hops ‖ via` (1 byte each) carried under
 * [BleUuids.SERVICE] in the advertisement, and unpacks it on the scan side.
 * A 3-byte blob (no route fields) still decodes, with hops/via = NO_ROUTE.
 */
object BeaconCodec {
    /** Minimum decodable length. */
    const val SIZE = 3

    fun toServiceData(beacon: Beacon): ByteArray = byteArrayOf(
        beacon.deviceId.toByte(),
        beacon.flags.toByte(),
        beacon.rosterVersion.toByte(),
        beacon.hops.toByte(),
        beacon.via.toByte(),
    )

    fun fromServiceData(bytes: ByteArray): Beacon {
        require(bytes.size >= SIZE) { "beacon service-data too short: ${bytes.size}" }
        fun at(i: Int) = if (i < bytes.size) bytes[i].toInt() and 0xFF else Beacon.NO_ROUTE
        return Beacon(deviceId = at(0), flags = at(1), rosterVersion = at(2), hops = at(3), via = at(4))
    }
}
