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

    /** Optional light/dark logo from dashboard-icons, resolved only from the installed app's display name. */
    fun dashboardLogoPng(label: String, darkBackground: Boolean): ByteArray? {
        val slug = label.lowercase(Locale.ROOT).replace("+", " ").replace(Regex("[^a-z0-9]+"), "-").trim('-')
        if (slug.isBlank()) return null
        val preferred = if (darkBackground) "$slug-light" else "$slug-dark"
        for (candidate in listOf(preferred, slug).distinct()) {
            val key = "$candidate.png"
            dashboardCache.get(key)?.let { return it }
            var connection: HttpURLConnection? = null
            try {
                connection = (URL("https://cdn.jsdelivr.net/gh/homarr-labs/dashboard-icons/png/$key").openConnection() as HttpURLConnection).apply {
                    connectTimeout = 3500; readTimeout = 4500; instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "GlassLauncher/2.0 AndroidTV")
                }
                if (connection.responseCode !in 200..299 || connection.contentLength > 2 * 1024 * 1024) continue
                connection.inputStream.use { input ->
                    val output = ByteArrayOutputStream()
                    val buffer = ByteArray(8192)
                    var total = 0
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > 2 * 1024 * 1024) break
                        output.write(buffer, 0, count)
                    }
                    val bytes = output.toByteArray()
                    if (bytes.isNotEmpty() && total <= 2 * 1024 * 1024) {
                        dashboardCache.put(key, bytes)
                        return bytes
                    }
                }
            } catch (_: Throwable) {
            } finally { connection?.disconnect() }
        }
        return null
    }

    companion object {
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
