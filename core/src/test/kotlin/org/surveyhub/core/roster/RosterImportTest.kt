package org.surveyhub.core.roster

import org.surveyhub.core.export.XlsxWriter
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class RosterImportTest {

    private val sets = setOf("child-6plus", "child-under6")
    private val today = LocalDate.of(2026, 7, 1)

    private fun csv(text: String, name: String = "roster.csv") =
        RosterImport.parse(text.trimIndent().toByteArray(), name, sets, today = today)

    @Test
    fun csv_with_all_columns() {
        val rows = csv(
            """
            patient_id,name,survey_set,clinic_date,clinician,language
            P001,Alice Test,child-6plus,2026-07-16,Dr. Kim,KO
            P002,"Test, Ben",child-under6,2026-07-16,,
            """,
        )
        assertEquals(
            listOf(
                RosterRow("P001", "Alice Test", "child-6plus", "2026-07-16", "Dr. Kim", "ko"),
                RosterRow("P002", "Test, Ben", "child-under6", "2026-07-16", "", ""),
            ),
            rows,
        )
    }

    @Test
    fun header_aliases_and_preamble_rows() {
        val rows = csv(
            """
            Clinic list exported 2026-07-10
            환자번호;환자명;설문세트;진료일
            P001;홍길동;child-6plus;2026/7/16
            """,
        )
        assertEquals(RosterRow("P001", "홍길동", "child-6plus", "2026-07-16"), rows.single())
    }

    @Test
    fun date_from_filename_when_no_date_column() {
        val body = "patient_id,name,survey_set\nP001,Alice Test,child-6plus\n"
        assertEquals("2026-07-16", csv(body, "2026-07-16_morning.csv").single().clinicDate)
        assertEquals("2026-07-16", csv(body, "7.16 morning.csv").single().clinicDate)
    }

    @Test
    fun xlsx_roster_with_excel_date_serial() {
        val bytes = XlsxWriter.write(
            "Sheet1",
            listOf("Patient ID", "Name", "Survey Set", "Clinic Date"),
            listOf(listOf("P001", "Alice Test", "child-6plus", 46219)),
        )
        val row = RosterImport.parse(bytes, "list.xlsx", sets, today = today).single()
        assertEquals("2026-07-16", row.clinicDate)
    }

    @Test
    fun bad_rows_reject_the_whole_file_with_every_problem() {
        val e = assertFailsWith<RosterImportException> {
            csv(
                """
                patient_id,name,survey_set,clinic_date
                P001,Alice Test,child-6plus,2026-07-16
                P002,,child-6plus,2026-07-16
                P003,Cara Test,adults,2026-07-16
                P001,Alice Test,child-6plus,2026-07-16
                P004,Dan Test,child-6plus,someday
                """,
            )
        }
        assertEquals(
            listOf(
                RosterProblemKind.EMPTY_FIELD to 3,
                RosterProblemKind.UNKNOWN_SURVEY_SET to 4,
                RosterProblemKind.DUPLICATE_PATIENT to 5,
                RosterProblemKind.BAD_DATE to 6,
            ),
            e.problems.map { it.kind to it.row },
        )
    }

    @Test
    fun structural_problems() {
        fun kind(text: String, name: String = "r.csv") =
            assertFailsWith<RosterImportException> { csv(text, name) }.problems.single().kind
        assertEquals(RosterProblemKind.NO_HEADER, kind("a,b\n1,2"))
        assertEquals(RosterProblemKind.MISSING_COLUMN, kind("patient_id,name\nP1,A"))
        assertEquals(RosterProblemKind.NO_DATE, kind("patient_id,name,survey_set\nP1,A,child-6plus", "list.csv"))
        assertEquals(RosterProblemKind.NO_ROWS, kind("patient_id,name,survey_set,clinic_date\n,,,"))
        assertEquals(RosterProblemKind.UNSUPPORTED_FORMAT, kind("x", "list.pdf"))
    }

    @Test
    fun csv_parser_handles_quotes_and_crlf() {
        assertEquals(
            listOf(listOf("a", "b \"x\"", "c,d"), listOf("1", "", "3")),
            Csv.parse("a,\"b \"\"x\"\"\",\"c,d\"\r\n1,,3\r\n"),
        )
        assertTrue(Csv.parse("﻿id\nP1")[0][0] == "id") // Excel's UTF-8 BOM
    }
}
