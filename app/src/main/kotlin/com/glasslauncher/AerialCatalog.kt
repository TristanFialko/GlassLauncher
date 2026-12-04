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

    val CATEGORIES = arrayOf("Cityscape", "Earth", "Landscape", "Underwater", "PlayStation Themes", "Xbox Themes", "Sci-Fi & Neon")

    private const val PSX_WAVE_BLUE =
        "https://raw.githubusercontent.com/pajarorrojo/es-theme-PlayStation-X/master/_theme_options/colorsets/blue/background-movie.mp4"
    private const val PSX_WAVE_BLACK =
        "https://raw.githubusercontent.com/pajarorrojo/es-theme-PlayStation-X/master/_theme_options/colorsets/black/background-movie.mp4"
    private const val PS3_XMB_CLASSIC =
        "https://raw.githubusercontent.com/AetherVoidDev/PS3-XMB-Clone/main/background.mp4"
    private const val XBOX_BASE =
        "https://raw.githubusercontent.com/JandersonJS/DynamicBox/main/main/video/"

    val PLAYSTATION_THEMES: List<Background> = listOf(
        Background("ps5_default_gold", "PS5 Default Glow", "PlayStation 5 · Golden Wave", PSX_WAVE_BLACK, "PlayStation Themes", intArrayOf(0xFF141118.toInt(), 0xFF3A2E1E.toInt(), 0xFFB8924A.toInt())),
        Background("ps5_cosmic_blue", "PS5 Cosmic Blue", "PlayStation 5 · Deep Sapphire Wave", PSX_WAVE_BLUE, "PlayStation Themes", intArrayOf(0xFF040D26.toInt(), 0xFF0B2B6E.toInt(), 0xFF2E7CFF.toInt())),
        Background("ps5_midnight_black", "PS5 Midnight Black", "PlayStation 5 · Obsidian Silk", PSX_WAVE_BLACK, "PlayStation Themes", intArrayOf(0xFF06070B.toInt(), 0xFF141824.toInt(), 0xFF2D3548.toInt())),
        Background("ps5_nova_pink", "PS5 Nova Pink", "PlayStation 5 · Magenta Ribbon", PSX_WAVE_BLACK, "PlayStation Themes", intArrayOf(0xFF22081B.toInt(), 0xFF6B164E.toInt(), 0xFFD93B94.toInt())),
        Background("ps5_galactic_purple", "PS5 Galactic Purple", "PlayStation 5 · Nebula Wave", PSX_WAVE_BLUE, "PlayStation Themes", intArrayOf(0xFF140A29.toInt(), 0xFF3E1F7A.toInt(), 0xFF8C52FF.toInt())),
        Background("ps5_cobalt_teal", "PS5 Sterling Teal", "PlayStation 5 · Arctic Ribbon", PSX_WAVE_BLUE, "PlayStation Themes", intArrayOf(0xFF041D26.toInt(), 0xFF0B5A6E.toInt(), 0xFF2ED4E8.toInt())),
        Background("ps4_flow_blue", "PS4 Flow Blue", "PlayStation 4 · Default Animated Wave", PSX_WAVE_BLUE, "PlayStation Themes", intArrayOf(0xFF00205B.toInt(), 0xFF0057B8.toInt(), 0xFF2FA4FF.toInt())),
        Background("ps4_flow_crimson", "PS4 Flow Crimson", "PlayStation 4 · Red Flow Wave", PSX_WAVE_BLACK, "PlayStation Themes", intArrayOf(0xFF24060A.toInt(), 0xFF70101D.toInt(), 0xFFC92A3E.toInt())),
        Background("ps4_flow_emerald", "PS4 Flow Emerald", "PlayStation 4 · Dual Emerald Wave", PSX_WAVE_BLUE, "PlayStation Themes", intArrayOf(0xFF051F1B.toInt(), 0xFF0E5E50.toInt(), 0xFF29B39B.toInt())),
        Background("ps4_flow_gold", "PS4 Flow Gold", "PlayStation 4 · Warm Amber Wave", PSX_WAVE_BLACK, "PlayStation Themes", intArrayOf(0xFF1F1606.toInt(), 0xFF634611.toInt(), 0xFFC4922B.toInt())),
        Background("ps4_flow_noir", "PS4 Flow Graphite", "PlayStation 4 · Monochrome Animated Wave", PSX_WAVE_BLACK, "PlayStation Themes", intArrayOf(0xFF121418.toInt(), 0xFF333842.toInt(), 0xFF6B7380.toInt())),
        Background("ps3_xmb_classic", "PS3 XMB Classic Wave", "PlayStation 3 · Default Animated Wave", PS3_XMB_CLASSIC, "PlayStation Themes", intArrayOf(0xFF061539.toInt(), 0xFF0D3B8E.toInt(), 0xFF2874E6.toInt())),
        Background("ps3_xmb_noir", "PS3 XMB Wave Noir", "PlayStation 3 · Dark Silk Wave", PSX_WAVE_BLACK, "PlayStation Themes", intArrayOf(0xFF0A0D16.toInt(), 0xFF1F273B.toInt(), 0xFF475778.toInt())),
        Background("ps2_midnight_wave", "PS2 Midnight Blue", "PlayStation 2 · Classic Deep Wave", PS3_XMB_CLASSIC, "PlayStation Themes", intArrayOf(0xFF03091F.toInt(), 0xFF0C2366.toInt(), 0xFF2855C8.toInt())),
        Background("ps1_classic_grey", "PS1 30th Anniversary", "PlayStation Classic · Retro Silver Wave", PSX_WAVE_BLACK, "PlayStation Themes", intArrayOf(0xFF2A2D32.toInt(), 0xFF565B63.toInt(), 0xFF9EA4AE.toInt())),
        Background("psp_xmb_ocean", "PSP XMB Wave", "PlayStation Portable · Ocean Ribbon", PSX_WAVE_BLUE, "PlayStation Themes", intArrayOf(0xFF062A4F.toInt(), 0xFF0C68A6.toInt(), 0xFF3CC2FF.toInt())),
    )

    val SCIFI_THEMES: List<Background> = listOf(
        Background("scifi_ultraviolet", "Cyberpunk Ultraviolet", "Sci-Fi & Neon · Animated Pulse", "${XBOX_BASE}Spotlight%20Ultraviolet.mp4", "Sci-Fi & Neon", intArrayOf(0xFF18082B.toInt(), 0xFF4B1A7A.toInt(), 0xFF9E4CE6.toInt())),
        Background("scifi_sunset", "Synthwave Horizon", "Sci-Fi & Neon · Warm Vapor Glow", "${XBOX_BASE}Sunset.mp4", "Sci-Fi & Neon", intArrayOf(0xFF29101E.toInt(), 0xFF8C313A.toInt(), 0xFFE68A4C.toInt())),
        Background("scifi_mercury", "Liquid Chrome", "Sci-Fi & Neon · Fluid Mercury", "${XBOX_BASE}Mercury.mp4", "Sci-Fi & Neon", intArrayOf(0xFF13171F.toInt(), 0xFF343D4D.toInt(), 0xFF7B89A1.toInt())),
        Background("scifi_dejagoo", "Neon Emerald Flow", "Sci-Fi & Neon · Bioluminescent", "${XBOX_BASE}Spotlight%20Deja%20Goo.mp4", "Sci-Fi & Neon", intArrayOf(0xFF0D211A.toInt(), 0xFF1E6E52.toInt(), 0xFF56D9A0.toInt())),
        Background("scifi_midnight", "Deep Space Aurora", "Sci-Fi & Neon · Midnight Glow", "${XBOX_BASE}Spotlight%20Midnight.mp4", "Sci-Fi & Neon", intArrayOf(0xFF080E22.toInt(), 0xFF172B59.toInt(), 0xFF3A67BA.toInt())),
        Background("scifi_ripple", "Quantum Ripple", "Sci-Fi & Neon · Blue Energy Wave", "${XBOX_BASE}Ripple.mp4", "Sci-Fi & Neon", intArrayOf(0xFF061626.toInt(), 0xFF10486E.toInt(), 0xFF2EA3DB.toInt())),
    )

    val XBOX_THEMES: List<Background> = listOf(
        Background("xbox_original", "Xbox Original", "Xbox · Classic Green Orb", "${XBOX_BASE}Original.mp4", "Xbox Themes", intArrayOf(0xFF062109.toInt(), 0xFF107C10.toInt(), 0xFF4CD94C.toInt())),
        Background("xbox_waves", "Xbox Series Waves", "Xbox Series X|S · Default Dynamic", "${XBOX_BASE}Waves.mp4", "Xbox Themes", intArrayOf(0xFF041C08.toInt(), 0xFF0E6B14.toInt(), 0xFF39B54A.toInt())),
        Background("xbox_waves_faded", "Xbox Waves Faded", "Xbox Series X|S · Soft Green Ribbon", "${XBOX_BASE}Waves%20Faded.mp4", "Xbox Themes", intArrayOf(0xFF071A0C.toInt(), 0xFF174D23.toInt(), 0xFF3D8A4E.toInt())),
        Background("xbox_motes", "Xbox Motes", "Xbox Series X|S · Floating Particles", "${XBOX_BASE}Motes.mp4", "Xbox Themes", intArrayOf(0xFF041407.toInt(), 0xFF0E4D19.toInt(), 0xFF45E064.toInt())),
        Background("xbox_ripple", "Xbox Ripple", "Xbox Series X|S · Dynamic Ripple", "${XBOX_BASE}Ripple.mp4", "Xbox Themes", intArrayOf(0xFF061626.toInt(), 0xFF10486E.toInt(), 0xFF2EA3DB.toInt())),
        Background("xbox_mercury", "Xbox Mercury", "Xbox Series X|S · Liquid Metal", "${XBOX_BASE}Mercury.mp4", "Xbox Themes", intArrayOf(0xFF13171F.toInt(), 0xFF343D4D.toInt(), 0xFF7B89A1.toInt())),
        Background("xbox_sunset", "Xbox Sunset", "Xbox Series X|S · Horizon Glow", "${XBOX_BASE}Sunset.mp4", "Xbox Themes", intArrayOf(0xFF29101E.toInt(), 0xFF8C313A.toInt(), 0xFFE68A4C.toInt())),
        Background("xbox_midnight", "Spotlight Midnight", "Xbox · Dynamic Spotlight", "${XBOX_BASE}Spotlight%20Midnight.mp4", "Xbox Themes", intArrayOf(0xFF080E22.toInt(), 0xFF172B59.toInt(), 0xFF3A67BA.toInt())),
        Background("xbox_ultraviolet", "Spotlight Ultraviolet", "Xbox · Dynamic Ultraviolet", "${XBOX_BASE}Spotlight%20Ultraviolet.mp4", "Xbox Themes", intArrayOf(0xFF18082B.toInt(), 0xFF4B1A7A.toInt(), 0xFF9E4CE6.toInt())),
        Background("xbox_dejagoo", "Spotlight Deja Goo", "Xbox · Dynamic Neon", "${XBOX_BASE}Spotlight%20Deja%20Goo.mp4", "Xbox Themes", intArrayOf(0xFF0D211A.toInt(), 0xFF1E6E52.toInt(), 0xFF56D9A0.toInt())),
        Background("xbox_halo", "Halo Infinite", "Xbox · Zeta Halo Dynamic", "${XBOX_BASE}Halo.mp4", "Xbox Themes", intArrayOf(0xFF142419.toInt(), 0xFF3A5C40.toInt(), 0xFF7DA37D.toInt())),
        Background("xbox_halo_courage", "Halo Courage", "Xbox · Spartan Dynamic", "${XBOX_BASE}Halo%20Courage.mp4", "Xbox Themes", intArrayOf(0xFF18222B.toInt(), 0xFF3B576E.toInt(), 0xFF7EA1BA.toInt())),
        Background("xbox_wasteland", "Fallout Wasteland", "Xbox · Vault Dynamic", "${XBOX_BASE}Wasteland.mp4", "Xbox Themes", intArrayOf(0xFF261E14.toInt(), 0xFF6B5233.toInt(), 0xFFC29B61.toInt())),
        Background("xbox_gameroom", "Xbox Game Room", "Xbox · Lounge Dynamic", "${XBOX_BASE}Game%20Room.mp4", "Xbox Themes", intArrayOf(0xFF16122B.toInt(), 0xFF3E2D73.toInt(), 0xFF7A5CC7.toInt())),
    )

    fun classifyCategory(title: String, id: String = ""): String {
        if (id.startsWith("ps_") || id.startsWith("ps1_") || id.startsWith("ps2_") || id.startsWith("ps3_") || id.startsWith("ps4_") || id.startsWith("ps5_") || id.startsWith("psp_")) return "PlayStation Themes"
        if (id.startsWith("xbox_")) return "Xbox Themes"
        val s = "$title $id".lowercase(Locale.ROOT)
        return when {
            listOf("underwater", "jellyfish", "jellies", "kelp", "dolphin", "whale", "coral", "sea ", "ocean", "seal", "shark", "barracuda", "cownose", "reef", "palau", "tahiti", "red sea", "bumphead", "gray reef", "sea nettle").any { it in s } ->
                "Underwater"
            listOf("space", "earth", "orbit", "iss", "africa", "aurora", "night earth", "caribbean", "korea", "iran", "italy", "sahara", "nile", "atlantic", "australia", "amazon", "himalayas from", "china to", "southern california to", "california to vegas", "north america", "south america").any { it in s } ->
                "Earth"
            listOf("city", "dubai", "new york", "london", "los angeles", "san francisco", "hong kong", "shanghai", "tokyo", "paris", "seoul", "manhattan", "downtown", "bridge", "harbor", "harbour", "marin", "hollywood", "vegas", "al-ain", "burj", "central park").any { it in s } ->
                "Cityscape"
            else -> "Landscape"
        }
    }

    fun byCategory(category: String): List<Background> {
        if (category == "PlayStation Themes") return PLAYSTATION_THEMES
        if (category == "Xbox Themes") return XBOX_THEMES
        if (category == "Sci-Fi & Neon") return SCIFI_THEMES
        return ITEMS.filter { it.category == category && !it.id.startsWith("ps") && !it.id.startsWith("xbox_") && !it.id.startsWith("scifi_") && it.id != ambient.id }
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
            ?: XBOX_THEMES.firstOrNull { it.id == id }
            ?: SCIFI_THEMES.firstOrNull { it.id == id }
            ?: ITEMS.firstOrNull { it.id == id }
            ?: ITEMS.firstOrNull { it.videoUrl != null }
            ?: ambient

    /** Prefer a known Android-friendly Apple H.264 aerial when the selected stream fails. */
    fun compatibleFallback(excluding: Set<String>): String? = ITEMS.firstOrNull { item ->
        val url = item.videoUrl ?: return@firstOrNull false
        url !in excluding && (url.contains("AVC", true) || url.contains("H264", true) || "a1.phobos.apple.com" in url)
    }?.videoUrl ?: ITEMS.firstOrNull { it.videoUrl != null && it.videoUrl !in excluding }?.videoUrl
}
