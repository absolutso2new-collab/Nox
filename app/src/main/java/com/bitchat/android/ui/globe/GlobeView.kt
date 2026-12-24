package com.bitchat.android.ui.globe

import androidx.compose.ui.geometry.Size
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.geometry.Rect
import android.graphics.Paint
import android.graphics.Typeface
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.sp
import com.bitchat.android.geohash.Geohash
import com.bitchat.android.nostr.GeohashChannelActivity
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlin.math.min

/**
 * Color palette for the globe, derived from the app theme by the caller.
 *
 * [shade] and [shadeStrength] set the sphere's limb darkening and night side: a full black shade
 * reads as depth on charcoal, but on warm paper the same shading turns muddy, so the day variant
 * uses a faint ink shade instead. [atmosphereStrength] scales the halo around the sphere the
 * same way.
 */
data class GlobeColors(
    val accent: Color,
    val land: Color,
    val coastline: Color,
    val border: Color,
    val oceanCenter: Color,
    val oceanEdge: Color,
    val atmosphere: Color,
    val graticule: Color,
    val grid: Color,
    val label: Color,
    val labelHalo: Color,
    val star: Color,
    val shade: Color = Color.Black,
    val shadeStrength: Float = 1f,
    val atmosphereStrength: Float = 1f,
    val landHighlight: Color = land,
    val landShadow: Color = land,
    val coastalShelf: Color = Color.Transparent
)

private class Star(val x: Float, val y: Float, val radius: Float, val alpha: Float)

/**
 * The globe's gradients depend only on where the globe sits and how large it is, so they are
 * rebuilt when it zooms, not on every frame of a drag.
 */
private class GlobeShading {
    private var cx = Float.NaN
    private var cy = Float.NaN
    private var r = Float.NaN
    private var colors: GlobeColors? = null

    lateinit var atmosphere: Brush
        private set
    lateinit var ocean: Brush
        private set
    lateinit var landRelief: Brush
        private set
    lateinit var limb: Brush
        private set
    lateinit var night: Brush
        private set

    fun update(cx: Float, cy: Float, r: Float, colors: GlobeColors) {
        if (cx == this.cx && cy == this.cy && colors == this.colors && !this.r.isNaN() &&
            kotlin.math.abs(r - this.r) <= this.r * 0.04f
        ) return
        this.cx = cx
        this.cy = cy
        this.r = r
        this.colors = colors
        val glow = colors.atmosphereStrength
        atmosphere = Brush.radialGradient(
            0f to colors.atmosphere.copy(alpha = 0.30f * glow),
            0.75f to colors.atmosphere.copy(alpha = 0.12f * glow),
            1f to Color.Transparent,
            center = Offset(cx, cy),
            radius = r * ATMOSPHERE_SCALE
        )
        ocean = Brush.radialGradient(
            0f to colors.oceanCenter,
            0.7f to colors.oceanCenter,
            1f to colors.oceanEdge,
            center = Offset(cx - r * 0.32f, cy - r * 0.38f),
            radius = r * 1.5f
        )
        landRelief = Brush.radialGradient(
            0f to colors.landHighlight,
            0.52f to colors.land,
            1f to colors.landShadow,
            center = Offset(cx - r * 0.30f, cy - r * 0.34f),
            radius = r * 1.38f
        )
        val shade = colors.shade
        val strength = colors.shadeStrength
        limb = Brush.radialGradient(
            0f to Color.Transparent,
            0.62f to Color.Transparent,
            0.88f to shade.copy(alpha = 0.34f * strength),
            1f to shade.copy(alpha = 0.72f * strength),
            center = Offset(cx - r * 0.25f, cy - r * 0.3f),
            radius = r * 1.35f
        )
        night = Brush.linearGradient(
            0f to Color.Transparent,
            0.55f to Color.Transparent,
            1f to shade.copy(alpha = 0.42f * strength),
            start = Offset(cx - r * 0.7f, cy - r * 0.7f),
            end = Offset(cx + r * 0.75f, cy + r * 0.8f)
        )
    }
}

