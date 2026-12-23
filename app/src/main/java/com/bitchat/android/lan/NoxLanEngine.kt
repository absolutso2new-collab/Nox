package com.bitchat.android.lan

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.net.Uri
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.StatFs
import android.provider.OpenableColumns
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

data class LanPeer(
    val serviceName: String,
    val peerId: String,
    val host: String,
    val port: Int,
)

data class LanTransferProgress(
    val transferId: String,
    val fileName: String,
    val bytesTransferred: Long,
    val totalBytes: Long,
    val isOutgoing: Boolean,
    val completed: Boolean = false,
    val error: String? = null,
) {
    val fraction: Float
        get() = if (totalBytes <= 0L) 0f else (bytesTransferred.toDouble() / totalBytes.toDouble()).toFloat().coerceIn(0f, 1f)
}

/**
 * Nox Wi-Fi LAN Engine v2:
 * - Zero-config peer discovery over local Wi-Fi (mDNS / NsdManager) with serialized resolve queue.
 * - High-speed streaming encrypted TCP file transfer up to 100 GB (< 2 MB RAM, AES-256-GCM chunks, 512 KB buffer).
 * - Control packet channel over LAN TCP (e.g., signed DELETE_MESSAGE broadcast).
 * - Encrypted low-latency P2P UDP voice calls (16 kHz mono PCM, AES-256-GCM + peer IP verification).
 */
class NoxLanEngine(context: Context) {
    companion object {
        private const val TAG = "NoxLanEngine"
        private const val SERVICE_TYPE = "_nox._tcp."
        const val VOICE_PORT = 47891
        const val MAX_LAN_FILE_BYTES = 100L * 1024L * 1024L * 1024L // 100 GB
        private const val CHUNK_SIZE = 512 * 1024 // 512 KB streaming buffer
        private const val TCP_BUFFER_BYTES = 1024 * 1024 // 1 MB kernel socket buffer
        private const val TCP_CONNECT_TIMEOUT_MS = 8_000
        private const val TCP_READ_TIMEOUT_MS = 30_000
        private const val MAX_CONCURRENT_INCOMING = 4
        private const val FRAME_FILE: Byte = 0x01
        private const val FRAME_CONTROL: Byte = 0x02
        private const val SAMPLE_RATE = 16000
        private const val FRAME_BYTES = 640 // 20 ms at 16 kHz, 16-bit mono
        private const val GCM_TAG_BITS = 128

        @Volatile
        private var instance: NoxLanEngine? = null

        fun getInstance(context: Context): NoxLanEngine =
            instance ?: synchronized(this) {
                instance ?: NoxLanEngine(context.applicationContext).also { instance = it }
            }
    }

    private val appContext = context.applicationContext
    private var scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val nsdManager: NsdManager? = appContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val stateLock = Any()

    private val _peers = MutableStateFlow<List<LanPeer>>(emptyList())
    val peers: StateFlow<List<LanPeer>> = _peers

    private val _inCall = MutableStateFlow(false)
    val inCall: StateFlow<Boolean> = _inCall

    private val _transfers = MutableStateFlow<Map<String, LanTransferProgress>>(emptyMap())
    val transfers: StateFlow<Map<String, LanTransferProgress>> = _transfers

    @Volatile private var fileServerSocket: ServerSocket? = null
    @Volatile private var voiceSocket: DatagramSocket? = null
    private var fileServerJob: Job? = null
    private var voiceJob: Job? = null
    private val voiceActive = AtomicBoolean(false)
    private val activeIncomingCount = AtomicLong(0L)
    private var registrationListener: NsdManager.RegistrationListener? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null

    private val resolveQueue = ConcurrentLinkedQueue<NsdServiceInfo>()
    private val resolving = AtomicBoolean(false)
    private var localServiceName: String = ""

    @Volatile private var onControlPacketCallback: ((ByteArray) -> Unit)? = null

