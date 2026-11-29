package com.glasslauncher

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF

/** SF Symbols-inspired vector icons drawn with shared Paint/Path (UI thread only, zero per-frame allocations). */
object NativeIcons {
    private val P = Paint(Paint.ANTI_ALIAS_FLAG)
    private val PATH = Path()
    private val R = RectF()

    fun search(c: Canvas, cx: Float, cy: Float, s: Float, color: Int, alpha: Float) {
        stroke(color, alpha, s * .17f)
        c.drawCircle(cx - s * .14f, cy - s * .14f, s * .52f, P)
        c.drawLine(cx + s * .24f, cy + s * .24f, cx + s * .74f, cy + s * .74f, P)
    }

    fun sliders(c: Canvas, cx: Float, cy: Float, s: Float, color: Int, alpha: Float) {
        stroke(color, alpha, s * .14f)
        for (i in -1..1) c.drawLine(cx - s * .76f, cy + i * s * .52f, cx + s * .76f, cy + i * s * .52f, P)
        fill(color, alpha)
        c.drawCircle(cx - s * .32f, cy - s * .52f, s * .19f, P)
        c.drawCircle(cx + s * .34f, cy, s * .19f, P)
        c.drawCircle(cx - s * .10f, cy + s * .52f, s * .19f, P)
    }

    fun wifi(c: Canvas, cx: Float, cy: Float, s: Float, color: Int, alpha: Float, on: Boolean) {
        stroke(color, alpha * (if (on) 1f else .45f), s * .15f)
        for (i in 1..3) {
            val rr = s * .32f * i
            R.set(cx - rr, cy + s * .52f - rr, cx + rr, cy + s * .52f + rr)
            c.drawArc(R, 225f, 90f, false, P)
        }
        fill(color, alpha * (if (on) 1f else .45f))
        c.drawCircle(cx, cy + s * .56f, s * .11f, P)
        if (!on) {
            stroke(color, alpha * .85f, s * .14f)
            c.drawLine(cx - s * .75f, cy - s * .68f, cx + s * .75f, cy + s * .68f, P)
        }
    }

    fun bluetooth(c: Canvas, cx: Float, cy: Float, s: Float, color: Int, alpha: Float, on: Boolean) {
        stroke(color, alpha * (if (on) 1f else .45f), s * .14f)
        PATH.reset()
        PATH.moveTo(cx - s * .42f, cy - s * .38f)
        PATH.lineTo(cx + s * .38f, cy + s * .34f)
        PATH.lineTo(cx, cy + s * .74f)
        PATH.lineTo(cx, cy - s * .74f)
        PATH.lineTo(cx + s * .38f, cy - s * .34f)
        PATH.lineTo(cx - s * .42f, cy + s * .38f)
        c.drawPath(PATH, P)
    }

    fun speaker(c: Canvas, cx: Float, cy: Float, s: Float, color: Int, alpha: Float, muted: Boolean) {
        fill(color, alpha)
        PATH.reset()
        PATH.moveTo(cx - s * .78f, cy - s * .24f)
        PATH.lineTo(cx - s * .40f, cy - s * .24f)
        PATH.lineTo(cx, cy - s * .64f)
        PATH.lineTo(cx, cy + s * .64f)
        PATH.lineTo(cx - s * .40f, cy + s * .24f)
        PATH.lineTo(cx - s * .78f, cy + s * .24f)
        PATH.close()
        c.drawPath(PATH, P)
        stroke(color, alpha, s * .13f)
        if (muted) {
            c.drawLine(cx + s * .24f, cy - s * .28f, cx + s * .78f, cy + s * .28f, P)
            c.drawLine(cx + s * .78f, cy - s * .28f, cx + s * .24f, cy + s * .28f, P)
        } else {
            R.set(cx - s * .20f, cy - s * .46f, cx + s * .48f, cy + s * .46f)
            c.drawArc(R, -55f, 110f, false, P)
            R.set(cx - s * .10f, cy - s * .72f, cx + s * .76f, cy + s * .72f)
            c.drawArc(R, -55f, 110f, false, P)
        }
    }

    fun airplay(c: Canvas, cx: Float, cy: Float, s: Float, color: Int, alpha: Float) {
        stroke(color, alpha, s * .13f)
        for (i in 1..3) {
            val rr = s * .28f * i
            R.set(cx - rr, cy + s * .15f - rr, cx + rr, cy + s * .15f + rr)
            c.drawArc(R, 210f, 120f, false, P)
        }
        fill(color, alpha)
        PATH.reset()
        PATH.moveTo(cx, cy + s * .26f)
        PATH.lineTo(cx - s * .34f, cy + s * .70f)
        PATH.lineTo(cx + s * .34f, cy + s * .70f)
        PATH.close()
        c.drawPath(PATH, P)
    }

