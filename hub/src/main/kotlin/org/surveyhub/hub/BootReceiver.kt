package org.surveyhub.hub

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * Restart the collector after a reboot/power blip — the Hub keeps draining
 * tablets and exporting without anyone having to reopen the app.
 * (`connectedDevice` foreground services may be started from BOOT_COMPLETED.)
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        runCatching { HubBleService.start(context) }
            .onFailure { Log.w("HubBoot", "boot start failed: $it") }
    }
}