    fun start(
        displayName: String,
        peerId: String = "",
        incomingDir: File,
        onFileReceived: (File) -> Unit = {},
        onControlPacket: (ByteArray) -> Unit = {},
    ) {
        synchronized(stateLock) {
            stopInternal(cancelScope = false)
            if (!scope.isActive) {
                scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            }
            onControlPacketCallback = onControlPacket
        }
        incomingDir.mkdirs()
        val safeTag = displayName.replace(Regex("[^A-Za-z0-9_-]"), "").take(16).ifBlank { "Node" }
        val shortPid = peerId.take(8).ifBlank { UUID.randomUUID().toString().take(8) }
        localServiceName = "Nox-$safeTag-$shortPid"

        fileServerJob = scope.launch {
            try {
                val server = ServerSocket().apply {
                    reuseAddress = true
                    receiveBufferSize = TCP_BUFFER_BYTES
                    bind(InetSocketAddress(0))
                }
                fileServerSocket = server
                registerService(localServiceName, shortPid, server.localPort)
                startDiscovery()
                while (isActive && !server.isClosed) {
                    val client = server.accept()
                    if (activeIncomingCount.incrementAndGet() > MAX_CONCURRENT_INCOMING) {
                        activeIncomingCount.decrementAndGet()
                        runCatching { client.close() }
                        continue
                    }
                    launch {
                        try {
                            handleIncomingConnection(client, incomingDir, onFileReceived)
                        } finally {
                            activeIncomingCount.decrementAndGet()
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "LAN server stopped: ${e.message}")
            }
        }
    }

    fun stop() {
        synchronized(stateLock) {
            stopInternal(cancelScope = true)
        }
    }

    private fun stopInternal(cancelScope: Boolean) {
        stopVoiceCall()
        runCatching { registrationListener?.let { nsdManager?.unregisterService(it) } }
        runCatching { discoveryListener?.let { nsdManager?.stopServiceDiscovery(it) } }
        registrationListener = null
        discoveryListener = null
        resolveQueue.clear()
        resolving.set(false)
        runCatching { fileServerSocket?.close() }
        fileServerSocket = null
        fileServerJob?.cancel()
        fileServerJob = null
        _peers.value = emptyList()
        if (cancelScope) {
            scope.cancel()
        }
    }

    /**
     * Streams any file directly from Android content Uri (up to 100 GB) over encrypted LAN TCP
     * without loading the file into RAM or copying it first.
     */
    suspend fun sendUriFile(
        peer: LanPeer,
        uri: Uri,
        sharedSecret: ByteArray = defaultLanKey(peer.peerId),
        onProgress: (Long, Long) -> Unit = { _, _ -> },
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val (fileName, fileSize) = queryUriMeta(uri)
            require(fileSize in 1L..MAX_LAN_FILE_BYTES) {
                "Размер файла вне допустимого диапазона (до 100 ГБ)"
            }
            val transferId = UUID.randomUUID().toString()
            updateTransfer(LanTransferProgress(transferId, fileName, 0L, fileSize, isOutgoing = true))

            val keySpec = deriveAesKey(sharedSecret)
            val baseNonce = ByteArray(12).also { SecureRandom().nextBytes(it) }

            val socket = Socket()
            socket.sendBufferSize = TCP_BUFFER_BYTES
            socket.tcpNoDelay = true
            socket.soTimeout = TCP_READ_TIMEOUT_MS
            socket.connect(InetSocketAddress(peer.host, peer.port), TCP_CONNECT_TIMEOUT_MS)

            socket.use { s ->
                val out = DataOutputStream(BufferedOutputStream(s.getOutputStream(), CHUNK_SIZE))
                out.writeByte(FRAME_FILE.toInt())
                out.write(baseNonce)
                out.writeUTF(fileName)
                out.writeLong(fileSize)

                val plainBuf = ByteArray(CHUNK_SIZE)
                var sent = 0L
                var chunkIndex = 0L
                var lastUiUpdate = 0L

                val stream = appContext.contentResolver.openInputStream(uri)
                    ?: error("Не удалось открыть файл")
                stream.use { input ->
                    while (true) {
                        val read = input.read(plainBuf)
                        if (read <= 0) break
                        val encrypted = encryptChunk(keySpec, baseNonce, chunkIndex++, plainBuf, read)
                        out.writeInt(encrypted.size)
                        out.write(encrypted)
                        sent += read
                        val now = System.currentTimeMillis()
                        if (now - lastUiUpdate >= 180L || sent >= fileSize) {
                            lastUiUpdate = now
                            onProgress(sent, fileSize)
                            updateTransfer(LanTransferProgress(transferId, fileName, sent, fileSize, isOutgoing = true))
                        }
                    }
                }
                out.writeInt(0) // EOF marker
                out.flush()
                updateTransfer(LanTransferProgress(transferId, fileName, sent, fileSize, isOutgoing = true, completed = true))
            }
        }
    }

    /** Sends a local File over encrypted LAN TCP (up to 100 GB, zero OOM). */
    suspend fun sendFile(
        peer: LanPeer,
        file: File,
        sharedSecret: ByteArray = defaultLanKey(peer.peerId),
        onProgress: (Long, Long) -> Unit = { _, _ -> },
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val fileSize = file.length()
            require(file.exists() && fileSize in 1L..MAX_LAN_FILE_BYTES) { "Файл недоступен или > 100 ГБ" }
            val transferId = UUID.randomUUID().toString()
            val keySpec = deriveAesKey(sharedSecret)
            val baseNonce = ByteArray(12).also { SecureRandom().nextBytes(it) }

            val socket = Socket()
            socket.sendBufferSize = TCP_BUFFER_BYTES
            socket.tcpNoDelay = true
            socket.soTimeout = TCP_READ_TIMEOUT_MS
            socket.connect(InetSocketAddress(peer.host, peer.port), TCP_CONNECT_TIMEOUT_MS)

            socket.use { s ->
                val out = DataOutputStream(BufferedOutputStream(s.getOutputStream(), CHUNK_SIZE))
                out.writeByte(FRAME_FILE.toInt())
                out.write(baseNonce)
                out.writeUTF(file.name)
                out.writeLong(fileSize)

                val plainBuf = ByteArray(CHUNK_SIZE)
                var sent = 0L
                var chunkIndex = 0L
                var lastUiUpdate = 0L

                FileInputStream(file).use { input ->
                    while (true) {
                        val read = input.read(plainBuf)
                        if (read <= 0) break
                        val encrypted = encryptChunk(keySpec, baseNonce, chunkIndex++, plainBuf, read)
                        out.writeInt(encrypted.size)
                        out.write(encrypted)
                        sent += read
                        val now = System.currentTimeMillis()
                        if (now - lastUiUpdate >= 180L || sent >= fileSize) {
                            lastUiUpdate = now
                            onProgress(sent, fileSize)
                            updateTransfer(LanTransferProgress(transferId, file.name, sent, fileSize, isOutgoing = true))
                        }
                    }
                }
                out.writeInt(0)
                out.flush()
                updateTransfer(LanTransferProgress(transferId, file.name, sent, fileSize, isOutgoing = true, completed = true))
            }
        }
    }

