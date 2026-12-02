package com.glasslauncher

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Apple TV's live Aerial feed with a small offline catalog fallback. */
object AerialCatalog {
    data class Background(val id: String, val title: String, val subtitle: String, val videoUrl: String?)

    @Volatile var ITEMS: List<Background> = listOf(
        Background("aerial_dubai", "Dubai", "Apple TV Aerial · offline fallback", "https://sylvan.apple.com/Aerials/2x/Videos/DB_D011_C009_2K_SDR_HEVC.mov"),
        Background("aerial_cali", "California Coast", "Apple TV Aerial · offline fallback", "https://sylvan.apple.com/Aerials/2x/Videos/A114_C001_0305OT_2K_SDR_AVC.mov"),
        Background("aerial_greenland", "Greenland", "Apple TV Aerial · offline fallback", "https://sylvan.apple.com/Aerials/2x/Videos/GL_G004_C010_2K_SDR_AVC.mov"),
        Background("ambient_glass", "Liquid Glass Ambient", "Glass gradient · no video", null),
    )
        private set

    /** Downloads the current Apple Aerial manifest; selected videos stay 1080p SDR for Android TV compatibility. */
    fun refreshLatest(): Boolean = try {
        val connection = (URL("https://sylvan.apple.com/Aerials/2x/entries.json").openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 15_000
            setRequestProperty("User-Agent", "GlassLauncher/2.0 AndroidTV")
        }
        val body = connection.inputStream.bufferedReader().use { it.readText() }
        connection.disconnect()
        val assets = JSONObject(body).optJSONArray("assets") ?: return false
        val seen = HashSet<String>()
        val latest = ArrayList<Background>(assets.length() + 1)
        for (i in 0 until assets.length()) {
            val item = assets.optJSONObject(i) ?: continue
            val id = item.optString("id").takeIf { it.isNotBlank() } ?: continue
            val name = item.optString("accessibilityLabel").takeIf { it.isNotBlank() } ?: "Aerial ${i + 1}"
            val video = item.optString("url-1080-SDR").takeIf { it.startsWith("https://") }
                ?: item.optString("url-4K-SDR").takeIf { it.startsWith("https://") }
                ?: continue
            if (!seen.add(id)) continue
            latest.add(Background("apple_aerial_$id", name, "Current Apple TV Aerial · ${i + 1} of ${assets.length()}", video))
        }
        if (latest.isEmpty()) false else {
            latest.add(Background("ambient_glass", "Liquid Glass Ambient", "Glass gradient · no video", null))
            ITEMS = latest
            true
        }
    } catch (_: Throwable) {
        false
    }

    fun byId(id: String?): Background = ITEMS.firstOrNull { it.id == id } ?: ITEMS.first()
}
