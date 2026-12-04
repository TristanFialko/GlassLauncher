package com.glasslauncher

import android.os.SystemClock
import android.os.Build
import android.view.View
import com.example.liquidglass.LiquidGlassView

/** Keep the library's refractive effect available on the VIP7802's classic API 24–32 renderer. */
internal fun recommendedGlassDownsample(): Int = if (Build.VERSION.SDK_INT >= 33) 3 else 4

internal fun LiquidGlassView.enableCompatibleRefraction(
    classicAberration: Float = .32f,
    modernDispersion: Float = .14f,
) {
    if (Build.VERSION.SDK_INT >= 33) {
        enableChromaticAberration = false
        enableChromaticDispersion = true
        dispersionStrength = modernDispersion
    } else {
        enableChromaticDispersion = false
        enableChromaticAberration = true
        aberrationIntensity = classicAberration
        displacementScale = maxOf(displacementScale, 16f)
    }
}

/** Refresh moving backdrops at a bounded cadence instead of letting each glass lens invalidate per display frame. */
internal class GlassBackdropThrottler(
    private val view: View,
    private val moving: () -> Boolean,
    private val intervalMs: Long = 200L,
    private val onRefresh: () -> Unit = { view.invalidate() },
) {
    private var lastRefresh = 0L
    private var running = false
    private val refresh = object : Runnable {
        override fun run() {
            if (!running || view.visibility != View.VISIBLE || !view.isAttachedToWindow) {
                running = false
                return
            }
            val now = SystemClock.uptimeMillis()
            if (moving() && now - lastRefresh >= intervalMs) {
                lastRefresh = now
                onRefresh()
            }
            view.postDelayed(this, intervalMs)
        }
    }

    fun start() = setActive(true)
    fun setActive(active: Boolean) {
        if (active == running) return
        running = active
        if (active) { lastRefresh = 0L; view.post(refresh) } else view.removeCallbacks(refresh)
    }
    fun stop() = setActive(false)
}

/** Global OS animation speed & Liquid Glass style tuning, controlled from Settings. */
object GlassMotion {
    @Volatile var speedScale: Float = 1.0f // 0.7f = Snappy, 1.0f = Smooth, 1.35f = Cinematic
    @Volatile var glassStyle: String = "clear" // "clear", "balanced", "frosted"

    fun dur(baseMs: Long): Long = (baseMs * speedScale).toLong().coerceAtLeast(60L)
    fun stiffness(base: Float): Float = (base / (speedScale * speedScale)).coerceIn(80f, 1800f)

    fun speedLabel(): String = when {
        speedScale < 0.85f -> "Snappy"
        speedScale > 1.15f -> "Cinematic"
        else -> "Smooth"
    }

    fun styleLabel(): String = when (glassStyle) {
        "balanced" -> "Balanced"
        "frosted" -> "Deep Frost"
        else -> "Crystal Clear"
    }
}
