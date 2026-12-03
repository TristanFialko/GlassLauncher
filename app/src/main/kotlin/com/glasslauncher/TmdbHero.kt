package com.glasslauncher

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

/** Apple TV-style featured movies with a crisp 16:9 full-screen artwork frame. */
internal object TmdbHero {
    data class Slide(
        val title: String,
        val subtitle: String,
        val poster: Bitmap,
        val backdrop: Bitmap,
        val trailerUrl: String?,
    )

    private const val ITUNES_TOP_MOVIES = "https://itunes.apple.com/us/rss/topmovies/limit=10/json"

    /** The Apple feed is available without a TMDB key and includes enclosure URLs for muted trailer previews. */
    fun fetchTrending(apiKey: String): List<Slide> {
        val apple = fetchAppleMovies()
        if (apple.size >= 5 || apiKey.isBlank()) return apple.take(10)
        val combined = apple.toMutableList()
        val titles = apple.mapTo(HashSet()) { it.title.normalizedTitle() }
        for (candidate in fetchTmdb(apiKey)) {
            if (combined.size >= 10) { candidate.poster.recycle(); candidate.backdrop.recycle(); continue }
            if (!titles.add(candidate.title.normalizedTitle())) { candidate.poster.recycle(); candidate.backdrop.recycle(); continue }
            combined.add(candidate)
        }
        return combined
    }

    internal data class Movie(val title: String, val subtitle: String, val artworkUrl: String, val trailerUrl: String?)

    internal fun parseAppleFeed(json: String): List<Movie> {
        return try {
            val feed = JSONObject(json).optJSONObject("feed") ?: return emptyList()
            val entries = feed.optJSONArray("entry") ?: return emptyList()
            buildList {
                for (i in 0 until entries.length()) {
                    val entry = entries.optJSONObject(i) ?: continue
                    val title = entry.optJSONObject("im:name")?.optString("label").orEmpty().trim()
                    if (title.isEmpty()) continue
                    val images = entry.optJSONArray("im:image") ?: JSONArray()
                    val artwork = (0 until images.length()).mapNotNull { images.optJSONObject(it)?.optString("label") }
                        .lastOrNull { it.isNotBlank() }?.let(::largeArtworkUrl) ?: continue
                    val artist = entry.optJSONObject("im:artist")?.optString("label").orEmpty()
                    val category = entry.optJSONObject("category")?.optJSONObject("attributes")?.optString("label").orEmpty()
                    val subtitle = listOf(category, artist).filter { it.isNotBlank() }.distinct().joinToString(" · ")
                    val trailer = enclosure(entry.optJSONArray("link"))
                    add(Movie(title, subtitle, artwork, trailer))
                }
            }.take(10)
        } catch (_: Throwable) { emptyList() }
    }

    private fun enclosure(links: JSONArray?): String? {
        if (links == null) return null
        for (i in 0 until links.length()) {
            val attrs = links.optJSONObject(i)?.optJSONObject("attributes") ?: continue
            if (attrs.optString("rel") != "enclosure") continue
            if (!attrs.optString("type").equals("video/x-m4v", ignoreCase = true)) continue
            val href = attrs.optString("href").takeIf { it.isNotBlank() } ?: continue
            if (try {
                    val url = URL(href)
                    url.protocol == "https" && (url.host == "apple.com" || url.host.endsWith(".apple.com"))
                } catch (_: Throwable) { false }) return href
        }
        return null
    }

    private fun largeArtworkUrl(url: String): String = url
        .replace(Regex("""/\d+x\d+bb(?=\.[A-Za-z]+(?:\?|$))"""), "/600x900bb")
        .replace("100x100bb", "600x900bb")

    private fun String.normalizedTitle(): String = lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }

    private fun fetchAppleMovies(): List<Slide> {
        val json = request(ITUNES_TOP_MOVIES) ?: return emptyList()
        return parseAppleFeed(json).mapNotNull { movie ->
            try {
                val bytes = requestBytes(movie.artworkUrl, 12 * 1024 * 1024) ?: return@mapNotNull null
                val poster = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@mapNotNull null
                if (poster.width < 120 || poster.height < 180) { poster.recycle(); return@mapNotNull null }
                val wide = NativeArt.cover(poster, 1280, 720)
                val backdrop = wide.copy(Bitmap.Config.RGB_565, false)
                wide.recycle()
                Slide(movie.title, movie.subtitle, poster, backdrop, movie.trailerUrl)
            } catch (_: Throwable) { null }
        }
    }

    private fun fetchTmdb(apiKey: String): List<Slide> {
        val encoded = URLEncoder.encode(apiKey, "UTF-8")
        val json = request("https://api.themoviedb.org/3/trending/movie/week?api_key=$encoded") ?: return emptyList()
        return try {
            val arr = JSONObject(json).optJSONArray("results") ?: return emptyList()
            buildList {
                for (i in 0 until arr.length().coerceAtMost(10)) {
                    val item = arr.optJSONObject(i) ?: continue
                    val title = item.optString("title").ifBlank { item.optString("name") }
                    val posterPath = item.optString("poster_path").takeIf { it.isNotBlank() } ?: continue
                    val posterBytes = requestBytes("https://image.tmdb.org/t/p/w500$posterPath", 12 * 1024 * 1024) ?: continue
                    val poster = BitmapFactory.decodeByteArray(posterBytes, 0, posterBytes.size) ?: continue
                    val backdropPath = item.optString("backdrop_path").takeIf { it.isNotBlank() }
                    val wide = backdropPath?.let { path ->
                        requestBytes("https://image.tmdb.org/t/p/w1280$path", 16 * 1024 * 1024)?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
                    } ?: NativeArt.cover(poster, 1280, 720)
                    val frame = NativeArt.cover(wide, 1280, 720)
                    val backdrop = frame.copy(Bitmap.Config.RGB_565, false)
                    frame.recycle()
                    if (wide !== poster) wide.recycle()
                    add(Slide(title, item.optString("overview").take(120), poster, backdrop, null))
                }
            }
        } catch (_: Throwable) { emptyList() }
    }

    private fun request(url: String): String? = requestBytes(url, 4 * 1024 * 1024)?.toString(Charsets.UTF_8)

    private fun requestBytes(url: String, max: Int): ByteArray? {
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 8_000; readTimeout = 12_000; instanceFollowRedirects = true
                setRequestProperty("User-Agent", "GlassLauncher/2.0 AndroidTV")
            }
            if (connection.responseCode !in 200..299) return null
            connection.inputStream.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(16 * 1024)
                var total = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    if (total > max) return null
                    out.write(buffer, 0, count)
                }
                out.toByteArray()
            }
        } catch (_: Throwable) { null } finally { connection?.disconnect() }
    }
}
