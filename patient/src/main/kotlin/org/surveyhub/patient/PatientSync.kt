package org.surveyhub.patient

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * Bridges the staff "Sync now" button to the running [PatientBleController].
 * A Patient can't pull a roster (it's a peripheral); instead it advertises
 * `FLAG_ROSTER_STALE` to *ask* the Hub to push on the next connection. Manual
 * sync forces that flag on — even when versions match — until a roster write
 * lands, covering the case where an earlier BLE push didn't reach the tablet.
 */
object PatientSync {

    @Volatile
    var forceStale: Boolean = false
        private set

    private val _requests = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val requests = _requests.asSharedFlow()

    /** Emits the roster version each time a roster write lands — lets the admin UI confirm a sync. */
    private val _synced = MutableSharedFlow<Int>(extraBufferCapacity = 4, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val synced = _synced.asSharedFlow()

    /** Admin requested a re-sync: advertise STALE so the Hub re-pushes the roster. */
    fun requestRoster() {
        forceStale = true
        _requests.tryEmit(Unit)
    }

    /** A roster write landed → stop forcing the stale flag and notify any waiter. */
    fun onRosterApplied(version: Int) {
        forceStale = false
        _synced.tryEmit(version)
    }
}
