package com.glasslauncher

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.KeyEvent
import android.view.View

/** tvOS 27 Liquid Glass "Who's Watching?" profile popover with colorful avatars and smooth open animation. */
class ProfileSwitcherView(
    context: Context,
    private val home: NativeHomeView,
    private val onSelect: (String) -> Unit,
    private val onAdd: () -> Unit,
    private val onClose: () -> Unit,
) : View(context) {
    companion object {
        private val AVATAR_COLORS = intArrayOf(0xFF2B7FFF.toInt(), 0xFF22B89A.toInt(), 0xFF9366FF.toInt(), 0xFFF26D5B.toInt())
    }

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3f }
    private val title = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = NativeTypography.bold; textSize = 38f }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = NativeTypography.semibold; textSize = 28f }
    private val namePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = NativeTypography.semibold; textSize = 20f; textAlign = Paint.Align.CENTER }
    private val hint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = NativeTypography.regular; textSize = 18f }
    private val panel = RectF()
    private var profiles = arrayOf("Tristan", "Guest")
    private var active = "Tristan"
    private var selected = 0
    private var dark = true
    private var openAmt = 0f
    private var openAnim: ValueAnimator? = null

    init { isFocusable = true; isFocusableInTouchMode = true }

    fun show(profileNames: Array<String>, current: String, darkMode: Boolean) {
        profiles = profileNames
        active = current
        dark = darkMode
        selected = profiles.indexOf(current).coerceAtLeast(0)
        visibility = VISIBLE
        requestFocus()
        openAnim?.cancel()
        openAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 240L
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
            KeyEvent.KEYCODE_DPAD_LEFT -> selected = (selected - 1).coerceAtLeast(0)
            KeyEvent.KEYCODE_DPAD_RIGHT -> selected = (selected + 1).coerceAtMost(profiles.size)
            KeyEvent.KEYCODE_BUTTON_L1 -> { if (event.repeatCount == 0) selected = (selected - 1).coerceAtLeast(0) }
            KeyEvent.KEYCODE_BUTTON_R1 -> { if (event.repeatCount == 0) selected = (selected + 1).coerceAtMost(profiles.size) }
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
        val p = openAmt.coerceIn(0f, 1f)
        canvas.save(); canvas.scale(scale, scale)
        fill.color = Color.argb((120 * p).toInt(), 3, 8, 16); canvas.drawRect(0f, 0f, NativeHomeView.W, NativeHomeView.H, fill)

        val total = profiles.size + 1
        val panelW = maxOf(680f, 120f + total * 150f)
        val px1 = 1860f - panelW
        panel.set(px1, 126f, 1860f, 540f)
        canvas.scale(0.95f + 0.05f * p, 0.95f + 0.05f * p, panel.centerX(), panel.top)
        home.drawBlurBackdrop(canvas, panel, 46f, panel.left, panel.top, p)
        fill.color = if (dark) Color.argb((226 * p).toInt(), 22, 28, 40) else Color.argb((238 * p).toInt(), 242, 245, 249)
        canvas.drawRoundRect(panel, 46f, 46f, fill)
        stroke.strokeWidth = 1.4f
        stroke.color = if (dark) 0x42FFFFFF else 0x2E000000
        canvas.drawRoundRect(panel, 46f, 46f, stroke)

        val ink = if (dark) Color.WHITE else 0xFF17202B.toInt()
        title.color = ink
        canvas.drawText("Who's Watching?", px1 + 48f, 196f, title)

        val start = px1 + 108f
        for (i in 0 until total) {
            val cx = start + i * 150f
            val cy = 314f
            val add = i == profiles.size
            val focused = i == selected
            val activeProfile = !add && profiles[i] == active
            val r = if (focused) 56f else 50f

            fill.color = if (add) (if (dark) 0x38FFFFFF else 0x22000000) else AVATAR_COLORS[i % AVATAR_COLORS.size]
            canvas.drawCircle(cx, cy, r, fill)

            if (focused) {
                stroke.strokeWidth = 3.5f
                stroke.color = if (dark) Color.WHITE else 0xFF1B76FF.toInt()
                canvas.drawCircle(cx, cy, r + 7f, stroke)
            }

            if (activeProfile) {
                fill.color = 0xFF3ACB8A.toInt()
                canvas.drawCircle(cx + 38f, cy - 38f, 14f, fill)
                stroke.strokeWidth = 2.5f
                stroke.color = Color.WHITE
                canvas.drawCircle(cx + 38f, cy - 38f, 14f, stroke)
            }

            label.textAlign = Paint.Align.CENTER
            label.color = if (add && !dark) 0xFF253243.toInt() else Color.WHITE
            val initials = if (add) "+" else NativeHomeConfig.initials(profiles[i])
            canvas.drawText(initials, cx, cy + 10f, label)

            namePaint.color = ink
            val name = if (add) "Add Profile" else profiles[i]
            canvas.drawText(name, cx, cy + 88f, namePaint)
        }
        label.textAlign = Paint.Align.LEFT
        hint.color = if (dark) 0xB8E4EAF2.toInt() else 0xFF596574.toInt()
        canvas.drawText("← / → or L1 / R1 · Choose     × · Switch     ○ · Close", px1 + 48f, 492f, hint)
        canvas.restore()
    }
}
