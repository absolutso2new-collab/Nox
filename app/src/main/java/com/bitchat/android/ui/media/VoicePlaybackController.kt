package com.bitchat.android.ui.media

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.os.Build
import android.util.LruCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong

data class VoicePlaybackState(
    val activePath: String? = null,
    val isPlaying: Boolean = false,
    val progress: Float = 0f,
    val durationMs: Int = 0,
    val errorPath: String? = null,
)

/**
 * Single process-wide voice note player:
 * - Lazy MediaPlayer creation ONLY on Play (zero decoder/FD leaks while scrolling LazyColumn).
 * - Guarantees only one voice note plays at a time.
 * - Proper AudioAttributes (SPEECH) + AudioFocus management.
 */
object VoicePlaybackController {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val durationCache = LruCache<String, Int>(256)
    private val lock = Any()

    private val _state = MutableStateFlow(VoicePlaybackState())
    val state: StateFlow<VoicePlaybackState> = _state

    private val sessionSeq = AtomicLong(0L)
    private var player: MediaPlayer? = null
    private var progressJob: Job? = null
    private var audioManager: AudioManager? = null
    private var focusRequest: AudioFocusRequest? = null

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
            pause()
        }
    }

    fun cachedDurationMs(path: String): Int = durationCache.get(path) ?: 0

    fun probeDurationAsync(path: String, onDuration: (Int) -> Unit) {
        val cached = durationCache.get(path)
        if (cached != null && cached > 0) {
            onDuration(cached)
            return
        }
        scope.launch {
            val ms = runCatching {
                val mmr = MediaMetadataRetriever()
                try {
                    mmr.setDataSource(path)
                    mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toIntOrNull() ?: 0
                } finally {
                    runCatching { mmr.release() }
                }
            }.getOrDefault(0)
            if (ms > 0) {
                durationCache.put(path, ms)
                withContext(Dispatchers.Main.immediate) {
                    onDuration(ms)
                }
            }
        }
    }

    fun togglePlay(context: Context, path: String) {
        val action = synchronized(lock) {
            val cur = _state.value
            if (cur.activePath == path && player != null) {
                if (cur.isPlaying) 1 else 2
            } else {
                0
            }
        }
        when (action) {
            1 -> pause()
            2 -> resume(context)
            else -> startNew(context.applicationContext, path)
        }
    }

    fun seekTo(path: String, fraction: Float) {
        val clamped = fraction.coerceIn(0f, 1f)
        synchronized(lock) {
            if (_state.value.activePath == path && player != null) {
                val dur = _state.value.durationMs
                if (dur > 0) {
                    runCatching { player?.seekTo((dur * clamped).toInt()) }
                    _state.value = _state.value.copy(progress = clamped)
                }
            }
        }
    }

    fun pause() {
        synchronized(lock) {
            runCatching { if (player?.isPlaying == true) player?.pause() }
            progressJob?.cancel()
            abandonFocus()
            _state.value = _state.value.copy(isPlaying = false)
        }
    }

    fun stopAll() {
        sessionSeq.incrementAndGet()
        synchronized(lock) {
            progressJob?.cancel()
            val old = player
            player = null
            abandonFocus()
            _state.value = VoicePlaybackState()
            if (old != null) {
                scope.launch { runCatching { old.release() } }
            }
        }
    }

    fun clearAllForPanic() {
        stopAll()
        durationCache.evictAll()
    }

    private fun resume(context: Context) {
        synchronized(lock) {
            val p = player ?: return
            requestFocus(context.applicationContext)
            if (runCatching { p.start() }.isSuccess) {
                _state.value = _state.value.copy(isPlaying = true)
                startProgressTicker()
            } else {
                abandonFocus()
                _state.value = _state.value.copy(isPlaying = false, errorPath = _state.value.activePath)
            }
        }
    }

    private fun startNew(appContext: Context, path: String) {
        val mySeq = sessionSeq.incrementAndGet()
        scope.launch {
            val old: MediaPlayer?
            synchronized(lock) {
                progressJob?.cancel()
                old = player
                player = null
            }
            runCatching { old?.release() }

            val created = runCatching {
                MediaPlayer().apply {
                    setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    setDataSource(path)
                    prepare()
                }
            }.getOrNull()

            if (created == null) {
                if (sessionSeq.get() == mySeq) {
                    _state.value = VoicePlaybackState(activePath = path, errorPath = path)
                }
                return@launch
            }

            if (sessionSeq.get() != mySeq) {
                runCatching { created.release() }
                return@launch
            }

            val dur = runCatching { created.duration }.getOrDefault(0).coerceAtLeast(1)
            durationCache.put(path, dur)

            created.setOnCompletionListener {
                synchronized(lock) {
                    if (player !== created) return@synchronized
                    progressJob?.cancel()
                    abandonFocus()
                    runCatching { created.seekTo(0) }
                    _state.value = _state.value.copy(isPlaying = false, progress = 0f)
                }
            }
            created.setOnErrorListener { _, _, _ ->
                synchronized(lock) {
                    if (player !== created) return@setOnErrorListener true
                    progressJob?.cancel()
                    player = null
                    abandonFocus()
                    _state.value = VoicePlaybackState(activePath = path, errorPath = path)
                }
                scope.launch { runCatching { created.release() } }
                true
            }

            var stalePlayerToRelease: MediaPlayer? = null
            synchronized(lock) {
                if (sessionSeq.get() != mySeq) {
                    stalePlayerToRelease = created
                } else {
                    val prev = player
                    if (prev != null && prev !== created) {
                        stalePlayerToRelease = prev
                    }
                    player = created
                    requestFocus(appContext)
                    val startedOk = runCatching { created.start() }.isSuccess
                    if (startedOk) {
                        _state.value = VoicePlaybackState(
                            activePath = path,
                            isPlaying = true,
                            progress = 0f,
                            durationMs = dur,
                        )
                        startProgressTicker()
                    } else {
                        player = null
                        stalePlayerToRelease = created
                        abandonFocus()
                        _state.value = VoicePlaybackState(activePath = path, errorPath = path)
                    }
                }
            }
            stalePlayerToRelease?.let { runCatching { it.release() } }
        }
    }

    private fun startProgressTicker() {
        progressJob?.cancel()
        val mySeq = sessionSeq.get()
        progressJob = scope.launch {
            while (isActive) {
                val snap = synchronized(lock) {
                    if (sessionSeq.get() != mySeq) return@synchronized null
                    val p = player ?: return@synchronized null
                    val cur = _state.value
                    if (!cur.isPlaying) return@synchronized null
                    val playing = runCatching { p.isPlaying }.getOrDefault(false)
                    if (!playing) return@synchronized Pair(false, cur.progress)
                    val dur = cur.durationMs.coerceAtLeast(1)
                    val pos = runCatching { p.currentPosition }.getOrDefault(0)
                    Pair(true, (pos.toFloat() / dur.toFloat()).coerceIn(0f, 1f))
                } ?: break
                if (snap.first) {
                    _state.value = _state.value.copy(progress = snap.second)
                }
                delay(80L)
            }
        }
    }

    private fun requestFocus(appContext: Context) {
        val am = audioManager ?: (appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager).also { audioManager = it } ?: return
        abandonFocus()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setOnAudioFocusChangeListener(focusListener)
                .build()
            focusRequest = req
            runCatching { am.requestAudioFocus(req) }
        } else {
            @Suppress("DEPRECATION")
            runCatching { am.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT) }
        }
    }

    private fun abandonFocus() {
        val am = audioManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focusRequest?.let { runCatching { am.abandonAudioFocusRequest(it) } }
            focusRequest = null
        } else {
            @Suppress("DEPRECATION")
            runCatching { am.abandonAudioFocus(focusListener) }
        }
    }
}
