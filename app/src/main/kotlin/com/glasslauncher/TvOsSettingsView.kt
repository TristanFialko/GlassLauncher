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

/** Apple tvOS-style Settings: large Liquid Glass emblem on left, floating capsule pills on right. */
class TvOsSettingsView(
    context: Context,
    private val home: NativeHomeView,
    private val onClose: () -> Unit,
    private val onAction: (String, String) -> Unit,
) : LiquidGlassView(context) {
    companion object {
        const val W = 1920f
        const val H = 1080f
        val CATEGORIES = arrayOf("General", "Profiles and Accounts", "Display & Appearance", "Audio", "Network", "Remotes & DS4", "Apps", "System")
        private val OPTIONS = arrayOf(
            arrayOf("About Glass OS", "Toggle TMDB / Top Movies Hero", "Reset Home Layout"),
            arrayOf("Who's Watching?", "Manage Profiles"),
            arrayOf("Toggle Light / Dark Appearance", "Preview & Select Aerial Wallpaper", "Toggle Giant Liquid Glass Clock", "Choose Local Screensaver Video", "Use Aerial Wallpaper for Screensaver"),
            arrayOf("Sound Settings", "Volume"),
            arrayOf("Change Wi-Fi Network...", "Bluetooth"),
            arrayOf("Accessibility Settings (OS-Wide DS4)", "Controller Shortcuts"),
            arrayOf("All Apps", "Android App Settings"),
            arrayOf("Device Information", "Date & Time"),
        )
    }

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.8f }
    private val title = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = NativeTypography.semibold; textSize = 36f; textAlign = Paint.Align.CENTER }
    private val body = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = NativeTypography.semibold; textSize = 25f }
    private val chev = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = NativeTypography.medium; textSize = 28f; textAlign = Paint.Align.RIGHT }
    private val hint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = NativeTypography.regular; textSize = 20f }
    private val rect = RectF()
    private var category = 0
    private var option = 0
    private var pane = 0
    private var dark = true
    private var aerialPreview = false
    private var aerialIndex = 0
    private var aerialPreviewId: String? = null
    private var openAmt = 0f
    private var openAnim: ValueAnimator? = null
    var statusProvider: ((Int, Int) -> String?)? = null

    init {
        isFocusable = true; isFocusableInTouchMode = true
        setBackgroundColor(Color.TRANSPARENT)
        material = GlassMaterial.CLEAR
        enableBackdropBlur = true
        enableCompatibleRefraction(classicAberration = .10f, modernDispersion = .04f)
        enableDynamicBackground = false
        enableOptimizedCapture = true
        downsampleScale = recommendedGlassDownsample()
        globalDownsampleFactor = .25f
        enablePressEffect = false
        enableSensorHighlight = false
        blurAmount = .20f
        saturation = 104f
        glassTint = Color.argb(226, 12, 16, 24)
        displacementScale = 16f
        bevelWidth = 8f
        refractionHeight = 14f
    }

    private var backdropProvider: (() -> View)? = null
    private var movingBackdropProvider: (() -> Boolean)? = null
    private var boundBackdrop: View? = null

    fun bindBackdrop(source: View) { backdropProvider = null; bindBackdropSource(source) }
    fun bindBackdrop(provider: () -> View, moving: () -> Boolean) { backdropProvider = provider; movingBackdropProvider = moving; updateBackdropSource() }
    private fun bindBackdropSource(source: View) {
        if (boundBackdrop === source) return
        boundBackdrop = source; backdropSource = source
        enableDynamicBackground = false
        invalidate()
    }
    private fun updateBackdropSource() {
        backdropProvider?.invoke()?.let(::bindBackdropSource)
        val moving = movingBackdropProvider?.invoke() ?: (boundBackdrop is android.view.TextureView)
        backdropThrottler.setActive(moving && isOpen())
    }

    private val backdropThrottler = GlassBackdropThrottler(this, {
        movingBackdropProvider?.invoke() ?: false
    }, intervalMs = 180L)

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility != View.VISIBLE) backdropThrottler.stop()
    }

    override fun onDetachedFromWindow() {
        backdropThrottler.stop()
        super.onDetachedFromWindow()
    }

    fun show(themeDark: Boolean, initialKind: String = "main") {
        aerialPreview = false
        aerialPreviewId = null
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
        option = 0
        pane = if (initialKind == "main") 0 else 1
        visibility = VISIBLE
        requestFocus()
        openAnim?.cancel()
        openAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 250L
            interpolator = NativeHomeView.EASE
            addUpdateListener { openAmt = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    fun isOpen() = visibility == VISIBLE

    fun beginAerialPreview(currentId: String?) {
        val items = AerialCatalog.ITEMS
        aerialIndex = items.indexOfFirst { it.id == currentId }.coerceAtLeast(0)
        aerialPreviewId = items.getOrNull(aerialIndex)?.id
        aerialPreview = true
        invalidate()
    }

    fun setAerialItems(currentId: String?) {
        if (aerialPreview) {
            val id = aerialPreviewId ?: currentId
            aerialIndex = AerialCatalog.ITEMS.indexOfFirst { it.id == id }.coerceAtLeast(0)
            aerialPreviewId = AerialCatalog.ITEMS.getOrNull(aerialIndex)?.id
        }
        invalidate()
    }

    fun isAerialPreview() = aerialPreview
    fun previewAerialId(): String? = if (aerialPreview) aerialPreviewId else null
    fun endAerialPreview() { aerialPreview = false; aerialPreviewId = null; invalidate() }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (!isOpen()) return false
        if (aerialPreview) {
            if (event.repeatCount > 0 && (keyCode == KeyEvent.KEYCODE_BUTTON_L1 || keyCode == KeyEvent.KEYCODE_BUTTON_R1 || keyCode == KeyEvent.KEYCODE_BUTTON_A)) return true
            val items = AerialCatalog.ITEMS
            when (keyCode) {
                KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_BUTTON_B -> {
                    aerialPreview = false
                    aerialPreviewId = null
                    onAction("Wallpaper", "Cancel")
                }
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_BUTTON_L1 -> {
                    aerialIndex = (aerialIndex - 1 + items.size) % items.size
                    aerialPreviewId = items[aerialIndex].id
                    onAction("Wallpaper", "Preview:${items[aerialIndex].id}")
                }
                KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_BUTTON_R1 -> {
                    aerialIndex = (aerialIndex + 1) % items.size
                    aerialPreviewId = items[aerialIndex].id
                    onAction("Wallpaper", "Preview:${items[aerialIndex].id}")
                }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A -> {
                    if (event.repeatCount == 0) {
                        val selected = items.getOrNull(aerialIndex) ?: return true
                        aerialPreview = false
                        aerialPreviewId = null
                        onAction("Wallpaper", "Apply:${selected.id}")
                    }
                }
                else -> return true
            }
            invalidate()
            return true
        }
        when (keyCode) {
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_BUTTON_B -> {
                if (pane == 1) { pane = 0; invalidate(); return true }
                onClose(); return true
            }
            KeyEvent.KEYCODE_DPAD_UP -> if (pane == 0) category = (category - 1).coerceAtLeast(0) else option = (option - 1).coerceAtLeast(0)
            KeyEvent.KEYCODE_DPAD_DOWN -> if (pane == 0) category = (category + 1).coerceAtMost(CATEGORIES.lastIndex) else option = (option + 1).coerceAtMost(OPTIONS[category].lastIndex)
            KeyEvent.KEYCODE_DPAD_LEFT -> if (pane == 1) { pane = 0; option = 0 }
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (pane == 0) { pane = 1; option = 0 }
            KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_BUTTON_R1 -> {
                if (event.repeatCount == 0) {
                    val delta = if (keyCode == KeyEvent.KEYCODE_BUTTON_L1) -1 else 1
                    category = (category + delta + CATEGORIES.size) % CATEGORIES.size
                    option = option.coerceAtMost(OPTIONS[category].lastIndex)
                }
            }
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
        updateBackdropSource()
        val scale = width / W
        val p = openAmt.coerceIn(0f, 1f)
        canvas.save(); canvas.scale(scale, scale)

        if (aerialPreview) {
            fill.color = Color.argb((96 * p).toInt(), 5, 8, 16)
            canvas.drawRect(0f, 0f, W, H, fill)
            val selected = AerialCatalog.ITEMS.getOrNull(aerialIndex)
            title.color = Color.WHITE; title.textSize = 43f
            canvas.drawText(selected?.title ?: "Apple TV Aerial", W / 2f, H - 212f, title)
            hint.color = 0xE6FFFFFF.toInt(); hint.textAlign = Paint.Align.CENTER
            canvas.drawText("${aerialIndex + 1} of ${AerialCatalog.ITEMS.size} · ${selected?.subtitle.orEmpty()}", W / 2f, H - 162f, hint)
            canvas.drawText("← / L1     → / R1  Preview     ×  Apply     ○  Cancel", W / 2f, H - 98f, hint)
            hint.textAlign = Paint.Align.LEFT
            canvas.restore()
            return
        }

        rect.set(0f, 0f, W, H)
        fill.color = if (dark) Color.argb((232 * p).toInt(), 12, 16, 24) else Color.argb((238 * p).toInt(), 238, 242, 248)
        canvas.drawRect(rect, fill)

        // Material stays a high-opacity dark frost; content and selection remain crisp above it.
        super.onDraw(canvas)

        val sc = 0.96f + 0.04f * p
        canvas.scale(sc, sc, W / 2f, H / 2f)

        val ink = if (dark) Color.WHITE else 0xFF17202B.toInt()
        title.color = Color.argb((210 * p).toInt(), Color.red(ink), Color.green(ink), Color.blue(ink))
        canvas.drawText(if (pane == 0) "Settings" else CATEGORIES[category], W / 2f, 108f, title)

        // Left: Large Liquid Glass Emblem Squircle (matches tvOS reference)
        rect.set(220f, 290f, 680f, 750f)
        fill.color = if (dark) Color.argb((28 * p).toInt(), 255, 255, 255) else Color.argb((195 * p).toInt(), 255, 255, 255)
        canvas.drawRoundRect(rect, 92f, 92f, fill)
        stroke.color = if (dark) Color.argb((72 * p).toInt(), 255, 255, 255) else Color.argb((48 * p).toInt(), 0, 0, 0)
        canvas.drawRoundRect(rect, 92f, 92f, stroke)
        drawCategoryIcon(canvas, category, rect.centerX(), rect.centerY(), 112f, if (dark) 0xE6FFFFFF.toInt() else 0xFF2B384A.toInt(), p)

        // Right: Floating capsule pills
        val rx = 890f
        val rw = 820f
        if (pane == 0) {
            val startY = 188f
            val step = 88f
            for (i in CATEGORIES.indices) {
                val y = startY + i * step
                rect.set(rx, y, rx + rw, y + 72f)
                val focused = i == category
                fill.color = if (focused) Color.WHITE else if (dark) Color.argb((34 * p).toInt(), 255, 255, 255) else Color.argb((218 * p).toInt(), 255, 255, 255)
                canvas.drawRoundRect(rect, 36f, 36f, fill)
                stroke.color = if (focused) Color.argb((220 * p).toInt(), 255, 255, 255) else Color.argb((44 * p).toInt(), 255, 255, 255)
                canvas.drawRoundRect(rect, 36f, 36f, stroke)
                val rowInk = if (focused) 0xFF171B24.toInt() else ink
                body.color = rowInk
                canvas.drawText(CATEGORIES[i], rx + 36f, y + 46f, body)
                chev.color = if (focused) 0xFF536071.toInt() else Color.argb((150 * p).toInt(), Color.red(ink), Color.green(ink), Color.blue(ink))
                canvas.drawText("›", rx + rw - 32f, y + 47f, chev)
            }
        } else {
            val opts = OPTIONS[category]
            val startY = 230f
            val step = 104f
            for (i in opts.indices) {
                val y = startY + i * step
                rect.set(rx, y, rx + rw, y + 80f)
                val focused = i == option
                fill.color = if (focused) Color.WHITE else if (dark) Color.argb((34 * p).toInt(), 255, 255, 255) else Color.argb((222 * p).toInt(), 255, 255, 255)
                canvas.drawRoundRect(rect, 40f, 40f, fill)
                stroke.color = if (focused) Color.argb((220 * p).toInt(), 255, 255, 255) else Color.argb((44 * p).toInt(), 255, 255, 255)
                canvas.drawRoundRect(rect, 40f, 40f, stroke)
                val rowInk = if (focused) 0xFF171B24.toInt() else ink
                body.color = rowInk
                canvas.drawText(opts[i], rx + 36f, y + 50f, body)
                val status = statusProvider?.invoke(category, i) ?: if (category == 2 && i == 0) (if (dark) "Dark" else "Light") else null
                if (!status.isNullOrEmpty()) {
                    hint.color = if (focused) 0xFF536071.toInt() else if (dark) 0xBBCDD6E2.toInt() else 0xFF637080.toInt()
                    hint.textAlign = Paint.Align.RIGHT
                    canvas.drawText(status, rx + rw - 34f, y + 49f, hint)
                    hint.textAlign = Paint.Align.LEFT
                }
            }
        }

        hint.color = if (dark) 0x99E4EAF2.toInt() else 0xFF566273.toInt()
        canvas.drawText("× · Select     ○ · Back     L1 / R1 · Categories", rx + 12f, 956f, hint)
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

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        setPrimaryShape(RectF(0f, 0f, w.toFloat(), h.toFloat()), 0f)
    }
}
