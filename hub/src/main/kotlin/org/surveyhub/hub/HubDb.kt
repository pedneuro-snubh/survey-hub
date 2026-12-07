package org.surveyhub.hub

import android.content.Context
import org.surveyhub.core.db.SurveyHubDatabase

/** App-wide Room handle for the Hub. */
object HubDb {
    @Volatile
    private var instance: SurveyHubDatabase? = null

    fun get(context: Context): SurveyHubDatabase =
        instance ?: synchronized(this) {
            instance ?: SurveyHubDatabase.open(context.applicationContext).also { instance = it }
        }
}
