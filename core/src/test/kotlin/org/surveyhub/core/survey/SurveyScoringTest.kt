package org.surveyhub.core.survey

import org.surveyhub.core.TestConfig
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Generic scoring checked against the shipped survey files. Expected values
 * follow each instrument's published scoring; the PDSS, PED-MIDAS and HA-DAYS
 * cases are also the golden values of the hand-written code this project
 * started from.
 */
class SurveyScoringTest {

    private fun answers(vararg pairs: Pair<String, String>) = Answers("en", pairs.toMap())
    private fun all(def: SurveyDefinition, value: String) =
        Answers("en", def.items.filter { it.type == ItemType.CHOICE }.associate { it.id to value })

    // ── CSHQ: official 8 subscales + 33-item total (Owens et al. 2000) ───────
    private val cshq = TestConfig.survey("CSHQ")

    @Test
    fun cshq_all_ones() = assertEquals(
        mapOf(
            "bedtime_resistance" to 10, "sleep_onset_delay" to 3, "sleep_duration" to 7, "sleep_anxiety" to 4,
            "night_wakings" to 3, "parasomnias" to 7, "sleep_disordered_breathing" to 3, "daytime_sleepiness" to 10,
            "total" to 45, // 33 items, 6 of them reversed (1 → 3)
        ),
        SurveyScoring.score(cshq, all(cshq, "1")),
    )

    @Test
    fun cshq_all_threes() = assertEquals(
        mapOf(
            "bedtime_resistance" to 14, "sleep_onset_delay" to 1, "sleep_duration" to 5, "sleep_anxiety" to 12,
            "night_wakings" to 9, "parasomnias" to 21, "sleep_disordered_breathing" to 9, "daytime_sleepiness" to 22,
            "total" to 87, // 99 minus 2 for each of the 6 reversed items
        ),
        SurveyScoring.score(cshq, all(cshq, "3")),
    )

    @Test
    fun cshq_shared_items_count_once_in_total() {
        // Items 7 and 12 belong to both bedtime resistance and sleep anxiety.
        val s = SurveyScoring.score(cshq, answers("7" to "3", "12" to "3"))
        assertEquals(6, s["bedtime_resistance"]); assertEquals(6, s["sleep_anxiety"]); assertEquals(6, s["total"])
    }

    @Test
    fun cshq_unscored_items_and_fill_ins_ignored() {
        val a = all(cshq, "1").values + mapOf("5" to "3", "43" to "3", "34" to "30", "bedtime" to "21:00", "duration" to "600")
        assertEquals(45 + 0, SurveyScoring.score(cshq, Answers("en", a))["total"]) // 5 and 43 are not in any subscale
    }

    // ── PDSS ─────────────────────────────────────────────────────────────────
    private val pdss = TestConfig.survey("PDSS")

    @Test
    fun pdss_all_twos() = assertEquals(mapOf("total" to 16), SurveyScoring.score(pdss, all(pdss, "2")))

    @Test
    fun pdss_item3_reversed() {
        val a = all(pdss, "0").values.toMutableMap().apply { put("3", "4") }
        assertEquals(0, SurveyScoring.score(pdss, Answers("en", a))["total"])
    }

    @Test
    fun pdss_partial_answers_partial_total() =
        assertEquals(5, SurveyScoring.score(pdss, answers("1" to "2", "5" to "3"))["total"])

    @Test
    fun no_answers_means_no_score_not_zero() {
        assertEquals(emptyMap(), SurveyScoring.score(pdss, all(pdss, "N/A")))
        assertEquals(emptyMap(), SurveyScoring.score(pdss, Answers("en", emptyMap())))
    }

    // ── SDQ: official subscales ──────────────────────────────────────────────
    private val sdq = TestConfig.survey("SDQ")

    @Test
    fun sdq_all_twos() {
        val s = SurveyScoring.score(sdq, all(sdq, "2"))
        // Each difficulty subscale has 5 items; reversed items (7, 11, 14, 21, 25) score 0.
        assertEquals(10, s["emotional"])
        assertEquals(8, s["conduct"]) // item 7 reversed
        assertEquals(6, s["hyperactivity"]) // items 21, 25 reversed
        assertEquals(6, s["peer"]) // items 11, 14 reversed
        assertEquals(10, s["prosocial"])
        assertEquals(30, s["total_difficulties"]) // prosocial excluded
    }

