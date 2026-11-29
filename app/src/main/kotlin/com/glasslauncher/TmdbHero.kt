package com.glasslauncher

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Fetches trending movies/shows via TMDB (if key provided) or Apple's public Top Movies feed (no key needed). */
object TmdbHero {
    data class Slide(val title: String, val subtitle: String, val backdrop: Bitmap)

    fun fetchTrending(apiKey: String): Slide? {
        if (apiKey.isNotBlank()) {
            fetchFromTmdb(apiKey)?.let { return it }
        }
        return fetchFromAppleMovies()
    }

    private fun fetchFromTmdb(apiKey: String): Slide? {
        return try {
            val url = URL("https://api.themoviedb.org/3/trending/all/day?api_key=${apiKey.trim()}")
            val conn = (url.openConnection() as HttpURLConnection).apply { connectTimeout = 8000; readTimeout = 8000 }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val results = JSONObject(body).optJSONArray("results") ?: return null
            for (i in 0 until results.length()) {
                val item = results.getJSONObject(i)
                val path = item.optString("backdrop_path")
                if (path.isNullOrEmpty() || path == "null") continue
                val title = item.optString("title").ifEmpty { item.optString("name", "Featured") }
                val overview = item.optString("overview", "").take(96)
                val bmp = downloadBitmap("https://image.tmdb.org/t/p/w1280$path") ?: continue
                return Slide(title, overview, bmp)
            }
            null
        } catch (_: Throwable) {
            null
        }
    }

    private fun fetchFromAppleMovies(): Slide? {
        return try {
            val url = URL("https://rss.applemarketingtools.com/api/v2/us/movies/top-movies/10/explicit.json")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000; readTimeout = 8000
                setRequestProperty("User-Agent", "GlassLauncher/2.0")
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val results = JSONObject(body).getJSONObject("feed").optJSONArray("results") ?: return null
            for (i in 0 until results.length()) {
                val item = results.getJSONObject(i)
                val title = item.optString("name")
                val art = item.optString("artworkUrl100").replace("100x100", "1280x720")
                val genres = item.optJSONArray("genres")
                val genre = if (genres != null && genres.length() > 0) genres.getJSONObject(0).optString("name") else "Popular Movie"
                if (title.isEmpty() || art.isEmpty()) continue
                val bmp = downloadBitmap(art) ?: continue
                return Slide(title, "Popular on Apple TV · $genre", bmp)
            }
            null
        } catch (_: Throwable) {
            null
        }
    }

    private fun downloadBitmap(imageUrl: String): Bitmap? {
        return try {
            val imgConn = (URL(imageUrl).openConnection() as HttpURLConnection).apply { connectTimeout = 8000; readTimeout = 10000 }
            imgConn.inputStream.use { BitmapFactory.decodeStream(it) }
        } catch (_: Throwable) {
            null
        }
    }
}
