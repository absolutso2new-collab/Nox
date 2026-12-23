package com.bitchat.android.ui

import androidx.compose.ui.unit.Density
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.bitchat.android.R
import com.bitchat.android.core.ui.component.paper.MonoLabel
import com.bitchat.android.core.ui.component.paper.PaperDot
import com.bitchat.android.core.ui.component.paper.PaperIcons
import com.bitchat.android.core.ui.component.paper.PaperShapes
import com.bitchat.android.groups.GroupMember
import com.bitchat.android.ui.theme.BitchatFontFamily
import com.bitchat.android.ui.theme.BitchatMotion
import com.bitchat.android.ui.theme.LocalPaperPalette
import com.bitchat.android.ui.theme.PaperPalette
import com.bitchat.android.ui.theme.colorForPeer
import java.text.BreakIterator

internal val PeerAvatarBadgeSize = 18.dp
internal val PeerAvatarSize = 44.dp
private val PeerAvatarDiscSize = 40.dp
private val PeerAvatarStarSize = 17.dp
private val PeerAvatarVerifiedSize = 17.dp
private val GroupAvatarShape = RoundedCornerShape(percent = 30)
private const val MOSAIC_MEMBERS = 4
private const val MAX_MARK_SCALE = 1.5f

/**
 * A peer's avatar: a soft paper disc washed in the peer's identity hue with their initial set in
 * that hue. Offline peers drop to a plain sunken disc so they read as inactive at a glance.
 *
 * Status marks sit on small card-coloured buttons around the disc: the transport [badge] at the
 * bottom end, a favourite star at the top end and the verified seal at the top start. They grow with
 * the avatar up to [MAX_MARK_SCALE].
 */
@Composable
internal fun PeerAvatar(
    name: String,
    color: Color,
    modifier: Modifier = Modifier,
    size: Dp = PeerAvatarSize,
    isFavorite: Boolean = false,
    theyFavoritedUs: Boolean = false,
    isVerified: Boolean = false,
    isOffline: Boolean = false,
    badge: (@Composable () -> Unit)? = null
) {
    val palette = LocalPaperPalette.current
    // Offline peers render their badges without accent colours, matching the greyed avatar.
    val starTint = if (isOffline) palette.inkFaint else palette.accentOrange
    val verifiedTint = if (isOffline) palette.inkFaint else palette.accentGreen
    val discBrush = remember(color, name, isOffline, palette.isDark) {
        if (isOffline) {
            androidx.compose.ui.graphics.SolidColor(palette.sunken)
        } else {
            val hash = name.hashCode()
            val top = color.copy(
                red = (color.red * 1.18f).coerceAtMost(1f),
                green = (color.green * 1.12f).coerceAtMost(1f),
                blue = (color.blue * 1.22f).coerceAtMost(1f),
                alpha = 1f
            )
            val bottom = color.copy(
                red = (color.red * 0.62f).coerceAtLeast(0.05f),
                green = (color.green * 0.58f).coerceAtLeast(0.05f),
                blue = (color.blue * 0.72f).coerceAtLeast(0.08f),
                alpha = 1f
            )
            if ((hash and 1) == 0) {
                androidx.compose.ui.graphics.Brush.linearGradient(listOf(top, bottom))
            } else {
                androidx.compose.ui.graphics.Brush.verticalGradient(listOf(top, bottom))
            }
        }
    }
    val initialColor = if (isOffline) palette.inkFaint else Color.White

    Box(
        modifier = modifier.size(size),
        contentAlignment = Alignment.Center
    ) {
        val discSize = size - (PeerAvatarSize - PeerAvatarDiscSize)
        Box(
            modifier = Modifier
                .size(discSize)
                .clip(CircleShape)
                .background(discBrush),
            contentAlignment = Alignment.Center
        ) {
            if (!isOffline) {
                androidx.compose.foundation.Canvas(modifier = Modifier.matchParentSize()) {
                    val h = name.hashCode()
                    val cx = if ((h and 2) == 0) this.size.width * 0.25f else this.size.width * 0.78f
                    drawCircle(
                        color = Color.White.copy(alpha = 0.14f),
                        radius = this.size.minDimension * 0.42f,
                        center = androidx.compose.ui.geometry.Offset(cx, this.size.height * 0.22f)
                    )
                }
            }
            AvatarInitial(name = name, color = initialColor, size = discSize)
        }

        val density = LocalDensity.current
        val markScale = (size / PeerAvatarSize).coerceAtMost(MAX_MARK_SCALE)
        CompositionLocalProvider(
            LocalDensity provides Density(density.density * markScale, density.fontScale)
        ) {
            if (badge != null) {
                AvatarMark(size = PeerAvatarBadgeSize, modifier = Modifier.align(Alignment.BottomEnd)) {
                    badge()
                }
            }

            if (isFavorite || theyFavoritedUs) {
                AvatarMark(size = PeerAvatarStarSize, modifier = Modifier.align(Alignment.TopEnd)) {
                    Icon(
                        painter = painterResource(
                            if (isFavorite) R.drawable.ic_spec_star_filled else R.drawable.ic_spec_star
                        ),
                        contentDescription = stringResource(
                            if (isFavorite) R.string.cd_favorite else R.string.cd_favorited_you
                        ),
                        modifier = Modifier.size(11.dp),
                        tint = starTint
                    )
                }
            }

            if (isVerified) {
                AvatarMark(size = PeerAvatarVerifiedSize, modifier = Modifier.align(Alignment.TopStart)) {
                    Icon(
                        imageVector = Icons.Filled.Verified,
                        contentDescription = stringResource(R.string.fingerprint_verified_label),
                        modifier = Modifier.size(13.dp),
                        tint = verifiedTint
                    )
                }
            }
        }
    }
}

