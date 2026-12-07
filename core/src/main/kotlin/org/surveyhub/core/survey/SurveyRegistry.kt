package org.surveyhub.core.survey

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A named, ordered list of surveys a patient takes (e.g. "child-6plus"). */
@Serializable
data class SurveySet(
    val id: String,
    val label: Text = emptyMap(),
    val surveys: List<String>,
)

@Serializable
data class SurveySetsFile(val sets: List<SurveySet>)

class SurveyConfigException(message: String) : Exception(message)

/**
 * All survey definitions + survey sets of one deployment.
 *
 * Platform-neutral: the apps read the JSON from their assets, the unit tests
 * read the same files from `config/` on disk, and both hand the raw text here.
 * [load] validates everything up front so a broken survey file fails loudly at
 * startup (and in `SurveyConfigTest`), never halfway through a patient.
 */
class SurveyRegistry private constructor(
    val surveys: Map<String, SurveyDefinition>,
    val sets: Map<String, SurveySet>,
) {
    fun survey(code: String): SurveyDefinition? = surveys[code]

    fun set(id: String): SurveySet? = sets[id]

    /** Survey codes in display order across all sets, then any not in a set. */
    val orderedCodes: List<String>
        get() = (sets.values.flatMap { it.surveys } + surveys.keys).distinct()

    companion object {
        val JSON = Json { ignoreUnknownKeys = true }

        /**
         * @param surveyJson raw text of each `surveys/<CODE>.json`
         * @param setsJson raw text of `survey-sets.json`
         */
        fun load(surveyJson: List<String>, setsJson: String): SurveyRegistry {
            val defs = surveyJson.map { text ->
                runCatching { JSON.decodeFromString(SurveyDefinition.serializer(), text) }
                    .getOrElse { throw SurveyConfigException("bad survey file: ${it.message}") }
            }
            val sets = runCatching { JSON.decodeFromString(SurveySetsFile.serializer(), setsJson) }
                .getOrElse { throw SurveyConfigException("bad survey-sets.json: ${it.message}") }.sets

            val problems = validate(defs, sets)
            if (problems.isNotEmpty()) throw SurveyConfigException(problems.joinToString("\n"))
            return SurveyRegistry(defs.associateBy { it.code }, sets.associateBy { it.id })
        }

        /** Every problem found, as human-readable lines (empty = valid). */
        fun validate(defs: List<SurveyDefinition>, sets: List<SurveySet>): List<String> {
            val out = mutableListOf<String>()
            defs.groupBy { it.code }.filter { it.value.size > 1 }.keys.forEach { out += "duplicate survey code '$it'" }
            for (d in defs) out += validateSurvey(d).map { "${d.code}: $it" }

            val codes = defs.map { it.code }.toSet()
            sets.groupBy { it.id }.filter { it.value.size > 1 }.keys.forEach { out += "duplicate survey set '$it'" }
            for (s in sets) {
                if (s.surveys.isEmpty()) out += "set '${s.id}': no surveys"
                s.surveys.filter { it !in codes }.forEach { out += "set '${s.id}': unknown survey '$it'" }
            }
            return out
        }

        private fun validateSurvey(d: SurveyDefinition): List<String> {
            val out = mutableListOf<String>()
            if (d.code.isBlank() || d.code.any { it == ',' || it.isWhitespace() }) out += "code must be non-empty, no spaces/commas"
            if (d.title.isEmpty()) out += "missing title"
            val items = d.items
            items.filter { it.id.isBlank() }.forEach { out += "an item of type ${it.type} has no id" }
            items.groupBy { it.id }.filter { it.value.size > 1 }.keys.forEach { out += "duplicate item id '$it'" }
            val ids = items.map { it.id }.toSet()

            for (it in items) {
                when (it.type) {
                    ItemType.CHOICE, ItemType.MULTI -> {
                        if (it.scale != null && it.scale !in d.scales) out += "item '${it.id}': unknown scale '${it.scale}'"
                        if (d.optionsFor(it).isEmpty()) out += "item '${it.id}': ${it.type} needs options or a scale"
                        val values = d.optionsFor(it).map { o -> o.value }
                        if (values.size != values.toSet().size) out += "item '${it.id}': duplicate option values"
                        if (values.any { v -> ',' in v }) out += "item '${it.id}': option values may not contain ','"
                    }
                    else -> if (it.reverse) out += "item '${it.id}': only choice items can be reverse-scored"
                }
                if (it.reverse && d.optionsFor(it).any { o -> o.value.toIntOrNull() == null }) {
                    out += "item '${it.id}': reverse-scored items need numeric option values"
                }
                if (d.license.textIncluded && it.text.isEmpty()) out += "item '${it.id}': missing text"
            }
            for (c in d.constraints) c.items.filter { it !in ids }.forEach { out += "constraint '${c.id}': unknown item '$it'" }
            d.scores.groupBy { it.key }.filter { it.value.size > 1 }.keys.forEach { out += "duplicate score key '$it'" }
            for (s in d.scores) {
                if (s.items != listOf("*")) s.items.filter { it !in ids }.forEach { out += "score '${s.key}': unknown item '$it'" }
                if (s.method == ScoreMethod.VALUE && s.items.size != 1) out += "score '${s.key}': method 'value' needs exactly one item"
            }
            return out
        }
    }
}