/**
 * The interactive globe. It draws the same full detail whether it is moving or at rest, so
 * labels, borders and coastlines never drop out mid-drag.
 *
 * Each canvas below sits in its own graphics layer. Without one, Compose records every sibling
 * canvas into the parent's layer, so the always-running crosshair pulse re-drew the whole globe
 * on every frame even when nothing moved.
 */
@Composable
fun GlobeView(
    state: GlobeState,
    colors: GlobeColors,
    land: List<LandData.Ring>,
    borders: List<LandData.Ring>,
    cities: List<LandData.City>,
    labelTypeface: Typeface?,
    labelTypefaceBold: Typeface?,
    modifier: Modifier = Modifier,
    activity: List<GeohashChannelActivity> = emptyList(),
    activityColors: GlobeActivityColors? = null,
    onMarkerTap: ((GlobeMarker) -> Unit)? = null,
    onBackgroundTap: (() -> Unit)? = null,
    /**
     * Where floating controls sit over the globe, in root coordinates. City names stay out of
     * them, so a name is never half hidden under a button.
     */
    obstacles: Collection<Rect> = emptyList()
) {
    val view = LocalView.current
    var origin by remember { mutableStateOf(Offset.Zero) }
    val labelPlacer = remember { LabelPlacer() }
    val density = LocalDensity.current

    val stars = remember {
        val rnd = kotlin.random.Random(42)
        List(160) {
            Star(
                x = rnd.nextFloat(),
                y = rnd.nextFloat(),
                radius = 0.6f + rnd.nextFloat() * 1.5f,
                alpha = 0.15f + rnd.nextFloat() * 0.55f
            )
        }
    }

    val renderer = remember { GlobeRenderer() }
    val shading = remember { GlobeShading() }

    val labelPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    }
    // Use FILL drop-shadow instead of STROKE so HWUI renders from the GPU glyph atlas (10x faster than path tessellation).
    val haloPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            style = Paint.Style.FILL
        }
    }

    val markerLayout = remember { GlobeMarkerLayout() }
    val markerAnimator = remember {
        val scale = android.provider.Settings.Global.getFloat(
            view.context.contentResolver,
            android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,
            1f
        )
        GlobeMarkerAnimator(durationScale = scale)
    }
    val markerTextPaint = remember { Paint(Paint.ANTI_ALIAS_FLAG) }
    val markerPulseState = rememberInfiniteTransition(label = "markers").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1800), RepeatMode.Restart),
        label = "markerPulse"
    )
    // Memoized per-frame marker layout shared between globe canvas and markers canvas (computes once per frame, not twice).
    val markerCache = remember {
        object {
            var lat = Double.NaN
            var lon = Double.NaN
            var r = Float.NaN
            var w = Float.NaN
            var h = Float.NaN
            var act: List<GeohashChannelActivity>? = null
            var result: List<GlobeMarker> = emptyList()
        }
    }
    fun markersFor(size: Size): List<GlobeMarker> {
        if (activityColors == null || state.baseRadiusPx <= 0f || activity.isEmpty()) {
            return emptyList()
        }
        val cLat = state.centerLat
        val cLon = state.centerLon
        val r = state.globeRadiusPx
        if (markerCache.lat == cLat && markerCache.lon == cLon && markerCache.r == r &&
            markerCache.w == size.width && markerCache.h == size.height && markerCache.act === activity
        ) {
            return markerCache.result
        }
        val computed = layoutGlobeMarkers(
            channels = activity,
            projector = GlobeMath.PreparedProjector(cLat, cLon),
            cx = size.width / 2f,
            cy = size.height / 2f,
            r = r,
            width = size.width,
            height = size.height,
            density = density.density
        )
        markerCache.lat = cLat; markerCache.lon = cLon; markerCache.r = r
        markerCache.w = size.width; markerCache.h = size.height; markerCache.act = activity
        markerCache.result = computed
        return computed
    }
    val currentOnMarkerTap by rememberUpdatedState(onMarkerTap)
    val currentOnBackgroundTap by rememberUpdatedState(onBackgroundTap)

    val pulseState = rememberInfiniteTransition(label = "crosshair").animateFloat(
        initialValue = 0.45f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1100), RepeatMode.Reverse),
        label = "crosshairAlpha"
    )

    LaunchedEffect(state) {
        // Fire intro once the viewport size is known.
        snapshotFlow { state.baseRadiusPx }.first { it > 0f }
        state.playPendingIntroIfAny()
    }

    LaunchedEffect(state) {
        var lastHapticMs = 0L
        snapshotFlow { state.selectedGeohash }
            .drop(1)
            .collect {
                // Tick for cells the user drags across, throttled to prevent Binder IPC spam.
                if (state.isAnimating) return@collect
                val now = SystemClock.uptimeMillis()
                if (now - lastHapticMs < 45L) return@collect
                lastHapticMs = now
                @Suppress("DEPRECATION")
                view.performHapticFeedback(
                    HapticFeedbackConstants.KEYBOARD_TAP,
                    HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING
                )
            }
    }

    val labelTextSize = with(density) { 12.5.sp.toPx() }
    val labelTextSizeSmall = with(density) { 10.sp.toPx() }

    // Pre-measure city label widths once per dataset/typeface so drawCities never calls JNI measureText() per frame.
    val cityWidths = remember(cities, labelTypeface, labelTextSizeSmall) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = labelTextSizeSmall
            typeface = labelTypeface
        }
        FloatArray(cities.size) { i -> p.measureText(cities[i].name) }
    }
    val cityScratch = remember(cities.size) {
        object {
            val sx = FloatArray(cities.size)
            val sy = FloatArray(cities.size)
            val cosC = FloatArray(cities.size)
            val dots = IntArray(cities.size)
            val proj = FloatArray(3)
        }
    }
    val geohashCache = remember {
        object {
            var selected = ""
            var neighbors: Set<String> = emptySet()
            var selectedBounds: Geohash.Bounds = Geohash.Bounds(0.0, 0.0, 0.0, 0.0)
            var cells: List<String> = emptyList()
            var cellCenters: DoubleArray = DoubleArray(0)
            fun update(sel: String) {
                if (sel == selected) return
                selected = sel
                if (sel.isEmpty()) {
                    neighbors = emptySet()
                    cells = emptyList()
                    cellCenters = DoubleArray(0)
                    return
                }
                selectedBounds = Geohash.decodeToBounds(sel)
                neighbors = Geohash.neighborsSamePrecision(sel)
                val list = ArrayList<String>(1 + neighbors.size)
                list.add(sel)
                list.addAll(neighbors)
                cells = list
                val centers = DoubleArray(list.size * 2)
                for (i in list.indices) {
                    val c = Geohash.decodeToCenter(list[i])
                    centers[i * 2] = c.first
                    centers[i * 2 + 1] = c.second
                }
                cellCenters = centers
            }
        }
    }

    Box(modifier = modifier.onGloballyPositioned { origin = it.positionInRoot() }) {
        // Static background: its layer is recorded once and only replayed afterwards.
        Canvas(modifier = Modifier.matchParentSize().graphicsLayer()) {
            stars.forEach { star ->
                drawCircle(
                    color = colors.star.copy(alpha = colors.star.alpha * star.alpha),
                    radius = star.radius * density.density,
                    center = Offset(star.x * size.width, star.y * size.height)
                )
            }
        }

        Canvas(
            modifier = Modifier
                .matchParentSize()
                .graphicsLayer()
                .onSizeChanged { size: IntSize ->
                    val minDim = min(size.width, size.height).toFloat()
                    state.setViewport(minDim * 0.44f, minDim)
                }
            .pointerInput(state) {
                var lastTapTime = 0L
                var lastTapPos = Offset.Zero
                awaitEachGesture {
                    val down = awaitFirstDown()
                    state.cancelAnimations()
                    state.isInteracting = true
                    val downTime = SystemClock.uptimeMillis()
                    val downPos = down.position
                    var moved = Offset.Zero
                    var dragStarted = false
                    var hadMultiplePointers = false
                    val velocityTracker = VelocityTracker()
                    velocityTracker.addPosition(down.uptimeMillis, down.position)

                    while (true) {
                        val event = awaitPointerEvent()
                        val changes = event.changes
                        var pressedCount = 0
                        var singlePressed: androidx.compose.ui.input.pointer.PointerInputChange? = null
                        for (i in changes.indices) {
                            val ch = changes[i]
                            if (ch.pressed) {
                                pressedCount++
                                if (pressedCount == 1) singlePressed = ch
                            }
                        }
                        if (pressedCount == 0) break
                        if (pressedCount > 1) {
                            hadMultiplePointers = true
                            velocityTracker.resetTracking()
                        }

                        val pan = event.calculatePan()
                        val zoomChange = event.calculateZoom()

                        if (pan != Offset.Zero) {
                            moved += pan
                            if (!dragStarted && moved.getDistance() >= viewConfiguration.touchSlop) {
                                dragStarted = true
                            }
                            if (dragStarted) state.rotateBy(pan.x, pan.y)
                        }
                        if (zoomChange != 1f) {
                            state.zoomBy(zoomChange)
                        }
                        if (!hadMultiplePointers && pressedCount == 1 && singlePressed != null) {
                            velocityTracker.addPosition(singlePressed.uptimeMillis, singlePressed.position)
                        }
                        for (i in changes.indices) {
                            val ch = changes[i]
                            if (ch.positionChanged()) ch.consume()
                        }
                    }

                    state.isInteracting = false
                    val upTime = SystemClock.uptimeMillis()
                    val isTap = !hadMultiplePointers &&
                        !dragStarted &&
                        upTime - downTime < 400 &&
                        moved.getDistance() < viewConfiguration.touchSlop

                    val tappedMarker = if (isTap) {
                        currentOnMarkerTap?.let {
                            markerLayout.hitTest(downPos, MARKER_TAP_SLOP_DP * density.density)
                        }
                    } else null
                    if (tappedMarker != null) {
                        lastTapTime = 0L
                        currentOnMarkerTap?.invoke(tappedMarker)
                    } else if (isTap) {
                        currentOnBackgroundTap?.invoke()
                        val cx = size.width / 2f
                        val cy = size.height / 2f
                        val r = state.globeRadiusPx
                        if (r > 0f) {
                            val latLon = GlobeMath.unproject(
                                ((downPos.x - cx) / r).toDouble(),
                                ((downPos.y - cy) / r).toDouble(),
                                state.centerLat,
                                state.centerLon
                            )
                            if (latLon != null) {
                                val now = upTime
                                val lastTap = lastTapTime
                                val isDouble = now - lastTap < 350 &&
                                    (downPos - lastTapPos).getDistance() < viewConfiguration.touchSlop * 4
                                lastTapTime = now
                                lastTapPos = downPos
                                if (isDouble) {
                                    val targetZoom = (state.zoom * 1.9f).coerceAtMost(GlobeMath.MAX_ZOOM)
                                    state.animateTo(latLon.first, latLon.second, targetZoom, null, 500)
                                } else {
                                    state.animateTo(latLon.first, latLon.second, null, null, 450)
                                }
                            }
                        }
                    } else if (dragStarted && !hadMultiplePointers) {
                        val velocity = velocityTracker.calculateVelocity()
                        state.fling(velocity.x, velocity.y)
                    }
                }
            }
        ) {
            val cx = size.width / 2f
            val cy = size.height / 2f
            if (state.baseRadiusPx <= 0f) return@Canvas
            val r = state.globeRadiusPx
            val cLat = state.centerLat
            val cLon = state.centerLon
            val center = Offset(cx, cy)
            val projector = GlobeMath.PreparedProjector(cLat, cLon)
            val preciseProjector = GlobeMath.PreciseProjector(cLat, cLon)
            val inMotion = state.isInMotion

            shading.update(cx, cy, r, colors)
            if (state.zoom <= 5f) {
                drawCircle(brush = shading.atmosphere, radius = r * ATMOSPHERE_SCALE, center = center)
            }
            if (state.zoom > 5f) {
                drawRect(color = colors.oceanCenter)
            } else {
                drawCircle(brush = shading.ocean, radius = r, center = center)
            }

            with(renderer) {
                beginFrame(size.width, size.height)
                drawGraticule(projector, cx, cy, r, colors.graticule, state.zoom)
                drawLand(
                    land = land,
                    projector = projector,
                    cx = cx,
                    cy = cy,
                    r = r,
                    centerLat = cLat,
                    centerLon = cLon,
                    fill = colors.land,
                    coastline = colors.coastline,
                    coastlineWidth = COASTLINE_WIDTH_PX,
                    landBrush = shading.landRelief,
                    shelfColor = colors.coastalShelf,
                    isInMotion = inMotion
                )
                drawBorders(borders, projector, cx, cy, r, cLat, cLon, colors.border, BORDER_WIDTH_PX)
            }

            // Sphere shading: dark limb + night side for 3D depth (only visible when limb is near screen)
            if (state.zoom <= 6f) {
                drawCircle(brush = shading.limb, radius = r + 1, center = center)
                drawCircle(brush = shading.night, radius = r + 1, center = center)
            }

            val selected = state.selectedGeohash
            geohashCache.update(selected)
            if (selected.isNotEmpty()) {
                with(renderer) {
                    drawGeohashGrid(selected, geohashCache.neighbors, preciseProjector, cx, cy, r, colors.accent, colors.grid)
                }
            }

            // Everything a name must not touch goes first: the controls, the activity circles,
            // the crosshair and the selected cell's frame.
            labelPlacer.reset(obstacles, origin, padding = LABEL_GAP_DP * density.density)
            markersFor(size).forEach {
                val reach = it.radius + LABEL_GAP_DP * density.density
                labelPlacer.block(it.x - reach, it.y - reach, it.x + reach, it.y + reach)
            }
            val crosshair = CROSSHAIR_REACH_DP * density.density
            labelPlacer.block(cx - crosshair, cy - crosshair, cx + crosshair, cy + crosshair)
            if (selected.isNotEmpty()) {
                labelPlacer.blockFrame(geohashCache.selectedBounds, preciseProjector, cx, cy, r)
                drawGeohashLabels(
                    selected = selected,
                    cells = geohashCache.cells,
                    cellCenters = geohashCache.cellCenters,
                    projector = preciseProjector,
                    cx = cx, cy = cy, r = r,
                    colors = colors,
                    labelPaint = labelPaint,
                    haloPaint = haloPaint,
                    labelTypeface = labelTypeface,
                    labelTypefaceBold = labelTypefaceBold,
                    selectedSize = labelTextSize,
                    neighborSize = labelTextSizeSmall,
                    labels = labelPlacer,
                    belowCrosshair = crosshair,
                    density = density.density
                )
            }
            drawCities(
                cities = cities,
                cityWidths = cityWidths,
                scratchSx = cityScratch.sx,
                scratchSy = cityScratch.sy,
                scratchCos = cityScratch.cosC,
                scratchDots = cityScratch.dots,
                scratchProj = cityScratch.proj,
                state = state,
                projector = projector,
                cx = cx, cy = cy, r = r,
                colors = colors,
                labelPaint = labelPaint,
                haloPaint = haloPaint,
                typeface = labelTypeface,
                textSize = labelTextSizeSmall,
                density = density.density,
                labels = labelPlacer,
                drawLabels = !inMotion
            )
        }

        // The crosshair pulses forever; its own layer keeps that from re-drawing the globe.
        Canvas(modifier = Modifier.matchParentSize().graphicsLayer()) {
            val cx = size.width / 2f
            val cy = size.height / 2f
            val crossAlpha = if (state.isInMotion) 0.9f else pulseState.value
            val crossColor = colors.accent.copy(alpha = crossAlpha)
            val gap = CROSSHAIR_GAP_DP * density.density
            val len = (CROSSHAIR_REACH_DP - CROSSHAIR_GAP_DP) * density.density
            val strokeW = 1.6f * density.density
            drawLine(crossColor, Offset(cx - gap - len, cy), Offset(cx - gap, cy), strokeW)
            drawLine(crossColor, Offset(cx + gap, cy), Offset(cx + gap + len, cy), strokeW)
            drawLine(crossColor, Offset(cx, cy - gap - len), Offset(cx, cy - gap), strokeW)
            drawLine(crossColor, Offset(cx, cy + gap), Offset(cx, cy + gap + len), strokeW)
            drawCircle(crossColor, radius = 1.8f * density.density, center = Offset(cx, cy))
        }
        // Activity markers get their own layer, above the crosshair so a centered marker's
        // count stays readable; their pulse never redraws the globe geometry.
        if (activityColors != null) {
            Canvas(modifier = Modifier.matchParentSize().graphicsLayer()) {
                val markers = markersFor(size)
                markerLayout.markers = markers
                val frames = markerAnimator.frame(markers, System.nanoTime())
                val nowSeconds = System.currentTimeMillis() / 1000
                // Pause pulse animation while dragging/animating so markers layer stays ultra-fast.
                val anyRecent = !state.isInMotion && markers.any {
                    it.messages > 0 && nowSeconds - it.lastActiveAt < MARKER_RECENT_SECONDS
                }
                val pulsePhase = if (anyRecent || markerAnimator.isAnimating) markerPulseState.value else 0f
                drawGlobeMarkers(
                    frames = frames,
                    colors = activityColors,
                    selectedGeohash = state.selectedGeohash,
                    pulsePhase = if (anyRecent) pulsePhase else 0f,
                    nowSeconds = nowSeconds,
                    textPaint = markerTextPaint,
                    typeface = labelTypefaceBold ?: labelTypeface,
                    density = density.density
                )
            }
        }
    }
}

