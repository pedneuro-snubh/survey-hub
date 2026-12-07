package org.surveyhub.hub

import android.content.Context
import android.util.Log
import org.surveyhub.core.db.SurveyHubDatabase
import java.time.LocalDate
import java.time.ZoneId

/**
 * Watches `exports/` for a removed date folder. When the operator takes a day's
 * export out (deletes `exports/<YYYY-MM-DD>/`), that day's cached submissions
 * are purged from the Hub — PHI doesn't linger once it's left the building.
 * (Patient tablets already self-clear on ACK.)
 *
 * Detection is by diffing the set of date folders between polls. The baseline
 * is persisted, so a folder deleted while the Hub was off/asleep still purges
 * on the next start — the nurse's end-of-week cleanup doesn't depend on the
 * app having been awake to see it. Pairs with day-scoped export that skips
 * empty days, so a purged folder isn't immediately re-created.
 */
class ExportWatcher(private val appContext: Context, private val db: SurveyHubDatabase) {

    private val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** @return the date-folder names purged this poll (usually empty). */
    suspend fun pollOnce(): List<String> {
        val exports = WorkFolder.exportsDir(appContext) ?: return emptyList()
        val current = exports.listFiles().filter { it.isDirectory }.mapNotNull { it.name }.toSet()
        val prev = if (prefs.contains(KEY_SEEN)) prefs.getStringSet(KEY_SEEN, emptySet())!! else null
        prefs.edit().putStringSet(KEY_SEEN, current).apply()
        if (prev == null) return emptyList() // very first run ever: seed only

        val purged = mutableListOf<String>()
        for (name in prev - current) {
            val date = runCatching { LocalDate.parse(name) }.getOrNull() ?: continue
            val zone = ZoneId.systemDefault()
            val start = date.atStartOfDay(zone).toInstant().toEpochMilli()
            val end = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            db.submissions().deleteByDay(start, end)
            Log.i(TAG, "export $name removed → purged that day's submissions from the Hub")
            purged += name
        }
        return purged
    }

    private companion object {
        const val TAG = "HubPurge"
        const val PREFS = "export_watcher"
        const val KEY_SEEN = "seen_days"
    }
}