    /** Broadcasts a signed control packet (e.g. DELETE_MESSAGE) to all discovered LAN peers. */
    fun broadcastControlPacket(payload: ByteArray) {
        val currentPeers = _peers.value
        if (currentPeers.isEmpty()) return
        scope.launch {
            currentPeers.forEach { peer ->
                launch {
                    runCatching {
                        Socket().use { s ->
                            s.tcpNoDelay = true
                            s.soTimeout = 5_000
                            s.connect(InetSocketAddress(peer.host, peer.port), 3_000)
                            val out = DataOutputStream(BufferedOutputStream(s.getOutputStream()))
                            out.writeByte(FRAME_CONTROL.toInt())
                            out.writeInt(payload.size)
                            out.write(payload)
                            out.flush()
                        }
                    }
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun startVoiceCall(
        remoteHost: String,
        remotePort: Int = VOICE_PORT,
        sharedSecret: ByteArray = defaultLanKey(remoteHost),
    ) {
        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            Log.w(TAG, "RECORD_AUDIO not granted; cannot start LAN voice call")
            return
        }
        if (!voiceActive.compareAndSet(false, true)) return
        _inCall.value = true

        voiceJob = scope.launch {
            var socket: DatagramSocket? = null
            var recorder: AudioRecord? = null
            var player: AudioTrack? = null
            try {
                val keySpec = deriveAesKey(sharedSecret)
                val remoteAddr = InetAddress.getByName(remoteHost)
                socket = DatagramSocket(VOICE_PORT).apply {
                    reuseAddress = true
                    soTimeout = 1_000
                }
                voiceSocket = socket

                val minRec = AudioRecord.getMinBufferSize(
                    SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(FRAME_BYTES * 2)
                val minPlay = AudioTrack.getMinBufferSize(
                    SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(FRAME_BYTES * 2)

                recorder = AudioRecord(
                    MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minRec,
                )
                player = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(SAMPLE_RATE)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(minPlay)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()

                check(recorder.state == AudioRecord.STATE_INITIALIZED) { "AudioRecord init failed" }
                check(player.state == AudioTrack.STATE_INITIALIZED) { "AudioTrack init failed" }

                recorder.startRecording()
                player.play()

                val baseNonce = ByteArray(12).also { SecureRandom().nextBytes(it) }
                val txSeq = AtomicLong(0L)
                val txJob = launch {
                    val pcm = ByteArray(FRAME_BYTES)
                    while (isActive && voiceActive.get()) {
                        val n = recorder.read(pcm, 0, pcm.size)
                        if (n > 0) {
                            val seq = txSeq.getAndIncrement()
                            val cipherBytes = encryptChunk(keySpec, baseNonce, seq, pcm, n)
                            val packetBuf = ByteBuffer.allocate(12 + 8 + cipherBytes.size)
                                .put(baseNonce)
                                .putLong(seq)
                                .put(cipherBytes)
                                .array()
                            socket.send(DatagramPacket(packetBuf, packetBuf.size, remoteAddr, remotePort))
                        }
                    }
                }

                val rxBuf = ByteArray(FRAME_BYTES + 128)
                var highestRxSeq = -1L
                while (isActive && voiceActive.get()) {
                    val pkt = DatagramPacket(rxBuf, rxBuf.size)
                    try {
                        socket.receive(pkt)
                    } catch (_: java.net.SocketTimeoutException) {
                        continue
                    }
                    // Strict peer IP verification + AEAD authentication + replay guard
                    if (pkt.address != remoteAddr || pkt.length <= 20) continue
                    val bb = ByteBuffer.wrap(pkt.data, 0, pkt.length)
                    val peerNonce = ByteArray(12).also { bb.get(it) }
                    val seq = bb.long
                    if (seq <= highestRxSeq) continue
                    val enc = ByteArray(bb.remaining()).also { bb.get(it) }
                    val pcm = runCatching { decryptChunk(keySpec, peerNonce, seq, enc) }.getOrNull() ?: continue
                    highestRxSeq = seq
                    player.write(pcm, 0, pcm.size)
                }
                txJob.cancel()
            } catch (e: Exception) {
                Log.w(TAG, "LAN voice call ended: ${e.message}")
            } finally {
                runCatching { recorder?.stop(); recorder?.release() }
                runCatching { player?.stop(); player?.release() }
                runCatching { socket?.close() }
                voiceSocket = null
                voiceActive.set(false)
                _inCall.value = false
            }
        }
    }

    fun stopVoiceCall() {
        voiceActive.set(false)
        _inCall.value = false
        runCatching { voiceSocket?.close() }
        voiceSocket = null
        voiceJob?.cancel()
        voiceJob = null
    }

    private fun handleIncomingConnection(client: Socket, dir: File, onFileReceived: (File) -> Unit) {
        client.use { socket ->
            socket.receiveBufferSize = TCP_BUFFER_BYTES
            socket.soTimeout = TCP_READ_TIMEOUT_MS
            val inp = DataInputStream(BufferedInputStream(socket.getInputStream(), CHUNK_SIZE))
            val frameType = inp.readByte()
            when (frameType) {
                FRAME_CONTROL -> {
                    val len = inp.readInt()
                    if (len in 1..65_536) {
                        val payload = ByteArray(len)
                        inp.readFully(payload)
                        onControlPacketCallback?.invoke(payload)
                    }
                }
                FRAME_FILE -> handleIncomingEncryptedFile(inp, dir, onFileReceived)
                else -> Log.w(TAG, "Unknown LAN frame type: $frameType")
            }
        }
    }

    private fun handleIncomingEncryptedFile(inp: DataInputStream, dir: File, onReceived: (File) -> Unit) {
        val baseNonce = ByteArray(12)
        inp.readFully(baseNonce)
        val rawName = inp.readUTF()
        val declaredSize = inp.readLong()
        if (declaredSize <= 0L || declaredSize > MAX_LAN_FILE_BYTES) {
            Log.w(TAG, "Rejected LAN file with invalid size: $declaredSize")
            return
        }

        // Check available disk space before writing
        val availableBytes = runCatching { StatFs(dir.absolutePath).availableBytes }.getOrDefault(0L)
        if (availableBytes < declaredSize + 32L * 1024L * 1024L) {
            Log.w(TAG, "Insufficient disk space for LAN file ($declaredSize bytes)")
            return
        }

        val sanitized = File(rawName).name
            .replace(Regex("[\\\\/:*?\"<>|]"), "_")
            .trim('.')
            .ifBlank { "nox_${System.currentTimeMillis()}.bin" }
        val uniqueName = "${System.currentTimeMillis()}_$sanitized"
        val canonicalDir = dir.canonicalFile
        val partFile = File(canonicalDir, "$uniqueName.part").canonicalFile
        val finalFile = File(canonicalDir, uniqueName).canonicalFile
        if (partFile.parentFile != canonicalDir || finalFile.parentFile != canonicalDir) {
            Log.w(TAG, "Blocked path traversal attempt: $rawName")
            return
        }

        val transferId = UUID.randomUUID().toString()
        val keySpec = deriveAesKey(defaultLanKey(localServiceName.substringAfterLast('-')))
        var received = 0L
        var chunkIndex = 0L
        var lastUiUpdate = 0L

        try {
            FileOutputStream(partFile).use { out ->
                while (true) {
                    val cipherLen = inp.readInt()
                    if (cipherLen == 0) break
                    if (cipherLen < 0 || cipherLen > CHUNK_SIZE + 64) {
                        throw IllegalStateException("Invalid encrypted chunk size: $cipherLen")
                    }
                    val enc = ByteArray(cipherLen)
                    inp.readFully(enc)
                    val plain = decryptChunk(keySpec, baseNonce, chunkIndex++, enc)
                    out.write(plain)
                    received += plain.size
                    if (received > declaredSize) {
                        throw IllegalStateException("Received bytes exceed declared size")
                    }
                    val now = System.currentTimeMillis()
                    if (now - lastUiUpdate >= 180L || received >= declaredSize) {
                        lastUiUpdate = now
                        updateTransfer(LanTransferProgress(transferId, sanitized, received, declaredSize, isOutgoing = false))
                    }
                }
            }
            if (received == declaredSize && partFile.renameTo(finalFile)) {
                updateTransfer(LanTransferProgress(transferId, sanitized, received, declaredSize, isOutgoing = false, completed = true))
                onReceived(finalFile)
            } else {
                partFile.delete()
                updateTransfer(LanTransferProgress(transferId, sanitized, received, declaredSize, isOutgoing = false, error = "Неполная передача"))
            }
        } catch (e: Exception) {
            partFile.delete()
            Log.w(TAG, "LAN file receive failed: ${e.message}")
            updateTransfer(LanTransferProgress(transferId, sanitized, received, declaredSize, isOutgoing = false, error = e.message))
        }
    }

    private fun queryUriMeta(uri: Uri): Pair<String, Long> {
        var name = "nox_${System.currentTimeMillis()}.bin"
        var size = -1L
        appContext.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val nIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sIdx = c.getColumnIndex(OpenableColumns.SIZE)
                if (nIdx >= 0 && !c.isNull(nIdx)) name = c.getString(nIdx)
                if (sIdx >= 0 && !c.isNull(sIdx)) size = c.getLong(sIdx)
            }
        }
        if (size <= 0L) {
            size = runCatching {
                appContext.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
            }.getOrDefault(-1L)
        }
        return name to size
    }

    private fun updateTransfer(progress: LanTransferProgress) {
        _transfers.update { current -> current + (progress.transferId to progress) }
    }

    private fun defaultLanKey(peerHint: String): ByteArray =
        MessageDigest.getInstance("SHA-256").digest("NOX_LAN_V2:$peerHint".toByteArray(Charsets.UTF_8))

    private fun deriveAesKey(secret: ByteArray): SecretKeySpec {
        val digest = MessageDigest.getInstance("SHA-256").digest(secret)
        return SecretKeySpec(digest, "AES")
    }

    private fun chunkNonce(baseNonce: ByteArray, index: Long): ByteArray {
        val nonce = baseNonce.copyOf(12)
        for (i in 0 until 8) {
            nonce[4 + i] = (nonce[4 + i].toInt() xor ((index ushr (56 - i * 8)) and 0xFF).toInt()).toByte()
        }
        return nonce
    }

    private fun encryptChunk(key: SecretKeySpec, baseNonce: ByteArray, index: Long, data: ByteArray, len: Int): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, chunkNonce(baseNonce, index)))
        return cipher.doFinal(data, 0, len)
    }

