package org.surveyhub.protocol

import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * AES-256-GCM sealing. The 128-bit auth tag gives integrity + authenticity in
 * one primitive (replacing the PRD's CRC32+HMAC). Tampering with ciphertext,
 * tag, nonce, or key makes [open] throw.
 */
object Crypto {
    const val KEY_SIZE = 32          // 256-bit
    private const val TAG_BITS = 128

    /** Returns ciphertext with the GCM tag appended. */
    fun seal(plaintext: ByteArray, key: ByteArray, nonce: ByteArray): ByteArray {
        val cipher = cipher(Cipher.ENCRYPT_MODE, key, nonce)
        return cipher.doFinal(plaintext)
    }

    /** Throws [javax.crypto.AEADBadTagException] if authentication fails. */
    fun open(ciphertext: ByteArray, key: ByteArray, nonce: ByteArray): ByteArray {
        val cipher = cipher(Cipher.DECRYPT_MODE, key, nonce)
        return cipher.doFinal(ciphertext)
    }

    private fun cipher(mode: Int, key: ByteArray, nonce: ByteArray): Cipher {
        require(key.size == KEY_SIZE) { "key must be $KEY_SIZE bytes, got ${key.size}" }
        require(nonce.size == Nonce.SIZE) { "nonce must be ${Nonce.SIZE} bytes, got ${nonce.size}" }
        return Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
        }
    }
}

/** 12-byte GCM nonce = `deviceId(1B) ‖ counter(11B, big-endian)`. */
object Nonce {
    const val SIZE = 12

    fun of(deviceId: Int, counter: Long): ByteArray {
        require(deviceId in 0..0xFF) { "deviceId out of 1 byte: $deviceId" }
        require(counter >= 0) { "counter must be non-negative: $counter" }
        val n = ByteArray(SIZE)
        n[0] = deviceId.toByte()
        // 11-byte counter field: top 3 bytes stay zero, low 8 carry the Long.
        for (i in 0..7) n[4 + i] = (counter ushr (8 * (7 - i))).toByte()
        return n
    }
}

/**
 * Enforces the "never reuse a nonce" contract for one device: counters must be
 * strictly monotonic. In production the last counter is persisted (Room
 * `nonce_counter`); here it lives in memory and the invariant is the same.
 */
class NonceGuard(private val deviceId: Int, start: Long = -1L) {
    private var last = start

    /** Next monotonic nonce; never repeats for this device. */
    @Synchronized
    fun next(): ByteArray {
        last += 1
        return Nonce.of(deviceId, last)
    }

    /** Accept an externally-chosen counter iff it advances past the last used. */
    @Synchronized
    fun accept(counter: Long): ByteArray {
        require(counter > last) { "nonce counter reuse/regression: $counter <= $last" }
        last = counter
        return Nonce.of(deviceId, counter)
    }

    fun lastCounter(): Long = last
}
