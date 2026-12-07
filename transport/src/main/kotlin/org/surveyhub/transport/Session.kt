package org.surveyhub.transport

import org.surveyhub.protocol.Beacon

/**
 * One Hub-driven GATT session against a discovered beacon: push the roster if
 * the Patient's is stale, drain pending submissions, then ACK. Kept transport-
 * level and blob-opaque — the concrete roster/ingest/ack byte production is the
 * Hub app's job. This is the orchestration the handshake test exercises
 * over [LoopbackTransport].
 */
object HubSession {

    suspend fun run(
        central: Central,
        beacon: Beacon,
        hubRosterVersion: Int,
        rosterProvider: suspend () -> ByteArray,
        ingest: suspend (submissionBlob: ByteArray) -> ByteArray,
        phy: Phy = Phy.LE_2M,
    ) {
        val conn = central.connect(beacon.deviceId, phy)
        try {
            // Push whenever the Patient's version differs from the Hub's — the Hub is
            // the sole roster authority, so a mismatch in either direction means resync.
            // (`!=` not `<`: a Hub reinstall/reset restarts its version counter, so a
            // Patient can legitimately hold a *higher* stale version.)
            val rosterStale = !sameRosterVersion(beacon.rosterVersion, hubRosterVersion) ||
                (beacon.flags and Beacon.FLAG_ROSTER_STALE) != 0
            if (rosterStale) {
                conn.write(Characteristic.ROSTER, rosterProvider())
            }
            if ((beacon.flags and Beacon.FLAG_HAS_PENDING_DATA) != 0) {
                val submissions = conn.read(Characteristic.SUBMISSION)
                val ack = ingest(submissions)
                conn.write(Characteristic.ACK, ack)
            }
        } finally {
            conn.disconnect()
        }
    }
}
