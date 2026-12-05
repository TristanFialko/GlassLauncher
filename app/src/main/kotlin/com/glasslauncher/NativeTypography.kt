package com.glasslauncher

import android.content.res.AssetManager
import android.graphics.Typeface
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * OS-wide dynamic typography engine:
 * - 26 bundled multi-weight font families + automatic custom .ttf/.otf drop-in from /sdcard/Download/GlassFonts/
 * - Per-font optical cap-height normalization so every font renders at the same clean visual size
 * - Apple tvOS 9-step Text Size scale + Bold Text toggle propagated live across every view
 */
object NativeTypography {
    data class FontOption(
        val id: String,
        val label: String,
        val category: String,
        val regularAsset: String,
        val mediumAsset: String,
        val semiboldAsset: String,
        val boldAsset: String,
        val opticalScale: Float = 1.0f,
        val customFilePath: String? = null,
    )

    val TEXT_SIZE_SCALES = floatArrayOf(0.84f, 0.90f, 0.95f, 1.00f, 1.06f, 1.12f, 1.18f, 1.24f, 1.32f)
    val TEXT_SIZE_LABELS = arrayOf("Tiny", "Small", "Compact", "Default", "Medium", "Large", "Extra Large", "Huge", "Max")

    private val BUNDLED_FONTS: List<FontOption> = listOf(
        FontOption("sf_pro", "Apple SF Pro", "System", "fonts/SF-Pro-Text-Regular.otf", "fonts/SF-Pro-Text-Medium.otf", "fonts/SF-Pro-Text-Semibold.otf", "fonts/SF-Pro-Text-Bold.otf", 1.00f),
        FontOption("gta6_vice", "Vice Condensed (Barlow)", "GTA / Condensed", "fonts/barlowcond_regular.ttf", "fonts/barlowcond_medium.ttf", "fonts/barlowcond_semibold.ttf", "fonts/barlowcond_bold.ttf", 1.12f),
        FontOption("gta_classic", "GTA Tall (Oswald)", "GTA / Condensed", "fonts/oswald_regular.ttf", "fonts/oswald_medium.ttf", "fonts/oswald_semibold.ttf", "fonts/oswald_bold.ttf", 1.06f),
        FontOption("saira_cond", "Saira Condensed", "GTA / Condensed", "fonts/saira_regular.ttf", "fonts/saira_medium.ttf", "fonts/saira_semibold.ttf", "fonts/saira_bold.ttf", 1.10f),
        FontOption("big_shoulders", "Big Shoulders Display", "GTA / Condensed", "fonts/bigshoulders_regular.ttf", "fonts/bigshoulders_medium.ttf", "fonts/bigshoulders_semibold.ttf", "fonts/bigshoulders_bold.ttf", 1.18f),
        FontOption("archivo_narrow", "Archivo Narrow", "GTA / Condensed", "fonts/archivo_regular.ttf", "fonts/archivo_medium.ttf", "fonts/archivo_semibold.ttf", "fonts/archivo_bold.ttf", 1.08f),
        FontOption("teko_display", "Teko Display", "GTA / Condensed", "fonts/teko_regular.ttf", "fonts/teko_medium.ttf", "fonts/teko_semibold.ttf", "fonts/teko_bold.ttf", 1.24f),
        FontOption("cinema_poster", "Antonio Tall", "GTA / Condensed", "fonts/antonio_regular.ttf", "fonts/antonio_medium.ttf", "fonts/antonio_semibold.ttf", "fonts/antonio_bold.ttf", 1.08f),
        FontOption("ps5_sst", "PlayStation 5 (Jakarta)", "Console / Modern", "fonts/jakarta_regular.ttf", "fonts/jakarta_medium.ttf", "fonts/jakarta_semibold.ttf", "fonts/jakarta_bold.ttf", 0.98f),
        FontOption("inter_ui", "Inter UI", "Console / Modern", "fonts/inter_regular.ttf", "fonts/inter_medium.ttf", "fonts/inter_semibold.ttf", "fonts/inter_bold.ttf", 0.98f),
        FontOption("dm_sans", "DM Sans", "Console / Modern", "fonts/dmsans_regular.ttf", "fonts/dmsans_medium.ttf", "fonts/dmsans_semibold.ttf", "fonts/dmsans_bold.ttf", 1.00f),
        FontOption("montserrat", "Montserrat", "Console / Modern", "fonts/montserrat_regular.ttf", "fonts/montserrat_medium.ttf", "fonts/montserrat_semibold.ttf", "fonts/montserrat_bold.ttf", 0.95f),
        FontOption("poppins", "Poppins", "Console / Modern", "fonts/poppins_regular.ttf", "fonts/poppins_medium.ttf", "fonts/poppins_semibold.ttf", "fonts/poppins_bold.ttf", 0.96f),
        FontOption("modern_round", "Outfit Rounded", "Console / Modern", "fonts/outfit_regular.ttf", "fonts/outfit_medium.ttf", "fonts/outfit_semibold.ttf", "fonts/outfit_bold.ttf", 1.01f),
        FontOption("rubik", "Rubik", "Console / Modern", "fonts/rubik_regular.ttf", "fonts/rubik_medium.ttf", "fonts/rubik_semibold.ttf", "fonts/rubik_bold.ttf", 0.98f),
        FontOption("lexend", "Lexend Clean", "Console / Modern", "fonts/lexend_regular.ttf", "fonts/lexend_medium.ttf", "fonts/lexend_semibold.ttf", "fonts/lexend_bold.ttf", 0.97f),
        FontOption("nunito", "Nunito Soft", "Console / Modern", "fonts/nunito_regular.ttf", "fonts/nunito_medium.ttf", "fonts/nunito_semibold.ttf", "fonts/nunito_bold.ttf", 1.01f),
        FontOption("cyber_hud", "Cyberpunk HUD (Rajdhani)", "Gaming / Sci-Fi", "fonts/rajdhani_regular.ttf", "fonts/rajdhani_medium.ttf", "fonts/rajdhani_semibold.ttf", "fonts/rajdhani_bold.ttf", 1.12f),
        FontOption("chakra_petch", "Chakra Petch", "Gaming / Sci-Fi", "fonts/chakra_regular.ttf", "fonts/chakra_medium.ttf", "fonts/chakra_semibold.ttf", "fonts/chakra_bold.ttf", 1.00f),
        FontOption("kanit", "Kanit Sport", "Gaming / Sci-Fi", "fonts/kanit_regular.ttf", "fonts/kanit_medium.ttf", "fonts/kanit_semibold.ttf", "fonts/kanit_bold.ttf", 1.02f),
        FontOption("exo2", "Exo 2 Sci-Fi", "Gaming / Sci-Fi", "fonts/exo2_regular.ttf", "fonts/exo2_medium.ttf", "fonts/exo2_semibold.ttf", "fonts/exo2_bold.ttf", 1.00f),
        FontOption("space_tech", "Space Grotesk", "Gaming / Sci-Fi", "fonts/space_regular.ttf", "fonts/space_medium.ttf", "fonts/space_semibold.ttf", "fonts/space_bold.ttf", 1.00f),
        FontOption("editorial_serif", "Editorial Serif (Lora)", "Serif / Cinema", "fonts/lora_regular.ttf", "fonts/lora_medium.ttf", "fonts/lora_semibold.ttf", "fonts/lora_bold.ttf", 1.00f),
        FontOption("playfair", "Playfair Display", "Serif / Cinema", "fonts/playfair_regular.ttf", "fonts/playfair_medium.ttf", "fonts/playfair_semibold.ttf", "fonts/playfair_bold.ttf", 1.00f),
        FontOption("cinzel", "Cinzel Roman", "Serif / Cinema", "fonts/cinzel_regular.ttf", "fonts/cinzel_medium.ttf", "fonts/cinzel_semibold.ttf", "fonts/cinzel_bold.ttf", 0.94f),
        FontOption("terminal_mono", "JetBrains Mono", "Monospace", "fonts/jbmono_regular.ttf", "fonts/jbmono_medium.ttf", "fonts/jbmono_semibold.ttf", "fonts/jbmono_bold.ttf", 0.92f),
    )

