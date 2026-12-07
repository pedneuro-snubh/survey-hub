package org.surveyhub.hub

import android.content.Context
import android.util.Log
import androidx.documentfile.provider.DocumentFile
import org.surveyhub.core.db.SurveyHubDatabase
import org.surveyhub.core.roster.RosterImport
import org.surveyhub.core.roster.RosterImportException
import org.surveyhub.core.roster.RosterProblem
import org.surveyhub.core.roster.RosterProblemKind
import org.surveyhub.core.config.AppConfig
import org.surveyhub.core.roster.RosterRow

/**
 * Roster import (staff "Apply roster"): reads **every** roster file in
 * `imports/` (.csv or .xlsx), validates each against the survey sets, and
 * replaces the Hub roster in one step. A file that fails is reported, never
 * silently skipped; the others still apply.
 */
class RosterImporter(private val appContext: Context, private val db: SurveyHubDatabase) {

    sealed interface Result {
        data class Imported(
            val count: Int,
            val version: Int,
            val dates: Set<String>,
            val problems: List<String>,
            val clockWarning: String? = null,
        ) : Result
        data class Unreadable(val name: String, val reason: String) : Result
        data class Failed(val message: String) : Result
    }

    private fun str(id: Int, vararg args: Any) = appContext.getString(id, *args)

    suspend fun applyFromImports(): Result {
        val config = AppConfig.get(appContext)
        val imports = WorkFolder.importsDir(appContext) ?: return publish(Result.Failed(str(R.string.no_folder)))
        val files = candidates(imports)
        if (files.isEmpty()) return publish(Result.Unreadable("imports/", str(R.string.no_roster_files)))

        // File modification times set by the PC are this offline Hub's only outside
        // clock reference: a file "from the future" means the Hub clock is behind.
        val skewMs = files.maxOf { it.lastModified() } - System.currentTimeMillis()
        val clockWarning = if (skewMs > CLOCK_SKEW_WARN_MS) str(R.string.clock_behind, (skewMs / 3_600_000).toInt()) else null

        val problems = ArrayList(unsupportedFiles(imports).map { "$it: ${str(R.string.unsupported_file)}" })
        val rows = ArrayList<RosterRow>()
        for (file in files.sortedBy { it.name?.lowercase() }) {
            val name = file.name ?: "roster"
            val bytes = runCatching { appContext.contentResolver.openInputStream(file.uri)?.use { it.readBytes() } }.getOrNull()
            if (bytes == null) { problems += "$name: ${str(R.string.cannot_open)}"; continue }
            try {
                val parsed = RosterImport.parse(bytes, name, config.surveys.sets.keys, config.clinic.roster)
                // Same patient + date + clinician from two files: keep the first.
                val seen = rows.mapTo(HashSet()) { Triple(it.clinicDate, it.clinician, it.patientId) }
                rows += parsed.filter { Triple(it.clinicDate, it.clinician, it.patientId) !in seen }
            } catch (e: RosterImportException) {
                problems += "$name: " + e.problems.joinToString("; ") { describe(it) }
            } catch (e: Exception) {
                problems += "$name: ${e.message ?: e}"
            }
        }

        if (rows.isEmpty()) return publish(Result.Unreadable(files.first().name ?: "roster", problems.joinToString("; ")))
        val summary = applyRoster(db, rows)
        markApplied(appContext, signature(appContext))
        RosterImportStatus.pendingChange.value = null
        val dates = rows.mapTo(sortedSetOf()) { it.clinicDate }
        Log.i(TAG, "applied $dates → ${summary.count} patients v${summary.version}; problems=$problems")
        return publish(Result.Imported(summary.count, summary.version, dates, problems, clockWarning))
    }

