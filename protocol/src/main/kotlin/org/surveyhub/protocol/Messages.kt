@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)

package org.surveyhub.protocol

import kotlinx.serialization.Serializable
import kotlinx.serialization.cbor.Cbor
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.encodeToByteArray

/**
 * The tiny advertising beacon every node broadcasts. `flags` bit0 =
 * hasPendingData, bit1 = rosterStale.
 *
 * `hops`/`via` are used only by the relay mesh (docs/MESH.md): `hops` is the
 * node's distance to the Hub (Hub = 0, [NO_ROUTE] = unknown) and `via` the
 * neighbour it routes through, so a neighbour never routes back through the
 * node that routes through it. Hub-and-spoke deployments leave both at
 * [NO_ROUTE].
 */
@Serializable
data class Beacon(
    val deviceId: Int,
    val flags: Int,
    val rosterVersion: Int,
    val hops: Int = NO_ROUTE,
    val via: Int = NO_ROUTE,
) {
    companion object {
        const val FLAG_HAS_PENDING_DATA = 0x01
        const val FLAG_ROSTER_STALE = 0x02

        /** Device id of the Hub. Patient tablets are 1..N. */
        const val HUB_ID = 0

        /** `hops`/`via` value meaning "no route to the Hub known". */
        const val NO_ROUTE = 0xFF
    }
}

/**
 * One completed survey (or one segment of a long one). `segTotal == 1` is the
 * common single-shot case; `segTotal > 1` means the survey was sent in
 * `segIndex` = 0..segTotal-1 pieces, merged Hub-side by
 * (deviceId, patientId, surveyCode).
 *
 * `answersJson` is the **raw** answer payload the survey WebView produced,
 * verbatim (nested objects, arrays, subjective fields — whatever the kiosk
 * emitted). The Patient is dumb and never interprets it; the Hub parses and
 * scores it.
 */
@Serializable
data class Submission(
    val txnId: TxnId,
    val deviceId: Int,
    val patientId: String,
    val surveyCode: String,
    val segIndex: Int = 0,
    val segTotal: Int = 1,
    val answersJson: String,
    val completedAt: Long,
) {
    init {
        require(segTotal >= 1) { "segTotal must be >= 1" }
        require(segIndex in 0 until segTotal) { "segIndex $segIndex out of 0..${segTotal - 1}" }
    }
}

/**
 * Patient-facing roster row pushed from the Hub. `surveySet` names an entry
 * of `config/survey-sets.json`; the tablet looks up the survey list there.
 */
@Serializable
data class RosterPatient(
    val patientId: String,
    val name: String,
    val surveySet: String,
    /** Language code for the surveys ("" = clinic default). */
    val language: String = "",
    /** ISO clinic date. */
    val clinicDate: String = "",
)

@Serializable
data class Roster(
    val version: Int,
    val patients: List<RosterPatient>,
)

/**
 * What a tablet hands over when drained: a list of sealed blobs, each the
 * sealed CBOR `List<Submission>` produced by the tablet that **collected the
 * surveys**. A tablet's own surveys are one blob; blobs it relays for tablets
 * further from the Hub are passed on byte-for-byte, so the Hub verifies the
 * originator's seal and nonce, not the relay's.
 */
@Serializable
class SubmissionBundle(val blobs: List<ByteArray>)

/** Hub -> Patient delivery confirmation: the txn ids the Hub has ingested. */
@Serializable
data class Ack(
    val txnIds: List<TxnId>,
)

/** Shared CBOR codec for all protocol messages. */
val ProtocolCbor: Cbor = Cbor { ignoreUnknownKeys = true }

inline fun <reified T> encodeCbor(value: T): ByteArray = ProtocolCbor.encodeToByteArray(value)
inline fun <reified T> decodeCbor(bytes: ByteArray): T = ProtocolCbor.decodeFromByteArray(bytes)
