package com.glasslauncher

import android.content.res.AssetManager
import android.graphics.Typeface

/** Shared bundled typefaces. Loaded once before any of the native Views are constructed. */
object NativeTypography {
    private var loaded = false
    private var regularFace: Typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    private var mediumFace: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private var semiboldFace: Typeface = Typeface.create("sans-serif", Typeface.BOLD)
    private var boldFace: Typeface = Typeface.create("sans-serif", Typeface.BOLD)

    val regular: Typeface get() = regularFace
    val medium: Typeface get() = mediumFace
    val semibold: Typeface get() = semiboldFace
    val bold: Typeface get() = boldFace

    @Synchronized fun load(assets: AssetManager) {
        if (loaded) return
        regularFace = Typeface.createFromAsset(assets, "fonts/SF-Pro-Text-Regular.otf")
        mediumFace = Typeface.createFromAsset(assets, "fonts/SF-Pro-Text-Medium.otf")
        semiboldFace = Typeface.createFromAsset(assets, "fonts/SF-Pro-Text-Semibold.otf")
        boldFace = Typeface.createFromAsset(assets, "fonts/SF-Pro-Text-Bold.otf")
        loaded = true
    }
}
