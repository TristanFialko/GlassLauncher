package com.glasslauncher

/**
 * 176+ curated, gallery-grade live-motion dynamic themes across 8 rich collections.
 * Each theme pairs a cached 60 fps looping motion video (silk waves, floating motes,
 * liquid ripples, metallic flow, aurora curtains, spotlights) with a hand-crafted
 * 3-stop cinema color grade rendered in both the live Home backdrop and 0 ms picker cards.
 */
object DynamicThemePacks {
    private const val WAVE_BLUE =
        "https://raw.githubusercontent.com/pajarorrojo/es-theme-PlayStation-X/master/_theme_options/colorsets/blue/background-movie.mp4"
    private const val WAVE_DARK =
        "https://raw.githubusercontent.com/pajarorrojo/es-theme-PlayStation-X/master/_theme_options/colorsets/black/background-movie.mp4"
    private const val XMB_WAVE =
        "https://raw.githubusercontent.com/AetherVoidDev/PS3-XMB-Clone/main/background.mp4"
    private const val XBOX =
        "https://raw.githubusercontent.com/JandersonJS/DynamicBox/main/main/video/"

    private const val WAVES = "${XBOX}Waves.mp4"
    private const val WAVES_FADED = "${XBOX}Waves%20Faded.mp4"
    private const val MOTES = "${XBOX}Motes.mp4"
    private const val RIPPLE = "${XBOX}Ripple.mp4"
    // Use neutral silky wave loops instead of green Mercury / cottage Sunset so every theme's exact palette shines cleanly
    private const val MERCURY = WAVE_DARK
    private const val SUNSET = XMB_WAVE
    private const val MIDNIGHT = "${XBOX}Spotlight%20Midnight.mp4"
    private const val ULTRAVIOLET = "${XBOX}Spotlight%20Ultraviolet.mp4"
    private const val DEJAGOO = "${XBOX}Spotlight%20Deja%20Goo.mp4"
    private const val ORIGINAL = "${XBOX}Original.mp4"

    private fun t(
        id: String,
        title: String,
        subtitle: String,
        video: String,
        category: String,
        c0: Long,
        c1: Long,
        c2: Long,
    ) = AerialCatalog.Background(
        id = id,
        title = title,
        subtitle = subtitle,
        videoUrl = video,
        category = category,
        themeColors = intArrayOf(c0.toInt(), c1.toInt(), c2.toInt()),
        applyTint = true,
    )

    /** Maps a base motion video URL to an already-bundled real video frame thumbnail ID for instant 0 ms card previews. */
    fun baseThumbIdForUrl(videoUrl: String?): String? = when (videoUrl) {
        WAVE_BLUE -> "ps5_cosmic_blue"
        WAVE_DARK -> "ps5_midnight_black"
        XMB_WAVE -> "ps3_xmb_classic"
        WAVES -> "xbox_waves"
        WAVES_FADED -> "xbox_waves_faded"
        MOTES -> "xbox_motes"
        RIPPLE -> "xbox_ripple"
        MIDNIGHT -> "xbox_midnight"
        ULTRAVIOLET -> "xbox_ultraviolet"
        DEJAGOO -> "xbox_dejagoo"
        ORIGINAL -> "xbox_original"
        else -> null
    }

    val PLAYSTATION_EXTRA: List<AerialCatalog.Background> = listOf(
        t("ps_astro_bot", "Astro Bot Cosmic", "PlayStation · Neon Blue & White Ribbon", WAVE_BLUE, "PlayStation Themes", 0xFF061B4D, 0xFF1565D8, 0xFF66D1FF),
        t("ps_ghost_tsushima", "Ghost of Tsushima", "PlayStation · Golden Ginkgo Wind", MOTES, "PlayStation Themes", 0xFF1F1607, 0xFF7D5414, 0xFFE5B342),
        t("ps_god_of_war", "God of War Frost", "PlayStation · Midgard Ice & Ember", WAVE_DARK, "PlayStation Themes", 0xFF0B1926, 0xFF284B66, 0xFFC75B39),
        t("ps_horizon_west", "Horizon Forbidden West", "PlayStation · Tropical Gold & Teal", SUNSET, "PlayStation Themes", 0xFF0A2429, 0xFF1A6B6E, 0xFFE89343),
        t("ps_spiderman", "Spider-Man Crimson", "PlayStation · Manhattan Dusk", WAVE_DARK, "PlayStation Themes", 0xFF26060D, 0xFF8C1428, 0xFF1E4FA3),
        t("ps_gran_turismo", "Gran Turismo Apex", "PlayStation · Carbon & Racing Blue", MERCURY, "PlayStation Themes", 0xFF0B0E17, 0xFF1D3461, 0xFF4F8FF7),
        t("ps_returnal", "Returnal Atropos", "PlayStation · Bioluminescent Void", ULTRAVIOLET, "PlayStation Themes", 0xFF06141C, 0xFF184A5E, 0xFF42E6C5),
        t("ps_vita_aqua", "PS Vita LiveArea", "PlayStation Vita · Crystal Aqua Wave", RIPPLE, "PlayStation Themes", 0xFF04263B, 0xFF0D73A8, 0xFF54D2FF),
    )

