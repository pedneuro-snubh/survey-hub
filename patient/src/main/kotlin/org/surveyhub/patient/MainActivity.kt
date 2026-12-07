package org.surveyhub.patient

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.ui.res.stringResource
import org.surveyhub.core.config.AppConfig
import org.surveyhub.core.db.RosterPatientEntity
import org.surveyhub.core.db.SurveyHubDatabase
import org.surveyhub.protocol.TxnIdGenerator

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val db = PatientDb.get(this)
        if (org.surveyhub.core.ble.BlePermissions.ensure(this) && PatientProvisioning.isProvisioned(this)) {
            PatientBleService.start(this) // advertise + serve once this tablet has an id
        }
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    PatientRoot(db)
                }
            }
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (org.surveyhub.core.ble.BlePermissions.bluetoothGranted(this) && PatientProvisioning.isProvisioned(this)) {
            PatientBleService.start(this)
        }
    }

    override fun onStart() {
        super.onStart()
        // Re-arm the pin request whenever the app comes back from stopped (screen
        // wake, returning from launcher) — so a patient's accidental gesture-unpin
        // self-heals, but declining the system dialog doesn't loop it (the dialog
        // only pauses, never stops, this activity).
        askedToPin = false
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // Kiosk: ask Android to pin this app (plain screen pinning: the app holds
        // no admin/device-owner privilege, so a force-stop or reboot always clears
        // it). The system shows a one-tap confirm; staff unpin via the staff menu,
        // which suppresses re-asking until relaunch. Focus gain is the trigger (not
        // onResume): after a screen wake the resume happens pre-focus and the
        // system drops an unfocused pin request on the floor (verified on-device).
        if (hasFocus && !askedToPin && !KioskPin.suppressed &&
            PatientProvisioning.isProvisioned(this) && !isAppPinned(this)
        ) {
            askedToPin = true
            try {
                startLockTask()
            } catch (_: RuntimeException) {
                askedToPin = false // transient (e.g. task not yet frontmost); retry on next focus gain
            }
        }
    }

    private var askedToPin = false
}

/** Staff opt-out: unpinning from the staff menu stops the auto re-pin until app relaunch. */
internal object KioskPin {
    var suppressed = false
}

/** True while this task is screen-pinned (lock task) — pure query, no privilege. */
private fun isAppPinned(context: android.content.Context): Boolean {
    val am = context.getSystemService(android.content.Context.ACTIVITY_SERVICE) as android.app.ActivityManager
    return am.lockTaskModeState != android.app.ActivityManager.LOCK_TASK_MODE_NONE
}

@Composable
private fun PatientRoot(db: SurveyHubDatabase) {
    val context = LocalContext.current
    val config = remember { AppConfig.get(context) }
    var deviceId by remember { mutableStateOf(PatientProvisioning.deviceId(context)) }

    if (deviceId !in PatientProvisioning.MIN_ID..config.clinic.patientTablets) {
        DeviceIdPicker(config.clinic.patientTablets, onPick = { id ->
            PatientProvisioning.setDeviceId(context, id)
            PatientBleService.start(context)
            deviceId = id
        })
        return
    }

    var session by remember { mutableStateOf<PatientSession?>(null) }
    val current = session
    if (current == null) {
        LoginScreen(db, config, deviceId, onLoggedIn = { session = it })
    } else {
        val bridge = remember(current) {
            KioskBridge(
                db, deviceId, current, TxnIdGenerator(deviceId),
                clock = { System.currentTimeMillis() },
                onGoHome = { session = null }, // final "Done" → back to login for the next patient
            )
        }
        var web by remember(current) { mutableStateOf<android.webkit.WebView?>(null) }
        AndroidView(
            factory = { buildSurveyWebView(context, bridge).also { web = it } },
            modifier = Modifier.fillMaxSize(),
        )
        // Hardware/gesture back goes to the previous survey and never leaves
        // the kiosk mid-survey.
        BackHandler(enabled = true) {
            web?.evaluateJavascript("window.shBack && window.shBack()", null)
        }
    }
}

/** "2026-07-16" → "2026-07-16" (ISO is unambiguous in every locale); "" → "no date". */
@Composable
private fun dateLabel(iso: String): String = iso.ifBlank { stringResource(R.string.date_unknown) }

