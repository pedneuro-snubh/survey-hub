package org.surveyhub.patient

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.IBinder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import org.surveyhub.core.crypto.SealedChannel
import org.surveyhub.core.db.DeliveryState
import org.surveyhub.transport.BleCentral
import org.surveyhub.transport.BlePeripheral
import org.surveyhub.core.config.AppConfig

/**
 * Keeps the Patient advertising + serving its GATT server for the whole time
 * the tablet is in clinic use, independent of which Activity is foregrounded.
 * A `connectedDevice` foreground service is the right lifetime here: the kiosk
 * must stay reachable while a patient fills in a survey and after they finish,
 * until the Hub drains it.
 */
class PatientBleService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val started = AtomicBoolean(false)
    private var peripheral: BlePeripheral? = null
    private var controller: PatientBleController? = null

    /** A Bluetooth stack restart silently kills the advertising set and GATT server. */
    private val btStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1) == BluetoothAdapter.STATE_ON) {
                controller?.onBluetoothReset()
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(
            NOTIF_ID,
            notification(),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
        )
        // Initialize the BLE stack exactly once. onStartCommand fires again on
        // every MainActivity (re)start and on START_STICKY redelivery; without
        // this guard each call would register another GATT server, and frames
        // from the competing servers' independent sealings reassemble into a
        // franken-blob → AEADBadTagException on the Hub.
        val deviceId = PatientProvisioning.deviceId(this)
        if (deviceId in PatientProvisioning.MIN_ID..PatientProvisioning.maxId(this) &&
            started.compareAndSet(false, true)
        ) {
            val db = PatientDb.get(this)
            // Purge any stale DELIVERED rows left by pre-clear-on-ACK builds — the
            // current app deletes on ACK, so DELIVERED never occurs legitimately.
            scope.launch { runCatching { db.submissions().deleteByState(DeliveryState.DELIVERED.name) } }
            val channel = SealedChannel(deviceId, db)
            peripheral = BlePeripheral(applicationContext)
            val mesh = AppConfig.get(this).clinic.mesh
            controller = PatientBleController(
                db, deviceId, peripheral!!, channel,
                central = if (mesh.enabled) BleCentral(applicationContext) else null,
                meshParams = mesh.toParams(),
            ).also { it.start(scope) }
            registerReceiver(
                btStateReceiver,
                IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED),
                Context.RECEIVER_NOT_EXPORTED,
            )
        }
        return START_STICKY
    }

    override fun onDestroy() {
        if (controller != null) runCatching { unregisterReceiver(btStateReceiver) }
        controller = null
        scope.cancel()
        peripheral?.close()
        peripheral = null
        super.onDestroy()
    }

    private fun notification(): Notification {
        val mgr = getSystemService(NotificationManager::class.java)
        mgr.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "SurveyHub BLE", NotificationManager.IMPORTANCE_LOW),
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.notif_title))
            .setContentText(getString(R.string.notif_text))
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "surveyhub_ble"
        private const val NOTIF_ID = 1

        fun start(context: Context) {
            context.startForegroundService(Intent(context, PatientBleService::class.java))
        }
    }
}

/** clinic.json `mesh` → transport-level tuning. */
fun org.surveyhub.core.config.MeshConfig.toParams() = org.surveyhub.transport.mesh.MeshParams(
    maxHops = maxHops,
    relayQueueLimit = relayQueueLimit,
    routeTtlMillis = routeTtlSeconds * 1_000L,
    ignoreHubBelowRssi = ignoreHubBelowRssi,
)
