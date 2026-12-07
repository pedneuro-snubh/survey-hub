package org.surveyhub.core.survey

import org.surveyhub.core.TestConfig
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Guards the shipped `config/` folder. If you add or edit a survey and this
 * test fails, the message tells you which file and item is wrong.
 */
class SurveyConfigTest {

    private val reg = TestConfig.registry

    @Test
    fun shipped_config_loads_and_validates() {
        assertEquals(setOf("BISQ-R", "CSHQ", "HA-DAYS", "PDSS", "PED-MIDAS", "SDQ"), reg.surveys.keys)
        assertTrue(reg.sets.isNotEmpty())
    }

    /** English is required everywhere; other languages are optional and fall back to English. */
    @Test
    fun english_text_is_present_everywhere() {
        val gaps = mutableListOf<String>()
        for (d in reg.surveys.values) {
            if ("en" !in d.title) gaps += "${d.code}: title missing 'en'"
            if (d.license.textIncluded) {
                d.sections.flatMap { it.items }.filter { "en" !in it.text }.forEach { gaps += "${d.code} item '${it.id}': text missing 'en'" }
                (d.scales.values.flatMap { it.options } + d.items.flatMap { it.options.orEmpty() })
                    .filter { "en" !in it.label }.forEach { gaps += "${d.code} option '${it.value}': label missing 'en'" }
            } else if (d.license.url.isEmpty()) {
                gaps += "${d.code}: licensed instrument needs a license.url saying where to obtain it"
            }
        }
        for (s in reg.sets.values) if ("en" !in s.label) gaps += "set ${s.id}: label missing 'en'"
        assertTrue(gaps.isEmpty(), gaps.distinct().joinToString("\n"))
    }

    @Test
    fun every_survey_has_a_citation() {
        for (d in reg.surveys.values) {
            assertTrue(d.citation.isNotEmpty(), "${d.code}: no citation")
            assertTrue(d.citation.none { it.startsWith("CITE:") }, "${d.code}: citation placeholder left in")
        }
    }

    @Test
    fun licensed_instruments_ship_no_item_text() {
        for (code in listOf("CSHQ", "PDSS", "SDQ", "PED-MIDAS")) {
            val d = reg.survey(code)!!
            assertEquals(false, d.license.textIncluded, code)
            assertTrue(d.items.all { it.text.isEmpty() }, "$code ships item text")
            assertTrue(d.items.flatMap { d.optionsFor(it) }.all { it.label.isEmpty() }, "$code ships option labels")
        }
    }

    @Test
    fun validator_reports_broken_definitions() {
        val broken = """
            {"code":"X","title":{"en":"X"},"sections":[{"id":"s","items":[
              {"id":"1","type":"choice","scale":"nope","text":{"en":"q"}},
              {"id":"1","type":"number","reverse":true,"text":{"en":"q"}}
            ]}],"scores":[{"key":"t","items":["9"]}]}
        """
        val e = assertFailsWith<SurveyConfigException> {
            SurveyRegistry.load(listOf(broken), """{"sets":[{"id":"a","surveys":["X","Y"]}]}""")
        }
        val msg = e.message!!
        listOf("unknown scale 'nope'", "duplicate item id '1'", "only choice items can be reverse-scored",
            "unknown item '9'", "unknown survey 'Y'").forEach { assertTrue(it in msg, "expected '$it' in:\n$msg") }
    }
}
