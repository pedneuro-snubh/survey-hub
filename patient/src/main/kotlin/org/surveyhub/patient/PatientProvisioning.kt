package org.surveyhub.patient

import android.content.Context
import org.surveyhub.core.config.AppConfig

/**
 * Per-tablet identity. Every patient tablet runs the identical APK; each picks
 * its device id (1..N, N = `patientTablets` in clinic.json) once on first
 * launch. The id drives the Bluetooth beacon, the encryption nonce namespace
 * and the transaction-id prefix, so the Hub can tell tablets apart.
 */
object PatientProvisioning {
    private const val PREFS = "surveyhub_patient"
    private const val KEY_DEVICE_ID = "device_id"

    const val MIN_ID = 1

    fun maxId(ctx: Context): Int = AppConfig.get(ctx).clinic.patientTablets

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Provisioned id, or 0 if this tablet hasn't been set up yet. */
    fun deviceId(ctx: Context): Int = prefs(ctx).getInt(KEY_DEVICE_ID, 0)

    fun isProvisioned(ctx: Context): Boolean = deviceId(ctx) in MIN_ID..maxId(ctx)

    fun setDeviceId(ctx: Context, id: Int) {
        require(id in MIN_ID..maxId(ctx)) { "device id must be $MIN_ID..${maxId(ctx)}" }
        prefs(ctx).edit().putInt(KEY_DEVICE_ID, id).apply()
    }
}
