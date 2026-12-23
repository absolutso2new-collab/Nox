package com.bitchat.android.ui.media

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.bitchat.android.R
import com.bitchat.android.core.ui.component.paper.PaperCard
import com.bitchat.android.core.ui.component.paper.PaperElevation
import com.bitchat.android.core.ui.component.paper.PaperIcons
import com.bitchat.android.core.ui.component.paper.PaperShapes
import com.bitchat.android.ui.ComposerActionSurface
import com.bitchat.android.ui.ComposerIconSize
import com.bitchat.android.ui.theme.LocalPaperPalette

/**
 * Clean left-side paperclip trigger matching ComposerActionSurface (40dp) that opens a compact,
 * balanced 2x2 attachment grid anchored cleanly 8dp above the top of the composer pill.
 */
@Composable
fun MediaPickerOptions(
    modifier: Modifier = Modifier,
    anchorTopY: Int? = null,
    onImagePick: (() -> Unit)? = null,
    onVideoPick: (() -> Unit)? = null,
    onCameraPick: (() -> Unit)? = null,
    onFilePick: (() -> Unit)? = null,
) {
    var showOptions by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    val palette = LocalPaperPalette.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()

    val shadowPadPx = with(density) { 10.dp.roundToPx() }
    val gapPx = with(density) { 8.dp.roundToPx() }
    val pillInsetPx = with(density) { 6.dp.roundToPx() }
    val screenMarginPx = with(density) { 12.dp.roundToPx() }

    val positionProvider = remember(anchorTopY, shadowPadPx, gapPx, pillInsetPx, screenMarginPx) {
        object : PopupPositionProvider {
            override fun calculatePosition(
                anchorBounds: IntRect,
                windowSize: IntSize,
                layoutDirection: LayoutDirection,
                popupContentSize: IntSize,
            ): IntOffset {
                val cardTopAnchorY = anchorTopY ?: (anchorBounds.top - pillInsetPx)
                val visibleHeight = popupContentSize.height - shadowPadPx
                val y = (cardTopAnchorY - gapPx - visibleHeight).coerceAtLeast(screenMarginPx)
                val rawX = anchorBounds.left - pillInsetPx - shadowPadPx
                val maxX = (windowSize.width - popupContentSize.width - screenMarginPx + shadowPadPx)
                    .coerceAtLeast(screenMarginPx - shadowPadPx)
                val x = rawX.coerceIn(screenMarginPx - shadowPadPx, maxX)
                return IntOffset(x, y)
            }
        }
    }

    Box(modifier = modifier) {
        ComposerActionSurface(
            isActive = showOptions,
            isPressed = pressed,
            modifier = Modifier.clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClickLabel = stringResource(R.string.cd_pick_media),
                onClick = { showOptions = !showOptions },
            ),
        ) { tint ->
            Icon(
                imageVector = PaperIcons.Paperclip,
                contentDescription = stringResource(R.string.cd_pick_media),
                tint = tint,
                modifier = Modifier.size(ComposerIconSize),
            )
        }

        if (showOptions) {
            Popup(
                popupPositionProvider = positionProvider,
                onDismissRequest = { showOptions = false },
                properties = PopupProperties(focusable = true),
            ) {
                PaperCard(
                    shape = PaperShapes.CardSmall,
                    elevation = PaperElevation.Raised,
                    contentPadding = PaddingValues(8.dp),
                    modifier = Modifier
                        .padding(10.dp)
                        .width(224.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            onImagePick?.let { imagePick ->
                                AttachmentTile(
                                    icon = PaperIcons.Image,
                                    tint = palette.action,
                                    label = "Фото",
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        showOptions = false
                                        imagePick()
                                    }
                                )
                            }
                            onCameraPick?.let { cameraPick ->
                                AttachmentTile(
                                    icon = PaperIcons.Camera,
                                    tint = palette.accentOrange,
                                    label = "Камера",
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        showOptions = false
                                        cameraPick()
                                    }
                                )
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            onVideoPick?.let { videoPick ->
                                AttachmentTile(
                                    icon = PaperIcons.Video,
                                    tint = palette.accentPurple,
                                    label = "Видео",
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        showOptions = false
                                        videoPick()
                                    }
                                )
                            }
                            onFilePick?.let { filePick ->
                                AttachmentTile(
                                    icon = PaperIcons.File,
                                    tint = palette.accentGreen,
                                    label = "Без сжатия",
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        showOptions = false
                                        filePick()
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AttachmentTile(
    icon: ImageVector,
    tint: Color,
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val palette = LocalPaperPalette.current
    Column(
        modifier = modifier
            .height(64.dp)
            .clip(PaperShapes.Well)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterVertically),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(22.dp)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = palette.ink,
            textAlign = TextAlign.Center,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