/** Your own avatar: a plain disc in the orange that marks you everywhere, without status marks. */
@Composable
internal fun OwnAvatar(name: String, size: Dp, modifier: Modifier = Modifier) {
    val palette = LocalPaperPalette.current
    Box(
        modifier = modifier
            .size(size)
            .background(avatarWash(palette.accentOrange, palette), CircleShape),
        contentAlignment = Alignment.Center
    ) {
        AvatarInitial(name = name, color = palette.accentOrange, size = size)
    }
}

/** One member in the mosaic of a group. */
@Immutable
internal data class AvatarMember(val name: String, val color: Color)

/**
 * A private group: a mosaic of its [members], of whom the first four fit. Its rounded square sets
 * it apart from people wherever the two are mixed. With fewer than two members it shows the initial
 * of [name], and a people glyph while that is blank.
 */
@Composable
internal fun GroupAvatar(
    name: String,
    color: Color,
    modifier: Modifier = Modifier,
    members: List<AvatarMember> = emptyList(),
    size: Dp = PeerAvatarDiscSize
) {
    if (members.size >= 2) {
        GroupMosaic(members.take(MOSAIC_MEMBERS), size, modifier)
        return
    }
    val palette = LocalPaperPalette.current
    Box(
        modifier = modifier
            .size(size)
            .background(avatarWash(color, palette), GroupAvatarShape),
        contentAlignment = Alignment.Center
    ) {
        if (name.isBlank()) {
            Icon(
                imageVector = PaperIcons.Users,
                contentDescription = null,
                modifier = Modifier.size(size * 0.45f),
                tint = color
            )
        } else {
            AvatarInitial(name = name, color = color, size = size)
        }
    }
}

/** Two members side by side, a third across the bottom, or four in a square. */
@Composable
private fun GroupMosaic(members: List<AvatarMember>, size: Dp, modifier: Modifier) {
    val palette = LocalPaperPalette.current
    val gap = size / 24
    Column(
        modifier = modifier
            .size(size)
            .clip(GroupAvatarShape),
        verticalArrangement = Arrangement.spacedBy(gap)
    ) {
        members.chunked(2).forEach { row ->
            Row(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(gap)
            ) {
                row.forEach { member ->
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .background(avatarWash(member.color, palette)),
                        contentAlignment = Alignment.Center
                    ) {
                        AvatarInitial(member.name, member.color, size * 0.6f)
                    }
                }
            }
        }
    }
}

/** An identity colour thinned to a wash on the card. */
private fun avatarWash(color: Color, palette: PaperPalette): Color =
    color.copy(alpha = if (palette.isDark) 0.24f else 0.14f).compositeOver(palette.card)

@Composable
private fun AvatarInitial(name: String, color: Color, size: Dp) {
    val initial = remember(name) { avatarInitial(name) }
    // Tied to the disc rather than to the font scale, which would push it out of the avatar.
    val fontSize = with(LocalDensity.current) { (size * 0.4f).toSp() }
    Text(
        text = initial,
        style = MaterialTheme.typography.titleMedium.copy(
            fontWeight = FontWeight.SemiBold,
            fontSize = fontSize,
            lineHeight = fontSize
        ),
        color = color,
        maxLines = 1,
        // A picture, not text: the name stands next to it.
        modifier = Modifier.clearAndSetSemantics {}
    )
}

