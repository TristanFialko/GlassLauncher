package com.glasslauncher

import android.content.res.AssetManager
import android.media.SoundPool

/**
 * Loads authentic console UI sound packs bundled in assets/soundpacks/ (PS5, PS4, PS3 XMB, PS2,
 * Nintendo Switch, Steam Deck, Glass OS, Silent) with distinct sounds for nav, select/click, back, and open.
 */
object SoundPackSynthesizer {
    data class Pack(val id: String, val label: String)
    data class LoadedIds(val nav: Int, val click: Int, val back: Int, val open: Int)

    val PACKS = listOf(
        Pack("ps5", "PlayStation 5"),
        Pack("ps4", "PlayStation 4"),
        Pack("ps3", "PlayStation 3 XMB"),
        Pack("ps2", "PlayStation 2"),
        Pack("switch", "Nintendo Switch"),
        Pack("steamdeck", "Steam Deck"),
        Pack("glass", "Glass OS"),
        Pack("silent", "Silent"),
    )

    fun byId(id: String?): Pack = PACKS.firstOrNull { it.id == id } ?: PACKS.first()

    fun nextId(currentId: String?): String {
        val idx = PACKS.indexOfFirst { it.id == currentId }.coerceAtLeast(0)
        return PACKS[(idx + 1) % PACKS.size].id
    }

    fun loadInto(assets: AssetManager, sp: SoundPool, packId: String): LoadedIds {
        if (packId == "silent") return LoadedIds(0, 0, 0, 0)
        if (packId == "glass") {
            val nav = loadAsset(assets, sp, "sounds/navigate.wav")
            val click = loadAsset(assets, sp, "sounds/click.wav")
            return LoadedIds(nav, click, nav, click)
        }
        val ext = if (packId == "ps5" || packId == "switch") "wav" else "ogg"
        val nav = loadAsset(assets, sp, "soundpacks/$packId/nav.$ext")
        val click = loadAsset(assets, sp, "soundpacks/$packId/click.$ext")
        val back = loadAsset(assets, sp, "soundpacks/$packId/back.$ext").let { if (it != 0) it else nav }
        val open = loadAsset(assets, sp, "soundpacks/$packId/open.$ext").let { if (it != 0) it else click }
        return LoadedIds(nav, click, back, open)
    }

    private fun loadAsset(assets: AssetManager, sp: SoundPool, path: String): Int = try {
        assets.openFd(path).use { sp.load(it, 1) }
    } catch (_: Throwable) {
        0
    }
}
