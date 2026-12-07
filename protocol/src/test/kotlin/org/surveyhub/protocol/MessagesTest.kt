package org.surveyhub.protocol

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class MessagesTest {

    @Test
    fun `submission cbor round-trips including txnId`() {
        val sub = Submission(
            txnId = TxnId(deviceId = 2, epochMillis = 1_752_400_000_000L, counter = 5),
            deviceId = 2,
            patientId = "P-00017",
            surveyCode = "K-CSHQ",
            answersJson = """{"answers":{"q1":"3","q2":"0"},"subjective":{"bedtime":"21:30"}}""",
            completedAt = 1_752_400_050_000L,
        )
        assertEquals(sub, decodeCbor<Submission>(encodeCbor(sub)))
    }

    @Test
    fun `segmented submission carries seg fields`() {
        val seg = Submission(
            txnId = TxnId(1, 10, 0), deviceId = 1, patientId = "P1", surveyCode = "BISQ-R",
            segIndex = 1, segTotal = 3, answersJson = """{"answers":{"a":"b"}}""", completedAt = 20,
        )
        assertEquals(seg, decodeCbor<Submission>(encodeCbor(seg)))
    }

    @Test
    fun `roster and ack cbor round-trip`() {
        val roster = Roster(
            version = 7,
            patients = listOf(
                RosterPatient("P1", "홍길동", "child-6plus", language = "ko"),
                RosterPatient("P2", "Ben Test", "child-under6-headache"),
            ),
        )
        assertEquals(roster, decodeCbor<Roster>(encodeCbor(roster)))

        val ack = Ack(txnIds = listOf(TxnId(1, 10, 0), TxnId(2, 11, 3)))
        assertEquals(ack, decodeCbor<Ack>(encodeCbor(ack)))
    }

    @Test
    fun `beacon cbor round-trips`() {
        val beacon = Beacon(
            deviceId = 3,
            flags = Beacon.FLAG_HAS_PENDING_DATA or Beacon.FLAG_ROSTER_STALE,
            rosterVersion = 4,
        )
        assertEquals(beacon, decodeCbor<Beacon>(encodeCbor(beacon)))
    }

    @Test
    fun `bad segmentation is rejected`() {
        assertFailsWith<IllegalArgumentException> {
            Submission(TxnId(1, 1, 0), 1, "P", "S", segIndex = 3, segTotal = 3, answersJson = "{}", completedAt = 1)
        }
    }
}
