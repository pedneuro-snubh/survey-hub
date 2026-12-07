package org.surveyhub.transport

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import org.surveyhub.protocol.Beacon
import org.surveyhub.protocol.Chunking
import kotlin.random.Random
import kotlin.time.Duration

/**
 * In-process fabric wiring a fake Patient peripheral to a fake Hub central so
 * the whole handshake runs in a JVM test with no radios. Transfers are framed
 * to [mtu] via the :protocol chunker; [latency] and [frameLossRate] are
 * injectable to model a lossy link. A lost frame surfaces as
 * [TransferLostException] — never silent corruption.
 *
 * [inRange] models radio range for mesh simulations: a central only sees and
 * connects to peripherals in range of its own id. The default is a single
 * room where everyone hears everyone.
 */
class LoopbackTransport(
    private val mtu: Int = 20,
    private val latency: Duration = Duration.ZERO,
    private val frameLossRate: Double = 0.0,
    private val rng: Random = Random(0),
    /** Can node [a] hear node [b]? Symmetric by convention; change it mid-test to move tablets. */
    var inRange: (a: Int, b: Int) -> Boolean = { _, _ -> true },
) {
    private class Advertised(val beacon: Beacon, var server: GattServer?)

    private val advertised = LinkedHashMap<Int, Advertised>()

    fun peripheral(deviceId: Int): Peripheral = LoopbackPeripheral(deviceId)
    /** A central scanning from node [selfId] (default: the Hub, id 0). */
    fun central(selfId: Int = 0): Central = LoopbackCentral(selfId)

    private inner class LoopbackPeripheral(val deviceId: Int) : Peripheral {
        private var server: GattServer? = null

        override fun attachServer(server: GattServer) {
            this.server = server
            advertised[deviceId]?.server = server
        }

        override suspend fun startAdvertising(beacon: Beacon, phy: Phy) {
            require(beacon.deviceId == deviceId) { "beacon deviceId ${beacon.deviceId} != $deviceId" }
            advertised[deviceId] = Advertised(beacon, server)
        }

        override suspend fun stopAdvertising() {
            advertised.remove(deviceId)
        }
    }

    private inner class LoopbackCentral(val selfId: Int) : Central {
        override fun scan(): Flow<ScanResult> = flow {
            for ((id, adv) in advertised.toList()) {
                if (id != selfId && inRange(selfId, id)) emit(ScanResult(adv.beacon, rssi = -50))
            }
        }

        override suspend fun connect(deviceId: Int, phy: Phy): GattConnection {
            if (!inRange(selfId, deviceId)) throw java.io.IOException("device $deviceId out of range of $selfId")
            val adv = advertised[deviceId] ?: error("no peripheral advertising as deviceId=$deviceId")
            val server = adv.server ?: error("peripheral $deviceId has no attached GATT server")
            return LoopbackConnection(deviceId, mtu, server)
        }
    }

    private inner class LoopbackConnection(
        override val deviceId: Int,
        override val mtu: Int,
        private val server: GattServer,
    ) : GattConnection {

        override suspend fun read(ch: Characteristic): ByteArray {
            val value = when (ch) {
                Characteristic.SUBMISSION -> server.readSubmission()
                else -> error("read unsupported on $ch")
            }
            return transfer(value)
        }

        override suspend fun write(ch: Characteristic, value: ByteArray) {
            val delivered = transfer(value)
            when (ch) {
                Characteristic.ROSTER -> server.writeRoster(delivered)
                Characteristic.ACK -> server.writeAck(delivered)
                else -> error("write unsupported on $ch")
            }
        }

        override suspend fun disconnect() {}

        /** Chunk to MTU, optionally drop frames, reassemble. Models the wire. */
        private suspend fun transfer(value: ByteArray): ByteArray {
            if (latency > Duration.ZERO) delay(latency)
            val reassembler = Chunking.Reassembler()
            for (frame in Chunking.chunk(value, mtu)) {
                if (frameLossRate > 0.0 && rng.nextDouble() < frameLossRate) continue
                reassembler.offer(frame)
            }
            if (!reassembler.isComplete) {
                throw TransferLostException("transfer lost frames ${reassembler.missing}")
            }
            return reassembler.assemble()
        }
    }
}
