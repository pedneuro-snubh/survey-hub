package org.surveyhub.core.survey

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * One questionnaire, loaded from `config/surveys/<CODE>.json`.
 *
 * This file is the single source of truth for a survey: the patient tablet
 * renders it, the Hub scores, labels and exports from it. Adding a survey to
 * the system means adding one JSON file (see docs/ADDING_A_SURVEY.md).
 *
 * All human-readable text is a [Text] map (language code -> string), e.g.
 * `{"en": "Always", "ko": "항상"}`.
 */
@Serializable
data class SurveyDefinition(
    /** Format version of this file; currently 1. */
    val schema: Int = 1,
    /** Unique short code, e.g. "PDSS". Used in payloads, exports and survey sets. */
    val code: String,
    /** Version of the instrument/translation in this file (free text). */
    val version: String = "",
    val title: Text,
    val instructions: Text = emptyMap(),
    /** References to cite when using this instrument. */
    val citation: List<String> = emptyList(),
    val license: License = License(),
    /** Named answer scales shared by many items (e.g. a 5-point frequency scale). */
    val scales: Map<String, Scale> = emptyMap(),
    val sections: List<Section>,
    /** Cross-item limits, e.g. "items 1-3 together may not exceed 90 days". */
    val constraints: List<Constraint> = emptyList(),
    /** Scores computed on the Hub (never shown to the patient). */
    val scores: List<ScoreRule> = emptyList(),
) {
    /** All answerable items, in display order (notes excluded). */
    val items: List<Item> get() = sections.flatMap { s -> s.items.filter { it.type != ItemType.NOTE } }

    fun item(id: String): Item? = items.firstOrNull { it.id == id }

    /** The options an item offers: its own list, or those of its named scale. */
    fun optionsFor(item: Item): List<Option> =
        item.options ?: item.scale?.let { scales[it]?.options } ?: emptyList()
}

typealias Text = Map<String, String>

/** Pick [lang], then English, then any language; "" when the map is empty. */
fun Text.pick(lang: String): String = this[lang] ?: this["en"] ?: values.firstOrNull() ?: ""

@Serializable
data class License(
    /**
     * false = the item wording is copyrighted and NOT shipped in this repo.
     * The structure and scoring are included; the renderer shows a placeholder
     * until a licensed user pastes the official text into the `text` fields.
     */
    val textIncluded: Boolean = true,
    /** Copyright / licence terms, shown in the codebook and docs. */
    val note: Text = emptyMap(),
    /** Where to obtain the instrument (or permission to use it). */
    val url: String = "",
)

@Serializable
data class Scale(val options: List<Option>)

@Serializable
data class Option(
    /** Stored answer value (always a string on the wire; numeric for scoring). */
    val value: String,
    val label: Text = emptyMap(),
)

@Serializable
data class Section(
    val id: String,
    val title: Text = emptyMap(),
    val items: List<Item>,
)

@Serializable
enum class ItemType {
    /** Pick exactly one option. */
    @SerialName("choice") CHOICE,
    /** Pick one or more options; stored as comma-joined values ("1,5,12"). */
    @SerialName("multi") MULTI,
    /** Whole number, optional [Item.min]/[Item.max]. */
    @SerialName("number") NUMBER,
    /** Clock time, stored "HH:MM". */
    @SerialName("time") TIME,
    /** Length of time, stored as total minutes. */
    @SerialName("duration") DURATION,
    /** Free text. */
    @SerialName("text") TEXT,
    /** Display-only text (heading, explanation); not an answer. */
    @SerialName("note") NOTE,
}

@Serializable
data class Item(
    /** Answer key, unique within the survey. Notes may leave it empty. */
    val id: String = "",
    val type: ItemType,
    /** Label shown before the text, e.g. "3." (defaults to nothing). */
    val number: String = "",
    val text: Text = emptyMap(),
    /** Name of a shared scale in [SurveyDefinition.scales] (choice/multi). */
    val scale: String? = null,
    /** Item-specific options; overrides [scale]. */
    val options: List<Option>? = null,
    /** Reverse-scored: value becomes (min + max - value) of its options. */
    val reverse: Boolean = false,
    val required: Boolean = true,
    val min: Int? = null,
    val max: Int? = null,
    /** Unit shown after a number input, e.g. {"en":"days","ko":"일"}. */
    val unit: Text = emptyMap(),
    /** Multi-select limit. */
    val maxSelect: Int? = null,
    /**
     * Adds a "none" checkbox next to a text/number input (e.g. "no pain");
     * ticking it stores [Option.value].
     */
    val noneOption: Option? = null,
    /** Column header in exports; defaults to "<CODE>_<id>". */
    val export: String? = null,
)

@Serializable
data class Constraint(
    val id: String,
    val label: Text = emptyMap(),
    /** Items whose numeric answers are summed. */
    val items: List<String>,
    val maxSum: Int,
)

@Serializable
enum class ScoreMethod {
    @SerialName("sum") SUM,
    @SerialName("mean") MEAN,
    /** The single item's value (for counts reported as-is). */
    @SerialName("value") VALUE,
}

@Serializable
data class ScoreRule(
    val key: String,
    val label: Text = emptyMap(),
    val method: ScoreMethod = ScoreMethod.SUM,
    /** Item ids; ["*"] means every scoreable item (choice + number). */
    val items: List<String> = listOf("*"),
    /** Export column; defaults to "<CODE>_<key>". */
    val export: String? = null,
)
