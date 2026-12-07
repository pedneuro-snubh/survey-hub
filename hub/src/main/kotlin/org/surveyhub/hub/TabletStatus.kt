package org.surveyhub.hub

import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.MutableStateFlow
import org.surveyhub.protocol.Beacon

/**
 * Live per-tablet sync state for the dashboard, fed from every beacon the
 * Hub's scanner hears (whether or not it gets serviced). Staff see at a
 * glance which tablets are nearby, current, and drained — and can hit
 * "Refresh" to clear service cooldowns so a tablet brought to the door syncs
 * on its very next beacon.
 */
object TabletStatus {

    data class Tab(
        val deviceId: Int,
        /** Roster version the tablet advertised. */
        val rosterVersion: Int,
        /** Tablet still holds un-drained submissions. */
        val hasPending: Boolean,
        /** Tablet's roster differs from the Hub's. */
        val stale: Boolean,
        val lastSeenMs: Long,
    )

    val tablets = MutableStateFlow<Map<Int, Tab>>(emptyMap())

    private val refreshRequested = AtomicBoolean(false)

    fun report(beacon: Beacon, hubRosterVersion: Int, nowMs: Long) {
        val tab = Tab(
            deviceId = beacon.deviceId,
            rosterVersion = beacon.rosterVersion,
            hasPending = beacon.flags and Beacon.FLAG_HAS_PENDING_DATA != 0,
            stale = beacon.rosterVersion != hubRosterVersion,
            lastSeenMs = nowMs,
        )
        tablets.value = tablets.value + (beacon.deviceId to tab)
    }

    /** Dashboard "Refresh": ask the scan loop to drop its per-device cooldowns. */
    fun requestRefresh() = refreshRequested.set(true)

    fun consumeRefresh(): Boolean = refreshRequested.getAndSet(false)
}
