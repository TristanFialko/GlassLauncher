package com.glasslauncher

import android.content.res.AssetManager
import android.graphics.Typeface
import java.util.concurrent.CopyOnWriteArrayList

/**
 * OS-wide dynamic typography engine. Supports live switching across 10 curated multi-weight
 * font families (including GTA 6 Vice Condensed matching Rockstar's UI prompt typography)
 * with instant propagation to every view and overlay.
 */
object NativeTypography {
    data class FontOption(
        val id: String,
        val label: String,
        val regularAsset: String,
        val mediumAsset: String,
        val semiboldAsset: String,
        val boldAsset: String,
    )

    val FONTS: List<FontOption> = listOf(
        FontOption(
            "sf_pro", "Apple SF Pro",
            "fonts/SF-Pro-Text-Regular.otf", "fonts/SF-Pro-Text-Medium.otf",
            "fonts/SF-Pro-Text-Semibold.otf", "fonts/SF-Pro-Text-Bold.otf",
        ),
        FontOption(
            "gta6_vice", "GTA 6 Vice",
            "fonts/barlowcond_regular.ttf", "fonts/barlowcond_medium.ttf",
            "fonts/barlowcond_semibold.ttf", "fonts/barlowcond_bold.ttf",
        ),
        FontOption(
            "gta_classic", "GTA Condensed (Oswald)",
            "fonts/oswald_regular.ttf", "fonts/oswald_medium.ttf",
            "fonts/oswald_semibold.ttf", "fonts/oswald_bold.ttf",
        ),
        FontOption(
            "ps5_sst", "PlayStation 5 (Jakarta)",
            "fonts/jakarta_regular.ttf", "fonts/jakarta_medium.ttf",
            "fonts/jakarta_semibold.ttf", "fonts/jakarta_bold.ttf",
        ),
        FontOption(
            "cyber_hud", "Cyberpunk HUD (Rajdhani)",
            "fonts/rajdhani_regular.ttf", "fonts/rajdhani_medium.ttf",
            "fonts/rajdhani_semibold.ttf", "fonts/rajdhani_bold.ttf",
        ),
        FontOption(
            "space_tech", "Space Grotesk",
            "fonts/space_regular.ttf", "fonts/space_medium.ttf",
            "fonts/space_semibold.ttf", "fonts/space_bold.ttf",
        ),
        FontOption(
            "modern_round", "Outfit Rounded",
            "fonts/outfit_regular.ttf", "fonts/outfit_medium.ttf",
            "fonts/outfit_semibold.ttf", "fonts/outfit_bold.ttf",
        ),
        FontOption(
            "cinema_poster", "Cinema Tall (Antonio)",
            "fonts/antonio_regular.ttf", "fonts/antonio_medium.ttf",
            "fonts/antonio_semibold.ttf", "fonts/antonio_bold.ttf",
        ),
        FontOption(
            "editorial_serif", "Editorial Serif (Lora)",
            "fonts/lora_regular.ttf", "fonts/lora_medium.ttf",
            "fonts/lora_semibold.ttf", "fonts/lora_bold.ttf",
        ),
        FontOption(
            "terminal_mono", "JetBrains Mono",
            "fonts/jbmono_regular.ttf", "fonts/jbmono_medium.ttf",
            "fonts/jbmono_semibold.ttf", "fonts/jbmono_bold.ttf",
        ),
    )

    @Volatile var activeId: String = "sf_pro"
        private set

    private var loadedId: String? = null
    private var regularFace: Typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    private var mediumFace: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private var semiboldFace: Typeface = Typeface.create("sans-serif", Typeface.BOLD)
    private var boldFace: Typeface = Typeface.create("sans-serif", Typeface.BOLD)
    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    val regular: Typeface get() = regularFace
    val medium: Typeface get() = mediumFace
    val semibold: Typeface get() = semiboldFace
    val bold: Typeface get() = boldFace

    fun activeFont(): FontOption = FONTS.firstOrNull { it.id == activeId } ?: FONTS.first()
    fun activeLabel(): String = activeFont().label

    fun addListener(listener: () -> Unit) {
        listeners.add(listener)
    }

    @Synchronized fun load(assets: AssetManager, fontId: String = activeId) {
        val option = FONTS.firstOrNull { it.id == fontId } ?: FONTS.first()
        if (loadedId == option.id) return
        try {
            regularFace = Typeface.createFromAsset(assets, option.regularAsset)
            mediumFace = Typeface.createFromAsset(assets, option.mediumAsset)
            semiboldFace = Typeface.createFromAsset(assets, option.semiboldAsset)
            boldFace = Typeface.createFromAsset(assets, option.boldAsset)
            activeId = option.id
            loadedId = option.id
            for (cb in listeners) {
                try { cb() } catch (_: Throwable) {}
            }
        } catch (_: Throwable) {
            if (option.id != "sf_pro") load(assets, "sf_pro")
        }
    }

    fun cycle(assets: AssetManager): FontOption {
        val idx = FONTS.indexOfFirst { it.id == activeId }.coerceAtLeast(0)
        val next = FONTS[(idx + 1) % FONTS.size]
        load(assets, next.id)
        return next
    }
}
