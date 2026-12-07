package org.surveyhub.hub

import org.surveyhub.core.db.RosterMeta
import org.surveyhub.core.db.RosterPatientEntity
import org.surveyhub.core.db.SurveyHubDatabase
import org.surveyhub.core.roster.RosterRow

data class ImportSummary(val count: Int, val version: Int)

/**
 * Replace the **entire** Hub roster with [rows] and bump `roster_meta.version`
 * once, so every patient tablet re-syncs. Rows keep their order within each
 * clinic date, so the dashboard lists patients as the file did.
 */
suspend fun applyRoster(db: SurveyHubDatabase, rows: List<RosterRow>): ImportSummary {
    db.roster().clear()
    val entities = rows.groupBy { it.clinicDate }.flatMap { (_, dayRows) ->
        dayRows.mapIndexed { i, r ->
            RosterPatientEntity(
                patientId = r.patientId, name = r.name, surveySet = r.surveySet, language = r.language,
                orderIndex = i, clinicDate = r.clinicDate, clinician = r.clinician,
            )
        }
    }
    db.roster().upsertAll(entities)
    val version = (db.meta().rosterVersion() ?: 0) + 1
    db.meta().setRosterMeta(RosterMeta(id = 0, version = version))
    return ImportSummary(entities.size, version)
}
