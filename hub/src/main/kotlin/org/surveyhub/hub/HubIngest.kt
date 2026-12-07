package org.surveyhub.hub

import android.util.Log
import org.surveyhub.core.crypto.SealedChannel
import org.surveyhub.core.db.DeliveryState
import org.surveyhub.core.db.SurveyHubDatabase
import org.surveyhub.core.db.toEntity
import org.surveyhub.protocol.Ack
import org.surveyhub.protocol.Submission
import org.surveyhub.protocol.TxnId
import org.surveyhub.transport.mesh.Bundles
import org.surveyhub.protocol.encodeCbor

/** Human-facing label for a Patient device id (1 → "Tablet 1"). */
fun tabletLabel(deviceId: Int): String = "Tablet $deviceId"

/**
 * Hub-side ingest of a drained submission batch. Opens the sealed blob, stores
 * each submission exactly once (dedup by `txnId`, the 11-byte transaction key),
 * and returns a sealed [Ack] covering **every** txnId in the batch — including
 * duplicates — so the Patient can clear rows even if a prior ACK was lost.
 *
 * Received rows are stored DELIVERED: on the Hub that means "landed, final".
 * `segTotal > 1` segments are stored verbatim per-txnId; merging split answer
 * payloads by (deviceId, patientId, surveyCode) is the scorer's job,
 * not ingest's — every segment is an independently-acked, dedup-keyed row.
 */
object HubIngest {

    suspend fun ingest(db: SurveyHubDatabase, channel: SealedChannel, blob: ByteArray): ByteArray {
        // A drain is a bundle of sealed blobs: the tablet's own, plus any it
        // relays for tablets out of the Hub's range. A blob that fails to open
        // is skipped (and not acked), never fatal for the rest.
        val opened = Bundles.open(blob) { channel.open(it) }
        if (opened.rejectedBlobs > 0) Log.w(TAG, "ingest: ${opened.rejectedBlobs} blob(s) failed to open")
        val submissions: List<Submission> = opened.submissions
        var stored = 0
        val acked = ArrayList<TxnId>(submissions.size)
        for (s in submissions) {
            val key = s.txnId.key()
            if (db.submissions().byId(key) == null) {
                db.submissions().upsert(s.toEntity(DeliveryState.DELIVERED))
                stored++
            }
            acked += s.txnId // ack dupes too, so the Patient can release them
        }
        Log.i(TAG, "ingest: ${submissions.size} received, $stored new, ${acked.size} acked")
        return channel.seal(encodeCbor(Ack(acked)))
    }

    private const val TAG = "HubBle"
}