private const val MARKER_TAP_SLOP_DP = 12f
private const val ATMOSPHERE_SCALE = 1.22f
private const val COASTLINE_WIDTH_PX = 1.4f
private const val BORDER_WIDTH_PX = 1.2f
/** Clear space around every name on the map. */
private const val LABEL_GAP_DP = 3f
private const val CROSSHAIR_GAP_DP = 5f
/** From the crosshair's centre to the tips of its arms. */
private const val CROSSHAIR_REACH_DP = 14f
/** Straight pieces that stand in for one side of the selected cell, which curves on the globe. */
private const val FRAME_STEPS = 12

/**
 * Keeps map labels apart: each one claims its box, and a box that touches one already claimed, or
 * anything blocked before, is refused. Boxes live in one array that is reused across frames, since
 * this runs on every frame of a moving map.
 */
internal class LabelPlacer {
    private var boxes = FloatArray(64 * 4)
    private var count = 0
    private var pad = 0f

    fun reset(obstacles: Collection<Rect>, origin: Offset, padding: Float) {
        count = 0
        pad = padding
        obstacles.forEach {
            block(it.left - origin.x, it.top - origin.y, it.right - origin.x, it.bottom - origin.y)
        }
    }

    /** Keeps labels out of this box. Returns its index, for the label that belongs to it. */
    fun block(left: Float, top: Float, right: Float, bottom: Float): Int {
        val at = count * 4
        if (at == boxes.size) boxes = boxes.copyOf(boxes.size * 2)
        boxes[at] = left
        boxes[at + 1] = top
        boxes[at + 2] = right
        boxes[at + 3] = bottom
        return count++
    }

