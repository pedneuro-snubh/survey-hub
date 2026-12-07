package org.surveyhub.core.dashboard

import org.surveyhub.core.TestConfig
import org.surveyhub.core.db.DeliveryState
import org.surveyhub.core.db.SubmissionEntity
import kotlin.test.Test
import kotlin.test.assertEquals

class DashboardTest {

    private fun sub(txn: String, device: Int, pid: String, code: String, answers: String, at: Long) =
        SubmissionEntity(
            txnId = txn, deviceId = device, patientId = pid, surveyCode = code,
            segIndex = 0, segTotal = 1,
            answersJson = """{"answers":$answers}""", completedAt = at,
            state = DeliveryState.DELIVERED.name,
        )

    @Test
    fun groups_by_device_and_patient_and_scores() {
        val subs = listOf(
            sub("a", 1, "P-1", "PDSS", (1..8).joinToString(",", "{", "}") { "\"$it\":\"2\"" }, at = 10),
            sub("b", 1, "P-1", "SDQ", (1..25).joinToString(",", "{", "}") { "\"$it\":\"1\"" }, at = 20),
            sub("c", 2, "P-9", "BISQ-R", """{"Q0":"1"}""", at = 30),
        )
        val cards = Dashboard.build(TestConfig.registry, subs)

        assertEquals(2, cards.size)
        // Most-recent-activity first → P-9 (t=30) before P-1 (t=20).
        assertEquals("P-9", cards[0].patientId)
        assertEquals(2, cards[0].deviceId)
        assertEquals(emptyMap(), cards[0].surveys.single().score) // BISQ-R defines no scores

        val p1 = cards[1]
        assertEquals(listOf("PDSS", "SDQ"), p1.surveys.map { it.surveyCode }) // by completedAt
        assertEquals(16, p1.surveys[0].score["total"])
        // SDQ all "1": total difficulties = 20 items, reverses of 1 stay 1
        assertEquals(20, p1.surveys[1].score["total_difficulties"])
        assertEquals(5, p1.surveys[1].score["prosocial"])
        assertEquals(20, p1.lastActivity)
    }

    @Test
    fun duplicate_survey_collapses_to_latest() {
        val subs = listOf(
            sub("a", 1, "P-1", "PDSS", """{"1":"2"}""", at = 10),
            sub("b", 1, "P-1", "PDSS", """{"1":"2","2":"2"}""", at = 40), // re-send, newer
        )
        val card = Dashboard.build(TestConfig.registry, subs).single()
        assertEquals(1, card.surveys.size)
        assertEquals(4, card.surveys[0].score["total"]) // latest payload (2+2)
        assertEquals(40, card.surveys[0].completedAt)
    }

    @Test
    fun empty_input_empty_dashboard() = assertEquals(emptyList(), Dashboard.build(TestConfig.registry, emptyList()))
}
