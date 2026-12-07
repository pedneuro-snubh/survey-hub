package org.surveyhub.transport

import org.surveyhub.transport.mesh.Route

import org.surveyhub.protocol.Beacon

/** Patient tablet ids start at 1 (0 is the Hub); the top id is `patientTablets` in clinic.json. */
const val MIN_PATIENT_ID = 1

/** Default number of patient tablets when no configuration is given. */
const val DEFAULT_PATIENT_TABLETS = 4

/**
 * Pure beacon/scan-decision logic, split out from the Android services so it can
 * be unit-tested on the JVM. No radios, no Room — just the flag semantics.
 */

/** Patient side: what beacon should this tablet advertise given its Room state? */
object PatientBeaconPolicy {
    /**
     * @param hasPending any submission still PENDING or DELIVERING (un-acked).
     * @param rosterVersion the locally-applied roster version (0 = never provisioned).
     */
    fun beacon(
        deviceId: Int,
        hasPending: Boolean,
        rosterVersion: Int,
        forceStale: Boolean = false,
        route: Route = Route.NONE,
    ): Beacon {
        var flags = 0
        if (hasPending) flags = flags or Beacon.FLAG_HAS_PENDING_DATA
        // Version 0 = never provisioned; forceStale = admin manual-sync request.
        if (rosterVersion == 0 || forceStale) flags = flags or Beacon.FLAG_ROSTER_STALE
        return Beacon(deviceId, flags, rosterVersion, route.hops, route.via)
    }
}

/** Hub side: is this beacon worth connecting to right now? */
object HubServicePolicy {
    /**
     * Service a peripheral when it has data to drain or a stale roster, and it
     * isn't a non-patient id or still inside its post-session cooldown.
     */
    fun shouldService(
        beacon: Beacon,
        hubRosterVersion: Int,
        millisSinceLastServiced: Long,
        cooldownMillis: Long,
        patientTablets: Int = DEFAULT_PATIENT_TABLETS,
    ): Boolean {
        if (beacon.deviceId !in MIN_PATIENT_ID..patientTablets) return false
        if (millisSinceLastServiced < cooldownMillis) return false
        return hasWork(beacon, hubRosterVersion)
    }

    /** True if the beacon signals pending data or a roster version differing from the Hub's. */
    fun hasWork(beacon: Beacon, hubRosterVersion: Int): Boolean {
        // `!=` (not `<`): the Hub is authoritative, and a Hub reset can leave a Patient
        // holding a higher stale version — that still needs a resync.
        val rosterStale = !sameRosterVersion(beacon.rosterVersion, hubRosterVersion) ||
            (beacon.flags and Beacon.FLAG_ROSTER_STALE) != 0
        val hasData = (beacon.flags and Beacon.FLAG_HAS_PENDING_DATA) != 0
        return rosterStale || hasData
    }
}

/**
 * The beacon carries the roster version in one byte, so compare modulo 256.
 * Not `<`: the Hub is authoritative, and a reset Hub restarts its counter.
 */
fun sameRosterVersion(beaconVersion: Int, version: Int): Boolean =
    (beaconVersion and 0xFF) == (version and 0xFF)
