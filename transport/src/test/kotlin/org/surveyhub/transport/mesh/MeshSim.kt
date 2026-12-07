package org.surveyhub.transport.mesh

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
import org.surveyhub.transport.HubServicePolicy
import org.surveyhub.transport.HubSession
import org.surveyhub.transport.LoopbackTransport

/**
 * A whole clinic in one JVM: a Hub and N tablets on a [LoopbackTransport]
 * whose radio range is a graph you edit mid-test. The tablets run the real
 * [MeshNode] (the class the patient app uses); only storage is in memory.
 *
 * One [tick] is one simulated second: every node advertises, listens,
 * updates its route, then the Hub drains what it can hear and every relay
 * collects from the tablets downhill of it.
 */
class MeshSim(
    params: MeshParams = MeshParams(routeTtlMillis = 3_000L),
    val mtu: Int = 64,
) {
    private val psk = ByteArray(Crypto.KEY_SIZE) { (it * 7 + 3).toByte() }
    private val params = params
    var now = 1_000_000L
        private set

    private val links = HashSet<Pair<Int, Int>>()
    val down = HashSet<Int>()
    val fabric = LoopbackTransport(mtu = mtu).also { f ->
        f.inRange = { a, b -> a !in down && b !in down && (minOf(a, b) to maxOf(a, b)) in links }
    }

    fun link(a: Int, b: Int) { links += minOf(a, b) to maxOf(a, b) }
    fun unlink(a: Int, b: Int) { links -= minOf(a, b) to maxOf(a, b) }

    // ── Sealing (same envelope as SealedChannel: nonce ‖ ciphertext) ────────
    private val guards = HashMap<Int, NonceGuard>()
    fun sealAs(device: Int, plain: ByteArray): ByteArray {
        val nonce = guards.getOrPut(device) { NonceGuard(device) }.next()
        return nonce + Crypto.seal(plain, psk, nonce)
    }
    fun open(blob: ByteArray): ByteArray =
        Crypto.open(blob.copyOfRange(Nonce.SIZE, blob.size), psk, blob.copyOfRange(0, Nonce.SIZE))

    // ── Hub ──────────────────────────────────────────────────────────────────
    val hubDb = LinkedHashMap<String, Submission>()
    var hubReceived = 0 // submissions received including duplicates
        private set
    var hubRejectedBlobs = 0
        private set
    var hubRoster = Roster(1, listOf(RosterPatient("P-1", "Alice Test", "child-6plus")))
    private val hubPeripheral = fabric.peripheral(Beacon.HUB_ID)
    private val hubCentral = fabric.central(Beacon.HUB_ID)

    // ── Tablets ──────────────────────────────────────────────────────────────
    inner class Tablet(val id: Int) : LocalData {
        val own = LinkedHashMap<String, Submission>()
        var rosterVersion = 0
        val relayStore = MemRelayStore()
        val node = MeshNode(id, this, relayStore, params, seal = { sealAs(id, it) }, open = ::open, clock = { now })
        val peripheral = fabric.peripheral(id).apply { attachServer(node) }
        val central = fabric.central(id)
        private var seq = 0

        fun fill(patient: String, survey: String): Submission {
            val s = Submission(TxnId(id, now, seq++), id, patient, survey, answersJson = """{"answers":{"1":"2"}}""", completedAt = now)
            own[s.txnId.key()] = s
            return s
        }

        override suspend fun ownPendingBlob(): ByteArray? =
            if (own.isEmpty()) null else sealAs(id, encodeCbor(own.values.toList()))
        override suspend fun hasOwnPending() = own.isNotEmpty()
        override suspend fun onAcked(ids: List<TxnId>) { ids.forEach { own.remove(it.key()) } }
        override suspend fun applyRoster(sealedRoster: ByteArray) {
            rosterVersion = decodeCbor<Roster>(open(sealedRoster)).version
        }
        override suspend fun rosterVersion() = rosterVersion
    }

    val tablets = LinkedHashMap<Int, Tablet>()
    fun tablet(id: Int) = tablets.getOrPut(id) { Tablet(id) }

    // ── One simulated second ─────────────────────────────────────────────────
    suspend fun tick() {
        now += 1_000L
        advertiseAll()
        for (t in live()) t.central.scan().collect { t.node.neighbors.observe(it.beacon, it.rssi, now) }
        advertiseAll() // routes may have changed

        // Hub drains every tablet it can hear that has work.
        val heard = ArrayList<Beacon>()
        hubCentral.scan().collect { heard += it.beacon }
        for (b in heard) {
            if (!HubServicePolicy.hasWork(b, hubRoster.version)) continue
            runCatching {
                HubSession.run(hubCentral, b, hubRoster.version,
                    rosterProvider = { sealAs(Beacon.HUB_ID, encodeCbor(hubRoster)) },
                    ingest = ::hubIngest)
            }
        }

        // Relays collect from tablets farther out.
        for (t in live()) {
            val seen = ArrayList<Beacon>()
            t.central.scan().collect { seen += it.beacon }
            for (b in seen) if (t.node.shouldCollect(b)) runCatching { t.node.collect(t.central, b) }
        }
    }

    suspend fun run(ticks: Int) = repeat(ticks) { tick() }

    /** Tick until [done] holds, failing after [limit] ticks. Returns ticks used. */
    suspend fun runUntil(limit: Int = 60, done: suspend () -> Boolean): Int {
        for (i in 1..limit) { tick(); if (done()) return i }
        error("not converged after $limit ticks\n${describe()}")
    }

    private fun live() = tablets.values.filter { it.id !in down }

    private suspend fun advertiseAll() {
        if (Beacon.HUB_ID !in down) {
            hubPeripheral.startAdvertising(Beacon(Beacon.HUB_ID, 0, hubRoster.version, hops = 0, via = Beacon.HUB_ID))
        } else {
            hubPeripheral.stopAdvertising()
        }
        for (t in tablets.values) {
            if (t.id in down) t.peripheral.stopAdvertising() else t.peripheral.startAdvertising(t.node.beacon())
        }
    }

    private fun hubIngest(bundle: ByteArray): ByteArray {
        val opened = Bundles.open(bundle, ::open)
        hubRejectedBlobs += opened.rejectedBlobs
        for (s in opened.submissions) {
            hubReceived++
            hubDb.putIfAbsent(s.txnId.key(), s)
        }
        return sealAs(Beacon.HUB_ID, encodeCbor(Ack(opened.submissions.map { it.txnId })))
    }

    /** Everything delivered and every tablet and relay queue empty. */
    suspend fun drained(): Boolean = tablets.values.all { it.own.isEmpty() && it.relayStore.queued().isEmpty() }

    fun describe(): String = buildString {
        appendLine("hub has ${hubDb.size} (received $hubReceived)")
        for (t in tablets.values) {
            appendLine("  tablet ${t.id}${if (t.id in down) " DOWN" else ""}: route=${t.node.route()} own=${t.own.size} queued=${t.relayStore.size} roster=v${t.rosterVersion}")
        }
    }
}

/** In-memory [RelayStore]. */
class MemRelayStore : RelayStore {
    private val queue = ArrayList<RelayedBlob>()
    private val acked = HashMap<String, Long>()
    private var roster: ByteArray? = null
    val size get() = queue.size

    override suspend fun queued() = queue.toList()
    override suspend fun add(blob: RelayedBlob) { queue += blob }
    override suspend fun removeFullyAcked(acked: Set<String>) { queue.removeAll { acked.containsAll(it.txnKeys) } }
    override suspend fun rememberAcked(keys: Collection<String>, now: Long) { keys.forEach { acked[it] = now } }
    override suspend fun ackedSince(since: Long): Set<String> {
        acked.entries.removeAll { it.value < since }
        return acked.keys.toSet()
    }
    override suspend fun rosterBlob() = roster
    override suspend fun setRosterBlob(blob: ByteArray) { roster = blob }
}