/**
 * Who stands for a group in its avatar. We come last, because the others tell more about which
 * group it is, and in the orange that marks us everywhere else.
 */
internal fun groupAvatarMembers(
    members: List<GroupMember>,
    myFingerprint: String,
    palette: PaperPalette
): List<AvatarMember> {
    val (own, others) = members.partition { it.fingerprint == myFingerprint }
    return others.map { AvatarMember(it.nickname, groupMemberColor(it.fingerprint, palette)) } +
        own.map { AvatarMember(it.nickname, palette.accentOrange) }
}

/** The colour a member has in the group's chat. */
internal fun groupMemberColor(fingerprint: String, palette: PaperPalette): Color =
    colorForPeer(PeerIdentity.fingerprint(fingerprint), palette)

/** 1-2 initials (e.g. "Alex Kim" -> "AK") or leading grapheme/emoji, Telegram-style. */
internal fun avatarInitial(name: String): String {
    val trimmed = name.trim().removePrefix("@")
    if (trimmed.isEmpty()) return "#"
    val parts = trimmed.split(Regex("[\\s._-]+")).filter { it.isNotBlank() }
    if (parts.size >= 2) {
        val first = firstGrapheme(parts[0])
        val second = firstGrapheme(parts[1])
        if (first.length == 1 && second.length == 1 && first[0].isLetterOrDigit() && second[0].isLetterOrDigit()) {
            return (first + second).uppercase()
        }
    }
    return firstGrapheme(trimmed).uppercase()
}

private fun firstGrapheme(text: String): String {
    val boundaries = BreakIterator.getCharacterInstance()
    boundaries.setText(text)
    boundaries.first()
    val end = boundaries.next()
    return text.substring(0, if (end == BreakIterator.DONE) text.length else end)
}

/** A small card-coloured button that holds one status glyph on the edge of an avatar. */
@Composable
private fun AvatarMark(
    size: Dp,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val palette = LocalPaperPalette.current
    Box(
        modifier = modifier
            .size(size)
            .background(palette.card, CircleShape)
            .then(
                if (palette.isDark) Modifier.border(1.dp, palette.hairline, CircleShape) else Modifier
            ),
        contentAlignment = Alignment.Center,
        content = content
    )
}

/**
 * Unread count on a conversation, peer or channel: a small orange pill (orange is reserved for
 * things addressed to you), or a plain sunken one when [isQuiet], for muted ones. Scales and fades in and out so a badge appearing while the sheet is
 * open is noticed, and one clearing does not just blink away.
 */
@Composable
internal fun PeerUnreadBadge(
    count: Int,
    modifier: Modifier = Modifier,
    isQuiet: Boolean = false
) {
    val palette = LocalPaperPalette.current
    AnimatedVisibility(
        visible = count > 0,
        enter = fadeIn(tween(BitchatMotion.STANDARD_MS)) +
            scaleIn(
                initialScale = 0.5f,
                animationSpec = tween(BitchatMotion.STANDARD_MS, easing = FastOutSlowInEasing)
            ),
        exit = fadeOut(tween(BitchatMotion.QUICK_MS)) +
            scaleOut(
                targetScale = 0.5f,
                animationSpec = tween(BitchatMotion.QUICK_MS, easing = FastOutSlowInEasing)
            ),
        modifier = modifier
    ) {
        Box(
            modifier = Modifier
                .defaultMinSize(minWidth = 20.dp, minHeight = 20.dp)
                .background(if (isQuiet) palette.sunken else palette.accentOrange, PaperShapes.Pill)
                .padding(horizontal = 6.dp),
            contentAlignment = Alignment.Center
        ) {
            AnimatedCountLabel(
                count = count,
                text = if (count > 99) "99+" else count.toString(),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                fontFamily = BitchatFontFamily,
                color = if (isQuiet) palette.inkMuted else palette.onAccentOrange
            )
        }
    }
}

/**
 * A whispered presence line under a name: a status dot and a mono label (`DIRECT BLUETOOTH`).
 *
 * Purely visual. The same facts are announced by the avatar badge or the row description, so this
 * line is hidden from accessibility services to avoid reading them twice.
 */
@Composable
internal fun PeerPresenceLabel(
    text: String,
    dotColor: Color,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.clearAndSetSemantics { },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        PaperDot(color = dotColor, size = 6.dp)
        MonoLabel(text = text)
    }
}
