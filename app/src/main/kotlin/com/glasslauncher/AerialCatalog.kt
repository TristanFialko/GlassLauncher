package com.glasslauncher

/** Curated Apple TV-style Aerial video streams and static wallpapers. */
object AerialCatalog {
    data class Background(
        val id: String,
        val title: String,
        val subtitle: String,
        val videoUrl: String?,
    )

    val ITEMS = listOf(
        Background(
            id = "aerial_coast",
            title = "Aerial · California Coast",
            subtitle = "Looping Apple TV-style coastal aerial video",
            videoUrl = "https://sylvan.apple.com/Aerials/2x/Videos/comp_GL_G004_C010_PSNK_v04_SDR_PS_FINAL_20180709_F0F8_H264_1080p.mov",
        ),
        Background(
            id = "aerial_dubai",
            title = "Aerial · Dubai Marina",
            subtitle = "Looping twilight skyline aerial video",
            videoUrl = "https://sylvan.apple.com/Aerials/2x/Videos/comp_DB_D001_C005_COMP_PSNK_v12_SDR_PS_20180912_SDR_2K_AVC.mov",
        ),
        Background(
            id = "aerial_liwa",
            title = "Aerial · Liwa Desert",
            subtitle = "Looping golden dunes aerial video",
            videoUrl = "https://sylvan.apple.com/Aerials/2x/Videos/comp_LW_L001_C006_PSNK_DENOISE_v02_SDR_PS_FINAL_20180709_SDR_2K_AVC.mov",
        ),
        Background(
            id = "aerial_space",
            title = "Aerial · Earth from Orbit",
            subtitle = "Looping ISS orbital horizon video",
            videoUrl = "https://sylvan.apple.com/Aerials/2x/Videos/comp_A001_C001_120530_v04_SDR_FINAL_20180709_SDR_2K_AVC.mov",
        ),
        Background(
            id = "mojave",
            title = "Mojave Dynamic",
            subtitle = "Built-in crisp Light & Dark desert wallpaper",
            videoUrl = null,
        ),
    )

    fun byId(id: String?): Background = ITEMS.firstOrNull { it.id == id } ?: ITEMS.last()
}
