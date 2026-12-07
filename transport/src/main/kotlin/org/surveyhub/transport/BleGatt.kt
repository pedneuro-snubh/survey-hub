package org.surveyhub.transport

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.surveyhub.protocol.Chunking
import java.io.IOException

private const val TAG = "BleTransport"

// Conservative frame size. The theoretical ATT read-value limit is MTU-1, but
// on this Samsung/MediaTek stack the effective payload caps at MTU-5 (a 514-byte
// value at MTU 517 arrives truncated to 512) — which silently corrupts a frame
// and fails GCM auth Hub-side. MTU-8 leaves a safe margin below the observed cap.
private fun chunkSize(mtu: Int): Int = (mtu - 8).coerceAtLeast(Chunking.HEADER + 1)

/**
 * Patient-side GATT server: ROSTER/ACK are chunked writes (reassembled here);
 * SUBMISSION is drained as successive read frames (server cursor). Values of
 * any size cross via the :protocol chunker.
 */
@SuppressLint("MissingPermission")
class GattServerHost(private val context: Context, private val handlers: GattServer) {
    private val manager = context.getSystemService(BluetoothManager::class.java)
    private var server: BluetoothGattServer? = null

    @Volatile private var mtu: Int = 23
    private var rosterReasm = Chunking.Reassembler()
    private var ackReasm = Chunking.Reassembler()

    /** Stable per-drain frame source: all frames come from one sealing (see [SubmissionFrameCache]). */
    private val subFrames = SubmissionFrameCache(
        produce = { runCatching { runBlocking { handlers.readSubmission() } }.getOrDefault(ByteArray(0)) },
        chunkSize = { chunkSize(mtu) },
    )

    fun open() {
        val cb = object : BluetoothGattServerCallback() {
            override fun onMtuChanged(device: BluetoothDevice?, newMtu: Int) {
                mtu = newMtu
                Log.i(TAG, "server mtu=$newMtu")
            }

            override fun onCharacteristicWriteRequest(
                device: BluetoothDevice?, requestId: Int, ch: BluetoothGattCharacteristic,
                preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray,
            ) {
                try {
                    when (ch.uuid) {
                        BleUuids.ROSTER -> {
                            rosterReasm.offer(value)
                            if (rosterReasm.isComplete) {
                                val full = rosterReasm.assemble(); rosterReasm = Chunking.Reassembler()
                                runBlocking { handlers.writeRoster(full) }
                            }
                        }
                        BleUuids.ACK -> {
                            ackReasm.offer(value)
                            if (ackReasm.isComplete) {
                                val full = ackReasm.assemble(); ackReasm = Chunking.Reassembler()
                                runBlocking { handlers.writeAck(full) }
                                subFrames.invalidate() // acked rows leave the pending set → rebuild next drain
                            }
                        }
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "write handler error: $e")
                }
                if (responseNeeded) server?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, value)
            }

            override fun onCharacteristicReadRequest(
                device: BluetoothDevice?, requestId: Int, offset: Int, ch: BluetoothGattCharacteristic,
            ) {
                if (ch.uuid == BleUuids.SUBMISSION) {
                    val frame = runCatching { subFrames.next() }.getOrDefault(ByteArray(0))
                    server?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, frame)
                } else {
                    server?.sendResponse(device, requestId, BluetoothGatt.GATT_FAILURE, offset, null)
                }
            }
        }
        val s = manager.openGattServer(context, cb) ?: throw IllegalStateException("openGattServer returned null")
        val service = BluetoothGattService(BleUuids.SERVICE, BluetoothGattService.SERVICE_TYPE_PRIMARY).apply {
            addCharacteristic(BluetoothGattCharacteristic(BleUuids.ROSTER, BluetoothGattCharacteristic.PROPERTY_WRITE, BluetoothGattCharacteristic.PERMISSION_WRITE))
            addCharacteristic(BluetoothGattCharacteristic(BleUuids.SUBMISSION, BluetoothGattCharacteristic.PROPERTY_READ, BluetoothGattCharacteristic.PERMISSION_READ))
            addCharacteristic(BluetoothGattCharacteristic(BleUuids.ACK, BluetoothGattCharacteristic.PROPERTY_WRITE, BluetoothGattCharacteristic.PERMISSION_WRITE))
        }
        s.addService(service)
        server = s
        Log.i(TAG, "GATT server open")
    }

    fun close() {
        runCatching { server?.close() }
        server = null
    }
}

