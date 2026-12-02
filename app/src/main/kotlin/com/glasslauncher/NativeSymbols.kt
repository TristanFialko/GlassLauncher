package com.glasslauncher

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path

/** Cached 24-point vector symbols shared by the native launcher surfaces. */
object NativeSymbols {
    private data class Glyph(val path: Path, val fill: Boolean, val dash: FloatArray?)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val glyphs: Map<String, List<Glyph>> by lazy(LazyThreadSafetyMode.NONE) {
        SvgIcons.ICONS.mapValues { (_, shapes) -> shapes.map { Glyph(toPath(it.cmds), it.fill, it.dash) } }
    }

    fun draw(canvas: Canvas, name: String, cx: Float, cy: Float, size: Float, color: Int, alpha: Float = 1f) {
        val shapes = glyphs[name] ?: glyphs.getValue("settings")
        val save = canvas.save()
        canvas.translate(cx - size, cy - size)
        canvas.scale(size / 12f, size / 12f)
        for (shape in shapes) {
            paint.color = color
            paint.alpha = (Color.alpha(color) * alpha).toInt().coerceIn(0, 255)
            paint.pathEffect = shape.dash?.let { DashPathEffect(it, 0f) }
            if (shape.fill) {
                paint.style = Paint.Style.FILL
            } else {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 1.8f
            }
            canvas.drawPath(shape.path, paint)
        }
        paint.pathEffect = null
        canvas.restoreToCount(save)
    }

    private fun toPath(commands: FloatArray): Path {
        val path = Path()
        var i = 0
        while (i < commands.size) {
            when (commands[i++]) {
                SvgIcons.MOVE -> { val x = commands[i++]; path.moveTo(x, commands[i++]) }
                SvgIcons.LINE -> { val x = commands[i++]; path.lineTo(x, commands[i++]) }
                SvgIcons.CUBIC -> {
                    val x1 = commands[i++]; val y1 = commands[i++]
                    val x2 = commands[i++]; val y2 = commands[i++]
                    val x = commands[i++]; val y = commands[i++]
                    path.cubicTo(x1, y1, x2, y2, x, y)
                }
                SvgIcons.CLOSE -> path.close()
            }
        }
        return path
    }
}
