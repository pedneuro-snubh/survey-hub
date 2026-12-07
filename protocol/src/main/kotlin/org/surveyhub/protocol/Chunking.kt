package org.surveyhub.protocol

import java.io.ByteArrayOutputStream

/**
 * Splits a sealed payload into MTU-sized frames, each prefixed with a 4-byte
 * header `seq(2B, u16) ‖ total(2B, u16)`, and reassembles them. Connection-
 * oriented GATT means no 255-byte cap; this just fits the negotiated MTU.
 *
 * A dropped frame leaves the [Reassembler] incomplete (never silently produces
 * a truncated/wrong payload); frames may arrive out of order; a duplicate frame
 * whose bytes differ from the first is rejected.
 */
object Chunking {
    const val HEADER = 4

    fun chunk(payload: ByteArray, maxChunkSize: Int): List<ByteArray> {
        require(maxChunkSize > HEADER) { "maxChunkSize must exceed header ($HEADER), got $maxChunkSize" }
        val dataPer = maxChunkSize - HEADER
        val total = if (payload.isEmpty()) 1 else (payload.size + dataPer - 1) / dataPer
        require(total <= 0xFFFF) { "payload needs $total frames, exceeds u16 seq space" }

        val out = ArrayList<ByteArray>(total)
        for (seq in 0 until total) {
            val start = seq * dataPer
            val end = minOf(start + dataPer, payload.size)
            val slice = if (start < payload.size) payload.copyOfRange(start, end) else ByteArray(0)
            val frame = ByteArray(HEADER + slice.size)
            frame[0] = (seq ushr 8).toByte()
            frame[1] = seq.toByte()
            frame[2] = (total ushr 8).toByte()
            frame[3] = total.toByte()
            slice.copyInto(frame, HEADER)
            out.add(frame)
        }
        return out
    }

    class Reassembler {
        private var total = -1
        private val parts = HashMap<Int, ByteArray>()

        fun offer(frame: ByteArray) {
            require(frame.size >= HEADER) { "frame shorter than header" }
            val seq = ((frame[0].toInt() and 0xFF) shl 8) or (frame[1].toInt() and 0xFF)
            val t = ((frame[2].toInt() and 0xFF) shl 8) or (frame[3].toInt() and 0xFF)
            require(t >= 1) { "total must be >= 1" }
            if (total == -1) total = t else require(total == t) { "inconsistent total: $t vs $total" }
            require(seq < total) { "seq $seq out of range for total $total" }

            val data = frame.copyOfRange(HEADER, frame.size)
            val prev = parts.put(seq, data)
            if (prev != null) require(prev.contentEquals(data)) { "conflicting duplicate for seq $seq" }
        }

        val isComplete: Boolean get() = total >= 0 && parts.size == total

        val missing: List<Int> get() = if (total < 0) listOf(0) else (0 until total).filter { it !in parts }

        fun assemble(): ByteArray {
            check(isComplete) { "cannot assemble incomplete payload; missing $missing" }
            val stream = ByteArrayOutputStream()
            for (seq in 0 until total) stream.write(parts[seq]!!)
            return stream.toByteArray()
        }
    }
}