    val XBOX_EXTRA: List<AerialCatalog.Background> = listOf(
        t("xbox_starfield", "Starfield Constellation", "Xbox · Deep Space Gold & Navy", MOTES, "Xbox Themes", 0xFF090E1F, 0xFF1D2F59, 0xFFD9A14A),
        t("xbox_forza_horizon", "Forza Horizon Festival", "Xbox · Sunset Neon Highway", SUNSET, "Xbox Themes", 0xFF2B0E28, 0xFFA3265A, 0xFFF58E3D),
        t("xbox_ori_will", "Ori Spirit Forest", "Xbox · Glowing Willow Mist", MOTES, "Xbox Themes", 0xFF061B26, 0xFF135E70, 0xFF7DF0FF),
        t("xbox_sea_thieves", "Sea of Thieves Tide", "Xbox · Emerald Lantern Ocean", RIPPLE, "Xbox Themes", 0xFF051C1B, 0xFF0F5E57, 0xFF4BE0B8),
        t("xbox_fable_albion", "Fable Albion Dawn", "Xbox · Storybook Gold & Forest", WAVES_FADED, "Xbox Themes", 0xFF14210E, 0xFF3E6324, 0xFFD9B252),
        t("xbox_gears_crimson", "Gears Crimson Omen", "Xbox · Ash & Deep Ember", WAVE_DARK, "Xbox Themes", 0xFF170709, 0xFF5C1118, 0xFFB82E35),
    )

    val NINTENDO_RETRO: List<AerialCatalog.Background> = listOf(
        t("nin_switch_neon", "Switch OLED Neon", "Nintendo · Red & Cyan Silk", WAVES, "Nintendo & Retro", 0xFF0E2538, 0xFF00A8E8, 0xFFFF3B5C),
        t("nin_botw_hyrule", "Breath of the Wild", "Hyrule · Sunlit Emerald & Sky", WAVES_FADED, "Nintendo & Retro", 0xFF0E2B2B, 0xFF287D6B, 0xFF7AD9A8),
        t("nin_totk_zonai", "Tears of the Kingdom", "Zonai · Jade & Ancient Gold", MOTES, "Nintendo & Retro", 0xFF0B241E, 0xFF1E6E58, 0xFFE3C264),
        t("nin_mario_galaxy", "Mario Galaxy Cosmos", "Observatory · Starlight Nebula", MIDNIGHT, "Nintendo & Retro", 0xFF070C26, 0xFF1C3585, 0xFF66B8FF),
        t("nin_mario_odyssey", "New Donk Twilight", "Mario Odyssey · Jazz City Glow", SUNSET, "Nintendo & Retro", 0xFF240F1C, 0xFF8C2A45, 0xFFF0A243),
        t("nin_metroid_visor", "Metroid Prime Visor", "Tallon IV · Cyber Cyan HUD", RIPPLE, "Nintendo & Retro", 0xFF051B24, 0xFF0D5D73, 0xFF3CE3F5),
        t("nin_acnh_dawn", "Animal Crossing Dawn", "Island Horizon · Mint & Peach", WAVES_FADED, "Nintendo & Retro", 0xFF11332E, 0xFF3BA88C, 0xFFF5C98E),
        t("nin_splatoon_ink", "Splatoon Inkwave", "Inkopolis · Neon Lime & Magenta", DEJAGOO, "Nintendo & Retro", 0xFF240B29, 0xFFA61E7E, 0xFF8CE62E),
        t("nin_pokemon_violet", "Pokémon Violet Dusk", "Paldea · Royal Amethyst Wave", ULTRAVIOLET, "Nintendo & Retro", 0xFF180A33, 0xFF51249E, 0xFFA366FF),
        t("nin_pokemon_scarlet", "Pokémon Scarlet Sun", "Paldea · Warm Crimson & Amber", SUNSET, "Nintendo & Retro", 0xFF2B0B0D, 0xFF992626, 0xFFF2913D),
        t("nin_kirby_dream", "Kirby Dream Land", "Popstar · Cotton Candy Cloud", WAVES_FADED, "Nintendo & Retro", 0xFF2B142E, 0xFFA84C8F, 0xFFFFA6C9),
        t("nin_xenoblade", "Xenoblade Bionis", "Aionios · Azure & Celestial Gold", WAVE_BLUE, "Nintendo & Retro", 0xFF081D3B, 0xFF1B5DA8, 0xFF7AD6FF),
        t("nin_gamecube", "GameCube Indigo", "Classic · Iconic Violet Cube", XMB_WAVE, "Nintendo & Retro", 0xFF120E36, 0xFF3B2E8C, 0xFF7B6CE6),
        t("nin_wii_aero", "Wii Frutiger Aero", "Classic · Clean Glass Cyan", RIPPLE, "Nintendo & Retro", 0xFF0E2F47, 0xFF298CC4, 0xFF9CE8FF),
        t("nin_3ds_aqua", "Nintendo 3DS Aqua", "Handheld · Metallic Teal Sheen", MERCURY, "Nintendo & Retro", 0xFF06262E, 0xFF127A8A, 0xFF5AE6E0),
        t("nin_gameboy_dmg", "Game Boy DMG", "Retro · Olive Dot-Matrix Glow", WAVES_FADED, "Nintendo & Retro", 0xFF142111, 0xFF3A5C2E, 0xFF8BAC0F),
        t("nin_snes_famicom", "Super Famicom", "Retro · Pastel Indigo & Coral", WAVE_DARK, "Nintendo & Retro", 0xFF1B1930, 0xFF4B4785, 0xFFD96B78),
        t("nin_n64_cobalt", "Nintendo 64 Cobalt", "Retro · Deep Arcade Blue", WAVE_BLUE, "Nintendo & Retro", 0xFF07163B, 0xFF1944A6, 0xFF38A1FF),
        t("nin_dreamcast", "Sega Dreamcast Swirl", "Retro · Orange Spiral & Mist", SUNSET, "Nintendo & Retro", 0xFF1F1614, 0xFF8C411E, 0xFFFF7A29),
        t("nin_genesis", "Sega Genesis Blast", "16-Bit · Midnight Blue & Chrome", MERCURY, "Nintendo & Retro", 0xFF080E24, 0xFF1A3073, 0xFF6B8CE6),
        t("nin_saturn", "Sega Saturn Dusk", "32-Bit · Obsidian & Silver Ring", WAVE_DARK, "Nintendo & Retro", 0xFF10131C, 0xFF2D364D, 0xFF7C8BA8),
        t("nin_neogeo", "Neo Geo Gold", "Arcade · Luxury Black & Gold", MOTES, "Nintendo & Retro", 0xFF141108, 0xFF574416, 0xFFE3B84B),
        t("nin_atari_sunset", "Atari Horizon", "Retro · Warm 1977 Amber Stripe", SUNSET, "Nintendo & Retro", 0xFF241008, 0xFF8F3914, 0xFFF28E2B),
        t("nin_arcade_crt", "Arcade CRT Glow", "Retro · Phosphor Blue & Magenta", ULTRAVIOLET, "Nintendo & Retro", 0xFF120926, 0xFF3E1C7A, 0xFFFF4DA6),
        t("nin_famicom", "Famicom Crimson", "Classic · Burgundy & Cream Gold", WAVE_DARK, "Nintendo & Retro", 0xFF260A10, 0xFF781B2C, 0xFFD9B382),
        t("nin_virtual_ruby", "Virtual Ruby", "Retro · Deep Crimson Wireframe", WAVE_DARK, "Nintendo & Retro", 0xFF1F0306, 0xFF730A16, 0xFFE62236),
    )

