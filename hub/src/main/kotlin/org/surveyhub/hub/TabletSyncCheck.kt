package org.surveyhub.hub

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import org.surveyhub.core.db.SurveyHubDatabase
import org.surveyhub.core.config.AppConfig
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import org.surveyhub.transport.MIN_PATIENT_ID

/**
 * Top item of ⚙ Settings: on-the-spot roster propagation check. The Hub usually gets
 * its roster while docked far from the patient tablets; after carrying it
 * over, one tap clears the scan cooldowns and shows a live per-tablet
 * checklist built ONLY from beacons heard after the tap — a stale ✓ (or –)
 * remembered from minutes ago can't fake a confirmation. ✓ means the tablet
 * advertises the Hub's current roster version; un-drained submissions are a
 * side note, not a blocker. BLE is patient-advertises → hub-connects, so a
 * silent tablet can't be woken from here — its row says to wake its screen.
 */

enum class TabletSyncState { WAITING, SILENT, PUSHING, DONE }

/** Pure per-tablet row state; only beacons heard after [sweepStartMs] count. */
fun tabletSyncState(
    tab: TabletStatus.Tab?,
    sweepStartMs: Long,
    hubVersion: Int,
    nowMs: Long,
): TabletSyncState = when {
    tab == null || tab.lastSeenMs < sweepStartMs ->
        if (nowMs - sweepStartMs < SILENT_AFTER_MS) TabletSyncState.WAITING else TabletSyncState.SILENT
    tab.rosterVersion == hubVersion -> TabletSyncState.DONE
    else -> TabletSyncState.PUSHING
}

/** "2025-01-08","2025-01-06" → "2025-01-06, 2025-01-08" for the dialog (ISO dates read the same in every locale). */
fun shortDatesLine(clinicDates: Collection<String>): String =
    clinicDates.filter { it.length >= 10 }.distinct().sorted().joinToString(", ")

/**
 * Idle tablets can advertise slowly (tens of seconds on some devices while
 * charging with the screen off), so a short fuse would cry wolf: the hint
 * appears only after this, in amber not red, and the row still flips ✓ when the beacon arrives.
 */
const val SILENT_AFTER_MS = 30_000L

@Composable
fun TabletSyncSection(db: SurveyHubDatabase) {
    var open by remember { mutableStateOf(false) }
    Button(onClick = { open = true }, modifier = Modifier.fillMaxWidth().padding(top = 20.dp)) {
        Text(stringResource(R.string.sync_check), style = MaterialTheme.typography.titleMedium)
    }
    Text(
        stringResource(R.string.sync_check_hint),
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.padding(top = 4.dp),
    )
    if (open) TabletSyncDialog(db, onClose = { open = false })
}

@Composable
private fun TabletSyncDialog(db: SurveyHubDatabase, onClose: () -> Unit) {
    // Opening the dialog IS the sweep: drop cooldowns so every tablet is
    // eligible on its next beacon, and only trust beacons from now on.
    val startMs = remember {
        TabletStatus.requestRefresh()
        System.currentTimeMillis()
    }
    val tablets by TabletStatus.tablets.collectAsState()
    var now by remember { mutableStateOf(startMs) }
    var hubVersion by remember { mutableStateOf(-1) }
    var datesLine by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        datesLine = shortDatesLine(db.roster().all().map { it.clinicDate })
        // Re-read the version each tick: a roster apply mid-sweep must move the goalpost.
        while (true) {
            hubVersion = db.meta().rosterVersion() ?: 0
            now = System.currentTimeMillis()
            delay(1_000)
        }
    }

    val tabletCount = AppConfig.get(LocalContext.current).clinic.patientTablets
    val rows = (MIN_PATIENT_ID..tabletCount).map { id ->
        Triple(id, tablets[id], tabletSyncState(tablets[id], startMs, hubVersion, now))
    }
    val done = rows.count { it.third == TabletSyncState.DONE }
    val complete = hubVersion >= 0 && done == rows.size
    // Versions drive the ✓ logic but stay internal: staff think in clinic
    // dates, so the dialog talks dates only.
    val rosterLabel = if (datesLine.isNotEmpty()) stringResource(R.string.latest_list_dates, datesLine) else stringResource(R.string.latest_list)

    AlertDialog(
        onDismissRequest = onClose,
        confirmButton = { TextButton(onClick = onClose) { Text(stringResource(if (complete) R.string.ok else R.string.close)) } },
        title = {
            Text(
                if (complete) stringResource(R.string.sync_complete_title, done, rows.size) else stringResource(R.string.sync_running_title),
                color = if (complete) SYNC_GREEN else Color.Unspecified,
                fontWeight = FontWeight.Bold,
            )
        },
        text = {
            Column {
                Text(
                    if (complete) stringResource(R.string.sync_complete_body, rosterLabel)
                    else stringResource(R.string.sync_running_body, rosterLabel),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (complete) SYNC_GREEN else Color.Unspecified,
                    fontWeight = if (complete) FontWeight.Bold else FontWeight.Normal,
                )
                Spacer(Modifier.height(12.dp))
                rows.forEach { (id, tab, state) ->
                    val (label, color) = when (state) {
                        TabletSyncState.DONE ->
                            stringResource(if (tab?.hasPending == true) R.string.sync_done_receiving else R.string.sync_done) to SYNC_GREEN
                        TabletSyncState.PUSHING ->
                            stringResource(R.string.sync_pushing) to SYNC_AMBER
                        TabletSyncState.WAITING ->
                            stringResource(R.string.sync_waiting) to SYNC_GREY
                        TabletSyncState.SILENT ->
                            stringResource(R.string.sync_silent) to SYNC_AMBER
                    }
                    Row(Modifier.padding(vertical = 4.dp)) {
                        Text(stringResource(R.string.tablet_label, id), fontWeight = FontWeight.Bold, modifier = Modifier.width(90.dp))
                        Text(label, color = color, fontWeight = FontWeight.Bold)
                    }
                }
                if (!complete) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        stringResource(R.string.sync_progress, done, rows.size, ((now - startMs) / 1000).toInt()),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
    )
}

private val SYNC_GREEN = Color(0xFF2E7D32)
private val SYNC_AMBER = Color(0xFFF9A825)
private val SYNC_GREY = Color(0xFF9E9E9E)
