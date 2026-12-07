package org.surveyhub.hub

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.surveyhub.core.config.AppConfig
import org.surveyhub.core.db.DeliveryState
import org.surveyhub.core.db.RosterPatientEntity
import org.surveyhub.core.db.SubmissionEntity
import org.surveyhub.core.db.SurveyHubDatabase
import org.surveyhub.core.export.ExportWorkbooks
import org.surveyhub.core.roster.XlsxReader

/**
 * Room → export sessions → workbook, on-device. Seeds a roster and delivered
 * submissions, resolves sessions via [HubExportController.buildSessions],
 * builds the workbook, and reads the Scores sheet back with [XlsxReader].
 */
@RunWith(AndroidJUnit4::class)
class HubExportControllerTest {

    private lateinit var db: SurveyHubDatabase
    private lateinit var config: AppConfig

    @Before
    fun setUp() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        db = SurveyHubDatabase.inMemory(ctx)
        config = AppConfig.get(ctx)
    }

    @After
    fun tearDown() = db.close()

    private fun sub(txn: String, pid: String, code: String, answers: String, at: Long) =
        SubmissionEntity(txn, 1, pid, code, 0, 1, """{"lang":"en","answers":$answers}""", at, DeliveryState.DELIVERED.name)

    @Test
    fun builds_sessions_and_workbook_from_room() = runBlocking {
        db.roster().upsertAll(
            listOf(RosterPatientEntity("P-1", "Alice Test", "child-6plus", clinicDate = "2026-07-14", clinician = "Dr. Kim")),
        )
        // completedAt must fall within the export date's day-window (export is day-scoped).
        val day = java.time.LocalDate.parse("2026-07-14")
        val noon = day.atTime(12, 0).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        db.submissions().upsert(sub("a", "P-1", "PDSS", (1..8).joinToString(",", "{", "}") { "\"$it\":\"2\"" }, noon))
        db.submissions().upsert(sub("b", "P-1", "SDQ", (1..25).joinToString(",", "{", "}") { "\"$it\":\"1\"" }, noon + 1000))

        val sessions = HubExportController(db, config).buildSessions("2026-07-14")
        assertEquals(1, sessions.size)
        assertEquals("Alice Test", sessions[0].name)
        assertEquals("Dr. Kim", sessions[0].clinician)

        val bytes = ExportWorkbooks.build(config.surveys, sessions, "en")
        // Sheets: Sessions, PDSS, SDQ, Scores, Codebook
        val scores = XlsxReader.read(bytes, sheet = 4)
        assertEquals("16", scores[1][scores[0].indexOf("PDSS_total")])
        assertEquals("20", scores[1][scores[0].indexOf("SDQ_total_difficulties")])
    }
}
