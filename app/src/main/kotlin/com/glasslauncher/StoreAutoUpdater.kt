package com.glasslauncher

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Automatic background APK updater for Glass App Store direct-APK apps (F-Droid + GitHub).
 * Runs silently after boot and every 12h: checks installed direct-APK apps against live latest
 * releases, downloads updates automatically, and uses USER_ACTION_NOT_REQUIRED on API 31+ so
 * Glass-installed apps update silently without user intervention.
 */
object StoreAutoUpdater {
    private const val TAG = "GlassAutoUpdater"
    private const val PREF_FILE = "glass_auto_updater"
    private const val KEY_LAST_CHECK = "last_check_ms"
    private const val CHECK_INTERVAL_MS = 12L * 60L * 60L * 1000L
    private const val ACTION_SILENT_UPDATE = "com.glasslauncher.ACTION_INSTALL_RESULT"
    private val exec = Executors.newSingleThreadExecutor()

    fun scheduleCheck(context: Context, onToast: (String) -> Unit) {
        val appCtx = context.applicationContext
        exec.execute {
            try {
                val prefs = appCtx.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
                val now = System.currentTimeMillis()
                if (now - prefs.getLong(KEY_LAST_CHECK, 0L) < CHECK_INTERVAL_MS) return@execute
                if (Build.VERSION.SDK_INT >= 26 && !appCtx.packageManager.canRequestPackageInstalls()) return@execute

                val catalogJson = appCtx.assets.open("nativeui/glass_store_catalog.json").bufferedReader().use { it.readText() }
                val featured = JSONObject(catalogJson).getJSONArray("featured")
                val pm = appCtx.packageManager
                var checked = 0

                for (i in 0 until featured.length()) {
                    val o = featured.getJSONObject(i)
                    val pkg = o.optString("packageId")
                    val repo = o.optString("repo")
                    if (pkg.isBlank() || repo.isBlank()) continue
                    val info = try {
                        @Suppress("DEPRECATION")
                        pm.getPackageInfo(pkg, 0)
                    } catch (_: Throwable) { null } ?: continue

                    checked++
                    val name = o.optString("name", pkg)
                    val installedCode = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
                    val installedVer = info.versionName.orEmpty()

                    if (repo == "fdroid") {
                        val latest = fetchFdroidLatest(pkg) ?: continue
                        if (latest.first > installedCode) {
                            Log.i(TAG, "Auto-updating F-Droid app $name ($installedCode -> ${latest.first})")
                            installLatestApk(appCtx, pkg, name, latest.second, onToast)
                        }
                    } else if (repo.contains("/")) {
                        val lastTagKey = "gh_tag_$pkg"
                        val lastAppliedTag = prefs.getString(lastTagKey, "")
                        val latest = fetchGithubLatest(repo, o.optString("apkMatch", ".apk")) ?: continue
                        val (tag, apkUrl) = latest
                        if (tag.isNotBlank() && tag != lastAppliedTag && !installedVer.contains(tag.trimStart('v', 'V'))) {
                            Log.i(TAG, "Auto-updating GitHub app $name ($installedVer -> $tag)")
                            if (installLatestApk(appCtx, pkg, name, apkUrl, onToast)) {
                                prefs.edit().putString(lastTagKey, tag).apply()
                            }
                        }
                    }
                }
                prefs.edit().putLong(KEY_LAST_CHECK, now).apply()
                Log.i(TAG, "Auto-update check complete ($checked installed direct-APK apps checked)")
            } catch (t: Throwable) {
                Log.w(TAG, "Auto-update check skipped", t)
            }
        }
    }

    private fun fetchFdroidLatest(pkg: String): Pair<Long, String>? = try {
        val c = (URL("https://f-droid.org/api/v1/packages/$pkg").openConnection() as HttpURLConnection).apply {
            connectTimeout = 7000; readTimeout = 7000; instanceFollowRedirects = true
            setRequestProperty("User-Agent", "GlassLauncher/2.0 AndroidTV")
        }
        if (c.responseCode in 200..299) {
            val ver = JSONObject(c.inputStream.bufferedReader().use { it.readText() }).optLong("suggestedVersionCode", -1L)
            c.disconnect()
            if (ver > 0L) ver to "https://f-droid.org/repo/${pkg}_${ver}.apk" else null
        } else { c.disconnect(); null }
    } catch (_: Throwable) { null }

    private fun fetchGithubLatest(repo: String, match: String): Pair<String, String>? {
        val abis = Build.SUPPORTED_ABIS.map { it.lowercase() }
        fun pick(assets: JSONArray?): String? {
            if (assets == null) return null
            val apks = mutableListOf<Pair<String, String>>()
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                val u = a.optString("browser_download_url")
                val n = a.optString("name").lowercase()
                if (n.endsWith(".apk") && u.isNotEmpty()) apks.add(n to u)
            }
            if (apks.isEmpty()) return null
            for (abi in abis) apks.firstOrNull { (n, _) -> n.contains(abi) && (match.isEmpty() || n.contains(match.lowercase())) }?.let { return it.second }
            apks.firstOrNull { (n, _) -> (n.contains("universal") || n.contains("all")) && (match.isEmpty() || n.contains(match.lowercase())) }?.let { return it.second }
            if (match.isNotEmpty()) apks.firstOrNull { (n, _) -> n.contains(match.lowercase()) }?.let { return it.second }
            return apks.first().second
        }
        return try {
            val c = (URL("https://api.github.com/repos/$repo/releases/latest").openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000; readTimeout = 8000
                setRequestProperty("User-Agent", "GlassLauncher/2.0")
                setRequestProperty("Accept", "application/vnd.github+json")
            }
            if (c.responseCode in 200..299) {
                val obj = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
                c.disconnect()
                val tag = obj.optString("tag_name")
                val apk = pick(obj.optJSONArray("assets"))
                if (tag.isNotBlank() && apk != null) tag to apk else null
            } else { c.disconnect(); null }
        } catch (_: Throwable) { null }
    }

    private fun installLatestApk(ctx: Context, pkg: String, name: String, apkUrl: String, onToast: (String) -> Unit): Boolean {
        return try {
            val c = (URL(apkUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15000; readTimeout = 30000; instanceFollowRedirects = true
                setRequestProperty("User-Agent", "GlassLauncher/2.0 AndroidTV")
            }
            if (c.responseCode !in 200..299) { c.disconnect(); return false }
            val installer = ctx.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(pkg)
                if (Build.VERSION.SDK_INT >= 31) {
                    setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                }
            }
            val sessionId = installer.createSession(params)
            installer.openSession(sessionId).use { session ->
                session.openWrite("update.apk", 0, -1).use { out ->
                    c.inputStream.use { inp -> inp.copyTo(out, 16384) }
                    session.fsync(out)
                }
                val cb = Intent(ACTION_SILENT_UPDATE).apply {
                    setPackage(ctx.packageName)
                    putExtra("glass.install.pkg", pkg)
                    putExtra("glass.install.name", name)
                }
                val pi = PendingIntent.getBroadcast(ctx, sessionId, cb, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
                session.commit(pi.intentSender)
            }
            c.disconnect()
            onToast("Auto-updating $name to latest version...")
            true
        } catch (t: Throwable) {
            Log.w(TAG, "Auto-update failed for $name", t)
            false
        }
    }
}
