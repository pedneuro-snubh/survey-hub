package org.surveyhub.transport.mesh

import org.surveyhub.protocol.Ack
import org.surveyhub.protocol.Beacon
import org.surveyhub.protocol.TxnId
import org.surveyhub.protocol.decodeCbor
import org.surveyhub.protocol.encodeCbor
import org.surveyhub.transport.Central
import org.surveyhub.transport.Characteristic
import org.surveyhub.transport.GattServer
import org.surveyhub.transport.PatientBeaconPolicy
import org.surveyhub.transport.Phy
import org.surveyhub.transport.sameRosterVersion

/** The tablet's own data, as the node needs it. Room in the app, a fake in tests. */
interface LocalData {
    /** This tablet's un-acknowledged surveys, sealed; null when there are none. */
    suspend fun ownPendingBlob(): ByteArray?
    suspend fun hasOwnPending(): Boolean
    /** Delete own rows the Hub confirmed (ids of other tablets are ignored). */
    suspend fun onAcked(ids: List<TxnId>)
    /** Apply a sealed roster from the Hub (directly or relayed). */
    suspend fun applyRoster(sealedRoster: ByteArray)
    /** Locally applied roster version (0 = never provisioned). */
    suspend fun rosterVersion(): Int
}

/**
 * One patient tablet on the radio. It is always the GATT server the Hub (or
 * a relay) drains, and with the mesh on it also collects from tablets
 * farther from the Hub than itself:
 *
 *  1. push the roster outward if the neighbour's differs,
 *  2. pass outward the Hub acks it has seen,
 *  3. read the neighbour's bundle into its relay queue.
 *
 * With [relayStore] = null the node is a plain hub-and-spoke tablet.
 */
class MeshNode(
    val deviceId: Int,
    private val local: LocalData,
    relayStore: RelayStore?,
    private val params: MeshParams = MeshParams(),
    private val seal: suspend (ByteArray) -> ByteArray,
    private val open: (ByteArray) -> ByteArray,
    private val clock: () -> Long = System::currentTimeMillis,
) : GattServer {

    private val store = relayStore
    private val relay = relayStore?.let { Relay(deviceId, it, params, open) }
    val meshEnabled: Boolean get() = relay != null
    val neighbors = NeighborTable(deviceId, params)

    fun route(): Route = if (relay == null) Route.NONE else neighbors.route(clock())

    /** The beacon to advertise now. */
    suspend fun beacon(forceStale: Boolean = false): Beacon = PatientBeaconPolicy.beacon(
        deviceId = deviceId,
        hasPending = local.hasOwnPending() || (relay?.hasQueued() ?: false),
        rosterVersion = local.rosterVersion(),
        forceStale = forceStale,
        route = route(),
    )

    // ── GATT server: what the Hub or an upstream relay calls ────────────────

    override suspend fun readSubmission(): ByteArray {
        val own = local.ownPendingBlob()
        return relay?.bundle(own) ?: encodeCbor(org.surveyhub.protocol.SubmissionBundle(listOfNotNull(own)))
    }

    override suspend fun writeRoster(value: ByteArray) {
        local.applyRoster(value)
        store?.setRosterBlob(value)
    }

    override suspend fun writeAck(value: ByteArray) {
        val ack = decodeCbor<Ack>(open(value))
        local.onAcked(ack.txnIds)
        relay?.onAck(ack.txnIds, clock())
    }

    // ── Collector role (mesh only) ───────────────────────────────────────────

    /** Is [beacon] a tablet farther from the Hub than us with something to do? */
    suspend fun shouldCollect(beacon: Beacon): Boolean {
        if (relay == null || beacon.deviceId == Beacon.HUB_ID || beacon.deviceId == deviceId) return false
        val mine = route()
        if (!mine.reachable || beacon.hops <= mine.hops) return false
        val pending = beacon.flags and Beacon.FLAG_HAS_PENDING_DATA != 0
        return (pending && !relay.isFull()) || rosterNeedsPush(beacon)
    }

    private suspend fun rosterNeedsPush(beacon: Beacon): Boolean {
        val v = local.rosterVersion()
        if (v == 0 || store?.rosterBlob() == null) return false
        return !sameRosterVersion(beacon.rosterVersion, v) || beacon.flags and Beacon.FLAG_ROSTER_STALE != 0
    }

    /** One collection session with a downhill neighbour. Returns blobs added to the queue. */
    suspend fun collect(central: Central, beacon: Beacon, phy: Phy = Phy.LE_1M): Int {
        val relay = relay ?: return 0
        val conn = central.connect(beacon.deviceId, phy)
        try {
            if (rosterNeedsPush(beacon)) store?.rosterBlob()?.let { conn.write(Characteristic.ROSTER, it) }
            if (beacon.flags and Beacon.FLAG_HAS_PENDING_DATA == 0) return 0
            // Always write an ack (maybe empty) before reading: it lets the
            // neighbour drop what the Hub already has, and resets its drain
            // cache so surveys finished since the last visit are included.
            conn.write(Characteristic.ACK, seal(encodeCbor(Ack(relay.outbox(clock())))))
            if (relay.isFull()) return 0
            return relay.accept(conn.read(Characteristic.SUBMISSION), clock())
        } finally {
            conn.disconnect()
        }
    }
}