    val ANIME_CYBERPUNK: List<AerialCatalog.Background> = listOf(
        t("ani_akira_tokyo", "Akira Neo-Tokyo", "Cyberpunk · Red Light Trails", WAVE_DARK, "Anime & Cyberpunk", 0xFF24060C, 0xFF8A1228, 0xFFFF3855),
        t("ani_gits_shell", "Ghost in the Shell", "Cyberpunk · Matrix Emerald Mist", DEJAGOO, "Anime & Cyberpunk", 0xFF051C17, 0xFF0E6150, 0xFF34E6B8),
        t("ani_edgerunners", "Cyberpunk Edgerunners", "Night City · Electric Yellow & Cyan", WAVES, "Anime & Cyberpunk", 0xFF141C08, 0xFF246B7A, 0xFFF5E633),
        t("ani_night_city", "Night City Rain", "Cyberpunk · Neon Magenta & Teal", ULTRAVIOLET, "Anime & Cyberpunk", 0xFF170829, 0xFF6B1878, 0xFF26D9E6),
        t("ani_bladerunner", "Blade Runner 2049", "Sci-Fi · Amber Fog & Haze", SUNSET, "Anime & Cyberpunk", 0xFF291306, 0xFF9E4B13, 0xFFF5A342),
        t("ani_eva_unit01", "Evangelion Unit-01", "Mecha · Deep Violet & Acid Green", ULTRAVIOLET, "Anime & Cyberpunk", 0xFF1B0930, 0xFF561D8F, 0xFF57E640),
        t("ani_synthwave", "Synthwave Outrun", "Retrowave · Sunset Pink & Indigo", SUNSET, "Anime & Cyberpunk", 0xFF1F0933, 0xFF9E2178, 0xFFFF8C42),
        t("ani_vaporwave", "Vaporwave Miami", "Aesthetic · Pastel Cyan & Pink", WAVES_FADED, "Anime & Cyberpunk", 0xFF1B193B, 0xFF38A3C7, 0xFFFF7EB6),
        t("ani_lofi_kyoto", "Lo-Fi Kyoto Night", "Chill · Indigo Rain & Warm Lamp", MIDNIGHT, "Anime & Cyberpunk", 0xFF0D1026, 0xFF2B2F63, 0xFFD98A54),
        t("ani_sakura_drift", "Sakura Drift", "Anime · Petal Pink & Twilight", MOTES, "Anime & Cyberpunk", 0xFF261224, 0xFF8C3B6E, 0xFFFFB0CF),
        t("ani_ghibli_meadow", "Ghibli Sky Meadow", "Anime · Summer Azure & Leaf", WAVES_FADED, "Anime & Cyberpunk", 0xFF0D2E29, 0xFF2E856E, 0xFF8CD9A8),
        t("ani_spirited_bath", "Spirited Bathhouse", "Anime · Lantern Crimson & Gold", SUNSET, "Anime & Cyberpunk", 0xFF290B0E, 0xFF8F2224, 0xFFF2B84B),
        t("ani_your_name", "Your Name Twilight", "Kataware-doki · Comet Violet & Rose", SUNSET, "Anime & Cyberpunk", 0xFF181136, 0xFF6E357A, 0xFFFF8C7A),
        t("ani_jujutsu", "Infinite Void", "Anime · Domain Indigo & Cyan", MIDNIGHT, "Anime & Cyberpunk", 0xFF050A1F, 0xFF142D7A, 0xFF42C8FF),
        t("ani_chainsaw", "Crimson Devil", "Anime · Blood Orange & Obsidian", WAVE_DARK, "Anime & Cyberpunk", 0xFF1F0706, 0xFF7D1B12, 0xFFFF4F2E),
        t("ani_persona5", "Phantom Thief", "Stylized · Velvet Red & Black", WAVE_DARK, "Anime & Cyberpunk", 0xFF1C0306, 0xFF8C0D18, 0xFFE61E2E),
        t("ani_persona3", "Dark Hour Tartarus", "Stylized · Midnight Cyan & Teal", RIPPLE, "Anime & Cyberpunk", 0xFF041424, 0xFF0E4773, 0xFF33B8FF),
        t("ani_nier_yorha", "NieR YoRHa Silk", "Android · Warm Champagne & Slate", MERCURY, "Anime & Cyberpunk", 0xFF1C1B17, 0xFF4F4C40, 0xFFB8B29A),
        t("ani_bebop_jazz", "Cowboy Bebop Jazz", "Space Noir · Deep Plum & Brass", MIDNIGHT, "Anime & Cyberpunk", 0xFF170B21, 0xFF4F2459, 0xFFD9963B),
        t("ani_shibuya", "Shibuya Crossing", "Tokyo · Electric Blue & Neon Pink", ULTRAVIOLET, "Anime & Cyberpunk", 0xFF0D0F2B, 0xFF3B288C, 0xFFFF4D94),
        t("ani_mecha_hangar", "Mecha Hangar", "Sci-Fi · Steel Blue & Amber Beacon", MERCURY, "Anime & Cyberpunk", 0xFF0E141F, 0xFF2A3D59, 0xFFE08734),
        t("ani_hologram", "Hologram Grid", "Cyber · Iridescent Prism Wave", RIPPLE, "Anime & Cyberpunk", 0xFF0A1D2E, 0xFF28749E, 0xFFA666FF),
        t("ani_neon_kanji", "Neon Kanji Rain", "Tokyo · Deep Teal & Coral Glow", DEJAGOO, "Anime & Cyberpunk", 0xFF071A1F, 0xFF155D6E, 0xFFFF5E7E),
        t("ani_akihabara", "Akihabara Electric", "Tokyo · Vivid Arcade Violet", ULTRAVIOLET, "Anime & Cyberpunk", 0xFF160830, 0xFF561FA6, 0xFF38D9FF),
        t("ani_shinjuku", "Sunset Shinjuku", "Tokyo · Warm Dusk & Violet Sky", SUNSET, "Anime & Cyberpunk", 0xFF21102B, 0xFF7D2E5E, 0xFFF58E58),
        t("ani_ramen_alley", "Midnight Ramen", "Cozy Tokyo · Warm Amber & Rain", MOTES, "Anime & Cyberpunk", 0xFF1F130B, 0xFF6E3F1C, 0xFFE69D45),
        t("ani_katana", "Cyber Katana", "Neon · Laser Crimson & Ice Blue", WAVE_BLUE, "Anime & Cyberpunk", 0xFF0B1426, 0xFF264D8C, 0xFFFF3366),
        t("ani_astral_shrine", "Astral Torii Shrine", "Mystic · Vermilion & Starlight", MOTES, "Anime & Cyberpunk", 0xFF1A0B14, 0xFF7A222E, 0xFF54A8FF),
    )

