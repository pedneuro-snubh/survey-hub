package org.surveyhub.core.dashboard

import org.surveyhub.core.TestConfig
import org.surveyhub.core.db.DeliveryState
import org.surveyhub.core.db.RosterPatientEntity
import org.surveyhub.core.db.SubmissionEntity
import kotlin.test.Test
import kotlin.test.assertEquals

class RosterStatusTest {

    private val DAY = "2026-07-16"

    private fun roster(vararg p: Triple<String, String, String>) =
        p.mapIndexed { i, (id, name, type) -> RosterPatientEntity(id, name, type, orderIndex = i, clinicDate = DAY) }

    private fun sub(pid: String, code: String, at: Long) =
        SubmissionEntity("$pid-$code", 3, pid, code, 0, 1, """{"answers":{"1":"1"}}""", at, DeliveryState.DELIVERED.name)

    // child-6plus → [PDSS, SDQ, CSHQ]; child-under6 → [CSHQ, BISQ-R]
    private val roster = roster(
        Triple("A", "Alice Test", "child-6plus"),
        Triple("B", "Ben Test", "child-under6"),
        Triple("C", "Cara Test", "child-6plus"),
    )
    private val reg = TestConfig.registry

    @Test
    fun status_reflects_completion_by_roster_membership() {
        val subs = listOf(
            // A: all 3 assigned → DONE
            sub("A", "PDSS", 100), sub("A", "SDQ", 110), sub("A", "CSHQ", 120),
            // B: 1 of 2 → PARTIAL — filled "the day before" (attribution is
            // roster-membership, not fill time, so it still counts here)
            sub("B", "CSHQ", 5),
            // Z: not on this roster → contributes nothing
            sub("Z", "PDSS", 130),
        )
        val rows = RosterStatus.build(reg, roster, subs, clinicDate = DAY)

        assertEquals(listOf("A", "B", "C"), rows.map { it.patientId }) // file order preserved
        assertEquals(RosterStatus.Status.DONE, rows[0].status)
        assertEquals(RosterStatus.Status.PARTIAL, rows[1].status)
        assertEquals(RosterStatus.Status.NONE, rows[2].status) // no submissions at all
        assertEquals(3, rows[0].deviceId)
        assertEquals(setOf("PDSS", "SDQ", "CSHQ"), rows[0].doneCodes)
        assertEquals(listOf("CSHQ", "BISQ-R"), rows[1].assigned)
    }

    @Test
    fun other_dates_roster_rows_are_excluded() {
        val mixed = roster + listOf(RosterPatientEntity("D", "Dan Test", "child-6plus", orderIndex = 0, clinicDate = "2026-07-13"))
        val rows = RosterStatus.build(reg, mixed, emptyList(), clinicDate = DAY)
        assertEquals(listOf("A", "B", "C"), rows.map { it.patientId })
    }

    @Test
    fun return_visit_attributes_to_nearest_roster_date() {
        // A is on both Monday (07-13) and this page's date (07-16).
        val mixed = roster + listOf(RosterPatientEntity("A", "Alice Test", "child-6plus", orderIndex = 0, clinicDate = "2026-07-13"))
        val zone = java.time.ZoneId.of("Asia/Seoul")
        fun ms(iso: String) = java.time.LocalDate.parse(iso).atTime(10, 0).atZone(zone).toInstant().toEpochMilli()

        // Filled Monday → belongs to Monday's page, NOT 07-16 (no pre-lit green).
        val monday = listOf(sub("A", "PDSS", ms("2026-07-13")))
        assertEquals(RosterStatus.Status.NONE, RosterStatus.build(reg, mixed, monday, DAY, zone)[0].status)
        assertEquals(RosterStatus.Status.PARTIAL, RosterStatus.build(reg, mixed, monday, "2026-07-13", zone)[0].status)

        // Filled Thursday → nearest is 07-16 → lights this page.
        val thursday = listOf(sub("A", "PDSS", ms("2026-07-16")))
        assertEquals(RosterStatus.Status.PARTIAL, RosterStatus.build(reg, mixed, thursday, DAY, zone)[0].status)
    }

    @Test
    fun clinician_filter_restricts_rows_and_unfiltered_view_dedups() {
        // Two clinicians share the date; A is listed under both.
        val two = listOf(
            RosterPatientEntity("A", "Alice Test", "child-6plus", orderIndex = 0, clinicDate = DAY, clinician = "Dr. Kim"),
            RosterPatientEntity("B", "Ben Test", "child-under6", orderIndex = 0, clinicDate = DAY, clinician = "Dr. Lee"),
            RosterPatientEntity("A", "Alice Test", "child-6plus", orderIndex = 1, clinicDate = DAY, clinician = "Dr. Lee"),
        )
        assertEquals(listOf("A"), RosterStatus.build(reg, two, emptyList(), DAY, clinician = "Dr. Kim").map { it.patientId })
        assertEquals(listOf("B", "A"), RosterStatus.build(reg, two, emptyList(), DAY, clinician = "Dr. Lee").map { it.patientId })
        // Unfiltered: the shared patient appears once, and completion still attributes.
        val all = RosterStatus.build(reg, two, listOf(sub("B", "CSHQ", 100)), DAY)
        assertEquals(listOf("A", "B"), all.map { it.patientId })
        assertEquals(RosterStatus.Status.PARTIAL, all[1].status)
    }

    @Test
    fun empty_roster_or_no_subs() {
        val rows = RosterStatus.build(reg, roster, emptyList(), clinicDate = DAY)
        assertEquals(3, rows.size)
        assertEquals(listOf(RosterStatus.Status.NONE, RosterStatus.Status.NONE, RosterStatus.Status.NONE), rows.map { it.status })
    }
}
