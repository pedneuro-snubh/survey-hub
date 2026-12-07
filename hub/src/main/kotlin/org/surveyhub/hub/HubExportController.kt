package org.surveyhub.hub

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.surveyhub.core.config.AppConfig
import org.surveyhub.core.db.SurveyHubDatabase
import org.surveyhub.core.export.ExportWorkbooks

/**
 * Turns one day's stored submissions into the export workbook and writes it
 * to `exports/<date>/surveyhub_<date>.xlsx` in the work folder.
 *
 * Day-scoped by fill time, so deleting one day's folder purges exactly that
 * day (see [ExportWatcher]).
 */
class HubExportController(private val db: SurveyHubDatabase, private val config: AppConfig) {

    suspend fun buildSessions(isoDate: String): List<ExportWorkbooks.Session> {
        val date = LocalDate.parse(isoDate)
        val zone = ZoneId.systemDefault()
        val start = date.atStartOfDay(zone).toInstant().toEpochMilli()
        val end = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val subs = db.submissions().all().filter { it.completedAt in start until end }
        val roster = db.roster().all()
        return subs.groupBy { it.patientId }.map { (patientId, group) ->
            val latest = group.groupBy { it.surveyCode }.mapValues { (_, g) -> g.maxBy { it.completedAt } }
            // Prefer the roster row for this date; fall back to any row for the patient.
            val row = roster.firstOrNull { it.patientId == patientId && it.clinicDate == isoDate }
                ?: roster.firstOrNull { it.patientId == patientId }
            ExportWorkbooks.Session(
                patientId = patientId,
                name = row?.name.orEmpty(),
                clinicDate = row?.clinicDate ?: isoDate,
                surveySet = row?.surveySet.orEmpty(),
                clinician = row?.clinician.orEmpty(),
                payloads = latest.mapValues { it.value.answersJson },
                completedAt = latest.mapValues { it.value.completedAt },
            )
        }
    }

    /** Writes the day's workbook; returns the number of patient rows (0 = nothing written). */
    suspend fun exportToTree(context: Context, treeUri: Uri, isoDate: String): Int = withContext(Dispatchers.IO) {
        val sessions = buildSessions(isoDate)
        if (sessions.isEmpty()) return@withContext 0 // nothing that day: don't (re)create the folder
        val bytes = ExportWorkbooks.build(config.surveys, sessions, config.clinic.exportLanguage)

        val root = DocumentFile.fromTreeUri(context, treeUri) ?: error("cannot open work folder")
        val exports = root.findFile("exports")?.takeIf { it.isDirectory } ?: root.createDirectory("exports")!!
        val dayDir = exports.findFile(isoDate)?.takeIf { it.isDirectory } ?: exports.createDirectory(isoDate)!!
        val name = ExportWorkbooks.fileName(isoDate)
        dayDir.findFile(name)?.delete()
        val file = dayDir.createFile(XLSX_MIME, name) ?: error("cannot create $name")
        context.contentResolver.openOutputStream(file.uri)?.use { it.write(bytes) } ?: error("cannot write $name")
        sessions.size
    }

    private companion object {
        const val XLSX_MIME = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
    }
}
