package org.surveyhub.transport.mesh

import kotlinx.coroutines.runBlocking
import org.surveyhub.protocol.Beacon
import org.surveyhub.protocol.Roster
import org.surveyhub.protocol.RosterPatient
import org.surveyhub.protocol.SubmissionBundle
import org.surveyhub.protocol.encodeCbor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * End-to-end mesh scenarios with no hardware: several tablets and a Hub on a
 * simulated radio, each tablet running the same [MeshNode] the app uses.
 * Hub = id 0. `link(a, b)` means a and b can hear each other.
 */
class MeshSimTest {

    @Test
    fun chain_delivers_from_three_hops_out_and_clears_every_tablet() = runBlocking<Unit> {
        // Hub — 1 — 2 — 3   (only neighbours hear each other)
        val sim = MeshSim()
        sim.link(0, 1); sim.link(1, 2); sim.link(2, 3)
        val far = listOf(sim.tablet(3).fill("P-1", "PDSS"), sim.tablet(3).fill("P-1", "SDQ"))
        val mid = sim.tablet(2).fill("P-2", "CSHQ")
        sim.tablet(1)

        sim.runUntil { sim.drained() }

        assertEquals((far + mid).map { it.txnId.key() }.toSet(), sim.hubDb.keys)
        assertEquals(listOf(1, 2, 3), (1..3).map { sim.tablet(it).node.route().hops })
        assertEquals(far.first(), sim.hubDb[far.first().txnId.key()]) // arrives intact
    }

    @Test
    fun roster_floods_outward_along_the_chain() = runBlocking<Unit> {
        val sim = MeshSim()
        sim.link(0, 1); sim.link(1, 2); sim.link(2, 3)
        (1..3).forEach { sim.tablet(it) }
        sim.runUntil { sim.tablets.values.all { it.rosterVersion == 1 } }

        sim.hubRoster = Roster(2, listOf(RosterPatient("P-9", "Ben Test", "child-under6")))
        sim.runUntil { sim.tablets.values.all { it.rosterVersion == 2 } }
    }

    @Test
    fun star_one_relay_serves_four_leaves() = runBlocking<Unit> {
        // Hub — 1, and 1 hears leaves 2..5, which cannot hear the Hub.
        val sim = MeshSim()
        sim.link(0, 1)
        val expected = (2..5).map { leaf -> sim.link(1, leaf); sim.tablet(leaf).fill("P-$leaf", "PDSS") }
        sim.tablet(1)

        sim.runUntil { sim.drained() }
        assertEquals(expected.map { it.txnId.key() }.toSet(), sim.hubDb.keys)
        (2..5).forEach { assertEquals(Route(2, 1), sim.tablet(it).node.route()) }
    }

    @Test
    fun relay_dropping_out_loses_nothing() = runBlocking<Unit> {
        // Relays 1 and 2 both hear the Hub; at first only 1 hears tablet 3.
        val sim = MeshSim()
        sim.link(0, 1); sim.link(0, 2); sim.link(1, 3)
        val s = sim.tablet(3).fill("P-1", "PDSS")
        sim.tablet(1); sim.tablet(2)

        // Relay 1 collects the survey (end of a tick, before the Hub's next
        // drain) and is switched off right then. Tablet 3 moves next to relay 2.
        sim.runUntil { sim.tablet(1).relayStore.size > 0 }
        assertTrue(sim.hubDb.isEmpty())
        sim.down += 1
        sim.link(2, 3)

        sim.runUntil { sim.tablet(3).own.isEmpty() }
        assertEquals(setOf(s.txnId.key()), sim.hubDb.keys)
        assertEquals(Route(2, 2), sim.tablet(3).node.route()) // re-routed via 2 once 1's route expired
    }

    @Test
    fun partition_holds_data_until_the_link_heals() = runBlocking<Unit> {
        val sim = MeshSim()
        sim.link(0, 1); sim.link(1, 2)
        sim.tablet(1)
        sim.run(3)
        sim.unlink(1, 2)
        val s = sim.tablet(2).fill("P-1", "PDSS")

        sim.run(10)
        assertTrue(sim.hubDb.isEmpty())
        assertEquals(Route.NONE, sim.tablet(2).node.route())
        assertEquals(1, sim.tablet(2).own.size) // still safe on the tablet

        sim.link(1, 2)
        sim.runUntil { sim.drained() }
        assertEquals(setOf(s.txnId.key()), sim.hubDb.keys)
    }

    @Test
    fun duplicates_through_two_relays_are_stored_once() = runBlocking<Unit> {
        val sim = MeshSim()
        sim.link(0, 1); sim.link(0, 2); sim.link(1, 3); sim.link(2, 3)
        sim.tablet(1); sim.tablet(2)
        val subs = (1..3).map { sim.tablet(3).fill("P-$it", "PDSS") }

        sim.runUntil { sim.drained() }
        assertEquals(subs.map { it.txnId.key() }.toSet(), sim.hubDb.keys)
        assertTrue(sim.hubReceived >= subs.size, "received ${sim.hubReceived}") // dupes may arrive …
        assertEquals(subs.size, sim.hubDb.size) // … but each is stored once
    }

    @Test
    fun beyond_max_hops_has_no_route_and_keeps_its_data() = runBlocking<Unit> {
        val sim = MeshSim(MeshParams(maxHops = 2, routeTtlMillis = 3_000L))
        sim.link(0, 1); sim.link(1, 2); sim.link(2, 3)
        sim.tablet(1); sim.tablet(2)
        val s = sim.tablet(3).fill("P-1", "PDSS")
        sim.run(10)
        assertEquals(Route.NONE, sim.tablet(3).node.route())
        // Tablet 2 (2 hops) may still collect from it: tablet 3 advertises NO_ROUTE,
        // which counts as farther out. Delivery works; 3 simply relays for nobody.
        sim.runUntil { sim.drained() }
        assertEquals(setOf(s.txnId.key()), sim.hubDb.keys)
    }

    @Test
    fun full_relay_queue_backs_off_but_everything_arrives() = runBlocking<Unit> {
        val sim = MeshSim(MeshParams(relayQueueLimit = 1, routeTtlMillis = 3_000L))
        sim.link(0, 1)
        val subs = (2..4).map { sim.link(1, it); sim.tablet(it).fill("P-$it", "PDSS") }
        sim.tablet(1)
        var peak = 0
        sim.runUntil { peak = maxOf(peak, sim.tablet(1).relayStore.size); sim.drained() }
        assertEquals(1, peak)
        assertEquals(subs.map { it.txnId.key() }.toSet(), sim.hubDb.keys)
    }

    @Test
    fun hub_rejects_a_forged_blob_but_keeps_the_rest() = runBlocking<Unit> {
        val sim = MeshSim()
        val good = sim.sealAs(1, encodeCbor(listOf(sim.tablet(1).fill("P-1", "PDSS"))))
        val forged = good.copyOf().also { it[it.size - 1] = (it.last() + 1).toByte() }
        val opened = Bundles.open(encodeCbor(SubmissionBundle(listOf(forged, good))), sim::open)
        assertEquals(1, opened.submissions.size)
        assertEquals(1, opened.rejectedBlobs)
    }

    @Test
    fun mesh_off_tablets_never_collect() = runBlocking<Unit> {
        val sim = MeshSim()
        val plain = MeshNode(9, sim.tablet(1), relayStore = null, seal = { it }, open = { it })
        assertFalse(plain.meshEnabled)
        assertEquals(Route.NONE, plain.route())
        assertFalse(plain.shouldCollect(Beacon(2, Beacon.FLAG_HAS_PENDING_DATA, 1)))
    }
}
