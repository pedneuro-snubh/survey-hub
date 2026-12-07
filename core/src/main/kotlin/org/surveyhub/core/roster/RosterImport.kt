package org.surveyhub.core.roster

import org.surveyhub.core.config.RosterConfig
import java.time.LocalDate

/** One parsed roster row. */
data class RosterRow(
    val patientId: String,
    val name: String,
    val surveySet: String,
    /** ISO date (yyyy-mm-dd). */
    val clinicDate: String,
    val clinician: String = "",
    /** Language code, or "" to use the clinic default. */
    val language: String = "",
)

/** What went wrong, as a code the Hub UI translates (see hub `strings.xml`). */
enum class RosterProblemKind {
    EMPTY_FILE, UNSUPPORTED_FORMAT, NO_HEADER, MISSING_COLUMN, NO_ROWS,
    EMPTY_FIELD, UNKNOWN_SURVEY_SET, BAD_DATE, NO_DATE, DUPLICATE_PATIENT,
}

data class RosterProblem(
    val kind: RosterProblemKind,
    /** 1-based spreadsheet row, when the problem is about one row. */
    val row: Int? = null,
    /** The offending value or column name. */
    val detail: String = "",
) {
    override fun toString(): String = listOfNotNull(row?.let { "row $it" }, kind.name, detail.ifEmpty { null }).joinToString(": ")
}

class RosterImportException(val problems: List<RosterProblem>) : Exception(problems.joinToString("; "))

/**
 * Parses a roster file (.csv or .xlsx) into [RosterRow]s.
 *
 * Expected columns (header names configurable in `clinic.json` → `roster`):
 * `patient_id`, `name`, `survey_set` (required) and `clinic_date`,
 * `clinician`, `language` (optional). When there is no `clinic_date` column,
 * the date comes from the filename (`2026-07-16_*.csv` or `7.16 *.xlsx`).
 *
 * All-or-nothing: any bad row rejects the whole file, so a half-imported list
 * can never silently hide patients.
 */
object RosterImport {

    fun parse(
        bytes: ByteArray,
        fileName: String,
        knownSets: Set<String>,
        columns: RosterConfig = RosterConfig(),
        today: LocalDate = LocalDate.now(),
    ): List<RosterRow> {
        if (bytes.isEmpty()) throw RosterImportException(listOf(RosterProblem(RosterProblemKind.EMPTY_FILE)))
        val grid = when {
            isZip(bytes) -> XlsxReader.read(bytes)
            fileName.lowercase().endsWith(".csv") || fileName.lowercase().endsWith(".txt") -> Csv.parse(bytes.decodeToString())
            else -> throw RosterImportException(listOf(RosterProblem(RosterProblemKind.UNSUPPORTED_FORMAT, detail = fileName)))
        }
        return parseRows(grid, knownSets, columns, dateFromFileName(fileName, today))
    }

