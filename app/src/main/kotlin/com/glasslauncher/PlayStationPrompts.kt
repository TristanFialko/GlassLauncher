package com.glasslauncher

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF

/**
 * DualShock 4 / DualSense button prompts matching the crisp white circular glyph + bold label style.
 */
object PlayStationPrompts {
    enum class Button { CROSS, CIRCLE, SQUARE, TRIANGLE, L1, R1, L2, R2, R3, OPTIONS }

    data class Item(val button: Button, val label: String)

    private val circleFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val glyphStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val glyphText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = NativeTypography.bold
        textAlign = Paint.Align.CENTER
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = NativeTypography.semibold
        textAlign = Paint.Align.LEFT
    }
    private val triPath = Path()
    private val rectF = RectF()

    fun measureBar(items: List<Item>, textSize: Float = 20f, gap: Float = 36f): Float {
        labelPaint.textSize = textSize
        val btnD = textSize * 1.48f
        var total = 0f
        for (i in items.indices) {
            if (i > 0) total += gap
            total += btnD + 10f + labelPaint.measureText(items[i].label)
        }
        return total
    }

    fun drawCenteredBar(
        c: Canvas,
        items: List<Item>,
        centerX: Float,
        centerY: Float,
        textSize: Float = 20f,
        alpha: Float = 1f,
        gap: Float = 36f,
    ) {
        val total = measureBar(items, textSize, gap)
        drawBar(c, items, centerX - total / 2f, centerY, textSize, alpha, gap)
    }

    fun drawBar(
        c: Canvas,
        items: List<Item>,
        startX: Float,
        centerY: Float,
        textSize: Float = 20f,
        alpha: Float = 1f,
        gap: Float = 36f,
    ) {
        val a = (255 * alpha.coerceIn(0f, 1f)).toInt()
        if (a <= 2) return
        labelPaint.textSize = textSize
        labelPaint.color = Color.argb(a, 245, 247, 252)
        val fm = labelPaint.fontMetrics
        val baseline = centerY - (fm.ascent + fm.descent) / 2f
        val radius = textSize * 0.74f
        var x = startX
        for (item in items) {
            drawButton(c, item.button, x + radius, centerY, radius, a)
            x += radius * 2f + 10f
            c.drawText(item.label, x, baseline, labelPaint)
            x += labelPaint.measureText(item.label) + gap
        }
    }

    fun drawButton(c: Canvas, button: Button, cx: Float, cy: Float, radius: Float, alpha: Int = 255) {
        val darkInk = Color.argb(alpha, 20, 22, 28)
        circleFill.color = Color.argb(alpha, 250, 251, 255)
        c.drawCircle(cx, cy, radius, circleFill)

        glyphStroke.color = darkInk
        glyphStroke.strokeWidth = maxOf(2f, radius * 0.16f)
        val g = radius * 0.48f
        when (button) {
            Button.CROSS -> {
                c.drawLine(cx - g, cy - g, cx + g, cy + g, glyphStroke)
                c.drawLine(cx + g, cy - g, cx - g, cy + g, glyphStroke)
            }
            Button.CIRCLE -> {
                c.drawCircle(cx, cy, g * 1.05f, glyphStroke)
            }
            Button.SQUARE -> {
                rectF.set(cx - g, cy - g, cx + g, cy + g)
                c.drawRect(rectF, glyphStroke)
            }
            Button.TRIANGLE -> {
                triPath.reset()
                triPath.moveTo(cx, cy - g * 1.08f)
                triPath.lineTo(cx + g * 1.12f, cy + g * 0.88f)
                triPath.lineTo(cx - g * 1.12f, cy + g * 0.88f)
                triPath.close()
                c.drawPath(triPath, glyphStroke)
            }
            Button.L1, Button.R1 -> {
                // Authentic DualSense/DS4 curved shoulder-button silhouette inside the white circle (matching IMG_3616)
                val bw = radius * 1.48f
                val bh = radius * 1.02f
                rectF.set(cx - bw / 2f, cy - bh / 2f, cx + bw / 2f, cy + bh / 2f)
                glyphStroke.strokeWidth = maxOf(1.8f, radius * 0.13f)
                c.drawRoundRect(rectF, bh * 0.44f, bh * 0.44f, glyphStroke)
                glyphText.color = darkInk
                glyphText.textSize = radius * 0.88f
                val fm = glyphText.fontMetrics
                c.drawText(if (button == Button.L1) "L1" else "R1", cx, cy - (fm.ascent + fm.descent) / 2f, glyphText)
            }
            Button.L2, Button.R2 -> {
                // Authentic DualSense/DS4 trigger silhouette inside the white circle (matching IMG_3618)
                val bw = radius * 1.28f
                val bh = radius * 1.24f
                rectF.set(cx - bw / 2f, cy - bh / 2f, cx + bw / 2f, cy + bh / 2f)
                glyphStroke.strokeWidth = maxOf(1.8f, radius * 0.13f)
                c.drawRoundRect(rectF, bw * 0.34f, bw * 0.34f, glyphStroke)
                glyphText.color = darkInk
                glyphText.textSize = radius * 0.86f
                val fm = glyphText.fontMetrics
                c.drawText(if (button == Button.L2) "L2" else "R2", cx, cy - (fm.ascent + fm.descent) / 2f, glyphText)
            }
            Button.R3, Button.OPTIONS -> {
                val txt = if (button == Button.R3) "R3" else "OPT"
                glyphText.color = darkInk
                glyphText.textSize = if (txt.length >= 3) radius * 0.82f else radius * 1.02f
                val fm = glyphText.fontMetrics
                c.drawText(txt, cx, cy - (fm.ascent + fm.descent) / 2f, glyphText)
            }
        }
    }
}
