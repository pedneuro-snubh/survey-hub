package org.surveyhub.transport

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.surveyhub.protocol.Ack
import org.surveyhub.protocol.Beacon
import org.surveyhub.protocol.Crypto
import org.surveyhub.protocol.Nonce
import org.surveyhub.protocol.NonceGuard
import org.surveyhub.protocol.Roster
import org.surveyhub.protocol.RosterPatient
import org.surveyhub.protocol.Submission
import org.surveyhub.protocol.TxnId
import org.surveyhub.protocol.decodeCbor
import org.surveyhub.protocol.encodeCbor
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class HandshakeGateTest {

    private val psk = ByteArray(Crypto.KEY_SIZE) { (it * 3 + 1).toByte() }

    // Sealed envelope = nonce(12B) ‖ ciphertext, so the receiver can open it.
    private fun seal(plain: ByteArray, guard: NonceGuard): ByteArray {
        val nonce = guard.next()
        return nonce + Crypto.seal(plain, psk, nonce)
    }

    private fun open(blob: ByteArray): ByteArray =
        Crypto.open(blob.copyOfRange(Nonce.SIZE, blob.size), psk, blob.copyOfRange(0, Nonce.SIZE))

    private class FakePatient(private val pending: ByteArray) : GattServer {
        var rosterBlob: ByteArray? = null
        var ackBlob: ByteArray? = null
        override suspend fun readSubmission(): ByteArray = pending
        override suspend fun writeRoster(value: ByteArray) { rosterBlob = value }
        override suspend fun writeAck(value: ByteArray) { ackBlob = value }
    }

    @Test
    fun `full handshake pushes roster, drains submissions, acks`() = runBlocking<Unit> {
        val patientGuard = NonceGuard(deviceId = 1)
        val hubGuard = NonceGuard(deviceId = 0)

        val subs = listOf(
            Submission(TxnId(1, 1_752_400_000_000L, 0), 1, "P-1", "PDSS", answersJson = """{"answers":{"q1":"2"}}""", completedAt = 1),
            Submission(TxnId(1, 1_752_400_000_001L, 1), 1, "P-1", "SDQ", answersJson = """{"answers":{"q1":"0","q2":"3"}}""", completedAt = 2),
        )
        val patient = FakePatient(pending = seal(encodeCbor(subs), patientGuard))

        val roster = Roster(
            version = 5,
            patients = listOf(RosterPatient("P-1", "Alice Test", "child-6plus-headache")),
        )

        val fabric = LoopbackTransport(mtu = 23) // small MTU forces multi-frame transfers
        fabric.peripheral(deviceId = 1).apply { attachServer(patient) }.startAdvertising(
            Beacon(deviceId = 1, flags = Beacon.FLAG_HAS_PENDING_DATA or Beacon.FLAG_ROSTER_STALE, rosterVersion = 2),
        )

        val central = fabric.central()
        val seen = central.scan().first()
        assertEquals(1, seen.beacon.deviceId)

        val drained = mutableListOf<Submission>()
        HubSession.run(
            central = central,
            beacon = seen.beacon,
            hubRosterVersion = 5,
            rosterProvider = { seal(encodeCbor(roster), hubGuard) },
            ingest = { blob ->
                val list = decodeCbor<List<Submission>>(open(blob))
                drained += list
                seal(encodeCbor(Ack(list.map { it.txnId })), hubGuard)
            },
        )

        assertEquals(roster, decodeCbor<Roster>(open(assertNotNull(patient.rosterBlob))))
        assertEquals(subs, drained)
        assertEquals(subs.map { it.txnId }, decodeCbor<Ack>(open(assertNotNull(patient.ackBlob))).txnIds)
    }

    @Test
    fun `idle patient (no flags, current roster) is neither pushed nor drained`() = runBlocking<Unit> {
        val fabric = LoopbackTransport(mtu = 23)
        val patient = FakePatient(pending = ByteArray(0))
        fabric.peripheral(1).apply { attachServer(patient) }
            .startAdvertising(Beacon(deviceId = 1, flags = 0, rosterVersion = 5))

        val central = fabric.central()
        HubSession.run(
            central = central,
            beacon = central.scan().first().beacon,
            hubRosterVersion = 5,
            rosterProvider = { error("must not push roster to an up-to-date patient") },
            ingest = { error("must not drain a patient with no pending data") },
        )
        assertNull(patient.rosterBlob)
        assertNull(patient.ackBlob)
    }

    @Test
    fun `lossy link surfaces TransferLostException, never silent corruption`() = runBlocking<Unit> {
        val fabric = LoopbackTransport(mtu = 23, frameLossRate = 0.6, rng = Random(1))
        val patient = FakePatient(pending = ByteArray(500) { it.toByte() })
        fabric.peripheral(1).apply { attachServer(patient) }
            .startAdvertising(Beacon(deviceId = 1, flags = Beacon.FLAG_HAS_PENDING_DATA, rosterVersion = 5))

        val conn = fabric.central().connect(1)
        assertFailsWith<TransferLostException> { conn.read(Characteristic.SUBMISSION) }
    }
}
