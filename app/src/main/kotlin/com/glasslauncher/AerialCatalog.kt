package com.glasslauncher

/** Official Apple TV 1080p H.264 Aerial video streams and ambient glass fallback. */
object AerialCatalog {
    data class Background(
        val id: String,
        val title: String,
        val subtitle: String,
        val videoUrl: String?,
    )

    val ITEMS = listOf(
        Background(
            id = "aerial_dubai",
            title = "Aerial · Dubai",
            subtitle = "Official Apple TV 1080p Aerial video",
            videoUrl = "http://sylvan.apple.com/Videos/comp_DB_D011_C010_PSNK_DENOISE_v19_SDR_PS_20180914_SDR_2K_AVC.mov",
        ),
        Background(
            id = "aerial_cali",
            title = "Aerial · California Coast",
            subtitle = "Official Apple TV 1080p Aerial video",
            videoUrl = "http://sylvan.apple.com/Videos/comp_A114_C001_0305OT_v10_SDR_FINAL_22062018_SDR_2K_AVC.mov",
        ),
        Background(
            id = "aerial_greenland",
            title = "Aerial · Greenland",
            subtitle = "Official Apple TV 1080p Aerial video",
            videoUrl = "http://sylvan.apple.com/Videos/comp_GL_G004_C010_PSNK_v04_SDR_PS_FINAL_20180709_SDR_2K_AVC.mov",
        ),
        Background(
            id = "aerial_nyc",
            title = "Aerial · New York",
            subtitle = "Official Apple TV 1080p Aerial video",
            videoUrl = "http://sylvan.apple.com/Videos/comp_N008_C003_PS_v01_SDR_PS_20180925_SDR_2K_AVC.mov",
        ),
        Background(
            id = "ambient_glass",
            title = "Liquid Glass Ambient",
            subtitle = "Deep tvOS gradient backdrop",
            videoUrl = null,
        ),
    )

    fun byId(id: String?): Background = ITEMS.firstOrNull { it.id == id } ?: ITEMS.first()
}
