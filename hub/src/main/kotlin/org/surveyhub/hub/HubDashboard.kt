package org.surveyhub.hub

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.surveyhub.core.dashboard.Dashboard
import org.surveyhub.core.dashboard.RosterStatus
import org.surveyhub.core.db.SurveyHubDatabase
import androidx.compose.ui.res.stringResource
import org.surveyhub.core.config.AppConfig
import org.surveyhub.core.survey.ItemType
import org.surveyhub.core.survey.SurveyDefinition
import org.surveyhub.core.survey.SurveyScoring
import org.surveyhub.core.survey.pick
import org.surveyhub.transport.MIN_PATIENT_ID

private val GREEN = Color(0xFF2E7D32)
private val AMBER = Color(0xFFF9A825)
private val GREY = Color(0xFF9E9E9E)

/**
 * Clinician dashboard, three levels deep:
 *   1. the selected day's roster: every patient in file order, with a status
 *      light (green = all surveys in, amber = some, grey = none) and per-survey
 *      chips; a ◀ date ▶ navigator (defaults to today).
 *   2. tap a patient → each survey with its scores.
 *   3. tap a survey → every item with its labelled answer.
 * Everything survey-specific comes from the survey definitions, so a new
 * survey shows up here with no code change. Reactive: Room flows.
 */
@Composable
fun HubDashboard(db: SurveyHubDatabase, modifier: Modifier = Modifier) {
    val config = AppConfig.get(LocalContext.current)
    val roster by remember(db) { db.roster().observeByOrder() }.collectAsState(initial = emptyList())
    val subs by remember(db) { db.submissions().observeAll() }.collectAsState(initial = emptyList())

    // Only dates with a roster loaded are navigable (sorted; one dashboard page each).
    val rosterDates = remember(roster) {
        roster.map { it.clinicDate }.filter { it.isNotEmpty() }.distinct().sorted()
    }
    // Selected date is always one of rosterDates. Default: today if present, else
    // nearest past date, else earliest. Re-pick if the current selection drops out.
    var date by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(rosterDates) {
        date = if (rosterDates.isEmpty()) null
        else if (date in rosterDates) date
        else {
            val today = LocalDate.now().toString()
            if (today in rosterDates) today
            else rosterDates.filter { it <= today }.maxOrNull() ?: rosterDates.first()
        }
    }
    val selected = date

    // Clinician filter (several clinicians on one date). The pick is persisted
    // so a mid-clinic app restart keeps the view; it doesn't apply on dates
    // with a single clinician.
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("hub_dashboard", android.content.Context.MODE_PRIVATE) }
    val clinicians = remember(roster, selected) {
        roster.filter { it.clinicDate == selected }.map { it.clinician }.distinct()
    }
    var clinicianSel by remember { mutableStateOf(prefs.getString("clinician", null)) }
    val clinician = clinicianSel?.takeIf { clinicians.size > 1 && it in clinicians }

    val rows = remember(roster, subs, selected, clinician) {
        if (selected == null) emptyList() else RosterStatus.build(config.surveys, roster, subs, selected, clinician = clinician)
    }

    var patientId by remember { mutableStateOf<String?>(null) }
    var surveyCode by remember { mutableStateOf<String?>(null) }
    val row = rows.firstOrNull { it.patientId == patientId }
    val survey = row?.surveys?.firstOrNull { it.surveyCode == surveyCode }

    when {
        row != null && survey != null ->
            SurveyDetail(config, "${row.patientId} ${row.name} · ${survey.surveyCode}", survey, modifier) { surveyCode = null }
        row != null ->
            PatientDetail(config, row, modifier, onBack = { patientId = null }, onSurvey = { surveyCode = it })
        else ->
            RosterListScreen(
                db, config, selected, rosterDates, rows, modifier,
                clinicians = clinicians, clinician = clinician,
                onClinician = { d ->
                    clinicianSel = d
                    prefs.edit().apply { if (d == null) remove("clinician") else putString("clinician", d) }.apply()
                },
                onDate = { date = it }, onPick = { patientId = it },
            )
    }
}

