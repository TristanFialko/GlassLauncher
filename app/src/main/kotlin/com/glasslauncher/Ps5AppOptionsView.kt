package com.glasslauncher

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.view.KeyEvent
import android.view.View

/**
 * Compact PS5-style Liquid Glass context options popover (matching PS5's floating card with
 * subtle rounded Liquid Glass refraction, crisp white focus border, divider, and "Keep in Home" toggle).
 */
class Ps5AppOptionsView(
    context: Context,
    private val home: NativeHomeView,
    private val onAction: (action: String, packageName: String, label: String) -> Unit,
) : View(context) {
    companion object {
        private const val W = 1920f
        private const val H = 1080f
        private const val MENU_W = 472f
        private const val ROW_H = 66f
        private const val PAD = 18f
        private const val RADIUS = 26f
    }

    private data class Item(
        val id: String,
        val label: String,
        val isToggle: Boolean = false,
        val dividerBefore: Boolean = false,
        val valueProvider: (() -> String)? = null,
    )

    private var openAmt = 0f
    private var openAnim: ValueAnimator? = null
    private var pkg = ""
    private var appLabel = ""
    private var isPinned = true
    private var isFolder = false
    private var dark = true
    private var sel = 0
    private var items: List<Item> = emptyList()

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val rowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = NativeTypography.semibold }
    private val rect = RectF()
    private val rowRect = RectF()
    private var cachedMenuH = -1f
    private var cachedDark = true
    private var cachedBgGrad: LinearGradient? = null
    private val sheenGrad = LinearGradient(0f, 0f, 0f, 120f, Color.argb(38, 255, 255, 255), Color.TRANSPARENT, Shader.TileMode.CLAMP)

    init {
        visibility = GONE
        isFocusable = true
        isFocusableInTouchMode = true
        NativeTypography.addListener {
            rowPaint.typeface = NativeTypography.semibold
            postInvalidate()
        }
    }

    fun isOpen(): Boolean = visibility == VISIBLE

    fun show(packageName: String, label: String, pinned: Boolean, folder: Boolean, darkTheme: Boolean) {
        pkg = packageName
        appLabel = label
        isPinned = pinned
        isFolder = folder
        dark = darkTheme
        sel = 0
        items = buildList {
            add(Item("open", if (folder) "Open Folder" else "Open"))
            add(Item("move", "Move / Drop into Folder"))
            if (!folder) {
                add(Item("folder", "New Folder"))
                add(Item("icon_style", "Icon Style", valueProvider = { GlassMotion.appIconStyleLabel(pkg) }))
                add(Item("uninstall", "Delete"))
                add(Item("pin", "Keep in Home", isToggle = true, dividerBefore = true))
            }
        }
        visibility = VISIBLE
        requestFocus()
        DualSenseController.tickOverlay(context)
        openAnim?.cancel()
        openAnim = ValueAnimator.ofFloat(openAmt, 1f).apply {
            duration = GlassMotion.dur(190L)
            interpolator = NativeHomeView.EASE
            addUpdateListener { openAmt = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    fun hide() {
        if (visibility != VISIBLE) return
        openAnim?.cancel()
        openAnim = ValueAnimator.ofFloat(openAmt, 0f).apply {
            duration = GlassMotion.dur(150L)
            interpolator = NativeHomeView.EASE
            addUpdateListener {
                openAmt = it.animatedValue as Float
                if (openAmt <= 0.01f) visibility = GONE
                invalidate()
            }
            start()
        }
        home.requestFocus()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val code = if (keyCode == KeyEvent.KEYCODE_BUTTON_B || keyCode == KeyEvent.KEYCODE_ESCAPE) KeyEvent.KEYCODE_BACK else keyCode
        when (code) {
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_BUTTON_X, KeyEvent.KEYCODE_MENU -> {
                home.host.playBack()
                hide()
                return true
            }
            KeyEvent.KEYCODE_DPAD_UP -> {
                if (sel > 0) { sel--; home.host.playNav(); invalidate() }
                return true
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                if (sel < items.lastIndex) { sel++; home.host.playNav(); invalidate() }
                return true
            }
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if (sel in items.indices && items[sel].valueProvider != null) {
                    home.host.playClick()
                    DualSenseController.tickConfirm(context)
                    onAction(if (code == KeyEvent.KEYCODE_DPAD_LEFT) "${items[sel].id}:prev" else items[sel].id, pkg, appLabel)
                    invalidate()
                }
                return true
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A -> {
                if (event.repeatCount == 0 && sel in items.indices) {
                    val chosen = items[sel]
                    home.host.playClick()
                    DualSenseController.tickConfirm(context)
                    if (chosen.isToggle) {
                        isPinned = !isPinned
                        onAction(chosen.id, pkg, appLabel)
                        invalidate()
                    } else if (chosen.valueProvider != null) {
                        onAction(chosen.id, pkg, appLabel)
                        invalidate()
                    } else {
                        hide()
                        onAction(chosen.id, pkg, appLabel)
                    }
                }
                return true
            }
            else -> return true
        }
    }

    override fun onDraw(canvas: Canvas) {
        val p = openAmt.coerceIn(0f, 1f)
        if (p <= 0.01f || items.isEmpty()) return
        val scale = width / W
        canvas.save()
        canvas.scale(scale, scale)

        // Subtle dim behind the floating popover
        fill.shader = null
        fill.color = Color.argb((76 * p).toInt(), 4, 8, 16)
        canvas.drawRect(0f, 0f, W, H, fill)

        val extraDiv = if (items.any { it.dividerBefore }) 22f else 0f
        val menuH = PAD * 2f + items.size * ROW_H + extraDiv
        val mx = (W - MENU_W) / 2f
        val my = (H - menuH) / 2f - 48f + (1f - p) * 24f

        val glassDark = GlassMotion.effectiveGlassDark(dark)
        val sc = 0.95f + 0.05f * p
        canvas.scale(sc, sc, mx + MENU_W / 2f, my + menuH / 2f)

        // Liquid Glass translucent frosted card body (cached gradient — zero per-frame shader allocations)
        if (cachedBgGrad == null || cachedMenuH != menuH || cachedDark != glassDark) {
            cachedMenuH = menuH
            cachedDark = glassDark
            cachedBgGrad = LinearGradient(
                0f, 0f, MENU_W * 0.65f, menuH,
                if (glassDark) Color.argb(212, 36, 44, 58) else Color.argb(226, 242, 246, 252),
                if (glassDark) Color.argb(224, 20, 25, 36) else Color.argb(232, 224, 232, 244),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.save()
        canvas.translate(mx, my)
        rect.set(0f, 0f, MENU_W, menuH)
        fill.shader = cachedBgGrad
        fill.alpha = (255 * p).toInt()
        canvas.drawRoundRect(rect, RADIUS, RADIUS, fill)
        fill.shader = sheenGrad
        canvas.drawRoundRect(rect, RADIUS, RADIUS, fill)
        fill.shader = null
        fill.alpha = 255
        canvas.restore()
        rect.set(mx, my, mx + MENU_W, my + menuH)

        // Crisp refractive outer rim
        stroke.strokeWidth = 1.8f
        stroke.color = if (glassDark) Color.argb((125 * p).toInt(), 255, 255, 255) else Color.argb((160 * p).toInt(), 255, 255, 255)
        canvas.drawRoundRect(rect, RADIUS, RADIUS, stroke)

        val ink = if (glassDark) Color.WHITE else 0xFF141B26.toInt()
        rowPaint.typeface = NativeTypography.semibold
        rowPaint.textSize = NativeTypography.sp(25f).coerceIn(21f, 31f)
        val fm = rowPaint.fontMetrics

        var ry = my + PAD
        for (i in items.indices) {
            val item = items[i]
            if (item.dividerBefore) {
                ry += 10f
                fill.color = if (glassDark) Color.argb((60 * p).toInt(), 255, 255, 255) else Color.argb((45 * p).toInt(), 0, 0, 0)
                canvas.drawRect(mx + 26f, ry, mx + MENU_W - 26f, ry + 1.5f, fill)
                ry += 12f
            }

            val focused = i == sel
            rowRect.set(mx + 12f, ry + 3f, mx + MENU_W - 12f, ry + ROW_H - 3f)
            if (focused) {
                // PS5 crisp glowing white border + subtle glass lift (matching IMG_3619.HEIC)
                fill.color = if (glassDark) Color.argb((44 * p).toInt(), 255, 255, 255) else Color.argb((130 * p).toInt(), 255, 255, 255)
                canvas.drawRoundRect(rowRect, 14f, 14f, fill)
                stroke.strokeWidth = 2.6f
                stroke.color = if (glassDark) Color.argb((245 * p).toInt(), 255, 255, 255) else 0xFF0A84FF.toInt()
                canvas.drawRoundRect(rowRect, 14f, 14f, stroke)
            }

            rowPaint.color = if (focused) ink else Color.argb((215 * p).toInt(), Color.red(ink), Color.green(ink), Color.blue(ink))
            val baseline = ry + ROW_H / 2f - (fm.ascent + fm.descent) / 2f
            canvas.drawText(item.label, mx + 34f, baseline, rowPaint)

            if (item.valueProvider != null) {
                val valText = item.valueProvider.invoke()
                val prevAlign = rowPaint.textAlign
                val prevSize = rowPaint.textSize
                rowPaint.textAlign = Paint.Align.RIGHT
                rowPaint.textSize = NativeTypography.sp(21f).coerceIn(18f, 26f)
                rowPaint.color = if (focused) ink else Color.argb((175 * p).toInt(), Color.red(ink), Color.green(ink), Color.blue(ink))
                canvas.drawText(valText, mx + MENU_W - 34f, baseline, rowPaint)
                rowPaint.textAlign = prevAlign
                rowPaint.textSize = prevSize
            }
            if (item.isToggle) {
                // Sleek pill toggle switch on the right ("Keep in Home" — matching IMG_3619.HEIC)
                val swW = 62f
                val swH = 34f
                val swRight = mx + MENU_W - 34f
                val swLeft = swRight - swW
                val swCy = ry + ROW_H / 2f
                rowRect.set(swLeft, swCy - swH / 2f, swRight, swCy + swH / 2f)
                fill.color = if (isPinned) Color.argb((235 * p).toInt(), 255, 255, 255) else Color.argb((70 * p).toInt(), 255, 255, 255)
                canvas.drawRoundRect(rowRect, swH / 2f, swH / 2f, fill)
                val knobR = 13f
                val knobCx = if (isPinned) swRight - swH / 2f else swLeft + swH / 2f
                fill.color = if (isPinned) 0xFF1A2230.toInt() else Color.argb((215 * p).toInt(), 255, 255, 255)
                canvas.drawCircle(knobCx, swCy, knobR, fill)
            }
            ry += ROW_H
        }

        canvas.restore()
    }
}
