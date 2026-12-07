@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)

package org.surveyhub.protocol

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ByteArraySerializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/**
 * Globally-unique, ordered transaction id: `deviceId(1B) ‖ epochMillis(8B) ‖
 * counter(2B)` = 11 bytes. Carries its origin device, is the Hub's dedup key,
 * and defines a total order (unsigned-lexicographic over the byte layout, i.e.
 * by deviceId, then time, then counter).
 *
 * Serialized on the wire as its canonical 11-byte string (see [TxnIdSerializer]).
 */
@Serializable(with = TxnIdSerializer::class)
class TxnId(val deviceId: Int, val epochMillis: Long, val counter: Int) : Comparable<TxnId> {

    init {
        require(deviceId in 0..0xFF) { "deviceId out of 1 byte: $deviceId" }
        require(counter in 0..0xFFFF) { "counter out of 2 bytes: $counter" }
        require(epochMillis in 0..0xFF_FFFF_FFFF_FFFF) { "epochMillis out of 8 bytes: $epochMillis" }
    }

    /** Canonical 11-byte big-endian encoding. */
    fun toBytes(): ByteArray {
        val b = ByteArray(SIZE)
        b[0] = deviceId.toByte()
        for (i in 0..7) b[1 + i] = (epochMillis ushr (8 * (7 - i))).toByte()
        b[9] = (counter ushr 8).toByte()
        b[10] = counter.toByte()
        return b
    }

    /** Stable dedup key (lowercase hex of the 11 bytes). */
    fun key(): String = toBytes().joinToString("") { "%02x".format(it) }

    override fun compareTo(other: TxnId): Int {
        val a = toBytes()
        val b = other.toBytes()
        for (i in 0 until SIZE) {
            val d = (a[i].toInt() and 0xFF) - (b[i].toInt() and 0xFF)
            if (d != 0) return d
        }
        return 0
    }

    override fun equals(other: Any?): Boolean =
        other is TxnId && deviceId == other.deviceId &&
            epochMillis == other.epochMillis && counter == other.counter

    override fun hashCode(): Int = (deviceId * 31 + epochMillis.hashCode()) * 31 + counter

    override fun toString(): String = "TxnId(dev=$deviceId, ms=$epochMillis, ctr=$counter)"

    companion object {
        const val SIZE = 11

        /** Inverse of [key]. */
        fun fromKey(key: String): TxnId {
            require(key.length == SIZE * 2) { "txnId key must be ${SIZE * 2} hex chars" }
            return fromBytes(ByteArray(SIZE) { key.substring(it * 2, it * 2 + 2).toInt(16).toByte() })
        }

        fun fromBytes(b: ByteArray): TxnId {
            require(b.size == SIZE) { "txnId must be $SIZE bytes, got ${b.size}" }
            val dev = b[0].toInt() and 0xFF
            var ms = 0L
            for (i in 0..7) ms = (ms shl 8) or (b[1 + i].toLong() and 0xFF)
            val ctr = ((b[9].toInt() and 0xFF) shl 8) or (b[10].toInt() and 0xFF)
            return TxnId(dev, ms, ctr)
        }
    }
}

/** CBOR-encodes a [TxnId] as its canonical 11-byte byte string. */
object TxnIdSerializer : KSerializer<TxnId> {
    private val delegate = ByteArraySerializer()
    override val descriptor: SerialDescriptor = SerialDescriptor("org.surveyhub.TxnId", delegate.descriptor)
    override fun serialize(encoder: Encoder, value: TxnId) =
        encoder.encodeSerializableValue(delegate, value.toBytes())
    override fun deserialize(decoder: Decoder): TxnId =
        TxnId.fromBytes(decoder.decodeSerializableValue(delegate))
}

/**
 * Per-device generator. `counter` disambiguates ids minted within the same
 * millisecond and wraps at 2 bytes. `epochMillis` is passed in (never read from
 * a wall clock here) so generation is deterministic and testable.
 */
class TxnIdGenerator(private val deviceId: Int) {
    private var counter = 0
    @Synchronized
    fun next(epochMillis: Long): TxnId {
        val c = counter
        counter = (counter + 1) and 0xFFFF
        return TxnId(deviceId, epochMillis, c)
    }
}
