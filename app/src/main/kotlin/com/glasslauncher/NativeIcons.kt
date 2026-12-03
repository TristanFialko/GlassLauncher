package com.glasslauncher

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint

/** Compatibility names for the native screens, backed by the shared vector symbol set. */
object NativeIcons {
    private val slash = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    fun search(c: Canvas, cx: Float, cy: Float, s: Float, color: Int, alpha: Float) = NativeSymbols.draw(c, "magnifyingglass", cx, cy, s, color, alpha)
    fun sliders(c: Canvas, cx: Float, cy: Float, s: Float, color: Int, alpha: Float) = NativeSymbols.draw(c, "slider.horizontal.3", cx, cy, s, color, alpha)
    fun controlCentre(c: Canvas, cx: Float, cy: Float, s: Float, color: Int, alpha: Float) = NativeSymbols.draw(c, "controlcentre", cx, cy, s, color, alpha)
    fun wifi(c: Canvas, cx: Float, cy: Float, s: Float, color: Int, alpha: Float, on: Boolean) {
        NativeSymbols.draw(c, if (on) "wifi" else "wifi.slash", cx, cy, s, color, alpha)
    }
    fun bluetooth(c: Canvas, cx: Float, cy: Float, s: Float, color: Int, alpha: Float, on: Boolean) {
        NativeSymbols.draw(c, if (on) "bluetooth" else "bluetooth.slash", cx, cy, s, color, alpha)
    }
    fun speaker(c: Canvas, cx: Float, cy: Float, s: Float, color: Int, alpha: Float, muted: Boolean) {
        NativeSymbols.draw(c, if (muted) "speaker.slash" else "speaker.wave.2.fill", cx, cy, s, color, alpha)
    }
    fun airplay(c: Canvas, cx: Float, cy: Float, s: Float, color: Int, alpha: Float) = NativeSymbols.draw(c, "airplayvideo", cx, cy, s, color, alpha)
    fun power(c: Canvas, cx: Float, cy: Float, s: Float, color: Int, alpha: Float) = NativeSymbols.draw(c, "power", cx, cy, s, color, alpha)
    fun moon(c: Canvas, cx: Float, cy: Float, s: Float, color: Int, alpha: Float) = NativeSymbols.draw(c, "moon.fill", cx, cy, s, color, alpha)
    fun sun(c: Canvas, cx: Float, cy: Float, s: Float, color: Int, alpha: Float) = NativeSymbols.draw(c, "sun.max.fill", cx, cy, s, color, alpha)
    fun timer(c: Canvas, cx: Float, cy: Float, s: Float, color: Int, alpha: Float) = NativeSymbols.draw(c, "timer", cx, cy, s, color, alpha)
    fun gamepad(c: Canvas, cx: Float, cy: Float, s: Float, color: Int, alpha: Float) = NativeSymbols.draw(c, "gamecontroller.fill", cx, cy, s, color, alpha)
    fun accessibility(c: Canvas, cx: Float, cy: Float, s: Float, color: Int, alpha: Float) = NativeSymbols.draw(c, "accessibility", cx, cy, s, color, alpha)
    fun personCircle(c: Canvas, cx: Float, cy: Float, s: Float, color: Int, alpha: Float) = NativeSymbols.draw(c, "person.crop.circle", cx, cy, s, color, alpha)
    fun personLock(c: Canvas, cx: Float, cy: Float, s: Float, color: Int, alpha: Float) = NativeSymbols.draw(c, "person.crop.circle", cx, cy, s, color, alpha)
    fun gear(c: Canvas, cx: Float, cy: Float, s: Float, color: Int, alpha: Float) = NativeSymbols.draw(c, "gearshape", cx, cy, s, color, alpha)
    fun device(c: Canvas, cx: Float, cy: Float, s: Float, color: Int, alpha: Float) = NativeSymbols.draw(c, "tv", cx, cy, s, color, alpha)
    fun ethernet(c: Canvas, cx: Float, cy: Float, s: Float, color: Int, alpha: Float) = NativeSymbols.draw(c, "ethernet", cx, cy, s, color, alpha)
    fun grid(c: Canvas, cx: Float, cy: Float, s: Float, color: Int, alpha: Float) = NativeSymbols.draw(c, "square.grid.2x2", cx, cy, s, color, alpha)
    fun store(c: Canvas, cx: Float, cy: Float, s: Float, color: Int, alpha: Float) = NativeSymbols.draw(c, "appstore", cx, cy, s, color, alpha)
}
