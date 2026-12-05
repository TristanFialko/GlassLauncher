package com.glasslauncher

import android.content.Context
import android.graphics.Color
import android.graphics.RectF
import android.view.View
import android.widget.FrameLayout
import com.example.liquidglass.GlassMaterial
import com.example.liquidglass.LiquidGlassView
import java.util.IdentityHashMap

/** Live Liquid Glass lenses with fixed bounds and throttled captures of moving scenery. */
internal class NativeGlassSurfaces(
    context: Context,
    private val home: NativeHomeView,
    private val backdropProvider: () -> View,
    private val movingBackdrop: () -> Boolean,
    private val overlayOpen: () -> Boolean = { false },
) : FrameLayout(context) {
    private val status = glassView()
    private val sidebarCollapsed = glassView()
    private val sidebarExpanded = glassView()
    private val topDock = glassView()
    private val lowerDock = glassView()
    private val focusedCard = glassView().apply { enableDynamicBackground = false }
    private var ccHeaderBadge: LiquidGlassView? = null
    private var controlTiles: Array<LiquidGlassView>? = null
    private val controlSelected = BooleanArray(CcLogic.COUNT)
    private var ccWasShowing = false
    private var ccSettled = false
    private val coreSurfaces = listOf(status, sidebarCollapsed, sidebarExpanded, topDock, lowerDock, focusedCard)
    private val allSurfaces: List<LiquidGlassView>
        get() = buildList {
            addAll(coreSurfaces)
            ccHeaderBadge?.let(::add)
            controlTiles?.let { addAll(it) }
        }
    private data class Shape(val width: Int, val height: Int, val radius: Int)
    private val shapes = IdentityHashMap<LiquidGlassView, Shape>()
    private val tmpRect = RectF()
    private val shapeRect = RectF()
    private var captureSource: View? = null
    private var surfaceScale = 0f
    private var refreshIndex = 0
    private val movingThrottler = GlassBackdropThrottler(this, movingBackdrop, 450L) {
        val surfaces = allSurfaces
        for (step in surfaces.indices) {
            val index = (refreshIndex + step) % surfaces.size
            val surface = surfaces[index]
            if (surface.visibility == View.VISIBLE) {
                refreshIndex = (index + 1) % surfaces.size
                surface.invalidate()
                break
            }
        }
    }

    init {
        clipChildren = false
        clipToPadding = false
        setBackgroundColor(Color.TRANSPARENT)
        coreSurfaces.forEach { addView(it, LayoutParams(1, 1)) }
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private fun ensureControlCentreSurfaces() {
        if (controlTiles != null) return
        val badge = glassView().apply { enableDynamicBackground = false }
        val tiles = Array(CcLogic.COUNT) { glassView().apply { enableDynamicBackground = false } }
        ccHeaderBadge = badge
        controlTiles = tiles
        captureSource?.let { src ->
            badge.backdropSource = src
            tiles.forEach { it.backdropSource = src }
        }
        addView(badge, LayoutParams(1, 1))
        tiles.forEach { addView(it, LayoutParams(1, 1)) }
        surfaceScale = 0f
        ensureGeometry()
        applyGlassIntensity(GlassMotion.glassIntensity)
    }

    private fun glassView() = LiquidGlassView(context).apply {
        setBackgroundColor(Color.TRANSPARENT)
        material = GlassMaterial.CLEAR
        glassTint = Color.argb(12, 247, 250, 255)
        enableBackdropBlur = true
        enableCompatibleRefraction(classicAberration = .38f, modernDispersion = .22f)
        displacementScale = 42f
        blurAmount = .024f
        saturation = 134f
        bevelWidth = 30f
        refractionHeight = 76f
        refractionFalloff = 1.35f
        adaptiveLensScale = true
        enablePressEffect = false
        enableSensorHighlight = false
        enableDynamicBackground = false
        enableOptimizedCapture = true
        downsampleScale = recommendedGlassDownsample()
        globalDownsampleFactor = .25f
        elevation = 0f
        isClickable = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        visibility = View.GONE
    }

    private fun bindBackdrop(source: View) {
        if (captureSource === source) return
        captureSource = source
        allSurfaces.forEach { surface -> surface.backdropSource = source }
    }

    private fun ensureGeometry() {
        val scale = width / NativeHomeView.W
        if (scale <= 0f || scale == surfaceScale) return
        surfaceScale = scale
        val sizes = IdentityHashMap<LiquidGlassView, Pair<Float, Float>>().apply {
            put(status, 198f to 84f)
            put(sidebarCollapsed, 258f to 354f)
            put(sidebarExpanded, 258f to 354f)
            put(topDock, NativeHomeView.DOCK_W to NativeHomeView.DOCK_H)
            put(lowerDock, NativeHomeView.DOCK_W to NativeHomeView.DOCK_H)
            put(focusedCard, NativeHomeView.TILE_W to NativeHomeView.TILE_H)
            ccHeaderBadge?.let { put(it, 52f to 52f) }
            controlTiles?.forEachIndexed { i, v ->
                val tw = CcLogic.tileW(i)
                val th = CcLogic.tileH(i)
                if (i >= CcLogic.T_CTRL) {
                    val side = minOf(tw, th)
                    put(v, side to side)
                } else {
                    put(v, tw to th)
                }
            }
        }
        sizes.forEach { (v, size) ->
            val params = v.layoutParams as LayoutParams
            params.width = maxOf(1, (size.first * scale).toInt())
            params.height = maxOf(1, (size.second * scale).toInt())
            v.layoutParams = params
            shapes.remove(v)
        }
    }

    fun applyGlassIntensity(intensity: Float) {
        val t = intensity.coerceIn(0f, 1f)
        val glassDark = GlassMotion.effectiveGlassDark(home.dark)
        val reduced = GlassMotion.reduceTransparency
        for (surface in allSurfaces) {
            surface.blurAmount = if (reduced) 0.16f else (0.008f + 0.036f * t)
            surface.displacementScale = if (reduced) 10f else (28f + 36f * t)
            surface.refractionHeight = if (reduced) 20f else (56f + 52f * t)
            surface.saturation = 124f + 26f * t
            surface.glassTint = when {
                reduced && glassDark -> Color.argb(195, 16, 20, 30)
                reduced && !glassDark -> Color.argb(205, 244, 247, 252)
                glassDark -> Color.argb((8 + 14 * t).toInt(), 245, 249, 255)
                else -> Color.argb((26 + 30 * t).toInt(), 255, 255, 255)
            }
            surface.invalidate()
        }
    }

    fun sync() {
        if (width <= 0 || height <= 0) return
        ensureGeometry()
        val source = backdropProvider()
        if (captureSource !== source) bindBackdrop(source)
        val ccProgress = home.glassControlProgress().coerceIn(0f, 1f)
        if (home.idleMode || overlayOpen() || home.glassProfileOpen()) {
            movingThrottler.setActive(false)
            allSurfaces.forEach(::hide)
            return
        }
        val hasMovingSurfaces = ccProgress > .01f || home.zone == 0 || home.zone == 1 || home.zone == 2
        movingThrottler.setActive(movingBackdrop() && hasMovingSurfaces)

        val ccShowing = ccProgress > .01f
        if (ccShowing) hide(status)
        else {
            place(status, RectF(1680f, 32f, 1878f, 116f), 42f)
            val pillScale = if (home.zone == 2) 1.06f else 1f
            if (status.scaleX != pillScale) { status.scaleX = pillScale; status.scaleY = pillScale }
        }

        val scroll = home.glassScrollOffset()
        val sidebarAlpha = ((1f - scroll * 2.5f) * (1f - ccProgress * 1.6f)).coerceIn(0f, 1f)
        if (sidebarAlpha < .02f || ccShowing) {
            hide(sidebarCollapsed)
            hide(sidebarExpanded)
        } else {
            val sm = home.glassSidebarMix().coerceIn(0f, 1f)
            // Never push left < 0 (prevents LiquidGlassView from sampling off-screen black pixels).
            val left = 36f
            val sbW = 78f + (258f - 78f) * sm
            val sbR = 39f + 5f * sm
            hide(sidebarExpanded)
            place(sidebarCollapsed, RectF(left, 248f, left + sbW, 602f), sbR, sidebarAlpha)
        }

        // Only the top dock (row 0) has the Apple tvOS Liquid Glass capsule; lower rows float directly.
        val dockAlpha = (1f - ccProgress * 1.5f).coerceIn(0f, 1f)
        hide(lowerDock)
        val topVisible = home.glassVisibleCardIndices(0)
        if (topVisible.isEmpty() || dockAlpha < .02f) {
            hide(topDock)
        } else {
            val dockWidth = NativeHomeView.DOCK_W
            val y = NativeHomeView.ROW0_TOP - NativeHomeView.ROWS_SHIFT * scroll
            val prevY = topDock.translationY
            place(topDock, RectF((NativeHomeView.W - dockWidth) / 2f, y, (NativeHomeView.W + dockWidth) / 2f, y + NativeHomeView.DOCK_H), NativeHomeView.DOCK_R, dockAlpha)
            if (Math.abs(topDock.translationY - prevY) > 0.5f) topDock.invalidate()
        }

        if (home.zone == 0 && dockAlpha > .02f) {
            val row = home.vpos.coerceIn(0, 1)
            val visible = home.glassVisibleCardIndices(row)
            val position = visible.indexOf(home.col[row])
            if (position >= 0 && home.glassFocusAmount() > .01f) {
                val x = (NativeHomeView.W - visible.size * NativeHomeView.TILE_W - (visible.size - 1) * NativeHomeView.GAP) / 2f + position * (NativeHomeView.TILE_W + NativeHomeView.GAP)
                val y = NativeHomeView.ROW0_TOP - NativeHomeView.ROWS_SHIFT * scroll + row * (NativeHomeView.DOCK_H + NativeHomeView.ROW_GAP) + 1f + NativeHomeView.PAD_Y
                val focus = home.glassFocusAmount()
                val prevFx = focusedCard.translationX
                val prevFy = focusedCard.translationY
                val wasHidden = focusedCard.visibility != View.VISIBLE
                place(focusedCard, RectF(x, y, x + NativeHomeView.TILE_W, y + NativeHomeView.TILE_H), NativeHomeView.TILE_R, focus * dockAlpha)
                val zoom = 1f + .08f * focus
                if (focusedCard.scaleX != zoom) { focusedCard.scaleX = zoom; focusedCard.scaleY = zoom }
                if (wasHidden || Math.abs(focusedCard.translationX - prevFx) > 0.5f || Math.abs(focusedCard.translationY - prevFy) > 0.5f) {
                    focusedCard.invalidate()
                }
            } else hide(focusedCard)
        } else hide(focusedCard)

        if (!ccShowing) {
            ccWasShowing = false
            ccSettled = false
            ccHeaderBadge?.let(::hide)
            controlTiles?.forEach(::hide)
        } else {
            ensureControlCentreSurfaces()
            val badge = ccHeaderBadge ?: return
            val tiles = controlTiles ?: return
            val justOpened = !ccWasShowing
            ccWasShowing = true
            val justSettled = !ccSettled && ccProgress >= 0.96f
            if (justSettled) ccSettled = true
            val panelX = NativeHomeView.W - NativeControlCentre.INSET - NativeControlCentre.PW +
                (1f - ccProgress) * 140f
            val panelY = NativeControlCentre.INSET
            val badgeRad = if (home.cc.headerFocus == 1) 30f else 26f
            val badgeX = panelX + NativeControlCentre.PW - 130f - badgeRad
            val badgeY = panelY + 72f - badgeRad
            tmpRect.set(badgeX, badgeY, badgeX + badgeRad * 2f, badgeY + badgeRad * 2f)
            place(badge, tmpRect, badgeRad, ccProgress)
            if (justOpened || justSettled) badge.invalidate()
            if (home.cc.profileTabOpen || home.cc.customiseOpen) {
                tiles.forEach(::hide)
            } else for (i in 0 until CcLogic.COUNT) {
                val rawW = CcLogic.tileW(i); val rawH = CcLogic.tileH(i)
                val mini = i >= CcLogic.T_CTRL
                val tileW = if (mini) minOf(rawW, rawH) else rawW
                val tileH = if (mini) tileW else rawH
                val tileX = panelX + NativeControlCentre.GRID_X + CcLogic.tileX(i) + if (mini) (rawW - tileW) / 2f else 0f
                val tileY = panelY + NativeControlCentre.GRID_TOP + CcLogic.tileY(i)
                val radius = if (i == CcLogic.T_POWER) 56f else tileH / 2f
                val selected = home.cc.headerFocus == 0 && i == home.cc.sel
                val focus = if (selected) home.cc.selAmt.coerceIn(.45f, 1f) else .86f
                val lens = tiles[i]
                tmpRect.set(tileX, tileY, tileX + tileW, tileY + tileH)
                place(lens, tmpRect, radius, ccProgress * focus)
                val lift = if (selected) .024f + .034f * home.cc.selAmt.coerceIn(0f, 1f) else 0f
                val targetScale = 1f + lift
                if (lens.scaleX != targetScale) { lens.scaleX = targetScale; lens.scaleY = targetScale }
                if (controlSelected[i] != selected) {
                    controlSelected[i] = selected
                    lens.glassTint = if (selected) Color.argb(46, 255, 255, 255) else Color.argb(14, 247, 250, 255)
                    lens.bevelWidth = if (selected) 36f else 26f
                    lens.refractionHeight = if (selected) 84f else 58f
                    lens.invalidate()
                }
                if (justOpened || justSettled) lens.invalidate()
            }
        }
    }

    private fun place(view: LiquidGlassView, rect: RectF, radius: Float, alpha: Float = 1f) {
        if (alpha <= .01f) { hide(view); return }
        val scale = width / NativeHomeView.W
        val tx = rect.left * scale
        val ty = rect.top * scale
        val clampedAlpha = alpha.coerceIn(0f, 1f)
        if (view.translationX != tx) view.translationX = tx
        if (view.translationY != ty) view.translationY = ty
        if (view.alpha != clampedAlpha) view.alpha = clampedAlpha
        if (view.visibility != View.VISIBLE) view.visibility = View.VISIBLE
        val shape = Shape((rect.width() * scale).toInt(), (rect.height() * scale).toInt(), (radius * scale).toInt())
        if (shapes[view] != shape) {
            shapeRect.set(0f, 0f, shape.width.toFloat(), shape.height.toFloat())
            view.setPrimaryShape(shapeRect, radius * scale)
            shapes[view] = shape
        }
    }

    private fun hide(view: LiquidGlassView) {
        if (view.visibility != View.GONE) view.visibility = View.GONE
        if (view.scaleX != 1f) view.scaleX = 1f
        if (view.scaleY != 1f) view.scaleY = 1f
    }
}
