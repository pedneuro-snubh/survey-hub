package org.surveyhub.protocol

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ChunkingTest {

    private fun reassemble(frames: List<ByteArray>): ByteArray {
        val r = Chunking.Reassembler()
        frames.forEach { r.offer(it) }
        return r.assemble()
    }

    @Test
    fun `chunk then reassemble is identity across many sizes`() {
        val rng = Random(seed = 20260714)
        repeat(500) {
            val payload = ByteArray(rng.nextInt(0, 4096)).also { rng.nextBytes(it) }
            val mtu = rng.nextInt(Chunking.HEADER + 1, 512)
            val frames = Chunking.chunk(payload, mtu).shuffled(rng) // out-of-order delivery
            assertContentEquals(payload, reassemble(frames), "mtu=$mtu size=${payload.size}")
        }
    }

    @Test
    fun `dropped frame is detected, never silently truncated`() {
        val payload = ByteArray(1000) { it.toByte() }
        val frames = Chunking.chunk(payload, maxChunkSize = 100)
        assertTrue(frames.size > 1)

        val r = Chunking.Reassembler()
        frames.drop(1).forEach { r.offer(it) } // drop seq 0
        assertFalse(r.isComplete)
        assertEquals(listOf(0), r.missing)
        assertFailsWith<IllegalStateException> { r.assemble() }
    }

    @Test
    fun `inconsistent total across frames is rejected`() {
        val a = Chunking.chunk(ByteArray(300), 100)[0]
        val b = Chunking.chunk(ByteArray(50), 100)[0] // different total
        val r = Chunking.Reassembler()
        r.offer(a)
        assertFailsWith<IllegalArgumentException> { r.offer(b) }
    }

    @Test
    fun `conflicting duplicate for a seq is rejected`() {
        val frames = Chunking.chunk(ByteArray(300) { 1 }, 100)
        val tampered = frames[0].copyOf().also { it[Chunking.HEADER] = 9 }
        val r = Chunking.Reassembler()
        r.offer(frames[0])
        assertFailsWith<IllegalArgumentException> { r.offer(tampered) }
    }

    @Test
    fun `empty payload round-trips as a single frame`() {
        val frames = Chunking.chunk(ByteArray(0), 64)
        assertEquals(1, frames.size)
        assertContentEquals(ByteArray(0), reassemble(frames))
    }
}
