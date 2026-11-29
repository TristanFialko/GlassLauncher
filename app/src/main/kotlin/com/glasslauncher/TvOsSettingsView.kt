package com.glasslauncher

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.KeyEvent
import android.view.View

/** Revamped Apple tvOS split-pane Settings with SF Symbols icons, background picker, and smooth open animation. */
class TvOsSettingsView(
    context: Context,
    private val home: NativeHomeView,
    private val onClose: () -> Unit,
    private val onAction: (String, String) -> Unit,
) : View(context) {
    companion object {
        const val W = 1920f
        const val H = 1080f
        val CATEGORIES = arrayOf("General", "Profiles", "Display & Appearance", "Audio", "Network", "Remotes & DS4", "Apps", "System")
        private val OPTIONS = arrayOf(
            arrayOf("About Glass OS", "Toggle TMDB / Top Movies Hero", "Reset Home Layout"),
            arrayOf("Who's Watching?", "Manage Profiles"),
            arrayOf("Toggle Light / Dark Appearance", "Choose Aerial / Background", "Toggle Animated Background"),
            arrayOf("Sound Settings", "Volume"),
            arrayOf("Change Wi-Fi Network...", "Bluetooth"),
            arrayOf("Accessibility Settings (OS-Wide DS4)", "Controller Shortcuts"),
            arrayOf("All Apps", "Android App Settings"),
            arrayOf("Device Information", "Date & Time"),
        )
    }

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.5f }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 1.5f }
    private val title = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = NativeTypography.bold; textSize = 46f }
    private val body = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = NativeTypography.semibold; textSize = 24f }
    private val hint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = NativeTypography.regular; textSize = 19f }
    private val panel = RectF()
    private var category = 0
    private var option = 0
    private var pane = 0
    private var dark = true
    private var openAmt = 0f
    private var openAnim: ValueAnimator? = null
    var statusProvider: ((Int, Int) -> String?)? = null

    init { isFocusable = true; isFocusableInTouchMode = true }

    fun show(themeDark: Boolean, initialKind: String = "main") {
        dark = themeDark
        category = when (initialKind) {
            "profiles" -> 1
            "display" -> 2
            "sound", "audio" -> 3
            "wifi", "network" -> 4
            "remote", "accessibility" -> 5
            "apps" -> 6
            "device", "system" -> 7
            else -> 0
        }
        option = 0; pane = 1
        visibility = VISIBLE; requestFocus()
        openAnim?.cancel()
        openAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 250L
            interpolator = NativeHomeView.EASE
            addUpdateListener { openAmt = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    fun isOpen() = visibility == VISIBLE

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (!isOpen()) return false
        when (keyCode) {
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_BUTTON_B -> { onClose(); return true }
            KeyEvent.KEYCODE_DPAD_UP -> if (pane == 0) category = (category - 1).coerceAtLeast(0) else option = (option - 1).coerceAtLeast(0)
            KeyEvent.KEYCODE_DPAD_DOWN -> if (pane == 0) category = (category + 1).coerceAtMost(CATEGORIES.lastIndex) else option = (option + 1).coerceAtMost(OPTIONS[category].lastIndex)
            KeyEvent.KEYCODE_DPAD_LEFT -> { pane = 0; option = 0 }
            KeyEvent.KEYCODE_DPAD_RIGHT -> { pane = 1; option = 0 }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A -> {
                if (event.repeatCount == 0) {
                    if (pane == 0) { pane = 1; option = 0 }
                    else onAction(CATEGORIES[category], OPTIONS[category][option])
                }
            }
            else -> return true
        }
        invalidate(); return true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val scale = width / W
        val p = openAmt.coerceIn(0f, 1f)
        canvas.save(); canvas.scale(scale, scale)
        fill.color = Color.argb((156 * p).toInt(), 6, 10, 18); canvas.drawRect(0f, 0f, W, H, fill)
        canvas.scale(0.95f + 0.05f * p, 0.95f + 0.05f * p, W / 2f, H / 2f)

        panel.set(175f, 92f, 1745f, 988f)
        home.drawBlurBackdrop(canvas, panel, 48f, panel.left, panel.top, p)
        fill.color = if (dark) Color.argb((222 * p).toInt(), 20, 26, 38) else Color.argb((238 * p).toInt(), 241, 244, 248)
        canvas.drawRoundRect(panel, 48f, 48f, fill)
        stroke.color = if (dark) 0x42FFFFFF else 0x2E000000
        canvas.drawRoundRect(panel, 48f, 48f, stroke)

        fill.color = if (dark) Color.argb((184 * p).toInt(), 12, 17, 26) else Color.argb((200 * p).toInt(), 229, 234, 240)
        val leftPane = RectF(195f, 112f, 668f, 968f); canvas.drawRoundRect(leftPane, 36f, 36f, fill)
        val ink = if (dark) Color.WHITE else 0xFF17202B.toInt()
        title.color = ink
        canvas.drawText("Settings", 236f, 180f, title)

        for (i in CATEGORIES.indices) {
            val y = 228f + i * 88f
            val row = RectF(216f, y - 42f, 646f, y + 34f)
            val focused = pane == 0 && category == i
            fill.color = if (focused) Color.WHITE else if (category == i) (if (dark) 0x38FFFFFF else 0x373D95C7) else Color.TRANSPARENT
            canvas.drawRoundRect(row, 36f, 36f, fill)
            val rowInk = if (focused) 0xFF171B24.toInt() else if (dark) 0xFFF1F4F8.toInt() else 0xFF263344.toInt()
            drawCategoryIcon(canvas, i, 256f, y - 4f, 15f, rowInk, p)
            body.color = rowInk
            canvas.drawText(CATEGORIES[i], 292f, y + 6f, body)
        }

        val x = 724f
        title.textSize = 39f; title.color = ink
        canvas.drawText(CATEGORIES[category], x, 185f, title); title.textSize = 46f
        line.color = if (dark) 0x35FFFFFF else 0x33313C4A
        canvas.drawLine(x, 218f, 1688f, 218f, line)

        for (i in OPTIONS[category].indices) {
            val y = 260f + i * 104f
            val row = RectF(x, y, 1680f, y + 80f)
            val focused = pane == 1 && option == i
            fill.color = if (focused) Color.WHITE else if (dark) 0x26FFFFFF else 0x66FFFFFF
            canvas.drawRoundRect(row, 40f, 40f, fill)
            body.color = if (focused) 0xFF171B24.toInt() else ink
            canvas.drawText(OPTIONS[category][i], x + 32f, y + 50f, body)
            val status = statusProvider?.invoke(category, i) ?: if (category == 2 && i == 0) (if (dark) "Dark" else "Light") else null
            if (!status.isNullOrEmpty()) {
                hint.color = if (focused) 0xFF596574.toInt() else if (dark) 0xBBCDD6E2.toInt() else 0xFF637080.toInt()
                hint.textAlign = Paint.Align.RIGHT
                canvas.drawText(status, 1640f, y + 49f, hint)
                hint.textAlign = Paint.Align.LEFT
            }
        }
        hint.color = if (dark) 0xB8E4EAF2.toInt() else 0xFF566273.toInt()
        canvas.drawText("D-pad to navigate     OK to select     Circle to close", x, 918f, hint)
        canvas.restore()
    }

    private fun drawCategoryIcon(c: Canvas, idx: Int, cx: Float, cy: Float, s: Float, ink: Int, a: Float) {
        when (idx) {
            0 -> NativeIcons.gear(c, cx, cy, s, ink, a)
            1 -> NativeIcons.personLock(c, cx, cy, s, ink, a)
            2 -> NativeIcons.moon(c, cx, cy, s, ink, a)
            3 -> NativeIcons.airplay(c, cx, cy, s, ink, a)
            4 -> NativeIcons.wifi(c, cx, cy, s, ink, a, true)
            5 -> NativeIcons.gamepad(c, cx, cy, s, ink, a)
            6 -> NativeIcons.grid(c, cx, cy, s, ink, a)
            else -> NativeIcons.device(c, cx, cy, s, ink, a)
        }
    }
}
