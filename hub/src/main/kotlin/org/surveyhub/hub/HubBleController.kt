package org.surveyhub.hub

import android.util.Log
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.surveyhub.core.crypto.SealedChannel
import org.surveyhub.core.db.SurveyHubDatabase
import org.surveyhub.core.db.toProtocol
import org.surveyhub.protocol.Beacon
import org.surveyhub.protocol.Roster
import org.surveyhub.protocol.encodeCbor
import org.surveyhub.transport.Central
import org.surveyhub.transport.HubServicePolicy
import org.surveyhub.transport.HubSession
import org.surveyhub.transport.Phy

/**
 * The Hub's scan→drain loop. One peripheral is serviced at a time (scan stops
 * on the first serviceable beacon, then we connect — matching the bring-up path
 * proven on-device), then a per-device cooldown lets the Patient re-advertise a
 * fresh beacon before we consider it again. A beacon is only serviced when
 * [HubServicePolicy] says it carries work (pending data or a stale roster), so
 * the loop is self-limiting: it goes quiet once every tablet is drained and
 * current.
 */
class HubBleController(
    private val db: SurveyHubDatabase,
    private val central: Central,
    private val channel: SealedChannel,
    private val patientTablets: Int = org.surveyhub.transport.DEFAULT_PATIENT_TABLETS,
    private val phy: Phy = Phy.LE_2M,
    private val cooldownMillis: Long = 3_000L,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    private val lastServiced = HashMap<Int, Long>()

    suspend fun run() {
        while (currentCoroutineContext().isActive) {
            // Re-read per beacon, not per iteration: an idle scan can block for
            // hours, and a roster import during it must take effect immediately
            // (reading it once would leave every tablet unserviced and the
            // sync panel showing a false all-clear).
            var hubVersion = db.meta().rosterVersion() ?: 0
            val beacon = try {
                // Recycle the scan periodically even when idle: a Bluetooth stack
                // restart kills the registered scanner WITHOUT onScanFailed, so an
                // un-recycled first{} would wait forever on a dead registration.
                // Re-issuing startScan on the fresh stack self-heals within a cycle.
                withTimeoutOrNull(SCAN_RECYCLE_MS) {
                    central.scan().first { r ->
                        // Dashboard "Refresh": drop cooldowns so every tablet is eligible now.
                        if (TabletStatus.consumeRefresh()) lastServiced.clear()
                        hubVersion = db.meta().rosterVersion() ?: 0
                        TabletStatus.report(r.beacon, hubVersion, clock())
                        HubServicePolicy.shouldService(
                            beacon = r.beacon,
                            hubRosterVersion = hubVersion,
                            millisSinceLastServiced = sinceLastServiced(r.beacon.deviceId),
                            cooldownMillis = cooldownMillis,
                            patientTablets = patientTablets,
                        )
                    }
                }?.beacon ?: continue
            } catch (e: Exception) {
                Log.w(TAG, "scan failed: $e")
                delay(1_000L)
                continue
            }
            // Hard cap per session: BLE callbacks are not guaranteed to arrive (a
            // handshake that stalls after link-up would otherwise hang this serial
            // loop and stop every other tablet from syncing). A healthy session is
            // seconds; on timeout the connect path closes its gatt and we rescan —
            // the beacon still carries the work, so nothing is skipped.
            runCatching { withTimeout(SESSION_TIMEOUT_MS) { runSession(beacon, hubVersion) } }
                .onFailure { Log.w(TAG, "session dev=${beacon.deviceId} failed: $it") }
            lastServiced[beacon.deviceId] = clock()
            delay(cooldownMillis)
        }
    }

    private fun sinceLastServiced(deviceId: Int): Long =
        clock() - (lastServiced[deviceId] ?: Long.MIN_VALUE / 2)

    private suspend fun runSession(beacon: Beacon, hubVersion: Int) {
        HubSession.run(
            central = central,
            beacon = beacon,
            hubRosterVersion = hubVersion,
            rosterProvider = { channel.seal(encodeCbor(currentRoster())) },
            ingest = { blob -> HubIngest.ingest(db, channel, blob) },
            phy = phy,
        )
        Log.i(TAG, "session done: ${tabletLabel(beacon.deviceId)}")
    }

    private suspend fun currentRoster(): Roster =
        Roster(
            version = db.meta().rosterVersion() ?: 0,
            // Full per-date roster: login looks up by id date-agnostically, and the
            // tablet admin screen shows each date's list for visual verification.
            patients = db.roster().all().map { it.toProtocol() },
        )

    private companion object {
        const val TAG = "HubBle"

        /** Generous vs. the observed worst case (~10 s for a full roster+drain). */
        const val SESSION_TIMEOUT_MS = 60_000L

        /** Idle-scan restart cadence — bounds deafness after a silent scanner death. */
        const val SCAN_RECYCLE_MS = 5 * 60_000L
    }
}