    fun power(c: Canvas, cx: Float, cy: Float, s: Float, color: Int, alpha: Float) {
        stroke(color, alpha, s * .16f)
        val rr = s * .66f
        R.set(cx - rr, cy - rr + s * .06f, cx + rr, cy + rr + s * .06f)
        c.drawArc(R, -52f, 284f, false, P)
        c.drawLine(cx, cy - s * .78f, cx, cy - s * .10f, P)
    }

    fun moon(c: Canvas, cx: Float, cy: Float, s: Float, color: Int, alpha: Float) {
        fill(color, alpha)
        PATH.reset()
        PATH.addCircle(cx, cy, s * .66f, Path.Direction.CW)
        val cut = Path()
        cut.addCircle(cx + s * .34f, cy - s * .22f, s * .56f, Path.Direction.CW)
        PATH.op(cut, Path.Op.DIFFERENCE)
        c.drawPath(PATH, P)
    }

    fun timer(c: Canvas, cx: Float, cy: Float, s: Float, color: Int, alpha: Float) {
        stroke(color, alpha, s * .14f)
        c.drawCircle(cx, cy + s * .08f, s * .62f, P)
        c.drawLine(cx - s * .20f, cy - s * .74f, cx + s * .20f, cy - s * .74f, P)
        c.drawLine(cx, cy + s * .08f, cx - s * .26f, cy - s * .20f, P)
        c.drawLine(cx + s * .46f, cy - s * .46f, cx + s * .60f, cy - s * .60f, P)
    }

    fun gamepad(c: Canvas, cx: Float, cy: Float, s: Float, color: Int, alpha: Float) {
        stroke(color, alpha, s * .13f)
        R.set(cx - s * .78f, cy - s * .38f, cx + s * .78f, cy + s * .42f)
        c.drawRoundRect(R, s * .38f, s * .38f, P)
        c.drawLine(cx - s * .48f, cy, cx - s * .24f, cy, P)
        c.drawLine(cx - s * .36f, cy - s * .12f, cx - s * .36f, cy + s * .12f, P)
        fill(color, alpha)
        c.drawCircle(cx + s * .32f, cy - s * .12f, s * .07f, P)
        c.drawCircle(cx + s * .46f, cy + s * .02f, s * .07f, P)
        c.drawCircle(cx + s * .32f, cy + s * .14f, s * .07f, P)
        c.drawCircle(cx + s * .18f, cy + s * .02f, s * .07f, P)
    }

    fun accessibility(c: Canvas, cx: Float, cy: Float, s: Float, color: Int, alpha: Float) {
        stroke(color, alpha, s * .13f)
        c.drawCircle(cx, cy, s * .72f, P)
        fill(color, alpha)
        c.drawCircle(cx, cy - s * .34f, s * .12f, P)
        stroke(color, alpha, s * .12f)
        c.drawLine(cx - s * .38f, cy - s * .10f, cx + s * .38f, cy - s * .10f, P)
        c.drawLine(cx, cy - s * .10f, cx, cy + s * .16f, P)
        c.drawLine(cx, cy + s * .16f, cx - s * .22f, cy + s * .48f, P)
        c.drawLine(cx, cy + s * .16f, cx + s * .22f, cy + s * .48f, P)
    }

    fun personLock(c: Canvas, cx: Float, cy: Float, s: Float, color: Int, alpha: Float) {
        fill(color, alpha)
        c.drawCircle(cx - s * .16f, cy - s * .28f, s * .24f, P)
        R.set(cx - s * .56f, cy + s * .06f, cx + s * .24f, cy + s * .62f)
        c.drawRoundRect(R, s * .24f, s * .24f, P)
        R.set(cx + s * .18f, cy + s * .10f, cx + s * .66f, cy + s * .58f)
        c.drawRoundRect(R, s * .10f, s * .10f, P)
        stroke(color, alpha, s * .10f)
        R.set(cx + s * .28f, cy - s * .12f, cx + s * .56f, cy + s * .20f)
        c.drawArc(R, 180f, 180f, false, P)
    }

    fun gear(c: Canvas, cx: Float, cy: Float, s: Float, color: Int, alpha: Float) {
        stroke(color, alpha, s * .15f)
        c.drawCircle(cx, cy, s * .36f, P)
        for (i in 0 until 8) {
            val a = i * Math.PI / 4.0
            val cs = Math.cos(a).toFloat(); val sn = Math.sin(a).toFloat()
            c.drawLine(cx + cs * s * .52f, cy + sn * s * .52f, cx + cs * s * .74f, cy + sn * s * .74f, P)
        }
    }

