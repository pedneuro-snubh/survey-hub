package org.surveyhub.transport

import org.surveyhub.protocol.Chunking

/**
 * Serves the pending-submission blob to the Hub frame-by-frame with a wrapping
 * cursor. The blob is produced (sealed, with a fresh nonce) and chunked exactly
 * ONCE per pending-set, then cached: every frame of a drain — including a frame
 * re-requested after a lost frame or a mid-drain disconnect — comes from the
 * SAME sealing.
 *
 * This is a correctness requirement, not an optimization: mixing frames from
 * two `seal()` calls (each with a different nonce) reassembles Hub-side into a
 * blob whose GCM tag doesn't verify → `AEADBadTagException`. The cache is
 * cleared via [invalidate] only when the pending set changes (after an ACK), so
 * acked rows aren't re-served.
 */
class SubmissionFrameCache(
    private val produce: () -> ByteArray,
    private val chunkSize: () -> Int,
) {
    private var frames: List<ByteArray>? = null
    private var cursor = 0

    @Synchronized
    fun next(): ByteArray {
        var f = frames
        if (f == null) {
            f = Chunking.chunk(produce(), chunkSize())
            frames = f
            cursor = 0
        }
        val frame = f[cursor % f.size]
        cursor++
        return frame
    }

    @Synchronized
    fun invalidate() {
        frames = null
        cursor = 0
    }
}
