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
        Pack("dt_psvita_sfx", "PS Vita SFX", "PlayStation"),
        Pack("dt_xmb", "PS3 XMB Alt", "PlayStation"),
        Pack("gow3", "God of War III", "PlayStation"),
        Pack("xbox_series", "Xbox Series X|S", "Xbox"),
        Pack("dt_xbox_one_sound_pack", "Xbox One UI", "Xbox"),
        Pack("xbox360", "Xbox 360 Blades", "Xbox"),
        Pack("dt_original_xbox_sound_pack", "Original Xbox UI", "Xbox"),
        Pack("xbox_classic", "Xbox Classic", "Xbox"),
        Pack("switch2", "Nintendo Switch 2", "Nintendo"),
        Pack("switch", "Nintendo Switch", "Nintendo"),
        Pack("dt_nintendo_3ds_ui", "Nintendo 3DS UI", "Nintendo"),
        Pack("dt_wii_u_sfx", "Nintendo Wii U", "Nintendo"),
        Pack("wii", "Nintendo Wii Menu", "Nintendo"),
        Pack("dt_wii_sports_sfx_pack", "Wii Sports", "Nintendo"),
        Pack("gamecube", "Nintendo GameCube", "Nintendo"),
        Pack("dt_animal_crossing_new_horizo", "Animal Crossing: New Horizons", "Nintendo"),
        Pack("dt_breath_of_the_wild", "Zelda: Breath of the Wild", "Nintendo"),
        Pack("zelda_oot", "Zelda: Ocarina of Time", "Nintendo"),
        Pack("dt_zelda_64_sfx", "Zelda 64 Classic", "Nintendo"),
        Pack("steamdeck", "Steam Deck", "PC / Handheld"),
        Pack("azure_deck", "Azure Deck UI", "PC / Handheld"),
        Pack("dt_dreamcast_ui_sfx", "Sega Dreamcast UI", "PC / Handheld"),
        Pack("dt_persona_5", "Persona 5", "Games"),
        Pack("dt_persona_3_reload_sfx", "Persona 3 Reload", "Games"),
        Pack("dt_persona_4", "Persona 4", "Games"),
        Pack("dt_cyberpunk_2077_ui_sfx_pack", "Cyberpunk 2077", "Games"),
        Pack("dt_nier_perfect_yorha_os_soun", "NieR: Automata YoRHa OS", "Games"),
        Pack("dt_minecraft_console_legacy", "Minecraft Console Legacy", "Games"),
        Pack("dt_ffvii_remake", "Final Fantasy VII Remake", "Games"),
        Pack("dt_ffvii_menu_sounds", "Final Fantasy VII Classic", "Games"),
        Pack("ff", "Final Fantasy UI", "Games"),
        Pack("sonic", "Sonic Forces", "Games"),
        Pack("aceattorney", "Ace Attorney", "Games"),
        Pack("spongebob", "SpongeBob BFBB", "Games"),
        Pack("dothack", ".hack//INFECTION", "Games"),
        Pack("dt_va_11_hall_a", "VA-11 HALL-A", "Games"),
        Pack("dt_dreamy_sfx", "Dreamy Lo-Fi UI", "Games"),
        Pack("dt_hollow_knight_sounds", "Hollow Knight", "Games"),
        Pack("dt_zelda_twilight_princess", "Zelda: Twilight Princess", "Games"),
        Pack("dt_super_mario_galaxy_sfx_pac", "Super Mario Galaxy", "Games"),
        Pack("dt_super_mario_64_sfx", "Super Mario 64", "Games"),
        Pack("dt_super_smash_bros_melee_sfx", "Super Smash Bros. Melee", "Games"),
        Pack("dt_pokemon_black_white_sfx_pa", "Pokemon Black & White", "Games"),
        Pack("dt_resident_evil_2_98_sounds", "Resident Evil 2 ('98)", "Games"),
        Pack("dt_silent_hill_ui_sfx_pack", "Silent Hill UI", "Games"),
        Pack("dt_balatro_sfx_pack_for_audio", "Balatro", "Games"),
        Pack("dt_ultrakill_ui", "ULTRAKILL UI", "Games"),
        Pack("dt_mgsv_tpp_idroid", "MGSV: TPP iDroid", "Games"),
        Pack("dt_nfs_underground_2_sound_pa", "NFS Underground 2", "Games"),
        Pack("dt_sonic_adventure_2_sfx_pack", "Sonic Adventure 2", "Games"),
        Pack("dt_hl1_soundpack", "Half-Life 1", "Games"),
        Pack("dt_lego_sound_pack", "LEGO Games", "Games"),
        Pack("dt_minecraft", "Minecraft", "Games"),
        Pack("dt_sword_art_online_sound_fx", "Sword Art Online", "Games"),
        Pack("dt_big_picture_mode", "Steam Big Picture", "Games"),
        Pack("dt_steamvr", "SteamVR", "Games"),
        Pack("dt_videoverse_sounds", "Videoverse", "Games"),
        Pack("dt_winhanced_sounds", "Winhanced UI", "Games"),
        Pack("dt_azure_sounds", "Azure Game UI", "Games"),
        Pack("dt_tactile_ui", "Tactile Modern UI", "Modern OS"),
        Pack("dt_windows_xp_sounds", "Windows XP", "Modern OS"),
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
