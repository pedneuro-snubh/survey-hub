package org.surveyhub.hub

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicBoolean
import org.surveyhub.core.crypto.SealedChannel
import org.surveyhub.transport.BleCentral

/**
 * Runs the Hub's scan→drain loop ([HubBleController]) as a long-lived
 * `connectedDevice` foreground service, so submissions are collected from the
 * Patient tablets continuously regardless of what is on screen.
 * The Hub's device id for sealing is 0 (patient tablets are 1..N).
 */
class HubBleService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val started = AtomicBoolean(false)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(
            NOTIF_ID,
            notification(),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
        )
        // Run the scan/drain loop exactly once — repeated onStartCommand
        // (MainActivity restart, START_STICKY redelivery) must not spawn
        // competing scan/connect loops.
        if (started.compareAndSet(false, true)) {
            val db = HubDb.get(this)
            val channel = SealedChannel(HUB_DEVICE_ID, db)
            val central = BleCentral(applicationContext)
            scope.launch {
                // Unkillable: an uncaught error (Room, BLE binder) must not end the
                // loop silently while the service still looks healthy from outside.
                while (isActive) {
                    runCatching { HubBleController(db, central, channel, org.surveyhub.core.config.AppConfig.get(applicationContext).clinic.patientTablets).run() }
                        .onFailure { Log.w("HubBle", "scan loop died, restarting: $it") }
                    delay(2_000L)
                }
            }
            startExportWatch(db)
            startAutoExport(db)
            if (org.surveyhub.core.config.AppConfig.get(applicationContext).clinic.mesh.enabled) startMeshBeacon(db)
        }
        return START_STICKY
    }

    /**
     * Relay mesh: the Hub advertises a hops-0 beacon so tablets in range know
     * they are one hop away and start relaying for the rest (docs/MESH.md).
     * Advertise-only; tablets never connect to the Hub.
     */
    private fun startMeshBeacon(db: org.surveyhub.core.db.SurveyHubDatabase) {
        val peripheral = org.surveyhub.transport.BlePeripheral(applicationContext)
        scope.launch {
            var advertised: org.surveyhub.protocol.Beacon? = null
            while (isActive) {
                runCatching {
                    val beacon = org.surveyhub.protocol.Beacon(
                        deviceId = org.surveyhub.protocol.Beacon.HUB_ID, flags = 0,
                        rosterVersion = db.meta().rosterVersion() ?: 0,
                        hops = 0, via = org.surveyhub.protocol.Beacon.HUB_ID,
                    )
                    if (beacon != advertised) {
                        peripheral.stopAdvertising()
                        peripheral.startAdvertising(beacon)
                        advertised = beacon
                    }
                }.onFailure { Log.w("HubBle", "mesh beacon failed, retrying: $it"); advertised = null }
                delay(10_000L)
            }
        }
    }

    /**
     * Poll the working folder: exports/ for a removed day-folder → purge that
     * day; imports/ for files that differ from the last-applied roster → raise
     * the dashboard's "apply the roster" flag (import itself stays manual).
     */
    private fun startExportWatch(db: org.surveyhub.core.db.SurveyHubDatabase) {
        val exportWatcher = ExportWatcher(applicationContext, db)
        scope.launch(Dispatchers.IO) {
            while (isActive) {
                runCatching { exportWatcher.pollOnce() }
                runCatching {
                    val sig = RosterImporter.signature(applicationContext)
                    RosterImportStatus.pendingChange.value =
                        sig?.takeIf { it.isNotEmpty() && it != RosterImporter.appliedSignature(applicationContext) }
                }
                delay(POLL_MS)
            }
        }
    }

    /** Rewrite exports/<date>/ whenever ingest settles (debounced), if a folder is set. */
    private fun startAutoExport(db: org.surveyhub.core.db.SurveyHubDatabase) {
        val exporter = HubExportController(db, org.surveyhub.core.config.AppConfig.get(applicationContext))
        scope.launch(Dispatchers.IO) {
            while (isActive) {
                runCatching {
                    runAutoExport(db, exporter)
                }.onFailure { Log.w("HubExport", "export watch died, restarting: $it") }
                delay(5_000L)
            }
        }
    }

    private suspend fun runAutoExport(
        db: org.surveyhub.core.db.SurveyHubDatabase,
        exporter: HubExportController,
    ) {
        db.submissions().observeAll().collectLatest { subs ->
            delay(EXPORT_DEBOUNCE_MS) // collectLatest cancels this on a fresh drain → coalesce
            val tree = WorkFolder.treeUri(applicationContext) ?: return@collectLatest
            // Every date that has data, not just today: a drain can deliver fills
            // for a past clinic day (e.g. a tablet that was out of range for a
            // few days), and that day's folder must refresh too.
            // A purged date has no rows here, so it is never recreated.
            val zone = ZoneId.systemDefault()
            val dates = subs.mapTo(sortedSetOf()) {
                Instant.ofEpochMilli(it.completedAt).atZone(zone).toLocalDate().toString()
            }
            for (date in dates) {
                runCatching { exporter.exportToTree(applicationContext, tree, date) }
                    .onFailure { Log.w("HubExport", "auto-export $date failed: $it") }
            }
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun notification(): Notification {
        val mgr = getSystemService(NotificationManager::class.java)
        mgr.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "SurveyHub BLE", NotificationManager.IMPORTANCE_LOW),
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("SurveyHub Hub")
            .setContentText(getString(R.string.notif_text))
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setOngoing(true)
            .build()
    }

    companion object {
        const val HUB_DEVICE_ID = 0
        private const val CHANNEL_ID = "surveyhub_ble"
        private const val NOTIF_ID = 1
        private const val POLL_MS = 15_000L          // roster-folder poll cadence
        private const val EXPORT_DEBOUNCE_MS = 3_000L // coalesce a burst of drains into one export

        fun start(context: Context) {
            context.startForegroundService(Intent(context, HubBleService::class.java))
        }
    }
}
