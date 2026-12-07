package org.surveyhub.core.db

import org.surveyhub.protocol.RosterPatient
import org.surveyhub.protocol.Submission
import org.surveyhub.protocol.TxnId

/** Conversions between :protocol wire types and Room entities. */

fun Submission.toEntity(state: DeliveryState): SubmissionEntity =
    SubmissionEntity(
        txnId = txnId.key(),
        deviceId = deviceId,
        patientId = patientId,
        surveyCode = surveyCode,
        segIndex = segIndex,
        segTotal = segTotal,
        answersJson = answersJson,
        completedAt = completedAt,
        state = state.name,
    )

fun SubmissionEntity.toProtocol(): Submission =
    Submission(
        txnId = TxnId.fromBytes(hexToBytes(txnId)),
        deviceId = deviceId,
        patientId = patientId,
        surveyCode = surveyCode,
        segIndex = segIndex,
        segTotal = segTotal,
        answersJson = answersJson,
        completedAt = completedAt,
    )

fun RosterPatient.toEntity(): RosterPatientEntity =
    RosterPatientEntity(patientId, name, surveySet, language = language, clinicDate = clinicDate)

fun RosterPatientEntity.toProtocol(): RosterPatient =
    RosterPatient(patientId, name, surveySet, language = language, clinicDate = clinicDate)

private fun hexToBytes(hex: String): ByteArray {
    require(hex.length % 2 == 0) { "odd-length hex: $hex" }
    return ByteArray(hex.length / 2) { i ->
        hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
    }
}
