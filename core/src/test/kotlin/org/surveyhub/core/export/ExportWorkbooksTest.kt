package org.surveyhub.core.export

import org.surveyhub.core.TestConfig
import org.surveyhub.core.roster.XlsxReader
import java.util.zip.ZipInputStream
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * End-to-end export: build a workbook from the shipped survey definitions,
 * read it back sheet by sheet, and check headers, row selection and values.
 */
class ExportWorkbooksTest {

    private fun payload(vararg a: Pair<String, String>, lang: String = "en") =
        """{"lang":"$lang","answers":{${a.joinToString(",") { "\"${it.first}\":\"${it.second}\"" }}}}"""

    private val sessions = listOf(
        ExportWorkbooks.Session(
            patientId = "P001", name = "Alice Test", clinicDate = "2026-07-16", surveySet = "child-6plus-headache", clinician = "Dr. Kim",
            payloads = mapOf(
                "PDSS" to payload(*(1..8).map { "$it" to "2" }.toTypedArray()),
                "HA-DAYS" to payload("1" to "10", "2" to "4", "3" to "15", lang = "ko"),
            ),
        ),
        ExportWorkbooks.Session(
            patientId = "P002", name = "Ben Test", clinicDate = "2026-07-16", surveySet = "child-under6",
            payloads = mapOf("CSHQ" to payload("1" to "3", "34" to "none", "bedtime" to "20:30")),
        ),
    )

    private val bytes = ExportWorkbooks.build(TestConfig.registry, sessions, "en")

    private fun sheetNames(): List<String> {
        ZipInputStream(bytes.inputStream()).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                if (e.name == "xl/workbook.xml") {
                    return Regex("<sheet name=\"([^\"]+)\"").findAll(z.readBytes().decodeToString()).map { it.groupValues[1] }.toList()
                }
            }
        }
        error("no workbook.xml")
    }

    private fun sheet(name: String) = XlsxReader.read(bytes, sheetNames().indexOf(name) + 1)

    private fun List<List<String>>.cell(row: Int, header: String) = this[row][this[0].indexOf(header)]

    @Test
    fun sheets_follow_survey_set_order_and_skip_unused_surveys() =
        assertEquals(listOf("Sessions", "PDSS", "CSHQ", "HA-DAYS", "Scores", "Codebook"), sheetNames())

    @Test
    fun sessions_sheet_lists_every_visit() {
        val s = sheet("Sessions")
        assertEquals(listOf("patient_id", "name", "clinic_date", "survey_set", "clinician", "surveys_completed"), s[0])
        assertEquals("PDSS, HA-DAYS", s.cell(1, "surveys_completed"))
        assertEquals("CSHQ", s.cell(2, "surveys_completed"))
    }

    @Test
    fun survey_sheet_has_one_column_per_item_and_only_its_patients() {
        val ha = sheet("HA-DAYS")
        assertEquals(2, ha.size) // header + P001 only
        assertEquals(listOf("MHD", "MMD", "CCD"), ha[0].takeLast(3)) // item `export` names
        assertEquals("10", ha.cell(1, "MHD"))
        assertEquals("ko", ha.cell(1, "language"))

        val cshq = sheet("CSHQ")
        assertEquals("P002", cshq.cell(1, "patient_id"))
        assertEquals("none", cshq.cell(1, "CSHQ_34"))
        assertEquals("20:30", cshq.cell(1, "CSHQ_bedtime"))
        assertEquals("3", cshq.cell(1, "CSHQ_1"))
    }

    @Test
    fun scores_sheet() {
        val s = sheet("Scores")
        assertEquals("16", s.cell(1, "PDSS_total"))
        assertEquals("15", s.cell(1, "HA-DAYS_CCD"))
        assertEquals("", s.cell(2, "PDSS_total"))
        assertEquals("1", s.cell(2, "CSHQ_bedtime_resistance")) // item 1 is reversed: 3 → 1
    }

    @Test
    fun codebook_explains_values() {
        val cb = sheet("Codebook")
        val pdss3 = cb.first { it[0] == "PDSS" && it[1] == "3" }
        assertEquals("yes", pdss3[4])
        val mhd = cb.first { it[0] == "HA-DAYS" && it[1] == "1" }
        assertEquals("MHD", mhd[2])
        assertEquals("min 0, max 30", mhd[6])
        assert(mhd[5].startsWith("Monthly headache days")) { mhd }
        val cshq = cb.first { it[0] == "CSHQ" && it[1] == "1" }
        assertEquals("(licensed text not included)", cshq[5])
    }
}
