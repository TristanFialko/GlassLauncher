package com.glasslauncher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.LinearGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.view.View.MeasureSpec
import android.view.View
import kotlin.math.roundToInt
import com.example.liquidglass.GlassMaterial
import com.example.liquidglass.LiquidGlassView

/** Screensaver time cut directly from the refracted Aerial backdrop; the glyphs are the glass shape. */
internal class IdleClockGlassView(
    context: Context,
    private val aerialBackdrop: View,
) : LiquidGlassView(context) {
    private val glyphPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = NativeTypography.bold
        textSize = NativeHomeView.H * 1.04f
        letterSpacing = -.04f
        style = Paint.Style.FILL
    }
    init {
        NativeTypography.addListener { glyphPaint.typeface = NativeTypography.bold; postInvalidate() }
    }
    private val glyphPath = Path()
    private val scratchPath = Path()
    private val pathMatrix = Matrix()
    private val glassBounds = RectF()
    private val glyphRim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3.2f
        color = 0xCCFFFFFF.toInt()
    }
    private val glyphFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        shader = LinearGradient(
            0f, 70f, 0f, 920f,
            intArrayOf(0x96FFFFFF.toInt(), 0x22E8F4FF, 0x12FFFFFF, 0x5CEAF6FF),
            floatArrayOf(0f, .30f, .64f, 1f), Shader.TileMode.CLAMP,
        )
    }
    private var clockText = ""
    private var viewportScale = 1f
    private var fillScale = 1f
    private val backdropRefresh = GlassBackdropThrottler(this, {
        aerialBackdrop.isAttachedToWindow && aerialBackdrop.visibility == View.VISIBLE
    }, intervalMs = 40L)

    init {
        isFocusable = false
        isClickable = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        setBackgroundColor(Color.TRANSPARENT)
        backdropSource = aerialBackdrop
        enableDynamicBackground = false
        enableOptimizedCapture = true
        downsampleScale = recommendedGlassDownsample()
        globalDownsampleFactor = .25f
        enablePressEffect = false
        enableSensorHighlight = false
        enableCompatibleRefraction(classicAberration = .85f, modernDispersion = .52f)
        displacementScale = 72f
        bevelWidth = 52f
        refractionHeight = 160f
        refractionFalloff = 0.25f
        blurAmount = .02f
        saturation = 190f
        material = GlassMaterial.CLEAR
        glassTint = Color.argb(14, 245, 250, 255)
        cornerRadius = 0f
        visibility = View.GONE
    }

    fun showClock(text: String, dark: Boolean, alpha: Float) {
        val next = text.ifBlank { "09:41" }
        if (clockText != next) {
            clockText = next
            rebuildGlyphMask()
        }
        glassTint = Color.TRANSPARENT
        val amount = alpha.coerceIn(0f, 1f)
        this.alpha = amount
        val visible = amount > .005f
        visibility = if (visible) View.VISIBLE else View.GONE
        backdropRefresh.setActive(visible)
        invalidate()
    }

    override fun onDetachedFromWindow() {
        backdropRefresh.stop()
        super.onDetachedFromWindow()
    }

    /** Keep the expensive refraction capture to the clock's 860×860px corner of the screen. */
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val screenWidth = MeasureSpec.getSize(widthMeasureSpec).coerceAtLeast(1)
        viewportScale = screenWidth / NativeHomeView.W
        if (fillScale != viewportScale) {
            fillScale = viewportScale
            glyphFill.shader = LinearGradient(
                0f, 80f * fillScale, 0f, 840f * fillScale,
                intArrayOf(0xB8DEF8FF.toInt(), 0x38FFFFFF, 0x80DDF4FF.toInt()),
                floatArrayOf(0f, .48f, 1f), Shader.TileMode.CLAMP,
            )
        }
        val clockSide = (CLOCK_VIEW_SIDE * viewportScale).roundToInt().coerceAtLeast(1)
        val availableHeight = MeasureSpec.getSize(heightMeasureSpec)
        setMeasuredDimension(
            clockSide.coerceAtMost(screenWidth),
            if (availableHeight > 0) clockSide.coerceAtMost(availableHeight) else clockSide,
        )
        translationX = CLOCK_VIEW_LEFT * viewportScale
        translationY = CLOCK_VIEW_TOP * viewportScale
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuildGlyphMask()
    }

    private fun rebuildGlyphMask() {
        if (width <= 0 || height <= 0 || clockText.isEmpty()) return
        val scale = viewportScale
        glyphPaint.textSize = 1260f * scale
        glyphPath.reset()
        // Generate the actual glyph outlines in view-local coordinates, then fit the complete
        // five-character shape into the measured reference rectangle before the view translation.
        glyphPaint.getTextPath(clockText, 0, clockText.length, 5f * scale, 0f, glyphPath)
        glyphPath.computeBounds(glassBounds, true)
        pathMatrix.setRectToRect(
            RectF(glassBounds),
            RectF(5f * scale, 8f * scale, 815f * scale, 828f * scale),
            Matrix.ScaleToFit.FILL,
        )
        scratchPath.reset()
        glyphPath.transform(pathMatrix, scratchPath)
        glyphPath.set(scratchPath)
        glyphPath.computeBounds(glassBounds, true)
        glassBounds.inset(-2f * scale, -2f * scale)
        setPrimaryShape(glassBounds, 0f)
    }

    /** The library renders a live backdrop; this outer path clips the lens to the actual numeral contours. */
    override fun draw(canvas: Canvas) {
        if (glyphPath.isEmpty || visibility != View.VISIBLE) return
        val save = canvas.save()
        canvas.clipPath(glyphPath)
        super.draw(canvas)
        canvas.drawPath(glyphPath, glyphFill)
        // A fine cool/warm fringe catches the Aerial detail at the glyph edge, like the
        // dispersion ring of the Liquid Glass lens; the backdrop itself stays visible through it.
        val scale = viewportScale
        canvas.save()
        canvas.translate(-.8f * scale, 0f)
        glyphRim.color = 0x48C6EFFF
        glyphRim.strokeWidth = 1.5f * scale
        canvas.drawPath(glyphPath, glyphRim)
        canvas.restore()
        glyphRim.color = 0x80FFFFFF.toInt()
        glyphRim.strokeWidth = 1.8f * scale
        canvas.drawPath(glyphPath, glyphRim)
        canvas.restoreToCount(save)
    }

    private companion object {
        const val CLOCK_VIEW_SIDE = 860f
        const val CLOCK_VIEW_LEFT = 128f
        const val CLOCK_VIEW_TOP = 86f
    }
}
