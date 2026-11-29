package com.airpodsksu.bluetooth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import com.airpodsksu.protocol.aap.AapCodec
import com.airpodsksu.protocol.aap.AapFrame
import com.airpodsksu.protocol.aap.AapSessionEngine
import com.airpodsksu.protocol.aap.ConnectionState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

@SuppressLint("MissingPermission")
class AapTransport(
    private val device: BluetoothDevice,
    private val engine: AapSessionEngine,
) {
    private var socket: BluetoothSocket? = null
    private var readerJob: Job? = null
    private var watchdogJob: Job? = null
    private val writeMutex = Mutex()
    private val closed = AtomicBoolean(false)

    suspend fun connect(
        scope: CoroutineScope,
        onDisconnected: (wasEverReady: Boolean, reason: L2capFailureReason, detail: String?) -> Unit,
    ): L2capSocketResult = withContext(Dispatchers.IO) {
        engine.resetEverReadyFlag()
        engine.start(scope) { bytes -> sendRaw(bytes) }

        val created = L2capSocketFactory.createSocket(device)
        val sock = created.socket
        if (sock == null) {
            engine.reset()
            return@withContext created
        }

        try {
            connectWithTimeout(sock, CONNECT_TIMEOUT_MS)
            socket = sock
            engine.onHandshakeSent()

            sock.outputStream.write(AapCodec.encodeHandshake())
            sock.outputStream.flush()

            for (pkt in AapCodec.encodeNotificationEnable()) {
                sock.outputStream.write(pkt)
                sock.outputStream.flush()
            }

            sock.outputStream.write(AapCodec.encodeInitExt())
            sock.outputStream.flush()

            sock.outputStream.write(AapCodec.encodePrivateKeyRequest())
            sock.outputStream.flush()

            readerJob = scope.launch(Dispatchers.IO) {
                readLoop(sock, onDisconnected)
            }

            watchdogJob = scope.launch {
                val settled = withTimeoutOrNull(HANDSHAKE_TIMEOUT_MS) {
                    engine.state.first {
                        it.connectionState == ConnectionState.READY ||
                            it.connectionState == ConnectionState.DISCONNECTED
                    }
                }
                if (settled == null && engine.state.value.connectionState != ConnectionState.READY) {
                    disconnectInternal(
                        onDisconnected = onDisconnected,
                        reason = L2capFailureReason.TIMEOUT,
                        detail = "Handshake timeout (${HANDSHAKE_TIMEOUT_MS}ms)",
                    )
                }
            }

            created
        } catch (e: Exception) {
            val reason = L2capSocketFactory.classifyThrowable(e)
            closeQuietly(sock)
            socket = null
            engine.reset()
            L2capSocketResult(
                socket = null,
                strategyName = created.strategyName,
                failureReason = reason,
                errorDetail = e.message,
            )
        }
    }

    suspend fun disconnect() = withContext(Dispatchers.IO) {
        if (!closed.compareAndSet(false, true)) return@withContext
        watchdogJob?.cancel()
        watchdogJob = null
        readerJob?.cancel()
        readerJob = null
        closeQuietly(socket)
        socket = null
        engine.reset()
    }

    private suspend fun disconnectInternal(
        onDisconnected: (wasEverReady: Boolean, reason: L2capFailureReason, detail: String?) -> Unit,
        reason: L2capFailureReason,
        detail: String?,
    ) {
        val everReady = engine.wasEverReady
        if (!closed.compareAndSet(false, true)) return
        watchdogJob?.cancel()
        watchdogJob = null
        readerJob?.cancel()
        readerJob = null
        closeQuietly(socket)
        socket = null
        engine.reset()
        onDisconnected(everReady, reason, detail)
    }

    private suspend fun sendRaw(bytes: ByteArray) {
        writeMutex.withLock {
            withContext(Dispatchers.IO) {
                val s = socket ?: throw IOException("AAP socket not connected")
                s.outputStream.write(bytes)
                s.outputStream.flush()
            }
        }
    }

    private suspend fun readLoop(
        sock: BluetoothSocket,
        onDisconnected: (wasEverReady: Boolean, reason: L2capFailureReason, detail: String?) -> Unit,
    ) = withContext(Dispatchers.IO) {
        val buf = ByteArray(2048)
        var exitReason = L2capFailureReason.IO_ERROR
        var exitDetail: String? = null
        try {
            while (isActive && !closed.get()) {
                val len = sock.inputStream.read(buf)
                if (len <= 0) {
                    exitDetail = "Remote closed L2CAP stream"
                    exitReason = if (engine.wasEverReady) L2capFailureReason.IO_ERROR else L2capFailureReason.CHANNEL_UNAVAILABLE
                    break
                }
                val raw = buf.copyOfRange(0, len)
                val frame = AapCodec.parseFrame(raw) ?: continue
                val keepAlive = engine.onFrameReceived(frame)
                if (!keepAlive) {
                    exitDetail = "ConnectResponse rejected"
                    break
                }
            }
        } catch (e: IOException) {
            if (isActive && !closed.get()) {
                exitReason = L2capSocketFactory.classifyThrowable(e)
                exitDetail = e.message
            }
        } finally {
            val everReady = engine.wasEverReady
            if (closed.compareAndSet(false, true)) {
                watchdogJob?.cancel()
                watchdogJob = null
                closeQuietly(sock)
                socket = null
                engine.reset()
                onDisconnected(everReady, exitReason, exitDetail)
            }
        }
    }

    private suspend fun connectWithTimeout(sock: BluetoothSocket, timeoutMs: Long) {
        val result = CompletableDeferred<Result<Unit>>()
        val cancelled = AtomicBoolean(false)
        val t = Thread({
            val outcome = runCatching { sock.connect() }
            result.complete(outcome)
            if (cancelled.get() && outcome.isSuccess) {
                closeQuietly(sock)
            }
        }, "AAP-L2CAP-${device.address}").apply {
            isDaemon = true
            start()
        }

        try {
            withTimeout(timeoutMs) {
                result.await().getOrThrow()
            }
        } catch (e: Exception) {
            cancelled.set(true)
            closeQuietly(sock)
            t.interrupt()
            throw e
        }
    }

    private fun closeQuietly(sock: BluetoothSocket?) {
        try {
            sock?.close()
        } catch (_: Exception) {
        }
    }

    companion object {
        private const val CONNECT_TIMEOUT_MS = 5_000L
        private const val HANDSHAKE_TIMEOUT_MS = 10_000L
    }
}