    @Volatile var activeId: String = "sf_pro"
        private set
    @Volatile var boldText: Boolean = false
        private set
    @Volatile var textSizeStep: Int = 3 // index into TEXT_SIZE_SCALES (3 = 1.00x Default)
        private set

    private var loadedId: String? = null
    private var regularFace: Typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    private var mediumFace: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private var semiboldFace: Typeface = Typeface.create("sans-serif", Typeface.BOLD)
    private var boldFace: Typeface = Typeface.create("sans-serif", Typeface.BOLD)
    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    private val previewCache = ConcurrentHashMap<String, Typeface>()

    val FONTS: List<FontOption>
        get() {
            val customDir = File("/sdcard/Download/GlassFonts")
            val customFiles = if (customDir.isDirectory) {
                customDir.listFiles { f ->
                    f.isFile && (f.name.endsWith(".ttf", true) || f.name.endsWith(".otf", true))
                }?.sortedBy { it.name.lowercase() } ?: emptyList()
            } else emptyList()
            if (customFiles.isEmpty()) return BUNDLED_FONTS
            val extras = customFiles.map { f ->
                val clean = f.nameWithoutExtension.replace(Regex("[-_]+"), " ").trim()
                FontOption(
                    id = "custom_${f.name.lowercase()}",
                    label = clean.ifBlank { f.nameWithoutExtension },
                    category = "Custom Font",
                    regularAsset = "",
                    mediumAsset = "",
                    semiboldAsset = "",
                    boldAsset = "",
                    opticalScale = 1.04f,
                    customFilePath = f.absolutePath,
                )
            }
            return extras + BUNDLED_FONTS
        }

