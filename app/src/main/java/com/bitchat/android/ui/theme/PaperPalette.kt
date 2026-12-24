package com.bitchat.android.ui.theme

import androidx.compose.ui.graphics.luminance
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import com.bitchat.android.ui.PeerIdentity

/**
 * Colour tokens for the Android phone client across its four themes:
 * [LightPaperPalette], [DarkPaperPalette], [LightMatrixPalette], and [DarkMatrixPalette].
 *
 * Kept separate from `:core:designsystem`'s cross-platform [BitchatPalette] so the Wear OS client
 * keeps its true-black OLED palette without inheriting or overriding phone-only tokens.
 *
 * Every accent, action, and self-bubble fill carries an explicit paired foreground so buttons,
 * chat bubbles, swipe actions, and badges stay WCAG AA legible in all four palettes.
 */
@Immutable
data class PaperPalette(
    /** True for dark variants; drives system bar icon contrast and dark-mode overlays. */
    val isDark: Boolean,
    /**
     * True when cards should draw a 1dp [hairline] border to detach cleanly from [paper]
     * (all dark palettes, plus [LightMatrixPalette] where tinted cards sit on pure white).
     */
    val useCardHairline: Boolean,

    // MARK: - Paper surfaces
    /** The page itself: warm off-white/charcoal in Paper, pure white/OLED black in Matrix. */
    val paper: Color,
    /** A card sitting on the page: other people's bubbles, grouped rows, sheets' content blocks. */
    val card: Color,
    /** A recessed well inside a card: inline chips, input wells, quoted blocks, file glyphs. */
    val sunken: Color,
    /** One-pixel rules and card outlines. */
    val hairline: Color,

    // MARK: - Ink
    /** Primary text and neutral high-contrast foreground. */
    val ink: Color,
    /** Text and glyphs drawn on [ink]. */
    val onInk: Color,
    /** Secondary text: subtitles, quotes, body copy in explanations. */
    val inkMuted: Color,
    /** Tertiary text: mono labels, timestamps, placeholders. Meets WCAG AA on paper, card, and sunken. */
    val inkFaint: Color,

    // MARK: - Semantic action & self-bubble tokens
    /** Primary interactive fills: primary buttons, composer send/cursor, active switches/chips/radios, brand mark. */
    val action: Color,
    /** Foreground drawn on [action]. */
    val onAction: Color,
    /** Fill of the user's own chat bubbles and own reaction chips. */
    val selfBubble: Color,
    /** Foreground drawn on [selfBubble]. */
    val onSelfBubble: Color,

    // MARK: - Segmented controls, composer & section headers
    /** Recessed track behind segmented controls. */
    val segmentedTrack: Color,
    /** Lifted active thumb inside a segmented control. */
    val segmentedThumb: Color,
    /** Foreground label on [segmentedThumb]. */
    val onSegmentedThumb: Color,
    /** Fill of the floating message composer pill. */
    val composerSurface: Color,
    /** Resting border of the floating message composer pill. */
    val composerBorder: Color,
    /** Color of uppercase mono section headers (`inkFaint` in Paper, `accentGreen` in Matrix). */
    val sectionLabel: Color,

    // MARK: - Accents & paired foregrounds
    /**
     * It is working, or it worked: online, connected, delivered, verified, sharing live. Never
     * decoration or a link; those are [link], [action] or [instrument].
     */
    val accentGreen: Color,
    val onAccentGreen: Color,
    /** Self, mentions targeting you, unread DMs. */
    val accentOrange: Color,
    val onAccentOrange: Color,
    /** Nostr reachability and bridge transport. */
    val accentPurple: Color,
    val onAccentPurple: Color,
    /** Failures and destructive actions. */
    val accentRed: Color,
    val onAccentRed: Color,
    /** Something in text or on a card that opens when tapped: blue ink in Paper, green in Matrix. */
    val link: Color,

    // MARK: - Instruments
    /** Radar beams, rings and bearings: grey ink in Paper, phosphor in Matrix. */
    val instrument: Color,
    /**
     * True when the walkie-talkie is drawn as flat stationery (Paper). Otherwise it is lit
     * hardware with scanlines, glass chips and a glow (Matrix).
     */
    val flatInstruments: Boolean,

    /** Shadow tint for elevated cards in light variants. */
    val shadow: Color,

    // MARK: - Deterministic peer colors
    val peerColors: PeerColorStyle,
) {
    /** Projects the shared subset into `:core:designsystem`'s [BitchatPalette] for shared helpers. */
    internal fun toLegacyPalette(): BitchatPalette = BitchatPalette(
        inputOutline = composerBorder,
        inputOutlineFocused = if (isDark) action.copy(alpha = 0.55f) else action.copy(alpha = 0.45f),
        inputSurface = composerSurface,
        inputSurfaceFocused = composerSurface,
        inputButton = sunken,
        textTertiary = inkFaint,
        accentOrange = accentOrange,
        accentPurple = accentPurple,
        peerColors = peerColors,
    )
}

