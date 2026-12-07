package org.surveyhub.transport.mesh

import org.surveyhub.protocol.Submission
import org.surveyhub.protocol.SubmissionBundle
import org.surveyhub.protocol.TxnId
import org.surveyhub.protocol.decodeCbor
import org.surveyhub.protocol.encodeCbor

/** A sealed blob held for another tablet, indexed by the submissions inside it. */
class RelayedBlob(
    /** Tablet that sealed the blob (the one the patient used). */
    val origin: Int,
    /** [TxnId.key]s of the submissions inside. */
    val txnKeys: Set<String>,
    /** Sealed bytes, forwarded unchanged. */
    val blob: ByteArray,
    val receivedAt: Long,
)

/**
 * What a relay keeps on disk: Room in the patient app, a map in tests.
 * Everything here is either sealed or a transaction id; no answer text.
 */
interface RelayStore {
    suspend fun queued(): List<RelayedBlob>
    suspend fun add(blob: RelayedBlob)
    /** Drop every blob whose submissions are all in [acked]. */
    suspend fun removeFullyAcked(acked: Set<String>)
    /** Remember Hub acks for other tablets, so they can be passed outward. */
    suspend fun rememberAcked(keys: Collection<String>, now: Long)
    /** Acks remembered since [since]. Older ones may be deleted. */
    suspend fun ackedSince(since: Long): Set<String>
    /** The Hub's sealed roster as last received, forwarded unchanged. */
    suspend fun rosterBlob(): ByteArray?
    suspend fun setRosterBlob(blob: ByteArray)
}

/**
 * Store-and-forward queue logic. A relay never takes custody: the tablet that
 * collected a survey keeps it until the Hub's acknowledgement travels back,
 * so a relay that dies or walks away loses nothing (the survey is simply
 * collected again by whoever is in range). The cost is duplicates, which the
 * Hub drops by transaction id.
 */
class Relay(
    private val self: Int,
    private val store: RelayStore,
    private val params: MeshParams,
    /** Opens a sealed blob (throws on a bad seal). */
    private val open: (ByteArray) -> ByteArray,
) {
    /** Everything this node hands over when drained: its own blob first, then relayed ones. */
    suspend fun bundle(own: ByteArray?): ByteArray =
        encodeCbor(SubmissionBundle(listOfNotNull(own) + store.queued().map { it.blob }))

    suspend fun hasQueued(): Boolean = store.queued().isNotEmpty()

    suspend fun isFull(): Boolean = store.queued().size >= params.relayQueueLimit

    /** Hub acknowledgement arrived (directly or relayed): release what it covers. */
    suspend fun onAck(ids: List<TxnId>, now: Long) {
        if (ids.isEmpty()) return
        val keys = ids.mapTo(HashSet()) { it.key() }
        store.removeFullyAcked(keys)
        store.rememberAcked(ids.filter { it.deviceId != self }.map { it.key() }, now)
    }

    /** Acks to pass to a tablet farther out. */
    suspend fun outbox(now: Long): List<TxnId> =
        store.ackedSince(now - params.ackTtlMillis).map { TxnId.fromKey(it) }

    /**
     * Take a downstream tablet's bundle into the queue. Skips blobs that fail
     * to open, that are already queued, that the Hub already acknowledged, or
     * that are this node's own. Returns how many blobs were added.
     */
    suspend fun accept(bundle: ByteArray, now: Long): Int {
        val incoming = runCatching { decodeCbor<SubmissionBundle>(bundle).blobs }.getOrDefault(emptyList())
        val acked = store.ackedSince(now - params.ackTtlMillis)
        val queued = store.queued().map { it.txnKeys }.toMutableSet()
        var added = 0
        for (blob in incoming) {
            if (queued.size >= params.relayQueueLimit) break
            val subs = runCatching { decodeCbor<List<Submission>>(open(blob)) }.getOrNull() ?: continue
            val keys = subs.mapTo(HashSet()) { it.txnId.key() }
            if (keys.isEmpty() || acked.containsAll(keys) || keys in queued) continue
            val origin = subs.first().txnId.deviceId
            if (origin == self) continue
            store.add(RelayedBlob(origin, keys, blob, now))
            queued += keys
            added++
        }
        return added
    }
}

/** Hub side: open every blob of a bundle. Bad blobs are counted, not fatal. */
object Bundles {
    class Opened(val submissions: List<Submission>, val rejectedBlobs: Int)

    fun open(bundle: ByteArray, open: (ByteArray) -> ByteArray): Opened {
        val blobs = decodeCbor<SubmissionBundle>(bundle).blobs
        val subs = ArrayList<Submission>()
        var rejected = 0
        for (b in blobs) {
            runCatching { decodeCbor<List<Submission>>(open(b)) }
                .onSuccess { subs += it }
                .onFailure { rejected++ }
        }
        return Opened(subs, rejected)
    }
}
