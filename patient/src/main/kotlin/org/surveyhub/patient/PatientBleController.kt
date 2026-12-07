package org.surveyhub.patient

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.surveyhub.core.crypto.SealedChannel
import org.surveyhub.core.db.SurveyHubDatabase
import org.surveyhub.protocol.Beacon
import org.surveyhub.transport.Central
import org.surveyhub.transport.Peripheral
import org.surveyhub.transport.Phy
import org.surveyhub.transport.mesh.MeshNode
import org.surveyhub.transport.mesh.MeshParams

/**
 * The Patient's always-on BLE presence, driven by Room. Attaches the
 * [MeshNode] as GATT server once, then keeps the advertised beacon in sync
 * with local state: it re-advertises whenever the submission table changes
 * (a survey completed, or the Hub drained/acked) or a roster is applied.
 *
 * With the mesh on ([central] != null) it also listens to other tablets and
 * the Hub, keeps its route fresh in the beacon, and collects from tablets
 * farther from the Hub (see docs/MESH.md).
 */
class PatientBleController(
    private val db: SurveyHubDatabase,
    private val deviceId: Int,
    private val peripheral: Peripheral,
    private val channel: SealedChannel,
    private val central: Central? = null,
    private val meshParams: MeshParams = MeshParams(),
    private val phy: Phy = Phy.LE_1M,
) {
    private val refresh = MutableSharedFlow<Unit>(
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    private var advertised: Beacon? = null
    private var node: MeshNode? = null
    private val lastCollected = HashMap<Int, Long>()

    fun start(scope: CoroutineScope): Job {
        val local = RoomLocalData(db, channel, onRosterApplied = { version ->
            PatientSync.onRosterApplied(version) // clear force flag + confirm sync once a roster lands
            refresh.tryEmit(Unit)
        })
        val node = MeshNode(
            deviceId = deviceId,
            local = local,
            relayStore = if (central != null) RoomRelayStore(db) else null,
            params = meshParams,
            seal = { channel.seal(it) },
            open = { channel.open(it) },
        ).also { this.node = it }
        peripheral.attachServer(node)
        if (central != null) scope.launch { relayLoop(node, central) }
        return scope.launch {
            merge(
                db.submissions().observeAll().map { Unit },
                refresh,
                PatientSync.requests, // staff "Sync now"
                routeTicks(),
            ).collect {
                // This collector is the tablet's only beacon pump — a transient
                // advertise/DB failure must not kill it, or the Hub keeps seeing
                // a stale beacon forever. Reset and retry after a short pause.
                try {
                    syncBeacon(node)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "beacon sync failed, retrying: $e")
                    advertised = null // force a full stop/start on the retry
                    delay(RETRY_MS)
                    refresh.tryEmit(Unit)
                }
            }
        }
    }

    /** Routes expire without any event, so with the mesh on re-check the beacon periodically. */
    private fun routeTicks() = flow {
        if (central == null) return@flow
        while (true) {
            delay(ROUTE_TICK_MS)
            emit(Unit)
        }
    }

    /**
     * After a Bluetooth stack restart (STATE_ON): the advertising set and the
     * GATT server registration died with the old stack, but nothing calls back
     * to say so. Re-register both and re-advertise from scratch.
     */
    fun onBluetoothReset() {
        advertised = null
        node?.let { runCatching { peripheral.attachServer(it) } }
        refresh.tryEmit(Unit)
    }

    private suspend fun syncBeacon(node: MeshNode) {
        val beacon = node.beacon(forceStale = PatientSync.forceStale)
        if (beacon == advertised) return
        peripheral.stopAdvertising()
        peripheral.startAdvertising(beacon, phy)
        advertised = beacon
        Log.i(TAG, "advertising dev=${beacon.deviceId} flags=${beacon.flags} rv=${beacon.rosterVersion} hops=${beacon.hops}")
    }

    /**
     * Mesh only: listen for the Hub and other tablets, update the route, and
     * collect from the first downhill tablet that has work. Same shape as the
     * Hub's loop: scan until something is worth a connection, stop the scan,
     * run one bounded session, repeat.
     */
    private suspend fun relayLoop(node: MeshNode, central: Central) {
        while (kotlinx.coroutines.currentCoroutineContext().isActive) {
            val target = try {
                withTimeoutOrNull(SCAN_WINDOW_MS) {
                    central.scan().first { r ->
                        node.neighbors.observe(r.beacon, r.rssi, System.currentTimeMillis())
                        val since = System.currentTimeMillis() - (lastCollected[r.beacon.deviceId] ?: 0L)
                        since > COLLECT_COOLDOWN_MS && node.shouldCollect(r.beacon)
                    }
                }?.beacon
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "relay scan failed: $e")
                delay(RETRY_MS)
                continue
            }
            refresh.tryEmit(Unit) // the route may have changed
            if (target == null) continue
            runCatching { withTimeout(SESSION_TIMEOUT_MS) { node.collect(central, target) } }
                .onSuccess { n -> Log.i(TAG, "relay: collected $n blob(s) from dev=${target.deviceId}") }
                .onFailure { Log.w(TAG, "relay session dev=${target.deviceId} failed: $it") }
            lastCollected[target.deviceId] = System.currentTimeMillis()
            refresh.tryEmit(Unit)
        }
    }

    private companion object {
        const val TAG = "PatientBle"
        const val RETRY_MS = 3_000L
        const val ROUTE_TICK_MS = 5_000L
        const val SCAN_WINDOW_MS = 10_000L
        const val SESSION_TIMEOUT_MS = 60_000L

        /** A relay revisits the same neighbour at most this often. */
        const val COLLECT_COOLDOWN_MS = 15_000L
    }
}
