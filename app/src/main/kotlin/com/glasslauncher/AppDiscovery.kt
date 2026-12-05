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
     * Ported directly from AbhishekKaisar/glassos-tv (AppRepo.kt + Views.kt) + homarr-labs/dashboard-icons:
     * Generates a clean full-bleed 16:9 Apple tvOS tile for EVERY app without a native TV banner.
     * - Extracts pure floating foreground mark (AdaptiveIconDrawable.foreground or edge flood-fill strip so ZERO "icon inside an icon" for ANY app).
     * - Computes glassos-tv's exact dominant() 24x24 saturated HSV color + diagonal LinearGradient(WHITE 0.18 -> BLACK 0.35).
     * - Renders centered pure floating mark + subtle glassos-tv diagonal specular glare band.
     */
    fun buildAppleTvBanner(pkg: String, label: String, w: Int = 512, h: Int = 288, dashboardLogo: Bitmap? = null): Bitmap? {
        return try {
            val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val c = Canvas(out)
            val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG)
            val rawDrawable = try { ctx.packageManager.getApplicationIcon(pkg) } catch (_: Throwable) { null }

            // 1. Obtain the cleanest pure floating logo mark (ZERO square or rounded-square box around it)
            val mark: Bitmap? = when {
                dashboardLogo != null && !dashboardLogo.isRecycled -> stripUniformOuterBox(dashboardLogo)
                android.os.Build.VERSION.SDK_INT >= 26 && rawDrawable is android.graphics.drawable.AdaptiveIconDrawable -> {
                    renderAdaptiveForeground(rawDrawable, 224)?.let { stripUniformOuterBox(it) }
                }
                rawDrawable != null -> {
                    val px = 224
                    val tmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
                    rawDrawable.setBounds(0, 0, px, px)
                    rawDrawable.draw(Canvas(tmp))
                    stripUniformOuterBox(tmp)
                }
                else -> null
            }

            // 2. Exact glassos-tv AppRepo.dominant() color extraction + Views.kt diagonal gradient
            val fullIconForColor: Bitmap? = if (rawDrawable != null) {
                val px = 96
                Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888).also {
                    rawDrawable.setBounds(0, 0, px, px); rawDrawable.draw(Canvas(it))
                }
            } else mark

            val domColor = when {
                mark != null -> glassOsDominant(mark)
                fullIconForColor != null -> glassOsDominant(fullIconForColor)
                else -> 0xFF2A3350.toInt()
            }
            if (fullIconForColor != null && fullIconForColor !== mark) fullIconForColor.recycle()

            val effectiveStyle = GlassMotion.iconStyleFor(pkg)
            val topCol: Int
            val botCol: Int
            when (effectiveStyle) {
                "light" -> {
                    topCol = 0xFFF7F9FC.toInt()
                    botCol = 0xFFE3EAF4.toInt()
                }
                "dark" -> {
                    topCol = 0xFF1A202E.toInt()
                    botCol = 0xFF0A0D14.toInt()
                }
                else -> {
                    topCol = blendRgb(domColor, android.graphics.Color.WHITE, 0.18f)
                    botCol = blendRgb(domColor, android.graphics.Color.BLACK, 0.35f)
                }
            }
            paint.shader = android.graphics.LinearGradient(
                0f, 0f, w * 0.4f, h.toFloat(),
                topCol, botCol,
                android.graphics.Shader.TileMode.CLAMP,
            )
            c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
            paint.shader = null

            // 3. Draw centered pure floating mark (exact glassos-tv Views.kt h * 0.56f proportion — ZERO nested box)
            if (mark != null && !mark.isRecycled) {
                val aspect = mark.width.toFloat() / mark.height.coerceAtLeast(1).toFloat()
                val drawH: Float
                val drawW: Float
                if (aspect > 1.35f) {
                    val maxW = w * 0.70f; val maxH = h * 0.58f
                    drawW = minOf(maxW, maxH * aspect)
                    drawH = drawW / aspect
                } else {
                    drawH = h * 0.58f
                    drawW = drawH * aspect
                }
                val left = (w - drawW) / 2f
                val top = (h - drawH) / 2f
                val lightTile = effectiveStyle == "light"
                val darkTile = effectiveStyle == "dark"
                if (lightTile && isMostlyWhiteMark(mark)) {
                    val darkTintPaint = android.graphics.Paint(paint).apply {
                        colorFilter = android.graphics.PorterDuffColorFilter(0xFF1A202E.toInt(), android.graphics.PorterDuff.Mode.SRC_IN)
                    }
                    c.drawBitmap(mark, null, android.graphics.RectF(left, top, left + drawW, top + drawH), darkTintPaint)
                } else if (darkTile && isMostlyDarkMark(mark)) {
                    val lightTintPaint = android.graphics.Paint(paint).apply {
                        colorFilter = android.graphics.PorterDuffColorFilter(0xFFF3F6FC.toInt(), android.graphics.PorterDuff.Mode.SRC_IN)
                    }
                    c.drawBitmap(mark, null, android.graphics.RectF(left, top, left + drawW, top + drawH), lightTintPaint)
                } else {
                    c.drawBitmap(mark, null, android.graphics.RectF(left, top, left + drawW, top + drawH), paint)
                }
            }

            // 4. Exact glassos-tv Views.kt soft diagonal specular glare band
            paint.shader = android.graphics.LinearGradient(
                -w * 0.15f, -h * 0.2f, w * 0.65f, h * 0.9f,
                intArrayOf(0, android.graphics.Color.argb(34, 255, 255, 255), 0),
                floatArrayOf(0f, 0.5f, 1f),
                android.graphics.Shader.TileMode.CLAMP,
            )
            c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
            paint.shader = null
            out
        } catch (_: Throwable) { null }
    }

    private fun isMostlyWhiteMark(bm: Bitmap): Boolean = isMostlyWhiteMarkStatic(bm)

    private fun isMostlyDarkMark(bm: Bitmap): Boolean = isMostlyDarkMarkStatic(bm)

    /** Exact port of AbhishekKaisar/glassos-tv AppRepo.dominant(b: Bitmap). */
    private fun glassOsDominant(b: Bitmap): Int = glassOsDominantStatic(b)

    /**
     * Flood-fills away any uniform opaque square OR rounded-square container (e.g. Nuvio's black square
     * or Plex's white rounded-square badge) so EVERY app icon becomes a clean floating transparent glyph
     * with ZERO "icon inside an icon".
     */
    private fun stripUniformOuterBox(src: Bitmap): Bitmap = stripUniformOuterBoxStatic(src)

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

    private fun sampleOpaqueEdgeColor(bm: Bitmap): Int? = sampleOpaqueEdgeColorStatic(bm)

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

    private fun colorLuminance(c: Int): Float = colorLuminanceStatic(c)

    private fun blendRgb(a: Int, b: Int, t: Float): Int = blendRgbStatic(a, b, t)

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

        /**
         * Renders any app icon bitmap using the exact unified Apple tvOS Liquid Glass icon pipeline
         * (stripUniformOuterBox + Dark/Light/Vibrant gradient + contrast tinting + diagonal specular glare)
         * onto a square tile for the App Store and search results.
         */
        @JvmStatic
        fun styleSquareIcon(src: Bitmap, size: Int = 160, styleOverride: String? = null): Bitmap {
            return try {
                val effectiveStyle = styleOverride ?: GlassMotion.iconStyle
                val domColor = glassOsDominantStatic(src)
                val stripped = stripUniformOuterBoxStatic(src)
                val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
                val c = Canvas(out)
                val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG)

                // 1. Background gradient matching effective icon style
                val topCol: Int
                val botCol: Int
                when (effectiveStyle) {
                    "light" -> {
                        topCol = 0xFFF5F7FB.toInt()
                        botCol = 0xFFDFE6F2.toInt()
                    }
                    "dark" -> {
                        topCol = 0xFF1A202E.toInt()
                        botCol = 0xFF0A0D14.toInt()
                    }
                    else -> {
                        topCol = blendRgbStatic(domColor, android.graphics.Color.WHITE, 0.18f)
                        botCol = blendRgbStatic(domColor, android.graphics.Color.BLACK, 0.35f)
                    }
                }
                paint.shader = android.graphics.LinearGradient(
                    0f, 0f, size * 0.4f, size.toFloat(),
                    topCol, botCol,
                    android.graphics.Shader.TileMode.CLAMP,
                )
                c.drawRect(0f, 0f, size.toFloat(), size.toFloat(), paint)
                paint.shader = null

                // 2. Tight-crop transparent margins around the stripped mark so every icon fills cleanly
                val mw = stripped.width; val mh = stripped.height
                val px = IntArray(mw * mh)
                stripped.getPixels(px, 0, mw, 0, 0, mw, mh)
                var minX = mw; var maxX = -1; var minY = mh; var maxY = -1
                for (y in 0 until mh) {
                    val row = y * mw
                    for (x in 0 until mw) {
                        if (android.graphics.Color.alpha(px[row + x]) > 40) {
                            if (x < minX) minX = x; if (x > maxX) maxX = x
                            if (y < minY) minY = y; if (y > maxY) maxY = y
                        }
                    }
                }
                val srcRect = if (maxX >= minX && maxY >= minY) {
                    android.graphics.Rect(minX, minY, maxX + 1, maxY + 1)
                } else {
                    android.graphics.Rect(0, 0, mw, mh)
                }
                val cropW = (srcRect.width()).coerceAtLeast(1).toFloat()
                val cropH = (srcRect.height()).coerceAtLeast(1).toFloat()
                val aspect = cropW / cropH
                val maxW = size * 0.72f
                val maxH = size * 0.66f
                val drawW: Float
                val drawH: Float
                if (aspect >= maxW / maxH) {
                    drawW = maxW
                    drawH = drawW / aspect
                } else {
                    drawH = maxH
                    drawW = drawH * aspect
                }
                val left = (size - drawW) / 2f
                val top = (size - drawH) / 2f
                val dstRect = android.graphics.RectF(left, top, left + drawW, top + drawH)

                val lightTile = effectiveStyle == "light"
                val darkTile = effectiveStyle == "dark"
                if (lightTile && isMostlyWhiteMarkStatic(stripped)) {
                    val darkTintPaint = android.graphics.Paint(paint).apply {
                        colorFilter = android.graphics.PorterDuffColorFilter(0xFF1A202E.toInt(), android.graphics.PorterDuff.Mode.SRC_IN)
                    }
                    c.drawBitmap(stripped, srcRect, dstRect, darkTintPaint)
                } else if (darkTile && isMostlyDarkMarkStatic(stripped)) {
                    val lightTintPaint = android.graphics.Paint(paint).apply {
                        colorFilter = android.graphics.PorterDuffColorFilter(0xFFF3F6FC.toInt(), android.graphics.PorterDuff.Mode.SRC_IN)
                    }
                    c.drawBitmap(stripped, srcRect, dstRect, lightTintPaint)
                } else {
                    c.drawBitmap(stripped, srcRect, dstRect, paint)
                }
                if (stripped !== src) stripped.recycle()

                // 3. Soft diagonal specular glare band (identical to dock & All Apps tiles)
                paint.shader = android.graphics.LinearGradient(
                    -size * 0.15f, -size * 0.2f, size * 0.65f, size * 0.9f,
                    intArrayOf(0, android.graphics.Color.argb(34, 255, 255, 255), 0),
                    floatArrayOf(0f, 0.5f, 1f),
                    android.graphics.Shader.TileMode.CLAMP,
                )
                c.drawRect(0f, 0f, size.toFloat(), size.toFloat(), paint)
                paint.shader = null
                out
            } catch (_: Throwable) { src }
        }

        private fun isMostlyWhiteMarkStatic(bm: Bitmap): Boolean {
            val sx = maxOf(1, bm.width / 12); val sy = maxOf(1, bm.height / 12)
            var lumSum = 0.0; var count = 0
            var y = 0
            while (y < bm.height) {
                var x = 0
                while (x < bm.width) {
                    val px = bm.getPixel(x, y)
                    if (android.graphics.Color.alpha(px) > 160) {
                        lumSum += colorLuminanceStatic(px)
                        count++
                    }
                    x += sx
                }
                y += sy
            }
            return count > 0 && (lumSum / count) > 0.84
        }

        private fun isMostlyDarkMarkStatic(bm: Bitmap): Boolean {
            val sx = maxOf(1, bm.width / 12); val sy = maxOf(1, bm.height / 12)
            var lumSum = 0.0; var count = 0
            var y = 0
            while (y < bm.height) {
                var x = 0
                while (x < bm.width) {
                    val px = bm.getPixel(x, y)
                    if (android.graphics.Color.alpha(px) > 160) {
                        lumSum += colorLuminanceStatic(px)
                        count++
                    }
                    x += sx
                }
                y += sy
            }
            return count > 0 && (lumSum / count) < 0.22
        }

        private fun glassOsDominantStatic(b: Bitmap): Int {
            val small = Bitmap.createScaledBitmap(b, 24, 24, true)
            var r = 0L; var g = 0L; var bl = 0L; var n = 0L
            var r2 = 0L; var g2 = 0L; var b2 = 0L; var n2 = 0L
            val hsv = FloatArray(3)
            for (y in 0 until 24) for (x in 0 until 24) {
                val c = small.getPixel(x, y)
                if (android.graphics.Color.alpha(c) < 200) continue
                android.graphics.Color.colorToHSV(c, hsv)
                r2 += android.graphics.Color.red(c); g2 += android.graphics.Color.green(c); b2 += android.graphics.Color.blue(c); n2++
                if (hsv[1] < 0.25f || hsv[2] < 0.15f) continue
                r += android.graphics.Color.red(c); g += android.graphics.Color.green(c); bl += android.graphics.Color.blue(c); n++
            }
            if (small !== b) small.recycle()
            if (n < 8) { r = r2; g = g2; bl = b2; n = n2 }
            if (n == 0L) return 0xFF2A3350.toInt()
            val c = android.graphics.Color.rgb((r / n).toInt(), (g / n).toInt(), (bl / n).toInt())
            android.graphics.Color.colorToHSV(c, hsv)
            hsv[2] = hsv[2].coerceIn(0.28f, 0.62f)
            return android.graphics.Color.HSVToColor(hsv)
        }

        private fun sampleOpaqueEdgeColorStatic(bm: Bitmap): Int? {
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

        private fun stripUniformOuterBoxStatic(src: Bitmap): Bitmap {
            val w = src.width; val h = src.height
            if (w < 16 || h < 16) return src
            val px = IntArray(w * h)
            src.getPixels(px, 0, w, 0, 0, w, h)

            var edge = sampleOpaqueEdgeColorStatic(src)
            var minX = 0; var maxX = w - 1; var minY = 0; var maxY = h - 1
            if (edge == null) {
                minX = w; maxX = -1; minY = h; maxY = -1
                for (y in 0 until h) {
                    val row = y * w
                    for (x in 0 until w) {
                        if (android.graphics.Color.alpha(px[row + x]) > 200) {
                            if (x < minX) minX = x; if (x > maxX) maxX = x
                            if (y < minY) minY = y; if (y > maxY) maxY = y
                        }
                    }
                }
                if (maxX - minX < 16 || maxY - minY < 16) return src
                val mx = (minX + maxX) / 2
                val my = (minY + maxY) / 2
                val inset = 4
                val pts = arrayOf(
                    px[(minY + inset).coerceAtMost(maxY) * w + mx],
                    px[(maxY - inset).coerceAtLeast(minY) * w + mx],
                    px[my * w + (minX + inset).coerceAtMost(maxX)],
                    px[my * w + (maxX - inset).coerceAtLeast(minX)],
                )
                if (pts.any { android.graphics.Color.alpha(it) < 235 }) return src
                val r0 = android.graphics.Color.red(pts[0])
                val g0 = android.graphics.Color.green(pts[0])
                val b0 = android.graphics.Color.blue(pts[0])
                val uniform = pts.all {
                    kotlin.math.abs(android.graphics.Color.red(it) - r0) < 24 &&
                        kotlin.math.abs(android.graphics.Color.green(it) - g0) < 24 &&
                        kotlin.math.abs(android.graphics.Color.blue(it) - b0) < 24
                }
                if (!uniform) return src
                edge = android.graphics.Color.rgb(r0, g0, b0)
            }

            val er = android.graphics.Color.red(edge)
            val eg = android.graphics.Color.green(edge)
            val eb = android.graphics.Color.blue(edge)
            val visited = BooleanArray(w * h)
            val queue = IntArray(w * h)
            var head = 0; var tail = 0
            fun matchesBg(col: Int): Boolean {
                val a = android.graphics.Color.alpha(col)
                if (a < 25) return true
                return kotlin.math.abs(android.graphics.Color.red(col) - er) <= 36 &&
                    kotlin.math.abs(android.graphics.Color.green(col) - eg) <= 36 &&
                    kotlin.math.abs(android.graphics.Color.blue(col) - eb) <= 36
            }
            fun enqueue(idx: Int) {
                if (!visited[idx] && matchesBg(px[idx])) {
                    visited[idx] = true
                    queue[tail++] = idx
                }
            }
            for (x in 0 until w) { enqueue(x); enqueue((h - 1) * w + x) }
            for (y in 0 until h) { enqueue(y * w); enqueue(y * w + (w - 1)) }
            if (minX > 0 || minY > 0 || maxX < w - 1 || maxY < h - 1) {
                for (x in minX..maxX) { enqueue(minY * w + x); enqueue(maxY * w + x) }
                for (y in minY..maxY) { enqueue(y * w + minX); enqueue(y * w + maxX) }
            }
            while (head < tail) {
                val cur = queue[head++]
                px[cur] = 0
                val cx = cur % w; val cy = cur / w
                if (cx > 0) enqueue(cur - 1)
                if (cx + 1 < w) enqueue(cur + 1)
                if (cy > 0) enqueue(cur - w)
                if (cy + 1 < h) enqueue(cur + w)
            }
            val remaining = px.count { android.graphics.Color.alpha(it) > 80 }
            if (remaining < (w * h * 0.04f).toInt()) return src
            val clean = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            clean.setPixels(px, 0, w, 0, 0, w, h)
            return clean
        }

        private fun colorLuminanceStatic(c: Int): Float =
            (0.299f * android.graphics.Color.red(c) + 0.587f * android.graphics.Color.green(c) + 0.114f * android.graphics.Color.blue(c)) / 255f

        private fun blendRgbStatic(a: Int, b: Int, t: Float): Int {
            val inv = 1f - t
            return android.graphics.Color.rgb(
                (android.graphics.Color.red(a) * inv + android.graphics.Color.red(b) * t).toInt().coerceIn(0, 255),
                (android.graphics.Color.green(a) * inv + android.graphics.Color.green(b) * t).toInt().coerceIn(0, 255),
                (android.graphics.Color.blue(a) * inv + android.graphics.Color.blue(b) * t).toInt().coerceIn(0, 255),
            )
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
