package com.glasslauncher

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

/**
 * Apple TV-style widescreen movie & series Top Shelf hero engine, ported directly from
 * AbhishekKaisar/glassos-tv (HeroRepo.kt + Tmdb.kt):
 * 1. Fetches real 1920x1080 widescreen text-free hero backdrops + official transparent PNG title logos
 *    from Apple TV's watchNow epicStage canvas (no API key required).
 * 2. When a TMDB key is configured, fetches text-free 1920px backdrops + English PNG title logos from TMDB.
 * 3. Falls back to iTunes Top Movies RSS if offline/blocked.
 */
internal object TmdbHero {
    data class Slide(
        val title: String,
        val subtitle: String,
        val poster: Bitmap,
        val backdrop: Bitmap,
        val trailerUrl: String?,
        val logo: Bitmap? = null,
    )

    private const val ITUNES_TOP_MOVIES = "https://itunes.apple.com/us/rss/topmovies/limit=10/json"
    private const val DEFAULT_UTSK = "6e3013c6d6fae3c2::::::235656c069bb0efb"
    private const val MAX_TITLES = 22

    fun fetchTrending(apiKey: String): List<Slide> {
        val out = mutableListOf<Slide>()
        val titles = HashSet<String>()
        // 1. TMDB widescreen text-free backdrops + PNG logos if user configured a TMDB key
        if (apiKey.isNotBlank()) {
            for (s in fetchTmdb(apiKey)) {
                if (out.size >= MAX_TITLES) { recycleSlide(s); continue }
                if (titles.add(s.title.normalizedTitle())) out.add(s) else recycleSlide(s)
            }
        }
        // 2. Apple TV+ official 1920x1080 widescreen epicStage backdrops + transparent PNG title logos (glassos-tv HeroRepo)
        if (out.size < MAX_TITLES) {
            for (s in fetchAppleEpicStage()) {
                if (out.size >= MAX_TITLES) { recycleSlide(s); continue }
                if (titles.add(s.title.normalizedTitle())) out.add(s) else recycleSlide(s)
            }
        }
        // 3. Fallback to iTunes Top Movies RSS if both above returned empty
        if (out.isEmpty()) {
            out.addAll(fetchAppleMovies().take(MAX_TITLES))
        }
        return out
    }

    private fun recycleSlide(s: Slide) {
        try {
            if (!s.poster.isRecycled) s.poster.recycle()
            if (s.backdrop !== s.poster && !s.backdrop.isRecycled) s.backdrop.recycle()
            s.logo?.takeIf { !it.isRecycled }?.recycle()
        } catch (_: Throwable) {}
    }

    /** Direct Kotlin port of AbhishekKaisar/glassos-tv HeroRepo.appleItems() + parse(). */
    private fun fetchAppleEpicStage(): List<Slide> {
        var utsk = DEFAULT_UTSK
        var json: String? = null
        for (attempt in 0..1) {
            val url = "https://uts-api.itunes.apple.com/uts/v3/canvases/Roots/watchNow?caller=web&locale=en-US&pfm=web&sf=143441&v=100&utsk=$utsk"
            val body = request(url)
            if (body != null && body.contains("shelves")) { json = body; break }
            if (attempt == 0) {
                val fresh = pageUtsk() ?: break
                if (fresh == utsk) break
                utsk = fresh
            }
        }
        val text = json ?: return emptyList()
        return try {
            val shelves = JSONObject(text).getJSONObject("data").getJSONObject("canvas").getJSONArray("shelves")
            val slides = ArrayList<Slide>()
            val seenIds = HashSet<String>()
            // Pull across epicStage first, then recent movies/series shelves so we rotate through 20+ recent titles!
            for (pass in 0..1) {
                for (s in 0 until shelves.length()) {
                    if (slides.size >= MAX_TITLES) break
                    val shelf = shelves.getJSONObject(s)
                    val isEpic = shelf.optString("displayType").startsWith("epicStage")
                    if ((pass == 0 && !isEpic) || (pass == 1 && isEpic)) continue
                    val arr = shelf.optJSONArray("items") ?: continue
                    for (i in 0 until arr.length()) {
                        if (slides.size >= MAX_TITLES) break
                        val o = arr.getJSONObject(i)
                        val type = o.optString("type")
                        if (type != "Show" && type != "Movie") continue
                        val itemId = o.optString("id")
                        if (itemId.isEmpty() || !seenIds.add(itemId)) continue
                        val imgs = o.optJSONObject("images") ?: continue
                        val bg = imgs.optJSONObject("shelfImageBackground") ?: imgs.optJSONObject("coverArt16X9") ?: continue
                        val artUrl = fillTemplate(bg.optString("url"), 1920, 1080, "sr", "jpg")
                        if (!artUrl.startsWith("https://")) continue
                        val bgBytes = requestBytes(artUrl, 16 * 1024 * 1024) ?: continue
                        val decoded = BitmapFactory.decodeByteArray(bgBytes, 0, bgBytes.size) ?: continue
                        val wide = NativeArt.cover(decoded, 1280, 720)
                        val backdrop = wide.copy(Bitmap.Config.RGB_565, false)
                        wide.recycle()
                        if (decoded !== backdrop) decoded.recycle()

                        val logoUrl = imgs.optJSONObject("contentLogo")?.let { l ->
                            val lw = l.optInt("width", 0); val lh = l.optInt("height", 0)
                            if (lw <= 0 || lh <= 0) null else {
                                val w = 720
                                fillTemplate(l.optString("url"), w, (w.toLong() * lh / lw).toInt().coerceAtLeast(1), "", "png")
                            }
                        }
                        val logoBmp = logoUrl?.let { u ->
                            requestBytes(u, 6 * 1024 * 1024)?.let { b -> BitmapFactory.decodeByteArray(b, 0, b.size) }
                        }?.let { scaleLogo(it, 480, 152) }

                        val title = o.optString("title").trim()
                        val subtitle = o.optString("explainabilityLine").takeIf { it.isNotBlank() && it != "null" }
                            ?: if (type == "Movie") "Recent Release · Film" else "Trending · Series"
                        slides.add(Slide(title, subtitle, backdrop, backdrop, null, logoBmp))
                    }
                }
            }
            slides
        } catch (_: Throwable) { emptyList() }
    }

