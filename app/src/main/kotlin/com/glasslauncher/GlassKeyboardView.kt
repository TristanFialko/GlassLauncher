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
 * Unified OS-wide Liquid Glass Keyboard overlay matching Glass Launcher's frosted Search keyboard
 * (without the left suggestions column). Used for Rename Folder, Add/Rename Profile, TMDB Key, etc.
 */
class GlassKeyboardView(
    context: Context,
    private val home: NativeHomeView,
) : View(context) {
    companion object {
        private const val W = 1920f
        private const val H = 1080f
        private const val CARD_W = 1220f
        private const val CARD_H = 660f
        private val LETTERS = arrayOf(
            arrayOf("q", "w", "e", "r", "t", "y", "u", "i", "o", "p"),
            arrayOf("a", "s", "d", "f", "g", "h", "j", "k", "l", "shift"),
            arrayOf("z", "x", "c", "v", "b", "n", "m", ".", "-", "back"),
            arrayOf("123", "space", "clear", "done"),
        )
        private val SYMBOLS = arrayOf(
            arrayOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0"),
            arrayOf("@", "#", "$", "_", "&", "-", "+", "(", ")", "abc"),
            arrayOf("*", "\"", "'", ":", ";", "!", "?", "/", ".", "back"),
            arrayOf("abc", "space", "clear", "done"),
        )
    }

    private var openAmt = 0f
    private var openAnim: ValueAnimator? = null
    private var dark = true
    private var titleText = ""
    private var placeholderText = ""
    private var confirmLabel = "done"
    private var value = StringBuilder()
    private var onConfirm: ((String) -> Unit)? = null
    private var symbolsMode = false
    private var shift = false
    private var row = 1
    private var col = 0

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = NativeTypography.semibold }
    private val inputPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = NativeTypography.semibold }
    private val keyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = NativeTypography.bold; textAlign = Paint.Align.CENTER }
    private val rect = RectF()
    private val keyRect = RectF()

    init {
        visibility = GONE
        isFocusable = true
        isFocusableInTouchMode = true
        NativeTypography.addListener {
            titlePaint.typeface = NativeTypography.semibold
            inputPaint.typeface = NativeTypography.semibold
            keyPaint.typeface = NativeTypography.bold
            postInvalidate()
        }
    }

    fun isOpen(): Boolean = visibility == VISIBLE

    fun show(
        title: String,
        initialText: String = "",
        placeholder: String = "Type here…",
        confirmButton: String = "done",
        darkTheme: Boolean = true,
        onSubmit: (String) -> Unit,
    ) {
        titleText = title
        placeholderText = placeholder
        confirmLabel = confirmButton
        value = StringBuilder(initialText)
        onConfirm = onSubmit
        dark = darkTheme
        symbolsMode = false
        shift = false
        row = 1
        col = 0
        visibility = VISIBLE
        requestFocus()
        DualSenseController.tickOverlay(context)
        openAnim?.cancel()
        openAnim = ValueAnimator.ofFloat(openAmt, 1f).apply {
            duration = GlassMotion.dur(210L)
            interpolator = NativeHomeView.EASE
            addUpdateListener { openAmt = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    fun hide() {
        if (visibility != VISIBLE) return
        onConfirm = null
        openAnim?.cancel()
        openAnim = ValueAnimator.ofFloat(openAmt, 0f).apply {
            duration = GlassMotion.dur(160L)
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

    private fun activeRows() = if (symbolsMode) SYMBOLS else LETTERS

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val code = if (keyCode == KeyEvent.KEYCODE_BUTTON_B || keyCode == KeyEvent.KEYCODE_ESCAPE) KeyEvent.KEYCODE_BACK else keyCode
        val rows = activeRows()
        when (code) {
            KeyEvent.KEYCODE_BACK -> { home.host.playBack(); hide(); return true }
            KeyEvent.KEYCODE_BUTTON_X, KeyEvent.KEYCODE_DEL -> {
                if (value.isNotEmpty()) { value.deleteCharAt(value.length - 1); home.host.playBack(); invalidate() }
                return true
            }
            KeyEvent.KEYCODE_BUTTON_Y -> {
                value.append(' '); home.host.playClick(); invalidate(); return true
            }
            KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_BUTTON_R1 -> {
                symbolsMode = !symbolsMode
                col = col.coerceIn(0, activeRows()[row].lastIndex)
                home.host.playNav(); invalidate(); return true
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                if (col > 0) { col--; home.host.playNav(); invalidate() }
                return true
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if (col < rows[row].lastIndex) { col++; home.host.playNav(); invalidate() }
                return true
            }
            KeyEvent.KEYCODE_DPAD_UP -> {
                if (row > 0) {
                    val prevFrac = col.toFloat() / rows[row].lastIndex.coerceAtLeast(1)
                    row--
                    col = (prevFrac * rows[row].lastIndex).toInt().coerceIn(0, rows[row].lastIndex)
                    home.host.playNav(); invalidate()
                }
                return true
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                if (row < rows.lastIndex) {
                    val prevFrac = col.toFloat() / rows[row].lastIndex.coerceAtLeast(1)
                    row++
                    col = (prevFrac * rows[row].lastIndex).toInt().coerceIn(0, rows[row].lastIndex)
                    home.host.playNav(); invalidate()
                }
                return true
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A -> {
                if (event.repeatCount == 0) pressKey(rows[row][col])
                return true
            }
            else -> {
                // Physical keyboard typing support
                val ch = event.unicodeChar
                if (ch in 32..126) {
                    value.append(ch.toChar())
                    home.host.playClick()
                    invalidate()
                    return true
                }
                return true
            }
        }
    }

    private fun pressKey(k: String) {
        when (k) {
            "shift" -> { shift = !shift; home.host.playClick() }
            "back" -> { if (value.isNotEmpty()) value.deleteCharAt(value.length - 1); home.host.playBack() }
            "123" -> { symbolsMode = true; col = col.coerceIn(0, SYMBOLS[row].lastIndex); home.host.playClick() }
            "abc" -> { symbolsMode = false; col = col.coerceIn(0, LETTERS[row].lastIndex); home.host.playClick() }
            "space" -> { value.append(' '); home.host.playClick() }
            "clear" -> { value.setLength(0); home.host.playBack() }
            "done" -> {
                val cb = onConfirm
                val result = value.toString()
                home.host.playClick()
                DualSenseController.tickConfirm(context)
                hide()
                cb?.invoke(result)
                return
            }
            else -> {
                value.append(if (shift && !symbolsMode) k.uppercase() else k)
                if (shift) shift = false
                home.host.playClick()
            }
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val p = openAmt.coerceIn(0f, 1f)
        if (p <= 0.01f) return
        val scale = width / W
        canvas.save()
        canvas.scale(scale, scale)

        val glassDark = GlassMotion.effectiveGlassDark(dark)
        fill.shader = null
        fill.color = if (glassDark) Color.argb((148 * p).toInt(), 6, 10, 18) else Color.argb((130 * p).toInt(), 210, 220, 236)
        canvas.drawRect(0f, 0f, W, H, fill)

        val cx = (W - CARD_W) / 2f
        val cy = (H - CARD_H) / 2f + (1f - p) * 28f
        val sc = 0.94f + 0.06f * p
        canvas.scale(sc, sc, W / 2f, H / 2f)

        // Translucent frosted Liquid Glass keyboard panel
        rect.set(cx, cy, cx + CARD_W, cy + CARD_H)
        fill.shader = LinearGradient(
            cx, cy, cx + CARD_W * 0.4f, cy + CARD_H,
            if (glassDark) Color.argb((188 * p).toInt(), 36, 44, 60) else Color.argb((220 * p).toInt(), 244, 248, 255),
            if (glassDark) Color.argb((208 * p).toInt(), 18, 22, 34) else Color.argb((228 * p).toInt(), 222, 230, 242),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRoundRect(rect, 46f, 46f, fill)
        fill.shader = null

        fill.shader = LinearGradient(
            cx, cy, cx, cy + 160f,
            Color.argb((46 * p).toInt(), 255, 255, 255),
            Color.TRANSPARENT,
            Shader.TileMode.CLAMP,
        )
        canvas.drawRoundRect(rect, 46f, 46f, fill)
        fill.shader = null

        stroke.strokeWidth = 2f
        stroke.color = Color.argb((135 * p).toInt(), 255, 255, 255)
        canvas.drawRoundRect(rect, 46f, 46f, stroke)

        val ink = if (glassDark) Color.WHITE else 0xFF141B26.toInt()
        val muted = if (glassDark) Color.argb((170 * p).toInt(), 210, 220, 236) else Color.argb((170 * p).toInt(), 80, 92, 112)

        // Title
        titlePaint.color = muted
        titlePaint.textSize = NativeTypography.sp(22f).coerceIn(18f, 26f)
        canvas.drawText(titleText.uppercase(), cx + 52f, cy + 56f, titlePaint)

        // Input pill matching Search keyboard style
        val inRect = RectF(cx + 46f, cy + 74f, cx + CARD_W - 46f, cy + 154f)
        fill.color = if (glassDark) Color.argb((52 * p).toInt(), 255, 255, 255) else Color.argb((185 * p).toInt(), 255, 255, 255)
        canvas.drawRoundRect(inRect, 32f, 32f, fill)
        stroke.strokeWidth = 1.6f
        stroke.color = Color.argb((105 * p).toInt(), 255, 255, 255)
        canvas.drawRoundRect(inRect, 32f, 32f, stroke)

        inputPaint.textSize = NativeTypography.sp(30f).coerceIn(24f, 36f)
        val fmIn = inputPaint.fontMetrics
        val inBase = inRect.centerY() - (fmIn.ascent + fmIn.descent) / 2f
        if (value.isEmpty()) {
            inputPaint.color = muted
            canvas.drawText(placeholderText, inRect.left + 32f, inBase, inputPaint)
        } else {
            inputPaint.color = ink
            val shown = value.toString()
            canvas.drawText("$shown|", inRect.left + 32f, inBase, inputPaint)
        }

        // Liquid Glass QWERTY / 123 keyboard grid
        val rows = activeRows()
        val kbLeft = cx + 46f
        val kbRight = cx + CARD_W - 46f
        val kbW = kbRight - kbLeft
        val gap = 14f
        val keyH = 86f
        var ky = cy + 186f

        for (rIdx in rows.indices) {
            val rKeys = rows[rIdx]
            if (rIdx < 3) {
                val kw = (kbW - gap * (rKeys.size - 1)) / rKeys.size
                for (cIdx in rKeys.indices) {
                    val kx = kbLeft + cIdx * (kw + gap)
                    drawKey(canvas, rKeys[cIdx], kx, ky, kw, keyH, rIdx == row && cIdx == col, glassDark, ink, p)
                }
            } else {
                // Bottom action row: [123/abc] [      space      ] [clear] [done]
                val weights = floatArrayOf(1.6f, 4.4f, 1.8f, 2.0f)
                val sumW = weights.sum()
                val avail = kbW - gap * (rKeys.size - 1)
                var kx = kbLeft
                for (cIdx in rKeys.indices) {
                    val kw = avail * (weights[cIdx] / sumW)
                    val label = if (rKeys[cIdx] == "done") confirmLabel else rKeys[cIdx]
                    drawKey(canvas, label, kx, ky, kw, keyH, rIdx == row && cIdx == col, glassDark, ink, p)
                    kx += kw + gap
                }
            }
            ky += keyH + gap
        }

        PlayStationPrompts.drawCenteredBar(
            canvas,
            listOf(
                PlayStationPrompts.Item(PlayStationPrompts.Button.CROSS, "SELECT"),
                PlayStationPrompts.Item(PlayStationPrompts.Button.SQUARE, "DELETE"),
                PlayStationPrompts.Item(PlayStationPrompts.Button.TRIANGLE, "SPACE"),
                PlayStationPrompts.Item(PlayStationPrompts.Button.CIRCLE, "CLOSE"),
                PlayStationPrompts.Item(PlayStationPrompts.Button.L1, "123 / ABC"),
            ),
            cx + CARD_W / 2f,
            cy + CARD_H - 34f,
            textSize = 18f,
            alpha = p * 0.92f,
            gap = 28f,
        )

        canvas.restore()
    }

    private fun drawKey(c: Canvas, raw: String, x: Float, y: Float, w: Float, h: Float, focused: Boolean, glassDark: Boolean, ink: Int, p: Float) {
        keyRect.set(x, y, x + w, y + h)
        fill.color = when {
            focused -> Color.WHITE
            glassDark -> Color.argb((38 * p).toInt(), 255, 255, 255)
            else -> Color.argb((175 * p).toInt(), 255, 255, 255)
        }
        c.drawRoundRect(keyRect, 22f, 22f, fill)
        stroke.strokeWidth = if (focused) 2.2f else 1.2f
        stroke.color = if (focused) Color.WHITE else Color.argb((68 * p).toInt(), 255, 255, 255)
        c.drawRoundRect(keyRect, 22f, 22f, stroke)

        val label = when (raw) {
            "shift" -> if (shift) "⇧" else "↑"
            "back" -> "⌫"
            else -> if (shift && !symbolsMode && raw.length == 1) raw.uppercase() else raw
        }
        keyPaint.color = if (focused) 0xFF141822.toInt() else ink
        keyPaint.textSize = NativeTypography.optical(if (label.length > 2) 24f else 28f).coerceIn(20f, 34f)
        val fm = keyPaint.fontMetrics
        val baseline = y + h / 2f - (fm.ascent + fm.descent) / 2f
        c.drawText(label, x + w / 2f, baseline, keyPaint)
    }
}
