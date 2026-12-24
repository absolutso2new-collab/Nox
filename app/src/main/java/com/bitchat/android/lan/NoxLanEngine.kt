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
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager as AndroidPowerManager
import android.os.StatFs
import android.provider.OpenableColumns
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.generators.HKDFBytesGenerator
import org.bouncycastle.crypto.params.HKDFParameters
import org.bouncycastle.math.ec.rfc7748.X25519
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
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
import java.util.Arrays
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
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

interface LanIdentityProvider {
    val myPeerIdHex: String
    fun signEd25519(data: ByteArray): ByteArray?
    fun resolveTrustedSigningKey(peerIdHex: String): ByteArray?
    fun verifyEd25519(signature: ByteArray, data: ByteArray, publicKey: ByteArray): Boolean
}

/**
 * Nox Wi-Fi LAN Engine v3 (Zero-Trust Encrypted):
 * - 1-RTT Ephemeral X25519 ECDH + HKDF-SHA256 (Perfect Forward Secrecy) + Ed25519 peer authentication.
 * - Encrypted metadata (filename/size inside AES-256-GCM chunk 0) and chunked AAD-bound streaming up to 100 GB (< 2 MB RAM).
 * - Automatic ref-counted WifiLock + PartialWakeLock ONLY during active transfers (0 battery cost while idle).
 * - Background mDNS discovery pause after 20s grace period (preserves peer list across system file pickers).
 */
class NoxLanEngine(context: Context) {
    companion object {
        private const val TAG = "NoxLanEngine"
        private const val SERVICE_TYPE = "_nox._tcp."
        private const val PROTO_VERSION: Byte = 0x03
        const val VOICE_PORT = 47891
        const val MAX_LAN_FILE_BYTES = 100L * 1024L * 1024L * 1024L // 100 GB
        private const val CHUNK_SIZE = 512 * 1024 // 512 KB streaming buffer
        private const val TCP_BUFFER_BYTES = 1024 * 1024 // 1 MB kernel socket buffer
        private const val TCP_CONNECT_TIMEOUT_MS = 8_000
        private const val TCP_READ_TIMEOUT_MS = 45_000
        private const val MAX_CONCURRENT_INCOMING = 4
        private const val FRAME_FILE: Byte = 0x01
        private const val FRAME_CONTROL: Byte = 0x02
        private const val CHUNK_FLAG_HEADER: Byte = 0x00
        private const val CHUNK_FLAG_DATA: Byte = 0x01
        private const val CHUNK_FLAG_FINAL: Byte = 0x02
        private const val SAMPLE_RATE = 16000
        private const val FRAME_BYTES = 640
        private const val GCM_TAG_BITS = 128
        private const val BG_DISCOVERY_GRACE_MS = 20_000L

        @Volatile
        private var instance: NoxLanEngine? = null

        fun getInstance(context: Context): NoxLanEngine =
            instance ?: synchronized(this) {
                instance ?: NoxLanEngine(context.applicationContext).also { instance = it }
            }
    }

    private data class HandshakeKeys(
        val remotePeerId: String,
        val authenticated: Boolean,
        val transcriptHash: ByteArray,
        val txKey: SecretKeySpec,
        val txIv: ByteArray,
        val rxKey: SecretKeySpec,
        val rxIv: ByteArray,
    )

