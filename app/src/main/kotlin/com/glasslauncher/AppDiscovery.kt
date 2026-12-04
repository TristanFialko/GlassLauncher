package com.glasslauncher

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.util.LruCache
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.Locale

/**
 * Finds launchable apps, launches them and renders their real icons for the native Home rows and Search.
 * Pure Android framework work, so it lives in Kotlin. N5: the WebView-only icon helpers (data URIs, intercepted icon
 * responses) moved to LegacyWebIcons in the legacy recovery source set; nothing here depends on the WebView.
 */
class AppDiscovery(private val ctx: Context) {
    private val pngCache = LruCache<String, ByteArray>(96)
    private val dashboardCache = LruCache<String, ByteArray>(64)

    private val intentCache = java.util.concurrent.ConcurrentHashMap<String, Intent>()

    private fun launchIntent(pkg: String): Intent? {
        intentCache[pkg]?.let { return Intent(it) }
        val pm = ctx.packageManager
        val resolved = pm.getLeanbackLaunchIntentForPackage(pkg) ?: pm.getLaunchIntentForPackage(pkg)
        if (resolved != null) intentCache[pkg] = Intent(resolved)
        return resolved?.let { Intent(it) }
    }

    fun warmIntents(packages: Iterable<String>) {
        for (pkg in packages) {
            if (!intentCache.containsKey(pkg)) launchIntent(pkg)
        }
    }

    /**
     * [{id,name,show}] for every package with a launch intent, in PackageManager order. "Has a launch intent" is answered
     * by three package-wide queries (the categories getLeanbackLaunchIntentForPackage / getLaunchIntentForPackage
     * resolve) instead of up to three Binder calls per installed package. A failure returns what was gathered so far.
     */
    fun installedAppsJson(): String = installedAppsJson(includeCatalogMetadata = false)

    /** Catalog snapshot for launcher surfaces that need category and install-time metadata. */
    fun installedAppsCatalogJson(): String = installedAppsJson(includeCatalogMetadata = true)

    private fun installedAppsJson(includeCatalogMetadata: Boolean): String {
        val a = JSONArray()
        try { addInstalledApps(a, includeCatalogMetadata) } catch (e: Exception) { }
        return a.toString()
    }

    /** Same list as [installedAppsJson], but a PackageManager failure is thrown: native Search treats the installed list as
     *  an essential fact (docs/nativeui/SEARCH.md "Fact policy"). */
    @Throws(Exception::class)
    fun installedAppsJsonOrThrow(): String {
        val a = JSONArray()
        addInstalledApps(a, includeCatalogMetadata = false)
        return a.toString()
    }

