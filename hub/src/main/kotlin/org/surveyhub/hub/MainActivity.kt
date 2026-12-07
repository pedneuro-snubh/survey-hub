package org.surveyhub.hub

import androidx.compose.ui.res.stringResource
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import org.surveyhub.core.config.AppConfig
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.surveyhub.core.db.SurveyHubDatabase

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val db = HubDb.get(this)
        // scan/drain + auto import/export, continuous (once Bluetooth is permitted)
        if (org.surveyhub.core.ble.BlePermissions.ensure(this)) HubBleService.start(this)
        RosterImporter.restoreProblems(this) // re-arm the unreadable-file warning
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) { HubRoot(db) }
            }
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (org.surveyhub.core.ble.BlePermissions.bluetoothGranted(this)) HubBleService.start(this)
    }

    override fun onStart() {
        super.onStart()
        // Re-arm after each stop cycle (screen wake / app re-entry) so an
        // accidental unpin self-heals; declining the system dialog only pauses
        // the activity, so it can't loop.
        askedToPin = false
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // Kiosk: same plain screen pinning as the patient app (no device admin).
        // Focus gain is the trigger — after a screen wake, onResume runs pre-focus
        // and the system silently drops unfocused pin requests. Staff unpin via
        // ⚙ Settings, which suppresses re-asking until relaunch. USB file access
        // from a PC (imports/exports) is unaffected by pinning.
        if (hasFocus && !askedToPin && !HubKioskPin.suppressed && !isAppPinned(this)) {
            askedToPin = true
            try {
                startLockTask()
            } catch (_: RuntimeException) {
                askedToPin = false // transient; retry on next focus gain
            }
        }
    }

    private var askedToPin = false
}

/** Staff opt-out: unpinning via ⚙ Settings stops the auto re-pin until app relaunch. */
internal object HubKioskPin {
    var suppressed = false
}

/** True while this task is screen-pinned (lock task) — pure query, no privilege. */
private fun isAppPinned(context: android.content.Context): Boolean {
    val am = context.getSystemService(android.content.Context.ACTIVITY_SERVICE) as android.app.ActivityManager
    return am.lockTaskModeState != android.app.ActivityManager.LOCK_TASK_MODE_NONE
}

@Composable
private fun HubRoot(db: SurveyHubDatabase) {
    var admin by remember { mutableStateOf(false) }
    var askPin by remember { mutableStateOf(false) }
    if (askPin) PinDialog(onOk = { askPin = false; admin = true }, onCancel = { askPin = false })
    if (admin) AdminScreen(db, onBack = { admin = false }) else DashboardScreen(onAdmin = { askPin = true })
}

/** Staff PIN (clinic.json → adminPin) before the settings screen. */
@Composable
private fun PinDialog(onOk: () -> Unit, onCancel: () -> Unit) {
    val config = AppConfig.get(LocalContext.current)
    var pin by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.settings_title)) },
        text = {
            Column {
                OutlinedTextField(
                    value = pin,
                    onValueChange = { pin = it; wrong = false },
                    label = { Text(stringResource(R.string.pin)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    visualTransformation = PasswordVisualTransformation(),
                )
                if (wrong) Text(stringResource(R.string.wrong_pin), color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp))
            }
        },
        confirmButton = { TextButton(onClick = { if (pin == config.clinic.adminPin) onOk() else wrong = true }) { Text(stringResource(R.string.ok)) } },
        dismissButton = { TextButton(onClick = onCancel) { Text(stringResource(R.string.close)) } },
    )
}

/** Clinician view: the live dashboard only. Import/export live in Settings. */
@Composable
internal fun DashboardScreen(onAdmin: () -> Unit) {
    val db = HubDb.get(LocalContext.current)
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.dashboard_title), style = MaterialTheme.typography.titleLarge)
            TextButton(onClick = onAdmin) { Text(stringResource(R.string.settings)) }
        }
        HubDashboard(db, modifier = Modifier.fillMaxWidth().weight(1f).padding(top = 8.dp))
    }
}

/** Staff view: work folder, roster import, manual export, tablet sync check. */
@Composable
internal fun AdminScreen(db: SurveyHubDatabase, onBack: () -> Unit) {
    val context = LocalContext.current
    val config = AppConfig.get(context)
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("") }
    var folder by remember { mutableStateOf(WorkFolder.label(context)) }

    LaunchedEffect(Unit) {
        val count = db.roster().all().size
        val version = db.meta().rosterVersion() ?: 0
        status = if (count == 0) context.getString(R.string.roster_none_version, version)
            else context.getString(R.string.roster_count, count, version)
    }

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        WorkFolder.setTree(context, uri)
        folder = WorkFolder.label(context)
        status = context.getString(R.string.folder_set)
        // Export current data right away; new deliveries auto-export after this.
        scope.launch {
            runCatching { HubExportController(db, config).exportToTree(context, uri, LocalDate.now().toString()) }
        }
    }

    Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text(stringResource(R.string.to_dashboard)) }
            Text(stringResource(R.string.settings_title), style = MaterialTheme.typography.titleMedium)
        }
        // Top item by design: the on-the-spot "did the roster reach every
        // tablet" check, used after carrying the Hub over to the tablets.
        TabletSyncSection(db)
        Text(stringResource(R.string.work_folder, folder), modifier = Modifier.padding(top = 16.dp))
        Text(stringResource(R.string.work_folder_hint), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
        val importStatus by RosterImportStatus.message.collectAsState()
        importStatus?.let {
            val warn = it.startsWith("⚠")
            Text(
                stringResource(R.string.roster_status, it),
                color = if (warn) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        Button(onClick = { folderPicker.launch(null) }, modifier = Modifier.padding(top = 16.dp)) { Text(stringResource(R.string.choose_folder)) }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 24.dp)) {
            Button(onClick = { scope.launch { RosterImporter(context, db).applyFromImports() } }) { Text(stringResource(R.string.apply_roster)) }
            Button(onClick = {
                scope.launch {
                    val tree = WorkFolder.treeUri(context)
                    status = if (tree == null) {
                        context.getString(R.string.choose_folder_first)
                    } else try {
                        val n = HubExportController(db, config).exportToTree(context, tree, LocalDate.now().toString())
                        context.getString(R.string.export_done, LocalDate.now().toString(), n)
                    } catch (e: Exception) {
                        context.getString(R.string.export_failed, e.message ?: e.toString())
                    }
                }
            }) { Text(stringResource(R.string.export_now)) }
        }
        Text(status, modifier = Modifier.padding(top = 20.dp))
        // Screen-pin control (kiosk), same behaviour as the patient app.
        val activity = context as? android.app.Activity
        var pinned by remember { mutableStateOf(activity?.let { isAppPinned(it) } ?: false) }
        TextButton(
            onClick = {
                try {
                    if (pinned) {
                        HubKioskPin.suppressed = true // staff exit: no auto re-pin
                        activity?.stopLockTask()
                    } else {
                        HubKioskPin.suppressed = false
                        activity?.startLockTask()
                    }
                } catch (_: IllegalStateException) {
                    // already in the requested state; fall through to re-read
                }
                pinned = activity?.let { isAppPinned(it) } ?: false
            },
            modifier = Modifier.padding(top = 12.dp),
        ) { Text(stringResource(if (pinned) R.string.unpin else R.string.pin_screen)) }
    }
}
