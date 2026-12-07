package org.surveyhub.patient

import android.util.Log
import org.surveyhub.core.crypto.SealedChannel
import org.surveyhub.core.db.DeliveryState
import org.surveyhub.core.db.RelayAckEntity
import org.surveyhub.core.db.RelayBlobEntity
import org.surveyhub.core.db.RelayRosterEntity
import org.surveyhub.core.db.SurveyHubDatabase
import org.surveyhub.core.db.toProtocol
import org.surveyhub.protocol.Roster
import org.surveyhub.protocol.TxnId
import org.surveyhub.protocol.decodeCbor
import org.surveyhub.protocol.encodeCbor
import org.surveyhub.transport.mesh.LocalData
import org.surveyhub.transport.mesh.MeshNode
import org.surveyhub.transport.mesh.RelayStore
import org.surveyhub.transport.mesh.RelayedBlob

/**
 * The tablet's own surveys and roster, backed by Room, as the [MeshNode]
 * needs them:
 *
 *  - `ownPendingBlob` returns everything not yet confirmed — PENDING and
 *    already-DELIVERING rows — sealed, and flips PENDING → DELIVERING.
 *    Re-sending is safe: the Hub dedups by `txnId`.
 *  - `onAcked` deletes confirmed rows, so no answers linger on the tablet.
 *  - `applyRoster` opens and applies a Hub roster ([PatientRosterStore]).
 */
class RoomLocalData(
    private val db: SurveyHubDatabase,
    private val channel: SealedChannel,
    /** Called with the applied version so the controller can refresh its beacon. */
    private val onRosterApplied: (Int) -> Unit = {},
) : LocalData {

    override suspend fun ownPendingBlob(): ByteArray? {
        val pending = db.submissions().byState(DeliveryState.PENDING.name)
        val delivering = db.submissions().byState(DeliveryState.DELIVERING.name)
        val rows = pending + delivering
        if (rows.isEmpty()) return null
        pending.forEach { db.submissions().setState(it.txnId, DeliveryState.DELIVERING.name) }
        val sealed = channel.seal(encodeCbor(rows.map { it.toProtocol() }))
        Log.i(TAG, "drain: ${rows.size} submissions (${pending.size} new) sealed=${sealed.size}B")
        return sealed
    }

    override suspend fun hasOwnPending(): Boolean =
        db.submissions().byState(DeliveryState.PENDING.name).isNotEmpty() ||
            db.submissions().byState(DeliveryState.DELIVERING.name).isNotEmpty()

    override suspend fun onAcked(ids: List<TxnId>) {
        if (ids.isEmpty()) return
        db.submissions().deleteByIds(ids.map { it.key() })
        Log.i(TAG, "ack: ${ids.size} txn ids")
    }

    override suspend fun applyRoster(sealedRoster: ByteArray) {
        val roster = decodeCbor<Roster>(channel.open(sealedRoster))
        PatientRosterStore.apply(db, roster)
        Log.i(TAG, "roster applied: v=${roster.version} n=${roster.patients.size}")
        onRosterApplied(roster.version)
    }

    override suspend fun rosterVersion(): Int = db.meta().rosterVersion() ?: 0

    private companion object {
        const val TAG = "PatientBle"
    }
}

/** Relay queue, forwarded acks and the forwarded roster, in Room (mesh only). */
class RoomRelayStore(private val db: SurveyHubDatabase) : RelayStore {
    private val dao get() = db.relay()

    override suspend fun queued(): List<RelayedBlob> = dao.blobs().map {
        RelayedBlob(it.origin, it.txnKeys.split(',').toSet(), it.blob, it.receivedAt)
    }

    override suspend fun add(blob: RelayedBlob) {
        val keys = blob.txnKeys.sorted().joinToString(",")
        dao.addBlob(RelayBlobEntity(keys, blob.origin, keys, blob.blob, blob.receivedAt))
    }

    override suspend fun removeFullyAcked(acked: Set<String>) {
        val done = dao.blobs().filter { acked.containsAll(it.txnKeys.split(',')) }.map { it.id }
        if (done.isNotEmpty()) dao.deleteBlobs(done)
    }

    override suspend fun rememberAcked(keys: Collection<String>, now: Long) {
        if (keys.isNotEmpty()) dao.addAcks(keys.map { RelayAckEntity(it, now) })
    }

    override suspend fun ackedSince(since: Long): Set<String> {
        dao.deleteAcksBefore(since)
        return dao.acksSince(since).toSet()
    }

    override suspend fun rosterBlob(): ByteArray? = dao.roster()?.blob

    override suspend fun setRosterBlob(blob: ByteArray) = dao.setRoster(RelayRosterEntity(0, blob))
}
