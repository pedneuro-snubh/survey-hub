package org.surveyhub.patient

import org.surveyhub.core.db.RosterMeta
import org.surveyhub.core.db.RosterPatientEntity
import org.surveyhub.core.db.SurveyHubDatabase
import org.surveyhub.protocol.Roster

/**
 * Persist a roster pushed from the Hub over BLE into the Patient's
 * Room. Unlike the Hub's `applyRoster`, the version is set to the *received*
 * value — never bumped — so `roster_meta.version` mirrors the Hub and the
 * beacon's `FLAG_ROSTER_STALE` bit stays truthful. Replace-in-place: the whole
 * roster table is swapped for [roster].patients.
 */
object PatientRosterStore {

    suspend fun apply(db: SurveyHubDatabase, roster: Roster) {
        db.roster().clear()
        db.roster().upsertAll(
            roster.patients.mapIndexed { i, p ->
                RosterPatientEntity(p.patientId, p.name, p.surveySet, language = p.language, orderIndex = i, clinicDate = p.clinicDate)
            },
        )
        db.meta().setRosterMeta(RosterMeta(id = 0, version = roster.version))
    }

    /** Current locally-applied roster version (0 if none yet), for beacon flags. */
    suspend fun localVersion(db: SurveyHubDatabase): Int =
        db.meta().rosterVersion() ?: 0
}
