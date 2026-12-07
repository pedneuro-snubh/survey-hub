package org.surveyhub.patient

import android.content.Context
import org.surveyhub.core.db.SurveyHubDatabase

/** App-wide Room handle. The per-tablet device id lives in [PatientProvisioning]. */
object PatientDb {
    @Volatile
    private var instance: SurveyHubDatabase? = null

    fun get(context: Context): SurveyHubDatabase =
        instance ?: synchronized(this) {
            instance ?: SurveyHubDatabase.open(context.applicationContext).also { instance = it }
        }
}