    /**
     * True, and the box is now taken, when nothing is in its way. [own] is the index of a blocked
     * box the label may touch, such as the dot it names.
     */
    fun claim(left: Float, top: Float, right: Float, bottom: Float, own: Int = -1): Boolean {
        for (index in 0 until count) {
            if (index == own) continue
            val at = index * 4
            if (left - pad < boxes[at + 2] && right + pad > boxes[at] &&
                top - pad < boxes[at + 3] && bottom + pad > boxes[at + 1]
            ) {
                return false
            }
        }
        block(left, top, right, bottom)
        return true
    }
}

/** Blocks the outline of [bounds], piece by piece, using the shared [projector]. */
private fun LabelPlacer.blockFrame(
    bounds: Geohash.Bounds,
    projector: GlobeMath.PreciseProjector,
    cx: Float, cy: Float, r: Float
) {
    val out = FloatArray(3)
    fun side(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double) {
        var lastX = Float.NaN
        var lastY = Float.NaN
        for (step in 0..4) {
            val t = step / 4.0
            projector.project(
                fromLat + (toLat - fromLat) * t, fromLon + (toLon - fromLon) * t, out, 0
            )
            if (out[2] < 0.03f) {
                lastX = Float.NaN
                continue
            }
            val x = cx + out[0] * r
            val y = cy + out[1] * r
            if (!lastX.isNaN()) block(minOf(lastX, x), minOf(lastY, y), maxOf(lastX, x), maxOf(lastY, y))
            lastX = x
            lastY = y
        }
    }
    side(bounds.latMin, bounds.lonMin, bounds.latMin, bounds.lonMax)
    side(bounds.latMax, bounds.lonMin, bounds.latMax, bounds.lonMax)
    side(bounds.latMin, bounds.lonMin, bounds.latMax, bounds.lonMin)
    side(bounds.latMin, bounds.lonMax, bounds.latMax, bounds.lonMax)
}