private val DayInk = Color(0xFF141414)
private val NightInk = Color(0xFFF2EFEA)

val LightPaperPalette = PaperPalette(
    isDark = false,
    useCardHairline = false,
    paper = Color(0xFFF4F2EE),
    card = Color(0xFFFFFFFF),
    sunken = Color(0xFFEBE7DF),
    hairline = Color(0xFFE2DED6),
    ink = DayInk,
    onInk = Color(0xFFF4F2EE),
    inkMuted = Color(0xFF5C5850),
    inkFaint = Color(0xFF6B6760),
    action = DayInk,
    onAction = Color(0xFFF4F2EE),
    selfBubble = DayInk,
    onSelfBubble = Color(0xFFF4F2EE),
    segmentedTrack = Color(0xFFEBE7DF),
    segmentedThumb = Color(0xFFFFFFFF),
    onSegmentedThumb = DayInk,
    composerSurface = Color(0xFFFFFFFF),
    composerBorder = Color(0xFFE2DED6),
    sectionLabel = Color(0xFF6B6760),
    accentGreen = Color(0xFF2F7A45),
    onAccentGreen = Color.White,
    accentOrange = Color(0xFFB54E08),
    onAccentOrange = Color.White,
    accentPurple = Color(0xFF83407E),
    onAccentPurple = Color.White,
    accentRed = Color(0xFFB3261E),
    onAccentRed = Color.White,
    link = Color(0xFF2A549E),
    instrument = Color(0xFF6B6760),
    flatInstruments = true,
    shadow = Color(0xFF141414),
    peerColors = PeerColorStyle(saturation = 0.62f, value = 0.55f),
)

val DarkMidnightPalette = PaperPalette(
    isDark = true,
    useCardHairline = true,
    paper = Color(0xFF0E1621),
    card = Color(0xFF17212B),
    sunken = Color(0xFF1E2C3A),
    hairline = Color(0xFF2D3C4E),
    ink = Color(0xFFF5F8FA),
    onInk = Color(0xFF0E1621),
    inkMuted = Color(0xFF9FB0BE),
    inkFaint = Color(0xFF94A5B4),
    action = Color(0xFF6AB2F2),
    onAction = Color(0xFF071320),
    selfBubble = Color(0xFF2B5278),
    onSelfBubble = Color(0xFFFFFFFF),
    segmentedTrack = Color(0xFF0C131C),
    segmentedThumb = Color(0xFF233345),
    onSegmentedThumb = Color(0xFFF5F8FA),
    composerSurface = Color(0xFF17212B),
    composerBorder = Color(0xFF2D3C4E),
    sectionLabel = Color(0xFF6AB2F2),
    accentGreen = Color(0xFF4DCD5E),
    onAccentGreen = Color(0xFF071A0B),
    accentOrange = Color(0xFFE9A45B),
    onAccentOrange = Color(0xFF0E1621),
    accentPurple = Color(0xFFA799F5),
    onAccentPurple = Color(0xFF0E1621),
    accentRed = Color(0xFFF87171),
    onAccentRed = Color(0xFF140707),
    link = Color(0xFF6AB2F2),
    instrument = Color(0xFF6AB2F2),
    flatInstruments = true,
    shadow = Color(0xFF000000),
    peerColors = PeerColorStyle(saturation = 0.52f, value = 0.90f),
)