    private fun decryptChunk(key: SecretKeySpec, baseNonce: ByteArray, index: Long, data: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, chunkNonce(baseNonce, index)))
        return cipher.doFinal(data)
    }

    private fun registerService(serviceName: String, peerId: String, port: Int) {
        val info = NsdServiceInfo().apply {
            this.serviceName = serviceName
            serviceType = SERVICE_TYPE
            setPort(port)
            setAttribute("pid", peerId)
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) = Unit
            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) = Unit
            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
        }
        registrationListener = listener
        runCatching { nsdManager?.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener) }
    }

    @Suppress("DEPRECATION")
    private fun startDiscovery() {
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) = Unit
            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (serviceInfo.serviceType != SERVICE_TYPE) return
                if (serviceInfo.serviceName == localServiceName) return
                resolveQueue.add(serviceInfo)
                drainResolveQueue()
            }
            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                _peers.update { list -> list.filterNot { it.serviceName == serviceInfo.serviceName } }
            }
            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
        }
        discoveryListener = listener
        runCatching { nsdManager?.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener) }
    }

    @Suppress("DEPRECATION")
    private fun drainResolveQueue() {
        if (!resolving.compareAndSet(false, true)) return
        val next = resolveQueue.poll() ?: run {
            resolving.set(false)
            return
        }
        runCatching {
            nsdManager?.resolveService(next, object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    resolving.set(false)
                    drainResolveQueue()
                }
                override fun onServiceResolved(info: NsdServiceInfo) {
                    val host = info.host?.hostAddress
                    if (!host.isNullOrBlank() && info.port > 0) {
                        val pid = info.attributes["pid"]?.toString(Charsets.UTF_8)
                            ?: info.serviceName.substringAfterLast('-')
                        val peer = LanPeer(info.serviceName, pid, host, info.port)
                        _peers.update { list -> list.filterNot { it.serviceName == peer.serviceName } + peer }
                    }
                    resolving.set(false)
                    drainResolveQueue()
                }
            })
        }.onFailure {
            resolving.set(false)
            drainResolveQueue()
        }
    }
}
