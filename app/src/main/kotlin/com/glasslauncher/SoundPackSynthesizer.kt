package com.glasslauncher

import android.content.res.AssetManager
import android.media.SoundPool

/**
 * Loads authentic, silence-trimmed 44.1kHz PCM WAV console UI sound packs bundled in assets/soundpacks/
 * (PS5, PS4, PS3 XMB, PS2, Xbox Series X|S, Xbox Classic, Nintendo Switch, Steam Deck, Final Fantasy,
 * Glass OS, Silent) for zero-latency SoundPool playback across the entire OS.
 */
object SoundPackSynthesizer {
    data class Pack(val id: String, val label: String, val family: String = "Console")
    data class LoadedIds(val nav: Int, val click: Int, val back: Int, val open: Int)

    val PACKS = listOf(
        Pack("ps5", "PlayStation 5", "PlayStation"),
        Pack("ps4", "PlayStation 4", "PlayStation"),
        Pack("ps3", "PlayStation 3 XMB", "PlayStation"),
        Pack("ps2", "PlayStation 2", "PlayStation"),
        Pack("psp_xmb", "PSP XMB", "PlayStation"),
        Pack("gow3", "God of War III", "PlayStation"),
        Pack("xbox_series", "Xbox Series X|S", "Xbox"),
        Pack("xbox360", "Xbox 360 Blades", "Xbox"),
        Pack("xbox_classic", "Xbox Classic / One", "Xbox"),
        Pack("switch2", "Nintendo Switch 2", "Nintendo"),
        Pack("switch", "Nintendo Switch", "Nintendo"),
        Pack("gamecube", "Nintendo GameCube", "Nintendo"),
        Pack("wii", "Nintendo Wii Menu", "Nintendo"),
        Pack("zelda_oot", "Zelda Ocarina of Time", "Nintendo"),
        Pack("steamdeck", "Steam Deck", "PC / Handheld"),
        Pack("azure_deck", "Azure Deck UI", "PC / Handheld"),
        Pack("ff", "Final Fantasy UI", "Games"),
        Pack("sonic", "Sonic Forces", "Games"),
        Pack("aceattorney", "Ace Attorney", "Games"),
        Pack("spongebob", "SpongeBob BFBB", "Games"),
        Pack("dothack", ".hack//INFECTION", "Games"),
        Pack("elementary", "elementary OS", "Modern OS"),
        Pack("ubuntu_yaru", "Ubuntu Yaru", "Modern OS"),
        Pack("fresh", "Fresh & Clean OS", "Modern OS"),
        Pack("glass", "Glass OS", "System"),
        Pack("silent", "Silent (Off)", "System"),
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
        val nav = loadAsset(assets, sp, "soundpacks/$packId/nav.wav")
        val click = loadAsset(assets, sp, "soundpacks/$packId/click.wav")
        val back = loadAsset(assets, sp, "soundpacks/$packId/back.wav").let { if (it != 0) it else nav }
        val open = loadAsset(assets, sp, "soundpacks/$packId/open.wav").let { if (it != 0) it else click }
        return LoadedIds(nav, click, back, open)
    }

    private fun loadAsset(assets: AssetManager, sp: SoundPool, path: String): Int = try {
        assets.openFd(path).use { sp.load(it, 1) }
    } catch (_: Throwable) {
        0
    }
}