val DarkPaperPalette = PaperPalette(
    isDark = true,
    useCardHairline = true,
    paper = Color(0xFF121110),
    card = Color(0xFF1C1A18),
    sunken = Color(0xFF262320),
    hairline = Color(0xFF36322E),
    ink = Color(0xFFF2EFEA),
    onInk = Color(0xFF121110),
    inkMuted = Color(0xFFABA59D),
    inkFaint = Color(0xFF99938B),
    action = Color(0xFFF2EFEA),
    onAction = Color(0xFF121110),
    selfBubble = Color(0xFF2E2B27),
    onSelfBubble = Color(0xFFF2EFEA),
    segmentedTrack = Color(0xFF0E0D0C),
    segmentedThumb = Color(0xFF2A2724),
    onSegmentedThumb = Color(0xFFF2EFEA),
    composerSurface = Color(0xFF181614),
    composerBorder = Color(0xFF36322E),
    sectionLabel = Color(0xFFA8A29A),
    accentGreen = Color(0xFF34D399),
    onAccentGreen = Color(0xFF061A12),
    accentOrange = Color(0xFFF59E0B),
    onAccentOrange = Color(0xFF121110),
    accentPurple = Color(0xFFA78BFA),
    onAccentPurple = Color(0xFF121110),
    accentRed = Color(0xFFF87171),
    onAccentRed = Color(0xFF121110),
    link = Color(0xFF7DA8E8),
    instrument = Color(0xFFA8A29A),
    flatInstruments = true,
    shadow = Color(0xFF000000),
    peerColors = PeerColorStyle(saturation = 0.48f, value = 0.88f),
)

val LightMatrixPalette = PaperPalette(
    isDark = false,
    useCardHairline = true,
    paper = Color(0xFFFFFFFF),
    card = Color(0xFFF2F6F2),
    sunken = Color(0xFFE7EDE7),
    hairline = Color(0xFFD5E0D5),
    ink = Color(0xFF131A13),
    onInk = Color(0xFFFFFFFF),
    inkMuted = Color(0xFF4C574C),
    inkFaint = Color(0xFF616E61),
    action = Color(0xFF197E35),
    onAction = Color(0xFFFFFFFF),
    selfBubble = Color(0xFF197E35),
    onSelfBubble = Color(0xFFFFFFFF),
    segmentedTrack = Color(0xFFE7EDE7),
    segmentedThumb = Color(0xFFFFFFFF),
    onSegmentedThumb = Color(0xFF14692C),
    composerSurface = Color(0xFFFAFAFA),
    composerBorder = Color(0xFFCBD6CB),
    sectionLabel = Color(0xFF197E35),
    accentGreen = Color(0xFF197E35),
    onAccentGreen = Color(0xFFFFFFFF),
    accentOrange = Color(0xFFB85000),
    onAccentOrange = Color(0xFFFFFFFF),
    accentPurple = Color(0xFF7E3AF2),
    onAccentPurple = Color(0xFFFFFFFF),
    accentRed = Color(0xFFD70015),
    onAccentRed = Color(0xFFFFFFFF),
    link = Color(0xFF197E35),
    instrument = Color(0xFF197E35),
    flatInstruments = false,
    shadow = Color(0xFF131A13),
    peerColors = PeerColorStyle(saturation = 0.62f, value = 0.55f),
)

val DarkMatrixPalette = PaperPalette(
    isDark = true,
    useCardHairline = true,
    paper = Color(0xFF000000),
    card = Color(0xFF0E150E),
    sunken = Color(0xFF182118),
    hairline = Color(0xFF263626),
    ink = Color(0xFFF5F5F5),
    onInk = Color(0xFF000000),
    inkMuted = Color(0xFF9AA69A),
    inkFaint = Color(0xFF7E8E7E),
    action = Color(0xFF32D74B),
    onAction = Color(0xFF000000),
    selfBubble = Color(0xFF32D74B),
    onSelfBubble = Color(0xFF000000),
    segmentedTrack = Color(0xFF080C08),
    segmentedThumb = Color(0xFF163D1D),
    onSegmentedThumb = Color(0xFFB8F5C1),
    composerSurface = Color(0xFF0B0B0B),
    composerBorder = Color(0xFF2C392E),
    sectionLabel = Color(0xFF32D74B),
    accentGreen = Color(0xFF32D74B),
    onAccentGreen = Color(0xFF000000),
    accentOrange = Color(0xFFFF9F0A),
    onAccentOrange = Color(0xFF000000),
    accentPurple = Color(0xFFBF5AF2),
    onAccentPurple = Color(0xFF000000),
    accentRed = Color(0xFFFF453A),
    onAccentRed = Color(0xFF000000),
    link = Color(0xFF32D74B),
    instrument = Color(0xFF32D74B),
    flatInstruments = false,
    shadow = Color(0xFF000000),
    peerColors = PeerColorStyle(saturation = 0.45f, value = 0.85f),
)

