package org.surveyhub.protocol

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * Phase-1 gate: a full survey's coded answers + metadata must survive the whole
 * pipeline — CBOR encode -> AES-GCM seal -> MTU chunk -> (shuffled) reassemble
 * -> open -> decode — and come back byte-for-byte equal. A corrupted frame must
 * be caught (by GCM after reassembly), never silently accepted.
 */
class RoundTripGateTest {

    private val psk = ByteArray(Crypto.KEY_SIZE) { (it * 7 + 1).toByte() }

    private fun bigSubmission(): Submission {
        // ~50-item survey, the kind of payload K-CSHQ / BISQ-R produce.
        val answersJson = (1..50).joinToString(prefix = "{\"answers\":{", postfix = "}}") {
            "\"q$it\":\"${it % 4}\""
        }
        return Submission(
            txnId = TxnId(deviceId = 4, epochMillis = 1_752_400_123_456L, counter = 9),
            deviceId = 4,
            patientId = "P-01234",
            surveyCode = "K-CSHQ",
            answersJson = answersJson,
            completedAt = 1_752_400_200_000L,
        )
    }

    @Test
    fun `full submission survives seal-chunk-reassemble-open`() {
        val original = bigSubmission()
        val nonce = NonceGuard(deviceId = 4).next()

        val sealed = Crypto.seal(encodeCbor(original), psk, nonce)
        val frames = Chunking.chunk(sealed, maxChunkSize = 40).shuffled(Random(1))

        val r = Chunking.Reassembler()
        frames.forEach { r.offer(it) }
        val reassembled = r.assemble()
        val opened = Crypto.open(reassembled, psk, nonce)
        val decoded = decodeCbor<Submission>(opened)

        assertEquals(original, decoded)
    }

    @Test
    fun `a corrupted frame is caught, not silently accepted`() {
        val original = bigSubmission()
        val nonce = NonceGuard(deviceId = 4).next()
        val sealed = Crypto.seal(encodeCbor(original), psk, nonce)
        val frames = Chunking.chunk(sealed, maxChunkSize = 40).toMutableList()

        // Flip a payload byte in one frame (past its 4-byte header).
        val victim = frames[2].copyOf().also { it[Chunking.HEADER] = (it[Chunking.HEADER].toInt() xor 0xFF).toByte() }
        frames[2] = victim

        val r = Chunking.Reassembler()
        frames.forEach { r.offer(it) }
        val reassembled = r.assemble()

        assertFailsWith<javax.crypto.AEADBadTagException> { Crypto.open(reassembled, psk, nonce) }
    }
}