    val AURORA_SPACE: List<AerialCatalog.Background> = listOf(
        t("spc_iceland_aurora", "Iceland Northern Lights", "Aurora · Emerald & Polar Indigo", WAVES, "Aurora & Space", 0xFF051A1C, 0xFF0E6B5C, 0xFF42F5A7),
        t("spc_arctic_curtain", "Arctic Aurora Veil", "Aurora · Teal & Violet Curtain", DEJAGOO, "Aurora & Space", 0xFF081429, 0xFF196E78, 0xFF7DF5C8),
        t("spc_solar_flare", "Solar Flare Corona", "Space · Molten Gold & Plasma", SUNSET, "Aurora & Space", 0xFF290C04, 0xFFA83A0E, 0xFFFFB833),
        t("spc_andromeda", "Andromeda Core", "Galaxy · Sapphire & Warm Dust", MOTES, "Aurora & Space", 0xFF090E24, 0xFF283C7D, 0xFFD9B27A),
        t("spc_pillars", "Pillars of Creation", "Nebula · Deep Teal & Amber Gold", MOTES, "Aurora & Space", 0xFF0B1B24, 0xFF215B6E, 0xFFD9954E),
        t("spc_event_horizon", "Event Horizon", "Black Hole · Accretion Orange & Void", WAVE_DARK, "Aurora & Space", 0xFF0A0706, 0xFF4D210B, 0xFFFF8826),
        t("spc_saturn_rings", "Saturn Golden Rings", "Planet · Champagne & Deep Space", MERCURY, "Aurora & Space", 0xFF121017, 0xFF4F4232, 0xFFD9BE8A),
        t("spc_mars_horizon", "Mars Dust Horizon", "Planet · Rusty Ochre & Crimson", SUNSET, "Aurora & Space", 0xFF26100B, 0xFF823421, 0xFFE07D4F),
        t("spc_europa_ice", "Europa Ice Ocean", "Moon · Glacial Blue & Frost", RIPPLE, "Aurora & Space", 0xFF071A29, 0xFF1A5A85, 0xFF8CE0FF),
        t("spc_carina_rose", "Carina Nebula Rose", "Nebula · Magenta Dust & Starlight", ULTRAVIOLET, "Aurora & Space", 0xFF24091C, 0xFF7D2259, 0xFFFF80B0),
        t("spc_orion_belt", "Orion Constellation", "Deep Sky · Cobalt & Silver Stars", MIDNIGHT, "Aurora & Space", 0xFF060C21, 0xFF193573, 0xFF75B5FF),
        t("spc_supernova", "Supernova Gold", "Cosmos · Radiant Amber Burst", MOTES, "Aurora & Space", 0xFF1C1206, 0xFF784B14, 0xFFFFD15C),
        t("spc_deep_cosmos", "Deep Cosmos Indigo", "Space · Velvet Midnight Nebula", MIDNIGHT, "Aurora & Space", 0xFF050717, 0xFF161E54, 0xFF475CE6),
        t("spc_milky_way", "Milky Way Arch", "Night Sky · Slate Blue & Stardust", MOTES, "Aurora & Space", 0xFF0A1121, 0xFF243B66, 0xFF99B8E6),
        t("spc_lunar_eclipse", "Lunar Eclipse", "Moon · Silver Shadow & Copper", WAVE_DARK, "Aurora & Space", 0xFF0E0C12, 0xFF4A2B24, 0xFFC76B4A),
        t("spc_blood_moon", "Blood Moon Rising", "Night · Deep Crimson & Obsidian", WAVE_DARK, "Aurora & Space", 0xFF1A0508, 0xFF6B111C, 0xFFD93848),
        t("spc_comet_tail", "Halley Comet Tail", "Space · Icy Cyan & Midnight", WAVE_BLUE, "Aurora & Space", 0xFF051424, 0xFF144B7A, 0xFF7AE8FF),
        t("spc_quasar_blue", "Quasar Electric Blue", "Cosmos · Luminous Plasma Beam", WAVE_BLUE, "Aurora & Space", 0xFF040D29, 0xFF1242B8, 0xFF4DB8FF),
        t("spc_pulsar_violet", "Pulsar Violet", "Cosmos · Rapid Nebula Pulse", ULTRAVIOLET, "Aurora & Space", 0xFF14072B, 0xFF4E1C9E, 0xFFB86BFF),
        t("spc_astral_drift", "Astral Drift", "Aurora · Rose & Deep Cerulean", WAVES_FADED, "Aurora & Space", 0xFF12122E, 0xFF3E3B8A, 0xFFD97AA6),
        t("spc_starlight_veil", "Starlight Veil", "Cosmos · Shimmering Pearl & Navy", MOTES, "Aurora & Space", 0xFF0B101F, 0xFF26365E, 0xFFA3C2F0),
        t("spc_cosmic_silk", "Cosmic Silk", "Nebula · Ultraviolet & Seafoam", ULTRAVIOLET, "Aurora & Space", 0xFF120C29, 0xFF3F2B85, 0xFF4CE6C8),
        t("spc_void_obsidian", "Void Obsidian", "Minimal Space · Pure Dark Silk", WAVE_DARK, "Aurora & Space", 0xFF05060A, 0xFF121622, 0xFF2C354D),
        t("spc_gargantua", "Interstellar Gargantua", "Sci-Fi · Golden Gravitational Lens", SUNSET, "Aurora & Space", 0xFF140D08, 0xFF6E4721, 0xFFF2C879),
        t("spc_horsehead", "Horsehead Nebula", "Deep Sky · Ruby Red & Dust", WAVE_DARK, "Aurora & Space", 0xFF1F0810, 0xFF731E34, 0xFFD95B72),
        t("spc_pleiades", "Pleiades Seven Sisters", "Star Cluster · Sapphire Glow", MIDNIGHT, "Aurora & Space", 0xFF06112B, 0xFF17459E, 0xFF66BFFF),
        t("spc_jupiter_storm", "Jupiter Great Storm", "Planet · Swirling Ochre & Cream", MERCURY, "Aurora & Space", 0xFF24160E, 0xFF7D4B2B, 0xFFE3B78A),
        t("spc_voyager", "Voyager Deep Space", "Pale Blue Dot · Quiet Cosmos", MIDNIGHT, "Aurora & Space", 0xFF070C17, 0xFF182B47, 0xFF4D88C7),
    )