// ── Level 1: the day's roster with status lights ─────────────────────────────
@Composable
private fun RosterListScreen(
    db: SurveyHubDatabase,
    config: AppConfig,
    date: String?,
    rosterDates: List<String>,
    rows: List<RosterStatus.Row>,
    modifier: Modifier,
    clinicians: List<String>,
    clinician: String?,
    onClinician: (String?) -> Unit,
    onDate: (String) -> Unit,
    onPick: (String) -> Unit,
) {
    Column(modifier) {
        RosterChangeAlert(db)
        ImportProblemAlert()
        TabletSyncRow(config.clinic.patientTablets)
        if (date == null) {
            Text(
                stringResource(R.string.no_roster),
                Modifier.padding(16.dp),
                style = MaterialTheme.typography.bodyMedium,
            )
            return
        }
        val idx = rosterDates.indexOf(date)
        val today = LocalDate.now().toString()
        // date navigator — steps only through dates that have a roster
        Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            TextButton(onClick = { onDate(rosterDates[idx - 1]) }, enabled = idx > 0) { Text("◀") }
            Text(date, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = { onDate(rosterDates[idx + 1]) }, enabled = idx < rosterDates.size - 1) { Text("▶") }
            if (date != today && today in rosterDates) TextButton(onClick = { onDate(today) }) { Text(stringResource(R.string.today)) }
        }
        // Clinician chips: only on dates with several clinicians.
        if (clinicians.size > 1) {
            Row(
                Modifier.fillMaxWidth().padding(bottom = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            ) {
                FilterChip(selected = clinician == null, onClick = { onClinician(null) }, label = { Text(stringResource(R.string.all)) })
                clinicians.forEach { d ->
                    FilterChip(
                        selected = clinician == d,
                        onClick = { onClinician(d) },
                        label = { Text(d.ifEmpty { stringResource(R.string.unassigned) }) },
                    )
                }
            }
        }
        Text(stringResource(R.string.day_n_of, idx + 1, rosterDates.size), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(bottom = 2.dp))
        val done = rows.count { it.status == RosterStatus.Status.DONE }
        Text(stringResource(R.string.patients_done, rows.size, done), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(bottom = 6.dp))
        LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(rows, key = { it.patientId }) { r ->
                Card(Modifier.fillMaxWidth().clickable { onPick(r.patientId) }) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(11.dp).background(statusColor(r.status), CircleShape))
                        Spacer(Modifier.width(8.dp))
                        Text(r.patientId, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.width(6.dp))
                        Text(r.name, style = MaterialTheme.typography.bodyMedium)
                        Spacer(Modifier.width(14.dp))
                        Text(
                            chipsLine(config, r),
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

private fun statusColor(s: RosterStatus.Status) = when (s) {
    RosterStatus.Status.DONE -> GREEN
    RosterStatus.Status.PARTIAL -> AMBER
    RosterStatus.Status.NONE -> GREY
}

// ── "roster changed, not applied" banner + actionable dialog ─────────────────
// The popup itself carries an "Apply now" button that runs the import at once,
// so nobody has to hunt through ⚙ Settings. Dismissing keeps the banner, and
// tapping the banner reopens the dialog.
@Composable
private fun RosterChangeAlert(db: SurveyHubDatabase) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pending by RosterImportStatus.pendingChange.collectAsState()
    var dismissedSig by remember { mutableStateOf<String?>(null) }
    var applying by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    val sig = pending ?: return

    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        shape = MaterialTheme.shapes.small,
        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp).clickable { dismissedSig = null },
    ) {
        Text(
            stringResource(R.string.roster_changed_banner),
            color = MaterialTheme.colorScheme.onErrorContainer,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
        )
    }
    if (dismissedSig != sig) {
        AlertDialog(
            onDismissRequest = { if (!applying) dismissedSig = sig },
            confirmButton = {
                TextButton(enabled = !applying, onClick = {
                    scope.launch {
                        applying = true
                        failure = null
                        val r = runCatching { RosterImporter(context, db).applyFromImports() }.getOrNull()
                        applying = false
                        if (r is RosterImporter.Result.Imported) {
                            dismissedSig = sig // pendingChange is cleared by the importer → banner goes too
                        } else {
                            failure = RosterImportStatus.message.value ?: context.getString(R.string.apply_failed)
                        }
                    }
                }) { Text(stringResource(if (applying) R.string.applying else R.string.apply_now)) }
            },
            title = { Text(stringResource(R.string.roster_changed_title)) },
            text = {
                Column {
                    Text(stringResource(R.string.roster_changed_body))
                    failure?.let {
                        Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp))
                    }
                }
            },
        )
    }
}

