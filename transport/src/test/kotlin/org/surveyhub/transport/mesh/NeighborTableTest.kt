package org.surveyhub.transport.mesh

import org.surveyhub.protocol.Beacon
import org.surveyhub.transport.BeaconCodec
import kotlin.test.Test
import kotlin.test.assertEquals

class NeighborTableTest {
    private val params = MeshParams(maxHops = 3, routeTtlMillis = 10_000L, ignoreHubBelowRssi = -70)
    private fun b(id: Int, hops: Int, via: Int = 0) = Beacon(id, 0, 1, hops, via)

    @Test
    fun hearing_the_hub_is_one_hop() {
        val t = NeighborTable(5, params)
        t.observe(b(0, 0), rssi = -50, now = 0)
        assertEquals(Route(1, 0), t.route(0))
    }

    @Test
    fun picks_the_shortest_then_lowest_id() {
        val t = NeighborTable(5, params)
        t.observe(b(3, 2, via = 1), -50, 0)
        t.observe(b(2, 1), -50, 0)
        t.observe(b(1, 1), -50, 0)
        assertEquals(Route(2, 1), t.route(0))
    }

    @Test
    fun never_routes_through_a_neighbour_that_routes_through_us() {
        val t = NeighborTable(5, params)
        t.observe(b(2, 1, via = 5), -50, 0)
        assertEquals(Route.NONE, t.route(0))
    }

    @Test
    fun routes_expire() {
        val t = NeighborTable(5, params)
        t.observe(b(0, 0), -50, 0)
        assertEquals(Route.NONE, t.route(10_001))
    }

    @Test
    fun caps_at_max_hops() {
        val t = NeighborTable(5, params)
        t.observe(b(2, 3, via = 1), -50, 0)
        assertEquals(Route.NONE, t.route(0))
    }

    @Test
    fun weak_hub_signal_ignored_for_desk_tests() {
        val t = NeighborTable(5, params)
        t.observe(b(0, 0), rssi = -80, now = 0)
        assertEquals(Route.NONE, t.route(0))
    }

    @Test
    fun beacon_codec_round_trips_route_and_reads_old_3_byte_beacons() {
        val beacon = Beacon(7, Beacon.FLAG_HAS_PENDING_DATA, 200, hops = 2, via = 3)
        assertEquals(beacon, BeaconCodec.fromServiceData(BeaconCodec.toServiceData(beacon)))
        assertEquals(Beacon(7, 1, 9), BeaconCodec.fromServiceData(byteArrayOf(7, 1, 9)))
    }
}