    val LIQUID_GLASS_SILK: List<AerialCatalog.Background> = listOf(
        t("gls_vision_pro", "Vision Pro Glass", "Apple · Translucent Pearl & Ice", MERCURY, "Liquid Glass & Silk", 0xFF141C29, 0xFF3B5273, 0xFFA6C8F0),
        t("gls_sequoia_dawn", "macOS Sequoia Dawn", "Apple · Golden Pine & Mist", SUNSET, "Liquid Glass & Silk", 0xFF16211F, 0xFF3D6B5E, 0xFFE6A763),
        t("gls_sonoma_horizon", "macOS Sonoma Horizon", "Apple · Vineyard Blue & Gold", WAVES_FADED, "Liquid Glass & Silk", 0xFF102033, 0xFF2E638C, 0xFFE3A864),
        t("gls_ios26_prism", "iOS 26 Liquid Prism", "Apple · Specular Cyan & Violet", RIPPLE, "Liquid Glass & Silk", 0xFF0F1D38, 0xFF2B6EC7, 0xFF9C7AFF),
        t("gls_pearl_opal", "Pearl Opal", "Liquid Glass · Iridescent Silk", MERCURY, "Liquid Glass & Silk", 0xFF1F242E, 0xFF5D6A80, 0xFFD4DEEB),
        t("gls_frosted_glacier", "Frosted Glacier", "Liquid Glass · Arctic Crystal", RIPPLE, "Liquid Glass & Silk", 0xFF0C2233, 0xFF276D96, 0xFF8FD9F5),
        t("gls_obsidian_chrome", "Obsidian Chrome", "Liquid Glass · Polished Dark Metal", MERCURY, "Liquid Glass & Silk", 0xFF090B10, 0xFF222836, 0xFF5A6680),
        t("gls_champagne_gold", "Champagne Gold", "Luxury · Warm Satin Shimmer", WAVES_FADED, "Liquid Glass & Silk", 0xFF211B12, 0xFF6E5938, 0xFFE0C592),
        t("gls_rose_quartz", "Rose Quartz", "Liquid Glass · Soft Blush Crystal", WAVES_FADED, "Liquid Glass & Silk", 0xFF29141E, 0xFF8C4665, 0xFFF2A7C3),
        t("gls_emerald_velvet", "Emerald Velvet", "Luxury · Deep Jewel Green", WAVES, "Liquid Glass & Silk", 0xFF051F16, 0xFF0F6347, 0xFF38C78E),
        t("gls_midnight_sapphire", "Midnight Sapphire", "Luxury · Royal Blue Silk", WAVE_BLUE, "Liquid Glass & Silk", 0xFF050F29, 0xFF12368C, 0xFF3D7BFF),
        t("gls_arctic_mist", "Arctic Mist", "Minimal · Cool Silver & Slate", MERCURY, "Liquid Glass & Silk", 0xFF141C24, 0xFF3A4E63, 0xFF8FA8BF),
        t("gls_titanium_slate", "Titanium Slate", "Pro · Brushed Natural Titanium", MERCURY, "Liquid Glass & Silk", 0xFF17171A, 0xFF42424A, 0xFF8A8A96),
        t("gls_copper_ember", "Copper Ember", "Metallic · Warm Burnished Bronze", SUNSET, "Liquid Glass & Silk", 0xFF24110A, 0xFF7D3A1F, 0xFFE0834F),
        t("gls_lavender_silk", "Lavender Silk", "Pastel · Soft Lilac Ribbon", ULTRAVIOLET, "Liquid Glass & Silk", 0xFF1D1433, 0xFF5C4299, 0xFFB89EFF),
        t("gls_mint_frost", "Mint Frost", "Fresh · Cool Spearmint Glass", DEJAGOO, "Liquid Glass & Silk", 0xFF0A241E, 0xFF227863, 0xFF7AE8C8),
        t("gls_sunset_coral", "Sunset Coral", "Warm · Living Coral & Peach", SUNSET, "Liquid Glass & Silk", 0xFF2B1114, 0xFFA33E45, 0xFFFF967A),
        t("gls_ocean_glass", "Ocean Glass", "Aqua · Deep Turquoise Refraction", RIPPLE, "Liquid Glass & Silk", 0xFF041D26, 0xFF0D667D, 0xFF45D1E6),
        t("gls_jade_mist", "Jade Mist", "Zen · Soft Celadon & Pine", WAVES_FADED, "Liquid Glass & Silk", 0xFF0D211B, 0xFF2B6352, 0xFF7DC4AD),
        t("gls_onyx_mirror", "Onyx Mirror", "Minimal · Deep Piano Black", WAVE_DARK, "Liquid Glass & Silk", 0xFF050608, 0xFF151821, 0xFF32394A),
        t("gls_ivory_cloud", "Ivory Cloud", "Airy · Soft Warm Alabaster", MERCURY, "Liquid Glass & Silk", 0xFF242220, 0xFF6B655E, 0xFFD9D2C7),
        t("gls_cobalt_crystal", "Cobalt Crystal", "Jewel · Vivid Ultramarine Glass", WAVE_BLUE, "Liquid Glass & Silk", 0xFF07133B, 0xFF193EB8, 0xFF578CFF),
        t("gls_amber_honey", "Amber Honey", "Warm · Golden Resin Glow", MOTES, "Liquid Glass & Silk", 0xFF241706, 0xFF825212, 0xFFF2B649),
        t("gls_amethyst_glow", "Amethyst Glow", "Jewel · Deep Plum & Violet", ULTRAVIOLET, "Liquid Glass & Silk", 0xFF1A0A29, 0xFF5C218A, 0xFFB366E6),
        t("gls_silver_mercury", "Silver Mercury", "Liquid Metal · Flowing Chrome", MERCURY, "Liquid Glass & Silk", 0xFF161A21, 0xFF455063, 0xFF9FB0C9),
        t("gls_blush_silk", "Blush Silk", "Soft · Warm Rose & Cream", WAVES_FADED, "Liquid Glass & Silk", 0xFF29171B, 0xFF8A4A5A, 0xFFEBB0BE),
        t("gls_storm_slate", "Storm Slate", "Moody · Deep Atlantic Blue-Grey", WAVE_DARK, "Liquid Glass & Silk", 0xFF0D141F, 0xFF273B54, 0xFF5C7B9E),
        t("gls_prism_aurora", "Prism Aurora", "Spectrum · Soft Rainbow Refraction", RIPPLE, "Liquid Glass & Silk", 0xFF141833, 0xFF2E7A99, 0xFFE67AB8),
    )

