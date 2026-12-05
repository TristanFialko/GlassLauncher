package com.glasslauncher

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.KeyEvent
import android.view.View
import com.example.liquidglass.GlassMaterial
import com.example.liquidglass.LiquidGlassView

/** Apple tvOS-style Settings: large Liquid Glass emblem on left, floating capsule pills on right. */
class TvOsSettingsView(
    context: Context,
    private val home: NativeHomeView,
    private val onClose: () -> Unit,
    private val onAction: (String, String) -> Unit,
) : LiquidGlassView(context) {
    companion object {
        const val W = 1920f
        const val H = 1080f
        val CATEGORIES = arrayOf(
            "Appearance & Glass",
            "Wallpapers & Themes",
            "Audio & Sound Packs",
            "Profiles & Accounts",
            "Controller & Input",
            "Network & Bluetooth",
            "Apps & Home",
            "System & About",
        )
        private val OPTIONS = arrayOf(
            arrayOf(
                "Appearance Mode",
                "Glass Style",
                "Icon Style",
                "System Font",
                "Text Size",
                "Bold Text",
                "Liquid Glass Intensity",
                "Animation Speed",
                "Reduce Transparency",
                "Top Shelf Movies & Series",
                "TMDB API Key",
                "Hero Trailer Previews",
            ),
            arrayOf("Choose Aerials, PS & Xbox Themes", "Giant Liquid Glass Clock", "Screensaver Timeout", "Choose Local Screensaver Video", "Reset Screensaver to Aerial"),
            arrayOf("Choose Sound Pack", "UI Sound Volume", "Android Sound Settings"),
            arrayOf("Who's Watching?", "Add New Profile", "Manage Profiles & Avatars"),
            arrayOf("OS-Wide DS4 / DualSense Service", "Controller Shortcuts Guide"),
            arrayOf("Wi-Fi / Ethernet Settings", "Bluetooth Devices"),
            arrayOf("Open All Apps Library", "Auto-Update Direct APKs", "Android App Settings", "Reset Home Layout"),
            arrayOf("About Glass OS", "Device Information", "Date & Time"),
        )
        private val SECTION_HEADERS: Array<Map<Int, String>> = arrayOf(
            mapOf(0 to "APPEARANCE", 3 to "TEXT & TYPOGRAPHY", 6 to "GLASS & MOTION", 9 to "TOP SHELF HERO"),
            mapOf(0 to "BACKGROUNDS", 1 to "SCREENSAVER"),
            mapOf(0 to "SOUND PACKS", 2 to "SYSTEM AUDIO"),
            mapOf(0 to "PROFILES"),
            mapOf(0 to "GAMEPAD & INPUT"),
            mapOf(0 to "CONNECTIVITY"),
            mapOf(0 to "APPS & UPDATES", 2 to "HOME LAYOUT"),
            mapOf(0 to "SYSTEM"),
        )
        private const val AERIAL_COLS = 3
        private const val AERIAL_ROWS = 3
    }

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.8f }
    private val title = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = NativeTypography.semibold; textSize = 36f; textAlign = Paint.Align.CENTER }
    private val body = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = NativeTypography.semibold; textSize = 25f }
    private val chev = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = NativeTypography.medium; textSize = 28f; textAlign = Paint.Align.RIGHT }
    private val hint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = NativeTypography.regular; textSize = 20f }
    init {
        NativeTypography.addListener {
            title.typeface = NativeTypography.semibold
            body.typeface = NativeTypography.semibold
            chev.typeface = NativeTypography.medium
            hint.typeface = NativeTypography.regular
            cardLabel.typeface = NativeTypography.semibold
            subTitle.typeface = NativeTypography.regular
            postInvalidate()
        }
    }
    private val rect = RectF()
    private var category = 0
    private var option = 0
    private var pane = 0
    private var dark = true
    private var aerialPreview = false
    private var aerialCatIndex = 0
    private var aerialFocusInCats = false
    private var aerialIndex = 0
    private var aerialScrollRow = 0
    private var aerialPreviewId: String? = null
    private val aerialPreviewDebounce = Runnable {
        aerialPreviewId?.let { id -> onAction("Wallpaper", "Preview:$id") }
    }
    var liveVideoProvider: (() -> android.view.TextureView?)? = null
    var liveVideoReadyProvider: (() -> String?)? = null
    var onPrefetchThemes: ((List<String>) -> Unit)? = null
    private val thumbCache = android.util.LruCache<String, android.graphics.Bitmap>(140)
    private val thumbLoading = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val bundledThumbMissing = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val thumbPool = java.util.concurrent.Executors.newFixedThreadPool(4)
    private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private var liveCardFrame: android.graphics.Bitmap? = null
    private var liveCardFrameId: String? = null
    private val liveCardTick = object : Runnable {
        override fun run() {
            if (!aerialPreview || visibility != View.VISIBLE) return
            val expectedId = aerialPreviewId
            val readyId = liveVideoReadyProvider?.invoke()
            val tv = liveVideoProvider?.invoke()
            if (expectedId != null && readyId == expectedId && tv != null && tv.isAvailable && tv.visibility == View.VISIBLE) {
                try {
                    val bmp = tv.getBitmap(384, 216)
                    if (bmp != null) {
                        liveCardFrame?.recycle()
                        liveCardFrame = bmp
                        liveCardFrameId = expectedId
                        invalidate()
                    }
                } catch (_: Throwable) {}
            } else if (liveCardFrameId != null && liveCardFrameId != expectedId) {
                liveCardFrameId = null
                invalidate()
            }
            postDelayed(this, 50L) // ~20fps smooth live video preview inside the focused card
        }
    }

    /** Instant 0ms synchronous decode for pre-bundled theme thumbnails in assets/theme_thumbs/. */
    private fun loadBundledThumbSync(id: String): android.graphics.Bitmap? {
        if (bundledThumbMissing.contains(id)) return null
        val candidates = if (id.startsWith("apple_aerial_")) {
            val uuid = id.removePrefix("apple_aerial_")
            arrayOf("theme_thumbs/$id.jpg", "theme_thumbs/${uuid.uppercase(java.util.Locale.ROOT)}.jpg", "theme_thumbs/${uuid.lowercase(java.util.Locale.ROOT)}.jpg")
        } else {
            arrayOf("theme_thumbs/$id.jpg")
        }
        for (assetPath in candidates) {
            try {
                context.assets.open(assetPath).use { stream ->
                    android.graphics.BitmapFactory.decodeStream(stream)?.let {
                        thumbCache.put(id, it)
                        return it
                    }
                }
            } catch (_: Throwable) {}
        }
        bundledThumbMissing.add(id)
        return null
    }

    private fun requestThemeThumb(item: AerialCatalog.Background): android.graphics.Bitmap? {
        thumbCache.get(item.id)?.let { return it }
        loadBundledThumbSync(item.id)?.let { return it }
        val url = item.videoUrl ?: return null
        if (!thumbLoading.add(item.id)) return null
        thumbPool.execute {
            var bmp: android.graphics.Bitmap? = null
            val dir = java.io.File(context.cacheDir, "theme_thumbs").apply { mkdirs() }
            val file = java.io.File(dir, "${item.id}.jpg")
            try {
                if (file.exists() && file.length() > 1024L) {
                    bmp = android.graphics.BitmapFactory.decodeFile(file.absolutePath)
                }
                if (bmp == null) {
                    val mmr = android.media.MediaMetadataRetriever()
                    try {
                        mmr.setDataSource(url, emptyMap())
                        val raw = mmr.getFrameAtTime(2_000_000L, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                            ?: mmr.getFrameAtTime(0L)
                        if (raw != null) {
                            bmp = android.graphics.Bitmap.createScaledBitmap(raw, 320, 180, true)
                            if (bmp !== raw) raw.recycle()
                            try { file.outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 80, it) } } catch (_: Throwable) {}
                        }
                    } finally {
                        try { mmr.release() } catch (_: Throwable) {}
                    }
                }
            } catch (_: Throwable) {
            } finally {
                thumbLoading.remove(item.id)
            }
            if (bmp != null) {
                thumbCache.put(item.id, bmp)
                post { invalidate() }
            }
        }
        return null
    }

    /** Called immediately on the exact frame TextureView latches 2+ real GPU frames for [id]. */
    fun notifyLiveFrameReady(id: String) {
        if (!aerialPreview || visibility != View.VISIBLE || id != aerialPreviewId) return
        val tv = liveVideoProvider?.invoke() ?: return
        if (!tv.isAvailable || tv.visibility != View.VISIBLE) return
        try {
            val bmp = tv.getBitmap(384, 216)
            if (bmp != null) {
                liveCardFrame?.recycle()
                liveCardFrame = bmp
                liveCardFrameId = id
                invalidate()
            }
        } catch (_: Throwable) {}
    }

    private fun prefetchVisibleThemes() {
        val cat = AerialCatalog.CATEGORIES.getOrNull(aerialCatIndex) ?: return
        val items = AerialCatalog.byCategory(cat)
        val start = aerialScrollRow * AERIAL_COLS
        val end = minOf(items.size, start + AERIAL_COLS * AERIAL_ROWS)
        // Prioritize immediate D-pad neighbors of aerialIndex first, then remaining visible cards
        val orderedIdx = LinkedHashSet<Int>()
        for (delta in intArrayOf(1, -1, AERIAL_COLS, -AERIAL_COLS)) {
            val n = aerialIndex + delta
            if (n in start until end) orderedIdx.add(n)
        }
        for (i in start until end) orderedIdx.add(i)
        val urls = orderedIdx.mapNotNull { items.getOrNull(it)?.videoUrl }.distinct()
        if (urls.isNotEmpty()) onPrefetchThemes?.invoke(urls)
    }
    private val cardLabel = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = NativeTypography.semibold; textSize = 21f; textAlign = Paint.Align.CENTER
    }
    private val subTitle = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = NativeTypography.regular; textSize = 22f; textAlign = Paint.Align.CENTER
    }
    private var openAmt = 0f
    private var openAnim: ValueAnimator? = null
    private var subPage: String? = null // null, "soundpacks", "shortcuts"
    private var soundPackCat = 0
    private var soundPackSel = 0
    private var soundPackFocusInCats = false
    private var fontSel = 0
    private val fontPreviewPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val soundPackCats = arrayOf("All", "PlayStation", "Xbox", "Nintendo", "Games", "Modern OS", "PC / Handheld", "System")

    private fun filteredSoundPacks(): List<SoundPackSynthesizer.Pack> {
        val cat = soundPackCats[soundPackCat]
        return if (cat == "All") SoundPackSynthesizer.PACKS else SoundPackSynthesizer.PACKS.filter { it.family == cat }
    }
    private var paneSlide = 0f
    private var paneAnim: ValueAnimator? = null
    private var focusGlideY = 188f
    var activeSoundPackProvider: (() -> String)? = null
    var statusProvider: ((Int, Int) -> String?)? = null

    private fun animatePane(to: Float) {
        paneAnim?.cancel()
        paneAnim = ValueAnimator.ofFloat(paneSlide, to).apply {
            duration = GlassMotion.dur(240L)
            interpolator = NativeHomeView.EASE
            addUpdateListener { paneSlide = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    init {
        isFocusable = true; isFocusableInTouchMode = true
        setBackgroundColor(Color.TRANSPARENT)
        material = GlassMaterial.CLEAR
        enableBackdropBlur = true
        enableCompatibleRefraction(classicAberration = .10f, modernDispersion = .04f)
        enableDynamicBackground = false
        enableOptimizedCapture = true
        downsampleScale = recommendedGlassDownsample()
        globalDownsampleFactor = .25f
        enablePressEffect = false
        enableSensorHighlight = false
        blurAmount = .20f
        saturation = 104f
        glassTint = Color.argb(226, 12, 16, 24)
        displacementScale = 16f
        bevelWidth = 8f
        refractionHeight = 14f
    }

    private var backdropProvider: (() -> View)? = null
    private var movingBackdropProvider: (() -> Boolean)? = null
    private var boundBackdrop: View? = null

    fun bindBackdrop(source: View) { backdropProvider = null; bindBackdropSource(source) }
    fun bindBackdrop(provider: () -> View, moving: () -> Boolean) { backdropProvider = provider; movingBackdropProvider = moving; updateBackdropSource() }
    private fun bindBackdropSource(source: View) {
        if (boundBackdrop === source) return
        boundBackdrop = source; backdropSource = source
        enableDynamicBackground = false
        invalidate()
    }
    private fun updateBackdropSource() {
        backdropProvider?.invoke()?.let(::bindBackdropSource)
        val moving = movingBackdropProvider?.invoke() ?: (boundBackdrop is android.view.TextureView)
        backdropThrottler.setActive(moving && isOpen())
    }

    private val backdropThrottler = GlassBackdropThrottler(this, {
        movingBackdropProvider?.invoke() ?: false
    }, intervalMs = 180L)

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility != View.VISIBLE) backdropThrottler.stop()
    }

    override fun onDetachedFromWindow() {
        backdropThrottler.stop()
        super.onDetachedFromWindow()
    }

    fun show(themeDark: Boolean, initialKind: String = "main") {
        aerialPreview = false
        aerialPreviewId = null
        subPage = null
        dark = themeDark
        category = when (initialKind) {
            "display", "appearance" -> 0
            "wallpaper", "themes" -> 1
            "sound", "audio" -> 2
            "profiles" -> 3
            "remote", "accessibility" -> 4
            "wifi", "network" -> 5
            "apps" -> 6
            "device", "system" -> 7
            else -> 0
        }
        option = 0
        pane = if (initialKind == "main") 0 else 1
        paneSlide = pane.toFloat()
        visibility = VISIBLE
        requestFocus()
        openAnim?.cancel()
        openAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = GlassMotion.dur(250L)
            interpolator = NativeHomeView.EASE
            addUpdateListener { openAmt = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    fun isOpen() = visibility == VISIBLE

    private fun resetSoundPackSelection() {
        soundPackFocusInCats = false
        val cur = activeSoundPackProvider?.invoke() ?: "ps5"
        var packs = filteredSoundPacks()
        var idx = packs.indexOfFirst { it.id == cur }
        if (idx < 0) {
            soundPackCat = 0
            packs = filteredSoundPacks()
            idx = packs.indexOfFirst { it.id == cur }
        }
        soundPackSel = if (packs.isEmpty()) 0 else idx.coerceIn(0, packs.lastIndex)
    }

    fun openSoundPacksDirect(themeDark: Boolean) {
        show(themeDark, "sound")
        resetSoundPackSelection()
        subPage = "soundpacks"
        invalidate()
    }

    fun beginAerialPreview(currentId: String?) {
        val current = AerialCatalog.byId(currentId)
        aerialCatIndex = AerialCatalog.CATEGORIES.indexOf(current.category).coerceAtLeast(0)
        val catItems = AerialCatalog.byCategory(AerialCatalog.CATEGORIES[aerialCatIndex])
        aerialIndex = catItems.indexOfFirst { it.id == current.id }.coerceAtLeast(0)
        aerialScrollRow = (aerialIndex / AERIAL_COLS).coerceAtLeast(0)
        aerialFocusInCats = false
        aerialPreviewId = catItems.getOrNull(aerialIndex)?.id
        liveCardFrameId = null
        aerialPreview = true
        removeCallbacks(liveCardTick)
        postDelayed(liveCardTick, 60L)
        prefetchVisibleThemes()
        invalidate()
    }

    fun setAerialItems(currentId: String?) {
        if (aerialPreview) {
            val id = aerialPreviewId ?: currentId
            val catItems = AerialCatalog.byCategory(AerialCatalog.CATEGORIES[aerialCatIndex])
            aerialIndex = catItems.indexOfFirst { it.id == id }.coerceAtLeast(0)
            aerialPreviewId = catItems.getOrNull(aerialIndex)?.id
        }
        invalidate()
    }

    fun isAerialPreview() = aerialPreview
    fun previewAerialId(): String? = if (aerialPreview) aerialPreviewId else null
    fun endAerialPreview() {
        removeCallbacks(aerialPreviewDebounce)
        aerialPreview = false; aerialPreviewId = null; invalidate()
    }

    private fun scheduleAerialPreview() {
        val catItems = AerialCatalog.byCategory(AerialCatalog.CATEGORIES[aerialCatIndex])
        val item = catItems.getOrNull(aerialIndex) ?: return
        if (aerialPreviewId != item.id) {
            aerialPreviewId = item.id
            // Immediately drop any previous card's live bitmap so the newly focused card NEVER shows a stale frame.
            liveCardFrameId = null
            liveCardFrame?.recycle()
            liveCardFrame = null
        }
        prefetchVisibleThemes()
        removeCallbacks(aerialPreviewDebounce)
        // 0ms immediate switch — no artificial debounce delay!
        onAction("Wallpaper", "Preview:${item.id}")
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (!isOpen()) return false
        if (subPage == "soundpacks") {
            val packs = filteredSoundPacks()
            when (keyCode) {
                KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_BUTTON_B -> {
                    home.host.playBack(); soundPackFocusInCats = false; subPage = null; invalidate(); return true
                }
                KeyEvent.KEYCODE_BUTTON_L1 -> {
                    home.host.playNav()
                    soundPackCat = (soundPackCat - 1 + soundPackCats.size) % soundPackCats.size
                    soundPackSel = 0; invalidate(); return true
                }
                KeyEvent.KEYCODE_BUTTON_R1 -> {
                    home.host.playNav()
                    soundPackCat = (soundPackCat + 1) % soundPackCats.size
                    soundPackSel = 0; invalidate(); return true
                }
                KeyEvent.KEYCODE_DPAD_UP -> {
                    if (!soundPackFocusInCats) {
                        if (soundPackSel >= 2) { soundPackSel -= 2; home.host.playNav(); invalidate() }
                        else { soundPackFocusInCats = true; home.host.playNav(); invalidate() }
                    }
                }
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    if (soundPackFocusInCats) {
                        soundPackFocusInCats = false; home.host.playNav(); invalidate()
                    } else if (soundPackSel + 2 <= packs.lastIndex) {
                        soundPackSel += 2; home.host.playNav(); invalidate()
                    }
                }
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    if (soundPackFocusInCats) {
                        soundPackCat = (soundPackCat - 1 + soundPackCats.size) % soundPackCats.size
                        soundPackSel = 0; home.host.playNav(); invalidate()
                    } else if (soundPackSel % 2 == 1) {
                        soundPackSel--; home.host.playNav(); invalidate()
                    }
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    if (soundPackFocusInCats) {
                        soundPackCat = (soundPackCat + 1) % soundPackCats.size
                        soundPackSel = 0; home.host.playNav(); invalidate()
                    } else if (soundPackSel % 2 == 0 && soundPackSel + 1 <= packs.lastIndex) {
                        soundPackSel++; home.host.playNav(); invalidate()
                    }
                }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A -> {
                    if (soundPackFocusInCats) {
                        soundPackFocusInCats = false; home.host.playClick(); invalidate()
                    } else if (event.repeatCount == 0 && soundPackSel in packs.indices) {
                        val chosen = packs[soundPackSel]
                        onAction("Audio", "SetSoundPack:${chosen.id}")
                        invalidate()
                    }
                }
            }
            return true
        }
        if (subPage == "fonts") {
            val fonts = NativeTypography.FONTS
            if (fonts.isNotEmpty()) fontSel = fontSel.coerceIn(0, fonts.lastIndex) else fontSel = 0
            when (keyCode) {
                KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_BUTTON_B -> {
                    home.host.playBack(); subPage = null; invalidate()
                }
                KeyEvent.KEYCODE_DPAD_UP -> {
                    if (fontSel >= 2) { fontSel -= 2; home.host.playNav(); invalidate() }
                }
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    if (fontSel + 2 <= fonts.lastIndex) { fontSel += 2; home.host.playNav(); invalidate() }
                }
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    if (fontSel % 2 == 1) { fontSel--; home.host.playNav(); invalidate() }
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    if (fontSel % 2 == 0 && fontSel + 1 <= fonts.lastIndex) { fontSel++; home.host.playNav(); invalidate() }
                }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A -> {
                    if (event.repeatCount == 0 && fontSel in fonts.indices) {
                        val chosen = fonts[fontSel]
                        home.host.playClick()
                        onAction("Appearance & Glass", "SetFont:${chosen.id}")
                        invalidate()
                    }
                }
            }
            return true
        }
        if (subPage == "textsize") {
            when (keyCode) {
                KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_BUTTON_B,
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_BUTTON_A -> {
                    home.host.playBack(); subPage = null; invalidate()
                }
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    if (NativeTypography.textSizeStep > 0) {
                        home.host.playNav()
                        onAction("Appearance & Glass", "SetTextSize:${NativeTypography.textSizeStep - 1}")
                        invalidate()
                    }
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    if (NativeTypography.textSizeStep < NativeTypography.TEXT_SIZE_SCALES.lastIndex) {
                        home.host.playNav()
                        onAction("Appearance & Glass", "SetTextSize:${NativeTypography.textSizeStep + 1}")
                        invalidate()
                    }
                }
            }
            return true
        }
        if (subPage == "shortcuts") {
            if (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_ESCAPE || keyCode == KeyEvent.KEYCODE_BUTTON_B ||
                keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_BUTTON_A) {
                home.host.playBack(); subPage = null; invalidate()
            }
            return true
        }
        if (aerialPreview) {
            if (event.repeatCount > 0 && (keyCode == KeyEvent.KEYCODE_BUTTON_L1 || keyCode == KeyEvent.KEYCODE_BUTTON_R1 || keyCode == KeyEvent.KEYCODE_BUTTON_A)) return true
            val cats = AerialCatalog.CATEGORIES
            val items = AerialCatalog.byCategory(cats[aerialCatIndex])
            when (keyCode) {
                KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_BUTTON_B -> {
                    home.host.playBack()
                    removeCallbacks(aerialPreviewDebounce)
                    aerialPreview = false
                    aerialPreviewId = null
                    onAction("Wallpaper", "Cancel")
                }
                KeyEvent.KEYCODE_BUTTON_L1 -> {
                    home.host.playNav()
                    aerialCatIndex = (aerialCatIndex - 1 + cats.size) % cats.size
                    aerialIndex = 0; aerialScrollRow = 0; aerialFocusInCats = false
                    scheduleAerialPreview()
                }
                KeyEvent.KEYCODE_BUTTON_R1 -> {
                    home.host.playNav()
                    aerialCatIndex = (aerialCatIndex + 1) % cats.size
                    aerialIndex = 0; aerialScrollRow = 0; aerialFocusInCats = false
                    scheduleAerialPreview()
                }
                KeyEvent.KEYCODE_DPAD_UP -> {
                    if (aerialFocusInCats) {
                        if (aerialCatIndex > 0) { home.host.playNav(); aerialCatIndex--; aerialIndex = 0; aerialScrollRow = 0; scheduleAerialPreview() }
                    } else if (aerialIndex >= AERIAL_COLS) {
                        home.host.playNav(); aerialIndex -= AERIAL_COLS; scheduleAerialPreview()
                    }
                }
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    if (aerialFocusInCats) {
                        if (aerialCatIndex < cats.lastIndex) { home.host.playNav(); aerialCatIndex++; aerialIndex = 0; aerialScrollRow = 0; scheduleAerialPreview() }
                    } else if (aerialIndex + AERIAL_COLS <= items.lastIndex) {
                        home.host.playNav(); aerialIndex += AERIAL_COLS; scheduleAerialPreview()
                    }
                }
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    if (!aerialFocusInCats) {
                        home.host.playNav()
                        if (aerialIndex % AERIAL_COLS == 0) aerialFocusInCats = true
                        else { aerialIndex--; scheduleAerialPreview() }
                    }
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    if (aerialFocusInCats) {
                        home.host.playNav(); aerialFocusInCats = false; scheduleAerialPreview()
                    } else if (aerialIndex < items.lastIndex) {
                        home.host.playNav(); aerialIndex++; scheduleAerialPreview()
                    }
                }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A -> {
                    if (event.repeatCount == 0) {
                        home.host.playClick()
                        if (aerialFocusInCats) {
                            aerialFocusInCats = false; scheduleAerialPreview()
                        } else {
                            val selected = items.getOrNull(aerialIndex) ?: return true
                            removeCallbacks(aerialPreviewDebounce)
                            aerialPreview = false
                            aerialPreviewId = null
                            onAction("Wallpaper", "Apply:${selected.id}")
                            onClose()
                            return true
                        }
                    }
                }
                else -> return true
            }
            val row = aerialIndex / AERIAL_COLS
            if (row < aerialScrollRow) aerialScrollRow = row
            else if (row >= aerialScrollRow + AERIAL_ROWS) aerialScrollRow = row - AERIAL_ROWS + 1
            invalidate()
            return true
        }
        when (keyCode) {
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_BUTTON_B -> {
                home.host.playBack()
                if (pane == 1) { pane = 0; animatePane(0f); return true }
                onClose(); return true
            }
            KeyEvent.KEYCODE_DPAD_UP -> { home.host.playNav(); if (pane == 0) category = (category - 1).coerceAtLeast(0) else option = (option - 1).coerceAtLeast(0) }
            KeyEvent.KEYCODE_DPAD_DOWN -> { home.host.playNav(); if (pane == 0) category = (category + 1).coerceAtMost(CATEGORIES.lastIndex) else option = (option + 1).coerceAtMost(OPTIONS[category].lastIndex) }
            KeyEvent.KEYCODE_DPAD_LEFT -> if (pane == 1) {
                val optName = OPTIONS[category][option]
                if (optName == "Liquid Glass Intensity" || optName == "Animation Speed") {
                    home.host.playNav()
                    onAction(CATEGORIES[category], "$optName:-1")
                    invalidate(); return true
                }
                home.host.playBack(); pane = 0; option = 0; animatePane(0f)
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (pane == 0) {
                home.host.playOpen(); pane = 1; option = 0; animatePane(1f)
            } else {
                val optName = OPTIONS[category][option]
                if (optName == "Liquid Glass Intensity" || optName == "Animation Speed") {
                    home.host.playNav()
                    onAction(CATEGORIES[category], "$optName:+1")
                    invalidate(); return true
                }
            }
            KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_BUTTON_R1 -> {
                if (event.repeatCount == 0) {
                    home.host.playNav()
                    val delta = if (keyCode == KeyEvent.KEYCODE_BUTTON_L1) -1 else 1
                    category = (category + delta + CATEGORIES.size) % CATEGORIES.size
                    option = option.coerceAtMost(OPTIONS[category].lastIndex)
                }
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A -> {
                if (event.repeatCount == 0) {
                    home.host.playClick()
                    if (pane == 0) { pane = 1; option = 0; animatePane(1f) }
                    else {
                        val optName = OPTIONS[category][option]
                        when (optName) {
                            "System Font" -> {
                                val fonts = NativeTypography.FONTS
                                fontSel = fonts.indexOfFirst { it.id == NativeTypography.activeId }.coerceAtLeast(0)
                                subPage = "fonts"
                                home.host.playOpen()
                            }
                            "Text Size" -> {
                                subPage = "textsize"
                                home.host.playOpen()
                            }
                            "Choose Sound Pack" -> {
                                resetSoundPackSelection()
                                subPage = "soundpacks"
                                home.host.playOpen()
                            }
                            "Controller Shortcuts Guide" -> {
                                subPage = "shortcuts"
                                home.host.playOpen()
                            }
                            else -> onAction(CATEGORIES[category], optName)
                        }
                    }
                }
            }
            else -> return true
        }
        invalidate(); return true
    }

    override fun onDraw(canvas: Canvas) {
        updateBackdropSource()
        val scale = width / W
        val p = openAmt.coerceIn(0f, 1f)
        canvas.save(); canvas.scale(scale, scale)

        if (aerialPreview) {
            drawAerialChooserGrid(canvas, p)
            canvas.restore()
            return
        }
        if (subPage == "fonts") {
            drawFontsSubPage(canvas, p)
            canvas.restore()
            return
        }
        if (subPage == "textsize") {
            drawTextSizeSubPage(canvas, p)
            canvas.restore()
            return
        }
        if (subPage == "soundpacks") {
            drawSoundPacksSubPage(canvas, p)
            canvas.restore()
            return
        }
        if (subPage == "shortcuts") {
            drawShortcutsSubPage(canvas, p)
            canvas.restore()
            return
        }

        val glassDark = GlassMotion.effectiveGlassDark(dark)
        // Frosted Apple tvOS Settings surface adapting cleanly to Dark vs Light Glass
        rect.set(0f, 0f, W, H)
        fill.alpha = 255
        fill.color = if (glassDark) Color.argb((255 * p).toInt(), 18, 21, 28) else Color.argb((255 * p).toInt(), 236, 241, 248)
        canvas.drawRect(rect, fill)
        fill.shader = android.graphics.RadialGradient(
            440f, 520f, 640f,
            if (glassDark) Color.argb((46 * p).toInt(), 70, 120, 210) else Color.argb((52 * p).toInt(), 150, 195, 255),
            Color.TRANSPARENT,
            android.graphics.Shader.TileMode.CLAMP,
        )
        canvas.drawRect(rect, fill)
        fill.shader = null

        val sc = 0.96f + 0.04f * p
        canvas.scale(sc, sc, W / 2f, H / 2f)

        val ink = if (glassDark) Color.WHITE else 0xFF17202B.toInt()
        val subInk = if (glassDark) 0x99D8E0EC.toInt() else 0xFF637080.toInt()
        title.color = Color.argb((220 * p).toInt(), Color.red(ink), Color.green(ink), Color.blue(ink))
        title.textSize = NativeTypography.sp(42f).coerceAtMost(50f)
        body.textSize = NativeTypography.sp(25f).coerceIn(20f, 32f)
        hint.textSize = NativeTypography.sp(20f).coerceIn(16f, 26f)
        canvas.drawText(if (pane == 0) "Settings" else CATEGORIES[category], W / 2f, 102f, title)

        // Left: Properly proportioned Apple tvOS rounded squircle emblem (matches reference)
        rect.set(200f, 280f, 640f, 720f)
        fill.color = if (glassDark) Color.argb((30 * p).toInt(), 255, 255, 255) else Color.argb((215 * p).toInt(), 255, 255, 255)
        canvas.drawRoundRect(rect, 96f, 96f, fill)
        stroke.strokeWidth = 1.6f
        stroke.color = if (glassDark) Color.argb((64 * p).toInt(), 255, 255, 255) else Color.argb((36 * p).toInt(), 0, 0, 0)
        canvas.drawRoundRect(rect, 96f, 96f, stroke)
        drawCategoryIcon(canvas, category, rect.centerX(), rect.centerY(), 84f, if (glassDark) 0xE6FFFFFF.toInt() else 0xFF2B384A.toInt(), p)

        // Right: Grouped Apple tvOS capsule pills (1:1 with Display & Text Size reference)
        val rx = 870f
        val rw = 850f
        if (pane == 0) {
            val startY = 188f
            val step = 84f
            for (i in CATEGORIES.indices) {
                val y = startY + i * step
                rect.set(rx, y, rx + rw, y + 68f)
                val focused = i == category
                fill.color = if (focused) Color.WHITE else if (glassDark) Color.argb((30 * p).toInt(), 255, 255, 255) else Color.argb((215 * p).toInt(), 255, 255, 255)
                canvas.drawRoundRect(rect, 34f, 34f, fill)
                stroke.color = if (focused) Color.argb((235 * p).toInt(), 255, 255, 255) else Color.argb((36 * p).toInt(), 255, 255, 255)
                canvas.drawRoundRect(rect, 34f, 34f, stroke)
                val rowInk = if (focused) 0xFF141822.toInt() else ink
                body.color = rowInk; body.textSize = 24f
                canvas.drawText(CATEGORIES[i], rx + 34f, y + 43f, body)
                chev.color = if (focused) 0xFF536071.toInt() else subInk
                canvas.drawText("›", rx + rw - 30f, y + 44f, chev)
            }
        } else {
            val opts = OPTIONS[category]
            val headers = SECTION_HEADERS[category]
            // Compute vertical positions with clean Apple tvOS uppercase section headers
            val rowYs = FloatArray(opts.size)
            val headerYs = LinkedHashMap<Int, Float>()
            var curY = 176f
            for (i in opts.indices) {
                if (headers.containsKey(i)) {
                    if (i > 0) curY += 18f
                    headerYs[i] = curY + 20f
                    curY += 36f
                }
                rowYs[i] = curY
                curY += 76f
            }
            // Smooth scroll if focused option extends below viewport
            val viewBottom = 900f
            val focusBottom = rowYs[option] + 68f
            val scrollOffset = if (focusBottom > viewBottom) focusBottom - viewBottom else 0f

            canvas.save()
            canvas.clipRect(rx - 20f, 152f, rx + rw + 20f, 916f)
            canvas.translate(0f, -scrollOffset)

            // Draw section headers
            hint.textAlign = Paint.Align.LEFT
            hint.textSize = 17f
            hint.typeface = NativeTypography.semibold
            hint.color = subInk
            for ((idx, hy) in headerYs) {
                canvas.drawText(headers[idx].orEmpty(), rx + 24f, hy, hint)
            }
            hint.typeface = NativeTypography.regular
            hint.textSize = 20f

            for (i in opts.indices) {
                val y = rowYs[i]
                rect.set(rx, y, rx + rw, y + 66f)
                val focused = i == option
                if (focused) {
                    fill.color = Color.argb((64 * p).toInt(), 0, 0, 0)
                    canvas.drawRoundRect(rx, y + 5f, rx + rw, y + 71f, 33f, 33f, fill)
                }
                fill.color = if (focused) Color.WHITE else if (glassDark) Color.argb((30 * p).toInt(), 255, 255, 255) else Color.argb((218 * p).toInt(), 255, 255, 255)
                canvas.drawRoundRect(rect, 33f, 33f, fill)
                stroke.strokeWidth = if (focused) 1.8f else 1.1f
                stroke.color = if (focused) Color.WHITE else Color.argb((38 * p).toInt(), 255, 255, 255)
                canvas.drawRoundRect(rect, 33f, 33f, stroke)
                val rowInk = if (focused) 0xFF141822.toInt() else ink
                body.color = rowInk; body.textSize = 23f
                canvas.drawText(opts[i], rx + 32f, y + 41f, body)
                val isSlider = opts[i] == "Liquid Glass Intensity" || opts[i] == "Animation Speed"
                if (isSlider) {
                    val frac = if (opts[i] == "Liquid Glass Intensity") GlassMotion.glassIntensity.coerceIn(0f, 1f)
                    else ((GlassMotion.speedScale - 0.5f) / 1.5f).coerceIn(0f, 1f)
                    val trackW = 200f
                    val trackX = rx + rw - 110f - trackW
                    val trackY = y + 33f
                    fill.color = if (focused) 0x33171B24 else 0x44FFFFFF
                    canvas.drawRoundRect(trackX, trackY - 4.5f, trackX + trackW, trackY + 4.5f, 4.5f, 4.5f, fill)
                    fill.color = if (focused) 0xFF1E7BFF.toInt() else Color.WHITE
                    canvas.drawRoundRect(trackX, trackY - 4.5f, trackX + trackW * frac, trackY + 4.5f, 4.5f, 4.5f, fill)
                    canvas.drawCircle(trackX + trackW * frac, trackY, 10.5f, fill)
                }
                val status = statusProvider?.invoke(category, i) ?: if (category == 0 && i == 0) (if (dark) "Dark" else "Light") else null
                if (!status.isNullOrEmpty()) {
                    hint.color = if (focused) 0xFF4B5563.toInt() else subInk
                    hint.textAlign = Paint.Align.RIGHT
                    canvas.drawText(status, rx + rw - 32f, y + 41f, hint)
                    hint.textAlign = Paint.Align.LEFT
                }
            }
            canvas.restore()
            body.textSize = 25f
        }

        PlayStationPrompts.drawBar(
            canvas,
            listOf(
                PlayStationPrompts.Item(PlayStationPrompts.Button.CROSS, "SELECT"),
                PlayStationPrompts.Item(PlayStationPrompts.Button.CIRCLE, "BACK"),
                PlayStationPrompts.Item(PlayStationPrompts.Button.L1, "CATEGORIES"),
            ),
            rx + 12f,
            954f,
            textSize = 19f,
            alpha = p * 0.92f,
            gap = 34f,
        )
        canvas.restore()
    }

    /** 1:1 Apple tvOS 27 "Choose Aerials" categorized 3-column grid picker with live preview & PlayStation Themes. */
    private fun drawAerialChooserGrid(canvas: Canvas, p: Float) {
        // Translucent deep blue/obsidian tvOS tint so the live previewed Aerial/PlayStation theme shows cleanly behind.
        fill.color = Color.argb((136 * p).toInt(), 8, 24, 58)
        canvas.drawRect(0f, 0f, W, H, fill)

        title.color = Color.WHITE; title.textSize = 44f
        canvas.drawText("Wallpapers & Dynamic Themes", W / 2f, 92f, title)
        subTitle.color = Color.argb((210 * p).toInt(), 228, 236, 248)
        canvas.drawText("350+ Real Live-Video Themes (Apple Aerials, NASA Space, Scenic, Anime & Console) · Live preview updates automatically.", W / 2f, 134f, subTitle)

        // Left category rail (scrollable for all 12 theme collections)
        val cats = AerialCatalog.CATEGORIES
        val catX = 76f
        val catW = 316f
        val visibleCats = 10
        val catScroll = (aerialCatIndex - 4).coerceIn(0, (cats.size - visibleCats).coerceAtLeast(0))
        val catEnd = minOf(cats.size, catScroll + visibleCats)
        var cy = 198f
        for (i in catScroll until catEnd) {
            val active = i == aerialCatIndex
            rect.set(catX, cy, catX + catW, cy + 58f)
            if (active) {
                fill.color = if (aerialFocusInCats) Color.WHITE else Color.argb((220 * p).toInt(), 255, 255, 255)
                canvas.drawRoundRect(rect, 29f, 29f, fill)
            }
            body.color = if (active) 0xFF141822.toInt() else Color.argb((220 * p).toInt(), 255, 255, 255)
            body.textSize = 22f
            canvas.drawText(cats[i], catX + 24f, cy + 37f, body)
            cy += 68f
        }
        body.textSize = 25f

        // Right 3-column grid of 16:9 preview cards
        val items = AerialCatalog.byCategory(cats[aerialCatIndex])
        val gridX = 438f
        val gridY = 200f
        val cardW = 426f
        val cardH = 212f
        val gapX = 36f
        val gapY = 58f
        val startIdx = aerialScrollRow * AERIAL_COLS
        val endIdx = minOf(items.size, startIdx + AERIAL_COLS * AERIAL_ROWS)
        for (idx in startIdx until endIdx) {
            val local = idx - startIdx
            val r = local / AERIAL_COLS
            val c = local % AERIAL_COLS
            val x = gridX + c * (cardW + gapX)
            val y = gridY + r * (cardH + gapY)
            val focused = !aerialFocusInCats && idx == aerialIndex
            val item = items[idx]

            canvas.save()
            if (focused) canvas.scale(1.055f, 1.055f, x + cardW / 2f, y + cardH / 2f)
            rect.set(x, y, x + cardW, y + cardH)
            val clipPath = android.graphics.Path().apply { addRoundRect(rect, 24f, 24f, android.graphics.Path.Direction.CW) }

            // Exact bundled or cached real video frame thumbnail (0ms for bundled assets)
            val staticThumb = requestThemeThumb(item)
            val isLiveReady = focused && liveCardFrameId == item.id && liveCardFrame != null && !liveCardFrame!!.isRecycled
            val cardBmp = if (isLiveReady) liveCardFrame else staticThumb

            if (cardBmp != null && !cardBmp.isRecycled) {
                canvas.save()
                canvas.clipPath(clipPath)
                if (item.applyTint && item.themeColors != null) {
                    // Desaturate base motion frame first so zero green/blue source tint bleeds into the theme's palette
                    val bwPaint = Paint(thumbPaint).apply {
                        colorFilter = android.graphics.ColorMatrixColorFilter(android.graphics.ColorMatrix().apply { setSaturation(0f) })
                    }
                    canvas.drawBitmap(cardBmp, null, rect, bwPaint)
                    fill.alpha = 186
                    fill.shader = android.graphics.LinearGradient(x, y, x + cardW, y + cardH, item.themeColors, null, android.graphics.Shader.TileMode.CLAMP)
                    canvas.drawRect(rect, fill)
                    fill.shader = null
                    fill.alpha = 255
                } else {
                    canvas.drawBitmap(cardBmp, null, rect, thumbPaint)
                }
                // Subtle bottom readability scrim for badge
                fill.shader = android.graphics.LinearGradient(x, y + cardH * 0.55f, x, y + cardH, Color.TRANSPARENT, Color.argb(150, 0, 0, 0), android.graphics.Shader.TileMode.CLAMP)
                canvas.drawRect(rect, fill)
                fill.shader = null
                canvas.restore()
            } else {
                val colors = item.themeColors ?: categoryGradientColors(item.category, idx)
                fill.alpha = 255
                fill.shader = android.graphics.LinearGradient(
                    x, y, x + cardW, y + cardH, colors, null, android.graphics.Shader.TileMode.CLAMP,
                )
                canvas.drawRoundRect(rect, 24f, 24f, fill)
                fill.shader = null
            }

            // Live pill badge ONLY when live video for THIS EXACT theme has rendered its first frame
            if (isLiveReady) {
                fill.color = Color.argb(215, 22, 198, 92)
                canvas.drawCircle(x + 24f, y + 24f, 5.5f, fill)
                cardLabel.color = Color.WHITE; cardLabel.textSize = 13f; cardLabel.textAlign = Paint.Align.LEFT
                canvas.drawText("LIVE PREVIEW", x + 36f, y + 29f, cardLabel)
                cardLabel.textAlign = Paint.Align.CENTER
            }

            // Badge for category
            val badge = if (item.id.startsWith("ps")) "PLAYSTATION THEME" else item.category.uppercase()
            cardLabel.color = Color.argb(225, 255, 255, 255)
            cardLabel.textSize = 15f
            canvas.drawText(badge, x + cardW / 2f, y + cardH - 18f, cardLabel)

            stroke.strokeWidth = if (focused) 3.8f else 1.4f
            stroke.color = if (focused) Color.WHITE else Color.argb(100, 255, 255, 255)
            canvas.drawRoundRect(rect, 24f, 24f, stroke)
            canvas.restore()

            // Title under card (matches tvOS reference)
            cardLabel.textSize = 21f
            cardLabel.color = if (focused) Color.WHITE else Color.argb((210 * p).toInt(), 230, 238, 250)
            val labelText = if (item.title.length > 26) item.title.take(25) + "…" else item.title
            canvas.drawText(labelText, x + cardW / 2f, y + cardH + 34f, cardLabel)
        }

        PlayStationPrompts.drawCenteredBar(
            canvas,
            listOf(
                PlayStationPrompts.Item(PlayStationPrompts.Button.CROSS, "APPLY"),
                PlayStationPrompts.Item(PlayStationPrompts.Button.L1, "PREV CATEGORY"),
                PlayStationPrompts.Item(PlayStationPrompts.Button.R1, "NEXT CATEGORY"),
                PlayStationPrompts.Item(PlayStationPrompts.Button.CIRCLE, "CANCEL"),
            ),
            W / 2f,
            H - 42f,
            textSize = 19f,
            alpha = p * 0.94f,
            gap = 32f,
        )
    }

    private fun categoryGradientColors(category: String, seed: Int): IntArray = when (category) {
        "Cityscape" -> if (seed % 2 == 0) intArrayOf(0xFF141E30.toInt(), 0xFF243B55.toInt(), 0xFFD98840.toInt())
            else intArrayOf(0xFF0F2027.toInt(), 0xFF203A43.toInt(), 0xFF2C5364.toInt())
        "Earth" -> intArrayOf(0xFF0B2244.toInt(), 0xFF185A9D.toInt(), 0xFF43CEA2.toInt())
        "Underwater" -> intArrayOf(0xFF031926.toInt(), 0xFF0A4F70.toInt(), 0xFF29A0B1.toInt())
        "Space" -> intArrayOf(0xFF060714.toInt(), 0xFF1A1B41.toInt(), 0xFF4B3F72.toInt())
        else -> if (seed % 2 == 0) intArrayOf(0xFF1D3557.toInt(), 0xFF457B9D.toInt(), 0xFFA8DADC.toInt())
            else intArrayOf(0xFF2B4162.toInt(), 0xFF567568.toInt(), 0xFFD4A373.toInt())
    }

    private fun drawFontsSubPage(canvas: Canvas, p: Float) {
        val glassDark = GlassMotion.effectiveGlassDark(dark)
        fill.alpha = 255
        fill.color = if (glassDark) Color.argb((255 * p).toInt(), 13, 17, 26) else Color.argb((255 * p).toInt(), 234, 239, 246)
        canvas.drawRect(0f, 0f, W, H, fill)
        val ink = if (glassDark) Color.WHITE else 0xFF17202B.toInt()
        title.color = ink; title.textSize = NativeTypography.sp(44f).coerceAtMost(52f)
        canvas.drawText("System Font", W / 2f, 88f, title)
        subTitle.color = if (glassDark) Color.argb((190 * p).toInt(), 205, 218, 235) else 0xFF536071.toInt()
        subTitle.textSize = NativeTypography.sp(20f).coerceIn(17f, 24f)
        canvas.drawText("26 built-in fonts · Drop any custom .ttf/.otf into /sdcard/Download/GlassFonts/", W / 2f, 128f, subTitle)

        val fonts = NativeTypography.FONTS
        val activeId = NativeTypography.activeId
        val cols = 2
        val visibleRows = 6
        if (fonts.isNotEmpty()) fontSel = fontSel.coerceIn(0, fonts.lastIndex) else fontSel = 0
        val cardW = 740f
        val cardH = 92f
        val gapX = 48f
        val gapY = 22f
        val startX = (W - (cols * cardW + gapX)) / 2f
        val startY = 172f
        val totalRows = (fonts.size + cols - 1) / cols
        val maxScrollRow = (totalRows - visibleRows).coerceAtLeast(0)
        val selRow = fontSel / cols
        val scrollRow = (selRow - (visibleRows - 2)).coerceIn(0, maxScrollRow)
        val firstIdx = scrollRow * cols
        val lastIdx = minOf(fonts.size, firstIdx + visibleRows * cols)

        for (i in firstIdx until lastIdx) {
            val font = fonts[i]
            val local = i - firstIdx
            val col = local % cols
            val row = local / cols
            val x = startX + col * (cardW + gapX)
            val y = startY + row * (cardH + gapY)
            val focused = i == fontSel
            val active = font.id == activeId
            rect.set(x, y, x + cardW, y + cardH)
            fill.color = if (focused) Color.WHITE else if (glassDark) Color.argb((36 * p).toInt(), 255, 255, 255) else Color.argb((220 * p).toInt(), 255, 255, 255)
            canvas.drawRoundRect(rect, 46f, 46f, fill)
            stroke.strokeWidth = if (focused) 2.5f else 1.5f
            stroke.color = if (focused) Color.WHITE else if (active) 0xCC30D158.toInt() else Color.argb((54 * p).toInt(), 255, 255, 255)
            canvas.drawRoundRect(rect, 46f, 46f, stroke)

            // Preview each font in its OWN real typeface at optically normalized size!
            fontPreviewPaint.typeface = NativeTypography.previewTypeface(context.assets, font)
            fontPreviewPaint.textSize = (26f * font.opticalScale).coerceIn(22f, 34f)
            fontPreviewPaint.color = if (focused) 0xFF171B24.toInt() else ink
            canvas.drawText(font.label, x + 38f, y + 55f, fontPreviewPaint)

            hint.textAlign = Paint.Align.RIGHT
            hint.textSize = NativeTypography.optical(18f).coerceIn(16f, 22f)
            hint.color = if (active) (if (focused) 0xFF138A36.toInt() else 0xFF34D364.toInt())
            else if (focused) 0xFF536071.toInt() else Color.argb((170 * p).toInt(), 200, 212, 228)
            canvas.drawText(if (active) "✓ ACTIVE · ${font.category.uppercase()}" else font.category.uppercase(), x + cardW - 36f, y + 54f, hint)
            hint.textAlign = Paint.Align.LEFT
        }

        PlayStationPrompts.drawCenteredBar(
            canvas,
            listOf(
                PlayStationPrompts.Item(PlayStationPrompts.Button.CROSS, "APPLY FONT"),
                PlayStationPrompts.Item(PlayStationPrompts.Button.CIRCLE, "BACK"),
            ),
            W / 2f,
            988f,
            textSize = 20f,
            alpha = p * 0.94f,
            gap = 38f,
        )
    }

    /** 1:1 Apple tvOS "Text Size" sub-page with live Dynamic Type preview & 9-stop A ——⚪—— A slider. */
    private fun drawTextSizeSubPage(canvas: Canvas, p: Float) {
        val glassDark = GlassMotion.effectiveGlassDark(dark)
        fill.alpha = 255
        fill.color = if (glassDark) Color.argb((255 * p).toInt(), 24, 28, 30) else Color.argb((255 * p).toInt(), 234, 239, 246)
        canvas.drawRect(0f, 0f, W, H, fill)
        val ink = if (glassDark) Color.WHITE else 0xFF17202B.toInt()
        val subInk = if (glassDark) Color.argb((195 * p).toInt(), 216, 224, 232) else 0xFF536071.toInt()

        val step = NativeTypography.textSizeStep
        val scaleMul = NativeTypography.TEXT_SIZE_SCALES[step]
        val optMul = NativeTypography.activeFont().opticalScale

        // Centered bold "Text Size" title that scales live as you slide!
        title.color = ink
        title.textSize = (64f * optMul * scaleMul).coerceIn(48f, 92f)
        canvas.drawText("Text Size", W / 2f, 320f, title)

        // Exact Apple tvOS 2-line Dynamic Type preview copy scaling live!
        subTitle.color = subInk
        subTitle.textSize = (30f * optMul * scaleMul).coerceIn(22f, 44f)
        val lineGap = subTitle.textSize * 1.38f
        canvas.drawText("Apps that support Dynamic Type will adjust to your", W / 2f, 396f, subTitle)
        canvas.drawText("preferred reading size below.", W / 2f, 396f + lineGap, subTitle)

        // Apple tvOS A ——⚪—— A horizontal slider with 9 tick dots underneath
        val trackLeft = 460f
        val trackRight = W - 460f
        val trackY = 580f
        val trackH = 14f

        // Left small "A" and right large "A"
        body.textAlign = Paint.Align.CENTER
        body.color = subInk
        body.textSize = 24f * optMul
        canvas.drawText("A", trackLeft - 72f, trackY + 8f, body)
        body.textSize = 54f * optMul
        canvas.drawText("A", trackRight + 78f, trackY + 18f, body)
        body.textAlign = Paint.Align.LEFT

        // Full track background
        rect.set(trackLeft, trackY - trackH / 2f, trackRight, trackY + trackH / 2f)
        fill.color = if (glassDark) Color.argb((68 * p).toInt(), 255, 255, 255) else Color.argb((54 * p).toInt(), 0, 0, 0)
        canvas.drawRoundRect(rect, trackH / 2f, trackH / 2f, fill)

        // Active filled track
        val steps = NativeTypography.TEXT_SIZE_SCALES.size
        val frac = step.toFloat() / (steps - 1).toFloat()
        val thumbCx = trackLeft + (trackRight - trackLeft) * frac
        rect.set(trackLeft, trackY - trackH / 2f, thumbCx, trackY + trackH / 2f)
        fill.color = if (glassDark) Color.argb((170 * p).toInt(), 255, 255, 255) else 0xFF0A84FF.toInt()
        canvas.drawRoundRect(rect, trackH / 2f, trackH / 2f, fill)

        // 9 tick dots beneath track (matching Apple tvOS reference)
        val dotY = trackY + 46f
        for (i in 0 until steps) {
            val dx = trackLeft + (trackRight - trackLeft) * (i.toFloat() / (steps - 1).toFloat())
            fill.color = if (i == step) Color.WHITE else Color.argb((115 * p).toInt(), 220, 228, 236)
            canvas.drawCircle(dx, dotY, if (i == step) 4.5f else 3f, fill)
        }

        // Apple tvOS glowing white pill thumb
        val thumbW = 86f
        val thumbH = 48f
        rect.set(thumbCx - thumbW / 2f, trackY - thumbH / 2f, thumbCx + thumbW / 2f, trackY + thumbH / 2f)
        fill.color = Color.WHITE
        canvas.drawRoundRect(rect, thumbH / 2f, thumbH / 2f, fill)

        // Current size label under dots
        hint.textAlign = Paint.Align.CENTER
        hint.color = subInk
        hint.textSize = NativeTypography.optical(22f)
        canvas.drawText("${NativeTypography.textSizeLabel()} (${(scaleMul * 100).toInt()}%)", W / 2f, dotY + 66f, hint)
        hint.textAlign = Paint.Align.LEFT

        PlayStationPrompts.drawCenteredBar(
            canvas,
            listOf(
                PlayStationPrompts.Item(PlayStationPrompts.Button.CROSS, "DONE"),
                PlayStationPrompts.Item(PlayStationPrompts.Button.CIRCLE, "BACK"),
            ),
            W / 2f,
            960f,
            textSize = 20f,
            alpha = p * 0.94f,
            gap = 38f,
        )
    }

    private fun drawSoundPacksSubPage(canvas: Canvas, p: Float) {
        fill.alpha = 255
        fill.color = if (dark) Color.argb((255 * p).toInt(), 13, 17, 26) else Color.argb((255 * p).toInt(), 234, 239, 246)
        canvas.drawRect(0f, 0f, W, H, fill)
        val ink = if (dark) Color.WHITE else 0xFF17202B.toInt()
        title.color = ink; title.textSize = 44f
        canvas.drawText("Audio & Sound Packs", W / 2f, 88f, title)

        // Category pills row (D-pad UP or L1/R1 to filter by PlayStation, Xbox, Nintendo, Games, Modern OS, etc.)
        val tabW = 192f
        val tabGap = 12f
        val totalTabW = soundPackCats.size * tabW + (soundPackCats.size - 1) * tabGap
        var tx = (W - totalTabW) / 2f
        val ty = 114f
        for (ci in soundPackCats.indices) {
            val activeCat = ci == soundPackCat
            val focusedCat = activeCat && soundPackFocusInCats
            rect.set(tx, ty, tx + tabW, ty + 44f)
            fill.color = when {
                focusedCat -> Color.WHITE
                activeCat -> Color.argb((210 * p).toInt(), 255, 255, 255)
                else -> Color.argb((34 * p).toInt(), 255, 255, 255)
            }
            canvas.drawRoundRect(rect, 22f, 22f, fill)
            if (focusedCat) {
                stroke.strokeWidth = 3f
                stroke.color = 0xFF34D364.toInt()
                canvas.drawRoundRect(rect, 22f, 22f, stroke)
            }
            hint.textAlign = Paint.Align.CENTER
            hint.color = if (activeCat) 0xFF141822.toInt() else ink
            canvas.drawText(soundPackCats[ci], rect.centerX(), ty + 29f, hint)
            tx += tabW + tabGap
        }
        hint.textAlign = Paint.Align.LEFT

        val packs = filteredSoundPacks()
        val activeId = activeSoundPackProvider?.invoke() ?: "ps5"
        val cols = 2
        val visibleRows = 6
        if (packs.isNotEmpty()) soundPackSel = soundPackSel.coerceIn(0, packs.lastIndex) else soundPackSel = 0
        val cardW = 740f
        val cardH = 92f
        val gapX = 48f
        val gapY = 22f
        val startX = (W - (cols * cardW + gapX)) / 2f
        val startY = 186f
        val totalRows = (packs.size + cols - 1) / cols
        val maxScrollRow = (totalRows - visibleRows).coerceAtLeast(0)
        val selRow = soundPackSel / cols
        val scrollRow = (selRow - (visibleRows - 2)).coerceIn(0, maxScrollRow)
        val firstIdx = scrollRow * cols
        val lastIdx = minOf(packs.size, firstIdx + visibleRows * cols)

        for (i in firstIdx until lastIdx) {
            val pack = packs[i]
            val local = i - firstIdx
            val col = local % cols
            val row = local / cols
            val x = startX + col * (cardW + gapX)
            val y = startY + row * (cardH + gapY)
            val focused = !soundPackFocusInCats && i == soundPackSel
            val active = pack.id == activeId
            rect.set(x, y, x + cardW, y + cardH)
            fill.color = if (focused) Color.WHITE else if (dark) Color.argb((36 * p).toInt(), 255, 255, 255) else Color.argb((220 * p).toInt(), 255, 255, 255)
            canvas.drawRoundRect(rect, 46f, 46f, fill)
            stroke.strokeWidth = if (focused) 2.5f else 1.5f
            stroke.color = if (focused) Color.WHITE else if (active) 0xCC30D158.toInt() else Color.argb((54 * p).toInt(), 255, 255, 255)
            canvas.drawRoundRect(rect, 46f, 46f, stroke)

            body.color = if (focused) 0xFF171B24.toInt() else ink
            canvas.drawText(pack.label, x + 38f, y + 54f, body)

            hint.textAlign = Paint.Align.RIGHT
            hint.color = if (active) (if (focused) 0xFF138A36.toInt() else 0xFF34D364.toInt())
            else if (focused) 0xFF536071.toInt() else Color.argb((170 * p).toInt(), 200, 212, 228)
            canvas.drawText(if (active) "✓ ACTIVE · ${pack.family.uppercase()}" else pack.family.uppercase(), x + cardW - 36f, y + 54f, hint)
            hint.textAlign = Paint.Align.LEFT
        }

        PlayStationPrompts.drawCenteredBar(
            canvas,
            listOf(
                PlayStationPrompts.Item(PlayStationPrompts.Button.CROSS, "APPLY & PREVIEW"),
                PlayStationPrompts.Item(PlayStationPrompts.Button.L1, "CATEGORIES (OR ↑)"),
                PlayStationPrompts.Item(PlayStationPrompts.Button.CIRCLE, "BACK"),
            ),
            W / 2f,
            988f,
            textSize = 20f,
            alpha = p * 0.94f,
            gap = 38f,
        )
    }

    private fun drawShortcutsSubPage(canvas: Canvas, p: Float) {
        fill.alpha = 255
        fill.color = if (dark) Color.argb((255 * p).toInt(), 13, 17, 26) else Color.argb((255 * p).toInt(), 234, 239, 246)
        canvas.drawRect(0f, 0f, W, H, fill)
        val ink = if (dark) Color.WHITE else 0xFF17202B.toInt()
        title.color = ink; title.textSize = 44f
        canvas.drawText("Controller Shortcuts", W / 2f, 102f, title)
        subTitle.color = if (dark) Color.argb((195 * p).toInt(), 210, 222, 238) else 0xFF536071.toInt()
        canvas.drawText("Built for DualShock 4, DualSense, & Xbox Wireless Controllers", W / 2f, 146f, subTitle)

        val rows = listOf(
            PlayStationPrompts.Button.CROSS to "Select / Launch App / Apply Theme",
            PlayStationPrompts.Button.CIRCLE to "Back / Close Overlay",
            PlayStationPrompts.Button.TRIANGLE to "Quick Search (or Pin / Unpin App in All Apps)",
            PlayStationPrompts.Button.SQUARE to "Delete Character in Search / Rename Profile",
            PlayStationPrompts.Button.L1 to "Open Search / Previous Category Tab",
            PlayStationPrompts.Button.R1 to "Open Control Centre / Switch to Profiles Tab",
        )
        val startY = 220f
        val step = 104f
        val rx = 380f
        val rw = 1160f
        for ((idx, pair) in rows.withIndex()) {
            val y = startY + idx * step
            rect.set(rx, y, rx + rw, y + 82f)
            fill.color = if (dark) Color.argb((34 * p).toInt(), 255, 255, 255) else Color.argb((220 * p).toInt(), 255, 255, 255)
            canvas.drawRoundRect(rect, 41f, 41f, fill)
            stroke.strokeWidth = 1.4f; stroke.color = Color.argb((54 * p).toInt(), 255, 255, 255)
            canvas.drawRoundRect(rect, 41f, 41f, stroke)
            PlayStationPrompts.drawButton(canvas, pair.first, rx + 58f, y + 41f, 22f, (255 * p).toInt())
            body.color = ink
            canvas.drawText(pair.second, rx + 114f, y + 50f, body)
        }
        PlayStationPrompts.drawCenteredBar(
            canvas,
            listOf(PlayStationPrompts.Item(PlayStationPrompts.Button.CIRCLE, "BACK TO SETTINGS")),
            W / 2f,
            964f,
            textSize = 20f,
            alpha = p * 0.94f,
        )
    }

    private fun drawCategoryIcon(c: Canvas, idx: Int, cx: Float, cy: Float, s: Float, ink: Int, a: Float) {
        when (idx) {
            0 -> NativeIcons.moon(c, cx, cy, s, ink, a)
            1 -> NativeIcons.device(c, cx, cy, s, ink, a)
            2 -> NativeIcons.airplay(c, cx, cy, s, ink, a)
            3 -> NativeIcons.personLock(c, cx, cy, s, ink, a)
            4 -> NativeIcons.gamepad(c, cx, cy, s, ink, a)
            5 -> NativeIcons.wifi(c, cx, cy, s, ink, a, true)
            6 -> NativeIcons.grid(c, cx, cy, s, ink, a)
            else -> NativeIcons.gear(c, cx, cy, s, ink, a)
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        setPrimaryShape(RectF(0f, 0f, w.toFloat(), h.toFloat()), 0f)
    }
}
