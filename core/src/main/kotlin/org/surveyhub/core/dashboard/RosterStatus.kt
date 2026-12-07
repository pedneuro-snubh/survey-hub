package org.surveyhub.core.dashboard

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import org.surveyhub.core.survey.SurveyRegistry
import org.surveyhub.core.db.RosterPatientEntity
import org.surveyhub.core.db.SubmissionEntity

/**
 * The clinician dashboard's top-level view: one row per roster patient (in
 * imported file order), with completion status.
 * Status maps to a light: DONE=green (all assigned surveys in), PARTIAL=
 * yellow (some), NONE=grey (nothing yet).
 *
 * Attribution is by roster membership, not fill time: a submission counts on
 * the page whose roster contains its patient, whenever it was filled (a 07-16
 * patient filling on 07-15 still lights the 07-16 page). If the patient is on
 * several loaded roster dates (a return visit within the retention window), the
 * date nearest the fill time wins — so Monday's fills don't pre-light Friday's
 * page. Lifetime is bounded by the export/purge cycle: deleting a day's export
 * folder purges its submissions, which clears these rows too.
 */
object RosterStatus {

    enum class Status { DONE, PARTIAL, NONE }

    data class Row(
        val patientId: String,
        val name: String,
        val surveySet: String,
        val clinician: String,
        /** Tablet used that day (0 = none yet). */
        val deviceId: Int,
        val assigned: List<String>,
        val doneCodes: Set<String>,
        val status: Status,
        /** Submitted surveys (scored, with answers) for the drill-down. */
        val surveys: List<Dashboard.SurveyResult>,
    )

    /**
     * @param clinician restrict to one clinician's patients for the date;
     *   null = everyone. With null, a patient listed under two clinicians appears once.
     */
    fun build(
        registry: SurveyRegistry,
        roster: List<RosterPatientEntity>,
        submissions: List<SubmissionEntity>,
        clinicDate: String,
        zone: ZoneId = ZoneId.systemDefault(),
        clinician: String? = null,
    ): List<Row> {
        val datesByPatient = roster
            .filter { it.clinicDate.isNotEmpty() }
            .groupBy({ it.patientId }, { it.clinicDate })
            .mapValues { (_, dates) -> dates.distinct() } // same date under two clinicians = one date
        val byPatient = submissions
            .filter { attributedDate(it, datesByPatient[it.patientId].orEmpty(), zone) == clinicDate }
            .groupBy { it.patientId }

        return roster
            .filter { it.clinicDate == clinicDate && (clinician == null || it.clinician == clinician) }
            .distinctBy { it.patientId }
            .map { p ->
            val subs = byPatient[p.patientId].orEmpty()
            val assigned = registry.set(p.surveySet)?.surveys.orEmpty()
            val results = Dashboard.surveyResults(registry, subs)
            val doneCodes = results.map { it.surveyCode }.toSet()
            val status = when {
                doneCodes.isEmpty() -> Status.NONE
                assigned.isNotEmpty() && assigned.all { it in doneCodes } -> Status.DONE
                else -> Status.PARTIAL
            }
            Row(
                patientId = p.patientId,
                name = p.name,
                surveySet = p.surveySet,
                clinician = p.clinician,
                deviceId = subs.maxByOrNull { it.completedAt }?.deviceId ?: 0,
                assigned = assigned,
                doneCodes = doneCodes,
                status = status,
                surveys = results,
            )
        }
    }

    /**
     * Which of the patient's roster dates a submission belongs to. One date →
     * that date, regardless of when it was filled. Several dates (return visit)
     * → the date nearest the fill time. No roster dates → null (never shown).
     */
    private fun attributedDate(sub: SubmissionEntity, dates: List<String>, zone: ZoneId): String? =
        when {
            dates.isEmpty() -> null
            dates.size == 1 -> dates.first()
            else -> {
                val filled = Instant.ofEpochMilli(sub.completedAt).atZone(zone).toLocalDate()
                dates.minByOrNull { abs(ChronoUnit.DAYS.between(LocalDate.parse(it), filled)) }
            }
        }
}
