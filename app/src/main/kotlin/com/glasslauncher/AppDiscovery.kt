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
