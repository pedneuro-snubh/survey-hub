package org.surveyhub.patient

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.surveyhub.core.config.AppConfig
import org.surveyhub.core.db.SurveyHubDatabase
import org.surveyhub.protocol.Roster
import org.surveyhub.protocol.RosterPatient

/**
 * On-device (Patient tablet) verification of the Phase-8 roster-apply path: a
 * protocol [Roster] pushed from the Hub lands in Room, the version mirrors the
 * pushed value (never bumped), and login-time lookup + assignment then works.
 */
@RunWith(AndroidJUnit4::class)
class PatientRosterStoreTest {

    private lateinit var db: SurveyHubDatabase

    @Before
    fun setUp() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        db = SurveyHubDatabase.inMemory(ctx)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun apply_persists_patients_and_mirrors_version() = runBlocking<Unit> {
        val roster = Roster(
            version = 5,
            patients = listOf(
                RosterPatient("P-1", "Alice Test", "child-6plus-headache"),
                RosterPatient("P-2", "Ben Test", "child-under6"),
            ),
        )

        PatientRosterStore.apply(db, roster)

        assertEquals(5, db.meta().rosterVersion())
        assertEquals(5, PatientRosterStore.localVersion(db))
        assertEquals(2, db.roster().all().size)

        // Login-time lookup + survey set now work off the pushed roster.
        val p1 = db.roster().lookupByPatientId("P-1")!!
        val config = AppConfig.get(InstrumentationRegistry.getInstrumentation().targetContext)
        assertEquals(
            listOf("PED-MIDAS", "HA-DAYS", "PDSS", "SDQ", "CSHQ"),
            PatientSession.forPatient(p1, config)!!.surveys,
        )
    }

    @Test
    fun apply_replaces_in_place_and_sets_received_version() = runBlocking<Unit> {
        PatientRosterStore.apply(db, Roster(3, listOf(RosterPatient("OLD", "Old Test", "child-under6"))))
        // A newer push drops the stale patient and adopts the Hub's version verbatim.
        PatientRosterStore.apply(db, Roster(4, listOf(RosterPatient("P-9", "New Test", "child-6plus"))))

        assertEquals(4, db.meta().rosterVersion())
        assertNull(db.roster().lookupByPatientId("OLD"))
        assertEquals("New Test", db.roster().lookupByPatientId("P-9")!!.name)
    }
}