// ── "some files could not be read" banner + auto popup ───────────────────────
// The nasty case is PARTIAL failure: the apply reports success, the red
// change banner clears, and one file's patients are simply absent. This banner
// (backed by persisted state, so it survives restarts) stays until a clean
// re-apply; the popup re-opens on each new problem set / app start.
@Composable
private fun ImportProblemAlert() {
    val problems by RosterImportStatus.problems.collectAsState()
    var dismissedFor by remember { mutableStateOf<List<String>?>(null) }
    if (problems.isEmpty()) return

    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        shape = MaterialTheme.shapes.small,
        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp).clickable { dismissedFor = null },
    ) {
        Text(
            stringResource(R.string.problems_banner, problems.size),
            color = MaterialTheme.colorScheme.onErrorContainer,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
        )
    }
    if (dismissedFor != problems) {
        AlertDialog(
            onDismissRequest = { dismissedFor = problems },
            confirmButton = { TextButton(onClick = { dismissedFor = problems }) { Text(stringResource(R.string.ok)) } },
            title = { Text(stringResource(R.string.problems_title)) },
            text = {
                Column {
                    problems.forEach { p ->
                        Text("• $p", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(bottom = 4.dp))
                    }
                    Text(
                        stringResource(R.string.problems_body),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            },
        )
    }
}

// ── per-tablet sync chips + Refresh ──────────────────────────────────────────
@Composable
private fun TabletSyncRow(tabletCount: Int) {
    val tablets by TabletStatus.tablets.collectAsState()
    // Ticking clock so freshness decays even without new beacons.
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(5_000); now = System.currentTimeMillis() } }

    val states = (MIN_PATIENT_ID..tabletCount).map { id ->
        val t = tablets[id]
        when {
            t == null || now - t.lastSeenMs > SEEN_TIMEOUT_MS -> id to "–" // silent / out of range
            t.stale || t.hasPending -> id to "⏳"                          // syncs on next pass
            else -> id to "✓"                                              // current + drained
        }
    }
    val synced = states.count { it.second == "✓" }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.tablets_synced, synced, states.size), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
        Spacer(Modifier.width(10.dp))
        states.forEach { (id, sym) ->
            Text(
                "$id$sym",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold,
                color = when (sym) {
                    "✓" -> GREEN
                    "⏳" -> AMBER
                    else -> GREY
                },
                modifier = Modifier.padding(end = 8.dp),
            )
        }
        Spacer(Modifier.weight(1f))
        TextButton(onClick = { TabletStatus.requestRefresh() }) { Text(stringResource(R.string.refresh)) }
    }
}

private const val SEEN_TIMEOUT_MS = 120_000L

/** "✓PDSS 15  ✓HA-DAYS ⚠  CSHQ": done surveys get ✓ and their headline score; pending ones are bare. */
private fun chipsLine(config: AppConfig, r: RosterStatus.Row): String {
    if (r.assigned.isEmpty() && r.surveys.isEmpty()) return "—"
    val codes = if (r.assigned.isNotEmpty()) r.assigned else r.surveys.map { it.surveyCode }
    return codes.joinToString("   ") { code ->
        val res = r.surveys.firstOrNull { it.surveyCode == code } ?: return@joinToString code
        val def = config.surveys.survey(code)
        // Headline = a score whose key starts with "total" (e.g. "total", "total_difficulties").
        val headline = def?.scores?.firstOrNull { it.key.startsWith("total") }?.key?.let { res.score[it] }
        val warn = if (def != null && SurveyScoring.violatedConstraints(def, res.answers).isNotEmpty()) "⚠" else ""
        listOfNotNull("✓$code", headline?.toString()).joinToString(" ") + warn
    }
}