    private val appContext = context.applicationContext
    private val exceptionHandler = kotlinx.coroutines.CoroutineExceptionHandler { _, err ->
        Log.w(TAG, "LAN coroutine caught exception: ${err.message}")
    }
    private var scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + exceptionHandler)
    private val seenClientNonces = object : LinkedHashMap<String, Long>(64, 0.75f, false) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?): Boolean = size > 1024
    }
    private val nsdManager: NsdManager? = appContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val wifiManager: WifiManager? = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    private val powerManager: AndroidPowerManager? = appContext.getSystemService(Context.POWER_SERVICE) as? AndroidPowerManager
    private val stateLock = Any()
    private val secureRandom = SecureRandom()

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
    private var bgPauseJob: Job? = null
    private val voiceActive = AtomicBoolean(false)
    private val activeIncomingCount = AtomicLong(0L)
    private val activeTransferLeases = AtomicInteger(0)
    private var wakeLock: AndroidPowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var registrationListener: NsdManager.RegistrationListener? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private var discoveryPaused = false

    private val resolveQueue = ConcurrentLinkedQueue<NsdServiceInfo>()
    private val resolving = AtomicBoolean(false)
    private var localServiceName: String = ""
    private var localPeerId: String = ""

    @Volatile private var identityProvider: LanIdentityProvider? = null
    @Volatile private var onControlPacketCallback: ((authenticatedPeerId: String, authenticated: Boolean, ByteArray) -> Unit)? = null

    fun start(
        displayName: String,
        peerId: String = "",
        incomingDir: File,
        identity: LanIdentityProvider? = null,
        onFileReceived: (authenticatedPeerId: String, File) -> Unit = { _, _ -> },
        onControlPacket: (authenticatedPeerId: String, authenticated: Boolean, ByteArray) -> Unit = { _, _, _ -> },
    ) {
        synchronized(stateLock) {
            stopInternal(cancelScope = false)
            if (!scope.isActive) {
                scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + exceptionHandler)
            }
            identityProvider = identity
            onControlPacketCallback = onControlPacket
            discoveryPaused = false
        }
        incomingDir.mkdirs()
        localPeerId = (identity?.myPeerIdHex ?: peerId).ifBlank { UUID.randomUUID().toString().replace("-", "").take(16) }.take(16)
        // Privacy: never broadcast cleartext user nickname over mDNS on public Wi-Fi
        localServiceName = "Nox-${localPeerId.take(8)}"

        fileServerJob = scope.launch {
            try {
                val server = ServerSocket().apply {
                    reuseAddress = true
                    receiveBufferSize = TCP_BUFFER_BYTES
                    bind(InetSocketAddress(0))
                }
                fileServerSocket = server
                registerService(localServiceName, localPeerId, server.localPort)
                startDiscovery()
                while (isActive && !server.isClosed) {
                    val client = server.accept()
                    if (activeIncomingCount.incrementAndGet() > MAX_CONCURRENT_INCOMING) {
                        activeIncomingCount.decrementAndGet()
                        runCatching { client.close() }
                        continue
                    }
                    scope.launch {
                        try {
                            handleIncomingConnection(client, incomingDir, onFileReceived)
                        } catch (e: Exception) {
                            Log.w(TAG, "LAN incoming connection rejected/failed: ${e.message}")
                            runCatching { client.close() }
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

    /**
     * Battery hygiene: pauses mDNS discovery/broadcast after a 20s background grace period
     * (so returning from Android's file picker never wipes discovered peers), without touching active TCP transfers.
     */
    fun setAppInBackground(inBackground: Boolean) {
        synchronized(stateLock) {
            bgPauseJob?.cancel()
            bgPauseJob = null
            if (inBackground) {
                bgPauseJob = scope.launch {
                    delay(BG_DISCOVERY_GRACE_MS)
                    pauseDiscovery()
                }
            } else if (discoveryPaused && fileServerSocket != null) {
                resumeDiscovery()
            }
        }
    }

    private fun pauseDiscovery() {
        synchronized(stateLock) {
            if (discoveryPaused) return
            discoveryPaused = true
            runCatching { registrationListener?.let { nsdManager?.unregisterService(it) } }
            runCatching { discoveryListener?.let { nsdManager?.stopServiceDiscovery(it) } }
            registrationListener = null
            discoveryListener = null
            resolveQueue.clear()
            resolving.set(false)
        }
    }

    private fun resumeDiscovery() {
        synchronized(stateLock) {
            if (!discoveryPaused) return
            discoveryPaused = false
            val port = fileServerSocket?.localPort ?: 0
            if (port > 0 && registrationListener == null) {
                registerService(localServiceName, localPeerId, port)
            }
            startDiscovery()
        }
    }

    fun stop() {
        synchronized(stateLock) {
            stopInternal(cancelScope = true)
        }
    }

    private fun stopInternal(cancelScope: Boolean) {
        bgPauseJob?.cancel()
        bgPauseJob = null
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
        activeTransferLeases.set(0)
        releaseAllTransferLocks()
        if (cancelScope) {
            scope.cancel()
        }
    }

    private fun acquireTransferLocks() {
        synchronized(stateLock) {
            if (activeTransferLeases.incrementAndGet() == 1) {
                runCatching {
                    if (wakeLock == null) {
                        wakeLock = powerManager?.newWakeLock(
                            AndroidPowerManager.PARTIAL_WAKE_LOCK,
                            "Nox:LanTransferWakeLock"
                        )?.apply { setReferenceCounted(false) }
                    }
                    if (wakeLock?.isHeld == false) wakeLock?.acquire(15 * 60 * 1000L)
                }
                runCatching {
                    if (wifiLock == null) {
                        @Suppress("DEPRECATION")
                        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                        } else {
                            WifiManager.WIFI_MODE_FULL_HIGH_PERF
                        }
                        wifiLock = wifiManager?.createWifiLock(mode, "Nox:LanTransferWifiLock")
                            ?.apply { setReferenceCounted(false) }
                    }
                    if (wifiLock?.isHeld == false) wifiLock?.acquire()
                }
            }
        }
    }

    private fun releaseTransferLocks() {
        synchronized(stateLock) {
            val remaining = activeTransferLeases.updateAndGet { current -> (current - 1).coerceAtLeast(0) }
            if (remaining == 0) {
                releaseAllTransferLocks()
            }
        }
    }

    private fun renewWakeLockIfHeld() {
        synchronized(stateLock) {
            runCatching {
                if (activeTransferLeases.get() > 0 && wakeLock?.isHeld == true) {
                    wakeLock?.acquire(15 * 60 * 1000L)
                }
            }
        }
    }

    private fun releaseAllTransferLocks() {
        synchronized(stateLock) {
            runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
            runCatching { if (wifiLock?.isHeld == true) wifiLock?.release() }
        }
    }

    /**
     * Streams any file directly from Android content Uri (up to 100 GB) over Ephemeral X25519 + AES-256-GCM LAN TCP.
     */
    suspend fun sendUriFile(
        peer: LanPeer,
        uri: Uri,
        expectedPeerId: String = peer.peerId,
        onProgress: (Long, Long) -> Unit = { _, _ -> },
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val transferId = UUID.randomUUID().toString()
        var fileName = "nox_file.bin"
        var fileSize = 0L
        acquireTransferLocks()
        try {
            runCatching {
                val meta = queryUriMeta(uri)
                fileName = meta.first
                fileSize = meta.second
                require(fileSize in 1L..MAX_LAN_FILE_BYTES) {
                    "Размер файла вне допустимого диапазона (до 100 ГБ)"
                }
                updateTransfer(LanTransferProgress(transferId, fileName, 0L, fileSize, isOutgoing = true))

                Socket().use { s ->
                    s.sendBufferSize = TCP_BUFFER_BYTES
                    s.tcpNoDelay = true
                    s.soTimeout = TCP_READ_TIMEOUT_MS
                    s.connect(InetSocketAddress(peer.host, peer.port), TCP_CONNECT_TIMEOUT_MS)
                    val out = DataOutputStream(BufferedOutputStream(s.getOutputStream(), CHUNK_SIZE))
                    val inp = DataInputStream(BufferedInputStream(s.getInputStream()))
                    val keys = performClientHandshake(inp, out, FRAME_FILE, expectedPeerId)
                    require(keys.authenticated) {
                        "Пир не прошёл криптографическую проверку Ed25519"
                    }

                    // Chunk 0: encrypted metadata header (filename + size hidden from sniffers)
                    val metaBytes = ByteArrayOutputStream().use { bos ->
                        DataOutputStream(bos).apply {
                            writeUTF(fileName.take(180))
                            writeLong(fileSize)
                            flush()
                        }
                        bos.toByteArray()
                    }
                    val encHeader = encryptChunk(keys.txKey, keys.txIv, 0L, keys.transcriptHash, CHUNK_FLAG_HEADER, metaBytes, metaBytes.size)
                    out.writeInt(encHeader.size)
                    out.write(encHeader)

                    val plainBuf = ByteArray(CHUNK_SIZE)
                    var sent = 0L
                    var chunkIndex = 1L
                    var lastUiUpdate = 0L
                    var lastWakeRenew = System.currentTimeMillis()

                    val stream = appContext.contentResolver.openInputStream(uri)
                        ?: error("Не удалось открыть файл")
                    stream.use { input ->
                        while (sent < fileSize) {
                            val remaining = (fileSize - sent).coerceAtMost(CHUNK_SIZE.toLong()).toInt()
                            val read = input.read(plainBuf, 0, remaining)
                            if (read <= 0) break
                            val isFinal = (sent + read) >= fileSize
                            val flag = if (isFinal) CHUNK_FLAG_FINAL else CHUNK_FLAG_DATA
                            val encrypted = encryptChunk(keys.txKey, keys.txIv, chunkIndex++, keys.transcriptHash, flag, plainBuf, read)
                            out.writeByte(flag.toInt())
                            out.writeInt(encrypted.size)
                            out.write(encrypted)
                            sent += read
                            val now = System.currentTimeMillis()
                            if (now - lastWakeRenew >= 10 * 60 * 1000L) {
                                lastWakeRenew = now
                                renewWakeLockIfHeld()
                            }
                            if (now - lastUiUpdate >= 150L || sent >= fileSize) {
                                lastUiUpdate = now
                                onProgress(sent, fileSize)
                                updateTransfer(LanTransferProgress(transferId, fileName, sent, fileSize, isOutgoing = true))
                            }
                        }
                    }
                    out.writeByte(0x7F) // explicit EOF marker
                    out.flush()
                    val ack = inp.readByte()
                    require(ack == 0x06.toByte()) { "Получатель не подтвердил приём файла" }
                    updateTransfer(LanTransferProgress(transferId, fileName, sent, fileSize, isOutgoing = true, completed = true))
                }
            }.onFailure { err ->
                updateTransfer(LanTransferProgress(transferId, fileName, 0L, fileSize, isOutgoing = true, error = err.message))
            }
        } finally {
            releaseTransferLocks()
        }
    }

    /** Sends an encrypted & signed control packet (e.g. DELETE_MESSAGE) to specific or all LAN peers. */
    fun broadcastControlPacket(payload: ByteArray, targetPeerId: String? = null) {
        val idProv = identityProvider
        val signedPayload = buildSignedControlEnvelope(payload, idProv) ?: return
        val targets = if (!targetPeerId.isNullOrBlank()) {
            _peers.value.filter { it.peerId.equals(targetPeerId, ignoreCase = true) }
        } else {
            _peers.value
        }
        if (targets.isEmpty()) return
        scope.launch {
            targets.forEach { peer ->
                launch {
                    runCatching {
                        Socket().use { s ->
                            s.tcpNoDelay = true
                            s.soTimeout = 5_000
                            s.connect(InetSocketAddress(peer.host, peer.port), 3_000)
                            val out = DataOutputStream(BufferedOutputStream(s.getOutputStream()))
                            val inp = DataInputStream(BufferedInputStream(s.getInputStream()))
                            val keys = performClientHandshake(inp, out, FRAME_CONTROL, peer.peerId)
                            val enc = encryptChunk(keys.txKey, keys.txIv, 0L, keys.transcriptHash, CHUNK_FLAG_FINAL, signedPayload, signedPayload.size)
                            out.writeInt(enc.size)
                            out.write(enc)
                            out.flush()
                        }
                    }
                }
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

    private fun handleIncomingConnection(
        client: Socket,
        dir: File,
        onFileReceived: (String, File) -> Unit,
    ) {
        client.use { socket ->
            socket.receiveBufferSize = TCP_BUFFER_BYTES
            socket.soTimeout = 5_000 // short timeout during handshake to prevent slot exhaustion
            val inp = DataInputStream(BufferedInputStream(socket.getInputStream(), CHUNK_SIZE))
            val out = DataOutputStream(BufferedOutputStream(socket.getOutputStream()))

            val version = inp.readByte()
            if (version != PROTO_VERSION) {
                Log.w(TAG, "Rejected unsupported LAN protocol version: $version")
                return
            }
            val purpose = inp.readByte()
            val keys = performServerHandshake(inp, out, purpose) ?: return
            if (!keys.authenticated) {
                Log.w(TAG, "Rejected unauthenticated LAN peer")
                return
            }
            socket.soTimeout = TCP_READ_TIMEOUT_MS

            when (purpose) {
                FRAME_CONTROL -> {
                    val encLen = inp.readInt()
                    if (encLen in 1..65_536) {
                        val enc = ByteArray(encLen)
                        inp.readFully(enc)
                        val plain = decryptChunk(keys.rxKey, keys.rxIv, 0L, keys.transcriptHash, CHUNK_FLAG_FINAL, enc)
                        verifyAndExtractControlEnvelope(plain, keys.remotePeerId, identityProvider)?.let { verifiedPayload ->
                            onControlPacketCallback?.invoke(keys.remotePeerId, keys.authenticated, verifiedPayload)
                        }
                    }
                }
                FRAME_FILE -> handleIncomingEncryptedFile(inp, out, keys, dir, onFileReceived)
                else -> Log.w(TAG, "Unknown LAN frame purpose: $purpose")
            }
        }
    }

    private fun handleIncomingEncryptedFile(
        inp: DataInputStream,
        outStream: DataOutputStream,
        keys: HandshakeKeys,
        dir: File,
        onReceived: (String, File) -> Unit,
    ) {
        if (!keys.authenticated) return
        val transferId = UUID.randomUUID().toString()
        var sanitized = "nox_file.bin"
        var declaredSize = 0L
        var received = 0L
        var partFile: File? = null
        var locksAcquired = false
        try {
            val headerLen = inp.readInt()
            if (headerLen !in 16..4096) return
            val encHeader = ByteArray(headerLen)
            inp.readFully(encHeader)
            val headerPlain = decryptChunk(keys.rxKey, keys.rxIv, 0L, keys.transcriptHash, CHUNK_FLAG_HEADER, encHeader)
            val metaIn = DataInputStream(ByteArrayInputStream(headerPlain))
            val rawName = metaIn.readUTF()
            declaredSize = metaIn.readLong()
            if (declaredSize <= 0L || declaredSize > MAX_LAN_FILE_BYTES) return

            val availableBytes = runCatching { StatFs(dir.absolutePath).availableBytes }.getOrDefault(0L)
            if (availableBytes < declaredSize + 32L * 1024L * 1024L) return

            // Acquire WakeLock/WifiLock ONLY after authenticated header & disk budget are verified
            acquireTransferLocks()
            locksAcquired = true

            sanitized = File(rawName).name
                .replace(Regex("[\\\\/:*?\"<>|]"), "_")
                .trim('.')
                .take(120)
                .ifBlank { "nox_${System.currentTimeMillis()}.bin" }
            val uniqueName = "${System.currentTimeMillis()}_$sanitized"
            val canonicalDir = dir.canonicalFile
            val pf = File(canonicalDir, "$uniqueName.part").canonicalFile
            val finalFile = File(canonicalDir, uniqueName).canonicalFile
            if (pf.parentFile != canonicalDir || finalFile.parentFile != canonicalDir) return
            partFile = pf

            var chunkIndex = 1L
            var sawFinal = false
            var lastUiUpdate = 0L
            var lastWakeRenew = System.currentTimeMillis()

            FileOutputStream(pf).use { out ->
                while (true) {
                    val flag = inp.readByte()
                    if (flag == 0x7F.toByte()) break
                    if (sawFinal) {
                        throw IllegalStateException("Extra frame received after CHUNK_FLAG_FINAL")
                    }
                    if (flag != CHUNK_FLAG_DATA && flag != CHUNK_FLAG_FINAL) {
                        throw IllegalStateException("Unexpected chunk flag: $flag")
                    }
                    val cipherLen = inp.readInt()
                    if (cipherLen <= 16 || cipherLen > CHUNK_SIZE + 64) {
                        throw IllegalStateException("Invalid encrypted chunk size: $cipherLen")
                    }
                    val enc = ByteArray(cipherLen)
                    inp.readFully(enc)
                    val plain = decryptChunk(keys.rxKey, keys.rxIv, chunkIndex++, keys.transcriptHash, flag, enc)
                    if (plain.isEmpty()) {
                        throw IllegalStateException("Empty data chunk rejected")
                    }
                    out.write(plain)
                    received += plain.size
                    if (received > declaredSize) {
                        throw IllegalStateException("Received bytes exceed declared size")
                    }
                    if (flag == CHUNK_FLAG_FINAL) sawFinal = true
                    val now = System.currentTimeMillis()
                    if (now - lastWakeRenew >= 10 * 60 * 1000L) {
                        lastWakeRenew = now
                        renewWakeLockIfHeld()
                    }
                    if (now - lastUiUpdate >= 150L || received >= declaredSize) {
                        lastUiUpdate = now
                        updateTransfer(LanTransferProgress(transferId, sanitized, received, declaredSize, isOutgoing = false))
                    }
                }
            }
            if (sawFinal && received == declaredSize && pf.renameTo(finalFile)) {
                runCatching {
                    outStream.writeByte(0x06)
                    outStream.flush()
                }
                updateTransfer(LanTransferProgress(transferId, sanitized, received, declaredSize, isOutgoing = false, completed = true))
                onReceived(keys.remotePeerId, finalFile)
            } else {
                pf.delete()
                runCatching {
                    outStream.writeByte(0x15)
                    outStream.flush()
                }
                updateTransfer(LanTransferProgress(transferId, sanitized, received, declaredSize, isOutgoing = false, error = "Неполная передача"))
            }
        } catch (e: Exception) {
            partFile?.delete()
            Log.w(TAG, "LAN encrypted file receive failed: ${e.message}")
            updateTransfer(LanTransferProgress(transferId, sanitized, received, declaredSize, isOutgoing = false, error = e.message))
        } finally {
            if (locksAcquired) releaseTransferLocks()
        }
    }

    // MARK: - 1-RTT Ephemeral X25519 + Ed25519 + HKDF-SHA256 Handshake

    private fun performClientHandshake(
        inp: DataInputStream,
        out: DataOutputStream,
        purpose: Byte,
        targetPeerId: String,
    ): HandshakeKeys {
        val ephPriv = ByteArray(X25519.SCALAR_SIZE)
        val ephPub = ByteArray(X25519.POINT_SIZE)
        X25519.generatePrivateKey(secureRandom, ephPriv)
        X25519.generatePublicKey(ephPriv, 0, ephPub, 0)

        val nonceI = ByteArray(16).also { secureRandom.nextBytes(it) }
        val ts = System.currentTimeMillis()
        val idProv = identityProvider
        val myIdBytes = localPeerId.toByteArray(Charsets.UTF_8)

        val helloBody = ByteArrayOutputStream().use { bos ->
            DataOutputStream(bos).apply {
                writeByte(PROTO_VERSION.toInt())
                writeByte(purpose.toInt())
                writeShort(myIdBytes.size)
                write(myIdBytes)
                write(ephPub)
                write(nonceI)
                writeLong(ts)
                flush()
            }
            bos.toByteArray()
        }
        val sigI = idProv?.signEd25519("NOX_LAN_V3_I".toByteArray() + helloBody) ?: ByteArray(0)

        out.write(helloBody)
        out.writeShort(sigI.size)
        if (sigI.isNotEmpty()) out.write(sigI)
        out.flush()

        val peerIdLen = inp.readUnsignedShort()
        require(peerIdLen in 1..64) { "Invalid server peerId length" }
        val peerIdBytes = ByteArray(peerIdLen).also { inp.readFully(it) }
        val remotePeerId = peerIdBytes.toString(Charsets.UTF_8)
        val ephPubR = ByteArray(X25519.POINT_SIZE).also { inp.readFully(it) }
        val nonceR = ByteArray(16).also { inp.readFully(it) }
        val sigRLen = inp.readUnsignedShort()
        require(sigRLen in 0..128) { "Invalid server signature length" }
        val sigR = ByteArray(sigRLen).also { if (sigRLen > 0) inp.readFully(it) }

        val transcriptHash = MessageDigest.getInstance("SHA-256").run {
            update("NOX_LAN_V3_TR".toByteArray())
            update(helloBody)
            update(sigI)
            update(peerIdBytes)
            update(ephPubR)
            update(nonceR)
            digest()
        }

        // Fail-closed Ed25519 MITM verification: require known trusted signing key for expected target peer
        val trustedKey = idProv?.resolveTrustedSigningKey(targetPeerId)
            ?: throw SecurityException("Неизвестный LAN-пир: требуется подтверждённый ключ Ed25519")
        val okSig = sigR.size == 64 && idProv.verifyEd25519(sigR, "NOX_LAN_V3_R".toByteArray() + transcriptHash, trustedKey)
        require(okSig) { "LAN peer failed Ed25519 identity verification (possible MITM)" }
        val authenticated = true

        val shared = ByteArray(X25519.POINT_SIZE)
        try {
            val ok = X25519.calculateAgreement(ephPriv, 0, ephPubR, 0, shared, 0)
            require(ok && shared.any { it != 0.toByte() }) { "Invalid X25519 peer public key" }
            val (keyI2R, ivI2R, keyR2I, ivR2I) = deriveSessionKeys(shared, transcriptHash)
            return HandshakeKeys(remotePeerId, authenticated, transcriptHash, keyI2R, ivI2R, keyR2I, ivR2I)
        } finally {
            Arrays.fill(ephPriv, 0)
            Arrays.fill(shared, 0)
        }
    }

    private fun performServerHandshake(
        inp: DataInputStream,
        out: DataOutputStream,
        purpose: Byte,
    ): HandshakeKeys? {
        val peerIdLen = inp.readUnsignedShort()
        if (peerIdLen !in 1..64) return null
        val peerIdBytes = ByteArray(peerIdLen).also { inp.readFully(it) }
        val remotePeerId = peerIdBytes.toString(Charsets.UTF_8)
        val ephPubI = ByteArray(X25519.POINT_SIZE).also { inp.readFully(it) }
        val nonceI = ByteArray(16).also { inp.readFully(it) }
        val ts = inp.readLong()
        val nowMs = System.currentTimeMillis()
        if (kotlin.math.abs(nowMs - ts) > 120_000L) return null

        val sigILen = inp.readUnsignedShort()
        if (sigILen !in 0..128) return null
        val sigI = ByteArray(sigILen).also { if (sigILen > 0) inp.readFully(it) }

        val helloBody = ByteArrayOutputStream().use { bos ->
            DataOutputStream(bos).apply {
                writeByte(PROTO_VERSION.toInt())
                writeByte(purpose.toInt())
                writeShort(peerIdBytes.size)
                write(peerIdBytes)
                write(ephPubI)
                write(nonceI)
                writeLong(ts)
                flush()
            }
            bos.toByteArray()
        }

        val idProv = identityProvider ?: return null
        val trustedKey = idProv.resolveTrustedSigningKey(remotePeerId)
        if (trustedKey == null || sigI.size != 64 || !idProv.verifyEd25519(sigI, "NOX_LAN_V3_I".toByteArray() + helloBody, trustedKey)) {
            Log.w(TAG, "Rejected unauthenticated or forged LAN client")
            return null
        }

        // Record nonce ONLY AFTER Ed25519 authentication succeeds so unauthenticated LAN hosts
        // cannot poison or evict legitimate nonces from the replay cache.
        val nonceKey = "$remotePeerId:${nonceI.joinToString("") { "%02x".format(it) }}"
        val isReplay = synchronized(seenClientNonces) {
            val it = seenClientNonces.entries.iterator()
            while (it.hasNext()) {
                if (nowMs - it.next().value > 120_000L) it.remove()
            }
            if (seenClientNonces.containsKey(nonceKey)) {
                true
            } else {
                seenClientNonces[nonceKey] = nowMs
                false
            }
        }
        if (isReplay) {
            Log.w(TAG, "Rejected replayed LAN ClientHello nonce")
            return null
        }
        val authenticated = true

        val ephPrivR = ByteArray(X25519.SCALAR_SIZE)
        val ephPubR = ByteArray(X25519.POINT_SIZE)
        X25519.generatePrivateKey(secureRandom, ephPrivR)
        X25519.generatePublicKey(ephPrivR, 0, ephPubR, 0)
        val nonceR = ByteArray(16).also { secureRandom.nextBytes(it) }
        val myIdBytes = localPeerId.toByteArray(Charsets.UTF_8)

        val transcriptHash = MessageDigest.getInstance("SHA-256").run {
            update("NOX_LAN_V3_TR".toByteArray())
            update(helloBody)
            update(sigI)
            update(myIdBytes)
            update(ephPubR)
            update(nonceR)
            digest()
        }
        val sigR = idProv?.signEd25519("NOX_LAN_V3_R".toByteArray() + transcriptHash) ?: ByteArray(0)

        out.writeShort(myIdBytes.size)
        out.write(myIdBytes)
        out.write(ephPubR)
        out.write(nonceR)
        out.writeShort(sigR.size)
        if (sigR.isNotEmpty()) out.write(sigR)
        out.flush()

        val shared = ByteArray(X25519.POINT_SIZE)
        try {
            val ok = X25519.calculateAgreement(ephPrivR, 0, ephPubI, 0, shared, 0)
            if (!ok || shared.all { it == 0.toByte() }) return null
            val (keyI2R, ivI2R, keyR2I, ivR2I) = deriveSessionKeys(shared, transcriptHash)
            return HandshakeKeys(remotePeerId, authenticated, transcriptHash, keyR2I, ivR2I, keyI2R, ivI2R)
        } finally {
            Arrays.fill(ephPrivR, 0)
            Arrays.fill(shared, 0)
        }
    }

    private data class DerivedSession(
        val keyI2R: SecretKeySpec,
        val ivI2R: ByteArray,
        val keyR2I: SecretKeySpec,
        val ivR2I: ByteArray,
    )

    private fun deriveSessionKeys(shared: ByteArray, salt: ByteArray): DerivedSession {
        fun hkdf(info: String, len: Int): ByteArray {
            val gen = HKDFBytesGenerator(SHA256Digest())
            gen.init(HKDFParameters(shared, salt, info.toByteArray(Charsets.UTF_8)))
            return ByteArray(len).also { gen.generateBytes(it, 0, len) }
        }
        return DerivedSession(
            keyI2R = SecretKeySpec(hkdf("NOX_LAN_V3_KEY_I2R", 32), "AES"),
            ivI2R = hkdf("NOX_LAN_V3_IV_I2R", 12),
            keyR2I = SecretKeySpec(hkdf("NOX_LAN_V3_KEY_R2I", 32), "AES"),
            ivR2I = hkdf("NOX_LAN_V3_IV_R2I", 12),
        )
    }

    private fun buildSignedControlEnvelope(payload: ByteArray, idProv: LanIdentityProvider?): ByteArray? {
        val ts = System.currentTimeMillis()
        val body = ByteArrayOutputStream().use { bos ->
            DataOutputStream(bos).apply {
                writeLong(ts)
                writeInt(payload.size)
                write(payload)
                flush()
            }
            bos.toByteArray()
        }
        val sig = idProv?.signEd25519("NOX_CTRL_V1".toByteArray() + body)
        if (sig == null || sig.size != 64) return null
        return ByteArrayOutputStream().use { bos ->
            DataOutputStream(bos).apply {
                writeInt(body.size)
                write(body)
                writeShort(sig.size)
                if (sig.isNotEmpty()) write(sig)
                flush()
            }
            bos.toByteArray()
        }
    }

    private fun verifyAndExtractControlEnvelope(
        envelope: ByteArray,
        remotePeerId: String,
        idProv: LanIdentityProvider?,
    ): ByteArray? = runCatching {
        val inp = DataInputStream(ByteArrayInputStream(envelope))
        val bodyLen = inp.readInt()
        if (bodyLen !in 12..65_000) return null
        val body = ByteArray(bodyLen).also { inp.readFully(it) }
        val sigLen = inp.readUnsignedShort()
        val sig = ByteArray(sigLen).also { if (sigLen > 0) inp.readFully(it) }

        val trustedKey = idProv?.resolveTrustedSigningKey(remotePeerId) ?: return null
        if (sig.size != 64 || !idProv.verifyEd25519(sig, "NOX_CTRL_V1".toByteArray() + body, trustedKey)) {
            Log.w(TAG, "Rejected forged LAN control packet")
            return null
        }
        val bodyIn = DataInputStream(ByteArrayInputStream(body))
        val ts = bodyIn.readLong()
        if (kotlin.math.abs(System.currentTimeMillis() - ts) > 300_000L) return null
        val payloadLen = bodyIn.readInt()
        if (payloadLen !in 1..64_000) return null
        ByteArray(payloadLen).also { bodyIn.readFully(it) }
    }.getOrNull()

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
        _transfers.update { current ->
            val next = LinkedHashMap(current)
            next[progress.transferId] = progress
            while (next.size > 32) {
                val oldestKey = next.keys.firstOrNull() ?: break
                next.remove(oldestKey)
            }
            next
        }
    }

    private fun chunkNonce(baseNonce: ByteArray, index: Long): ByteArray {
        val nonce = baseNonce.copyOf(12)
        for (i in 0 until 8) {
            nonce[4 + i] = (nonce[4 + i].toInt() xor ((index ushr (56 - i * 8)) and 0xFF).toInt()).toByte()
        }
        return nonce
    }

    private fun chunkAad(transcriptHash: ByteArray, flag: Byte, index: Long): ByteArray =
        ByteBuffer.allocate(transcriptHash.size + 1 + 8)
            .put(transcriptHash)
            .put(flag)
            .putLong(index)
            .array()

    private fun encryptChunk(
        key: SecretKeySpec,
        baseNonce: ByteArray,
        index: Long,
        transcriptHash: ByteArray,
        flag: Byte,
        data: ByteArray,
        len: Int,
    ): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, chunkNonce(baseNonce, index)))
        cipher.updateAAD(chunkAad(transcriptHash, flag, index))
        return cipher.doFinal(data, 0, len)
    }

    private fun decryptChunk(
        key: SecretKeySpec,
        baseNonce: ByteArray,
        index: Long,
        transcriptHash: ByteArray,
        flag: Byte,
        data: ByteArray,
    ): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, chunkNonce(baseNonce, index)))
        cipher.updateAAD(chunkAad(transcriptHash, flag, index))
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
                if (resolveQueue.size < 64 && resolveQueue.none { it.serviceName == serviceInfo.serviceName }) {
                    resolveQueue.add(serviceInfo)
                }
                drainResolveQueue()
            }
            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                val lostHost = serviceInfo.host?.hostAddress
                _peers.update { list ->
                    list.filterNot {
                        it.serviceName == serviceInfo.serviceName &&
                            (lostHost == null || it.host == lostHost)
                    }
                }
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
                    val addr = info.host
                    val host = addr?.hostAddress
                    // Prevent mDNS SSRF/port-scan: accept only private RFC1918 / link-local / ULA LAN addresses
                    val isPrivateLan = addr != null &&
                        !addr.isLoopbackAddress &&
                        !addr.isMulticastAddress &&
                        !addr.isAnyLocalAddress &&
                        (addr.isSiteLocalAddress || addr.isLinkLocalAddress ||
                            (addr.address.size == 16 && (addr.address[0].toInt() and 0xFE) == 0xFC))
                    if (isPrivateLan && !host.isNullOrBlank() && info.port in 1024..65535) {
                        val pid = info.attributes["pid"]?.toString(Charsets.UTF_8)
                            ?: info.serviceName.substringAfterLast('-')
                        val peer = LanPeer(info.serviceName, pid, host, info.port)
                        _peers.update { list ->
                            val filtered = list.filterNot { it.serviceName == peer.serviceName && it.host == peer.host }
                            (filtered + peer).takeLast(32)
                        }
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