val DarkAmoledPalette = PaperPalette(
    isDark = true,
    useCardHairline = true,
    paper = Color(0xFF000000),
    card = Color(0xFF121217),
    sunken = Color(0xFF1B1B23),
    hairline = Color(0xFF2B2B36),
    ink = Color(0xFFF4F5F7),
    onInk = Color(0xFF000000),
    inkMuted = Color(0xFFA2A6B3),
    inkFaint = Color(0xFF9095A4),
    action = Color(0xFF60A5FA),
    onAction = Color(0xFF040B1A),
    selfBubble = Color(0xFF1E3A5F),
    onSelfBubble = Color(0xFFF4F8FF),
    segmentedTrack = Color(0xFF060608),
    segmentedThumb = Color(0xFF23232E),
    onSegmentedThumb = Color(0xFFF4F5F7),
    composerSurface = Color(0xFF0D0D12),
    composerBorder = Color(0xFF2B2B36),
    sectionLabel = Color(0xFF60A5FA),
    accentGreen = Color(0xFF30D158),
    onAccentGreen = Color(0xFF041709),
    accentOrange = Color(0xFFFF9F0A),
    onAccentOrange = Color(0xFF000000),
    accentPurple = Color(0xFFBF5AF2),
    onAccentPurple = Color(0xFF000000),
    accentRed = Color(0xFFF87171),
    onAccentRed = Color(0xFF0F0404),
    link = Color(0xFF60A5FA),
    instrument = Color(0xFF60A5FA),
    flatInstruments = true,
    shadow = Color(0xFF000000),
    peerColors = PeerColorStyle(saturation = 0.56f, value = 0.92f),
)

val DarkObsidianPalette = PaperPalette(
    isDark = true,
    useCardHairline = true,
    paper = Color(0xFF09090B),
    card = Color(0xFF17171B),
    sunken = Color(0xFF212025),
    hairline = Color(0xFF322F36),
    ink = Color(0xFFF7F4EB),
    onInk = Color(0xFF09090B),
    inkMuted = Color(0xFFA6A095),
    inkFaint = Color(0xFF918B80),
    action = Color(0xFFD4AF37),
    onAction = Color(0xFF09090B),
    selfBubble = Color(0xFF302714),
    onSelfBubble = Color(0xFFFAF3E0),
    segmentedTrack = Color(0xFF0D0D10),
    segmentedThumb = Color(0xFF252118),
    onSegmentedThumb = Color(0xFFF7F4EB),
    composerSurface = Color(0xFF121216),
    composerBorder = Color(0xFF342F26),
    sectionLabel = Color(0xFFE5C158),
    accentGreen = Color(0xFF34D399),
    onAccentGreen = Color(0xFF051A12),
    accentOrange = Color(0xFFF59E0B),
    onAccentOrange = Color(0xFF09090B),
    accentPurple = Color(0xFFA78BFA),
    onAccentPurple = Color(0xFF09090B),
    accentRed = Color(0xFFF87171),
    onAccentRed = Color(0xFF09090B),
    link = Color(0xFFE5C158),
    instrument = Color(0xFFE5C158),
    flatInstruments = true,
    shadow = Color(0xFF000000),
    peerColors = PeerColorStyle(saturation = 0.50f, value = 0.90f),
)

