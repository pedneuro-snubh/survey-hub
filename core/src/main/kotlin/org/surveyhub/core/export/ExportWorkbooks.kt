package org.surveyhub.core.export

import org.surveyhub.core.survey.Answers
import org.surveyhub.core.survey.ItemType
import org.surveyhub.core.survey.SurveyDefinition
import org.surveyhub.core.survey.SurveyRegistry
import org.surveyhub.core.survey.SurveyScoring
import org.surveyhub.core.survey.pick

/**
 * Builds one clinic day's export workbook, entirely from the survey
 * definitions (nothing here knows about any particular questionnaire):
 *
 *  - **Sessions**: one row per patient visit
 *  - **one sheet per survey**: one row per visit that has that survey, one
 *    column per item (raw stored values)
 *  - **Scores**: every score rule of every survey
 *  - **Codebook**: what each column means and what each value stands for
 *
 * Producing bytes is pure and unit-tested; writing the file is the Hub's job.
 */
object ExportWorkbooks {

    data class Session(
        val patientId: String,
        val name: String,
        val clinicDate: String,
        val surveySet: String,
        val clinician: String = "",
        /** Survey code → stored answer payload JSON (latest submission). */
        val payloads: Map<String, String>,
        /** Survey code → completion time (epoch ms). */
        val completedAt: Map<String, Long> = emptyMap(),
    )

    private val DEMO = listOf("patient_id", "name", "clinic_date", "survey_set", "clinician")

    /** `2026-07-06` → `surveyhub_2026-07-06.xlsx`. */
    fun fileName(isoDate: String): String = "surveyhub_$isoDate.xlsx"

    fun build(registry: SurveyRegistry, sessions: List<Session>, lang: String): ByteArray {
        val codes = registry.orderedCodes.filter { code -> sessions.any { code in it.payloads } }
        val defs = codes.mapNotNull { registry.survey(it) }
        return XlsxWriter.write(
            listOf(sessionsSheet(defs, sessions)) +
                defs.map { surveySheet(it, sessions) } +
                listOf(scoresSheet(defs, sessions), codebookSheet(defs, lang)),
        )
    }

    private fun demo(s: Session): List<Any?> = listOf(s.patientId, s.name, s.clinicDate, s.surveySet, s.clinician)

    private fun sessionsSheet(defs: List<SurveyDefinition>, sessions: List<Session>) = XlsxWriter.Sheet(
        "Sessions",
        DEMO + "surveys_completed",
        sessions.map { s -> demo(s) + defs.map { it.code }.filter { it in s.payloads }.joinToString(", ") },
    )

    fun itemColumn(def: SurveyDefinition, itemId: String): String =
        def.item(itemId)?.export ?: "${def.code}_$itemId"

    private fun surveySheet(def: SurveyDefinition, sessions: List<Session>): XlsxWriter.Sheet {
        val items = def.items
        val rows = sessions.filter { def.code in it.payloads }.map { s ->
            val a = Answers.parse(s.payloads[def.code])
            demo(s) + listOf(a.lang, s.completedAt[def.code]?.let { java.time.Instant.ofEpochMilli(it).toString() }.orEmpty()) +
                items.map { cell(a[it.id]) }
        }
        return XlsxWriter.Sheet(
            XlsxWriter.safeSheetName(def.code),
            DEMO + listOf("language", "completed_at") + items.map { itemColumn(def, it.id) },
            rows,
        )
    }

    /** Whole numbers become numeric cells; everything else stays text. */
    private fun cell(raw: String?): Any = raw?.trim()?.let { it.toIntOrNull() ?: it } ?: ""

    private fun scoresSheet(defs: List<SurveyDefinition>, sessions: List<Session>): XlsxWriter.Sheet {
        val rules = defs.flatMap { d -> d.scores.map { d to it } }
        val rows = sessions.map { s ->
            val scored = defs.associate { d -> d.code to (s.payloads[d.code]?.let { SurveyScoring.score(d, it) } ?: emptyMap()) }
            demo(s) + rules.map { (d, r) -> scored[d.code]?.get(r.key) ?: "" }
        }
        return XlsxWriter.Sheet("Scores", DEMO + rules.map { (d, r) -> r.export ?: "${d.code}_${r.key}" }, rows)
    }

    private fun codebookSheet(defs: List<SurveyDefinition>, lang: String): XlsxWriter.Sheet {
        val rows = defs.flatMap { d ->
            d.items.map { it ->
                val values = when (it.type) {
                    ItemType.CHOICE, ItemType.MULTI -> d.optionsFor(it).joinToString("; ") { o ->
                        o.label.pick(lang).let { l -> if (l.isEmpty()) o.value else "${o.value}=$l" }
                    }
                    ItemType.TIME -> "HH:MM"
                    ItemType.DURATION -> "minutes"
                    ItemType.NUMBER -> listOfNotNull(it.min?.let { m -> "min $m" }, it.max?.let { m -> "max $m" }).joinToString(", ")
                    else -> ""
                }
                val none = it.noneOption?.let { o -> "${o.value}=${o.label.pick(lang)}" }.orEmpty()
                listOf(
                    d.code, it.id, itemColumn(d, it.id), it.type.name.lowercase(), if (it.reverse) "yes" else "",
                    it.text.pick(lang).ifEmpty { "(licensed text not included)".takeIf { _ -> !d.license.textIncluded }.orEmpty() },
                    listOf(values, none).filter { v -> v.isNotEmpty() }.joinToString("; "),
                )
            } + d.scores.map { r ->
                listOf(d.code, "score:${r.key}", r.export ?: "${d.code}_${r.key}", r.method.name.lowercase(), "", r.label.pick(lang), r.items.joinToString(","))
            }
        }
        return XlsxWriter.Sheet("Codebook", listOf("survey", "item", "column", "type", "reversed", "text", "values"), rows)
    }
}
