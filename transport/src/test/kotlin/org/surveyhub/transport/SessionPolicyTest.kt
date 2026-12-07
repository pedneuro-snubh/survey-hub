package org.surveyhub.transport

import org.surveyhub.protocol.Beacon
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SessionPolicyTest {

    // ---- PatientBeaconPolicy ----

    @Test
    fun `provisioned patient with nothing pending advertises clean beacon`() {
        val b = PatientBeaconPolicy.beacon(deviceId = 1, hasPending = false, rosterVersion = 5)
        assertEquals(Beacon(1, 0, 5), b)
    }

    @Test
    fun `pending data raises the pending flag`() {
        val b = PatientBeaconPolicy.beacon(deviceId = 2, hasPending = true, rosterVersion = 5)
        assertEquals(Beacon.FLAG_HAS_PENDING_DATA, b.flags)
    }

    @Test
    fun `never-provisioned patient (version 0) asks for a roster`() {
        val b = PatientBeaconPolicy.beacon(deviceId = 3, hasPending = false, rosterVersion = 0)
        assertEquals(Beacon.FLAG_ROSTER_STALE, b.flags)
        assertEquals(0, b.rosterVersion)
    }

    @Test
    fun `pending plus unprovisioned raises both flags`() {
        val b = PatientBeaconPolicy.beacon(deviceId = 4, hasPending = true, rosterVersion = 0)
        assertEquals(Beacon.FLAG_HAS_PENDING_DATA or Beacon.FLAG_ROSTER_STALE, b.flags)
    }

    // ---- HubServicePolicy.hasWork ----

    @Test
    fun `idle current patient has no work`() =
        assertFalse(HubServicePolicy.hasWork(Beacon(1, 0, 5), hubRosterVersion = 5))

    @Test
    fun `older roster version is work even with no flags`() =
        assertTrue(HubServicePolicy.hasWork(Beacon(1, 0, 4), hubRosterVersion = 5))

    @Test
    fun `higher patient version is work too (hub reset regressed its counter)`() =
        assertTrue(HubServicePolicy.hasWork(Beacon(1, 0, 3), hubRosterVersion = 1))

    @Test
    fun `pending flag is work`() =
        assertTrue(HubServicePolicy.hasWork(Beacon(1, Beacon.FLAG_HAS_PENDING_DATA, 5), 5))

    @Test
    fun `stale flag is work even at equal version`() =
        assertTrue(HubServicePolicy.hasWork(Beacon(1, Beacon.FLAG_ROSTER_STALE, 5), 5))

    // ---- HubServicePolicy.shouldService ----

    @Test
    fun `hub ignores its own id and out-of-range ids`() {
        val work = Beacon(0, Beacon.FLAG_HAS_PENDING_DATA, 0)
        assertFalse(HubServicePolicy.shouldService(work, 5, millisSinceLastServiced = 10_000, cooldownMillis = 3_000))
        val tooHigh = Beacon(9, Beacon.FLAG_HAS_PENDING_DATA, 0)
        assertFalse(HubServicePolicy.shouldService(tooHigh, 5, 10_000, 3_000))
    }

    @Test
    fun `cooldown suppresses re-servicing a just-drained device`() {
        val b = Beacon(1, Beacon.FLAG_HAS_PENDING_DATA, 5)
        assertFalse(HubServicePolicy.shouldService(b, 5, millisSinceLastServiced = 500, cooldownMillis = 3_000))
        assertTrue(HubServicePolicy.shouldService(b, 5, millisSinceLastServiced = 4_000, cooldownMillis = 3_000))
    }
}
