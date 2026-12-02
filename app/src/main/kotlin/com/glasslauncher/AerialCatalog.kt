package com.glasslauncher

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/** Apple TV Aerial feeds, merged with the original AutumnResources catalog and cached for offline use. */
object AerialCatalog {
    data class Background(val id: String, val title: String, val subtitle: String, val videoUrl: String?)

    private const val CACHE_KEY = "glass.aerial.catalog.v1"
    private const val LIVE_HTTPS = "https://sylvan.apple.com/Aerials/2x/entries.json"
    private const val LIVE_HTTP = "http://sylvan.apple.com/Aerials/2x/entries.json"
    private const val CLASSIC_HTTP = "http://a1.phobos.apple.com/us/r1000/000/Features/atv/AutumnResources/videos/entries.json"
    private val appleHosts = setOf("sylvan.apple.com", "a1.phobos.apple.com")
    private val ambient = Background("ambient_glass", "Liquid Glass Ambient", "Glass gradient · no video", null)

    @Volatile var ITEMS: List<Background> = listOf(
        Background("aerial_dubai", "Dubai", "Apple TV Aerial · offline fallback", "https://sylvan.apple.com/Aerials/2x/Videos/DB_D011_C009_2K_SDR_HEVC.mov"),
        Background("aerial_cali", "California Coast", "Apple TV Aerial · offline fallback", "https://sylvan.apple.com/Aerials/2x/Videos/A114_C001_0305OT_2K_SDR_AVC.mov"),
        Background("aerial_greenland", "Greenland", "Apple TV Aerial · offline fallback", "https://sylvan.apple.com/Aerials/2x/Videos/GL_G004_C010_2K_SDR_AVC.mov"),
        ambient,
    )
        private set

    /** Restores the last merged feed before the network refresh, so offline selections remain available. */
    fun restoreCached(prefs: SharedPreferences): Boolean {
        val cached = try { decode(prefs.getString(CACHE_KEY, null)) } catch (_: Throwable) { emptyList() }
        if (cached.isEmpty()) return false
        val restored = LinkedHashMap<String, Background>()
        cached.forEach { restored[it.id] = it }
        ITEMS.filter { it.id != ambient.id }.forEach { restored.putIfAbsent(it.id, it) }
        restored[ambient.id] = ambient
        ITEMS = restored.values.toList()
        return true
    }

    /**
     * Loads the modern feed over verified HTTPS first, uses its Apple-hosted HTTP mirror only when TLS fails, and
     * merges tvOS's classic H.264 AutumnResources feed. HTTP is limited to Apple's two feed/media hosts in the app's
     * network security configuration; arbitrary manifest URLs are never accepted.
     */
    fun refreshLatest(prefs: SharedPreferences, selectedId: () -> String?): Boolean {
        val modernJson = requestFeed(LIVE_HTTPS) ?: requestFeed(LIVE_HTTP)
        val classicJson = requestFeed(CLASSIC_HTTP)
        val modern = parseFeed(modernJson, "Apple TV Aerial")
        val classic = parseFeed(classicJson, "Classic Apple TV Aerial")
        if (modern.isEmpty() && classic.isEmpty()) return false

        val merged = LinkedHashMap<String, Background>()
        modern.forEach { merged[it.id] = it }
        classic.forEach { legacy ->
            val current = merged[legacy.id]
            if (current == null || (isAvc(legacy.videoUrl) && !isAvc(current.videoUrl))) merged[legacy.id] = legacy
        }
        ITEMS.firstOrNull { it.id == selectedId() }?.let { merged.putIfAbsent(it.id, it) }
        merged[ambient.id] = ambient
        val refreshed = merged.values.toList()
        try { prefs.edit().putString(CACHE_KEY, encode(refreshed)).apply() } catch (_: Throwable) {}
        ITEMS = refreshed
        return true
    }