val DarkNordPalette = PaperPalette(
    isDark = true,
    useCardHairline = true,
    paper = Color(0xFF1B202A),
    card = Color(0xFF242B38),
    sunken = Color(0xFF2E3747),
    hairline = Color(0xFF3F4A60),
    ink = Color(0xFFECEFF4),
    onInk = Color(0xFF1B202A),
    inkMuted = Color(0xFFAAB6C7),
    inkFaint = Color(0xFF93A3B8),
    action = Color(0xFF88C0D0),
    onAction = Color(0xFF1B202A),
    selfBubble = Color(0xFF344E6B),
    onSelfBubble = Color(0xFFECEFF4),
    segmentedTrack = Color(0xFF181D26),
    segmentedThumb = Color(0xFF323C4E),
    onSegmentedThumb = Color(0xFFECEFF4),
    composerSurface = Color(0xFF222834),
    composerBorder = Color(0xFF3F4A60),
    sectionLabel = Color(0xFF88C0D0),
    accentGreen = Color(0xFFA3BE8C),
    onAccentGreen = Color(0xFF1B202A),
    accentOrange = Color(0xFFD08770),
    onAccentOrange = Color(0xFF1B202A),
    accentPurple = Color(0xFFB48EAD),
    onAccentPurple = Color(0xFF1B202A),
    accentRed = Color(0xFFE0707A),
    onAccentRed = Color(0xFF1B202A),
    link = Color(0xFF88C0D0),
    instrument = Color(0xFF81A1C1),
    flatInstruments = true,
    shadow = Color(0xFF0E1117),
    peerColors = PeerColorStyle(saturation = 0.48f, value = 0.88f),
)

val DarkCrimsonPalette = PaperPalette(
    isDark = true,
    useCardHairline = true,
    paper = Color(0xFF0A0809),
    card = Color(0xFF191316),
    sunken = Color(0xFF241B1F),
    hairline = Color(0xFF3A2930),
    ink = Color(0xFFF8F4F5),
    onInk = Color(0xFF0A0809),
    inkMuted = Color(0xFFB3A3A8),
    inkFaint = Color(0xFF9C8B91),
    action = Color(0xFFFB7185),
    onAction = Color(0xFF0A0809),
    selfBubble = Color(0xFF4C1121),
    onSelfBubble = Color(0xFFFFF1F2),
    segmentedTrack = Color(0xFF0E0A0C),
    segmentedThumb = Color(0xFF311B22),
    onSegmentedThumb = Color(0xFFF8F4F5),
    composerSurface = Color(0xFF140F11),
    composerBorder = Color(0xFF3A2930),
    sectionLabel = Color(0xFFFB7185),
    accentGreen = Color(0xFF34D399),
    onAccentGreen = Color(0xFF051A12),
    accentOrange = Color(0xFFFB923C),
    onAccentOrange = Color(0xFF0A0809),
    accentPurple = Color(0xFFC084FC),
    onAccentPurple = Color(0xFF0A0809),
    accentRed = Color(0xFFFB7185),
    onAccentRed = Color(0xFF0A0809),
    link = Color(0xFFFB7185),
    instrument = Color(0xFFF43F5E),
    flatInstruments = true,
    shadow = Color(0xFF000000),
    peerColors = PeerColorStyle(saturation = 0.54f, value = 0.90f),
)

/** Selects the palette for a brightness and [ChatUiMode] style pair. */
fun paperPaletteFor(darkTheme: Boolean, mode: ChatUiMode): PaperPalette = when (mode) {
    ChatUiMode.Amoled -> if (darkTheme) DarkAmoledPalette else LightPaperPalette
    ChatUiMode.Midnight -> if (darkTheme) DarkMidnightPalette else LightPaperPalette
    ChatUiMode.Obsidian -> if (darkTheme) DarkObsidianPalette else LightPaperPalette
    ChatUiMode.Nord -> if (darkTheme) DarkNordPalette else LightPaperPalette
    ChatUiMode.Crimson -> if (darkTheme) DarkCrimsonPalette else LightPaperPalette
    ChatUiMode.Paper -> if (darkTheme) DarkPaperPalette else LightPaperPalette
    ChatUiMode.Matrix -> if (darkTheme) DarkMatrixPalette else LightMatrixPalette
}

val LocalPaperPalette = staticCompositionLocalOf { DarkAmoledPalette }

/** Convenience overload for phone callers holding a [PaperPalette]. */
fun colorForPeer(identity: PeerIdentity, palette: PaperPalette): Color =
    colorForPeer(identity, palette.peerColors)

/**
 * What fills the red SOS button while it is held. It moves the red away from the label's color,
 * so the label gets easier to read rather than harder.
 */
internal val PaperPalette.sosHoldFill: Color
    get() = (if (onAccentRed.luminance() < 0.5f) Color.White else Color.Black).copy(alpha = 0.28f)
