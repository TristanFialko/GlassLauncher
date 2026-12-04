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

/**
 * Categorized profile avatar catalog (100+ real high-res Marvel, Gaming, Movie, Animated & Sci-Fi artworks)
 * backed by Apple's mzstatic CDN via iTunes Search, with instant memory caching and SharedPreferences persistence.
 */
object ProfileAvatars {
    data class AvatarOption(val id: String, val label: String, val url: String, val category: String)

    val CATEGORIES = arrayOf("Marvel", "Gaming", "Cinema", "Anime", "Sci-Fi", "Heroes", "Neon", "Music")

    private val CATEGORY_QUERIES = mapOf(
        "Marvel" to listOf("Avengers", "Spider-Man", "Deadpool", "Iron Man", "Guardians of the Galaxy"),
        "Gaming" to listOf("Grand Theft Auto", "Super Mario", "The Last of Us", "Sonic the Hedgehog", "PlayStation"),
        "Cinema" to listOf("Dune", "Batman", "John Wick", "Top Gun", "Oppenheimer"),
        "Anime" to listOf("Spider-Verse", "Studio Ghibli", "Dragon Ball", "Demon Slayer", "Pixar"),
        "Sci-Fi" to listOf("Star Wars", "Interstellar", "Blade Runner", "Avatar", "Matrix"),
        "Heroes" to listOf("Superman", "Wonder Woman", "Wolverine", "Black Panther", "Doctor Strange"),
        "Neon" to listOf("Cyberpunk", "Tron", "Drive", "Akira", "Synthwave"),
        "Music" to listOf("The Weeknd", "Daft Punk", "Kendrick Lamar", "Travis Scott", "Billie Eilish"),
    )

    private val avatarPool = java.util.concurrent.Executors.newFixedThreadPool(4)

    fun prewarmAll() {
        for (cat in CATEGORIES) {
            if (!catalogCache.containsKey(cat)) fetchCategory(cat, avatarPool) {}
        }
    }

    private val catalogCache = ConcurrentHashMap<String, List<AvatarOption>>()
    private val bitmapCache = LruCache<String, Bitmap>(128)
    private val loadingUrls = ConcurrentHashMap.newKeySet<String>()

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
        executor.execute {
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

    fun fetchCategory(category: String, executor: ExecutorService, onReady: () -> Unit) {
        if (catalogCache.containsKey(category)) { onReady(); return }
        executor.execute {
            val queries = CATEGORY_QUERIES[category] ?: listOf(category)
            val found = LinkedHashMap<String, AvatarOption>()
            for (q in queries) {
                val enc = URLEncoder.encode(q, "UTF-8")
                val media = when (category) {
                    "Gaming" -> "software"
                    "Music" -> "music"
                    else -> "movie"
                }
                val endpoint = "https://itunes.apple.com/search?term=$enc&media=$media&limit=8"
                var conn: HttpURLConnection? = null
                try {
                    conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 5000; readTimeout = 6000; instanceFollowRedirects = true
                    }
                    if (conn.responseCode !in 200..299) continue
                    val body = conn.inputStream.bufferedReader().use { it.readText() }
                    val results = JSONObject(body).optJSONArray("results") ?: continue
                    for (i in 0 until results.length()) {
                        val item = results.optJSONObject(i) ?: continue
                        val rawUrl = item.optString("artworkUrl100").ifBlank { item.optString("artworkUrl512") }
                        if (rawUrl.isBlank()) continue
                        val hiRes = rawUrl.replace("100x100bb", "300x300bb").replace("100x100", "300x300")
                        val name = item.optString("trackName").ifBlank { item.optString("collectionName") }.ifBlank { q }
                        if (!found.containsKey(hiRes)) {
                            found[hiRes] = AvatarOption(hiRes, name, hiRes, category)
                        }
                        if (found.size >= 24) break
                    }
                } catch (_: Throwable) {
                } finally {
                    conn?.disconnect()
                }
                if (found.size >= 24) break
            }
            catalogCache[category] = found.values.toList()
            onReady()
        }
    }
}
