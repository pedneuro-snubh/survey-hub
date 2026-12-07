package org.surveyhub.protocol

import javax.crypto.AEADBadTagException
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class CryptoTest {

    private val key = ByteArray(Crypto.KEY_SIZE) { it.toByte() }
    private val nonce = Nonce.of(deviceId = 1, counter = 7)

    @Test
    fun `seal then open round-trips`() {
        val msg = "수면 설문 데이터 — coded answers".toByteArray()
        val sealed = Crypto.seal(msg, key, nonce)
        assertContentEquals(msg, Crypto.open(sealed, key, nonce))
    }

    @Test
    fun `tampered ciphertext fails authentication`() {
        val sealed = Crypto.seal("payload".toByteArray(), key, nonce)
        sealed[0] = (sealed[0].toInt() xor 0x01).toByte()
        assertFailsWith<AEADBadTagException> { Crypto.open(sealed, key, nonce) }
    }

    @Test
    fun `wrong nonce fails authentication`() {
        val sealed = Crypto.seal("payload".toByteArray(), key, nonce)
        val otherNonce = Nonce.of(deviceId = 1, counter = 8)
        assertFailsWith<AEADBadTagException> { Crypto.open(sealed, key, otherNonce) }
    }

    @Test
    fun `wrong key fails authentication`() {
        val sealed = Crypto.seal("payload".toByteArray(), key, nonce)
        val otherKey = ByteArray(Crypto.KEY_SIZE) { (it + 1).toByte() }
        assertFailsWith<AEADBadTagException> { Crypto.open(sealed, otherKey, nonce) }
    }

    @Test
    fun `nonce layout is deviceId then 11-byte counter`() {
        val n = Nonce.of(deviceId = 0xC3, counter = 0x0102L)
        assertEquals(Nonce.SIZE, n.size)
        assertEquals(0xC3, n[0].toInt() and 0xFF)
        assertEquals(0x01, n[10].toInt() and 0xFF)
        assertEquals(0x02, n[11].toInt() and 0xFF)
    }

    @Test
    fun `nonce guard is monotonic and rejects reuse`() {
        val guard = NonceGuard(deviceId = 1)
        val n0 = guard.next()
        val n1 = guard.next()
        assertTrue(!n0.contentEquals(n1))
        assertEquals(1L, guard.lastCounter())
        // Re-accepting an already-used counter is a reuse -> rejected.
        assertFailsWith<IllegalArgumentException> { guard.accept(1) }
        // Advancing is fine.
        guard.accept(5)
        assertEquals(5L, guard.lastCounter())
    }
}
