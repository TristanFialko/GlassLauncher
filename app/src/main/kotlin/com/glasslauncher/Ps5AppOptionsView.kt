package com.glasslauncher

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.KeyEvent
import android.view.View

/**
 * PS5-style frosted right-hand App Options Sheet triggered by pressing Square (□) on any Home app card.
 * Combines PS5's quick per-app context menu with PS4's beloved Home folder & organization actions.
 */
class Ps5AppOptionsView(
    context: Context,
    private val home: NativeHomeView,
    private val onAction: (action: String, packageName: String, label: String) -> Unit,
) : View(context) {
    companion object {
        private const val W = 1920f
        private const val H = 1080f
        private const val PANEL_W = 540f
    }

    private data class Item(val id: String, val label: String, val detail: String)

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
    private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = NativeTypography.semibold; textSize = 34f }
    private val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = NativeTypography.regular; textSize = 20f }
    private val rowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = NativeTypography.semibold; textSize = 24f }
    private val detailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = NativeTypography.regular; textSize = 17f }
    private val rect = RectF()

    init {
        visibility = GONE
        isFocusable = true
        isFocusableInTouchMode = true
        NativeTypography.addListener {
            titlePaint.typeface = NativeTypography.semibold
            subPaint.typeface = NativeTypography.regular
            rowPaint.typeface = NativeTypography.semibold
            detailPaint.typeface = NativeTypography.regular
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
            add(Item("open", if (folder) "Open Folder" else "Open $label", "Launch immediately"))
            add(Item("move", "Move / Reorder on Home", "Reposition tile on dock"))
            if (!folder) {
                add(Item("folder", "Add to Home Folder", "PS4-style custom folder grouping"))
                add(Item("pin", if (pinned) "Unpin from Home" else "Pin to Home", if (pinned) "Remove from Home dock" else "Keep on Home dock"))
                add(Item("info", "App Info & Storage", "Force stop, cache & permissions"))
                add(Item("uninstall", "Uninstall App", "Remove from Android TV"))
            }
        }
        visibility = VISIBLE
        requestFocus()
        DualSenseController.tickOverlay(context)
        openAnim?.cancel()
        openAnim = ValueAnimator.ofFloat(openAmt, 1f).apply {
            duration = GlassMotion.dur(220L)
            interpolator = NativeHomeView.EASE
            addUpdateListener { openAmt = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    fun hide() {
        if (visibility != VISIBLE) return
        openAnim?.cancel()
        openAnim = ValueAnimator.ofFloat(openAmt, 0f).apply {
            duration = GlassMotion.dur(170L)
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
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A -> {
                if (event.repeatCount == 0 && sel in items.indices) {
                    val chosen = items[sel]
                    home.host.playClick()
                    DualSenseController.tickConfirm(context)
                    hide()
                    onAction(chosen.id, pkg, appLabel)
                }
                return true
            }
            else -> return true
        }
    }

    override fun onDraw(canvas: Canvas) {
        val p = openAmt.coerceIn(0f, 1f)
        if (p <= 0.01f) return
        val scale = width / W
        canvas.save()
        canvas.scale(scale, scale)

        // Subtle backdrop dim
        fill.shader = null
        fill.color = Color.argb((125 * p).toInt(), 6, 10, 18)
        canvas.drawRect(0f, 0f, W, H, fill)

        // Right-hand frosted PS5 Liquid Glass sheet
        val px = W - PANEL_W - 44f + (1f - p) * 90f
        val py = 72f
        val ph = H - 144f
        rect.set(px, py, px + PANEL_W, py + ph)
        fill.color = if (dark) Color.argb((232 * p).toInt(), 18, 24, 36) else Color.argb((238 * p).toInt(), 240, 244, 250)
        canvas.drawRoundRect(rect, 44f, 44f, fill)
        stroke.strokeWidth = 2f
        stroke.color = if (dark) Color.argb((95 * p).toInt(), 255, 255, 255) else Color.argb((120 * p).toInt(), 255, 255, 255)
        canvas.drawRoundRect(rect, 44f, 44f, stroke)

        val ink = if (dark) Color.WHITE else 0xFF151C28.toInt()
        val muted = if (dark) Color.argb((180 * p).toInt(), 200, 212, 230) else Color.argb((185 * p).toInt(), 70, 84, 104)

        titlePaint.color = ink
        val clippedTitle = if (appLabel.length > 22) appLabel.take(21) + "…" else appLabel
        canvas.drawText(clippedTitle, px + 40f, py + 76f, titlePaint)
        subPaint.color = muted
        canvas.drawText("OPTIONS", px + 40f, py + 112f, subPaint)

        var ry = py + 152f
        val rowH = 92f
        val rowGap = 16f
        for (i in items.indices) {
            val item = items[i]
            val focused = i == sel
            rect.set(px + 28f, ry, px + PANEL_W - 28f, ry + rowH)
            fill.color = when {
                focused -> Color.WHITE
                dark -> Color.argb((34 * p).toInt(), 255, 255, 255)
                else -> Color.argb((190 * p).toInt(), 255, 255, 255)
            }
            canvas.drawRoundRect(rect, 30f, 30f, fill)
            stroke.strokeWidth = if (focused) 2.2f else 1.2f
            stroke.color = if (focused) Color.WHITE else Color.argb((55 * p).toInt(), 255, 255, 255)
            canvas.drawRoundRect(rect, 30f, 30f, stroke)

            rowPaint.color = if (focused) 0xFF141822.toInt() else ink
            canvas.drawText(item.label, px + 54f, ry + 42f, rowPaint)
            detailPaint.color = if (focused) 0xFF4C5A6E.toInt() else muted
            canvas.drawText(item.detail, px + 54f, ry + 70f, detailPaint)
            ry += rowH + rowGap
        }

        PlayStationPrompts.drawCenteredBar(
            canvas,
            listOf(
                PlayStationPrompts.Item(PlayStationPrompts.Button.CROSS, "SELECT"),
                PlayStationPrompts.Item(PlayStationPrompts.Button.CIRCLE, "CLOSE"),
            ),
            px + PANEL_W / 2f,
            py + ph - 44f,
            textSize = 18f,
            alpha = p * 0.94f,
            gap = 28f,
        )
        canvas.restore()
    }
}
