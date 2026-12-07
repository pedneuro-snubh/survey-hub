package org.surveyhub.hub

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.surveyhub.core.crypto.SealedChannel
import org.surveyhub.core.db.DeliveryState
import org.surveyhub.core.db.SurveyHubDatabase
import org.surveyhub.core.db.toEntity
import org.surveyhub.protocol.Ack
import org.surveyhub.protocol.Submission
import org.surveyhub.protocol.TxnId
import org.surveyhub.protocol.decodeCbor
import org.surveyhub.protocol.encodeCbor

/**
 * On-device verification of Hub ingest: a sealed submission batch is stored,
 * acked in full, and re-delivering the same batch is idempotent (dedup by
 * txnId) while still acking — so a lost ACK can be recovered without dupes.
 */
@RunWith(AndroidJUnit4::class)
class HubIngestTest {

    private lateinit var hubDb: SurveyHubDatabase
    private lateinit var patientDb: SurveyHubDatabase

    @Before
    fun setUp() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        hubDb = SurveyHubDatabase.inMemory(ctx)
        patientDb = SurveyHubDatabase.inMemory(ctx) // just to source a patient-sealed blob
    }

    @After
    fun tearDown() {
        hubDb.close()
        patientDb.close()
    }

    @Test
    fun ingest_stores_all_then_dedups_on_redelivery() = runBlocking<Unit> {
        val hubChannel = SealedChannel(deviceId = 0, db = hubDb)
        val patientChannel = SealedChannel(deviceId = 1, db = patientDb)

        val subs = listOf(
            Submission(TxnId(1, 1_752_400_000_000L, 0), 1, "P-1", "PDSS", answersJson = "{}", completedAt = 1),
            Submission(TxnId(1, 1_752_400_000_001L, 1), 1, "P-1", "SDQ", answersJson = "{}", completedAt = 2),
        )

        // First delivery: both stored, both acked.
        val ack1 = decodeCbor<Ack>(
            hubChannel.open(HubIngest.ingest(hubDb, hubChannel, patientChannel.seal(encodeCbor(subs)))),
        )
        assertEquals(2, ack1.txnIds.size)
        assertEquals(2, hubDb.submissions().byState(DeliveryState.DELIVERED.name).size)

        // Re-delivery of the SAME batch (simulating a lost ACK): still acked, no dupes.
        val ack2 = decodeCbor<Ack>(
            hubChannel.open(HubIngest.ingest(hubDb, hubChannel, patientChannel.seal(encodeCbor(subs)))),
        )
        assertEquals(2, ack2.txnIds.size)
        assertEquals(2, hubDb.submissions().byState(DeliveryState.DELIVERED.name).size) // unchanged
    }
}
