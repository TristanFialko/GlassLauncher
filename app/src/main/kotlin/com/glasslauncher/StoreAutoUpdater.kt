package com.glasslauncher

import android.app.PendingIntent
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Android TV 11+ (VIP7802) & 12-16 APK Auto-Updater.
 * 1. Silently checks installed F-Droid & GitHub direct-APK apps every 6h (or on demand).
 * 2. Pre-downloads newer APKs to cacheDir/pending_updates/<pkg>.apk in the background.
 * 3. On API 31+ (or Device Owner on Android 11), installs silently via USER_ACTION_NOT_REQUIRED.
 * 4. On standard Android 11 (VIP7802), stages the pre-downloaded APK in [pendingUpdates] for
 *    instant 0-second install from the App Store's Updates tab.
 */
object StoreAutoUpdater {
    data class PendingUpdate(
        val packageId: String,
        val name: String,
        val newVersion: String,
        val apkFile: File,
    )

    private const val TAG = "GlassAutoUpdater"
    private const val PREF_FILE = "glass_auto_updater"
    private const val KEY_LAST_CHECK = "last_check_ms"
    private const val CHECK_INTERVAL_MS = 6L * 60L * 60L * 1000L
    private const val ACTION_INSTALL_RESULT = "com.glasslauncher.ACTION_INSTALL_RESULT"
    private val exec = Executors.newSingleThreadExecutor()

    val pendingUpdates = ConcurrentHashMap<String, PendingUpdate>()

    fun scheduleCheck(context: Context, force: Boolean = false, onToast: (String) -> Unit = {}, onDone: () -> Unit = {}) {
        val appCtx = context.applicationContext
        exec.execute {
            try {
                val prefs = appCtx.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
                val now = System.currentTimeMillis()
                if (!force && now - prefs.getLong(KEY_LAST_CHECK, 0L) < CHECK_INTERVAL_MS) {
                    onDone(); return@execute
                }
                val updateDir = File(appCtx.cacheDir, "pending_updates").apply { mkdirs() }
                val catalogJson = appCtx.assets.open("nativeui/glass_store_catalog.json").bufferedReader().use { it.readText() }
                val featured = JSONObject(catalogJson).getJSONArray("featured")
                val pm = appCtx.packageManager
                val canSilent = canSilentInstall(appCtx)
                var staged = 0

                for (i in 0 until featured.length()) {
                    val o = featured.getJSONObject(i)
                    val pkg = o.optString("packageId")
                    val repo = o.optString("repo")
                    if (pkg.isBlank() || repo.isBlank()) continue
                    val info = try {
                        @Suppress("DEPRECATION")
                        pm.getPackageInfo(pkg, 0)
                    } catch (_: Throwable) { null } ?: continue

                    val name = o.optString("name", pkg)
                    val installedCode = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
                    val installedVer = info.versionName.orEmpty()

                    var newVerLabel: String? = null
                    var downloadUrl: String? = null

                    if (repo == "fdroid") {
                        val latest = fetchFdroidLatest(pkg)
                        if (latest != null && latest.first > installedCode) {
                            newVerLabel = "v${latest.first}"
                            downloadUrl = latest.second
                        }
                    } else if (repo.contains("/")) {
                        val lastApplied = prefs.getString("gh_tag_$pkg", "")
                        val latest = fetchGithubLatest(repo, o.optString("apkMatch", ".apk"))
                        if (latest != null && latest.first.isNotBlank() && latest.first != lastApplied && !installedVer.contains(latest.first.trimStart('v', 'V'))) {
                            newVerLabel = latest.first
                            downloadUrl = latest.second
                        }
                    }

                    if (newVerLabel != null && downloadUrl != null) {
                        val outFile = File(updateDir, "$pkg.apk")
                        val tmpFile = File(updateDir, "$pkg.apk.part")
                        if (downloadToFile(downloadUrl, tmpFile)) {
                            tmpFile.renameTo(outFile)
                            if (canSilent && installFileWithSession(appCtx, pkg, name, outFile, silent = true)) {
                                prefs.edit().putString("gh_tag_$pkg", newVerLabel).apply()
                                pendingUpdates.remove(pkg)
                                onToast("Auto-updated $name to $newVerLabel")
                            } else {
                                pendingUpdates[pkg] = PendingUpdate(pkg, name, newVerLabel, outFile)
                                staged++
                            }
                        } else {
                            tmpFile.delete()
                        }
                    }
                }
                prefs.edit().putLong(KEY_LAST_CHECK, now).apply()
                if (staged > 0) {
                    onToast("$staged app update${if (staged == 1) "" else "s"} downloaded & ready in App Store")
                }
            } catch (t: Throwable) {
                Log.w(TAG, "Auto-update check skipped", t)
            } finally {
                onDone()
            }
        }
    }

    /** Instant 0-second install of an already pre-downloaded update APK from local disk. */
    fun installPendingNow(context: Context, pkg: String): Boolean {
        val pending = pendingUpdates[pkg] ?: return false
        if (!pending.apkFile.exists() || pending.apkFile.length() < 32_768L) {
            pendingUpdates.remove(pkg)
            return false
        }
        return installFileWithSession(context, pending.packageId, pending.name, pending.apkFile, silent = canSilentInstall(context))
    }

    private fun canSilentInstall(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 31) return true
        return try {
            val dpm = ctx.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
            dpm?.isDeviceOwnerApp(ctx.packageName) == true
        } catch (_: Throwable) { false }
    }

    private fun downloadToFile(url: String, dest: File): Boolean = try {
        val c = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000; readTimeout = 30000; instanceFollowRedirects = true
            setRequestProperty("User-Agent", "GlassLauncher/2.0 AndroidTV")
        }
        val ok = c.responseCode in 200..299
        if (ok) {
            c.inputStream.use { inp -> dest.outputStream().use { out -> inp.copyTo(out, 16384) } }
        }
        c.disconnect()
        ok && dest.exists() && dest.length() > 32_768L
    } catch (_: Throwable) { false }

    private fun installFileWithSession(ctx: Context, pkg: String, name: String, apkFile: File, silent: Boolean): Boolean = try {
        val installer = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(pkg)
            if (silent && Build.VERSION.SDK_INT >= 31) {
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
        }
        val sessionId = installer.createSession(params)
        installer.openSession(sessionId).use { session ->
            session.openWrite("update.apk", 0, apkFile.length()).use { out ->
                apkFile.inputStream().use { inp -> inp.copyTo(out, 16384) }
                session.fsync(out)
            }
            val cb = Intent(ACTION_INSTALL_RESULT).apply {
                setPackage(ctx.packageName)
                putExtra("glass.install.pkg", pkg)
                putExtra("glass.install.name", name)
            }
            val pi = PendingIntent.getBroadcast(ctx, sessionId, cb, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
            session.commit(pi.intentSender)
        }
        true
    } catch (t: Throwable) {
        Log.w(TAG, "Install session failed for $name", t)
        false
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
}
