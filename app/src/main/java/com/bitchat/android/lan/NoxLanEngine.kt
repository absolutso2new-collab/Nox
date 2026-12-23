package com.bitchat.android.lan

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean

data class LanPeer(
    val serviceName: String,
    val host: String,
    val port: Int,
)

/**
 * Nox Wi-Fi LAN Engine:
 * - Zero-config peer discovery over local Wi-Fi (mDNS / NsdManager) without internet.
 * - High-speed direct TCP file transfer between Nox devices on the same Wi-Fi network.
 * - Low-latency peer-to-peer UDP voice calls (16 kHz mono PCM) over local Wi-Fi.
 */
class NoxLanEngine(private val context: Context) {
    companion object {
        private const val TAG = "NoxLanEngine"
        private const val SERVICE_TYPE = "_nox._tcp."
        const val VOICE_PORT = 47891
        private const val SAMPLE_RATE = 16000
        private const val FRAME_BYTES = 640 // 20 ms at 16 kHz, 16-bit mono
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val nsdManager: NsdManager? = context.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val _peers = MutableStateFlow<List<LanPeer>>(emptyList())
    val peers: StateFlow<List<LanPeer>> = _peers

    private val _inCall = MutableStateFlow(false)
    val inCall: StateFlow<Boolean> = _inCall

    private var fileServerSocket: ServerSocket? = null
    private var fileServerJob: Job? = null
    private var voiceJob: Job? = null
    private val voiceActive = AtomicBoolean(false)
    private var registrationListener: NsdManager.RegistrationListener? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null

    fun start(
        displayName: String,
        incomingDir: File,
        onFileReceived: (File) -> Unit = {},
    ) {
        stop()
        incomingDir.mkdirs()
        fileServerJob = scope.launch {
            try {
                val server = ServerSocket(0)
                fileServerSocket = server
                registerService(displayName, server.localPort)
                startDiscovery()
                while (isActive && !server.isClosed) {
                    val client = server.accept()
                    launch { handleIncomingFile(client, incomingDir, onFileReceived) }
                }
            } catch (e: Exception) {
                Log.w(TAG, "LAN file server stopped: ${e.message}")
            }
        }
    }

    fun stop() {
        stopVoiceCall()
        runCatching { registrationListener?.let { nsdManager?.unregisterService(it) } }
        runCatching { discoveryListener?.let { nsdManager?.stopServiceDiscovery(it) } }
        registrationListener = null
        discoveryListener = null
        runCatching { fileServerSocket?.close() }
        fileServerSocket = null
        fileServerJob?.cancel()
        fileServerJob = null
    }

    fun sendFile(peer: LanPeer, file: File, onProgress: (Float) -> Unit = {}, onDone: (Result<Unit>) -> Unit = {}) {
        scope.launch {
            val result = runCatching {
                Socket(peer.host, peer.port).use { socket ->
                    val out = DataOutputStream(BufferedOutputStream(socket.getOutputStream()))
                    out.writeUTF(file.name)
                    out.writeLong(file.length())
                    val total = file.length().coerceAtLeast(1L)
                    var sent = 0L
                    val buf = ByteArray(64 * 1024)
                    file.inputStream().use { input ->
                        while (true) {
                            val read = input.read(buf)
                            if (read <= 0) break
                            out.write(buf, 0, read)
                            sent += read
                            onProgress(sent.toFloat() / total.toFloat())
                        }
                    }
                    out.flush()
                }
            }
            onDone(result)
        }
    }

    @SuppressLint("MissingPermission")
    fun startVoiceCall(remoteHost: String, remotePort: Int = VOICE_PORT) {
        if (!voiceActive.compareAndSet(false, true)) return
        _inCall.value = true
        voiceJob = scope.launch {
            val socket = DatagramSocket(VOICE_PORT)
            val remoteAddr = InetAddress.getByName(remoteHost)
            val minRec = AudioRecord.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            ).coerceAtLeast(FRAME_BYTES * 2)
            val minPlay = AudioTrack.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            ).coerceAtLeast(FRAME_BYTES * 2)

            val recorder = AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minRec,
            )
            val player = AudioTrack.Builder()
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

            try {
                recorder.startRecording()
                player.play()
                val txJob = launch {
                    val buf = ByteArray(FRAME_BYTES)
                    while (isActive && voiceActive.get()) {
                        val n = recorder.read(buf, 0, buf.size)
                        if (n > 0) {
                            socket.send(DatagramPacket(buf, n, remoteAddr, remotePort))
                        }
                    }
                }
                val rxBuf = ByteArray(FRAME_BYTES * 2)
                while (isActive && voiceActive.get()) {
                    val pkt = DatagramPacket(rxBuf, rxBuf.size)
                    socket.receive(pkt)
                    if (pkt.length > 0) {
                        player.write(pkt.data, 0, pkt.length)
                    }
                }
                txJob.cancel()
            } catch (e: Exception) {
                Log.w(TAG, "LAN voice call ended: ${e.message}")
            } finally {
                runCatching { recorder.stop(); recorder.release() }
                runCatching { player.stop(); player.release() }
                runCatching { socket.close() }
                voiceActive.set(false)
                _inCall.value = false
            }
        }
    }

    fun stopVoiceCall() {
        voiceActive.set(false)
        _inCall.value = false
        voiceJob?.cancel()
        voiceJob = null
    }

    private fun handleIncomingFile(client: Socket, dir: File, onReceived: (File) -> Unit) {
        client.use { socket ->
            val inp = DataInputStream(BufferedInputStream(socket.getInputStream()))
            val safeName = File(inp.readUTF()).name.ifBlank { "nox_${System.currentTimeMillis()}.bin" }
            val size = inp.readLong().coerceAtLeast(0L)
            val target = File(dir, safeName)
            var remaining = size
            val buf = ByteArray(64 * 1024)
            target.outputStream().use { out ->
                while (remaining > 0) {
                    val toRead = minOf(buf.size.toLong(), remaining).toInt()
                    val n = inp.read(buf, 0, toRead)
                    if (n <= 0) break
                    out.write(buf, 0, n)
                    remaining -= n
                }
            }
            onReceived(target)
        }
    }

    private fun registerService(displayName: String, port: Int) {
        val info = NsdServiceInfo().apply {
            serviceName = "Nox-$displayName"
            serviceType = SERVICE_TYPE
            setPort(port)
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
            override fun onServiceFound(service: NsdServiceInfo) {
                if (!service.serviceType.contains("_nox")) return
                nsdManager?.resolveService(service, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
                    override fun onServiceResolved(info: NsdServiceInfo) {
                        val host = info.host?.hostAddress ?: return
                        val peer = LanPeer(info.serviceName, host, info.port)
                        _peers.value = (_peers.value.filterNot { it.serviceName == peer.serviceName } + peer)
                    }
                })
            }

            override fun onServiceLost(service: NsdServiceInfo) {
                _peers.value = _peers.value.filterNot { it.serviceName == service.serviceName }
            }

            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
        }
        discoveryListener = listener
        runCatching { nsdManager?.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener) }
    }
}