    fun device(c: Canvas, cx: Float, cy: Float, s: Float, color: Int, alpha: Float) {
        stroke(color, alpha, s * .14f)
        R.set(cx - s * .72f, cy - s * .50f, cx + s * .72f, cy + s * .32f)
        c.drawRoundRect(R, s * .16f, s * .16f, P)
        c.drawLine(cx - s * .34f, cy + s * .64f, cx + s * .34f, cy + s * .64f, P)
        c.drawLine(cx, cy + s * .34f, cx, cy + s * .64f, P)
    }

    fun ethernet(c: Canvas, cx: Float, cy: Float, s: Float, color: Int, alpha: Float) {
        stroke(color, alpha, s * .13f)
        R.set(cx - s * .65f, cy - s * .52f, cx + s * .65f, cy + s * .52f)
        c.drawRoundRect(R, s * .16f, s * .16f, P)
        c.drawLine(cx - s * .28f, cy - s * .52f, cx - s * .28f, cy - s * .14f, P)
        c.drawLine(cx, cy - s * .52f, cx, cy - s * .14f, P)
        c.drawLine(cx + s * .28f, cy - s * .52f, cx + s * .28f, cy - s * .14f, P)
    }

    fun home(c: Canvas, cx: Float, cy: Float, s: Float, color: Int, alpha: Float) {
        stroke(color, alpha, s * .14f)
        PATH.reset()
        PATH.moveTo(cx - s * .72f, cy - s * .06f)
        PATH.lineTo(cx, cy - s * .68f)
        PATH.lineTo(cx + s * .72f, cy - s * .06f)
        c.drawPath(PATH, P)
        PATH.reset()
        PATH.moveTo(cx - s * .48f, cy - s * .20f)
        PATH.lineTo(cx - s * .48f, cy + s * .66f)
        PATH.lineTo(cx + s * .48f, cy + s * .66f)
        PATH.lineTo(cx + s * .48f, cy - s * .20f)
        c.drawPath(PATH, P)
    }

    fun star(c: Canvas, cx: Float, cy: Float, s: Float, color: Int, alpha: Float) {
        stroke(color, alpha, s * .14f)
        PATH.reset()
        for (i in 0 until 10) {
            val r = if (i % 2 == 0) s * .74f else s * .34f
            val a = Math.PI * i / 5.0 - Math.PI / 2.0
            val px = cx + (Math.cos(a) * r).toFloat()
            val py = cy + (Math.sin(a) * r).toFloat()
            if (i == 0) PATH.moveTo(px, py) else PATH.lineTo(px, py)
        }
        PATH.close()
        c.drawPath(PATH, P)
    }

    fun grid(c: Canvas, cx: Float, cy: Float, s: Float, color: Int, alpha: Float) {
        stroke(color, alpha, s * .13f)
        val g = s * .12f; val b = s * .52f
        R.set(cx - g - b, cy - g - b, cx - g, cy - g); c.drawRoundRect(R, s * .11f, s * .11f, P)
        R.set(cx + g, cy - g - b, cx + g + b, cy - g); c.drawRoundRect(R, s * .11f, s * .11f, P)
        R.set(cx - g - b, cy + g, cx - g, cy + g + b); c.drawRoundRect(R, s * .11f, s * .11f, P)
        R.set(cx + g, cy + g, cx + g + b, cy + g + b); c.drawRoundRect(R, s * .11f, s * .11f, P)
    }

    fun store(c: Canvas, cx: Float, cy: Float, s: Float, color: Int, alpha: Float) {
        stroke(color, alpha, s * .14f)
        R.set(cx - s * .56f, cy - s * .28f, cx + s * .56f, cy + s * .66f)
        c.drawRoundRect(R, s * .16f, s * .16f, P)
        R.set(cx - s * .30f, cy - s * .72f, cx + s * .30f, cy - s * .02f)
        c.drawArc(R, 180f, 180f, false, P)
    }

    private fun stroke(color: Int, alpha: Float, w: Float) {
        P.style = Paint.Style.STROKE; P.strokeCap = Paint.Cap.ROUND; P.strokeJoin = Paint.Join.ROUND
        P.strokeWidth = w; P.color = color; P.alpha = (Color.alpha(color) * alpha).toInt().coerceIn(0, 255)
    }

    private fun fill(color: Int, alpha: Float) {
        P.style = Paint.Style.FILL; P.color = color; P.alpha = (Color.alpha(color) * alpha).toInt().coerceIn(0, 255)
    }
}
