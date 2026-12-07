package org.surveyhub.hub

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.surveyhub.core.db.SurveyHubDatabase
import org.surveyhub.core.roster.RosterRow

/**
 * On-device verification of the roster apply path: rows → Room
 * roster_patients + version bump, with re-import replacing prior rows. File
 * parsing itself is covered by :core's RosterImportTest.
 */
@RunWith(AndroidJUnit4::class)
class HubRosterImportTest {

    private lateinit var db: SurveyHubDatabase

    @Before
    fun setUp() {
        db = SurveyHubDatabase.inMemory(InstrumentationRegistry.getInstrumentation().targetContext)
    }

    @After
    fun tearDown() = db.close()

    @Test
    fun applyRoster_populates_per_date_and_bumps_then_replaces() = runBlocking<Unit> {
        // Two dates at once: a week's rosters coexist.
        val s1 = applyRoster(
            db,
            listOf(
                RosterRow("1001", "Alice Test", "child-6plus-headache", "2026-07-13"),
                RosterRow("1002", "Ben Test", "child-under6", "2026-07-13"),
                RosterRow("1003", "Cara Test", "child-6plus", "2026-07-16", language = "ko"),
            ),
        )
        assertEquals(1, s1.version)
        assertEquals(3, db.roster().all().size)
        assertEquals("2026-07-13", db.roster().all().first { it.patientId == "1001" }.clinicDate)
        val cara = db.roster().lookupByPatientId("1003")!!
        assertEquals("child-6plus", cara.surveySet)
        assertEquals("ko", cara.language)

        // Re-import replaces the whole roster and bumps the version.
        val s2 = applyRoster(db, listOf(RosterRow("1009", "Dan Test", "child-6plus", "2026-07-20")))
        assertEquals(2, s2.version)
        assertEquals(1, db.roster().all().size)
        assertNull(db.roster().lookupByPatientId("1001"))
    }

    @Test
    fun two_clinicians_coexist_on_one_date() = runBlocking<Unit> {
        applyRoster(
            db,
            listOf(
                RosterRow("2001", "Eve Test", "child-6plus", "2026-08-13", clinician = "Dr. Kim"),
                RosterRow("2002", "Finn Test", "child-under6", "2026-08-13", clinician = "Dr. Lee"),
            ),
        )
        val all = db.roster().all()
        assertEquals(2, all.size)
        assertEquals(setOf("Dr. Kim", "Dr. Lee"), all.map { it.clinician }.toSet())
    }
}
