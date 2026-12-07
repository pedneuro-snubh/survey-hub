package org.surveyhub.transport

import org.surveyhub.protocol.Chunking
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

/**
 * Regression guard for the AEADBadTagException drain bug: a multi-frame drain
 * that wraps the cursor (lost/duplicate frame, mid-drain disconnect) must serve
 * every frame from ONE production. `produce` here returns a *different* blob
 * each call (mimicking `seal()`'s fresh nonce), so a rebuild mid-drain would
 * reassemble into a franken-blob — which this test forbids.
 */
class SubmissionFrameCacheTest {

    @Test
    fun all_frames_across_wraps_come_from_one_production() {
        var calls = 0
        val cache = SubmissionFrameCache(
            produce = { calls++; ByteArray(50) { (calls * 1000 + it).toByte() } },
            chunkSize = { 10 }, // small → the 50-byte blob spans several frames
        )
        val firstBlob = ByteArray(50) { (1 * 1000 + it).toByte() }

        // Draw well past one full pass so the cursor wraps repeatedly.
        val reasm = Chunking.Reassembler()
        var drawn = 0
        while (!reasm.isComplete && drawn < 200) {
            reasm.offer(cache.next()); drawn++
        }
        assertEquals(1, calls, "blob must be produced (sealed) exactly once per drain")
        assertContentEquals(firstBlob, reasm.assemble())

        // Extra reads (retries) keep serving the same cached sealing.
        repeat(30) { cache.next() }
        assertEquals(1, calls)
    }

    @Test
    fun invalidate_forces_a_fresh_production() {
        var calls = 0
        val cache = SubmissionFrameCache(
            produce = { calls++; ByteArray(30) { it.toByte() } },
            chunkSize = { 10 },
        )
        cache.next()
        assertEquals(1, calls)
        cache.invalidate() // e.g. after an ACK changes the pending set
        cache.next()
        assertEquals(2, calls)
    }
}
