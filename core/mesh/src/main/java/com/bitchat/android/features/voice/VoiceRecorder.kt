
package com.bitchat.android.features.voice

import android.content.Context
import android.media.MediaRecorder
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Simple MediaRecorder wrapper that records to M4A (AAC) for wide compatibility.
 * The resulting file has MIME audio/mp4.
 */
class VoiceRecorder(
    private val context: Context,
    private val liveTarget: LiveVoiceTarget? = null,
    private val burstID: ByteArray? = null
) {
    companion object { private const val TAG = "VoiceRecorder" }

    private var recorder: MediaRecorder? = null
    private var liveCapture: LiveVoiceCapture? = null
    private val _amplitude = MutableStateFlow(0)
    val amplitude: StateFlow<Int> = _amplitude.asStateFlow()

    private var outFile: File? = null
    private var startedAtMs: Long = 0L

    var burstIDHex: String? = null
        private set

    var lastDurationMs: Long = 0L
        private set

    var streamedLiveOverMesh: Boolean = false
        private set

    val isLive: Boolean
        get() = liveCapture != null && streamedLiveOverMesh

    fun start(): File? {
        stop() // ensure previous session closed
        burstIDHex = null
        lastDurationMs = 0L
        streamedLiveOverMesh = false
        startedAtMs = 0L

        val validBurstID = burstID?.takeIf { it.size == VoiceBurstPacket.BURST_ID_SIZE }
        if (liveTarget != null) {
            val effectiveBurstID = validBurstID?.copyOf() ?: VoiceBurstPacket.makeBurstID()
            val directory = File(context.filesDir, "voicenotes/outgoing")
            val capture = LiveVoiceCapture(directory, liveTarget, effectiveBurstID)
            val liveFile = capture.start()
            if (liveFile != null) {
                liveCapture = capture
                outFile = liveFile
                burstIDHex = VoiceBurstPacket.burstIDHex(effectiveBurstID)
                streamedLiveOverMesh = true
                startedAtMs = System.currentTimeMillis()
                return liveFile
            }
            return startClassic(validBurstID)
        }
        if (validBurstID != null) {
            val effectiveBurstID = validBurstID.copyOf()
            val directory = File(context.filesDir, "voicenotes/outgoing")
            val capture = LiveVoiceCapture(directory, LiveVoiceTarget { }, effectiveBurstID)
            val liveFile = capture.start()
            if (liveFile != null) {
                liveCapture = capture
                outFile = liveFile
                burstIDHex = VoiceBurstPacket.burstIDHex(effectiveBurstID)
                streamedLiveOverMesh = false
                startedAtMs = System.currentTimeMillis()
                return liveFile
            }
            return startClassic(effectiveBurstID)
        }
        return startClassic(null)
    }

    private fun startClassic(classicBurstID: ByteArray?): File? {
        return try {
            val dir = File(context.filesDir, "voicenotes/outgoing").apply { mkdirs() }
            val hex = classicBurstID
                ?.takeIf { it.size == VoiceBurstPacket.BURST_ID_SIZE }
                ?.let(VoiceBurstPacket::burstIDHex)
            val name = if (hex != null) {
                "voice_$hex.m4a"
            } else {
                val rand = java.util.UUID.randomUUID().toString().replace("-", "").take(12)
                "voice_$rand.m4a"
            }
            val file = File(dir, name)
            // Fallback ladder: 48kHz/64kbps VOICE_RECOGNITION -> MIC 48k/64k -> MIC 44.1k/48k -> MIC 16k/24k
            val profiles = listOf(
                Triple(MediaRecorder.AudioSource.VOICE_RECOGNITION, 48_000, 64_000),
                Triple(MediaRecorder.AudioSource.MIC, 48_000, 64_000),
                Triple(MediaRecorder.AudioSource.MIC, 44_100, 48_000),
                Triple(MediaRecorder.AudioSource.MIC, 16_000, 24_000),
            )
            var startedRec: MediaRecorder? = null
            var lastErr: Exception? = null
            for ((src, rate, bitrate) in profiles) {
                var rec: MediaRecorder? = null
                try {
                    rec = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                        MediaRecorder(context)
                    } else {
                        @Suppress("DEPRECATION")
                        MediaRecorder()
                    }
                    rec.setAudioSource(src)
                    rec.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                    rec.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                    rec.setAudioChannels(1)
                    rec.setAudioSamplingRate(rate)
                    rec.setAudioEncodingBitRate(bitrate)
                    rec.setOutputFile(file.absolutePath)
                    rec.prepare()
                    rec.start()
                    startedRec = rec
                    break
                } catch (err: Exception) {
                    lastErr = err
                    runCatching { rec?.reset(); rec?.release() }
                    runCatching { file.delete() }
                }
            }
            if (startedRec == null) throw (lastErr ?: IllegalStateException("No audio profile succeeded"))
            recorder = startedRec
            outFile = file
            burstIDHex = hex
            streamedLiveOverMesh = false
            startedAtMs = System.currentTimeMillis()
            file
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start recording: ${e.message}")
            null
        }
    }

    fun pollAmplitude(): Int {
        return try {
            val amp = liveCapture?.pollAmplitude() ?: recorder?.maxAmplitude ?: 0
            _amplitude.value = amp
            amp
        } catch (_: Exception) { 0 }
    }

    fun stop(canceled: Boolean = false): File? {
        liveCapture?.let { capture ->
            val file = capture.stop(canceled)
            val elapsedMs = if (startedAtMs > 0L) {
                (System.currentTimeMillis() - startedAtMs).coerceAtLeast(0L)
            } else 0L
            lastDurationMs = if (file != null && !canceled) {
                capture.lastDurationMs.takeIf { it > 0L } ?: elapsedMs
            } else 0L
            liveCapture = null
            outFile = null
            startedAtMs = 0L
            return file
        }
        var stopSucceeded = true
        try {
            recorder?.apply {
                try { stop() } catch (_: Exception) { stopSucceeded = false }
                try { reset() } catch (_: Exception) {}
                try { release() } catch (_: Exception) {}
            }
        } catch (_: Exception) {
            stopSucceeded = false
        }
        val f = outFile
        val elapsedMs = if (startedAtMs > 0L) {
            (System.currentTimeMillis() - startedAtMs).coerceAtLeast(0L)
        } else 0L
        recorder = null
        outFile = null
        startedAtMs = 0L
        if (canceled || !stopSucceeded || elapsedMs < 350L || f == null || !f.isFile || f.length() < 64L) {
            lastDurationMs = 0L
            runCatching { f?.delete() }
            return null
        }
        lastDurationMs = elapsedMs
        return f
    }
}