/** Hub-side live GATT connection. Chunks large writes; drains reads frame-by-frame. */
@SuppressLint("MissingPermission")
@Suppress("DEPRECATION")
class BleGattConnection private constructor(
    override val deviceId: Int,
    private val gatt: BluetoothGatt,
    private val cb: ClientCallback,
) : GattConnection {

    override val mtu: Int get() = cb.mtu
    private val opMutex = Mutex()

    override suspend fun write(ch: Characteristic, value: ByteArray): Unit = opMutex.withLock {
        for (frame in Chunking.chunk(value, chunkSize(cb.mtu))) {
            val c = characteristic(ch)
            c.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            c.value = frame
            val done = cb.beginWrite()
            check(gatt.writeCharacteristic(c)) { "writeCharacteristic() returned false" }
            check(done.await() == BluetoothGatt.GATT_SUCCESS) { "write frame failed" }
        }
    }

    override suspend fun read(ch: Characteristic): ByteArray = opMutex.withLock {
        val reassembler = Chunking.Reassembler()
        var guard = 0
        while (!reassembler.isComplete) {
            check(guard++ < 4096) { "drain exceeded frame guard" }
            val c = characteristic(ch)
            val done = cb.beginRead()
            check(gatt.readCharacteristic(c)) { "readCharacteristic() returned false" }
            val (status, frame) = done.await()
            check(status == BluetoothGatt.GATT_SUCCESS) { "read frame failed status=$status" }
            reassembler.offer(frame)
        }
        reassembler.assemble()
    }

    override suspend fun disconnect() {
        runCatching { gatt.disconnect() }
        runCatching { gatt.close() }
    }

    private fun characteristic(ch: Characteristic): BluetoothGattCharacteristic =
        gatt.getService(BleUuids.SERVICE)?.getCharacteristic(BleUuids.of(ch))
            ?: error("characteristic $ch not found (services discovered?)")

    companion object {
        suspend fun open(context: Context, device: BluetoothDevice, deviceId: Int, phy: Phy): BleGattConnection {
            val cb = ClientCallback()
            val phyMask = when (phy) {
                Phy.LE_2M -> BluetoothDevice.PHY_LE_2M_MASK
                Phy.LE_CODED -> BluetoothDevice.PHY_LE_CODED_MASK
                Phy.LE_1M -> BluetoothDevice.PHY_LE_1M_MASK
            }
            val gatt = device.connectGatt(context, false, cb, BluetoothDevice.TRANSPORT_LE, phyMask)
                ?: throw IllegalStateException("connectGatt returned null")
            try {
                cb.awaitConnected()
                runCatching { gatt.requestMtu(517); cb.awaitMtu() }
                check(gatt.discoverServices()) { "discoverServices() returned false" }
                cb.awaitServices()
            } catch (t: Throwable) {
                // Failure OR cancellation (session timeout) before the connection is
                // handed to a session: close here or the client stays registered in
                // the stack with nobody left holding the gatt.
                runCatching { gatt.disconnect() }
                runCatching { gatt.close() }
                throw t
            }
            Log.i(TAG, "connected to dev=$deviceId mtu=${cb.mtu}")
            return BleGattConnection(deviceId, gatt, cb)
        }
    }
}

@Suppress("DEPRECATION")
class ClientCallback : BluetoothGattCallback() {
    private val connected = CompletableDeferred<Unit>()
    private val mtuReady = CompletableDeferred<Unit>()
    private val servicesReady = CompletableDeferred<Unit>()

    @Volatile
    var mtu: Int = 23
        private set

    private var pendingWrite: CompletableDeferred<Int>? = null
    private var pendingRead: CompletableDeferred<Pair<Int, ByteArray>>? = null

    suspend fun awaitConnected() = connected.await()
    suspend fun awaitMtu() = mtuReady.await()
    suspend fun awaitServices() = servicesReady.await()
    fun beginWrite(): CompletableDeferred<Int> = CompletableDeferred<Int>().also { pendingWrite = it }
    fun beginRead(): CompletableDeferred<Pair<Int, ByteArray>> =
        CompletableDeferred<Pair<Int, ByteArray>>().also { pendingRead = it }

    override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
        when (newState) {
            BluetoothProfile.STATE_CONNECTED -> if (!connected.isCompleted) connected.complete(Unit)
            BluetoothProfile.STATE_DISCONNECTED -> {
                // Fail EVERY pending await, not just the connect one: a link that
                // dies after CONNECTED otherwise leaves an mtu/services/read/write
                // await suspended forever (a handshake stalled after link-up
                // would block the Hub's serial scan loop indefinitely).
                val e = IOException("disconnected status=$status")
                if (!connected.isCompleted) connected.completeExceptionally(e)
                if (!mtuReady.isCompleted) mtuReady.completeExceptionally(e)
                if (!servicesReady.isCompleted) servicesReady.completeExceptionally(e)
                pendingWrite?.completeExceptionally(e); pendingWrite = null
                pendingRead?.completeExceptionally(e); pendingRead = null
            }
        }
    }

    override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
        this.mtu = mtu
        if (!mtuReady.isCompleted) mtuReady.complete(Unit)
    }

    override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
        if (status == BluetoothGatt.GATT_SUCCESS) {
            if (!servicesReady.isCompleted) servicesReady.complete(Unit)
        } else if (!servicesReady.isCompleted) {
            servicesReady.completeExceptionally(IOException("service discovery status=$status"))
        }
    }

    override fun onCharacteristicWrite(gatt: BluetoothGatt, ch: BluetoothGattCharacteristic, status: Int) {
        pendingWrite?.complete(status); pendingWrite = null
    }

    override fun onCharacteristicRead(gatt: BluetoothGatt, ch: BluetoothGattCharacteristic, value: ByteArray, status: Int) {
        pendingRead?.complete(status to value); pendingRead = null
    }

    @Deprecated("Pre-33 callback")
    override fun onCharacteristicRead(gatt: BluetoothGatt, ch: BluetoothGattCharacteristic, status: Int) {
        pendingRead?.complete(status to (ch.value ?: ByteArray(0))); pendingRead = null
    }
}
