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
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Instant 0ms-indexed profile avatar library (1,100+ real GitHub-hosted PlayStation, Gaming,
 * Xbox & PC, Nintendo Switch, Netflix, Marvel, Anime, and Animated portraits) organised into
 * Categories -> Subcategories with 8-thread parallel thumbnail pre-warming and 0ms local search.
 */
object ProfileAvatars {
    data class AvatarOption(
        val id: String,
        val label: String,
        val url: String,
        val category: String,
        val subcategory: String = "All",
    )

    val CATEGORIES = arrayOf(
        "Superheroes",
        "Gaming",
        "PlayStation",
        "Nintendo",
        "Anime",
        "Pokémon",
        "Movies & TV",
        "Animated",
    )

    private val avatarPool = Executors.newFixedThreadPool(12)
    private val catalogCache = ConcurrentHashMap<String, List<AvatarOption>>()
    private val subCategoryCache = ConcurrentHashMap<String, List<String>>()
    private val allAvatars = CopyOnWriteArrayList<AvatarOption>()
    private val bitmapCache = LruCache<String, Bitmap>(320)
    private val loadingUrls = ConcurrentHashMap.newKeySet<String>()
    @Volatile private var diskCacheDir: java.io.File? = null
    @Volatile private var loaded = false

    fun init(assets: AssetManager, cacheRoot: java.io.File? = null) {
        if (cacheRoot != null && diskCacheDir == null) {
            diskCacheDir = java.io.File(cacheRoot, "avatar_thumbs").apply { mkdirs() }
        }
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
                    val cat = o.optString("category")
                    val sub = o.optString("subcategory").ifBlank { "All" }
                    if (url.isBlank() || cat.isBlank()) continue
                    val opt = AvatarOption(url, label, url, cat, sub)
                    allAvatars.add(opt)
                    byCat.getOrPut(cat) { ArrayList() }.add(opt)
                }
                byCat.forEach { (k, v) ->
                    catalogCache[k] = v
                    val subs = LinkedHashSet<String>()
                    subs.add("All")
                    v.forEach { subs.add(it.subcategory) }
                    subCategoryCache[k] = subs.toList()
                }
                CATEGORIES.forEach { cat ->
                    catalogCache[cat]?.take(12)?.forEach { opt -> loadBitmap(opt.url, avatarPool) {} }
                }
            } catch (_: Throwable) {
            }
        }
    }

    fun prewarmAll() {
        CATEGORIES.forEach { cat ->
            catalogCache[cat]?.take(12)?.forEach { opt -> loadBitmap(opt.url, avatarPool) {} }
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

    private fun decodeDownsampled(bytes: ByteArray, maxDim: Int = 192): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= maxDim && bounds.outHeight / (sample * 2) >= maxDim) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }

    fun loadBitmap(url: String, executor: ExecutorService, onLoaded: () -> Unit) {
        if (url.isBlank() || bitmapCache.get(url) != null || !loadingUrls.add(url)) return
        avatarPool.execute {
            var bmp: Bitmap? = null
            var conn: HttpURLConnection? = null
            val diskFile = diskCacheDir?.let { java.io.File(it, "${url.hashCode().toUInt().toString(16)}.jpg") }
            try {
                if (diskFile != null && diskFile.exists() && diskFile.length() > 512L) {
                    bmp = BitmapFactory.decodeFile(diskFile.absolutePath)
                }
                if (bmp == null) {
                    conn = (URL(url).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 4500; readTimeout = 5500; instanceFollowRedirects = true
                        setRequestProperty("User-Agent", "GlassLauncher/2.0 AndroidTV")
                    }
                    if (conn.responseCode in 200..299) {
                        val rawBytes = conn.inputStream.use { it.readBytes() }
                        bmp = decodeDownsampled(rawBytes, 192)
                        if (bmp != null && diskFile != null) {
                            try { diskFile.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 84, it) } } catch (_: Throwable) {}
                        }
                    }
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

    fun subcategoriesFor(category: String): List<String> = subCategoryCache[category] ?: listOf("All")

    fun optionsForCategory(category: String, subcategory: String = "All"): List<AvatarOption> {
        val list = catalogCache[category].orEmpty()
        return if (subcategory == "All") list else list.filter { it.subcategory == subcategory }
    }

    /** Instant 0ms search across all 1,100+ curated portraits by label, category, or subcategory. */
    fun searchOnline(query: String, onResults: (List<AvatarOption>) -> Unit) {
        val q = query.trim()
        if (q.isEmpty()) { onResults(emptyList()); return }
        val matches = allAvatars.filter {
            it.label.contains(q, ignoreCase = true) ||
                it.subcategory.contains(q, ignoreCase = true) ||
                it.category.contains(q, ignoreCase = true)
        }.take(48)
        matches.take(18).forEach { loadBitmap(it.url, avatarPool) {} }
        onResults(matches)
    }

    fun fetchCategory(category: String, executor: ExecutorService, onReady: () -> Unit) {
        val list = catalogCache[category]
        if (!list.isNullOrEmpty()) {
            list.take(18).forEach { loadBitmap(it.url, avatarPool) {} }
        }
        onReady()
    }
}
