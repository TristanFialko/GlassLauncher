package com.glasslauncher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.KeyEvent
import android.view.View

/** Compact native "Who's Watching?" popover over the Home hero. */
class ProfileSwitcherView(
    context: Context,
    private val home: NativeHomeView,
    private val onSelect: (String) -> Unit,
    private val onAdd: () -> Unit,
    private val onClose: () -> Unit,
) : View(context) {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f }
    private val title = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = NativeTypography.bold; textSize = 40f }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = NativeTypography.semibold; textSize = 24f }
    private val hint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = NativeTypography.regular; textSize = 19f }
    private val panel = RectF()
    private var profiles = arrayOf("Tristan", "Guest")
    private var active = "Tristan"
    private var selected = 0
    private var dark = true

    init { isFocusable = true; isFocusableInTouchMode = true }

    fun show(profileNames: Array<String>, current: String, darkMode: Boolean) {
        profiles = profileNames
        active = current
        dark = darkMode
        selected = profiles.indexOf(current).coerceAtLeast(0)
        visibility = VISIBLE; requestFocus(); invalidate()
    }

    fun isOpen() = visibility == VISIBLE

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (!isOpen()) return false
        when (keyCode) {
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_BUTTON_B -> { onClose(); return true }
            KeyEvent.KEYCODE_DPAD_LEFT -> selected = (selected - 1).coerceAtLeast(0)
            KeyEvent.KEYCODE_DPAD_RIGHT -> selected = (selected + 1).coerceAtMost(profiles.size)
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> return true
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A -> {
                if (event.repeatCount == 0) if (selected == profiles.size) onAdd() else onSelect(profiles[selected])
                return true
            }
            else -> return true
        }
        invalidate(); return true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val scale = width / NativeHomeView.W
        canvas.save(); canvas.scale(scale, scale)
        fill.color = 0x73030810; canvas.drawRect(0f, 0f, NativeHomeView.W, NativeHomeView.H, fill)
        panel.set(1060f, 128f, 1855f, 550f)
        home.drawBlurBackdrop(canvas, panel, 42f, panel.left, panel.top, 1f)
        fill.color = if (dark) 0xE5181E29.toInt() else 0xEDF2F5F9.toInt()
        canvas.drawRoundRect(panel, 42f, 42f, fill)
        title.color = if (dark) Color.WHITE else 0xFF17202B.toInt()
        canvas.drawText("Who's Watching?", 1110f, 198f, title)
        val total = profiles.size + 1
        val start = 1125f
        for (i in 0 until total) {
            val cx = start + i * 142f
            val add = i == profiles.size
            val focused = i == selected
            val activeProfile = !add && profiles[i] == active
            fill.color = when { focused -> Color.WHITE; add -> 0x4AFFFFFF; else -> if (dark) 0xFF41526A.toInt() else 0xFFD7E2EF.toInt() }
            canvas.drawCircle(cx, 324f, 50f, fill)
            if (activeProfile) { fill.color = 0xFF3ACB8A.toInt(); canvas.drawCircle(cx + 35f, 289f, 12f, fill) }
            label.textAlign = Paint.Align.CENTER
            label.color = when { focused -> 0xFF18212D.toInt(); dark -> Color.WHITE; else -> 0xFF253243.toInt() }
            val initials = if (add) "+" else NativeHomeConfig.initials(profiles[i])
            canvas.drawText(initials, cx, 333f, label)
            label.textSize = 18f
            val name = if (add) "Add Profile" else profiles[i]
            canvas.drawText(name, cx, 410f, label)
            label.textSize = 24f
            if (focused) {
                panel.set(cx - 62f, 252f, cx + 62f, 395f)
                stroke.color = 0xCCFFFFFF.toInt(); canvas.drawRoundRect(panel, 60f, 60f, stroke)
            }
        }
        label.textAlign = Paint.Align.LEFT
        hint.color = if (dark) 0xB8E4EAF2.toInt() else 0xFF596574.toInt()
        canvas.drawText("← / → to choose     OK to switch     Circle to close", 1110f, 500f, hint)
        canvas.restore()
    }
}
