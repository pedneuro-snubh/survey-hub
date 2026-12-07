package org.surveyhub.core.survey

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.math.roundToInt

/**
 * The answer payload a patient tablet produces for one survey:
 * `{"lang": "ko", "answers": {"<itemId>": "<value>", ...}}`. Every value is a
 * string; multi-select answers are comma-joined option values.
 */
data class Answers(val lang: String, val values: Map<String, String>) {
    operator fun get(id: String): String? = values[id]

    companion object {
        /** Lenient parse: garbage or a missing `answers` object gives empty answers. */
        fun parse(json: String?): Answers {
            val root = json?.let { runCatching { Json.parseToJsonElement(it) as? JsonObject }.getOrNull() }
                ?: return Answers("", emptyMap())
            val lang = (root["lang"] as? JsonPrimitive)?.content.orEmpty()
            val obj = root["answers"] as? JsonObject ?: return Answers(lang, emptyMap())
            val values = obj.mapNotNull { (k, v) ->
                if (v is JsonNull) null else (v as? JsonPrimitive)?.content?.let { k to it }
            }.toMap()
            return Answers(lang, values)
        }
    }
}

/**
 * Generic scoring driven by [SurveyDefinition.scores]. Pure functions; the Hub
 * computes scores at view/export time and never stores them.
 *
 *  - Only choice and number items count. Non-numeric answers (e.g. a "none"
 *    option, "N/A") are skipped.
 *  - Reverse-scored items: `min + max - value` over the item's option values
 *    (so 0..4 → 4..0, and 1..3 → 3..1).
 *  - A score is absent (not 0) when none of its items were answered.
 *  - `sum` and `value` give an Int; `mean` gives a Double rounded to 2 decimals.
 */
object SurveyScoring {

    fun score(def: SurveyDefinition, answers: Answers): Map<String, Number> {
        val out = linkedMapOf<String, Number>()
        for (rule in def.scores) {
            val ids = if (rule.items == listOf("*")) scoreableItems(def).map { it.id } else rule.items
            val values = ids.mapNotNull { id -> def.item(id)?.let { scoredValue(def, it, answers[id]) } }
            if (values.isEmpty()) continue
            out[rule.key] = when (rule.method) {
                ScoreMethod.SUM -> values.sum()
                ScoreMethod.VALUE -> values.first()
                ScoreMethod.MEAN -> (values.average() * 100).roundToInt() / 100.0
            }
        }
        return out
    }

    fun score(def: SurveyDefinition, payloadJson: String?): Map<String, Number> = score(def, Answers.parse(payloadJson))

    fun scoreableItems(def: SurveyDefinition): List<Item> =
        def.items.filter { it.type == ItemType.CHOICE || it.type == ItemType.NUMBER }

    /** The value an answer contributes to scores, after reversal; null if it doesn't count. */
    fun scoredValue(def: SurveyDefinition, item: Item, raw: String?): Int? {
        if (item.type != ItemType.CHOICE && item.type != ItemType.NUMBER) return null
        val v = raw?.trim()?.toIntOrNull() ?: return null
        if (!item.reverse) return v
        val nums = def.optionsFor(item).mapNotNull { it.value.toIntOrNull() }
        if (nums.isEmpty()) return v
        return nums.min() + nums.max() - v
    }

    /** Constraints whose item sum exceeds the limit (Hub-side backstop; the tablet blocks these). */
    fun violatedConstraints(def: SurveyDefinition, answers: Answers): List<Constraint> =
        def.constraints.filter { c -> c.items.sumOf { answers[it]?.trim()?.toIntOrNull() ?: 0 } > c.maxSum }

    /**
     * Ids of required items left unanswered. A "none" tick counts as answered;
     * notes never count.
     */
    fun missingRequired(def: SurveyDefinition, answers: Answers): List<String> =
        def.items.filter { it.required && answers[it.id].isNullOrBlank() }.map { it.id }

    /**
     * Human-readable answer in [lang]: "2 (Sometimes)" for choices, each part of
     * a multi-select decoded and joined with " / ", the none-label for a none
     * tick, raw text otherwise.
     */
    fun label(def: SurveyDefinition, itemId: String, raw: String?, lang: String): String {
        val s = raw?.trim().orEmpty()
        if (s.isEmpty()) return ""
        val item = def.item(itemId) ?: return s
        item.noneOption?.let { if (s == it.value) return it.label.pick(lang).ifEmpty { s } }
        val opts = def.optionsFor(item)
        fun one(v: String): String {
            val l = opts.firstOrNull { it.value == v }?.label?.pick(lang).orEmpty()
            return if (l.isEmpty()) v else "$v ($l)"
        }
        return when (item.type) {
            ItemType.CHOICE -> one(s)
            ItemType.MULTI -> s.split(",").map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" / ") { one(it) }
            ItemType.DURATION -> s.toIntOrNull()?.let { "%d:%02d".format(it / 60, it % 60) } ?: s
            else -> s
        }
    }
}
