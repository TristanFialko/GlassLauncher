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
) : FrameLayout(context) {
    private val status = glassView()
    private val sidebar = glassView()
    private val topDock = glassView()
    private val lowerDock = glassView()
    private val focusedCard = glassView().apply { enableDynamicBackground = false }
    private val controlTiles = Array(CcLogic.COUNT) { glassView().apply { enableDynamicBackground = false } }
    private val allSurfaces = listOf(status, sidebar, topDock, lowerDock, focusedCard) + controlTiles
    private data class Shape(val width: Int, val height: Int, val radius: Int)
    private val shapes = IdentityHashMap<LiquidGlassView, Shape>()
    private var captureSource: View? = null
    private var surfaceScale = 0f
    private var refreshIndex = 0
    private val movingThrottler = GlassBackdropThrottler(this, movingBackdrop, 180L) {
        for (step in allSurfaces.indices) {
            val index = (refreshIndex + step) % allSurfaces.size
            val surface = allSurfaces[index]
            if (surface.visibility == View.VISIBLE) {
                refreshIndex = (index + 1) % allSurfaces.size
                surface.invalidate()
                break
            }
        }
    }

    init {
        clipChildren = false
        clipToPadding = false
        setBackgroundColor(Color.TRANSPARENT)
        allSurfaces.forEach { addView(it, LayoutParams(1, 1)) }
        sidebar.pivotX = 0f
        sidebar.pivotY = 0f
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private fun glassView() = LiquidGlassView(context).apply {
        setBackgroundColor(Color.TRANSPARENT)
        material = GlassMaterial.CLEAR
        glassTint = Color.argb(12, 247, 250, 255)
        enableBackdropBlur = true
        enableCompatibleRefraction(classicAberration = .28f, modernDispersion = .12f)
        displacementScale = 22f
        blurAmount = .09f
        saturation = 112f
        bevelWidth = 24f
        refractionHeight = 54f
        refractionFalloff = 1.4f
        adaptiveLensScale = true
        enablePressEffect = false
        enableSensorHighlight = false
        enableDynamicBackground = false
        enableOptimizedCapture = true
        downsampleScale = 3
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
            put(sidebar, 258f to 354f)
            put(topDock, NativeHomeView.DOCK_W to NativeHomeView.DOCK_H)
            put(lowerDock, NativeHomeView.DOCK_W to NativeHomeView.DOCK_H)
            put(focusedCard, NativeHomeView.TILE_W to NativeHomeView.TILE_H)
        controlTiles.forEachIndexed { i, v -> put(v, CcLogic.tileW(i) to CcLogic.tileH(i)) }
        }
        sizes.forEach { (v, size) ->
            val params = v.layoutParams as LayoutParams
            params.width = maxOf(1, (size.first * scale).toInt())
            params.height = maxOf(1, (size.second * scale).toInt())
            v.layoutParams = params
            shapes.remove(v)
        }
    }

    fun sync() {
        if (width <= 0 || height <= 0) return
        ensureGeometry()
        val source = backdropProvider()
        if (captureSource !== source) bindBackdrop(source)
        val scale = width / NativeHomeView.W
        val ccProgress = home.glassControlProgress().coerceIn(0f, 1f)
        val hasMovingSurfaces = !home.idleMode && (ccProgress > .01f || home.zone == 0 || home.zone == 1)
        movingThrottler.setActive(movingBackdrop() && hasMovingSurfaces)
        if (home.idleMode) {
            allSurfaces.forEach(::hide)
            return
        }

        val ccShowing = ccProgress > .01f
        if (ccShowing || home.glassProfileOpen()) hide(status)
        else place(status, RectF(1680f, 32f, 1878f, 116f), 42f)

        val scroll = home.glassScrollOffset()
        val sidebarAlpha = (1f - scroll * 2.5f).coerceIn(0f, 1f)
        if (sidebarAlpha < .02f) hide(sidebar) else {
            val expanded = home.zone == 1
            val left = 36f - (1f - sidebarAlpha) * 60f
            val w = if (expanded) 258f else 78f
            place(sidebar, RectF(left, 248f, left + 258f, 602f), if (expanded) 44f else 39f, sidebarAlpha)
            sidebar.scaleX = if (expanded) 1f else 78f / 258f
        }

        for (row in 0..1) {
            val visible = home.glassVisibleCardIndices(row)
            val surface = if (row == 0) topDock else lowerDock
            if (visible.isEmpty()) { hide(surface); continue }
            val dockWidth = NativeHomeView.DOCK_W
            val y = NativeHomeView.ROW0_TOP - NativeHomeView.ROWS_SHIFT * scroll + row * (NativeHomeView.DOCK_H + NativeHomeView.ROW_GAP)
            place(surface, RectF((NativeHomeView.W - dockWidth) / 2f, y, (NativeHomeView.W + dockWidth) / 2f, y + NativeHomeView.DOCK_H), NativeHomeView.DOCK_R)
        }

        if (home.zone == 0) {
            val row = home.vpos.coerceIn(0, 1)
            val visible = home.glassVisibleCardIndices(row)
            val position = visible.indexOf(home.col[row])
            if (position >= 0 && home.glassFocusAmount() > .01f) {
                val x = (NativeHomeView.W - visible.size * NativeHomeView.TILE_W - (visible.size - 1) * NativeHomeView.GAP) / 2f + position * (NativeHomeView.TILE_W + NativeHomeView.GAP)
                val y = NativeHomeView.ROW0_TOP - NativeHomeView.ROWS_SHIFT * scroll + row * (NativeHomeView.DOCK_H + NativeHomeView.ROW_GAP) + 1f + NativeHomeView.PAD_Y
                val focus = home.glassFocusAmount()
                place(focusedCard, RectF(x, y, x + NativeHomeView.TILE_W, y + NativeHomeView.TILE_H), NativeHomeView.TILE_R, focus)
                val zoom = 1f + .08f * focus
                focusedCard.scaleX = zoom; focusedCard.scaleY = zoom
            } else hide(focusedCard)
        } else hide(focusedCard)

        if (!ccShowing) controlTiles.forEach(::hide) else {
            val panelX = NativeHomeView.W - NativeControlCentre.INSET - NativeControlCentre.PW +
                (1f - ccProgress) * (NativeControlCentre.PW + NativeControlCentre.INSET + 60f)
            val panelY = NativeControlCentre.INSET
            for (i in 0 until CcLogic.COUNT) {
                val tileX = panelX + NativeControlCentre.GRID_X + CcLogic.tileX(i)
                val tileY = panelY + NativeControlCentre.GRID_TOP + CcLogic.tileY(i)
                val tileW = CcLogic.tileW(i); val tileH = CcLogic.tileH(i)
                val radius = if (i == CcLogic.T_POWER) 56f else if (i >= CcLogic.T_CTRL) minOf(tileW, tileH) / 2f else tileH / 2f
                val selected = i == home.cc.sel
                val focus = if (selected) home.cc.selAmt.coerceIn(.35f, 1f) else .68f
                val lens = controlTiles[i]
                place(lens, RectF(tileX, tileY, tileX + tileW, tileY + tileH), radius, ccProgress * focus)
                val lift = if (selected) .018f + .032f * home.cc.selAmt.coerceIn(0f, 1f) else 0f
                lens.scaleX = 1f + lift
                lens.scaleY = 1f + lift
                lens.glassTint = if (selected) Color.argb(30, 255, 255, 255) else Color.argb(12, 247, 250, 255)
                lens.bevelWidth = if (selected) 30f else 24f
                lens.refractionHeight = if (selected) 72f else 54f
            }
        }
    }

    private fun place(view: LiquidGlassView, rect: RectF, radius: Float, alpha: Float = 1f) {
        if (alpha <= .01f) { hide(view); return }
        val scale = width / NativeHomeView.W
        view.translationX = rect.left * scale
        view.translationY = rect.top * scale
        view.alpha = alpha.coerceIn(0f, 1f)
        view.visibility = View.VISIBLE
        val shape = Shape((rect.width() * scale).toInt(), (rect.height() * scale).toInt(), (radius * scale).toInt())
        if (shapes[view] != shape) {
            view.setPrimaryShape(RectF(0f, 0f, shape.width.toFloat(), shape.height.toFloat()), radius * scale)
            shapes[view] = shape
        }
    }

    private fun hide(view: LiquidGlassView) {
        if (view.visibility != View.GONE) view.visibility = View.GONE
        if (view.scaleX != 1f) view.scaleX = 1f
        if (view.scaleY != 1f) view.scaleY = 1f
    }
}
