package org.surveyhub.protocol

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class TxnIdTest {

    @Test
    fun `encode then decode is identity`() {
        val id = TxnId(deviceId = 3, epochMillis = 1_752_400_000_000L, counter = 42)
        val bytes = id.toBytes()
        assertEquals(TxnId.SIZE, bytes.size)
        assertEquals(id, TxnId.fromBytes(bytes))
    }

    @Test
    fun `byte layout is deviceId then big-endian millis then counter`() {
        val id = TxnId(deviceId = 0xAB, epochMillis = 0x00_01_02_03_04_05_06_07L, counter = 0x1234)
        assertContentEquals(
            byteArrayOf(
                0xAB.toByte(),
                0x00, 0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x07,
                0x12, 0x34,
            ),
            id.toBytes(),
        )
    }

    @Test
    fun `total order is by device then time then counter`() {
        val a = TxnId(1, 100, 0)
        val b = TxnId(1, 100, 1)
        val c = TxnId(1, 200, 0)
        val d = TxnId(2, 50, 0)
        val sorted = listOf(c, d, b, a).sorted()
        assertEquals(listOf(a, b, c, d), sorted)
        assertTrue(a < b && b < c && c < d)
    }

    @Test
    fun `dedup key is stable 22-char hex`() {
        val id = TxnId(1, 100, 2)
        assertEquals(22, id.key().length)
        assertEquals(id.key(), TxnId.fromBytes(id.toBytes()).key())
    }

    @Test
    fun `generator gives unique ids within the same millisecond`() {
        val gen = TxnIdGenerator(deviceId = 2)
        val ids = (0 until 1000).map { gen.next(epochMillis = 5_000L) }
        assertEquals(1000, ids.toSet().size)
        assertEquals(ids, ids.sorted()) // counter keeps them ordered within the ms
    }

    @Test
    fun `out-of-range fields are rejected`() {
        assertFailsWith<IllegalArgumentException> { TxnId(256, 0, 0) }
        assertFailsWith<IllegalArgumentException> { TxnId(0, 0, 65536) }
        assertFailsWith<IllegalArgumentException> { TxnId.fromBytes(ByteArray(10)) }
    }
}