private fun DrawScope.drawCities(
    cities: List<LandData.City>,
    cityWidths: FloatArray,
    scratchSx: FloatArray,
    scratchSy: FloatArray,
    scratchCos: FloatArray,
    scratchDots: IntArray,
    scratchProj: FloatArray,
    state: GlobeState,
    projector: GlobeMath.PreparedProjector,
    cx: Float, cy: Float, r: Float,
    colors: GlobeColors,
    labelPaint: Paint,
    haloPaint: Paint,
    typeface: Typeface?,
    textSize: Float,
    density: Float,
    labels: LabelPlacer,
    drawLabels: Boolean
) {
    if (cities.isEmpty()) return
    val zoom = state.zoom
    val maxRank = when {
        zoom < 2f -> 1
        zoom < 8f -> 3
        zoom < 40f -> 4
        else -> 10
    }
    val named = drawLabels && zoom >= 1.25f
    var visibleCount = 0
    for (index in cities.indices) {
        scratchDots[index] = 0
        val city = cities[index]
        if (city.rank > maxRank) continue
        projector.project(city.projectionTerms, 0, scratchProj, 0)
        val cosC = scratchProj[2]
        if (cosC < 0.03f) continue
        val sx = cx + scratchProj[0] * r
        val sy = cy + scratchProj[1] * r
        if (sx < -50 || sx > size.width + 50 || sy < -50 || sy > size.height + 50) continue

        val alpha = cosC.coerceIn(0.25f, 1f)
        val important = city.capital || city.megacity
        val dotRadius = (if (important) 2.6f else 1.8f) * density
        val dotColor = if (city.capital) colors.accent.copy(alpha = alpha)
            else colors.label.copy(alpha = alpha * 0.85f)
        drawCircle(dotColor, radius = dotRadius, center = Offset(sx, sy))

        if (named && (important || zoom >= 6f)) {
            scratchSx[index] = sx
            scratchSy[index] = sy
            scratchCos[index] = alpha
            scratchDots[index] = 1 + labels.block(sx - dotRadius, sy - dotRadius, sx + dotRadius, sy + dotRadius)
            visibleCount++
        }
    }
    if (!named || visibleCount == 0) return

    val canvas = drawContext.canvas.nativeCanvas
    labelPaint.textSize = textSize
    labelPaint.typeface = typeface
    labelPaint.textAlign = Paint.Align.LEFT
    haloPaint.textSize = textSize
    haloPaint.typeface = typeface
    haloPaint.textAlign = Paint.Align.LEFT
    val rise = labelPaint.ascent()
    val drop = labelPaint.descent()
    val shadowOffset = 1.15f * density
    var drawnLabels = 0
    for (index in cities.indices) {
        if (drawnLabels >= 24) break
        val dotSlot = scratchDots[index]
        if (dotSlot == 0) continue
        val city = cities[index]
        val important = city.capital || city.megacity
        val alpha = scratchCos[index]
        val sx = scratchSx[index]
        val sy = scratchSy[index]
        val beside = (if (important) 2.6f else 1.8f) * density + 4f * density
        val ty = sy - (drop + rise) / 2f
        val width = cityWidths[index]
        fun fits(tx: Float) = tx >= 0f && tx + width <= size.width &&
            labels.claim(tx, ty + rise, tx + width, ty + drop, own = dotSlot - 1)
        val tx = when {
            fits(sx + beside) -> sx + beside
            fits(sx - beside - width) -> sx - beside - width
            else -> continue
        }
        labelPaint.color = android.graphics.Color.argb(
            (215 * alpha).toInt(),
            (colors.label.red * 255).toInt(), (colors.label.green * 255).toInt(), (colors.label.blue * 255).toInt()
        )
        haloPaint.color = android.graphics.Color.argb(
            (185 * alpha).toInt(),
            (colors.labelHalo.red * 255).toInt(), (colors.labelHalo.green * 255).toInt(), (colors.labelHalo.blue * 255).toInt()
        )
        canvas.drawText(city.name, tx + shadowOffset, ty + shadowOffset, haloPaint)
        canvas.drawText(city.name, tx, ty, labelPaint)
        drawnLabels++
    }
    labelPaint.textAlign = Paint.Align.CENTER
    haloPaint.textAlign = Paint.Align.CENTER
}

