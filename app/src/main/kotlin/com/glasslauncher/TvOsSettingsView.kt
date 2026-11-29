package com.glasslauncher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.KeyEvent
import android.view.View

/** Native split-pane tvOS settings. All navigation is local to this modal and keeps Android settings as explicit sub-actions. */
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
            arrayOf("About Glass OS", "Toggle TMDB Hero", "Reset Home Layout"),
            arrayOf("Who's Watching?", "Manage Profiles"),
            arrayOf("Toggle Light / Dark Appearance", "Toggle Animated Background"),
            arrayOf("Sound Settings", "Volume"),
            arrayOf("Change Wi-Fi Network...", "Bluetooth"),
            arrayOf("Accessibility Settings (OS-Wide DS4)", "Controller Shortcuts"),
            arrayOf("All Apps", "Android App Settings"),
            arrayOf("Device Information", "Date & Time"),
        )
    }

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 1.5f }
    private val title = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = NativeTypography.bold; textSize = 46f }
    private val body = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = NativeTypography.medium; textSize = 25f }
    private val hint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = NativeTypography.regular; textSize = 19f }
    private val panel = RectF()
    private var category = 0
    private var option = 0
    private var pane = 0
    private var dark = true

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
        visibility = VISIBLE; requestFocus(); invalidate()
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
        canvas.save(); canvas.scale(scale, scale)
        fill.color = 0x99060A12.toInt(); canvas.drawRect(0f, 0f, W, H, fill)
        panel.set(175f, 92f, 1745f, 988f)
        home.drawBlurBackdrop(canvas, panel, 46f, panel.left, panel.top, 1f)
        fill.color = if (dark) 0xD9161C28.toInt() else 0xEAF1F4F8.toInt()
        canvas.drawRoundRect(panel, 46f, 46f, fill)
        fill.color = if (dark) 0xB70C111A.toInt() else 0xBFE5EAF0.toInt()
        val leftPane = RectF(195f, 112f, 650f, 968f); canvas.drawRoundRect(leftPane, 34f, 34f, fill)
        title.color = if (dark) Color.WHITE else 0xFF17202B.toInt()
        canvas.drawText("Settings", 235f, 180f, title)
        for (i in CATEGORIES.indices) {
            val y = 224f + i * 88f
            val row = RectF(216f, y - 42f, 628f, y + 34f)
            val focused = pane == 0 && category == i
            fill.color = if (focused) Color.WHITE else if (category == i) 0x373D95C7 else Color.TRANSPARENT
            canvas.drawRoundRect(row, 34f, 34f, fill)
            body.color = if (focused) 0xFF171B24.toInt() else if (dark) 0xFFF1F4F8.toInt() else 0xFF263344.toInt()
            canvas.drawText(CATEGORIES[i], 250f, y + 8f, body)
        }
        val x = 716f
        title.textSize = 39f; title.color = if (dark) Color.WHITE else 0xFF17202B.toInt()
        canvas.drawText(CATEGORIES[category], x, 185f, title); title.textSize = 46f
        line.color = if (dark) 0x35FFFFFF else 0x33313C4A
        canvas.drawLine(x, 218f, 1688f, 218f, line)
        for (i in OPTIONS[category].indices) {
            val y = 260f + i * 104f
            val row = RectF(x, y, 1680f, y + 78f)
            val focused = pane == 1 && option == i
            fill.color = if (focused) Color.WHITE else if (dark) 0x3BFFFFFF else 0x54FFFFFF
            canvas.drawRoundRect(row, 36f, 36f, fill)
            body.color = if (focused) 0xFF171B24.toInt() else if (dark) Color.WHITE else 0xFF253243.toInt()
            canvas.drawText(OPTIONS[category][i], x + 30f, y + 50f, body)
            if (category == 2 && i == 0) {
                hint.color = if (focused) 0xFF596574.toInt() else if (dark) 0xBBCDD6E2.toInt() else 0xFF637080.toInt()
                hint.textAlign = Paint.Align.RIGHT; canvas.drawText(if (dark) "Dark" else "Light", 1635f, y + 49f, hint); hint.textAlign = Paint.Align.LEFT
            }
        }
        hint.color = if (dark) 0xB8E4EAF2.toInt() else 0xFF566273.toInt()
        canvas.drawText("D-pad to navigate     OK to select     Circle to close", x, 918f, hint)
        canvas.restore()
    }
}
