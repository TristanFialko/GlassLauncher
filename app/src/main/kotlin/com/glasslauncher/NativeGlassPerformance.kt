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

/** Global OS animation speed, Liquid Glass intensity, and independent Glass / Icon style controls. */
object GlassMotion {
    @Volatile var speedScale: Float = 1.0f      // 0.5f (Fast) .. 2.0f (Slow/Cinematic)
    @Volatile var glassIntensity: Float = 0.35f // 0.0f (Ultra Clear) .. 1.0f (Heavy Refractive Frost)
    @Volatile var glassStyle: String = "auto"   // "auto", "dark", "light"
    @Volatile var iconStyle: String = "auto"    // "auto", "vibrant", "dark", "light"
    @Volatile var reduceTransparency: Boolean = false
    private val appIconStyles = java.util.concurrent.ConcurrentHashMap<String, String>()

    fun iconStyleFor(pkg: String?): String = if (pkg.isNullOrBlank()) iconStyle else (appIconStyles[pkg] ?: iconStyle)
    fun hasAppIconStyleOverride(pkg: String?): Boolean = !pkg.isNullOrBlank() && appIconStyles.containsKey(pkg)
    fun appIconStyleLabel(pkg: String?): String = when (if (pkg.isNullOrBlank()) null else appIconStyles[pkg]) {
        "vibrant" -> "Vibrant"
        "light" -> "Light"
        "dark" -> "Dark"
        else -> "Default"
    }
    fun cycleAppIconStyle(pkg: String, reverse: Boolean = false): String {
        val order = arrayOf<String?>(null, "vibrant", "light", "dark")
        val curIdx = order.indexOf(appIconStyles[pkg]).coerceAtLeast(0)
        val next = order[(curIdx + if (reverse) order.size - 1 else 1) % order.size]
        if (next == null) appIconStyles.remove(pkg) else appIconStyles[pkg] = next
        return appIconStyleLabel(pkg)
    }
    fun loadAppIconStyles(json: String?) {
        appIconStyles.clear()
        if (json.isNullOrBlank()) return
        try {
            val obj = org.json.JSONObject(json)
            val it = obj.keys()
            while (it.hasNext()) {
                val k = it.next()
                val v = obj.optString(k)
                if (v == "vibrant" || v == "light" || v == "dark") appIconStyles[k] = v
            }
        } catch (_: Throwable) {}
    }
    fun saveAppIconStylesJson(): String {
        val obj = org.json.JSONObject()
        for ((k, v) in appIconStyles) obj.put(k, v)
        return obj.toString()
    }

    fun dur(baseMs: Long): Long = (baseMs * speedScale).toLong().coerceAtLeast(60L)
    fun stiffness(base: Float): Float = (base / (speedScale * speedScale)).coerceIn(60f, 1800f)

    fun speedLabel(): String = String.format(java.util.Locale.US, "%.2fx", speedScale)
    fun intensityLabel(): String = "${(glassIntensity * 100).toInt()}%"
    fun glassStyleLabel(): String = when (glassStyle) {
        "dark" -> "Dark Glass"
        "light" -> "Light Glass"
        else -> "Match Mode"
    }
    fun iconStyleLabel(): String = when (iconStyle) {
        "light" -> "Light Icons"
        "dark" -> "Dark Icons"
        "vibrant" -> "Vibrant"
        else -> "Match Mode"
    }
    fun effectiveGlassDark(modeDark: Boolean): Boolean = when (glassStyle) {
        "dark" -> true
        "light" -> false
        else -> modeDark
    }
    fun effectiveIconMode(modeDark: Boolean): String = when (iconStyle) {
        "light", "dark", "vibrant" -> iconStyle
        else -> if (modeDark) "vibrant" else "light"
    }
}
