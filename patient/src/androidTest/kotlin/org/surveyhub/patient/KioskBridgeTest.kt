package org.surveyhub.patient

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
import org.surveyhub.core.db.SurveyHubDatabase
import org.surveyhub.protocol.TxnIdGenerator

/**
 * On-device verification of the persistence path: roster lookup → survey set
 * (from the packaged config) → KioskBridge.saveSurvey → PENDING Room row.
 */
@RunWith(AndroidJUnit4::class)
class KioskBridgeTest {

    private lateinit var db: SurveyHubDatabase
    private lateinit var config: AppConfig

    @Before
    fun setUp() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        db = SurveyHubDatabase.inMemory(ctx)
        config = AppConfig.get(ctx)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun login_assignment_and_full_save_persists_pending_row() = runBlocking<Unit> {
        db.roster().upsertAll(
            listOf(RosterPatientEntity("P-1", "Alice Test", "child-6plus-headache", language = "ko")),
        )
        val patient = db.roster().lookupByPatientId("P-1")!!
        val session = PatientSession.forPatient(patient, config)!!

        assertEquals(listOf("PED-MIDAS", "HA-DAYS", "PDSS", "SDQ", "CSHQ"), session.surveys)
        assertEquals("ko", session.lang)

        val bridge = KioskBridge(db, deviceId = 1, session = session, txnGen = TxnIdGenerator(1), clock = { 1_752_400_000_000L })
        val answers = """{"lang":"ko","answers":{"1":"3","2":"0"}}"""
        bridge.saveSurvey("PDSS", answers, partial = false)
        bridge.saveSurvey("NOT-IN-SET", answers, partial = false) // ignored

        val pending = db.submissions().byState(DeliveryState.PENDING.name)
        assertEquals(1, pending.size)
        val row = pending[0]
        assertEquals("PDSS", row.surveyCode)
        assertEquals(1, row.deviceId)
        assertEquals("P-1", row.patientId)
        assertEquals(answers, row.answersJson)
        assertEquals(22, row.txnId.length) // 11 bytes hex
    }

    @Test
    fun partial_save_does_not_persist() = runBlocking<Unit> {
        db.roster().upsertAll(
            listOf(RosterPatientEntity("P-2", "Ben Test", "child-under6")),
        )
        val session = PatientSession.forPatient(db.roster().lookupByPatientId("P-2")!!, config)!!
        val bridge = KioskBridge(db, 1, session, TxnIdGenerator(1), clock = { 1L })

        bridge.saveSurvey("CSHQ", """{"answers":{}}""", partial = true)

        assertEquals(0, db.submissions().byState(DeliveryState.PENDING.name).size)
    }
}