    @Suppress("DEPRECATION")
    private fun addInstalledApps(a: JSONArray, includeCatalogMetadata: Boolean) {
        val pm = ctx.packageManager
        val launchable = launchablePackages(pm)
        for (p in pm.getInstalledPackages(0)) {
            if (!launchable.contains(p.packageName)) continue
            val info = p.applicationInfo ?: throw IllegalStateException("no ApplicationInfo for " + p.packageName)
            val deviceCategory = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) info.category else -1
            val systemApp = info.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM != 0 &&
                info.flags and android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP == 0
            val app = JSONObject().put("id", p.packageName).put("name", info.loadLabel(pm).toString())
                .put("show", true)
            if (includeCatalogMetadata) {
                app.put("systemApp", systemApp)
                    .put("deviceCategory", deviceCategory)
                    .put("firstInstallTime", p.firstInstallTime)
            }
            a.put(app)
        }
    }

    fun launch(pkg: String?): Boolean {
        if (pkg == null) return false
        return try {
            val i = launchIntent(pkg) ?: return false
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
            val opts = android.app.ActivityOptions.makeCustomAnimation(ctx, android.R.anim.fade_in, android.R.anim.fade_out).toBundle()
            ctx.startActivity(i, opts)
            true
        } catch (e: Exception) { false }
    }

    fun isInstalled(pkg: String?): Boolean =
        pkg != null && try { launchIntent(pkg) != null } catch (e: Exception) { false }

    /** 128 px PNG of the app's icon (cached; thread-safe), or null if unavailable. Same pixels as the 1.5 data URI. */
    fun iconPng(pkg: String?): ByteArray? {
        if (pkg == null) return null
        pngCache.get(pkg)?.let { return it }
        return try {
            val px = 128
            val d = ctx.packageManager.getApplicationIcon(pkg)
            val b = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
            d.setBounds(0, 0, px, px)
            d.draw(Canvas(b))
            val bos = ByteArrayOutputStream()
            b.compress(Bitmap.CompressFormat.PNG, 100, bos)
            b.recycle()
            bos.toByteArray().also { pngCache.put(pkg, it) }
        } catch (e: Throwable) { null }
    }

    /**
     * Generates a true full-bleed 16:9 Apple tvOS hero banner tile on the fly for any app lacking a native TV banner.
     * - Uses Android AdaptiveIconDrawable (full-bleed .background + pure transparent .foreground) so there is NEVER an "icon inside an icon".
     * - Pairs with homarr-labs/dashboard-icons logos when available, giving each app its own vibrant Apple TV brand color & contrasting bold wordmark.
     */
    fun buildAppleTvBanner(pkg: String, label: String, w: Int = 512, h: Int = 288, dashboardLogo: Bitmap? = null): Bitmap? {
        return try {
            val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val c = Canvas(out)
            val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG)
            val rawDrawable = try { ctx.packageManager.getApplicationIcon(pkg) } catch (_: Throwable) { null }
            val cleanTitle = when (label.trim()) {
                "Google Play Store" -> "Play Store"
                "Google Play Games" -> "Play Games"
                "Google Play Movies & TV" -> "Play Movies"
                "Android TV Settings" -> "Settings"
                else -> label.trim()
            }

            // Curated Apple tvOS signature brand palettes for common system/store apps
            val lower = cleanTitle.lowercase(Locale.ROOT)
            val curatedBg: Pair<Int, Int>? = when {
                lower == "play store" -> 0xFFF7F9FC.toInt() to 0xFFE6ECF5.toInt()
                lower == "play games" -> 0xFF19A14B.toInt() to 0xFF0E6B31.toInt()
                lower == "settings" -> 0xFF636E7D.toInt() to 0xFF39414C.toInt()
                lower.contains("glassmusic") || lower == "music" -> 0xFFFA2D48.toInt() to 0xFFC51332.toInt()
                lower == "youtube" -> 0xFFFF0000.toInt() to 0xFFC40000.toInt()
                lower == "netflix" -> 0xFF141414.toInt() to 0xFF050505.toInt()
                lower.contains("disney") -> 0xFF0B2359.toInt() to 0xFF050F2B.toInt()
                lower.contains("prime") -> 0xFF00A8E1.toInt() to 0xFF006E9C.toInt()
                else -> null
            }

            var markBitmap: Bitmap? = dashboardLogo
            var bgDrawn = false
            var bgLuminance = 0.12f

            // 1. Curated Apple tvOS brand gradient (always clean & iconic for Play Store, Play Games, Settings, etc.)
            if (curatedBg != null) {
                paint.shader = android.graphics.LinearGradient(0f, 0f, 0f, h.toFloat(), curatedBg.first, curatedBg.second, android.graphics.Shader.TileMode.CLAMP)
                c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
                paint.shader = null
                bgLuminance = colorLuminance(curatedBg.first)
                bgDrawn = true
                // Extract pure transparent foreground if we don't have a dashboardLogo
                if (markBitmap == null && android.os.Build.VERSION.SDK_INT >= 26 && rawDrawable is android.graphics.drawable.AdaptiveIconDrawable) {
                    markBitmap = renderAdaptiveForeground(rawDrawable, 220)
                }
            }

            // 2. AdaptiveIconDrawable (Nuvio, modern Android apps!) -> Full-bleed .background + pure transparent .foreground!
            if (!bgDrawn && android.os.Build.VERSION.SDK_INT >= 26 && rawDrawable is android.graphics.drawable.AdaptiveIconDrawable) {
                val bg = rawDrawable.background
                if (bg != null) {
                    // Draw adaptive background full-bleed across 16:9 canvas with overscan so zero inner box exists
                    val size = maxOf(w, h) * 1.5f
                    val ox = ((w - size) / 2f).toInt()
                    val oy = ((h - size) / 2f).toInt()
                    bg.setBounds(ox, oy, ox + size.toInt(), oy + size.toInt())
                    bg.draw(c)
                    val centerSample = out.getPixel(w / 2, h / 2)
                    bgLuminance = colorLuminance(centerSample)
                    // Add rich Apple tvOS studio gradient & subtle brand glow if the adaptive background is pure flat black/white
                    val fg = renderAdaptiveForeground(rawDrawable, 220)
                    if (markBitmap == null) markBitmap = fg
                    val accent = fg?.let { sampleVibrantAccent(it) }
                    if (accent != null && bgLuminance < 0.08f) {
                        val cTop = blendRgb(accent, 0xFF0B0D14.toInt(), 0.72f)
                        val cBot = blendRgb(accent, 0xFF05070C.toInt(), 0.88f)
                        paint.shader = android.graphics.LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), cTop, cBot, android.graphics.Shader.TileMode.CLAMP)
                        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
                        paint.shader = android.graphics.RadialGradient(w * 0.32f, h * 0.50f, w * 0.55f, android.graphics.Color.argb(110, android.graphics.Color.red(accent), android.graphics.Color.green(accent), android.graphics.Color.blue(accent)), android.graphics.Color.TRANSPARENT, android.graphics.Shader.TileMode.CLAMP)
                        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
                        paint.shader = null
                    }
                    bgDrawn = true
                }
            }

            // 3. Fallback: non-adaptive bitmap or standalone dashboardLogo
            if (markBitmap == null && rawDrawable != null) {
                val px = 192
                val tmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
                rawDrawable.setBounds(0, 0, px, px)
                rawDrawable.draw(Canvas(tmp))
                markBitmap = tmp
            }

            if (!bgDrawn) {
                val edge = markBitmap?.let { sampleOpaqueEdgeColor(it) }
                if (edge != null) {
                    // Seamless edge-matched Apple TV tile (eliminates any visible square box!)
                    val cBot = blendRgb(edge, android.graphics.Color.BLACK, 0.18f)
                    paint.shader = android.graphics.LinearGradient(0f, 0f, 0f, h.toFloat(), edge, cBot, android.graphics.Shader.TileMode.CLAMP)
                    c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
                    paint.shader = null
                    bgLuminance = colorLuminance(edge)
                } else {
                    // Transparent mark -> vibrant brand gradient from its dominant color!
                    val accent = markBitmap?.let { sampleVibrantAccent(it) } ?: 0xFF2563EB.toInt()
                    val cTop = blendRgb(accent, android.graphics.Color.WHITE, 0.10f)
                    val cBot = blendRgb(accent, 0xFF0A0E17.toInt(), 0.48f)
                    paint.shader = android.graphics.LinearGradient(0f, 0f, 0f, h.toFloat(), cTop, cBot, android.graphics.Shader.TileMode.CLAMP)
                    c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
                    paint.shader = null
                    bgLuminance = colorLuminance(cTop)
                }
            }

            // Subtle Apple tvOS top glass sheen
            paint.shader = android.graphics.LinearGradient(0f, 0f, 0f, h * 0.48f, android.graphics.Color.argb(38, 255, 255, 255), android.graphics.Color.TRANSPARENT, android.graphics.Shader.TileMode.CLAMP)
            c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
            paint.shader = null

            // Draw optically centered [Pure Floating Mark] + [Bold Apple tvOS Wordmark]
            val ink = if (bgLuminance > 0.62f) 0xFF141822.toInt() else android.graphics.Color.WHITE
            val textPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                typeface = NativeTypography.bold
                color = ink
                textAlign = android.graphics.Paint.Align.LEFT
                if (bgLuminance <= 0.62f) setShadowLayer(8f, 0f, 3f, 0x55000000)
            }
            val mark = markBitmap
            if (mark != null && !mark.isRecycled) {
                val aspect = mark.width.toFloat() / mark.height.coerceAtLeast(1).toFloat()
                if (aspect > 1.45f) {
                    val maxW = w * 0.72f; val maxH = h * 0.56f
                    val dw = minOf(maxW, maxH * aspect); val dh = dw / aspect
                    c.drawBitmap(mark, null, android.graphics.RectF((w - dw) / 2f, (h - dh) / 2f, (w + dw) / 2f, (h + dh) / 2f), paint)
                } else {
                    val iconSize = h * 0.52f
                    val gap = 24f
                    val maxTotalW = w - 76f
                    var ts = 54f
                    textPaint.textSize = ts
                    while (ts > 34f && (iconSize + gap + textPaint.measureText(cleanTitle)) > maxTotalW) {
                        ts -= 2f
                        textPaint.textSize = ts
                    }
                    val shown = if (iconSize + gap + textPaint.measureText(cleanTitle) > maxTotalW) cleanTitle.take(12) + "…" else cleanTitle
                    val totalW = iconSize + gap + textPaint.measureText(shown)
                    val startX = (w - totalW) / 2f
                    val iconY = (h - iconSize) / 2f
                    // Draw floating mark directly — ZERO rounded-square box around it!
                    c.drawBitmap(mark, null, android.graphics.RectF(startX, iconY, startX + iconSize, iconY + iconSize), paint)
                    val fm = textPaint.fontMetrics
                    val baseY = h / 2f - (fm.ascent + fm.descent) / 2f
                    c.drawText(shown, startX + iconSize + gap, baseY, textPaint)
                }
            }
            out
        } catch (_: Throwable) { null }
    }

    @android.annotation.TargetApi(26)
    private fun renderAdaptiveForeground(d: android.graphics.drawable.AdaptiveIconDrawable, size: Int): Bitmap? {
        val fg = d.foreground ?: return null
        val b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        // Adaptive foreground has an 18/108 inset on each side; zoom slightly so the logo fills the mark cleanly
        val pad = (size * 0.22f).toInt()
        fg.setBounds(-pad, -pad, size + pad, size + pad)
        fg.draw(Canvas(b))
        return b
    }

    private fun sampleOpaqueEdgeColor(bm: Bitmap): Int? {
        val w = bm.width; val h = bm.height
        if (w < 8 || h < 8) return null
        val pts = arrayOf(bm.getPixel(2, 2), bm.getPixel(w - 3, 2), bm.getPixel(2, h - 3), bm.getPixel(w - 3, h - 3))
        if (pts.any { android.graphics.Color.alpha(it) < 235 }) return null
        val r0 = android.graphics.Color.red(pts[0]); val g0 = android.graphics.Color.green(pts[0]); val b0 = android.graphics.Color.blue(pts[0])
        val uniform = pts.all {
            kotlin.math.abs(android.graphics.Color.red(it) - r0) < 24 &&
                kotlin.math.abs(android.graphics.Color.green(it) - g0) < 24 &&
                kotlin.math.abs(android.graphics.Color.blue(it) - b0) < 24
        }
        return if (uniform) android.graphics.Color.rgb(r0, g0, b0) else null
    }

    private fun sampleVibrantAccent(bm: Bitmap): Int? {
        var rSum = 0L; var gSum = 0L; var bSum = 0L; var count = 0L
        val hsv = FloatArray(3)
        val sx = maxOf(1, bm.width / 16); val sy = maxOf(1, bm.height / 16)
        var y = 0
        while (y < bm.height) {
            var x = 0
            while (x < bm.width) {
                val px = bm.getPixel(x, y)
                if (android.graphics.Color.alpha(px) > 180) {
                    android.graphics.Color.colorToHSV(px, hsv)
                    if (hsv[1] > 0.28f && hsv[2] > 0.22f) {
                        rSum += android.graphics.Color.red(px); gSum += android.graphics.Color.green(px); bSum += android.graphics.Color.blue(px); count++
                    }
                }
                x += sx
            }
            y += sy
        }
        return if (count > 0) android.graphics.Color.rgb((rSum / count).toInt(), (gSum / count).toInt(), (bSum / count).toInt()) else null
    }

    private fun colorLuminance(c: Int): Float =
        (0.299f * android.graphics.Color.red(c) + 0.587f * android.graphics.Color.green(c) + 0.114f * android.graphics.Color.blue(c)) / 255f

    private fun blendRgb(a: Int, b: Int, t: Float): Int {
        val inv = 1f - t
        return android.graphics.Color.rgb(
            (android.graphics.Color.red(a) * inv + android.graphics.Color.red(b) * t).toInt().coerceIn(0, 255),
            (android.graphics.Color.green(a) * inv + android.graphics.Color.green(b) * t).toInt().coerceIn(0, 255),
            (android.graphics.Color.blue(a) * inv + android.graphics.Color.blue(b) * t).toInt().coerceIn(0, 255),
        )
    }

    /** Optional light/dark logo from homarr-labs/dashboard-icons, resolved on the fly with disk caching. */
    fun dashboardLogoPng(label: String, darkBackground: Boolean): ByteArray? =
        resolveDashboardIconPng(label, darkBackground, ctx.cacheDir)

    companion object {
        private val DASHBOARD_MEM_CACHE = LruCache<String, ByteArray>(128)
        private val DASHBOARD_MISS = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        private val META_ALIASES = java.util.concurrent.ConcurrentHashMap<String, String>()
        private val META_LIGHT = java.util.concurrent.ConcurrentHashMap<String, String>()
        private val META_DARK = java.util.concurrent.ConcurrentHashMap<String, String>()
        @Volatile private var metaLoaded = false
        private val metaLock = Any()
        private val DASHBOARD_ALIASES = mapOf(
            "prime-video" to "amazon-prime-video",
            "amazon-prime" to "amazon-prime-video",
            "google-play-store" to "google-play",
            "play-store" to "google-play",
            "play-games" to "google-play-games",
            "google-play-games" to "google-play-games",
            "hbo-max" to "max",
            "apple-tv-plus" to "apple-tv",
            "steam-link" to "steam",
            "geforce-now" to "nvidia-geforce-now",
            "xbox-cloud-gaming" to "xbox",
            "espn-plus" to "espn",
            "youtube-tv" to "youtube-tv",
            "youtube-music" to "youtube-music",
            "youtube-kids" to "youtube-kids",
            "pluto-tv" to "pluto-tv",
            "tubi-tv" to "tubi",
            "vlc-for-android" to "vlc",
            "nova-video-player" to "nova",
            "proton-vpn" to "proton-vpn",
            "mullvad-vpn" to "mullvad",
        )

        private fun normalizeSlug(raw: String): String = raw.lowercase(Locale.ROOT)
            .replace("+", "-plus")
            .replace("&", "and")
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')

        /** Loads & disk-caches homarr-labs/dashboard-icons metadata.json (3,600+ icons, aliases & light/dark variants). */
        private fun ensureMetadataLoaded(dir: java.io.File?) {
            if (metaLoaded) return
            synchronized(metaLock) {
                if (metaLoaded) return
                metaLoaded = true
                try {
                    val metaFile = dir?.let { java.io.File(it, "metadata.json") }
                    var raw: String? = null
                    if (metaFile != null && metaFile.exists() && metaFile.length() > 10_000L) {
                        raw = metaFile.readText()
                    }
                    if (raw == null) {
                        val conn = (URL("https://cdn.jsdelivr.net/gh/homarr-labs/dashboard-icons@main/metadata.json").openConnection() as HttpURLConnection).apply {
                            connectTimeout = 5000; readTimeout = 8000; instanceFollowRedirects = true
                            setRequestProperty("User-Agent", "GlassLauncher/2.0 AndroidTV")
                        }
                        if (conn.responseCode in 200..299) {
                            raw = conn.inputStream.bufferedReader().use { it.readText() }
                            try { metaFile?.writeText(raw) } catch (_: Throwable) {}
                        }
                        conn.disconnect()
                    }
                    if (raw != null) {
                        val root = JSONObject(raw)
                        val keys = root.keys()
                        while (keys.hasNext()) {
                            val canonical = keys.next()
                            val entry = root.optJSONObject(canonical) ?: continue
                            META_ALIASES[normalizeSlug(canonical)] = canonical
                            val aliases = entry.optJSONArray("aliases")
                            if (aliases != null) {
                                for (i in 0 until aliases.length()) {
                                    val a = normalizeSlug(aliases.optString(i))
                                    if (a.isNotBlank()) META_ALIASES.putIfAbsent(a, canonical)
                                }
                            }
                            val colors = entry.optJSONObject("colors")
                            if (colors != null) {
                                colors.optString("light").takeIf { it.isNotBlank() }?.let { META_LIGHT[canonical] = it }
                                colors.optString("dark").takeIf { it.isNotBlank() }?.let { META_DARK[canonical] = it }
                            }
                        }
                    }
                } catch (_: Throwable) {}
            }
        }

        /** On-the-fly homarr-labs/dashboard-icons PNG resolver backed by live metadata.json (3,600+ icons). */
        fun resolveDashboardIconPng(label: String, darkBackground: Boolean, cacheRoot: java.io.File? = null): ByteArray? {
            val baseSlug = normalizeSlug(label)
            if (baseSlug.isBlank()) return null
            val dir = cacheRoot?.let { java.io.File(it, "dashboard_icons").apply { mkdirs() } }
            ensureMetadataLoaded(dir)

            val aliased = DASHBOARD_ALIASES[baseSlug]
            val firstWord = baseSlug.substringBefore('-').takeIf { it.length >= 3 && it != baseSlug }
            val candidates = LinkedHashSet<String>()

            // 1. Exact metadata.json canonical + light/dark variant lookup (zero blind 404s!)
            for (probe in listOfNotNull(aliased, baseSlug, firstWord)) {
                val canonical = META_ALIASES[probe]
                if (canonical != null) {
                    val themed = if (darkBackground) META_LIGHT[canonical] else META_DARK[canonical]
                    if (themed != null) candidates.add(themed)
                    candidates.add(canonical)
                }
            }
            // 2. Fallback direct slug probes if metadata.json hasn't loaded offline
            if (candidates.isEmpty()) {
                for (s in listOfNotNull(aliased, baseSlug, firstWord)) {
                    candidates.add(if (darkBackground) "$s-light" else "$s-dark")
                    candidates.add(s)
                }
            }

            for (candidate in candidates) {
                val key = "$candidate.png"
                DASHBOARD_MEM_CACHE.get(key)?.let { return it }
                if (DASHBOARD_MISS.contains(key)) continue
                val diskFile = dir?.let { java.io.File(it, key) }
                if (diskFile != null && diskFile.exists() && diskFile.length() > 256L) {
                    try {
                        val b = diskFile.readBytes()
                        if (b.isNotEmpty()) { DASHBOARD_MEM_CACHE.put(key, b); return b }
                    } catch (_: Throwable) {}
                }
                var connection: HttpURLConnection? = null
                try {
                    connection = (URL("https://cdn.jsdelivr.net/gh/homarr-labs/dashboard-icons@main/png/$key").openConnection() as HttpURLConnection).apply {
                        connectTimeout = 3500; readTimeout = 4500; instanceFollowRedirects = true
                        setRequestProperty("User-Agent", "GlassLauncher/2.0 AndroidTV")
                    }
                    if (connection.responseCode == 404) {
                        DASHBOARD_MISS.add(key)
                        continue
                    }
                    if (connection.responseCode !in 200..299 || connection.contentLength > 2 * 1024 * 1024) continue
                    val bytes = connection.inputStream.use { it.readBytes() }
                    if (bytes.isNotEmpty() && bytes.size <= 2 * 1024 * 1024) {
                        DASHBOARD_MEM_CACHE.put(key, bytes)
                        try { diskFile?.writeBytes(bytes) } catch (_: Throwable) {}
                        return bytes
                    }
                } catch (_: Throwable) {
                } finally { connection?.disconnect() }
            }
            return null
        }

        private val LAUNCH_CATEGORIES = arrayOf(Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_INFO, Intent.CATEGORY_LAUNCHER)

        @JvmStatic
        @Suppress("DEPRECATION")
        fun launchablePackages(pm: PackageManager): Set<String> {
            val out = HashSet<String>()
            for (cat in LAUNCH_CATEGORIES) {
                val i = Intent(Intent.ACTION_MAIN).addCategory(cat)
                val ris: List<ResolveInfo>? = pm.queryIntentActivities(i, 0)
                ris?.forEach { ri -> ri.activityInfo?.let { out.add(it.packageName) } }
            }
            return out
        }
    }
}