/** Staff menu (PIN-gated): tablet number, current patient list, manual sync, screen pinning. */
@Composable
private fun AdminDialog(db: SurveyHubDatabase, config: AppConfig, deviceId: Int, onClose: () -> Unit) {
    var authed by remember { mutableStateOf(false) }
    var pin by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var syncing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val activity = LocalContext.current as? android.app.Activity
    val res = LocalContext.current.resources

    // Live patient list: staff can watch it change the moment a sync lands.
    val rosterRows by remember(db) { db.roster().observeByOrder() }.collectAsState(initial = emptyList<RosterPatientEntity>())
    AlertDialog(
        onDismissRequest = onClose,
        confirmButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.close)) } },
        title = { Text(stringResource(if (authed) R.string.staff_title else R.string.staff_auth_title)) },
        text = {
            if (!authed) {
                Column {
                    OutlinedTextField(
                        value = pin,
                        onValueChange = { pin = it; status = "" },
                        label = { Text(stringResource(R.string.pin)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        visualTransformation = PasswordVisualTransformation(),
                    )
                    Button(onClick = {
                        if (pin == config.clinic.adminPin) authed = true else status = res.getString(R.string.wrong_pin)
                    }, modifier = Modifier.padding(top = 8.dp)) { Text(stringResource(R.string.ok)) }
                    if (status.isNotEmpty()) Text(status, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp))
                }
            } else {
                Column {
                    Text(stringResource(R.string.tablet_number, deviceId), style = MaterialTheme.typography.titleMedium)
                    val dates = rosterRows.map { it.clinicDate }.distinct().sorted()
                    Text(
                        if (rosterRows.isEmpty()) stringResource(R.string.roster_empty)
                        else stringResource(R.string.roster_info, rosterRows.size, dates.map { dateLabel(it) }.joinToString(" / ")),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    LazyColumn(Modifier.padding(top = 8.dp).fillMaxWidth().heightIn(max = 280.dp)) {
                        dates.forEach { d ->
                            val group = rosterRows.filter { it.clinicDate == d }
                            item(key = "h$d") {
                                Text(
                                    stringResource(R.string.roster_group, dateLabel(d), group.size),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(top = 6.dp, bottom = 2.dp),
                                )
                            }
                            items(group, key = { "$d/${it.patientId}" }) { p ->
                                Text("${p.patientId}  ${p.name}", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                    Button(
                        enabled = !syncing,
                        onClick = {
                            scope.launch {
                                syncing = true
                                status = res.getString(R.string.syncing)
                                PatientSync.requestRoster()
                                val v = withTimeoutOrNull(20_000) { PatientSync.synced.first() }
                                syncing = false
                                status = res.getString(if (v != null) R.string.sync_ok else R.string.sync_failed)
                            }
                        },
                        modifier = Modifier.padding(top = 12.dp),
                    ) { Text(stringResource(if (syncing) R.string.syncing else R.string.sync_now)) }
                    // Screen-pin control, so staff never need the system unpin gesture.
                    var pinned by remember { mutableStateOf(activity?.let { isAppPinned(it) } ?: false) }
                    TextButton(
                        onClick = {
                            try {
                                if (pinned) {
                                    KioskPin.suppressed = true // staff exit: no auto re-pin
                                    activity?.stopLockTask()
                                } else {
                                    KioskPin.suppressed = false
                                    activity?.startLockTask()
                                }
                            } catch (_: IllegalStateException) {
                                // already in the requested state; fall through to re-read
                            }
                            pinned = activity?.let { isAppPinned(it) } ?: false
                        },
                        modifier = Modifier.padding(top = 4.dp),
                    ) { Text(stringResource(if (pinned) R.string.unpin else R.string.pin_screen)) }
                    if (status.isNotEmpty()) Text(status, modifier = Modifier.padding(top = 8.dp))
                }
            }
        },
    )
}

/** First run: pick this tablet's number. Persisted; shown once per install. */
@Composable
private fun DeviceIdPicker(tablets: Int, onPick: (Int) -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(stringResource(R.string.pick_tablet_title), style = MaterialTheme.typography.headlineSmall)
        Text(stringResource(R.string.pick_tablet_hint, tablets), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp))
        LazyColumn(Modifier.padding(top = 8.dp)) {
            items((PatientProvisioning.MIN_ID..tablets).toList()) { id ->
                Button(onClick = { onPick(id) }, modifier = Modifier.padding(top = 16.dp).fillMaxWidth()) {
                    Text(stringResource(R.string.tablet_n, id), style = MaterialTheme.typography.titleLarge)
                }
            }
        }
    }
}

@Composable
private fun LoginScreen(db: SurveyHubDatabase, config: AppConfig, deviceId: Int, onLoggedIn: (PatientSession) -> Unit) {
    var patientId by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var showAdmin by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val res = LocalContext.current.resources

    if (showAdmin) AdminDialog(db, config, deviceId, onClose = { showAdmin = false })

    // Sync check at a glance: dates and head-counts only (no names); full
    // lists stay behind the staff PIN.
    val roster by remember(db) { db.roster().observeByOrder() }.collectAsState(initial = emptyList<RosterPatientEntity>())
    val counts = roster.groupingBy { it.clinicDate }.eachCount().toSortedMap()
    val rosterSummary = if (roster.isEmpty()) stringResource(R.string.roster_none)
        else stringResource(R.string.roster_summary, counts.entries.map { (d, n) -> stringResource(R.string.roster_date_count, dateLabel(d), n) }.joinToString(" · "))

    Box(Modifier.fillMaxSize()) {
        TextButton(onClick = { showAdmin = true }, modifier = Modifier.align(Alignment.TopEnd).padding(8.dp)) {
            Text(stringResource(R.string.staff))
        }
        Text(
            stringResource(R.string.tablet_status, deviceId, rosterSummary),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.outline,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp),
        )
        Column(
            modifier = Modifier.fillMaxSize().padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(stringResource(R.string.login_title), style = MaterialTheme.typography.headlineSmall)
            OutlinedTextField(
                value = patientId,
                onValueChange = { patientId = it; error = null },
                label = { Text(stringResource(R.string.patient_id)) },
                singleLine = true,
                modifier = Modifier.padding(top = 24.dp),
            )
            Button(
                onClick = {
                    scope.launch {
                        val patient = db.roster().lookupByPatientId(patientId.trim())
                        when {
                            patient == null -> error = res.getString(R.string.patient_not_found)
                            else -> PatientSession.forPatient(patient, config)?.let(onLoggedIn)
                                ?: run { error = res.getString(R.string.unknown_survey_set, patient.surveySet) }
                        }
                    }
                },
                modifier = Modifier.padding(top = 16.dp),
            ) { Text(stringResource(R.string.start)) }
            error?.let { Text(it, modifier = Modifier.padding(top = 16.dp), color = MaterialTheme.colorScheme.error) }
        }
    }
}