    // ── PED-MIDAS ────────────────────────────────────────────────────────────
    private val ped = TestConfig.survey("PED-MIDAS")

    @Test
    fun pedmidas_sum_skips_garbage() {
        assertEquals(12, SurveyScoring.score(ped, answers("1" to "5", "2" to "N/A", "3" to "7"))["total"])
        assertEquals(8, SurveyScoring.score(ped, answers("1" to "5", "2" to "abc", "3" to "3"))["total"])
    }

    @Test
    fun pedmidas_group_caps() {
        val atLimit = answers("1" to "30", "2" to "20", "3" to "40", "4" to "90", "5" to "40", "6" to "50")
        assertEquals(emptyList(), SurveyScoring.violatedConstraints(ped, atLimit).map { it.id })
        val over = answers("1" to "50", "2" to "50", "3" to "50", "4" to "50", "5" to "50", "6" to "90")
        assertEquals(listOf("school", "activities"), SurveyScoring.violatedConstraints(ped, over).map { it.id })
    }

    // ── HA-DAYS: three separate counts, never summed ─────────────────────────
    private val ha = TestConfig.survey("HA-DAYS")

    @Test
    fun hadays_reports_each_count() {
        assertEquals(mapOf("MHD" to 10, "MMD" to 4, "CCD" to 15), SurveyScoring.score(ha, answers("1" to "10", "2" to "4", "3" to "15")))
        assertEquals(mapOf("MMD" to 0), SurveyScoring.score(ha, answers("2" to "0")))
    }

    @Test
    fun hadays_headache_plus_clear_days_capped_at_30() {
        assertEquals(emptyList(), SurveyScoring.violatedConstraints(ha, answers("1" to "10", "2" to "30", "3" to "20")).map { it.id })
        assertEquals(listOf("mhd_ccd"), SurveyScoring.violatedConstraints(ha, answers("1" to "11", "3" to "20")).map { it.id })
    }

    // ── Labels and completeness ──────────────────────────────────────────────
    private val bisq = TestConfig.survey("BISQ-R")

    @Test
    fun labels_decode_choices_none_and_durations() {
        assertEquals("2 (Somewhat easy)", SurveyScoring.label(bisq, "Q14", "2", "en"))
        assertEquals("2 (약간 쉬움)", SurveyScoring.label(bisq, "Q14", "2", "ko"))
        assertEquals("2 (Somewhat easy)", SurveyScoring.label(bisq, "Q14", "2", "ja")) // no Japanese: falls back to English
        assertEquals("1 (Bath) / 5 (Read books/being read to)", SurveyScoring.label(bisq, "Q2", "1,5", "en"))
        assertEquals("9:30", SurveyScoring.label(bisq, "Q26", "570", "en"))
        assertEquals("none", SurveyScoring.label(cshq, "34", "none", "en")) // licensed: label not shipped
        assertEquals("", SurveyScoring.label(bisq, "Q14", null, "en"))
    }

    @Test
    fun licensed_surveys_label_with_bare_values() =
        assertEquals("2", SurveyScoring.label(cshq, "1", "2", "en"))

    @Test
    fun missing_required_lists_unanswered_items() {
        val missing = SurveyScoring.missingRequired(ha, answers("1" to "3"))
        assertEquals(listOf("2", "3"), missing)
        assertTrue(SurveyScoring.missingRequired(ha, answers("1" to "3", "2" to "0", "3" to "0")).isEmpty())
    }

    @Test
    fun payload_parse_is_lenient() {
        assertEquals(Answers("ko", mapOf("1" to "2")), Answers.parse("""{"lang":"ko","answers":{"1":"2","2":null}}"""))
        assertEquals(Answers("", emptyMap()), Answers.parse("not json"))
        assertEquals(Answers("", emptyMap()), Answers.parse(null))
    }
}
