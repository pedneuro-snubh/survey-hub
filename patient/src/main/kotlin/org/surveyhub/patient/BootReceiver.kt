package org.surveyhub.patient

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * Restart the beacon/GATT service after a reboot/power blip, so a provisioned
 * tablet keeps draining and syncing without anyone opening the app. The survey
 * UI itself still needs a tap when a patient sits down — that's fine; the
 * radio side shouldn't wait for it.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        if (!PatientProvisioning.isProvisioned(context)) return
        runCatching { PatientBleService.start(context) }
            .onFailure { Log.w("PatientBoot", "boot start failed: $it") }
    }
}
