package com.glasslauncher

import android.animation.ValueAnimator
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import com.example.liquidglass.GlassMaterial
import com.example.liquidglass.LiquidGlassView
import java.util.concurrent.ExecutorService

/**
 * Compact floating Liquid Glass Profile Switcher with avatar photos (100+ categorized Marvel/Gaming/Movies/Animated/Sci-Fi),
 * profile renaming, and DualShock/DualSense button prompts.
 */
class ProfileSwitcherView(
    context: Context,
    private val home: NativeHomeView,
    private val worker: ExecutorService,
    private val prefs: SharedPreferences?,
    private val onSelect: (String) -> Unit,
    private val onAdd: () -> Unit,
    private val onRename: (String) -> Unit,
    private val onClose: () -> Unit,
) : FrameLayout(context) {
    companion object {
        private val AVATAR_COLORS = intArrayOf(0xFF2B7FFF.toInt(), 0xFF22B89A.toInt(), 0xFF9366FF.toInt(), 0xFFF26D5B.toInt())
        private const val PICKER_COLS = 6
        private const val PICKER_ROWS = 3
    }

    private val glassCard = LiquidGlassView(context).apply {
        setBackgroundColor(Color.TRANSPARENT)
        material = GlassMaterial.CLEAR
        glassTint = Color.argb(12, 245, 250, 255)
        blurAmount = .028f
        saturation = 138f
        displacementScale = 38f
        bevelWidth = 30f
        refractionHeight = 72f
        enableCompatibleRefraction()
        enableDynamicBackground = false
        enableOptimizedCapture = true
        downsampleScale = recommendedGlassDownsample()
        globalDownsampleFactor = .25f
        enablePressEffect = false
        enableSensorHighlight = false
        isFocusable = false
        isClickable = false
    }

    private val contentView = object : View(context) {
        init { isFocusable = false; isClickable = false; setBackgroundColor(Color.TRANSPARENT) }
        override fun onDraw(canvas: Canvas) = drawContent(canvas)
    }

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3f }
    private val title = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = NativeTypography.bold; textSize = 36f; textAlign = Paint.Align.CENTER }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = NativeTypography.semibold; textSize = 30f; textAlign = Paint.Align.CENTER }
    private val namePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = NativeTypography.semibold; textSize = 21f; textAlign = Paint.Align.CENTER }
    private val tabPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = NativeTypography.semibold; textSize = 20f; textAlign = Paint.Align.CENTER }
    init {
        NativeTypography.addListener {
            title.typeface = NativeTypography.bold
            label.typeface = NativeTypography.semibold
            namePaint.typeface = NativeTypography.semibold
            tabPaint.typeface = NativeTypography.semibold
            postInvalidate()
        }
    }
    private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val shaderMatrix = Matrix()
    private val panel = RectF()
    private val tmpRect = RectF()
    private var profiles = arrayOf("Tristan", "Guest")
    private var active = "Tristan"
    private var selected = 0
    private var dark = true
    private var openAmt = 0f
    private var openAnim: ValueAnimator? = null

    // Avatar photo picker sub-mode
    private var avatarPickerOpen = false
    private var pickerCategory = 0
    private var pickerSelected = 0
    private var pickerScrollRow = 0

    private var backdropProvider: (() -> View)? = null
    private var boundBackdrop: View? = null

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        clipChildren = false
        clipToPadding = false
        setBackgroundColor(Color.TRANSPARENT)
        val full = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        addView(glassCard, full)
        addView(contentView, full)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun bindBackdrop(root: View) { backdropProvider = null; bindBackdropSource(root) }
    fun bindBackdrop(provider: () -> View, @Suppress("UNUSED_PARAMETER") moving: () -> Boolean) {
        backdropProvider = provider
        backdropProvider?.invoke()?.let(::bindBackdropSource)
    }

    private fun bindBackdropSource(source: View) {
        if (boundBackdrop === source) return
        boundBackdrop = source
        glassCard.backdropSource = source
        glassCard.invalidate()
    }

    fun show(profileNames: Array<String>, current: String, darkMode: Boolean) {
        profiles = profileNames
        active = current
        dark = darkMode
        avatarPickerOpen = false
        selected = profiles.indexOf(current).coerceAtLeast(0)
        visibility = VISIBLE
        backdropProvider?.invoke()?.let(::bindBackdropSource)
        updateGlassShape()
        glassCard.invalidate()
        // Preload saved profile avatars
        for (p in profiles) {
            ProfileAvatars.savedUrl(prefs, p)?.let { url ->
                ProfileAvatars.loadBitmap(url, worker) { post { contentView.invalidate() } }
            }
        }
        requestFocus()
        openAnim?.cancel()
        openAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 240L
            interpolator = NativeHomeView.EASE
            addUpdateListener { openAmt = it.animatedValue as Float; alpha = openAmt; contentView.invalidate() }
            start()
        }
    }

    fun isOpen() = visibility == VISIBLE

    private fun openAvatarPicker() {
        if (selected >= profiles.size) return
        avatarPickerOpen = true
        pickerSelected = 0
        pickerScrollRow = 0
        updateGlassShape()
        glassCard.invalidate()
        loadCurrentCategory()
        contentView.invalidate()
    }

    private fun loadCurrentCategory() {
        val cat = ProfileAvatars.CATEGORIES[pickerCategory]
        ProfileAvatars.fetchCategory(cat, worker) {
            post {
                ProfileAvatars.optionsForCategory(cat).take(PICKER_COLS * PICKER_ROWS).forEach { opt ->
                    ProfileAvatars.loadBitmap(opt.url, worker) { post { contentView.invalidate() } }
                }
                contentView.invalidate()
            }
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (!isOpen()) return false
        if (avatarPickerOpen) return handleAvatarPickerKey(keyCode, event)
        when (keyCode) {
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_BUTTON_B -> { home.host.playBack(); onClose(); return true }
            KeyEvent.KEYCODE_DPAD_LEFT -> { home.host.playNav(); selected = (selected - 1).coerceAtLeast(0) }
            KeyEvent.KEYCODE_DPAD_RIGHT -> { home.host.playNav(); selected = (selected + 1).coerceAtMost(profiles.size) }
            KeyEvent.KEYCODE_BUTTON_L1 -> { if (event.repeatCount == 0) selected = (selected - 1).coerceAtLeast(0) }
            KeyEvent.KEYCODE_BUTTON_R1 -> { if (event.repeatCount == 0) selected = (selected + 1).coerceAtMost(profiles.size) }
            KeyEvent.KEYCODE_BUTTON_X -> {
                if (event.repeatCount == 0 && selected < profiles.size) onRename(profiles[selected])
                return true
            }
            KeyEvent.KEYCODE_BUTTON_Y -> {
                if (event.repeatCount == 0 && selected < profiles.size) openAvatarPicker()
                return true
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A -> {
                if (event.repeatCount == 0) if (selected == profiles.size) onAdd() else onSelect(profiles[selected])
                return true
            }
            else -> return true
        }
        contentView.invalidate()
        return true
    }

    private var pickerSubCategory = 0
    /** 0 = avatar grid, 1 = subcategory bar, 2 = category bar (zero L2/R2 dependency!). */
    private var pickerFocusZone = 0
    private var avatarSearchResults: List<ProfileAvatars.AvatarOption>? = null
    private var avatarSearchQuery: String = ""

    private fun currentAvatarOptions(): List<ProfileAvatars.AvatarOption> {
        avatarSearchResults?.let { return it }
        val cat = ProfileAvatars.CATEGORIES[pickerCategory]
        val subs = ProfileAvatars.subcategoriesFor(cat)
        val sub = subs.getOrElse(pickerSubCategory) { "All" }
        return ProfileAvatars.optionsForCategory(cat, sub)
    }

    private fun promptAvatarSearch() {
        val input = android.widget.EditText(context).apply {
            hint = "Search GTA, Master Chief, Spider-Man, Disney…"
            setText(avatarSearchQuery)
            setSingleLine(true)
        }
        android.app.AlertDialog.Builder(context)
            .setTitle("Search Profile Photos")
            .setView(input)
            .setPositiveButton("Search") { _, _ ->
                val q = input.text?.toString()?.trim().orEmpty()
                avatarSearchQuery = q
                if (q.isEmpty()) {
                    avatarSearchResults = null
                    pickerSelected = 0; pickerScrollRow = 0
                    contentView.invalidate()
                } else {
                    avatarSearchResults = emptyList()
                    pickerSelected = 0; pickerScrollRow = 0
                    contentView.invalidate()
                    ProfileAvatars.searchOnline(q) { res ->
                        post {
                            avatarSearchResults = res
                            res.take(PICKER_COLS * PICKER_ROWS).forEach { opt ->
                                ProfileAvatars.loadBitmap(opt.url, worker) { post { contentView.invalidate() } }
                            }
                            contentView.invalidate()
                        }
                    }
                }
            }
            .setNeutralButton("Clear") { _, _ ->
                avatarSearchQuery = ""
                avatarSearchResults = null
                pickerSelected = 0; pickerScrollRow = 0
                contentView.invalidate()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun handleAvatarPickerKey(keyCode: Int, event: KeyEvent): Boolean {
        val options = currentAvatarOptions()
        val cat = ProfileAvatars.CATEGORIES[pickerCategory]
        val subs = ProfileAvatars.subcategoriesFor(cat)
        when (keyCode) {
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_BUTTON_B -> {
                home.host.playBack()
                if (avatarSearchResults != null) {
                    avatarSearchResults = null; avatarSearchQuery = ""
                    pickerSelected = 0; pickerScrollRow = 0
                    contentView.invalidate()
                    return true
                }
                avatarPickerOpen = false
                updateGlassShape()
                glassCard.invalidate()
                contentView.invalidate()
                return true
            }
            KeyEvent.KEYCODE_BUTTON_Y, KeyEvent.KEYCODE_SEARCH -> {
                if (event.repeatCount == 0) {
                    home.host.playOpen()
                    promptAvatarSearch()
                }
                return true
            }
            KeyEvent.KEYCODE_BUTTON_L1 -> {
                if (event.repeatCount == 0) {
                    home.host.playNav()
                    avatarSearchResults = null; avatarSearchQuery = ""
                    pickerCategory = (pickerCategory - 1 + ProfileAvatars.CATEGORIES.size) % ProfileAvatars.CATEGORIES.size
                    pickerSubCategory = 0; pickerSelected = 0; pickerScrollRow = 0
                    loadCurrentCategory()
                }
                return true
            }
            KeyEvent.KEYCODE_BUTTON_R1 -> {
                if (event.repeatCount == 0) {
                    home.host.playNav()
                    avatarSearchResults = null; avatarSearchQuery = ""
                    pickerCategory = (pickerCategory + 1) % ProfileAvatars.CATEGORIES.size
                    pickerSubCategory = 0; pickerSelected = 0; pickerScrollRow = 0
                    loadCurrentCategory()
                }
                return true
            }
            KeyEvent.KEYCODE_BUTTON_L2 -> {
                if (event.repeatCount == 0 && subs.size > 1) {
                    home.host.playNav()
                    avatarSearchResults = null
                    pickerSubCategory = (pickerSubCategory - 1 + subs.size) % subs.size
                    pickerSelected = 0; pickerScrollRow = 0
                    contentView.invalidate()
                }
                return true
            }
            KeyEvent.KEYCODE_BUTTON_R2 -> {
                if (event.repeatCount == 0 && subs.size > 1) {
                    home.host.playNav()
                    avatarSearchResults = null
                    pickerSubCategory = (pickerSubCategory + 1) % subs.size
                    pickerSelected = 0; pickerScrollRow = 0
                    contentView.invalidate()
                }
                return true
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                home.host.playNav()
                when (pickerFocusZone) {
                    2 -> {
                        avatarSearchResults = null; avatarSearchQuery = ""
                        pickerCategory = (pickerCategory - 1 + ProfileAvatars.CATEGORIES.size) % ProfileAvatars.CATEGORIES.size
                        pickerSubCategory = 0; pickerSelected = 0; pickerScrollRow = 0
                        loadCurrentCategory()
                    }
                    1 -> if (subs.size > 1) {
                        pickerSubCategory = (pickerSubCategory - 1 + subs.size) % subs.size
                        pickerSelected = 0; pickerScrollRow = 0
                    }
                    else -> if (pickerSelected > 0) pickerSelected--
                }
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                home.host.playNav()
                when (pickerFocusZone) {
                    2 -> {
                        avatarSearchResults = null; avatarSearchQuery = ""
                        pickerCategory = (pickerCategory + 1) % ProfileAvatars.CATEGORIES.size
                        pickerSubCategory = 0; pickerSelected = 0; pickerScrollRow = 0
                        loadCurrentCategory()
                    }
                    1 -> if (subs.size > 1) {
                        pickerSubCategory = (pickerSubCategory + 1) % subs.size
                        pickerSelected = 0; pickerScrollRow = 0
                    }
                    else -> if (pickerSelected < options.lastIndex) pickerSelected++
                }
            }
            KeyEvent.KEYCODE_DPAD_UP -> {
                home.host.playNav()
                when (pickerFocusZone) {
                    0 -> if (pickerSelected >= PICKER_COLS) pickerSelected -= PICKER_COLS
                         else pickerFocusZone = if (avatarSearchResults == null && subs.size > 1) 1 else 2
                    1 -> pickerFocusZone = 2
                }
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                home.host.playNav()
                when (pickerFocusZone) {
                    2 -> pickerFocusZone = if (avatarSearchResults == null && subs.size > 1) 1 else 0
                    1 -> pickerFocusZone = 0
                    else -> if (pickerSelected + PICKER_COLS <= options.lastIndex) pickerSelected += PICKER_COLS
                }
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A -> {
                if (pickerFocusZone != 0) {
                    home.host.playClick(); pickerFocusZone = 0; contentView.invalidate(); return true
                }
                if (event.repeatCount == 0 && selected < profiles.size) {
                    options.getOrNull(pickerSelected)?.let { chosen ->
                        home.host.playClick()
                        ProfileAvatars.saveUrl(prefs, profiles[selected], chosen.url)
                        ProfileAvatars.loadBitmap(chosen.url, worker) { post { contentView.invalidate(); home.invalidate() } }
                        home.invalidate()
                        avatarPickerOpen = false
                        avatarSearchResults = null; avatarSearchQuery = ""
                        updateGlassShape()
                        glassCard.invalidate()
                        contentView.invalidate()
                    }
                }
                return true
            }
            else -> return true
        }
        val row = pickerSelected / PICKER_COLS
        if (row < pickerScrollRow) pickerScrollRow = row
        else if (row >= pickerScrollRow + PICKER_ROWS) pickerScrollRow = row - PICKER_ROWS + 1
        contentView.invalidate()
        return true
    }

    private fun computePanelRect(): RectF {
        return if (avatarPickerOpen) {
            RectF(210f, 140f, 1710f, 940f)
        } else {
            val total = profiles.size + 1
            val w = maxOf(680f, minOf(1520f, total * 196f + 160f))
            val h = 420f
            RectF((NativeHomeView.W - w) / 2f, (NativeHomeView.H - h) / 2f, (NativeHomeView.W + w) / 2f, (NativeHomeView.H + h) / 2f)
        }
    }

    private fun updateGlassShape() {
        if (width <= 0) return
        val scale = width / NativeHomeView.W
        if (avatarPickerOpen) {
            glassCard.blurAmount = .028f
            glassCard.displacementScale = 38f
            glassCard.refractionHeight = 72f
            glassCard.glassTint = Color.argb(12, 245, 250, 255)
            val rect = computePanelRect()
            glassCard.setPrimaryShape(
                RectF(rect.left * scale, rect.top * scale, rect.right * scale, rect.bottom * scale),
                52f * scale,
            )
        } else {
            // Full-screen heavily blurred live wallpaper/aerial background with ZERO other UI (1:1 Apple tvOS Profile Switcher)
            glassCard.blurAmount = .62f
            glassCard.displacementScale = 0f
            glassCard.refractionHeight = 0f
            glassCard.glassTint = Color.argb(72, 12, 20, 38)
            glassCard.setPrimaryShape(RectF(0f, 0f, width.toFloat(), height.toFloat()), 0f)
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        updateGlassShape()
    }

    private fun drawContent(canvas: Canvas) {
        val scale = width / NativeHomeView.W
        val p = openAmt.coerceIn(0f, 1f)
        canvas.save(); canvas.scale(scale, scale)

        if (avatarPickerOpen) {
            fill.color = Color.argb((34 * p).toInt(), 4, 8, 16)
            canvas.drawRect(0f, 0f, NativeHomeView.W, NativeHomeView.H, fill)
            val rect = computePanelRect()
            panel.set(rect)
            fill.color = Color.argb((24 * p).toInt(), 14, 20, 34)
            canvas.drawRoundRect(panel, 52f, 52f, fill)
            stroke.strokeWidth = 2.0f
            stroke.color = Color.argb((178 * p).toInt(), 255, 255, 255)
            canvas.drawRoundRect(panel, 52f, 52f, stroke)
            drawAvatarPicker(canvas, p)
        } else {
            // Soft atmospheric vignette over the full-screen blurred wallpaper/aerial — no modal box!
            fill.color = Color.argb((54 * p).toInt(), 8, 14, 28)
            canvas.drawRect(0f, 0f, NativeHomeView.W, NativeHomeView.H, fill)
            drawProfiles(canvas, p)
        }

        canvas.restore()
    }

    /** 1:1 Apple tvOS full-screen Profile Switcher: clean centered horizontal circles on blurred wallpaper, zero clutter. */
    private fun drawProfiles(canvas: Canvas, p: Float) {
        val total = profiles.size + 1
        val spacing = 228f
        val startX = NativeHomeView.W / 2f - (total - 1) * spacing / 2f
        val centerY = NativeHomeView.H * 0.48f

        for (i in 0 until total) {
            val cx = startX + i * spacing
            val cy = centerY
            val add = i == profiles.size
            val focused = i == selected
            val activeProfile = !add && profiles[i] == active
            val r = if (focused) 94f else 80f

            // Subtle drop shadow under each floating circle
            fill.color = Color.argb(((if (focused) 90 else 50) * p).toInt(), 0, 0, 0)
            canvas.drawCircle(cx, cy + 10f, r, fill)

            val avatarBmp = if (!add) ProfileAvatars.cachedBitmap(ProfileAvatars.savedUrl(prefs, profiles[i])) else null
            if (avatarBmp != null) {
                drawCircularBitmap(canvas, avatarBmp, cx, cy, r)
            } else {
                fill.color = if (add) Color.argb((78 * p).toInt(), 220, 232, 255) else {
                    val base = AVATAR_COLORS[i % AVATAR_COLORS.size]
                    Color.argb(((if (focused) 242 else 205) * p).toInt(), Color.red(base), Color.green(base), Color.blue(base))
                }
                canvas.drawCircle(cx, cy, r, fill)
                label.color = Color.WHITE
                label.textSize = if (add) 66f else 44f
                val initials = if (add) "+" else NativeHomeConfig.initials(profiles[i])
                canvas.drawText(initials, cx, cy + (if (add) 22f else 16f), label)
                label.textSize = 30f
            }

            if (add) {
                stroke.strokeWidth = 2.0f; stroke.color = Color.argb((170 * p).toInt(), 255, 255, 255)
                canvas.drawCircle(cx, cy, r, stroke)
            }

            if (focused) {
                stroke.strokeWidth = 4.2f
                stroke.color = Color.argb((255 * p).toInt(), 255, 255, 255)
                canvas.drawCircle(cx, cy, r + 6f, stroke)
            }

            if (activeProfile) {
                fill.color = 0xFF3ACB8A.toInt()
                canvas.drawCircle(cx + r * 0.68f, cy - r * 0.68f, 14f, fill)
                stroke.strokeWidth = 2.4f; stroke.color = Color.WHITE
                canvas.drawCircle(cx + r * 0.68f, cy - r * 0.68f, 14f, stroke)
            }

            namePaint.textSize = if (focused) 25f else 22f
            namePaint.color = Color.argb(((if (focused) 255 else 210) * p).toInt(), 255, 255, 255)
            namePaint.setShadowLayer(8f, 0f, 2f, 0x88000000.toInt())
            canvas.drawText(if (add) "" else profiles[i], cx, cy + r + 38f, namePaint)
            namePaint.setShadowLayer(0f, 0f, 0f, 0)
        }

        val prompts = if (selected < profiles.size) {
            listOf(
                PlayStationPrompts.Item(PlayStationPrompts.Button.CROSS, "SELECT"),
                PlayStationPrompts.Item(PlayStationPrompts.Button.SQUARE, "RENAME"),
                PlayStationPrompts.Item(PlayStationPrompts.Button.TRIANGLE, "PHOTO"),
                PlayStationPrompts.Item(PlayStationPrompts.Button.CIRCLE, "CLOSE"),
            )
        } else {
            listOf(
                PlayStationPrompts.Item(PlayStationPrompts.Button.CROSS, "ADD PROFILE"),
                PlayStationPrompts.Item(PlayStationPrompts.Button.CIRCLE, "CLOSE"),
            )
        }
        PlayStationPrompts.drawCenteredBar(canvas, prompts, NativeHomeView.W / 2f, NativeHomeView.H - 64f, textSize = 18f, alpha = p * 0.88f, gap = 34f)
    }

    private fun drawAvatarPicker(canvas: Canvas, p: Float) {
        val profileName = profiles.getOrNull(selected).orEmpty()
        title.color = Color.argb((245 * p).toInt(), 255, 255, 255)
        canvas.drawText("Choose Photo for $profileName", panel.centerX(), panel.top + 64f, title)

        // Category pills (8 organised categories: Rockstar Games, PlayStation, Xbox, Disney & Pixar, Marvel & DC, Anime, Movies & TV, Music)
        val cats = ProfileAvatars.CATEGORIES
        val tabW = 166f
        val tabGap = 10f
        val totalTabW = cats.size * tabW + (cats.size - 1) * tabGap
        var tx = panel.centerX() - totalTabW / 2f
        val ty = panel.top + 96f
        val savedTabSize = tabPaint.textSize
        tabPaint.textSize = 18f
        for (i in cats.indices) {
            val activeCat = avatarSearchResults == null && i == pickerCategory
            tmpRect.set(tx, ty, tx + tabW, ty + 46f)
            fill.color = if (activeCat) Color.WHITE else Color.argb((38 * p).toInt(), 255, 255, 255)
            canvas.drawRoundRect(tmpRect, 23f, 23f, fill)
            tabPaint.color = if (activeCat) 0xFF141822.toInt() else Color.WHITE
            canvas.drawText(cats[i], tmpRect.centerX(), ty + 30f, tabPaint)
            tx += tabW + tabGap
        }
        // Subcategory pills row (L2/R2 to browse subcategories within each category!)
        val subs = ProfileAvatars.subcategoriesFor(cats[pickerCategory])
        val subY = ty + 54f
        if (avatarSearchResults == null && subs.size > 1) {
            val maxVisibleSubs = minOf(subs.size, 6)
            val startSub = (pickerSubCategory - 2).coerceIn(0, maxOf(0, subs.size - maxVisibleSubs))
            val subW = 200f
            val subGap = 10f
            val totalSubW = maxVisibleSubs * subW + (maxVisibleSubs - 1) * subGap
            var sx = panel.centerX() - totalSubW / 2f
            tabPaint.textSize = 15.5f
            for (k in 0 until maxVisibleSubs) {
                val sIdx = startSub + k
                val activeSub = sIdx == pickerSubCategory
                tmpRect.set(sx, subY, sx + subW, subY + 34f)
                fill.color = if (activeSub) Color.argb((215 * p).toInt(), 48, 140, 255) else Color.argb((28 * p).toInt(), 255, 255, 255)
                canvas.drawRoundRect(tmpRect, 17f, 17f, fill)
                tabPaint.color = Color.WHITE
                val label = if (subs[sIdx].length > 18) subs[sIdx].take(17) + "…" else subs[sIdx]
                canvas.drawText(label, tmpRect.centerX(), subY + 23f, tabPaint)
                sx += subW + subGap
            }
        }
        tabPaint.textSize = savedTabSize

        val options = currentAvatarOptions()
        if (options.isEmpty()) {
            namePaint.color = Color.argb((190 * p).toInt(), 255, 255, 255)
            val msg = if (avatarSearchResults != null) "No avatars matching “$avatarSearchQuery”" else "Loading ${cats[pickerCategory]} avatars…"
            canvas.drawText(msg, panel.centerX(), panel.centerY(), namePaint)
        } else {
            val cellW = 210f
            val cellH = 166f
            val gridLeft = panel.centerX() - (PICKER_COLS * cellW) / 2f
            val gridTop = panel.top + 206f
            val startIdx = pickerScrollRow * PICKER_COLS
            val endIdx = minOf(options.size, startIdx + PICKER_COLS * PICKER_ROWS)
            for (idx in startIdx until endIdx) {
                val local = idx - startIdx
                val r = local / PICKER_COLS
                val c = local % PICKER_COLS
                val cx = gridLeft + c * cellW + cellW / 2f
                val cy = gridTop + r * cellH + 74f
                val focused = idx == pickerSelected
                val rad = if (focused) 64f else 56f
                val opt = options[idx]
                val bmp = ProfileAvatars.cachedBitmap(opt.url)
                if (bmp == null) {
                    ProfileAvatars.loadBitmap(opt.url, worker) { post { contentView.invalidate() } }
                    fill.color = Color.argb((54 * p).toInt(), 255, 255, 255)
                    canvas.drawCircle(cx, cy, rad, fill)
                } else {
                    drawCircularBitmap(canvas, bmp, cx, cy, rad)
                }
                if (focused) {
                    stroke.strokeWidth = 3.4f; stroke.color = Color.WHITE
                    canvas.drawCircle(cx, cy, rad + 6f, stroke)
                }
            }
        }

        // Focused avatar name + specific game/show subcategory badge + total count
        val focusedOpt = options.getOrNull(pickerSelected)
        if (focusedOpt != null) {
            namePaint.color = Color.argb((240 * p).toInt(), 255, 255, 255)
            canvas.drawText(
                "${focusedOpt.label}  ·  ${focusedOpt.subcategory}  (${pickerSelected + 1}/${options.size})",
                panel.centerX(),
                panel.bottom - 76f,
                namePaint,
            )
        }

        PlayStationPrompts.drawCenteredBar(
            canvas,
            listOf(
                PlayStationPrompts.Item(PlayStationPrompts.Button.CROSS, "APPLY"),
                PlayStationPrompts.Item(PlayStationPrompts.Button.TRIANGLE, "SEARCH"),
                PlayStationPrompts.Item(PlayStationPrompts.Button.L1, "PREV CAT"),
                PlayStationPrompts.Item(PlayStationPrompts.Button.R1, "NEXT CAT"),
                PlayStationPrompts.Item(PlayStationPrompts.Button.CIRCLE, "BACK"),
            ),
            panel.centerX(),
            panel.bottom - 34f,
            textSize = 17f,
            alpha = p * 0.92f,
            gap = 22f,
        )
    }

    private fun drawCircularBitmap(canvas: Canvas, bmp: Bitmap, cx: Float, cy: Float, radius: Float) {
        val shader = BitmapShader(bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        val diameter = radius * 2f
        val scale = maxOf(diameter / bmp.width, diameter / bmp.height)
        val dx = cx - bmp.width * scale / 2f
        val dy = cy - bmp.height * scale / 2f
        shaderMatrix.setScale(scale, scale)
        shaderMatrix.postTranslate(dx, dy)
        shader.setLocalMatrix(shaderMatrix)
        bmpPaint.shader = shader
        canvas.drawCircle(cx, cy, radius, bmpPaint)
        bmpPaint.shader = null
    }
}
