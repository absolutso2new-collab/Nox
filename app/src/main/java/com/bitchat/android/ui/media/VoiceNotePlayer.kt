package com.bitchat.android.ui.media

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.bitchat.android.R
import com.bitchat.android.ui.LocalPaperBubbleStyle
import com.bitchat.android.ui.theme.LocalPaperPalette
import com.bitchat.android.ui.theme.PaperType
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * Stateless voice note row backed by the single process-wide [VoicePlaybackController].
 * Zero MediaPlayer allocation while scrolling LazyColumn; guarantees single-track playback & AudioFocus.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun VoiceNotePlayer(
    path: String,
    modifier: Modifier = Modifier,
    progressOverride: Float? = null,
    progressColor: Color? = null,
    onLongPress: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    // Scope collection to this note's path so playing one voice note doesn't recompose every other visible card 12.5x/sec.
    val playbackFlow = remember(path) {
        VoicePlaybackController.state
            .map { st -> if (st.activePath == path || st.errorPath == path) st else null }
            .distinctUntilChanged()
    }
    val playback by playbackFlow.collectAsState(initial = null)
    val isThisActive = playback?.activePath == path
    val isPlaying = isThisActive && (playback?.isPlaying == true)
    val isError = playback?.errorPath == path
    val progress = if (isThisActive) (playback?.progress ?: 0f) else 0f

    var durationMs by remember(path) { mutableStateOf(VoicePlaybackController.cachedDurationMs(path)) }
    LaunchedEffect(path) {
        if (durationMs <= 0) {
            VoicePlaybackController.probeDurationAsync(path) { ms ->
                durationMs = ms
            }
        }
    }
    val activeDuration = playback?.durationMs ?: 0
    val effectiveDurationMs = if (isThisActive && activeDuration > 0) activeDuration else durationMs

    val paper = LocalPaperBubbleStyle.current
    val palette = LocalPaperPalette.current
    val content = paper?.content ?: palette.ink
    val buttonFill = content
    val buttonIcon = paper?.container ?: palette.paper

    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        val controlsEnabled = progressOverride == null
        val playLabel = stringResource(if (isPlaying) R.string.cd_pause_voice else R.string.cd_play_voice)
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(buttonFill.copy(alpha = if (progressOverride != null) 0.35f else if (isError) 0.65f else 1f))
                .combinedClickable(
                    enabled = controlsEnabled,
                    role = Role.Button,
                    onClickLabel = playLabel,
                    onLongClick = onLongPress,
                ) {
                    VoicePlaybackController.togglePlay(context, path)
                }
                .semantics { contentDescription = playLabel },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                contentDescription = null,
                tint = buttonIcon,
                modifier = Modifier.size(20.dp),
            )
        }
        WaveformPreview(
            modifier = Modifier
                .height(28.dp)
                .weight(1f),
            path = path,
            sendProgress = progressOverride,
            playbackProgress = if (progressOverride == null) progress else null,
            sendingColor = progressColor ?: paper?.content ?: palette.action,
            onSeek = if (progressOverride == null && !isError) { pos -> VoicePlaybackController.seekTo(path, pos) } else null,
            onLongPress = onLongPress
        )
        val shownMs = if (isPlaying || progress in 0.001f..0.999f) {
            (effectiveDurationMs * progress).toInt()
        } else {
            effectiveDurationMs
        }
        val durText = if (effectiveDurationMs > 0) {
            String.format(java.util.Locale.ROOT, "%d:%02d", (shownMs / 1000) / 60, (shownMs / 1000) % 60)
        } else {
            "–:––"
        }
        Text(text = durText, style = PaperType.monoValue, color = paper?.muted ?: palette.inkMuted)
    }
}
