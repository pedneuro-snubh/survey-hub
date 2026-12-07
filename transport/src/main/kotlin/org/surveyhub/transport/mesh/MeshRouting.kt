package org.surveyhub.transport.mesh

import org.surveyhub.protocol.Beacon

/** Mesh tuning, mapped from `mesh` in config/clinic.json (see docs/MESH.md). */
data class MeshParams(
    /** A node farther than this many hops from the Hub advertises no route. */
    val maxHops: Int = 4,
    /** Most relayed blobs a tablet holds; when full it stops collecting (nothing is lost). */
    val relayQueueLimit: Int = 200,
    /** A neighbour's advertised route counts for this long after its last beacon. */
    val routeTtlMillis: Long = 60_000L,
    /** Testing aid: ignore the Hub's beacon below this RSSI (dBm). null = off. */
    val ignoreHubBelowRssi: Int? = null,
    /** How long a relay keeps passing a Hub acknowledgement outward. */
    val ackTtlMillis: Long = 30 * 60_000L,
)

/** A node's distance to the Hub and the neighbour it reaches it through. */
data class Route(val hops: Int, val via: Int) {
    val reachable: Boolean get() = hops != Beacon.NO_ROUTE

    companion object {
        val NONE = Route(Beacon.NO_ROUTE, Beacon.NO_ROUTE)
    }
}

/**
 * Distance-vector routing from overheard beacons. Each beacon says "I am
 * `hops` from the Hub, via `via`". A node's own route is one more than its
 * best fresh neighbour, ignoring neighbours that route through it (so two
 * tablets never point at each other) and anything past [MeshParams.maxHops].
 *
 * Routes expire after [MeshParams.routeTtlMillis] without a beacon, so a
 * tablet that leaves (battery, walked out of range) stops attracting traffic
 * within a minute. Stale counting-up after a loss stops at maxHops.
 */
class NeighborTable(private val self: Int, private val params: MeshParams) {
    private data class Heard(val hops: Int, val via: Int, val at: Long)

    private val heard = HashMap<Int, Heard>()

    @Synchronized
    fun observe(beacon: Beacon, rssi: Int, now: Long) {
        if (beacon.deviceId == self) return
        val floor = params.ignoreHubBelowRssi
        if (beacon.deviceId == Beacon.HUB_ID && floor != null && rssi < floor) return
        heard[beacon.deviceId] = Heard(beacon.hops, beacon.via, now)
    }

    @Synchronized
    fun forget(deviceId: Int) {
        heard.remove(deviceId)
    }

    @Synchronized
    fun route(now: Long): Route {
        heard.entries.removeAll { now - it.value.at > params.routeTtlMillis }
        val best = heard.entries
            .filter { (_, h) -> h.hops != Beacon.NO_ROUTE && h.via != self }
            .minWithOrNull(compareBy<Map.Entry<Int, Heard>>({ it.value.hops }, { it.key }))
            ?: return Route.NONE
        val hops = best.value.hops + 1
        return if (hops > params.maxHops) Route.NONE else Route(hops, best.key)
    }
}
