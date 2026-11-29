package com.glasslauncher

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Fetches live trending/top movies from TMDB (if key set) or Apple's verified iTunes Top Movies RSS feed. */
object TmdbHero {
    data class Slide(val title: String, val subtitle: String, val backdrop: Bitmap)

    fun fetchTrending(apiKey: String): Slide? {
        if (apiKey.isNotBlank()) {
            fetchFromTmdb(apiKey)?.let { return it }
        }
        return fetchFromItunesTopMovies()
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

    private fun fetchFromItunesTopMovies(): Slide? {
        return try {
            val url = URL("https://itunes.apple.com/us/rss/topmovies/limit=10/json")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000; readTimeout = 8000
                setRequestProperty("User-Agent", "GlassLauncher/2.0")
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val entries = JSONObject(body).getJSONObject("feed").optJSONArray("entry") ?: return null
            for (i in 0 until entries.length()) {
                val item = entries.getJSONObject(i)
                val title = item.optJSONObject("im:name")?.optString("label") ?: continue
                val genre = item.optJSONObject("category")?.optJSONObject("attributes")?.optString("label") ?: "Top Movie"
                val imgs = item.optJSONArray("im:image") ?: continue
                val rawUrl = imgs.getJSONObject(imgs.length() - 1).optString("label")
                val hiRes = rawUrl.replace(Regex("\\d+x\\d+bb"), "1280x720bb")
                val bmp = downloadBitmap(hiRes) ?: continue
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