    val NATURE_COZY: List<AerialCatalog.Background> = listOf(
        t("nat_kyoto_autumn", "Kyoto Autumn Maple", "Season · Crimson Leaves & Dusk", SUNSET, "Nature & Cozy", 0xFF260C0A, 0xFF8C2B1D, 0xFFE87A38),
        t("nat_rainy_tokyo", "Rainy Window Night", "Cozy · Midnight Rain & Teal", RIPPLE, "Nature & Cozy", 0xFF0A141F, 0xFF1E3E59, 0xFF598FB8),
        t("nat_cozy_fire", "Cozy Fireplace", "Warm · Crackling Hearth Ember", MOTES, "Nature & Cozy", 0xFF240D05, 0xFF8A3210, 0xFFF58B2E),
        t("nat_nordic_fjord", "Nordic Fjord", "Nature · Deep Glacial Teal", WAVES_FADED, "Nature & Cozy", 0xFF091B24, 0xFF1D5266, 0xFF66A8B8),
        t("nat_swiss_alps", "Swiss Alps Dawn", "Mountain · Alpenglow Pink & Ice", WAVES_FADED, "Nature & Cozy", 0xFF181B2E, 0xFF575C8C, 0xFFF0A1A8),
        t("nat_cherry_breeze", "Cherry Blossom Breeze", "Spring · Soft Sakura & Sky", MOTES, "Nature & Cozy", 0xFF241724, 0xFF7D4B6E, 0xFFFFBAD6),
        t("nat_misty_pine", "Misty Pine Forest", "Woodland · Pacific Northwest", WAVES_FADED, "Nature & Cozy", 0xFF0A1A14, 0xFF214D3C, 0xFF619E82),
        t("nat_lavender_field", "Lavender Provence", "Summer · Fragrant Violet Dusk", WAVES_FADED, "Nature & Cozy", 0xFF1B122E, 0xFF573B8C, 0xFFAD8CE6),
        t("nat_santorini", "Santorini Sunset", "Aegean · Whitewash & Deep Azure", SUNSET, "Nature & Cozy", 0xFF0E2142, 0xFF2863A8, 0xFFF5A366),
        t("nat_amalfi_coast", "Amalfi Coast", "Italy · Mediterranean Cobalt & Lemon", RIPPLE, "Nature & Cozy", 0xFF0A233B, 0xFF1F6E9E, 0xFFF0CF65),
        t("nat_sahara_gold", "Sahara Golden Hour", "Desert · Warm Sand Dunes", SUNSET, "Nature & Cozy", 0xFF26170A, 0xFF8C5422, 0xFFEBB463),
        t("nat_tropical_lagoon", "Tropical Lagoon", "Island · Crystal Turquoise Tide", RIPPLE, "Nature & Cozy", 0xFF052429, 0xFF117D8A, 0xFF5EE8E0),
        t("nat_bamboo_grove", "Arashiyama Bamboo", "Zen · Sunlit Emerald Stalks", MOTES, "Nature & Cozy", 0xFF0B2112, 0xFF266B3B, 0xFF7AD687),
        t("nat_biolum_bay", "Bioluminescent Bay", "Night Ocean · Glowing Blue Waves", RIPPLE, "Nature & Cozy", 0xFF040F21, 0xFF0D4482, 0xFF33E0FF),
        t("nat_wheatfield", "Golden Wheatfield", "Countryside · Late Summer Glow", WAVES_FADED, "Nature & Cozy", 0xFF21190A, 0xFF785D22, 0xFFE3C164),
        t("nat_snow_cabin", "Snowfall Cabin", "Winter · Frosty Blue & Hearth", MOTES, "Nature & Cozy", 0xFF0E1929, 0xFF2B496E, 0xFFD99B66),
        t("nat_desert_stars", "Desert Starlight", "Night · Indigo Canyon & Stars", MIDNIGHT, "Nature & Cozy", 0xFF0A0D21, 0xFF263063, 0xFF8599D9),
        t("nat_waterfall", "Waterfall Mist", "Nature · Cool Aqua Spray", RIPPLE, "Nature & Cozy", 0xFF082126, 0xFF1D6B78, 0xFF80DCE6),
        t("nat_volcanic", "Volcanic Obsidian", "Iceland · Black Sand & Lava", WAVE_DARK, "Nature & Cozy", 0xFF140B0A, 0xFF4D1E14, 0xFFE05324),
        t("nat_mossy_temple", "Mossy Forest Temple", "Zen · Deep Moss & Mist", WAVES_FADED, "Nature & Cozy", 0xFF0C1C13, 0xFF2B593B, 0xFF78B385),
        t("nat_autumn_birch", "Autumn Birch", "Forest · Amber & Warm Cream", MOTES, "Nature & Cozy", 0xFF21170C, 0xFF784F21, 0xFFE6B56E),
        t("nat_spring_meadow", "Spring Meadow", "Nature · Fresh Clover & Dew", WAVES_FADED, "Nature & Cozy", 0xFF0F2617, 0xFF337D4A, 0xFF8CE09B),
        t("nat_coastal_fog", "Big Sur Coastal Fog", "Pacific · Soft Slate & Sea", MERCURY, "Nature & Cozy", 0xFF121C24, 0xFF344E61, 0xFF85A6BD),
        t("nat_monsoon", "Monsoon Dusk", "Storm · Deep Indigo Rainclouds", WAVE_DARK, "Nature & Cozy", 0xFF0A101C, 0xFF213654, 0xFF547AA6),
        t("nat_yosemite", "Yosemite Granite", "Valley · Sunset Cliff & Pine", SUNSET, "Nature & Cozy", 0xFF1C1717, 0xFF66483D, 0xFFE0976E),
        t("nat_tuscan_dusk", "Tuscan Dusk", "Italy · Terracotta & Olive Gold", SUNSET, "Nature & Cozy", 0xFF24160F, 0xFF7D482A, 0xFFE3A666),
    )