private fun DrawScope.drawGeohashLabels(
    selected: String,
    cells: List<String>,
    cellCenters: DoubleArray,
    projector: GlobeMath.PreciseProjector,
    cx: Float, cy: Float, r: Float,
    colors: GlobeColors,
    labelPaint: Paint,
    haloPaint: Paint,
    labelTypeface: Typeface?,
    labelTypefaceBold: Typeface?,
    selectedSize: Float,
    neighborSize: Float,
    labels: LabelPlacer,
    belowCrosshair: Float,
    density: Float
) {
    val canvas = drawContext.canvas.nativeCanvas
    val out = FloatArray(3)
    val shadowOffset = 1.25f * density

    for (i in cells.indices) {
        val cell = cells[i]
        val isSelected = cell == selected
        projector.project(cellCenters[i * 2], cellCenters[i * 2 + 1], out, 0)
        val cosC = out[2]
        if (cosC < 0.08f) continue
        val sx = cx + out[0] * r
        val sy = cy + out[1] * r
        val paint = labelPaint
        paint.textSize = if (isSelected) selectedSize else neighborSize
        paint.typeface = if (isSelected) (labelTypefaceBold ?: labelTypeface) else labelTypeface
        paint.color = if (isSelected) {
            android.graphics.Color.argb(255, (colors.accent.red * 255).toInt(), (colors.accent.green * 255).toInt(), (colors.accent.blue * 255).toInt())
        } else {
            android.graphics.Color.argb(
                (160 * cosC.coerceIn(0.4f, 1f)).toInt(),
                (colors.label.red * 255).toInt(), (colors.label.green * 255).toInt(), (colors.label.blue * 255).toInt()
            )
        }
        val halfWidth = paint.measureText(cell) / 2f
        val halfHeight = (paint.descent() - paint.ascent()) / 2f
        fun fits(y: Float) =
            labels.claim(sx - halfWidth, y - halfHeight, sx + halfWidth, y + halfHeight)
        val clear = belowCrosshair + halfHeight + LABEL_GAP_DP * 2 * density
        val y = when {
            fits(sy) -> sy
            isSelected && fits(cy + clear) -> cy + clear
            isSelected && fits(cy - clear) -> cy - clear
            else -> continue
        }
        val baseline = y - ((paint.descent() + paint.ascent()) / 2f)
        haloPaint.textSize = paint.textSize
        haloPaint.typeface = paint.typeface
        haloPaint.color = android.graphics.Color.argb(
            if (isSelected) 215 else 150,
            (colors.labelHalo.red * 255).toInt(), (colors.labelHalo.green * 255).toInt(), (colors.labelHalo.blue * 255).toInt()
        )
        canvas.drawText(cell, sx + shadowOffset, baseline + shadowOffset, haloPaint)
        canvas.drawText(cell, sx, baseline, paint)
    }
}
