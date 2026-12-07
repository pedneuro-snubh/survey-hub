package org.surveyhub.core.dashboard

import org.surveyhub.core.db.SubmissionEntity
import org.surveyhub.core.survey.Answers
import org.surveyhub.core.survey.SurveyRegistry
import org.surveyhub.core.survey.SurveyScoring

/**
 * Turns the flat submission table into the clinician dashboard model: one card per
 * (deviceId, patientId), each listing its surveys with computed scores. Pure —
 * fed by `submissions().observeAll()` so the Compose view updates reactively as
 * the Hub drains tablets. Provenance (`deviceId` → Tablet N) rides along so the
 * clinician can see which tablet a result came from (and chase a walked-off one).
 */
object Dashboard {

    data class SurveyResult(
        val surveyCode: String,
        /** Score key → value (empty when the survey defines no scores or nothing scoreable was answered). */
        val score: Map<String, Number>,
        /** Parsed answers from the latest submission, for the per-question drill-down. */
        val answers: Answers,
        val completedAt: Long,
    )

    data class PatientCard(
        val deviceId: Int,
        val patientId: String,
        val surveys: List<SurveyResult>,
        val lastActivity: Long,
    )

    /**
     * Group + score. Duplicate submissions of the same survey (re-sends,
     * segments) collapse to the latest by `completedAt`. Cards are ordered
     * most-recently-active first; surveys within a card by completion time.
     */
    fun build(registry: SurveyRegistry, submissions: List<SubmissionEntity>): List<PatientCard> =
        submissions
            .groupBy { it.deviceId to it.patientId }
            .map { (key, subs) ->
                val (deviceId, patientId) = key
                PatientCard(deviceId, patientId, surveyResults(registry, subs), subs.maxOf { it.completedAt })
            }
            .sortedByDescending { it.lastActivity }

    /** Collapse a submission set to one scored [SurveyResult] per survey (latest wins), by completion time. */
    fun surveyResults(registry: SurveyRegistry, subs: List<SubmissionEntity>): List<SurveyResult> =
        subs.groupBy { it.surveyCode }
            .map { (code, group) ->
                val latest = group.maxBy { it.completedAt }
                val answers = Answers.parse(latest.answersJson)
                SurveyResult(
                    surveyCode = code,
                    score = registry.survey(code)?.let { SurveyScoring.score(it, answers) } ?: emptyMap(),
                    answers = answers,
                    completedAt = latest.completedAt,
                )
            }
            .sortedBy { it.completedAt }
}
