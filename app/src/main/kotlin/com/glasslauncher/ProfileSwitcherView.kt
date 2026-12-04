package com.glasslauncher

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.KeyEvent
import android.view.View
import com.example.liquidglass.GlassMaterial
import com.example.liquidglass.LiquidGlassView

/** tvOS 27 Liquid Glass "Who's Watching?" profile popover with colorful avatars and smooth open animation. */
class ProfileSwitcherView(
    context: Context,
    private val home: NativeHomeView,
    private val onSelect: (String) -> Unit,
    private val onAdd: () -> Unit,
    private val onClose: () -> Unit,
) : LiquidGlassView(context) {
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
    private val backdrop = RectF()
    private var profiles = arrayOf("Tristan", "Guest")
    private var active = "Tristan"
    private var selected = 0
    private var dark = true
    private var openAmt = 0f
    private var openAnim: ValueAnimator? = null

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        setBackgroundColor(Color.TRANSPARENT)
        material = GlassMaterial.CLEAR
        glassTint = Color.argb(18, 10, 14, 24)
        blurAmount = .26f
        saturation = 132f
        displacementScale = 14f
        bevelWidth = 14f
        refractionHeight = 28f
        enableCompatibleRefraction()
        enableDynamicBackground = false
        downsampleScale = recommendedGlassDownsample()
        globalDownsampleFactor = .25f
        enablePressEffect = false
        enableSensorHighlight = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private var backdropProvider: (() -> View)? = null
    private var movingBackdropProvider: (() -> Boolean)? = null
    private var boundBackdrop: View? = null
    private val backdropThrottler = GlassBackdropThrottler(this, moving = {
        movingBackdropProvider?.invoke() ?: (boundBackdrop is android.view.TextureView)
    })

    fun bindBackdrop(root: View) { backdropProvider = null; movingBackdropProvider = null; bindBackdropSource(root) }
    fun bindBackdrop(provider: () -> View, moving: () -> Boolean) { backdropProvider = provider; movingBackdropProvider = moving; updateBackdropSource() }
    private fun bindBackdropSource(source: View) {
        if (boundBackdrop === source) return
        boundBackdrop = source; backdropSource = source
        invalidate()
    }
    private fun updateBackdropSource() {
        backdropProvider?.invoke()?.let(::bindBackdropSource)
        val moving = movingBackdropProvider?.invoke() ?: (boundBackdrop is android.view.TextureView)
        backdropThrottler.setActive(moving && isOpen())
    }

    fun show(profileNames: Array<String>, current: String, darkMode: Boolean) {
        profiles = profileNames
        active = current
        dark = darkMode
        selected = profiles.indexOf(current).coerceAtLeast(0)
        visibility = VISIBLE
        backdropThrottler.start()
        requestFocus()
        openAnim?.cancel()
        openAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 240L
            interpolator = NativeHomeView.EASE
            addUpdateListener { openAmt = it.animatedValue as Float; alpha = openAmt; invalidate() }
            start()
        }
        updateFocusLens()
    }

    fun isOpen() = visibility == VISIBLE

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (changedView === this && visibility != View.VISIBLE) backdropThrottler.stop()
    }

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
        updateFocusLens()
        invalidate(); return true
    }

    override fun onDraw(canvas: Canvas) {
        updateBackdropSource()
        val scale = width / NativeHomeView.W
        val p = openAmt.coerceIn(0f, 1f)
        val total = profiles.size + 1
        val spacing = 184f
        val startX = (NativeHomeView.W - (total - 1) * spacing) / 2f
        val centerY = 530f
        canvas.save(); canvas.scale(scale, scale)
        backdrop.set(0f, 0f, NativeHomeView.W, NativeHomeView.H)
        home.drawBlurBackdrop(canvas, backdrop, 0f, 0f, 0f, p)
        fill.color = Color.argb((64 * p).toInt(), 2, 6, 16)
        canvas.drawRect(backdrop, fill)
        canvas.restore()

        // The selected avatar is the glass lens; there is no enclosing card or footer.
        super.onDraw(canvas)
        canvas.save(); canvas.scale(scale, scale)
        val ink = if (dark) Color.WHITE else 0xFF17202B.toInt()
        for (i in 0 until total) {
            val cx = startX + i * spacing
            val cy = centerY
            val add = i == profiles.size
            val focused = i == selected
            val activeProfile = !add && profiles[i] == active
            val r = if (focused) 66f else 60f

            fill.color = if (add) (if (dark) 0x52FFFFFF else 0x36000000) else {
                val base = AVATAR_COLORS[i % AVATAR_COLORS.size]
                Color.argb(if (focused) 224 else 182, Color.red(base), Color.green(base), Color.blue(base))
            }
            canvas.drawCircle(cx, cy, r, fill)
            if (add) {
                stroke.strokeWidth = 1.6f
                stroke.color = if (dark) 0x88FFFFFF.toInt() else 0x55000000
                canvas.drawCircle(cx, cy, r, stroke)
            }

            if (focused) {
                stroke.strokeWidth = 2.2f
                stroke.color = if (dark) 0xF0FFFFFF.toInt() else 0xF01B76FF.toInt()
                canvas.drawCircle(cx, cy, r + 5f, stroke)
            }

            if (activeProfile) {
                fill.color = 0xFF3ACB8A.toInt()
                canvas.drawCircle(cx + 44f, cy - 44f, 12f, fill)
                stroke.strokeWidth = 2f
                stroke.color = Color.WHITE
                canvas.drawCircle(cx + 44f, cy - 44f, 12f, stroke)
            }

            label.textAlign = Paint.Align.CENTER
            label.color = if (add && !dark) 0xFF253243.toInt() else Color.WHITE
            val initials = if (add) "+" else NativeHomeConfig.initials(profiles[i])
            canvas.drawText(initials, cx, cy + 11f, label)

            namePaint.color = ink
            val name = if (add) "Add Profile" else profiles[i]
            canvas.drawText(name, cx, cy + 100f, namePaint)
        }
        label.textAlign = Paint.Align.LEFT
        canvas.restore()
    }

    private fun updateFocusLens() {
        if (width <= 0) return
        setPrimaryShape(RectF(0f, 0f, width.toFloat(), height.toFloat()), 1f)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        updateFocusLens()
    }
}