    private fun fillTemplate(template: String, w: Int, h: Int, c: String, f: String) =
        template.replace("{w}", w.toString()).replace("{h}", h.toString()).replace("{c}", c).replace("{f}", f)

    private fun pageUtsk(): String? {
        val html = request("https://tv.apple.com/us") ?: return null
        return Regex("""utsk=([A-Za-z0-9:_-]+)""").find(html)?.groupValues?.get(1)
    }

    private fun scaleLogo(src: Bitmap, maxW: Int, maxH: Int): Bitmap {
        val s = minOf(maxW.toFloat() / src.width.coerceAtLeast(1), maxH.toFloat() / src.height.coerceAtLeast(1), 1f)
        if (s >= 0.99f) return src
        val dst = Bitmap.createScaledBitmap(src, (src.width * s).toInt().coerceAtLeast(1), (src.height * s).toInt().coerceAtLeast(1), true)
        if (dst !== src) src.recycle()
        return dst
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
                Slide(movie.title, movie.subtitle, poster, backdrop, movie.trailerUrl, null)
            } catch (_: Throwable) { null }
        }
    }

    /** Ported from AbhishekKaisar/glassos-tv Tmdb.kt: text-free 1920px backdrops + English PNG title logos. */
    private fun fetchTmdb(apiKey: String): List<Slide> {
        val encoded = URLEncoder.encode(apiKey, "UTF-8")
        val json = request("https://api.themoviedb.org/3/trending/all/week?api_key=$encoded") ?: return emptyList()
        return try {
            val arr = JSONObject(json).optJSONArray("results") ?: return emptyList()
            buildList {
                for (i in 0 until arr.length().coerceAtMost(MAX_TITLES)) {
                    val item = arr.optJSONObject(i) ?: continue
                    val type = item.optString("media_type")
                    if (type != "tv" && type != "movie") continue
                    val id = item.optLong("id")
                    val title = item.optString(if (type == "tv") "name" else "title")
                    var backdropPath = item.optString("backdrop_path").takeIf { it.startsWith("/") } ?: continue
                    var logoPath: String? = null
                    request("https://api.themoviedb.org/3/$type/$id/images?include_image_language=en,null&api_key=$encoded")?.let { imgJson ->
                        val o = JSONObject(imgJson)
                        o.optJSONArray("backdrops")?.let { bds ->
                            for (k in 0 until bds.length()) {
                                val b = bds.getJSONObject(k)
                                if (b.isNull("iso_639_1") && b.optInt("width") >= 1920) {
                                    backdropPath = b.optString("file_path"); break
                                }
                            }
                        }
                        o.optJSONArray("logos")?.let { lgs ->
                            for (k in 0 until lgs.length()) {
                                val l = lgs.getJSONObject(k)
                                val p = l.optString("file_path")
                                if (l.optString("iso_639_1") == "en" && p.endsWith(".png")) {
                                    logoPath = p; break
                                }
                            }
                        }
                    }
                    val wideBytes = requestBytes("https://image.tmdb.org/t/p/w1280$backdropPath", 16 * 1024 * 1024) ?: continue
                    val wide = BitmapFactory.decodeByteArray(wideBytes, 0, wideBytes.size) ?: continue
                    val frame = NativeArt.cover(wide, 1280, 720)
                    val backdrop = frame.copy(Bitmap.Config.RGB_565, false)
                    frame.recycle(); wide.recycle()
                    val logoBmp = logoPath?.let { lp ->
                        requestBytes("https://image.tmdb.org/t/p/w500$lp", 6 * 1024 * 1024)?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
                    }?.let { scaleLogo(it, 480, 152) }
                    val sub = if (type == "tv") "TV Show · Trending" else "Film · Trending"
                    add(Slide(title, sub, backdrop, backdrop, null, logoBmp))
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
                setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/124 Safari/537.36")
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
