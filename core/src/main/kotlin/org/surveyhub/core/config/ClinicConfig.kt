package org.surveyhub.core.config

import kotlinx.serialization.Serializable
import org.surveyhub.core.survey.SurveyRegistry

/**
 * Deployment settings from `config/clinic.json` — the knobs a new site is
 * expected to change. Every field has a default, so a missing key is fine.
 */
@Serializable
data class ClinicConfig(
    /** How many patient tablets the Hub expects (ids 1..N). */
    val patientTablets: Int = 4,
    /** UI + survey language when the roster row doesn't set one. */
    val defaultLanguage: String = "en",
    /** Languages offered on the tablet's language switch. */
    val languages: List<String> = listOf("en", "ko"),
    /** Language of option labels in exported spreadsheets. */
    val exportLanguage: String = "en",
    /**
     * PIN for the staff menus on both apps. CHANGE THIS for a real deployment;
     * it ships inside the APK, so it keeps patients out, not attackers.
     */
    val adminPin: String = "0000",
    val roster: RosterConfig = RosterConfig(),
    val mesh: MeshConfig = MeshConfig(),
) {
    companion object {
        fun parse(json: String): ClinicConfig = SurveyRegistry.JSON.decodeFromString(serializer(), json)
    }
}

/**
 * Roster column names. Each logical field accepts several header spellings,
 * matched case- and whitespace-insensitively — add your EMR's headers here
 * instead of renaming columns by hand every week.
 */
@Serializable
data class RosterConfig(
    val patientId: List<String> = listOf("patient_id", "patient id", "mrn", "환자번호"),
    val name: List<String> = listOf("name", "patient_name", "환자명", "이름"),
    val surveySet: List<String> = listOf("survey_set", "survey set", "설문세트", "설문"),
    val clinicDate: List<String> = listOf("clinic_date", "date", "진료일"),
    val clinician: List<String> = listOf("clinician", "doctor", "담당의"),
    val language: List<String> = listOf("language", "lang", "언어"),
)

/** Bluetooth relay mesh (see docs/MESH.md). Off = classic hub-and-spoke. */
@Serializable
data class MeshConfig(
    val enabled: Boolean = false,
    /** A tablet more than this many hops from the Hub won't advertise a route. */
    val maxHops: Int = 4,
    /** Most foreign (relayed) submissions a tablet will hold at once. */
    val relayQueueLimit: Int = 200,
    /** A neighbour's advertised route is trusted for this long without a refresh. */
    val routeTtlSeconds: Int = 60,
    /**
     * Testing aid: ignore the Hub's beacon below this RSSI (dBm), so a desk of
     * tablets can be forced into a multi-hop chain. null = off.
     */
    val ignoreHubBelowRssi: Int? = null,
)