    val regular: Typeface get() = if (boldText) semiboldFace else regularFace
    val medium: Typeface get() = if (boldText) boldFace else mediumFace
    val semibold: Typeface get() = if (boldText) boldFace else semiboldFace
    val bold: Typeface get() = boldFace

    fun activeFont(): FontOption = FONTS.firstOrNull { it.id == activeId } ?: BUNDLED_FONTS.first()
    fun activeLabel(): String = activeFont().label
    fun textSizeLabel(): String = TEXT_SIZE_LABELS[textSizeStep.coerceIn(0, TEXT_SIZE_LABELS.lastIndex)]

    /** Optical + user Dynamic Type scaled pixel size so every font has uniform cap-height across the OS. */
    fun sp(basePx: Float): Float = basePx * activeFont().opticalScale * TEXT_SIZE_SCALES[textSizeStep.coerceIn(0, TEXT_SIZE_SCALES.lastIndex)]

    /** Optical-only scaled pixel size (uniform across fonts even for fixed-height badges). */
    fun optical(basePx: Float): Float = basePx * activeFont().opticalScale

    fun addListener(listener: () -> Unit) {
        listeners.add(listener)
    }

    private fun notifyAllListeners() {
        for (cb in listeners) {
            try { cb() } catch (_: Throwable) {}
        }
    }

    fun previewTypeface(assets: AssetManager, option: FontOption): Typeface {
        previewCache[option.id]?.let { return it }
        val tf = try {
            if (option.customFilePath != null) Typeface.createFromFile(option.customFilePath)
            else Typeface.createFromAsset(assets, option.semiboldAsset)
        } catch (_: Throwable) {
            Typeface.DEFAULT_BOLD
        }
        previewCache[option.id] = tf
        return tf
    }

    @Synchronized fun load(assets: AssetManager, fontId: String = activeId) {
        val option = FONTS.firstOrNull { it.id == fontId } ?: BUNDLED_FONTS.first()
        if (loadedId == option.id) return
        try {
            if (option.customFilePath != null) {
                val base = Typeface.createFromFile(option.customFilePath)
                regularFace = base
                mediumFace = base
                semiboldFace = Typeface.create(base, Typeface.BOLD)
                boldFace = Typeface.create(base, Typeface.BOLD)
            } else {
                regularFace = Typeface.createFromAsset(assets, option.regularAsset)
                mediumFace = Typeface.createFromAsset(assets, option.mediumAsset)
                semiboldFace = Typeface.createFromAsset(assets, option.semiboldAsset)
                boldFace = Typeface.createFromAsset(assets, option.boldAsset)
            }
            activeId = option.id
            loadedId = option.id
            notifyAllListeners()
        } catch (_: Throwable) {
            if (option.id != "sf_pro") load(assets, "sf_pro")
        }
    }

    fun setBoldText(enabled: Boolean) {
        if (boldText == enabled) return
        boldText = enabled
        notifyAllListeners()
    }

    fun setTextSizeStep(step: Int) {
        val clamped = step.coerceIn(0, TEXT_SIZE_SCALES.lastIndex)
        if (textSizeStep == clamped) return
        textSizeStep = clamped
        notifyAllListeners()
    }
}