    val GAMING_WORLDS: List<AerialCatalog.Background> = listOf(
        t("gam_elden_ring", "Elden Ring Erdtree", "Lands Between · Golden Canopy", MOTES, "Gaming Worlds", 0xFF1F1707, 0xFF7A5917, 0xFFF2C85B),
        t("gam_hollow_knight", "Hollow Knight Dirtmouth", "Hallownest · Pale Blue Rain", RIPPLE, "Gaming Worlds", 0xFF09111F, 0xFF213A5E, 0xFF7AA3D9),
        t("gam_balatro_crt", "Balatro CRT Neon", "Roguelike · Swirl Red & Cyan", DEJAGOO, "Gaming Worlds", 0xFF1C0A14, 0xFF1E5E73, 0xFFE63956),
        t("gam_minecraft_day", "Minecraft Overworld", "Sandbox · Emerald Plains & Sky", WAVES_FADED, "Gaming Worlds", 0xFF0E2B19, 0xFF2E8547, 0xFF6EC4F5),
        t("gam_minecraft_end", "Minecraft End Void", "Dimension · Obsidian & Ender Purple", ULTRAVIOLET, "Gaming Worlds", 0xFF11071F, 0xFF471A7A, 0xFFC26BFF),
        t("gam_witcher", "Witcher Kaer Morhen", "Continent · Mountain Mist & Steel", MERCURY, "Gaming Worlds", 0xFF121A21, 0xFF374F61, 0xFF8CA6BA),
        t("gam_skyrim", "Skyrim Sovngarde", "Tamriel · Nordic Aurora & Stars", WAVES, "Gaming Worlds", 0xFF0C142B, 0xFF2D548C, 0xFF7AE8C2),
        t("gam_mass_effect", "Mass Effect Normandy", "Citadel · Sci-Fi Blue & Orange", WAVE_BLUE, "Gaming Worlds", 0xFF081429, 0xFF1D4E8C, 0xFFE67E33),
        t("gam_portal", "Portal Aperture", "Lab · Clean White, Blue & Orange", RIPPLE, "Gaming Worlds", 0xFF0E1D2E, 0xFF1C7AD9, 0xFFFF8026),
        t("gam_halflife", "Half-Life Citadel", "City 17 · Lambda Amber & Steel", MERCURY, "Gaming Worlds", 0xFF171614, 0xFF4A4238, 0xFFE67E22),
        t("gam_bioshock", "BioShock Rapture", "Deep Sea · Art Deco Teal & Gold", RIPPLE, "Gaming Worlds", 0xFF051C1E, 0xFF10595C, 0xFFD9B252),
        t("gam_red_dead", "Red Dead Heartland", "Frontier · Crimson & Prairie Sunset", SUNSET, "Gaming Worlds", 0xFF260B08, 0xFF8C2418, 0xFFF09643),
        t("gam_vice_city", "Vice City Sunset", "Miami · Neon Palm Pink & Gold", SUNSET, "Gaming Worlds", 0xFF240B29, 0xFF99247A, 0xFFFF964D),
        t("gam_death_stranding", "Death Stranding Beach", "Chiral · Nordic Moss & Mist", MERCURY, "Gaming Worlds", 0xFF101717, 0xFF324745, 0xFF87A39F),
        t("gam_dark_souls", "Dark Souls Bonfire", "Lordran · Kindled Flame & Ash", MOTES, "Gaming Worlds", 0xFF1C0C06, 0xFF732E12, 0xFFF28B30),
        t("gam_colossus", "Shadow of the Colossus", "Forbidden Land · Pale Mist & Gold", WAVES_FADED, "Gaming Worlds", 0xFF1A1C19, 0xFF52594E, 0xFFC2C9B6),
        t("gam_celeste", "Celeste Summit", "Mountain · Aurora Pink & Indigo", ULTRAVIOLET, "Gaming Worlds", 0xFF170D2E, 0xFF4B2B85, 0xFFFF75B5),
        t("gam_hades", "Hades Underworld", "Tartarus · Stygian Crimson & Jade", WAVE_DARK, "Gaming Worlds", 0xFF24070C, 0xFF851728, 0xFF34D99E),
        t("gam_ori_tree", "Ori Spirit Tree", "Nibel · Luminous Cyan & Violet", MOTES, "Gaming Worlds", 0xFF09142B, 0xFF1E529E, 0xFF7DF0FF),
        t("gam_subnautica", "Subnautica Safe Shallows", "4546B · Coral Turquoise Reef", RIPPLE, "Gaming Worlds", 0xFF05242B, 0xFF107A8C, 0xFF63EBDF),
        t("gam_nms_atlas", "No Man's Sky Atlas", "Galaxy · Vivid Coral & Cyan", SUNSET, "Gaming Worlds", 0xFF240E1A, 0xFF8F294D, 0xFF42D6E6),
        t("gam_destiny", "Destiny Traveler", "Last City · Celestial White & Blue", MIDNIGHT, "Gaming Worlds", 0xFF0D182B, 0xFF2C5085, 0xFFB8D9FA),
        t("gam_silksong", "Silksong Lace", "Pharloom · Crimson Silk & Ivory", WAVE_DARK, "Gaming Worlds", 0xFF240A10, 0xFF851E32, 0xFFF0D4D9),
        t("gam_bloodborne", "Bloodborne Yharnam", "Nightmare · Pale Moon & Indigo", MIDNIGHT, "Gaming Worlds", 0xFF0D0C17, 0xFF2B284A, 0xFF8580B8),
        t("gam_tsushima_gold", "Tsushima Golden Forest", "Iki Island · Amber Leaves & Mist", MOTES, "Gaming Worlds", 0xFF241A08, 0xFF855D19, 0xFFF2C14E),
        t("gam_control", "Control Oldest House", "FBC · Brutalist Concrete & Hiss Red", WAVE_DARK, "Gaming Worlds", 0xFF141214, 0xFF54181E, 0xFFE0313F),
    )

    val ALL_EXTRA_DYNAMIC: List<AerialCatalog.Background> by lazy {
        PLAYSTATION_EXTRA + XBOX_EXTRA + NINTENDO_RETRO + ANIME_CYBERPUNK + AURORA_SPACE + LIQUID_GLASS_SILK + NATURE_COZY + GAMING_WORLDS
    }
}