    internal fun parseFeed(json: String?, sourceLabel: String): List<Background> {
        if (json.isNullOrBlank()) return emptyList()
        return try {
            val root = JSONTokener(json).nextValue()
            val entries = ArrayList<JSONObject>()
            when (root) {
                is JSONObject -> root.optJSONArray("assets")?.let { flatten(it, entries) }
                    ?: root.optJSONArray("entries")?.let { flatten(it, entries) }
                is JSONArray -> flatten(root, entries)
            }
            val out = LinkedHashMap<String, Background>()
            entries.forEachIndexed { index, item ->
                val id = item.optString("id").takeIf { it.isNotBlank() } ?: return@forEachIndexed
                val url = preferred1080Url(item) ?: return@forEachIndexed
                val name = item.optString("accessibilityLabel").takeIf { it.isNotBlank() }
                    ?: item.optString("name").takeIf { it.isNotBlank() }
                    ?: "Aerial ${index + 1}"
                val time = item.optString("timeOfDay").takeIf { it.isNotBlank() }
                val subtitle = buildString {
                    append(sourceLabel)
                    if (isAvc(url)) append(" · H.264")
                    if (time != null) append(" · ").append(time.replaceFirstChar { it.titlecase(Locale.ROOT) })
                }
                val stableId = "apple_aerial_${id.lowercase(Locale.ROOT)}"
                out[stableId] = Background(stableId, name, subtitle, url)
            }
            out.values.toList()
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun flatten(array: JSONArray, out: MutableList<JSONObject>) {
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val children = item.optJSONArray("assets")
            if (children == null) out.add(item) else flatten(children, out)
        }
    }

    private fun preferred1080Url(item: JSONObject): String? {
        val candidates = listOf("url-1080-H264", "url-1080-AVC", "url-1080-SDR", "url")
        for (key in candidates) {
            val candidate = item.optString(key).takeIf { it.isNotBlank() } ?: continue
            if (isAllowedAppleUrl(candidate) && (key != "url" || isAvc(candidate) || "a1.phobos.apple.com" in candidate)) return candidate
        }
        return null
    }

    internal fun isAllowedAppleUrl(value: String): Boolean = try {
        val url = URL(value)
        (url.protocol == "https" || url.protocol == "http") && url.host.lowercase(Locale.ROOT) in appleHosts
    } catch (_: Throwable) { false }

    private fun isAvc(url: String?): Boolean = url?.let {
        it.contains("AVC", ignoreCase = true) || it.contains("H264", ignoreCase = true) || "a1.phobos.apple.com" in it
    } == true

    private fun requestFeed(value: String): String? {
        if (!isAllowedAppleUrl(value)) return null
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(value).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 15_000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", "GlassLauncher/2.0 AndroidTV")
            }
            if (connection!!.responseCode !in 200..299) return null
            connection!!.inputStream.use { stream ->
                val bytes = stream.readBytes()
                if (bytes.size > 1_000_000) null else String(bytes, Charsets.UTF_8)
            }
        } catch (_: Throwable) {
            null
        } finally {
            connection?.disconnect()
        }
    }

    private fun decode(json: String?): List<Background> {
        if (json.isNullOrBlank()) return emptyList()
        val array = JSONArray(json)
        return List(array.length().coerceAtMost(500)) { array.getJSONObject(it) }.mapNotNull { item ->
            val id = item.optString("id").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val title = item.optString("title").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val rawUrl = item.optString("videoUrl").takeIf { it.isNotBlank() }
            val video = rawUrl?.takeIf { isAllowedAppleUrl(it) }
            if (video == null && id != ambient.id) null else Background(id, title, item.optString("subtitle"), video)
        }
    }

    private fun encode(items: List<Background>): String = JSONArray().apply {
        items.forEach { item -> put(JSONObject().put("id", item.id).put("title", item.title).put("subtitle", item.subtitle).put("videoUrl", item.videoUrl)) }
    }.toString()

    fun byId(id: String?): Background = ITEMS.firstOrNull { it.id == id } ?: ITEMS.firstOrNull { it.videoUrl != null } ?: ambient
}
