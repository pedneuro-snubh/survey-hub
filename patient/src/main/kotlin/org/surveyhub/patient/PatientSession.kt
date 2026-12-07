package org.surveyhub.patient

import org.json.JSONArray
import org.json.JSONObject
import org.surveyhub.core.config.AppConfig
import org.surveyhub.core.db.RosterPatientEntity

/**
 * A logged-in patient's survey session, handed to the web renderer as JSON
 * (see `assets/web/survey.js`). The survey list comes from the roster row's
 * survey set in `config/survey-sets.json`.
 */
data class PatientSession(
    val patientId: String,
    val patientName: String,
    val lang: String,
    val languages: List<String>,
    val surveys: List<String>,
) {
    fun toJson(): String = JSONObject().apply {
        put("patientId", patientId)
        put("patientName", patientName)
        put("lang", lang)
        put("languages", JSONArray(languages))
        put("surveys", JSONArray(surveys))
    }.toString()

    companion object {
        /** null when the patient's survey set isn't defined in this build's config. */
        fun forPatient(patient: RosterPatientEntity, config: AppConfig): PatientSession? {
            val set = config.surveys.set(patient.surveySet) ?: return null
            val clinic = config.clinic
            return PatientSession(
                patientId = patient.patientId,
                patientName = patient.name,
                lang = patient.language.takeIf { it in clinic.languages } ?: clinic.defaultLanguage,
                languages = clinic.languages,
                surveys = set.surveys,
            )
        }
    }
}
