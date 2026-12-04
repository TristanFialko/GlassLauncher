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
    data class Background(
        val id: String,
        val title: String,
        val subtitle: String,
        val videoUrl: String?,
        val category: String = classifyCategory(title, id),
        val themeColors: IntArray? = null,
    )

    val CATEGORIES = arrayOf("Cityscape", "Earth", "Landscape", "Underwater", "Space", "PlayStation Themes")

    val PLAYSTATION_THEMES: List<Background> = listOf(
        Background("ps_classic", "PlayStation 1 Classic", "PlayStation Theme · 1994 Retro", null, "PlayStation Themes", intArrayOf(0xFF1A2236.toInt(), 0xFF3A4C6E.toInt(), 0xFF8B99AD.toInt())),
        Background("ps2_towers", "PlayStation 2 Towers", "PlayStation Theme · Midnight Cobalt", null, "PlayStation Themes", intArrayOf(0xFF04091A.toInt(), 0xFF0A2463.toInt(), 0xFF1E88E5.toInt())),
        Background("ps3_xmb", "PlayStation 3 XMB Wave", "PlayStation Theme · Silk Ribbon", null, "PlayStation Themes", intArrayOf(0xFF0D0B1E.toInt(), 0xFF281D59.toInt(), 0xFF5A3EC8.toInt())),
        Background("ps4_flow", "PlayStation 4 Flow", "PlayStation Theme · Ocean Wave", null, "PlayStation Themes", intArrayOf(0xFF001433.toInt(), 0xFF003D99.toInt(), 0xFF0072CE.toInt())),
        Background("ps5_dualsense", "PlayStation 5 DualSense", "PlayStation Theme · Starlight Gold", null, "PlayStation Themes", intArrayOf(0xFF0A0D18.toInt(), 0xFF1C2340.toInt(), 0xFFD99B38.toInt())),
        Background("ps_30th", "PlayStation 30th Anniversary", "PlayStation Theme · Heritage Prism", null, "PlayStation Themes", intArrayOf(0xFF232730.toInt(), 0xFF3E4656.toInt(), 0xFF006FCD.toInt())),
    )

    fun classifyCategory(title: String, id: String = ""): String {
        if (id.startsWith("ps_")) return "PlayStation Themes"
        val s = "$title $id".lowercase(Locale.ROOT)
        return when {
            listOf("space", "earth", "orbit", "iss", "africa", "aurora", "night earth", "caribbean", "korea", "iran", "italy", "sahara", "nile", "atlantic").any { it in s } ->
                if ("space" in s || "iss" in s || "orbit" in s) "Space" else "Earth"
            listOf("underwater", "jellyfish", "kelp", "dolphin", "whale", "coral", "sea", "ocean", "seal", "shark", "barracuda", "cownose", "reef", "palau", "tahiti", "red sea").any { it in s } ->
                "Underwater"
            listOf("city", "dubai", "new york", "london", "los angeles", "san francisco", "hong kong", "shanghai", "tokyo", "paris", "seoul", "manhattan", "downtown", "bridge", "harbor", "harbour", "marin", "hollywood", "vegas").any { it in s } ->
                "Cityscape"
            else -> "Landscape"
        }
    }

    fun byCategory(category: String): List<Background> {
        if (category == "PlayStation Themes") return PLAYSTATION_THEMES
        val list = ITEMS.filter { it.category == category && !it.id.startsWith("ps_") && it.id != ambient.id }
        return if (list.isEmpty()) ITEMS.filter { it.videoUrl != null } else list
    }

    private const val CACHE_KEY = "glass.aerial.catalog.v1"
    // SourceList.swift in JohnCoates/Aerial: current collection and the latest full Apple TV catalog in that repo.
    private const val TVOS26 = "https://sylvan.apple.com/itunes-assets/Aerials126/v4/82/2e/34/822e344c-f5d2-878c-3d56-508d5b09ed61/resources-26-0-1.tar"
    private const val TVOS15 = "https://sylvan.apple.com/itunes-assets/Aerials126/v4/82/2e/34/822e344c-f5d2-878c-3d56-508d5b09ed61/resources-15-0-2.tar"
    private const val TVOS14 = "https://sylvan.apple.com/itunes-assets/Aerials126/v4/82/2e/34/822e344c-f5d2-878c-3d56-508d5b09ed61/resources-14-0-10.tar"
    private const val TVOS16 = "https://sylvan.apple.com/Aerials/resources-16.tar"
    private const val TVOS13 = "https://sylvan.apple.com/Aerials/resources-13.tar"
    private const val TVOS12 = "https://sylvan.apple.com/Aerials/resources.tar"
    private const val TVOS11 = "https://sylvan.apple.com/Aerials/2x/entries.json"
    private const val CLASSIC_HTTP = "http://a1.phobos.apple.com/us/r1000/000/Features/atv/AutumnResources/videos/entries.json"
    private val appleHosts = setOf("sylvan.apple.com", "a1.phobos.apple.com")
    private const val MAX_MANIFEST_BYTES = 32 * 1024 * 1024
    private val ambient = Background("ambient_glass", "Liquid Glass Ambient", "Glass gradient · no video", null)

    @Volatile var ITEMS: List<Background> = listOf(
        // Start with an Apple-hosted H.264 stream: many Android TV devices do not decode HEVC MOVs in MediaPlayer.
        Background("aerial_cali", "California Coast", "Apple TV Aerial · H.264", "https://sylvan.apple.com/Aerials/2x/Videos/A114_C001_0305OT_2K_SDR_AVC.mov"),
        Background("aerial_dubai", "Dubai", "Apple TV Aerial · HEVC", "https://sylvan.apple.com/Aerials/2x/Videos/DB_D011_C009_2K_SDR_HEVC.mov"),
        Background("aerial_greenland", "Greenland", "Apple TV Aerial · H.264", "https://sylvan.apple.com/Aerials/2x/Videos/GL_G004_C010_2K_SDR_AVC.mov"),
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
     * Loads every verified Apple source in JohnCoates/Aerial's SourceList, newest first, then merges the
     * legacy Apple H.264 catalogs. tvOS 27 has no published manifest in that verified source list yet.
     */
    fun refreshLatest(prefs: SharedPreferences, selectedId: () -> String?): Boolean {
        val merged = LinkedHashMap<String, Background>()
        val catalogs = listOf(
            TVOS26 to "Apple TV Aerial · tvOS 26",
            TVOS16 to "Apple TV Aerial · tvOS 16",
            TVOS15 to "Apple TV Aerial · tvOS 15",
            TVOS14 to "Apple TV Aerial · tvOS 14",
            TVOS13 to "Apple TV Aerial · tvOS 13",
            TVOS12 to "Apple TV Aerial · tvOS 12",
            TVOS11 to "Apple TV Aerial · tvOS 11",
            CLASSIC_HTTP to "Apple TV Aerial · H.264 archive",
        )
        var loadedAny = false
        for ((url, label) in catalogs) {
            val json = requestManifest(url) ?: continue
            val entries = parseFeed(json, label)
            if (entries.isEmpty()) continue
            loadedAny = true
            entries.forEach { candidate ->
                val current = merged[candidate.id]
                // Prefer an actual 1080p H.264 stream over HEVC for Android TV decoder coverage.
                if (current == null || (isAvc(candidate.videoUrl) && !isAvc(current.videoUrl))) merged[candidate.id] = candidate
            }
        }
        if (!loadedAny) return false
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

    private fun requestManifest(value: String): String? {
        if (!isAllowedAppleUrl(value)) return null
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(value).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 15_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "GlassLauncher/2.0 AndroidTV")
            }
            if (connection!!.responseCode !in 200..299) return null
            connection!!.inputStream.use { stream ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(32 * 1024)
                var total = 0
                while (true) {
                    val count = stream.read(buffer)
                    if (count < 0) break
                    total += count
                    if (total > MAX_MANIFEST_BYTES) return null
                    out.write(buffer, 0, count)
                }
                val bytes = out.toByteArray()
                if (value.endsWith(".tar", ignoreCase = true)) extractTarEntry(bytes, "entries.json")?.let { String(it, Charsets.UTF_8) }
                else String(bytes, Charsets.UTF_8)
            }
        } catch (_: Throwable) {
            null
        } finally {
            connection?.disconnect()
        }
    }

    /** Extracts one regular file from an Apple ustar manifest without unpacking unrelated assets. */
    internal fun extractTarEntry(archive: ByteArray, wantedName: String): ByteArray? {
        var offset = 0
        while (offset + 512 <= archive.size) {
            val header = archive.copyOfRange(offset, offset + 512)
            if (header.all { it == 0.toByte() }) return null
            val name = readTarString(header, 0, 100)
            val prefix = readTarString(header, 345, 155)
            val fullName = if (prefix.isEmpty()) name else "$prefix/$name"
            val type = header[156].toInt().toChar()
            val sizeText = readTarString(header, 124, 12).trim()
            val size = sizeText.toLongOrNull(8)?.coerceAtMost(MAX_MANIFEST_BYTES.toLong())?.toInt() ?: return null
            val contentStart = offset + 512
            if ((type == '\u0000' || type == '0') && (fullName == wantedName || fullName.endsWith("/$wantedName"))) {
                if (size > MAX_MANIFEST_BYTES || contentStart + size > archive.size) return null
                return archive.copyOfRange(contentStart, contentStart + size)
            }
            val blocks = (size + 511) / 512
            offset = contentStart + blocks * 512
        }
        return null
    }

    private fun readTarString(bytes: ByteArray, offset: Int, length: Int): String {
        var end = offset
        val limit = minOf(bytes.size, offset + length)
        while (end < limit && bytes[end] != 0.toByte()) end++
        return String(bytes, offset, end - offset, Charsets.UTF_8)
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

    fun byId(id: String?): Background =
        PLAYSTATION_THEMES.firstOrNull { it.id == id }
            ?: ITEMS.firstOrNull { it.id == id }
            ?: ITEMS.firstOrNull { it.videoUrl != null }
            ?: ambient

    /** Prefer a known Android-friendly Apple H.264 aerial when the selected stream fails. */
    fun compatibleFallback(excluding: Set<String>): String? = ITEMS.firstOrNull { item ->
        val url = item.videoUrl ?: return@firstOrNull false
        url !in excluding && (url.contains("AVC", true) || url.contains("H264", true) || "a1.phobos.apple.com" in url)
    }?.videoUrl ?: ITEMS.firstOrNull { it.videoUrl != null && it.videoUrl !in excluding }?.videoUrl
}