    fun parseRows(
        rows: List<List<String>>,
        knownSets: Set<String>,
        columns: RosterConfig = RosterConfig(),
        fileDate: String? = null,
    ): List<RosterRow> {
        fun fail(p: RosterProblem): Nothing = throw RosterImportException(listOf(p))
        if (rows.isEmpty()) fail(RosterProblem(RosterProblemKind.EMPTY_FILE))

        // Header row = first row that names a patient-id column.
        val headerIdx = rows.indexOfFirst { row -> row.any { norm(it) in columns.patientId.map(::norm) } }
        if (headerIdx < 0) fail(RosterProblem(RosterProblemKind.NO_HEADER, detail = columns.patientId.first()))
        val header = rows[headerIdx].map(::norm)
        fun col(aliases: List<String>): Int? = aliases.map(::norm).firstNotNullOfOrNull { a -> header.indexOf(a).takeIf { it >= 0 } }

        val cId = col(columns.patientId)!!
        val cName = col(columns.name) ?: fail(RosterProblem(RosterProblemKind.MISSING_COLUMN, detail = columns.name.first()))
        val cSet = col(columns.surveySet) ?: fail(RosterProblem(RosterProblemKind.MISSING_COLUMN, detail = columns.surveySet.first()))
        val cDate = col(columns.clinicDate)
        val cClin = col(columns.clinician)
        val cLang = col(columns.language)
        if (cDate == null && fileDate == null) fail(RosterProblem(RosterProblemKind.NO_DATE))

        val out = ArrayList<RosterRow>()
        val problems = ArrayList<RosterProblem>()
        val seen = HashSet<Pair<String, String>>()
        for (i in headerIdx + 1 until rows.size) {
            val row = rows[i]
            if (row.all { it.isBlank() }) continue
            val rowNo = i + 1
            fun cell(c: Int?) = c?.let { row.getOrNull(it) }?.trim().orEmpty()

            val id = cell(cId)
            val name = cell(cName)
            val set = cell(cSet)
            if (id.isEmpty()) { problems += RosterProblem(RosterProblemKind.EMPTY_FIELD, rowNo, columns.patientId.first()); continue }
            if (name.isEmpty()) { problems += RosterProblem(RosterProblemKind.EMPTY_FIELD, rowNo, columns.name.first()); continue }
            if (set !in knownSets) { problems += RosterProblem(RosterProblemKind.UNKNOWN_SURVEY_SET, rowNo, set); continue }
            val date = if (cDate != null && cell(cDate).isNotEmpty()) {
                parseDate(cell(cDate)) ?: run { problems += RosterProblem(RosterProblemKind.BAD_DATE, rowNo, cell(cDate)); null }
            } else {
                fileDate ?: run { problems += RosterProblem(RosterProblemKind.NO_DATE, rowNo); null }
            } ?: continue
            if (!seen.add(date to id)) { problems += RosterProblem(RosterProblemKind.DUPLICATE_PATIENT, rowNo, id); continue }
            out += RosterRow(id, name, set, date, cell(cClin), cell(cLang).lowercase())
        }
        if (problems.isNotEmpty()) throw RosterImportException(problems)
        if (out.isEmpty()) fail(RosterProblem(RosterProblemKind.NO_ROWS))
        return out
    }

    private fun norm(s: String) = s.lowercase().filterNot { it.isWhitespace() || it == '_' || it == '-' }

    /** ISO `2026-07-16`, `2026/7/16`, `2026.7.16`, or an Excel date serial (e.g. 46219). */
    fun parseDate(s: String): String? {
        val t = s.trim()
        Regex("^(\\d{4})[-/.](\\d{1,2})[-/.](\\d{1,2})").find(t)?.let { m ->
            val (y, mo, d) = m.destructured
            return runCatching { LocalDate.of(y.toInt(), mo.toInt(), d.toInt()).toString() }.getOrNull()
        }
        t.toDoubleOrNull()?.let { serial ->
            if (serial in 20000.0..80000.0) return LocalDate.of(1899, 12, 30).plusDays(serial.toLong()).toString()
        }
        return null
    }

    /** `2026-07-16_list.csv` → 2026-07-16; `7.16 list.xlsx` → that day in [today]'s year; else null. */
    fun dateFromFileName(name: String, today: LocalDate = LocalDate.now()): String? {
        parseDate(name)?.let { return it }
        val m = Regex("^(\\d{1,2})\\s*[.]\\s*(\\d{1,2})").find(name.trim()) ?: return null
        return runCatching { LocalDate.of(today.year, m.groupValues[1].toInt(), m.groupValues[2].toInt()).toString() }.getOrNull()
    }

    private fun isZip(b: ByteArray) = b.size >= 2 && b[0] == 'P'.code.toByte() && b[1] == 'K'.code.toByte()
}

/**
 * RFC 4180 CSV (quotes, escaped quotes, CRLF). The separator (`,` `;` or tab,
 * as European Excel saves `;`) is whichever appears most in the first lines.
 */
object Csv {
    fun parse(text: String): List<List<String>> {
        val body = text.removePrefix("﻿")
        val head = body.lineSequence().take(5).joinToString("\n")
        val sep = listOf(',', ';', '\t').maxBy { c -> head.count { it == c } }
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val cell = StringBuilder()
        var quoted = false
        var i = 0
        while (i < body.length) {
            val c = body[i]
            if (quoted) {
                if (c == '"') {
                    if (i + 1 < body.length && body[i + 1] == '"') { cell.append('"'); i++ } else quoted = false
                } else cell.append(c)
            } else when (c) {
                '"' -> quoted = true
                sep -> { row += cell.toString(); cell.clear() }
                '\r' -> {}
                '\n' -> { row += cell.toString(); cell.clear(); rows += row; row = mutableListOf() }
                else -> cell.append(c)
            }
            i++
        }
        if (cell.isNotEmpty() || row.isNotEmpty()) { row += cell.toString(); rows += row }
        return rows
    }
}
