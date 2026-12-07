package org.surveyhub.patient

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.surveyhub.core.crypto.SealedChannel
import org.surveyhub.core.db.DeliveryState
import org.surveyhub.core.db.RosterMeta
import org.surveyhub.core.db.RosterPatientEntity
import org.surveyhub.core.db.SurveyHubDatabase
import org.surveyhub.core.db.toEntity
import org.surveyhub.core.db.toProtocol
import org.surveyhub.protocol.Ack
import org.surveyhub.protocol.Roster
import org.surveyhub.protocol.Submission
import org.surveyhub.protocol.TxnId
import org.surveyhub.protocol.decodeCbor
import org.surveyhub.protocol.encodeCbor
import org.surveyhub.transport.HubSession
import org.surveyhub.transport.LoopbackTransport
import org.surveyhub.transport.mesh.Bundles
import org.surveyhub.transport.mesh.MeshNode
import org.surveyhub.transport.PatientBeaconPolicy

/**
 * Full store-and-forward round over the in-process [LoopbackTransport], driving
 * the *production* Patient [MeshNode] over [RoomLocalData] against a real Hub [HubSession] with
 * two separate in-memory Rooms (Patient + Hub) and sealed payloads. Proves the
 * app-integration wiring end to end without radios: roster push lands, pending
 * submissions drain and flip to DELIVERED, and the Hub stores them.
 */
@RunWith(AndroidJUnit4::class)
class LoopbackSessionTest {

    private lateinit var patientDb: SurveyHubDatabase
    private lateinit var hubDb: SurveyHubDatabase

    @org.junit.Before
    fun setUp() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        patientDb = SurveyHubDatabase.inMemory(ctx)
        hubDb = SurveyHubDatabase.inMemory(ctx)
    }

    @After
    fun tearDown() {
        patientDb.close()
        hubDb.close()
    }

    /** Mirror of HubIngest, inlined so this cross-app test needn't depend on the hub module. */
    private suspend fun ingestIntoHub(channel: SealedChannel, blob: ByteArray): ByteArray {
        val list: List<Submission> = Bundles.open(blob) { channel.open(it) }.submissions
        list.forEach {
            if (hubDb.submissions().byId(it.txnId.key()) == null) {
                hubDb.submissions().upsert(it.toEntity(DeliveryState.DELIVERED))
            }
        }
        return channel.seal(encodeCbor(Ack(list.map { it.txnId })))
    }

    @Test
    fun push_drain_ack_round_updates_both_sides() = runBlocking<Unit> {
        val patientChannel = SealedChannel(deviceId = 1, db = patientDb)
        val hubChannel = SealedChannel(deviceId = 0, db = hubDb)

        // Hub has a roster at v7; Patient is unprovisioned (v0) with two pending surveys.
        hubDb.roster().upsertAll(listOf(RosterPatientEntity("P-1", "Alice Test", "child-6plus-headache")))
        hubDb.meta().setRosterMeta(RosterMeta(id = 0, version = 7))

        val subs = listOf(
            Submission(TxnId(1, 1_752_400_000_000L, 0), 1, "P-1", "PDSS", answersJson = """{"answers":{"1":"2"}}""", completedAt = 1),
            Submission(TxnId(1, 1_752_400_000_001L, 1), 1, "P-1", "SDQ", answersJson = """{"answers":{"1":"0"}}""", completedAt = 2),
        )
        subs.forEach { patientDb.submissions().upsert(it.toEntity(DeliveryState.PENDING)) }

        val fabric = LoopbackTransport(mtu = 23) // small MTU → multi-frame transfers
        val server = MeshNode(1, RoomLocalData(patientDb, patientChannel), relayStore = null,
            seal = { patientChannel.seal(it) }, open = { patientChannel.open(it) })
        fabric.peripheral(deviceId = 1).apply { attachServer(server) }
            .startAdvertising(PatientBeaconPolicy.beacon(1, hasPending = true, rosterVersion = 0))

        val central = fabric.central()
        val beacon = central.scan().first().beacon
        HubSession.run(
            central = central,
            beacon = beacon,
            hubRosterVersion = 7,
            rosterProvider = {
                hubChannel.seal(encodeCbor(Roster(7, hubDb.roster().all().map { it.toProtocol() })))
            },
            ingest = { blob -> ingestIntoHub(hubChannel, blob) },
        )

        // Patient: roster applied at the Hub's version; login lookup now works.
        assertEquals(7, patientDb.meta().rosterVersion())
        assertNotNull(patientDb.roster().lookupByPatientId("P-1"))

        // Patient: rows are cleared on ACK (no PHI lingers) — nothing left.
        assertEquals(0, patientDb.submissions().all().size)

        // Hub: both submissions stored, contents intact.
        val hubRows = hubDb.submissions().byState(DeliveryState.DELIVERED.name).sortedBy { it.completedAt }
        assertEquals(listOf("PDSS", "SDQ"), hubRows.map { it.surveyCode })
        assertEquals("""{"answers":{"1":"2"}}""", hubRows[0].answersJson)
    }
}
