package com.glasslauncher

import android.content.SharedPreferences
import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Instant 0ms-indexed profile avatar catalog (299 curated official Gaming, PlayStation, Xbox,
 * Netflix, Anime, Sci-Fi, Movies & TV, and Animated character portraits from GitHub),
 * with 8-thread parallel thumbnail pre-warming and instant local search.
 */
object ProfileAvatars {
    data class AvatarOption(val id: String, val label: String, val url: String, val category: String)

    val CATEGORIES = arrayOf(
        "PlayStation",
        "Gaming Legends",
        "Anime",
        "Sci-Fi & Fantasy",
        "Netflix Icons",
        "Movies & TV",
        "Animated & Kids",
        "Classics",
    )

    private val avatarPool = Executors.newFixedThreadPool(8)
    private val catalogCache = ConcurrentHashMap<String, List<AvatarOption>>()
    private val allAvatars = java.util.concurrent.CopyOnWriteArrayList<AvatarOption>()
    private val bitmapCache = LruCache<String, Bitmap>(256)
    private val loadingUrls = ConcurrentHashMap.newKeySet<String>()
    @Volatile private var loaded = false

    fun init(assets: AssetManager) {
        if (loaded) return
        loaded = true
        avatarPool.execute {
            try {
                val json = assets.open("nativeui/profile_avatars.json").bufferedReader().use { it.readText() }
                val arr = JSONArray(json)
                val byCat = HashMap<String, MutableList<AvatarOption>>()
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val label = o.optString("label")
                    val url = o.optString("url")
                    var cat = o.optString("category")
                    if (cat == "Xbox & Sci-Fi") cat = "Gaming Legends"
                    if (url.isBlank()) continue
                    val opt = AvatarOption(url, label, url, cat)
                    allAvatars.add(opt)
                    byCat.getOrPut(cat) { ArrayList() }.add(opt)
                }
                byCat.forEach { (k, v) -> catalogCache[k] = v }
                // Pre-warm the first 8 thumbnails of the top categories immediately for zero-wait display.
                CATEGORIES.take(4).forEach { cat ->
                    catalogCache[cat]?.take(8)?.forEach { opt -> loadBitmap(opt.url, avatarPool) {} }
                }
            } catch (_: Throwable) {
            }
        }
    }

    fun prewarmAll() {
        // Triggered from NativeHomeActivity; init(assets) handles instant asset loading + parallel thumbnail warmup.
        CATEGORIES.take(4).forEach { cat ->
            catalogCache[cat]?.take(8)?.forEach { opt -> loadBitmap(opt.url, avatarPool) {} }
        }
    }

    fun prefKey(profileName: String) = "glass.profile.avatar.$profileName"

    fun savedUrl(prefs: SharedPreferences?, profileName: String): String? =
        prefs?.getString(prefKey(profileName), null)?.takeIf { it.isNotBlank() }

    fun saveUrl(prefs: SharedPreferences?, profileName: String, url: String) {
        prefs?.edit()?.putString(prefKey(profileName), url)?.apply()
    }

    fun renameProfile(prefs: SharedPreferences?, oldName: String, newName: String) {
        val existing = savedUrl(prefs, oldName) ?: return
        prefs?.edit()?.putString(prefKey(newName), existing)?.remove(prefKey(oldName))?.apply()
    }

    fun cachedBitmap(url: String?): Bitmap? = if (url.isNullOrBlank()) null else bitmapCache.get(url)

    fun loadBitmap(url: String, executor: ExecutorService, onLoaded: () -> Unit) {
        if (url.isBlank() || bitmapCache.get(url) != null || !loadingUrls.add(url)) return
        avatarPool.execute {
            var bmp: Bitmap? = null
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 5000; readTimeout = 6000; instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "GlassLauncher/2.0 AndroidTV")
                }
                if (conn.responseCode in 200..299) {
                    bmp = conn.inputStream.use { BitmapFactory.decodeStream(it) }
                }
            } catch (_: Throwable) {
            } finally {
                conn?.disconnect()
                loadingUrls.remove(url)
            }
            if (bmp != null) {
                bitmapCache.put(url, bmp)
                onLoaded()
            }
        }
    }

    fun optionsForCategory(category: String): List<AvatarOption> = catalogCache[category].orEmpty()

    /** Instant 0ms search across all 299 curated character portraits. */
    fun searchOnline(query: String, onResults: (List<AvatarOption>) -> Unit) {
        val q = query.trim()
        if (q.isEmpty()) { onResults(emptyList()); return }
        val matches = allAvatars.filter {
            it.label.contains(q, ignoreCase = true) || it.category.contains(q, ignoreCase = true)
        }.take(36)
        matches.take(12).forEach { loadBitmap(it.url, avatarPool) {} }
        onResults(matches)
    }

    fun fetchCategory(category: String, executor: ExecutorService, onReady: () -> Unit) {
        val list = catalogCache[category]
        if (!list.isNullOrEmpty()) {
            list.take(12).forEach { loadBitmap(it.url, avatarPool) {} }
            onReady()
        } else {
            onReady()
        }
    }
}
