package com.glasslauncher

import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Massive, well-organised profile avatar catalog (200+ high-res Rockstar Games, PlayStation, Xbox,
 * Disney & Pixar, Marvel & DC, Anime, Movies & TV, and Music artworks) with instant parallel pre-warming
 * and live full-catalog + online search.
 */
object ProfileAvatars {
    data class AvatarOption(val id: String, val label: String, val url: String, val category: String)

    val CATEGORIES = arrayOf(
        "Rockstar Games",
        "PlayStation",
        "Xbox",
        "Disney & Pixar",
        "Marvel & DC",
        "Anime",
        "Movies & TV",
        "Music",
    )

    private val CATEGORY_QUERIES = mapOf(
        "Rockstar Games" to listOf("Grand Theft Auto V", "Red Dead Redemption 2", "GTA San Andreas", "GTA Vice City", "Max Payne", "Bully Rockstar", "L.A. Noire"),
        "PlayStation" to listOf("God of War Ragnarok", "Spider-Man PlayStation", "The Last of Us", "Ghost of Tsushima", "Horizon Forbidden West", "Astro Bot", "Gran Turismo", "Uncharted"),
        "Xbox" to listOf("Halo Infinite", "Forza Horizon 5", "Gears of War", "Sea of Thieves", "Starfield", "Fallout", "Minecraft", "Doom Eternal"),
        "Disney & Pixar" to listOf("Star Wars", "Toy Story", "Inside Out", "The Mandalorian", "The Lion King", "Frozen Disney", "Ratatouille", "Wall-E"),
        "Marvel & DC" to listOf("Avengers", "Spider-Man", "Deadpool", "Iron Man", "The Batman", "Wolverine", "Guardians of the Galaxy", "Venom"),
        "Anime" to listOf("Dragon Ball", "Naruto", "One Piece", "Demon Slayer", "Jujutsu Kaisen", "Attack on Titan", "Studio Ghibli", "Cyberpunk Edgerunners"),
        "Movies & TV" to listOf("Breaking Bad", "Stranger Things", "Dune Soundtrack", "Interstellar", "John Wick", "Oppenheimer", "The Matrix", "Avatar"),
        "Music" to listOf("The Weeknd", "Travis Scott", "Daft Punk", "Kendrick Lamar", "Drake", "Frank Ocean", "Billie Eilish", "Gorillaz"),
    )

    private val avatarPool = Executors.newFixedThreadPool(8)
    private val catalogCache = ConcurrentHashMap<String, List<AvatarOption>>()
    private val bitmapCache = LruCache<String, Bitmap>(256)
    private val loadingUrls = ConcurrentHashMap.newKeySet<String>()
    private val fetchingCategories = ConcurrentHashMap.newKeySet<String>()

    fun prewarmAll() {
        for (cat in CATEGORIES) {
            if (!catalogCache.containsKey(cat)) fetchCategory(cat, avatarPool) {}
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
                    connectTimeout = 4500; readTimeout = 5500; instanceFollowRedirects = true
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

    /** Instant local filter across all loaded categories + live online search for any custom query. */
    fun searchOnline(query: String, onResults: (List<AvatarOption>) -> Unit) {
        val q = query.trim()
        if (q.isEmpty()) { onResults(emptyList()); return }
        val local = catalogCache.values.flatten().filter {
            it.label.contains(q, ignoreCase = true) || it.category.contains(q, ignoreCase = true)
        }.distinctBy { it.url }.take(24)
        if (local.isNotEmpty()) onResults(local)
        avatarPool.execute {
            val found = LinkedHashMap<String, AvatarOption>()
            local.forEach { found[it.url] = it }
            queryItunes(q, "Search", found, limit = 18)
            val list = found.values.toList()
            list.take(12).forEach { loadBitmap(it.url, avatarPool) {} }
            onResults(list)
        }
    }

    fun fetchCategory(category: String, executor: ExecutorService, onReady: () -> Unit) {
        if (catalogCache.containsKey(category) && catalogCache[category]!!.isNotEmpty()) {
            onReady(); return
        }
        if (!fetchingCategories.add(category)) return
        avatarPool.execute {
            try {
                val queries = CATEGORY_QUERIES[category] ?: listOf(category)
                val found = LinkedHashMap<String, AvatarOption>()
                for (q in queries) {
                    queryItunes(q, category, found, limit = 6)
                    if (found.size >= 30) break
                }
                val list = found.values.toList()
                if (list.isNotEmpty()) {
                    catalogCache[category] = list
                    // Pre-warm first 12 thumbnails immediately in parallel so switching tabs is instant.
                    list.take(12).forEach { opt -> loadBitmap(opt.url, avatarPool) {} }
                }
                onReady()
            } finally {
                fetchingCategories.remove(category)
            }
        }
    }

    private fun queryItunes(query: String, category: String, out: LinkedHashMap<String, AvatarOption>, limit: Int) {
        val enc = URLEncoder.encode(query, "UTF-8")
        // media=all works reliably in every region (unlike media=movie which often returns 0 results!).
        val endpoint = "https://itunes.apple.com/search?term=$enc&media=all&limit=$limit"
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                connectTimeout = 4500; readTimeout = 5500; instanceFollowRedirects = true
                setRequestProperty("User-Agent", "GlassLauncher/2.0 AndroidTV")
            }
            if (conn.responseCode !in 200..299) return
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val results = JSONObject(body).optJSONArray("results") ?: return
            for (i in 0 until results.length()) {
                val item = results.optJSONObject(i) ?: continue
                val rawUrl = item.optString("artworkUrl100").ifBlank { item.optString("artworkUrl512") }
                if (rawUrl.isBlank()) continue
                val hiRes = rawUrl.replace("100x100bb", "300x300bb").replace("100x100", "300x300")
                val name = item.optString("collectionName").ifBlank { item.optString("trackName") }.ifBlank { query }
                if (!out.containsKey(hiRes)) {
                    out[hiRes] = AvatarOption(hiRes, name, hiRes, category)
                }
            }
        } catch (_: Throwable) {
        } finally {
            conn?.disconnect()
        }
    }
}
