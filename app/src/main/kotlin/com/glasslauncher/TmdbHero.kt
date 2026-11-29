package com.glasslauncher

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Fetches trending TMDB backdrops when a TMDB API key is configured. */
object TmdbHero {
    data class Slide(val title: String, val subtitle: String, val backdrop: Bitmap)

    fun fetchTrending(apiKey: String): Slide? {
        if (apiKey.isBlank()) return null
        return try {
            val url = URL("https://api.themoviedb.org/3/trending/all/day?api_key=${apiKey.trim()}")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000
                readTimeout = 8000
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val results = JSONObject(body).optJSONArray("results") ?: return null
            for (i in 0 until results.length()) {
                val item = results.getJSONObject(i)
                val path = item.optString("backdrop_path")
                if (path.isNullOrEmpty() || path == "null") continue
                val title = item.optString("title").ifEmpty { item.optString("name", "Featured") }
                val overview = item.optString("overview", "").take(92)
                val imgConn = (URL("https://image.tmdb.org/t/p/w1280$path").openConnection() as HttpURLConnection).apply {
                    connectTimeout = 8000
                    readTimeout = 10000
                }
                val bmp = imgConn.inputStream.use { BitmapFactory.decodeStream(it) } ?: continue
                return Slide(title, overview, bmp)
            }
            null
        } catch (_: Throwable) {
            null
        }
    }
}
