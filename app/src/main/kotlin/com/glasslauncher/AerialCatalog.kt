package com.glasslauncher

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Apple TV's live Aerial feed with an offline catalog cache and a small fallback list. */
object AerialCatalog {
    data class Background(val id: String, val title: String, val subtitle: String, val videoUrl: String?)

    private const val CACHE_KEY = "glass.aerial.catalog.v1"
    private val ambient = Background("ambient_glass", "Liquid Glass Ambient", "Glass gradient · no video", null)

    @Volatile var ITEMS: List<Background> = listOf(
        Background("aerial_dubai", "Dubai", "Apple TV Aerial · offline fallback", "https://sylvan.apple.com/Aerials/2x/Videos/DB_D011_C009_2K_SDR_HEVC.mov"),
        Background("aerial_cali", "California Coast", "Apple TV Aerial · offline fallback", "https://sylvan.apple.com/Aerials/2x/Videos/A114_C001_0305OT_2K_SDR_AVC.mov"),
        Background("aerial_greenland", "Greenland", "Apple TV Aerial · offline fallback", "https://sylvan.apple.com/Aerials/2x/Videos/GL_G004_C010_2K_SDR_AVC.mov"),
        ambient,
    )
        private set

    /** Restores the last manifest before the network refresh, so offline selections remain available. */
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

    /** Downloads Apple’s 1080p SDR streams and keeps a selected item when its stable ID leaves the feed. */
    fun refreshLatest(prefs: SharedPreferences, selectedId: () -> String?): Boolean {
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL("https://sylvan.apple.com/Aerials/2x/entries.json").openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 15_000
                setRequestProperty("User-Agent", "GlassLauncher/2.0 AndroidTV")
            }
            val body = connection!!.inputStream.bufferedReader().use { it.readText() }
            val assets = JSONObject(body).optJSONArray("assets") ?: return false
            val seen = HashSet<String>()
            val latest = LinkedHashMap<String, Background>()
            for (i in 0 until assets.length()) {
                val item = assets.optJSONObject(i) ?: continue
                val id = item.optString("id").takeIf { it.isNotBlank() } ?: continue
                val name = item.optString("accessibilityLabel").takeIf { it.isNotBlank() } ?: "Aerial ${i + 1}"
                val video = item.optString("url-1080-SDR").takeIf { it.startsWith("https://") } ?: continue
                if (!seen.add(id)) continue
                val stableId = "apple_aerial_$id"
                latest[stableId] = Background(stableId, name, "Apple TV Aerial · ${i + 1} of ${assets.length()}", video)
            }
            if (latest.isEmpty()) return false
            ITEMS.firstOrNull { it.id == selectedId() }?.let { latest.putIfAbsent(it.id, it) }
            latest[ambient.id] = ambient
            val refreshed = latest.values.toList()
            prefs.edit().putString(CACHE_KEY, encode(refreshed)).apply()
            ITEMS = refreshed
            true
        } catch (_: Throwable) {
            false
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
            val video = item.optString("videoUrl").takeIf { it.startsWith("https://") }
            if (video == null && id != ambient.id) null else Background(id, title, item.optString("subtitle"), video)
        }
    }

    private fun encode(items: List<Background>): String = JSONArray().apply {
        items.forEach { item -> put(JSONObject().put("id", item.id).put("title", item.title).put("subtitle", item.subtitle).put("videoUrl", item.videoUrl)) }
    }.toString()

    fun byId(id: String?): Background = ITEMS.firstOrNull { it.id == id } ?: ITEMS.firstOrNull { it.videoUrl != null } ?: ambient
}
