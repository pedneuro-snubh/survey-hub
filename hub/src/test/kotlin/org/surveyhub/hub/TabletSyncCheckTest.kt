package org.surveyhub.hub

import kotlin.test.Test
import kotlin.test.assertEquals

class TabletSyncCheckTest {

    private fun tab(version: Int, seenMs: Long, pending: Boolean = false) =
        TabletStatus.Tab(
            deviceId = 1,
            rosterVersion = version,
            hasPending = pending,
            stale = false,
            lastSeenMs = seenMs,
        )

    @Test
    fun beacons_before_the_sweep_never_count() {
        // A ✓-worthy beacon heard 1 ms before the tap must not confirm anything.
        val state = tabletSyncState(tab(version = 7, seenMs = 999), sweepStartMs = 1_000, hubVersion = 7, nowMs = 2_000)
        assertEquals(TabletSyncState.WAITING, state)
    }

    @Test
    fun waiting_becomes_silent_after_grace_period() {
        val start = 1_000L
        assertEquals(
            TabletSyncState.WAITING,
            tabletSyncState(null, start, hubVersion = 7, nowMs = start + SILENT_AFTER_MS - 1),
        )
        assertEquals(
            TabletSyncState.SILENT,
            tabletSyncState(null, start, hubVersion = 7, nowMs = start + SILENT_AFTER_MS),
        )
    }

    @Test
    fun fresh_beacon_with_current_version_is_done_even_with_pending_data() {
        val state = tabletSyncState(tab(version = 7, seenMs = 1_500, pending = true), sweepStartMs = 1_000, hubVersion = 7, nowMs = 2_000)
        assertEquals(TabletSyncState.DONE, state)
    }

    @Test
    fun fresh_beacon_with_old_version_is_pushing() {
        val state = tabletSyncState(tab(version = 6, seenMs = 1_500), sweepStartMs = 1_000, hubVersion = 7, nowMs = 2_000)
        assertEquals(TabletSyncState.PUSHING, state)
    }

    @Test
    fun done_regresses_if_roster_reapplied_mid_sweep() {
        // A roster apply during the sweep bumps the hub version — the goalpost moves.
        val t = tab(version = 7, seenMs = 1_500)
        assertEquals(TabletSyncState.DONE, tabletSyncState(t, 1_000, hubVersion = 7, nowMs = 2_000))
        assertEquals(TabletSyncState.PUSHING, tabletSyncState(t, 1_000, hubVersion = 8, nowMs = 2_000))
    }

    @Test
    fun short_dates_line_formats_and_dedups() {
        assertEquals(
            "2026-08-06, 2026-08-11",
            shortDatesLine(listOf("2026-08-11", "2026-08-06", "2026-08-06")),
        )
        assertEquals("", shortDatesLine(emptyList()))
    }
}