    /** One roster problem in the UI language. */
    private fun describe(p: RosterProblem): String {
        val text = when (p.kind) {
            RosterProblemKind.EMPTY_FILE -> str(R.string.p_empty_file)
            RosterProblemKind.UNSUPPORTED_FORMAT -> str(R.string.p_unsupported_format)
            RosterProblemKind.NO_HEADER -> str(R.string.p_no_header, p.detail)
            RosterProblemKind.MISSING_COLUMN -> str(R.string.p_missing_column, p.detail)
            RosterProblemKind.NO_ROWS -> str(R.string.p_no_rows)
            RosterProblemKind.EMPTY_FIELD -> str(R.string.p_empty_field, p.detail)
            RosterProblemKind.UNKNOWN_SURVEY_SET -> str(R.string.p_unknown_survey_set, p.detail)
            RosterProblemKind.BAD_DATE -> str(R.string.p_bad_date, p.detail)
            RosterProblemKind.NO_DATE -> str(R.string.p_no_date)
            RosterProblemKind.DUPLICATE_PATIENT -> str(R.string.p_duplicate_patient, p.detail)
        }
        return p.row?.let { str(R.string.problem_row, it, text) } ?: text
    }

    private fun publish(result: Result): Result {
        // Partial failure is the dangerous case: the apply "succeeded" and a whole
        // file can be missing with only this to say so. Persist it so the
        // dashboard keeps warning until a clean re-apply.
        if (result is Result.Imported) {
            RosterImportStatus.problems.value = result.problems
            appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_PROBLEMS, result.problems.joinToString("\n")).apply()
        }
        RosterImportStatus.message.value = when (result) {
            is Result.Imported -> buildString {
                append(str(R.string.import_ok, result.count, result.dates.size, result.dates.joinToString(", "), result.version))
                if (result.problems.isNotEmpty()) append(str(R.string.import_partial, result.problems.joinToString("; ")))
                result.clockWarning?.let { append("  $it") }
            }
            is Result.Unreadable -> str(R.string.import_unreadable, result.name, result.reason)
            is Result.Failed -> str(R.string.import_failed, result.message)
        }
        return result
    }

    companion object {
        private const val TAG = "HubImport"
        private const val PREFS = "roster_importer"
        private const val KEY_APPLIED = "applied_signature"
        private const val KEY_PROBLEMS = "last_problems"

        /** Re-arm the unreadable-file warning after an app restart. */
        fun restoreProblems(ctx: Context) {
            RosterImportStatus.problems.value = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_PROBLEMS, "").orEmpty().split('\n').filter { it.isNotEmpty() }
        }

        private val EXTENSIONS = listOf(".csv", ".xlsx")

        /** Names of files in imports/ that are not rosters (skipped by [candidates]). */
        fun unsupportedFiles(dir: DocumentFile): List<String> =
            dir.listFiles().mapNotNull { f ->
                val n = f.name ?: return@mapNotNull null
                if (!f.isFile || n.startsWith("~$") || n.startsWith(".") || EXTENSIONS.any { n.lowercase().endsWith(it) }) null else n
            }

        /** Future-mtime slack before warning: covers PC-clock wobble and USB file-transfer quirks. */
        private const val CLOCK_SKEW_WARN_MS = 6 * 3_600_000L

        fun candidates(dir: DocumentFile): List<DocumentFile> =
            dir.listFiles().filter {
                val n = it.name?.lowercase()
                it.isFile && n != null && EXTENSIONS.any { e -> n.endsWith(e) } &&
                    !n.startsWith("~$") && !n.startsWith(".")
            }

        /**
         * Fingerprint of the imports/ folder: sorted `name:size:mtime` lines.
         * null = folder unset/unreadable; "" = no roster files.
         */
        fun signature(ctx: Context): String? {
            val dir = WorkFolder.importsDir(ctx) ?: return null
            return candidates(dir)
                .map { "${it.name}:${it.length()}:${it.lastModified()}" }
                .sorted()
                .joinToString("\n")
        }

        fun appliedSignature(ctx: Context): String? =
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_APPLIED, null)

        fun markApplied(ctx: Context, sig: String?) {
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_APPLIED, sig ?: "").apply()
        }
    }
}