// ── Level 2: per-survey scores ───────────────────────────────────────────────
@Composable
private fun PatientDetail(
    config: AppConfig,
    row: RosterStatus.Row,
    modifier: Modifier,
    onBack: () -> Unit,
    onSurvey: (String) -> Unit,
) {
    Column(modifier) {
        val tablet = if (row.deviceId > 0) " · " + stringResource(R.string.tablet_label, row.deviceId) else ""
        BackRow("${row.patientId} ${row.name}$tablet", onBack)
        if (row.surveys.isEmpty()) {
            Text(stringResource(R.string.no_submissions), Modifier.padding(12.dp))
            return@Column
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(row.surveys, key = { it.surveyCode }) { s ->
                Card(Modifier.fillMaxWidth().clickable { onSurvey(s.surveyCode) }) {
                    Column(Modifier.padding(12.dp)) {
                        val def = config.surveys.survey(s.surveyCode)
                        Text(def?.title?.pick(uiLang()) ?: s.surveyCode, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                        Text(scoreLine(def, s), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 2.dp))
                    }
                }
            }
        }
    }
}

/** The app's current UI language ("en", "ko", ...), used to pick survey text. */
@Composable
private fun uiLang(): String = LocalContext.current.resources.configuration.locales[0].language

@Composable
private fun scoreLine(def: SurveyDefinition?, s: Dashboard.SurveyResult): String {
    val lang = uiLang()
    val scores = if (def == null || def.scores.isEmpty() || s.score.isEmpty()) {
        stringResource(R.string.no_scores)
    } else {
        def.scores.joinToString(" · ") { r -> "${r.label.pick(lang).ifEmpty { r.key }} ${s.score[r.key] ?: "–"}" }
    }
    val over = def?.let { SurveyScoring.violatedConstraints(it, s.answers) }.orEmpty()
    return if (over.isEmpty()) scores else scores + "  " + stringResource(R.string.check_limits, over.joinToString(", ") { it.label.pick(lang).ifEmpty { it.id } })
}

// ── Level 3: per-item answers ────────────────────────────────────────────────
@Composable
private fun SurveyDetail(config: AppConfig, title: String, s: Dashboard.SurveyResult, modifier: Modifier, onBack: () -> Unit) {
    val def = config.surveys.survey(s.surveyCode)
    val lang = uiLang()
    Column(modifier) {
        BackRow(title, onBack)
        Text(scoreLine(def, s), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(bottom = 6.dp))
        LazyColumn(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (def == null) {
                items(s.answers.values.entries.toList()) { (k, v) -> QRow(k, v.ifBlank { "—" }) }
            } else {
                def.sections.forEach { section ->
                    section.title.pick(lang).takeIf { it.isNotEmpty() }?.let { t ->
                        item(key = "s-${section.id}") {
                            Text(t, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 6.dp))
                        }
                    }
                    items(section.items.filter { it.type != ItemType.NOTE }, key = { "i-${it.id}" }) { item ->
                        val label = listOf(item.number, item.text.pick(lang)).filter { it.isNotEmpty() }.joinToString(" ").ifEmpty { "#${item.id}" }
                        QRow(label, SurveyScoring.label(def, item.id, s.answers[item.id], lang).ifEmpty { "—" })
                    }
                    item(key = "d-${section.id}") { HorizontalDivider(Modifier.padding(vertical = 4.dp)) }
                }
            }
        }
    }
}

@Composable
private fun QRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f).padding(end = 8.dp))
        Text(value, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun BackRow(title: String, onBack: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = onBack) { Text(stringResource(R.string.back)) }
        Text(title, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
    }
}
