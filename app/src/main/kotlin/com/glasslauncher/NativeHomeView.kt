package com.glasslauncher

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.TimeInterpolator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Camera
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Trace
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.PathInterpolator
import androidx.dynamicanimation.animation.FloatValueHolder
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import java.util.Calendar

/**
 * Native prototype of the Glass home screen: one custom View that draws the whole screen (wallpaper, clock, two glass
 * docks of cards, header buttons, Control Centre panel, toast). Geometry is the WebView layout at 1920x1080 in device
 * pixels (docs/nativeui/PARITY_CHECKLIST.md); other sizes scale uniformly. Nothing here touches PackageManager, disk or
 * JNI: artwork, installed apps and Control Centre state arrive from NativeHomeActivity's worker thread.
 */
class NativeHomeView(ctx: Context, @JvmField val cfg: NativeHomeConfig, @JvmField val host: Host) : View(ctx) {
    interface Host {
        fun launch(card: NativeHomeConfig.Card)
        fun openSettings(kind: String)
        fun controlCentreAction(id: String, delta: Int)
        fun playNav()
        fun playClick()
        fun playBack() = playNav()
        fun playOpen() = playClick()
        fun profileNames(): Array<String> = arrayOf(activeProfileName())
        fun selectProfileByName(name: String) = Unit
        fun addNewProfile() = Unit
        fun renameProfileByName(name: String) = Unit
        fun openSearch()
        fun launchRecent()
        fun exitPrototype()
        fun persistHomeLayout(json: String)
        fun activeProfileName(): String = "Tristan"
        fun profileAvatarBitmap(name: String): Bitmap? = null
        fun saveProfileTheme(dark: Boolean)
        fun openProfileSwitcher()
        fun openSettingsPage(kind: String) = openSettingsScreen()
        fun openWallpapersChooser() = openSettingsScreen()
        fun openSoundPacksPage() = openSettingsScreen()
        fun openAppStore() = Unit
        fun openSettingsScreen()
        /**
         * The full-size wallpaper for [dark] is not loaded (only the theme on screen keeps one). True if it will arrive
         * through [wallpaperLoaded]; the theme crossfade waits for it.
         */
        fun wallpaperNeeded(dark: Boolean): Boolean = false
    }

    fun interface Setter { fun set(v: Float) }

    companion object {
        // ---- geometry (px at 1920x1080) ----
        const val W = 1920f
        const val H = 1080f
        const val TILE_W = 272f
        const val TILE_H = 153f
        const val TILE_R = 22f
        const val GAP = 12f
        const val PAD_X = 72f
        const val PAD_Y = 24f
        const val DOCK_W = 1760f
        const val DOCK_H = 210f
        const val DOCK_R = 48f
        const val ROW_GAP = 20f
        const val ROW0_TOP = 730f
        const val ROWS_SHIFT = 230f
        const val HEAD_LIFT = 0f
        const val ROWS_HALO = 60f
        const val FADE_TOP_START = 134f
        const val FADE_TOP_END = 158f
        const val FADE_BOT_START = 992f
        const val FADE_BOT_END = 1072f
        const val HEAD_SCALE = 1f
        const val BTN_R = 34f
        const val BTN_Y = 94f
        const val BTN_SEARCH_X = 1746f
        const val BTN_CC_X = 1814f
        const val REC_X = 72f
        const val REC_Y = 60f
        const val REC_W = 328f
        const val REC_H_EMPTY = 101f
        const val REC_H_HAS = 142f
        const val HDR_BASE = 1000
        const val RTHUMB_W = 122f
        const val RTHUMB_H = 73f

        @JvmField val EASE = PathInterpolator(.2f, .8f, .2f, 1f)   // --ease
        /** Short damped overshoot for the tvOS-style focus lift. */
        @JvmField val FOCUS_SPRING = PathInterpolator(.18f, 1.16f, .32f, 1f)
        /** ValueAnimator's default, set explicitly because anim() reuses animators. */
        @JvmField val ACCEL_DECEL = AccelerateDecelerateInterpolator()
        val REGULAR: Typeface get() = NativeTypography.regular
        val MEDIUM: Typeface get() = NativeTypography.medium
        val SEMIBOLD: Typeface get() = NativeTypography.semibold
        val BOLD: Typeface get() = NativeTypography.bold

        @JvmStatic fun isNight(c: Calendar): Boolean { val h = c.get(Calendar.HOUR_OF_DAY); return h >= 19 || h < 7 }   // theme.js

        @JvmStatic fun blend(a: Int, b: Int, t: Float): Int =
            Color.argb((Color.alpha(a) + (Color.alpha(b) - Color.alpha(a)) * t).toInt(), (Color.red(a) + (Color.red(b) - Color.red(a)) * t).toInt(),
                (Color.green(a) + (Color.green(b) - Color.green(a)) * t).toInt(), (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t).toInt())

        /** White silhouette of a black-on-transparent icon (UI_ICONS invert:true), for the moonsun PNGs. */
        @JvmStatic fun tint(color: Int): PorterDuffColorFilter = PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN)
    }

    // ---- state ----
    @JvmField var dark = false
    @JvmField var zone = 0            // 0 rows, 1 header
    @JvmField var vpos = 0
    @JvmField var hdrIdx = 0
    @JvmField var sideIdx = 1
    @JvmField val col = IntArray(cfg.rows.size)
    /** Full-size wallpapers with the home shade baked in (NativeArt.shaded). Only the theme on screen keeps one. */
    @JvmField var wallLight: Bitmap? = null
    @JvmField var wallDark: Bitmap? = null
    @JvmField var blurLight: Bitmap? = null
    @JvmField var blurDark: Bitmap? = null
    @JvmField val artLight: Array<Array<Bitmap?>> = Array(cfg.rows.size) { arrayOfNulls<Bitmap>(cfg.rows[it].cards.size) }
    @JvmField val artDark: Array<Array<Bitmap?>> = Array(cfg.rows.size) { arrayOfNulls<Bitmap>(cfg.rows[it].cards.size) }
    /** Theme-independent card images (overrides / installed-app icons), already composited at tile size. */
    @JvmField val cardIcon: Array<Array<Bitmap?>> = Array(cfg.rows.size) { arrayOfNulls<Bitmap>(cfg.rows[it].cards.size) }
    /** Catalog-sourced app marks for each background theme; native PackageManager art remains the offline fallback. */
    @JvmField val cardLogoLight: Array<Array<Bitmap?>> = Array(cfg.rows.size) { arrayOfNulls<Bitmap>(cfg.rows[it].cards.size) }
    @JvmField val cardLogoDark: Array<Array<Bitmap?>> = Array(cfg.rows.size) { arrayOfNulls<Bitmap>(cfg.rows[it].cards.size) }
    /** Android TV's live 16:9 application banners, kept separate from square launcher icons. */
    @JvmField val cardBanner: Array<Array<Bitmap?>> = Array(cfg.rows.size) { arrayOfNulls<Bitmap>(cfg.rows[it].cards.size) }
    private val labels: Array<Array<String>> = Array(cfg.rows.size) { r -> Array(cfg.rows[r].cards.size) { HomeArt.label(cfg.rows[r].cards[it]) } }
    @JvmField var dockShadow: Bitmap? = null
    @JvmField var tileShadow: Bitmap? = null
    @JvmField var clock = ""
    @JvmField var idleClock = "12:00"
    @JvmField var date = ""
    @JvmField var ccTime = ""
    private var toast: String? = null
    private var toastUntil = 0L

    // ---- Recently Used (set by the activity; strings/lines are precomputed so onDraw never allocates) ----
    private var recentOn = false
    private var recentLines: List<String> = emptyList()
    private var recentInitials = "?"
    private var recentLight: Bitmap? = null
    private var recentDark: Bitmap? = null
    private var pointerX = -1e4f
    private var pointerY = -1e4f
    private var wheelAt = 0L
    private var heldStickDir = 0
    private var stickTiltX = 0f
    private var stickTiltY = 0f
    private var navTiltX = 0f
    private var navTiltY = 0f
    private var navTiltMix = 0f
    private val stickRepeat = object : Runnable {
        override fun run() {
            if (heldStickDir != 0) {
                onKeyDown(heldStickDir, KeyEvent(KeyEvent.ACTION_DOWN, heldStickDir))
                postDelayed(this, 175L)
            }
        }
    }
    private var downTarget = -1
    private var editMode = false
    private var editSourceRow = -1
    private var editSourceCol = -1
    private var profileName = host.activeProfileName()
    private var profileInitials = NativeHomeConfig.initials(profileName)
    private var trendingMode = false

    // ---- animated values ----
    private var darkMix = 0f
    private var scroll = 0f
    private var focusAmt = 1f
    private var shine = 1f
    private var btnAmt = 1f
    private var ccMix = 0f
    private var profileSwitcherOpen = false
    private var toastMix = 0f
    private var aDark: ValueAnimator? = null
    private var aScroll: ValueAnimator? = null
    private var focusSpring: SpringAnimation? = null
    private var tiltSpring: SpringAnimation? = null
    private var ccSpring: SpringAnimation? = null
    private val focusValue = FloatValueHolder(1f)
    private val tiltValue = FloatValueHolder(0f)
    private val ccValue = FloatValueHolder(0f)
    private var aShine: ValueAnimator? = null
    private var aBtn: ValueAnimator? = null
    private var aToast: ValueAnimator? = null
    private var aScrollTarget = 0f
    /** The theme flipped but its wallpaper is still being decoded: the crossfade starts in [wallpaperLoaded]. */
    private var crossfadePending = false
    private var darkTarget = 0f
    // allocated once: anim() binds a setter when it creates an animator, so key presses allocate no lambdas
    private val setDarkMix = Setter { darkMix = it }
    private val setScroll = Setter { scroll = it }
    private val setFocus = Setter { focusAmt = it }
    private val setShine = Setter { shine = it }
    private val setBtn = Setter { btnAmt = it }
    private val setTilt = Setter { navTiltMix = it }
    private val setCc = Setter { ccMix = it }
    private val setToast = Setter { toastMix = it; toastLayer?.invalidate() }
    private val darkSettled = object : AnimatorListenerAdapter() {
        private var canceled = false
        override fun onAnimationStart(animation: Animator) { canceled = false }
        override fun onAnimationCancel(animation: Animator) { canceled = true }
        override fun onAnimationEnd(animation: Animator) {
            // the float lerp can stop a hair short of 1, which would keep drawing both wallpapers (dark at alpha 254)
            if (!canceled) darkMix = darkTarget
            trimWallpapers()
        }
    }

    private val pBmp = Paint(Paint.FILTER_BITMAP_FLAG)
    private val posterClipPath = Path()
    private val pFill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pStroke = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pText = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pGlass = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val pShadow = Paint(Paint.FILTER_BITMAP_FLAG)
    private val pShade = Paint()
    private val pMask = Paint()
    private var maskGrad: LinearGradient? = null
    private val pSheen = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pShine = Paint(Paint.ANTI_ALIAS_FLAG)
    /** The screensaver clock is drawn by a glyph-masked LiquidGlassView over the live Aerial backdrop. */
    var idleClockOverlay: ((String, Boolean, Float) -> Unit)? = null
    private val r = RectF()
    private val lm = Matrix()
    private val tiltMatrix = Matrix()
    private val camera = Camera()
    private val heroShade = LinearGradient(320f, 0f, 1540f, 0f, intArrayOf(0xFF0B0B14.toInt(), 0xA60B0B14.toInt(), 0x000B0B14), floatArrayOf(0f, .48f, 1f), Shader.TileMode.CLAMP)
    private val sidebarNames = arrayOf("Search", "All Apps", "App Store", "Settings")
    private val appCardLight: Array<Array<LinearGradient>> = Array(cfg.rows.size) { ri ->
        Array(cfg.rows[ri].cards.size) { ci ->
            val accent = cfg.rows[ri].cards[ci].accent
            val lightTint = Color.argb(255, (Color.red(accent) * .07f + 248).toInt(), (Color.green(accent) * .07f + 249).toInt(), (Color.blue(accent) * .07f + 252).toInt())
            LinearGradient(0f, 0f, TILE_W, TILE_H,
                intArrayOf(0xFFF3F4FA.toInt(), lightTint, 0xFFE9EDF4.toInt()), floatArrayOf(0f, .55f, 1f), Shader.TileMode.CLAMP)
        }
    }
    private val appCardDark: Array<Array<LinearGradient>> = Array(cfg.rows.size) { ri ->
        Array(cfg.rows[ri].cards.size) { ci ->
            val accent = cfg.rows[ri].cards[ci].accent
            val tint = Color.argb(255, (Color.red(accent) * .32f + 22).toInt(), (Color.green(accent) * .32f + 27).toInt(), (Color.blue(accent) * .32f + 38).toInt())
            LinearGradient(0f, 0f, TILE_W, TILE_H,
                intArrayOf(0xFF151821.toInt(), tint, 0xFF1D2430.toInt()), floatArrayOf(0f, .55f, 1f), Shader.TileMode.CLAMP)
        }
    }
    private val dockRim = LinearGradient(0f, 0f, DOCK_W, DOCK_H,
        intArrayOf(0xBFFFFFFF.toInt(), 0x35FFFFFF, 0x12FFFFFF, 0x03FFFFFF), floatArrayOf(0f, .20f, .68f, 1f), Shader.TileMode.CLAMP)
    private val cardRim = LinearGradient(0f, 0f, TILE_W, TILE_H,
        intArrayOf(0xAFFFFFFF.toInt(), 0x38FFFFFF, 0x12FFFFFF, 0x02FFFFFF), floatArrayOf(0f, .25f, .72f, 1f), Shader.TileMode.CLAMP)
    private val saturate = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(1.55f) })
    private var clockGrad: LinearGradient? = null

    // shaders are built once and positioned with local matrices: nothing is allocated per frame
    private var blurShLight: BitmapShader? = null
    private var blurShDark: BitmapShader? = null
    private val dockSheen = LinearGradient(0f, 0f, DOCK_W * .707f, DOCK_W * .707f,
        intArrayOf(0x28FFFFFF, 0x12FFFFFF, 0x05FFFFFF, 0x00FFFFFF), floatArrayOf(0f, .30f, .64f, 1f), Shader.TileMode.CLAMP)
    private val shineGrad = LinearGradient(0f, 0f, TILE_W * .906f, TILE_H * .423f,
        intArrayOf(0x00FFFFFF, 0x00FFFFFF, 0x55FFFFFF, 0x00FFFFFF, 0x00FFFFFF), floatArrayOf(0f, .35f, .5f, .65f, 1f), Shader.TileMode.CLAMP)
    private var autoNight = isNight(Calendar.getInstance())

    @JvmField val cc = NativeControlCentre(this)

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        pStroke.style = Paint.Style.STROKE
        pText.typeface = REGULAR
        pShade.shader = LinearGradient(0f, 0f, 0f, H, NativeArt.SHADE_COLORS, NativeArt.SHADE_STOPS, Shader.TileMode.CLAMP)
        dark = isNight(Calendar.getInstance())
        darkMix = if (dark) 1f else 0f
        cc.setTile(CcLogic.T_THEME, CcTile(if (dark) "On" else "Off", if (dark) "Dark appearance" else "Light appearance", dark, CcIcon.THEME))
        tick()
    }

    /** main.js tick(): clock and date strings; theme flips only when day/night changes. Formats only here, never in onDraw. */
    fun tick() {
        val c = Calendar.getInstance()
        clock = HomeClock.clock(c)
        idleClock = if (clock.length < 5) clock.padStart(5, '0') else clock
        date = HomeClock.date(c)
        ccTime = HomeClock.ccTime(c)
        val night = isNight(c)
        if (night != autoNight) { autoNight = night; setDark(night) }
        syncIdleClockOverlay()
        invalidate()
    }

    fun setDark(d: Boolean) {
        if (d == dark) return
        dark = d
        syncIdleClockOverlay()
        cc.setTile(CcLogic.T_THEME, CcTile(if (d) "On" else "Off", if (d) "Dark appearance" else "Light appearance", d, CcIcon.THEME))
        host.saveProfileTheme(d)
        // the theme off screen has no full-size wallpaper (PSS): the host decodes it and the crossfade starts when it arrives
        if ((if (d) wallDark else wallLight) == null && host.wallpaperNeeded(d)) { crossfadePending = true; return }
        startCrossfade()
    }

    /**
     * A full-size wallpaper from the host, shade baked in (null if it failed to decode): the first one at startup, the
     * other theme's after [Host.wallpaperNeeded].
     */
    fun wallpaperLoaded(isDark: Boolean, bm: Bitmap?) {
        if (isDark) wallDark = bm else wallLight = bm
        if (crossfadePending && isDark == dark) startCrossfade() else trimWallpapers()
        invalidate()
    }

    private fun startCrossfade() {
        crossfadePending = true   // anim() cancels a running crossfade; its end callback must not trim a wallpaper still needed
        darkTarget = if (dark) 1f else 0f
        val first = aDark == null
        val a = anim(aDark, darkMix, darkTarget, 700, null, setDarkMix)
        if (first) a.addListener(darkSettled)
        aDark = a
        crossfadePending = false
    }

    /** With no crossfade running or waiting, drops the wallpaper that is not on screen (8 MB at 1920x1080). */
    private fun trimWallpapers() {
        if (crossfadePending || aDark?.isRunning == true) return
        if (darkMix >= 1f) wallLight = null else if (darkMix <= 0f) wallDark = null
    }

    // ---------------- input ----------------
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        Trace.beginSection("Glass:nativeKey")
        try {
            // main.js: Escape and Backspace are Back everywhere on Home
            val code = if (keyCode == KeyEvent.KEYCODE_ESCAPE || keyCode == KeyEvent.KEYCODE_DEL || keyCode == KeyEvent.KEYCODE_BUTTON_B) KeyEvent.KEYCODE_BACK else keyCode
            if (editMode && (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_MENU)) { cancelEdit(); return true }
            if ((code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER) && event.repeatCount == 8) {
                if (!editMode) enterEdit() else if (vpos != editSourceRow || col[vpos] != editSourceCol) makeFolder(editSourceRow, editSourceCol, vpos, col[vpos])
                return true
            }
            if (cc.isOpen) {
                if (code == KeyEvent.KEYCODE_BUTTON_START || code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
                    if (event.repeatCount == 0) closeControlCentre()
                    return true
                }
                return cc.onKey(code, event) || super.onKeyDown(keyCode, event)
            }
            if (code == KeyEvent.KEYCODE_BUTTON_THUMBR && event.repeatCount == 0 && zone == 0) {
                if (!editMode) enterEdit() else cancelEdit()
                return true
            }
            // PS5 Square (□) / MENU: in edit mode merges into folder; normally opens Liquid Glass Options popover
            if ((code == KeyEvent.KEYCODE_BUTTON_X || code == KeyEvent.KEYCODE_MENU) && event.repeatCount == 0) {
                if (editMode && (vpos != editSourceRow || col[vpos] != editSourceCol)) {
                    makeFolder(editSourceRow, editSourceCol, vpos, col[vpos])
                    return true
                }
                val card = focusedCard()
                if (card != null && onOpenAppOptions != null) {
                    host.playOpen()
                    onOpenAppOptions?.invoke(card)
                    return true
                }
                openControlCentre()
                return true
            }
            // PS5 R2 / OPTIONS (START) / Play-Pause: toggle Liquid Glass Control Center
            if (code == KeyEvent.KEYCODE_BUTTON_R2 || code == KeyEvent.KEYCODE_BUTTON_START || code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
                if (event.repeatCount == 0) {
                    DualSenseController.tickOverlay(context)
                    openControlCentre()
                }
                return true
            }
            // PS5 L2: 1-tap instant Wallpapers & Dynamic Themes
            if (code == KeyEvent.KEYCODE_BUTTON_L2 && event.repeatCount == 0) {
                host.playOpen()
                DualSenseController.tickOverlay(context)
                onOpenThemesShortcut?.invoke()
                return true
            }
            // PS5 Triangle (△): instant Search
            if (code == KeyEvent.KEYCODE_BUTTON_Y) { if (event.repeatCount == 0) host.openSearch(); return true }
            if (zone == 1) return sidebarKey(code)
            if (zone == 2) {
                when (code) {
                    KeyEvent.KEYCODE_DPAD_DOWN -> { zone = 0; moved(); return true }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> { openControlCentre(); return true }
                    KeyEvent.KEYCODE_DPAD_LEFT -> { zone = 1; sideIdx = 0; moved(); return true }
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A -> { openControlCentre(); return true }
                    KeyEvent.KEYCODE_BACK -> { zone = 0; moved(); return true }
                    else -> return true
                }
            }
            if (code == KeyEvent.KEYCODE_BACK) { host.exitPrototype(); return true }
            if (code == KeyEvent.KEYCODE_TAB) { tab(if (event.isShiftPressed) -1 else 1); return true }
            if (zone == 0) return rowsKey(code, event) || super.onKeyDown(keyCode, event)
            return headerKey(code, event) || super.onKeyDown(keyCode, event)
        } finally { Trace.endSection() }
    }

    private fun rowsKey(code: Int, e: KeyEvent): Boolean {
        val cards = cfg.rows[vpos].cards
        val visible = visibleCardIndices(vpos)
        val selectedPosition = visible.indexOf(col[vpos])
        when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                if (selectedPosition > 0) { col[vpos] = visible[selectedPosition - 1]; moved(-1, 0) }
                else { zone = 1; sideIdx = 0; moved() }
                return true
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if (selectedPosition >= 0 && selectedPosition < visible.lastIndex) { col[vpos] = visible[selectedPosition + 1]; moved(1, 0) }
                return true
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                if (vpos < cfg.rows.size - 1 && visibleCardIndices(vpos + 1).isNotEmpty()) {
                    val c = selectedPosition.coerceAtLeast(0); vpos++
                    val next = visibleCardIndices(vpos); col[vpos] = next[minOf(c, next.lastIndex)]; moved(0, 1)
                }
                return true
            }
            KeyEvent.KEYCODE_DPAD_UP -> {
                if (vpos > 0 && visibleCardIndices(vpos - 1).isNotEmpty()) {
                    val c = selectedPosition.coerceAtLeast(0); vpos--
                    val previous = visibleCardIndices(vpos); col[vpos] = previous[minOf(c, previous.lastIndex)]; moved(0, -1)
                }
                else { zone = 2; moved() }
                return true
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A -> {
                if (editMode) {
                    if (e.repeatCount > 0) return true
                    if (vpos == editSourceRow && col[vpos] == editSourceCol) { cancelEdit(); return true }
                    reorder(editSourceRow, editSourceCol, vpos, col[vpos])
                    return true
                }
                if (e.repeatCount > 0) return true                  // main.js: held OK never repeats outside Search
                host.playClick()
                val selected = cards[col[vpos]]
                if (selected.placeholder || selected.action == "empty_slot") {
                    host.launch(NativeHomeConfig.Card().apply { action = "all_apps"; name = "All Apps" })
                } else host.launch(selected)
                return true
            }
            else -> return false
        }
    }

    /** Show only real apps in normal mode (no "+ Add App" prompts); show all 6 slots only in editMode. */
    private fun visibleCardIndices(row: Int): List<Int> {
        val cards = cfg.rows[row].cards
        if (editMode) return cards.indices.toList()
        return cards.indices.filter { !cards[it].placeholder && cards[it].action != "empty_slot" }
    }

    private fun sidebarKey(code: Int): Boolean {
        when (code) {
            KeyEvent.KEYCODE_DPAD_UP -> { sideIdx = (sideIdx - 1).coerceAtLeast(0); moved() }
            KeyEvent.KEYCODE_DPAD_DOWN -> { sideIdx = (sideIdx + 1).coerceAtMost(3); moved() }
            KeyEvent.KEYCODE_DPAD_RIGHT -> { zone = 0; vpos = 0; moved() }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A -> {
                when (sideIdx) {
                    0 -> host.openSearch()
                    1 -> host.launch(NativeHomeConfig.Card().apply { action = "all_apps"; name = "All Apps" })
                    2 -> host.launch(NativeHomeConfig.Card().apply { action = "store"; name = "App Store" })
                    else -> host.openSettingsScreen()
                }
            }
            KeyEvent.KEYCODE_BACK -> { zone = 0; moved() }
            else -> return true
        }
        return true
    }

    private fun enterEdit() {
        if (zone != 0) { zone = 0; vpos = 0; col[0] = 0 }
        editMode = true; editSourceRow = vpos; editSourceCol = col[vpos]
        showToast("Edit ${cfg.rows[vpos].cards[col[vpos]].name}: move to a slot · × Drop · ○ Cancel")
        invalidate()
    }

    private fun cancelEdit() {
        editMode = false; editSourceRow = -1; editSourceCol = -1
        invalidate()
    }

    private fun persistLayout() { host.persistHomeLayout(NativeHomeConfig.encode(cfg)) }

    fun homeAppSlotCount(): Int = cfg.rows.sumOf { row -> row.cards.count { it.action.isEmpty() || it.action == "empty_slot" } }

    fun setPinnedApps(apps: List<AllAppsView.App>) {
        var appIndex = 0
        for (ri in cfg.rows.indices) for (ci in cfg.rows[ri].cards.indices) {
            val card = cfg.rows[ri].cards[ci]
            if (card.action.isNotEmpty() && card.action != "empty_slot") continue
            val app = apps.getOrNull(appIndex++)
            if (app == null) {
                card.name = "Add App"; card.id = ""; card.match = ""; card.action = "empty_slot"
                card.ids.clear(); card.icon = ""; card.dark = ""; card.placeholder = true; card.useAppIcon = false
                artLight[ri][ci] = null; artDark[ri][ci] = null; cardIcon[ri][ci] = null
                cardLogoLight[ri][ci] = null; cardLogoDark[ri][ci] = null; cardBanner[ri][ci] = null
                labels[ri][ci] = card.name
                continue
            }
            val keepArtwork = !card.placeholder && card.action.isEmpty() && card.id == app.packageName
            card.name = app.label; card.id = app.packageName; card.action = ""; card.match = ""
            card.ids.clear(); card.placeholder = false; card.accent = app.accent
            if (!keepArtwork) {
                card.icon = ""; card.dark = ""; card.useAppIcon = true
                artLight[ri][ci] = null; artDark[ri][ci] = null
            }
            cardIcon[ri][ci] = app.icon
            cardLogoLight[ri][ci] = null; cardLogoDark[ri][ci] = null
            cardBanner[ri][ci] = app.banner
            labels[ri][ci] = card.name
        }
        for (ri in col.indices) {
            val visible = visibleCardIndices(ri)
            col[ri] = visible.firstOrNull() ?: 0
        }
        invalidate()
    }

    private fun reorder(sr: Int, sc: Int, tr: Int, tc: Int) {
        if (sc !in cfg.rows[sr].cards.indices || tc !in cfg.rows[tr].cards.indices) {
            showToast("That row has no matching card slot"); cancelEdit(); return
        }
        val a = cfg.rows[sr].cards[sc]; cfg.rows[sr].cards[sc] = cfg.rows[tr].cards[tc]; cfg.rows[tr].cards[tc] = a
        swap(artLight[sr], sc, artLight[tr], tc); swap(artDark[sr], sc, artDark[tr], tc)
        swap(cardIcon[sr], sc, cardIcon[tr], tc); swap(cardBanner[sr], sc, cardBanner[tr], tc)
        swap(cardLogoLight[sr], sc, cardLogoLight[tr], tc); swap(cardLogoDark[sr], sc, cardLogoDark[tr], tc)
        val label = labels[sr][sc]; labels[sr][sc] = labels[tr][tc]; labels[tr][tc] = label
        editSourceRow = tr; editSourceCol = tc
        persistLayout(); moved()
    }

    private fun <T> swap(a: Array<T>, ai: Int, b: Array<T>, bi: Int) {
        val value = a[ai]; a[ai] = b[bi]; b[bi] = value
    }

    private fun makeFolder(sr: Int, sc: Int, tr: Int, tc: Int) {
        val source = cfg.rows[sr].cards[sc]
        val target = cfg.rows[tr].cards[tc]
        if (source.action == "empty_slot" || target.action == "empty_slot" || source.placeholder || target.placeholder) {
            reorder(sr, sc, tr, tc); cancelEdit(); return
        }
        val members = ArrayList<String>()
        if (source.action == "folder") members.addAll(source.ids) else source.id.takeIf { it.isNotEmpty() }?.let(members::add)
        if (target.action == "folder") members.addAll(target.ids) else target.id.takeIf { it.isNotEmpty() }?.let(members::add)
        if (members.size < 2 || members.distinct().size != members.size) {
            showToast("Folders need two different installed apps"); cancelEdit(); return
        }
        val folderName = if (target.action == "folder") target.name else "${target.name.ifEmpty { "Apps" }} Folder"
        target.action = "folder"; target.name = folderName; target.id = ""; target.match = ""
        target.icon = ""; target.dark = ""; target.useAppIcon = false; target.placeholder = false
        target.ids.clear(); target.ids.addAll(members.distinct())
        source.name = ""; source.id = ""; source.match = ""; source.action = "empty_slot"; source.ids.clear()
        source.icon = ""; source.dark = ""; source.placeholder = true; source.useAppIcon = false
        artLight[sr][sc] = null; artDark[sr][sc] = null; cardIcon[sr][sc] = null; cardBanner[sr][sc] = null
        cardLogoLight[sr][sc] = null; cardLogoDark[sr][sc] = null
        artLight[tr][tc] = null; artDark[tr][tc] = null; cardIcon[tr][tc] = null; cardBanner[tr][tc] = null
        cardLogoLight[tr][tc] = null; cardLogoDark[tr][tc] = null
        labels[sr][sc] = ""; labels[tr][tc] = target.name
        persistLayout(); cancelEdit(); showToast("Folder created")
    }

    private fun headerKey(code: Int, e: KeyEvent): Boolean {
        val order = HomeNav.headerOrder(recentOn)
        when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                val n = HomeNav.headerStep(order, hdrIdx, if (code == KeyEvent.KEYCODE_DPAD_LEFT) -1 else 1)
                if (n != hdrIdx) { hdrIdx = n; moved() }
                return true
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> { zone = 0; vpos = 0; moved(); return true }   // home.js: Down enters rows (row 0, remembered column)
            KeyEvent.KEYCODE_DPAD_UP -> return true
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A -> {
                if (e.repeatCount > 0) return true
                activateHeader(hdrIdx)
                return true
            }
            else -> return false
        }
    }

    private fun activateHeader(stop: Int) {
        when (stop) {
            HomeNav.SEARCH -> { host.playClick(); host.openSearch() }
            HomeNav.CC -> { host.playClick(); openControlCentre() }
            else -> if (recentOn) { host.playClick(); host.launchRecent() }
        }
    }

    /** home.js tab(): Tab / Shift+Tab walk the header stops, then every card, wrapping. */
    private fun tab(dir: Int) {
        val sizes = IntArray(cfg.rows.size) { cfg.rows[it].cards.size }
        val t = HomeNav.tab(HomeNav.headerOrder(recentOn), sizes, zone == 1, hdrIdx, vpos, col[vpos], dir)
        if (t[0] < 0) { zone = 1; hdrIdx = t[1] } else { zone = 0; vpos = t[0]; col[vpos] = t[1] }
        moved()
    }

    // ---- pointer (home.js: hover focuses on real movement, click activates, wheel steps one row per 350 ms) ----
    /** Hit test in 1920x1080 space: card = row * 16 + col, header stop = HDR_BASE + stop, -1 = nothing. */
    private fun target(x: Float, y: Float): Int {
        val sbRight = if (zone == 1) 310f else 124f
        if (scroll < 0.15f && x < sbRight && y in 230f..610f) return 8000 + ((y - 250f) / 82f).toInt().coerceIn(0, 3)
        if (x > 1440f && y < 124f) return 9000
        if (!(zone == 0 && vpos >= 1)) {            // body.scrolled: the Recently Used panel stops taking the pointer
            if (recentOn && x >= REC_X && x <= REC_X + REC_W && y >= REC_Y && y <= REC_Y + REC_H_HAS) return HDR_BASE + HomeNav.RECENT
        }
        for (i in 0 until 2) {
            val cx = if (i == 0) BTN_SEARCH_X else BTN_CC_X
            val dx = x - cx
            val dy = y - BTN_Y
            if (dx * dx + dy * dy <= BTN_R * BTN_R) return HDR_BASE + i
        }
        var top = ROW0_TOP - ROWS_SHIFT * scroll
        for (ri in 0 until cfg.rows.size) {
            val n = cfg.rows[ri].cards.size
            val tx = (W - (n * TILE_W + (n - 1) * GAP)) / 2f
            val ty = top + 1 + PAD_Y
            if (y >= ty && y <= ty + TILE_H) {
                for (ci in 0 until n) { val cx = tx + ci * (TILE_W + GAP); if (x >= cx && x <= cx + TILE_W) return ri * 16 + ci }
            }
            top += DOCK_H + ROW_GAP
        }
        return -1
    }

    private fun focusTarget(t: Int): Boolean {          // true when focus actually moved
        if (t >= 9000) { if (zone == 2) return false; zone = 2; moved(); return true }
        if (t >= 8000) { val i = t - 8000; if (zone == 1 && sideIdx == i) return false; zone = 1; sideIdx = i; moved(); return true }
        if (t >= HDR_BASE) {
            val s = t - HDR_BASE
            if (zone == 1 && hdrIdx == s) return false
            zone = 1; hdrIdx = s
        } else {
            val ri = t shr 4
            val ci = t and 15
            if (zone == 0 && vpos == ri && col[ri] == ci) return false
            val oldRow = vpos; val oldCol = col[vpos]
            zone = 0; vpos = ri; col[ri] = ci
            val dx = if (ri == oldRow) (ci - oldCol).coerceIn(-1, 1) else 0
            val dy = if (ri != oldRow) (ri - oldRow).coerceIn(-1, 1) else 0
            moved(dx, dy)
            return true
        }
        moved()
        return true
    }

    private fun pointerMoved(x: Float, y: Float): Boolean {
        if (Math.abs(x - pointerX) + Math.abs(y - pointerY) < 4f) return false   // glass.js G.pointer.moved: >= 4 px
        pointerX = x; pointerY = y
        return true
    }

    override fun onGenericMotionEvent(e: MotionEvent): Boolean {
        if (e.action == MotionEvent.ACTION_MOVE &&
            (e.isFromSource(android.view.InputDevice.SOURCE_JOYSTICK) || e.isFromSource(android.view.InputDevice.SOURCE_GAMEPAD))) {
            val x = e.getAxisValue(MotionEvent.AXIS_X)
            val y = e.getAxisValue(MotionEvent.AXIS_Y)
            val hx = e.getAxisValue(MotionEvent.AXIS_HAT_X)
            val hy = e.getAxisValue(MotionEvent.AXIS_HAT_Y)
            val ax = if (Math.abs(hx) > Math.abs(x)) hx else x
            val ay = if (Math.abs(hy) > Math.abs(y)) hy else y
            // Right stick drives smooth 3D parallax tilt on the focused card
            val rz = e.getAxisValue(MotionEvent.AXIS_Z)
            val rrz = e.getAxisValue(MotionEvent.AXIS_RZ)
            val ntx = if (Math.abs(rz) > 0.08f) rz.coerceIn(-1f, 1f) else 0f
            val nty = if (Math.abs(rrz) > 0.08f) rrz.coerceIn(-1f, 1f) else 0f
            if (Math.abs(ntx - stickTiltX) > 0.02f || Math.abs(nty - stickTiltY) > 0.02f) {
                stickTiltX = ntx; stickTiltY = nty; invalidate()
            }
            val dir = when {
                Math.abs(ax) < 0.26f && Math.abs(ay) < 0.26f -> 0
                Math.abs(ax) >= Math.abs(ay) -> if (ax > 0f) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
                else -> if (ay > 0f) KeyEvent.KEYCODE_DPAD_DOWN else KeyEvent.KEYCODE_DPAD_UP
            }
            if (dir == 0) {
                heldStickDir = 0
                removeCallbacks(stickRepeat)
                return true
            }
            if (dir != heldStickDir) {
                heldStickDir = dir
                removeCallbacks(stickRepeat)
                onKeyDown(dir, KeyEvent(KeyEvent.ACTION_DOWN, dir))
                postDelayed(stickRepeat, 230L)
            }
            return true
        }
        if (cc.isOpen) return super.onGenericMotionEvent(e)
        val k = width / W
        when (e.actionMasked) {
            MotionEvent.ACTION_HOVER_MOVE -> {
                if (!pointerMoved(e.x, e.y)) return true
                val t = target(e.x / k, e.y / k)
                if (t >= 0) focusTarget(t)
                return true
            }
            MotionEvent.ACTION_SCROLL -> {
                val dy = -e.getAxisValue(MotionEvent.AXIS_VSCROLL)    // >0: wheel down
                if (Math.abs(dy) < 0.05f || e.eventTime - wheelAt < 350) return true
                wheelAt = e.eventTime
                if (dy > 0) { if (zone == 1) zone = 0 else if (vpos < cfg.rows.size - 1) vpos++ else return true }
                else { if (zone == 1 || vpos <= 0) return true; vpos--; zone = 0 }
                col[vpos] = col[vpos].coerceIn(0, cfg.rows[vpos].cards.size - 1)
                moved()
                return true
            }
        }
        return super.onGenericMotionEvent(e)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (cc.isOpen) return super.onTouchEvent(e)
        val k = width / W
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downTarget = target(e.x / k, e.y / k); return true }
            MotionEvent.ACTION_UP -> {
                val t = target(e.x / k, e.y / k)
                if (t >= 0 && t == downTarget) {
                    focusTarget(t)
                    if (t >= 9000) openControlCentre()
                    else if (t >= 8000) sidebarKey(KeyEvent.KEYCODE_DPAD_CENTER)
                    else if (t >= HDR_BASE) activateHeader(t - HDR_BASE)
                    else { val card = cfg.rows[t shr 4].cards[t and 15]; host.playClick(); host.launch(card) }
                }
                downTarget = -1
                return true
            }
            MotionEvent.ACTION_CANCEL -> { downTarget = -1; return true }
        }
        return super.onTouchEvent(e)
    }

    // ---- Recently Used / focus persistence (called on the UI thread by the activity) ----
    fun setRecent(lines: List<String>, initials: String, light: Bitmap?, dark: Bitmap?) {
        recentOn = true; recentLines = lines; recentInitials = initials; recentLight = light; recentDark = dark
        invalidate()
    }

    fun clearRecent() {
        recentOn = false; recentLines = emptyList(); recentLight = null; recentDark = null
        if (zone == 1 && hdrIdx == HomeNav.RECENT) hdrIdx = HomeNav.SEARCH
        invalidate()
    }

    fun syncProfileName(name: String) { profileName = name; profileInitials = NativeHomeConfig.initials(name); invalidate() }

    /** [zone, vpos, hdrIdx, col...] for onSaveInstanceState. */
    fun focusState(): IntArray = intArrayOf(zone, vpos, hdrIdx) + col

    fun restoreFocus(s: IntArray?) {
        if (s == null || s.size != 3 + col.size) return
        for (i in col.indices) col[i] = s[3 + i].coerceIn(0, maxOf(0, cfg.rows[i].cards.size - 1))
        vpos = s[1].coerceIn(0, cfg.rows.size - 1)
        hdrIdx = if (s[2] in 0..2) s[2] else 0
        zone = if (s[0] == 1) 1 else 0
        if (zone == 1 && hdrIdx == HomeNav.RECENT && !recentOn) hdrIdx = HomeNav.SEARCH
        settle()
    }

    /** Jump every focus-driven animation to its end state (after returning from another app; focus itself is untouched). */
    fun settle() {
        aScroll?.cancel(); focusSpring?.cancel(); aShine?.cancel(); aBtn?.cancel(); tiltSpring?.cancel(); ccSpring?.cancel()
        scroll = if (zone == 0) vpos.toFloat() else 0f
        focusAmt = 1f; shine = 1f; btnAmt = 1f; navTiltMix = 0f
        focusValue.value = 1f; tiltValue.value = 0f; ccValue.value = ccMix
        invalidate()
    }

    private var sidebarMix = 0f
    private val sidebarValue = FloatValueHolder(0f)
    private var sidebarSpring: SpringAnimation? = null
    private val setSidebar = Setter { sidebarMix = it.coerceIn(0f, 1f) }
    fun glassSidebarMix(): Float = sidebarMix

    /** Focus changed: sound, focus/halo animation, shine sweep and the row scroll, all vsync-driven. */
    fun moved(dx: Int = 0, dy: Int = 0) {
        host.playNav()
        val sbTarget = if (zone == 1) 1f else 0f
        if (sbTarget != sidebarMix) {
            sidebarSpring = spring(sidebarSpring, sidebarValue, sidebarMix, sbTarget, setSidebar, 260f, .82f)
        }
        if (zone == 0) {
            trendingMode = false
            cfg.rows.getOrNull(vpos)?.cards?.getOrNull(col[vpos])?.let { c ->
                onFocusAppChanged?.invoke(c.id, c.name)
            }
            focusSpring = spring(focusSpring, focusValue, focusAmt, 1f, setFocus, 320f, .76f)
            aShine = anim(aShine, 0f, 1f, GlassMotion.dur(520), null, setShine)
            if (dx != 0 || dy != 0) {
                navTiltX = dx.toFloat(); navTiltY = dy.toFloat(); navTiltMix = 1f
                tiltSpring = spring(tiltSpring, tiltValue, navTiltMix, 0f, setTilt, 160f, .76f)
            }
        }
        aBtn = anim(aBtn, 0f, 1f, GlassMotion.dur(140), EASE, setBtn)
        val target = if (zone == 0) vpos.toFloat() else 0f
        val running = aScroll?.isRunning == true
        if (target != scroll && (!running || aScrollTarget != target)) {
            aScrollTarget = target
            aScroll = anim(aScroll, scroll, target, GlassMotion.dur(280), EASE, setScroll)
        }
        invalidate()
    }

    fun openControlCentre(focusVolume: Boolean = false) { cc.open(if (focusVolume) CcLogic.T_VOL else CcLogic.T_THEME); ccSpring = spring(ccSpring, ccValue, ccMix, 1f, setCc, 240f, .84f) }
    fun openControlCentre(focusTile: Int) { cc.open(focusTile); ccSpring = spring(ccSpring, ccValue, ccMix, 1f, setCc, 240f, .84f) }
    fun closeControlCentre() { cc.isOpen = false; ccSpring = spring(ccSpring, ccValue, ccMix, 0f, setCc, 240f, .84f); host.playBack() }

    private fun spring(
        old: SpringAnimation?, holder: FloatValueHolder, from: Float, to: Float, setter: Setter,
        stiffness: Float, damping: Float,
    ): SpringAnimation {
        old?.cancel()
        holder.value = from
        return SpringAnimation(holder).apply {
            spring = SpringForce(to).setStiffness(GlassMotion.stiffness(stiffness)).setDampingRatio(damping)
            addUpdateListener { _, value, _ -> setter.set(value); invalidate() }
            animateToFinalPosition(to)
        }
    }

    // Search overlay (NativeSearchView sits above this view): body.searchopen dims the home like body.ccopen.
    private var searchMix = 0f
    private var aSearch: ValueAnimator? = null
    private val setSearch = Setter { searchMix = it }
    /** Draws the toast above Search; null means this view draws it itself. */
    var toastLayer: View? = null
    var glassSurfaceSync: (() -> Unit)? = null
    @Volatile private var glassForegroundView: View? = null

    internal fun attachGlassForeground(view: View) {
        glassForegroundView = view
        view.invalidate()
    }

    override fun invalidate() {
        super.invalidate()
        glassForegroundView?.invalidate()
    }

    fun setSearchOpen(open: Boolean) { aSearch = anim(aSearch, searchMix, if (open) 1f else 0f, 300, EASE, setSearch) }
    private fun dimMix() = if (ccMix > searchMix) ccMix else searchMix

    internal fun glassScrollOffset(): Float = scroll
    internal fun glassFocusAmount(): Float = focusAmt
    internal fun glassControlProgress(): Float = ccMix
    internal fun glassProfileOpen(): Boolean = profileSwitcherOpen
    internal fun glassVisibleCardIndices(row: Int): List<Int> = visibleCardIndices(row)
    fun setProfileSwitcherOpen(open: Boolean) { profileSwitcherOpen = open; invalidate() }

    /** Called by the toast layer's onDraw. */
    fun drawToastLayer(c: Canvas) {
        val k = width / W
        c.save(); c.scale(k, k); drawToast(c); c.restore()
    }

    fun showToast(text: String) {
        toast = text; toastUntil = System.currentTimeMillis() + 3200
        aToast = anim(aToast, toastMix, 1f, 300, null, setToast)
        postDelayed({
            if (System.currentTimeMillis() >= toastUntil) aToast = anim(aToast, toastMix, 0f, 300, null, setToast)
        }, 3200)
    }

    /**
     * Runs [old] again from [from] to [to], creating it on first use, so a key press no longer allocates an animator (with
     * its value holder and listener) per slot. [s] is bound when the animator is created: a slot must always pass the same
     * setter.
     */
    fun anim(old: ValueAnimator?, from: Float, to: Float, ms: Long, ip: TimeInterpolator?, s: Setter): ValueAnimator {
        val a = old ?: ValueAnimator().also { n -> n.addUpdateListener { s.set(it.animatedValue as Float); invalidate() } }
        a.cancel()
        a.setFloatValues(from, to)
        a.duration = ms
        a.interpolator = ip ?: ACCEL_DECEL
        a.start()
        return a
    }

    // ---------------- drawing ----------------
    override fun onDraw(c: Canvas) {
        Trace.beginSection("Glass:nativeDraw")
        try {
            val k = width / W
            c.save()
            c.scale(k, k)
            drawBackdrop(c)
            glassSurfaceSync?.invoke()
            c.restore()
        } finally { Trace.endSection() }
    }

    /** The content pass is above the real LiquidGlassView surfaces; this keeps app marks and text razor sharp. */
    fun drawForeground(c: Canvas) {
        Trace.beginSection("Glass:nativeForeground")
        try {
            val k = width / W
            c.save()
            c.scale(k, k)
            if (aerialPreviewMode) {
                c.restore()
                return
            }
            // Screensaver is pure full-bleed live video with zero clock overlay
            val uiFade = 1f - idleMix
            if (uiFade > 0.01f) {
                val layer = uiFade < 1f
                if (layer) c.saveLayerAlpha(0f, 0f, W, H, (255 * uiFade).toInt())
                drawHero(c)
                drawSidebar(c)
                if (!profileSwitcherOpen && ccMix < .015f && searchMix < .015f) {
                    drawHead(c)
                }
                val rowsAlpha = ((1f - ccMix * 1.5f).coerceIn(0f, 1f) * (1f - .5f * searchMix) * 255f).toInt()
                if (rowsAlpha > 2) drawRowsMasked(c, rowsAlpha)
                if (!profileSwitcherOpen && ccMix < .015f && searchMix < .015f) drawPs5HomePrompts(c)
                if (ccMix > 0f) cc.draw(c, ccMix)
                if (toastLayer == null) drawToast(c)
                if (layer) c.restore()
            }
            c.restore()
        } finally { Trace.endSection() }
    }

    private var heroBackdrop: Bitmap? = null
    private var heroPoster: Bitmap? = null
    private var heroLogo: Bitmap? = null
    private var heroTitle: String? = null
    private var heroSub: String? = null
    private var heroTrailerActive = false
    private var heroStreamingFocused = true
    var onFocusAppChanged: ((String, String) -> Unit)? = null
    var onOpenAppOptions: ((NativeHomeConfig.Card) -> Unit)? = null
    var onOpenThemesShortcut: (() -> Unit)? = null
    var folderMiniArtProvider: ((List<String>) -> List<Bitmap?>)? = null

    fun startEditFromOptions() {
        if (!editMode && zone == 0) enterEdit()
    }

    fun focusedCard(): NativeHomeConfig.Card? =
        if (zone == 0) cfg.rows.getOrNull(vpos)?.cards?.getOrNull(col[vpos]) else null

    /**
     * 1-click working folder creation / addition from the Options popover:
     * - If a folder already exists on Home, adds the focused app straight into it and clears the duplicate tile.
     * - Otherwise converts the focused tile into a real Apple tvOS 27 Liquid Glass folder immediately.
     */
    fun addFocusedAppToFolder(resolvedPkg: String): String? {
        if (zone != 0) return null
        val sr = vpos
        val sc = col[sr]
        val card = cfg.rows.getOrNull(sr)?.cards?.getOrNull(sc) ?: return null
        if (card.action == "folder" || card.action == "empty_slot" || card.placeholder) return null
        val pkg = resolvedPkg.ifBlank { card.id }
        if (pkg.isBlank()) return null
        val appName = card.name.ifBlank { pkg }

        // Look for an existing folder on Home first
        var existing: NativeHomeConfig.Card? = null
        outer@ for (row in cfg.rows) for (c in row.cards) {
            if (c.action == "folder") { existing = c; break@outer }
        }
        if (existing != null) {
            if (pkg in existing.ids) return "$appName is already in ${existing.name}"
            existing.ids.add(pkg)
            card.action = "empty_slot"; card.name = ""; card.id = ""; card.match = ""
            card.icon = ""; card.dark = ""; card.useAppIcon = false; card.placeholder = true
            card.ids.clear()
            artLight[sr][sc] = null; artDark[sr][sc] = null; cardIcon[sr][sc] = null; cardBanner[sr][sc] = null
            cardLogoLight[sr][sc] = null; cardLogoDark[sr][sc] = null; labels[sr][sc] = ""
            persistLayout()
            invalidate()
            return "Added $appName to ${existing.name}"
        }

        // Create a brand new tvOS Liquid Glass folder right in place!
        card.action = "folder"
        card.name = "Apps"
        card.id = ""
        card.match = ""
        card.icon = ""
        card.dark = ""
        card.useAppIcon = false
        card.placeholder = false
        card.ids.clear()
        card.ids.add(pkg)
        artLight[sr][sc] = null; artDark[sr][sc] = null; cardIcon[sr][sc] = null; cardBanner[sr][sc] = null
        cardLogoLight[sr][sc] = null; cardLogoDark[sr][sc] = null; labels[sr][sc] = "Apps"
        persistLayout()
        invalidate()
        return "Created Apps folder with $appName"
    }

    fun removeAppFromFolder(folderCard: NativeHomeConfig.Card, pkg: String): Boolean {
        if (!folderCard.ids.remove(pkg)) return false
        if (folderCard.ids.isEmpty()) {
            folderCard.action = "empty_slot"; folderCard.name = ""; folderCard.placeholder = true
        }
        persistLayout()
        invalidate()
        return true
    }

    fun renameFolder(folderCard: NativeHomeConfig.Card, newName: String) {
        val clean = newName.trim().ifBlank { "Apps" }
        folderCard.name = clean
        for (ri in cfg.rows.indices) for (ci in cfg.rows[ri].cards.indices) {
            if (cfg.rows[ri].cards[ci] === folderCard) labels[ri][ci] = clean
        }
        persistLayout()
        invalidate()
    }
    private var aerialPreviewMode = false
    private var psThemeColors: IntArray? = null
    private var psThemeShader: LinearGradient? = null
    var videoActive = false
        private set
    var idleMode = false
        private set
    private var idleMix = 0f
    private var aIdle: ValueAnimator? = null
    var giantIdleClockEnabled = true
        private set

    fun setVideoActive(active: Boolean) { videoActive = active; invalidate() }
    fun setHeroTrailerActive(active: Boolean) { heroTrailerActive = active; invalidate() }
    fun setAerialPreviewMode(active: Boolean) { aerialPreviewMode = active; invalidate() }
    fun setPlayStationTheme(colors: IntArray?) {
        psThemeColors = colors
        psThemeShader = colors?.let {
            LinearGradient(0f, 0f, W, H, it, null, Shader.TileMode.CLAMP)
        }
        invalidate()
    }

    fun setIdle(idle: Boolean) {
        if (idleMode == idle) return
        idleMode = idle
        val target = if (idle) 1f else 0f
        if (!idle) idleClockOverlay?.invoke(idleClock, dark, 0f)
        aIdle = anim(aIdle, idleMix, target, 650, EASE, Setter { idleMix = it; syncIdleClockOverlay() })
    }

    fun setGiantIdleClockEnabled(enabled: Boolean) {
        if (giantIdleClockEnabled == enabled) return
        giantIdleClockEnabled = enabled
        syncIdleClockOverlay()
        invalidate()
    }

    private fun drawIdleClock(@Suppress("UNUSED_PARAMETER") c: Canvas) = syncIdleClockOverlay()

    private fun syncIdleClockOverlay() {
        val alpha = if (idleMode && giantIdleClockEnabled) idleMix.coerceIn(0f, 1f) else 0f
        idleClockOverlay?.invoke(idleClock, dark, alpha)
    }

    fun setHeroStreamingFocused(on: Boolean) {
        if (heroStreamingFocused == on) return
        heroStreamingFocused = on
        invalidate()
    }

    fun setHeroSlide(title: String?, subtitle: String?, bmp: Bitmap?) = setHeroSlide(title, subtitle, null, bmp, null)

    fun setHeroSlide(title: String?, subtitle: String?, poster: Bitmap?, backdrop: Bitmap?, logo: Bitmap? = null) {
        heroTitle = title; heroSub = subtitle; heroPoster = poster; heroBackdrop = backdrop; heroLogo = logo; invalidate()
    }

    private fun drawBackdrop(c: Canvas) {
        if (heroTrailerActive && !idleMode && !aerialPreviewMode) return
        val ps = psThemeShader
        if (ps != null && (!videoActive || aerialPreviewMode)) {
            pFill.shader = ps
            c.drawRect(0f, 0f, W, H, pFill)
            pFill.shader = null
            // Subtle silk wave highlight ribbon for dynamic themes
            pFill.color = 0x18FFFFFF
            c.drawOval(-240f, H * .34f, W + 240f, H * 1.15f, pFill)
            return
        }
        if (ps != null && videoActive && !aerialPreviewMode) {
            // Rich translucent cinema color grade over the live 60 fps motion video
            pFill.shader = ps
            pFill.alpha = 176
            c.drawRect(0f, 0f, W, H, pFill)
            pFill.shader = null
            pFill.alpha = 255
        }
        if (!idleMode && !aerialPreviewMode && heroStreamingFocused) {
            val hb = heroBackdrop
            if (hb != null && !hb.isRecycled) {
                r.set(0f, 0f, W, H)
                c.drawBitmap(hb, null, r, pBmp)
                // Soft top-left readability wash (ported from glassos-tv HeroView.kt) + bottom dock shade
                pFill.shader = android.graphics.RadialGradient(0f, 0f, W * 0.58f, Color.argb(150, 0, 0, 0), Color.TRANSPARENT, Shader.TileMode.CLAMP)
                c.drawRect(0f, 0f, W * 0.62f, H * 0.62f, pFill)
                pFill.shader = null
                pShade.shader = heroShade
                c.drawRect(0f, 0f, W, H, pShade)
                pShade.shader = null
                // Official transparent PNG title logo top-left (Apple tvOS 26 / glassos-tv HeroView.kt layout)
                val lx = 112f; val ly = 86f
                val lg = heroLogo?.takeIf { !it.isRecycled }
                var subTop = ly + 62f
                if (lg != null) {
                    r.set(lx, ly, lx + lg.width, ly + lg.height)
                    c.drawBitmap(lg, null, r, pBmp)
                    subTop = r.bottom + 26f
                } else if (!heroTitle.isNullOrBlank()) {
                    pText.typeface = NativeTypography.bold; pText.textSize = 54f; pText.color = Color.WHITE; pText.textAlign = Paint.Align.LEFT
                    pText.setShadowLayer(12f, 0f, 3f, 0x99000000.toInt())
                    c.drawText(heroTitle!!.take(40), lx, ly + 48f, pText)
                    pText.setShadowLayer(0f, 0f, 0f, 0)
                    subTop = ly + 82f
                }
                if (!heroSub.isNullOrBlank()) {
                    pText.typeface = NativeTypography.medium; pText.textSize = 24f; pText.color = 0xE6FFFFFF.toInt(); pText.textAlign = Paint.Align.LEFT
                    pText.setShadowLayer(8f, 0f, 2f, 0x88000000.toInt())
                    c.drawText(heroSub!!.take(64), lx, subTop, pText)
                    pText.setShadowLayer(0f, 0f, 0f, 0)
                }
                return
            }
        }
        if (videoActive) {
            // Subtle color-grade overlay for PlayStation/console themes so every color variant looks distinct over live video.
            if (ps != null) {
                pFill.shader = ps; pFill.alpha = (92 * (1f - idleMix * 0.4f)).toInt()
                c.drawRect(0f, 0f, W, H, pFill)
                pFill.shader = null; pFill.alpha = 255
            } else if (idleMix < 1f) {
                c.drawColor(Color.argb((48 * (1f - idleMix)).toInt(), 6, 10, 18))
            }
            return
        }
        c.drawColor(0xFF0B0B14.toInt())
        val wl = wallLight
        val wd = wallDark
        r.set(0f, 0f, W, H)
        if (wl != null && darkMix < 1f) c.drawBitmap(wl, null, r, pBmp)
        if (wd != null && darkMix > 0f) {
            pBmp.alpha = (255 * darkMix).toInt(); c.drawBitmap(wd, null, r, pBmp); pBmp.alpha = 255
        }
        if (if (darkMix < 1f) wl == null else wd == null) c.drawRect(0f, 0f, W, H, pShade)
    }

    private fun drawPs5HomePrompts(c: Canvas) {
        val alpha = (1f - scroll * 2f).coerceIn(0f, 1f) * (1f - dimMix())
        if (alpha <= 0.04f) return
        val items = if (editMode) {
            listOf(
                PlayStationPrompts.Item(PlayStationPrompts.Button.CROSS, "PLACE / CREATE FOLDER"),
                PlayStationPrompts.Item(PlayStationPrompts.Button.CIRCLE, "DONE"),
            )
        } else {
            listOf(
                PlayStationPrompts.Item(PlayStationPrompts.Button.CROSS, "OPEN"),
                PlayStationPrompts.Item(PlayStationPrompts.Button.SQUARE, "OPTIONS"),
                PlayStationPrompts.Item(PlayStationPrompts.Button.TRIANGLE, "SEARCH"),
                PlayStationPrompts.Item(PlayStationPrompts.Button.L2, "THEMES"),
                PlayStationPrompts.Item(PlayStationPrompts.Button.R2, "CONTROL CENTER"),
            )
        }
        PlayStationPrompts.drawCenteredBar(
            c,
            items,
            W / 2f,
            H - 28f,
            textSize = 17f,
            alpha = alpha * 0.84f,
            gap = 28f,
        )
    }

    private fun drawHead(c: Canvas) {
        if (ccMix > .01f || profileSwitcherOpen) return
        val selected = zone == 2
        // Compact controller battery pill ONLY when a real controller is connected (0 px when none)
        val ctrl = DualSenseController.activeController(context)
        if (ctrl != null) {
            val label = if (ctrl.batteryPct >= 0) "${ctrl.name} ${ctrl.batteryPct}%" else ctrl.name
            pText.shader = null; pText.typeface = NativeTypography.medium; pText.textSize = NativeTypography.optical(17f).coerceIn(15f, 20f); pText.textAlign = Paint.Align.RIGHT
            val tw = pText.measureText(label)
            val pillRight = 1666f
            val pillLeft = pillRight - tw - 34f
            r.set(pillLeft, 56f, pillRight, 92f)
            pFill.shader = null; pFill.color = Color.argb(115, 18, 24, 36)
            c.drawRoundRect(r, 18f, 18f, pFill)
            pStroke.shader = null; pStroke.strokeWidth = 1.1f; pStroke.color = Color.argb(85, 255, 255, 255)
            c.drawRoundRect(r, 18f, 18f, pStroke)
            pFill.color = if (ctrl.batteryPct in 0..20) 0xFFFF453A.toInt() else 0xFF34D364.toInt()
            c.drawCircle(pillLeft + 15f, 74f, 4.5f, pFill)
            pText.color = Color.WHITE
            c.drawText(label, pillRight - 14f, 80f, pText)
            pText.typeface = REGULAR
        }
        c.save()
        if (selected) {
            c.scale(1.06f, 1.06f, 1779f, 74f)
            r.set(1680f, 32f, 1878f, 116f)
            pFill.shader = null; pFill.color = 0x38FFFFFF
            c.drawRoundRect(r, 42f, 42f, pFill)
            pStroke.shader = null; pStroke.strokeWidth = 2.8f; pStroke.color = Color.WHITE
            c.drawRoundRect(r, 42f, 42f, pStroke)
            pStroke.strokeWidth = 1f
        }
        pText.shader = null; pText.typeface = NativeTypography.semibold; pText.textSize = 27f
        pText.color = Color.WHITE; pText.textAlign = Paint.Align.RIGHT
        pText.setShadowLayer(if (selected) 0f else 3f, 0f, 2f, 0x99000000.toInt())
        c.drawText(clock, 1802f, 83f, pText)
        pFill.color = 0xFF94B7D8.toInt()
        val headBmp = host.profileAvatarBitmap(host.activeProfileName())
        if (headBmp != null) {
            val sh = BitmapShader(headBmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            val d = 50f
            val sc = maxOf(d / headBmp.width, d / headBmp.height)
            val mx = Matrix().apply {
                setScale(sc, sc)
                postTranslate(1840f - headBmp.width * sc / 2f, 74f - headBmp.height * sc / 2f)
            }
            sh.setLocalMatrix(mx)
            pFill.shader = sh
            c.drawCircle(1840f, 74f, 25f, pFill)
            pFill.shader = null
        } else {
            c.drawCircle(1840f, 74f, 25f, pFill)
            pText.textAlign = Paint.Align.CENTER; pText.textSize = 19f; pText.color = 0xFF16202C.toInt()
            c.drawText(profileInitials, 1840f, 81f, pText)
        }
        pText.clearShadowLayer(); pText.typeface = REGULAR
        c.restore()
    }

    private fun drawHero(c: Canvas) {
        // Apple TV hero trailers and scenic wallpapers are full-bleed; no duplicate title/subtitle overlay.
    }

    private fun drawSidebar(c: Canvas) {
        val sbAlpha = (1f - scroll * 2.5f).coerceIn(0f, 1f) * (1f - dimMix())
        if (sbAlpha <= 0.02f) return
        val sm = sidebarMix.coerceIn(0f, 1f)
        val left = 36f; val top = 248f
        val width = 78f + (258f - 78f) * sm
        c.save()
        for (i in sidebarNames.indices) {
            val cy = top + 52f + i * 82f
            val isFocus = sideIdx == i && sm > 0.05f
            if (isFocus) {
                pFill.color = Color.argb((255 * sm * sbAlpha).toInt(), 255, 255, 255)
                r.set(left + 12f, cy - 28f, left + width - 12f, cy + 28f)
                c.drawRoundRect(r, 26f, 26f, pFill)
            }
            val ink = if (sideIdx == i && sm > 0.55f) 0xFF171B24.toInt() else Color.WHITE
            val icx = left + 39f + 7f * sm
            val alpha = sbAlpha * (if (sm > 0.5f || sideIdx == i) 1f else 0.78f)
            when (i) {
                0 -> NativeIcons.search(c, icx, cy, 15f, ink, alpha)
                1 -> NativeIcons.grid(c, icx, cy, 15f, ink, alpha)
                2 -> NativeIcons.store(c, icx, cy, 15f, ink, alpha)
                else -> NativeIcons.gear(c, icx, cy, 15f, ink, alpha)
            }
            if (sm > 0.12f) {
                val labelAlpha = ((sm - 0.12f) / 0.88f).coerceIn(0f, 1f) * sbAlpha
                pText.shader = null; pText.color = ink; pText.alpha = (255 * labelAlpha).toInt()
                pText.typeface = NativeTypography.semibold; pText.textSize = 22f; pText.textAlign = Paint.Align.LEFT
                c.drawText(sidebarNames[i], left + 74f + 8f * sm, cy + 8f, pText)
            }
        }
        c.restore()
        pText.alpha = 255; pText.textAlign = Paint.Align.LEFT; pText.typeface = REGULAR
    }

    private fun drawButtons(c: Canvas) {
        val vis = 1f - dimMix()
        if (vis <= 0f) return
        for (i in 0 until 2) {
            val f = zone == 1 && hdrIdx == i
            val amt = if (f) btnAmt else 0f
            val cx = if (i == 0) BTN_SEARCH_X else BTN_CC_X
            val rad = BTN_R * (1f + .1f * amt)
            r.set(cx - rad, BTN_Y - rad, cx + rad, BTN_Y + rad)
            pFill.shader = null
            pFill.color = blend(0x8028283A.toInt(), 0xF7F3F5FA.toInt(), amt); pFill.alpha = (Color.alpha(pFill.color) * vis).toInt()
            c.drawOval(r, pFill)
            pStroke.strokeWidth = 1f; pStroke.color = blend(0x33FFFFFF, 0xFFFFFFFF.toInt(), amt); pStroke.alpha = (Color.alpha(pStroke.color) * vis).toInt()
            c.drawOval(r, pStroke)
            val ink = blend(0xFFFFFFFF.toInt(), 0xFF14161C.toInt(), amt)
            if (i == 0) NativeIcons.search(c, cx, BTN_Y, 16 * (1f + .1f * amt), ink, vis)
            else NativeIcons.controlCentre(c, cx, BTN_Y, 16 * (1f + .1f * amt), ink, vis)
        }
    }

    /**
     * #stage mask (home.js:88-90): alpha 0 to viewTop-24, ramp to 1 at viewTop, 1 to viewBottom-24, ramp to 0 at viewBottom+56.
     * [alpha] is the Search dimming (searchopen #stage .5). One layer, limited to what the rows paint, does both, and it
     * exists only while the rows reach a fade band or are dimmed.
     */
    private fun drawRowsMasked(c: Canvas, alpha: Int) {
        val dockTop = ROW0_TOP - ROWS_SHIFT * scroll
        val dockBottom = dockTop + cfg.rows.size * (DOCK_H + ROW_GAP) - ROW_GAP
        // decide on the docks themselves: only their shadows/halos reach the bands at rest, and a layer there would cost a
        // ~1920x600 offscreen pass every frame on the box. So the mask is used only while rows scroll through a band.
        val masked = dockTop < FADE_TOP_END || dockBottom > FADE_BOT_START
        if (!masked && alpha >= 255) { drawRows(c); return }
        // painted extent: focus halos reach ROWS_HALO; the dock shadow (blur pad, drawn 36 px low) reaches further down
        val ds = dockShadow
        val below = if (ds != null) maxOf(ROWS_HALO, (ds.height - DOCK_H) / 2f + 36f) else ROWS_HALO
        val top = dockTop - ROWS_HALO
        val bottom = dockBottom + below
        val t = if (top < 0f) 0f else top
        val b = if (bottom > H) H else bottom
        if (b <= t) return
        val sc = c.saveLayerAlpha(0f, t, W, b, alpha)
        drawRows(c)
        if (masked) {
            var g = maskGrad
            if (g == null) {
                g = LinearGradient(0f, 0f, 0f, H, intArrayOf(0, 0, Color.BLACK, Color.BLACK, 0),
                    floatArrayOf(0f, FADE_TOP_START / H, FADE_TOP_END / H, FADE_BOT_START / H, FADE_BOT_END / H), Shader.TileMode.CLAMP)
                maskGrad = g
                pMask.shader = g
                pMask.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
            }
            c.drawRect(0f, t, W, b, pMask)
        }
        c.restoreToCount(sc)
    }

    private fun drawRows(c: Canvas) {
        var y = ROW0_TOP - ROWS_SHIFT * scroll
        val blur = if (darkMix >= .5f) blurDark else blurLight
        for (ri in 0 until cfg.rows.size) {
            val row = cfg.rows[ri]
            val visible = visibleCardIndices(ri)
            if (visible.isEmpty()) { y += DOCK_H + ROW_GAP; continue }
            // Only the top dock (row 0) has the Apple tvOS Liquid Glass pill container; lower rows float directly.
            val tilesW = visible.size * TILE_W + (visible.size - 1) * GAP
            if (ri == 0) {
                val dockW = DOCK_W
                val left = (W - dockW) / 2f
                drawGlass(c, left, y, dockW, DOCK_H, DOCK_R, blur)
            }
            val tx = (W - tilesW) / 2f
            val ty = y + 1 + PAD_Y
            // unfocused cards first, the focused one last so its scaled halo sits on top (z-index:3)
            for (position in visible.indices) {
                val ci = visible[position]
                if (!(zone == 0 && vpos == ri && col[ri] == ci)) drawCard(c, ri, ci, tx + position * (TILE_W + GAP), ty, 0f)
            }
            if (zone == 0 && vpos == ri && col[ri] in visible) {
                val fx = tx + visible.indexOf(col[ri]) * (TILE_W + GAP)
                drawCard(c, ri, col[ri], fx, ty, focusAmt)
            }
            y += DOCK_H + ROW_GAP
        }
    }

    /** Sleek Apple tvOS 27 Liquid Glass top dock rim & soft elevation (LiquidGlassView owns the refraction behind). */
    private fun drawGlass(c: Canvas, x: Float, y: Float, w: Float, h: Float, rad: Float, @Suppress("UNUSED_PARAMETER") blur: Bitmap?) {
        r.set(x, y, x + w, y + h)
        pFill.shader = null; pFill.color = Color.argb(18, 255, 255, 255)
        c.drawRoundRect(r, rad, rad, pFill)
        pStroke.shader = null; pStroke.strokeWidth = 1.6f; pStroke.color = Color.argb(115, 255, 255, 255)
        r.inset(0.8f, 0.8f)
        c.drawRoundRect(r, rad - 0.8f, rad - 0.8f, pStroke)
        pStroke.strokeWidth = 1f
    }

    private fun drawCard(c: Canvas, ri: Int, ci: Int, x: Float, y: Float, f: Float) {
        val grabbed = editMode && ri == editSourceRow && ci == editSourceCol
        val s = 1f + (if (grabbed) .14f else .08f) * f
        c.save()
        if (f > 0f) {
            c.translate(x + TILE_W / 2f, y + TILE_H / 2f)
            val ry = (-navTiltX * 4.4f * navTiltMix + stickTiltX * 5.5f) * f
            val rx = (navTiltY * 4.4f * navTiltMix - stickTiltY * 5.5f) * f
            camera.save(); camera.rotateY(ry); camera.rotateX(rx); camera.getMatrix(tiltMatrix); camera.restore()
            c.concat(tiltMatrix); c.translate(-(x + TILE_W / 2f), -(y + TILE_H / 2f))
        }
        c.scale(s, s, x + TILE_W / 2f, y + TILE_H / 2f)
        if (f > 0f) {
            val ts = tileShadow
            if (ts != null) {
                pShadow.color = Color.argb((255 * .42f * f).toInt(), 0, 0, 0)
                val pad = (ts.width - TILE_W) / 2f
                c.drawBitmap(ts, x - pad, y - pad + (if (grabbed) 22f else 16f), pShadow)
            }
        }
        val night = darkMix >= .5f
        val card = cfg.rows[ri].cards[ci]
        var art = (if (night) artDark else artLight)[ri][ci]
        if (art == null) art = (if (night) artLight else artDark)[ri][ci]
        val logo = if (night) cardLogoDark[ri][ci] ?: cardLogoLight[ri][ci] else cardLogoLight[ri][ci] ?: cardLogoDark[ri][ci]
        val banner = cardBanner[ri][ci]
        if (art == null) art = logo ?: cardIcon[ri][ci]
        if (card.placeholder) drawPlaceholder(c, card, x, y)
        else if (card.action == "folder") drawTvOsFolderCard(c, card, x, y, night, f)
        else if (art != null && !card.useAppIcon) c.drawBitmap(art, x, y, pBmp)
        else if (card.action.isNotEmpty()) drawActionCard(c, card, x, y, night)
        else if (logo != null) drawUnifiedAppCard(c, ri, ci, x, y, night, logo, f)
        else if (banner != null) drawPackageBanner(c, banner, card, x, y, night)
        else {
            // Clean single-surface 16:9 Liquid Glass card with centered app mark.
            drawUnifiedAppCard(c, ri, ci, x, y, night, cardIcon[ri][ci], f)
        }
        if (f > 0f) {
            r.set(x, y, x + TILE_W, y + TILE_H)
            lm.setTranslate(x, y); cardRim.setLocalMatrix(lm)
            pStroke.shader = cardRim; pStroke.color = Color.WHITE; pStroke.strokeWidth = 1f; pStroke.alpha = (235 * f).toInt()
            c.drawRoundRect(r, TILE_R, TILE_R, pStroke)
            pStroke.shader = null; pStroke.strokeWidth = 1f; pStroke.alpha = 255
            // One restrained light sweep replaces the doubled outline and colored focus halo.
            lm.setTranslate(x - TILE_W + shine * TILE_W * 2f, y); shineGrad.setLocalMatrix(lm)
            pShine.shader = shineGrad; pShine.alpha = (115 * f).toInt()
            c.drawRoundRect(r, TILE_R, TILE_R, pShine)
            pShine.shader = null; pShine.alpha = 255
        }
        c.restore()
    }

    /** Apple tvOS 26/27 Liquid Glass closed folder tile in the dock: translucent frosted shell + 3x2 miniature app grid. */
    private fun drawTvOsFolderCard(c: Canvas, card: NativeHomeConfig.Card, x: Float, y: Float, night: Boolean, f: Float) {
        val glassDark = GlassMotion.effectiveGlassDark(night)
        r.set(x, y, x + TILE_W, y + TILE_H)
        pFill.shader = LinearGradient(
            x, y, x + TILE_W * 0.5f, y + TILE_H,
            if (glassDark) Color.argb(138, 62, 74, 96) else Color.argb(198, 244, 248, 255),
            if (glassDark) Color.argb(168, 24, 30, 44) else Color.argb(212, 220, 228, 242),
            Shader.TileMode.CLAMP,
        )
        c.drawRoundRect(r, TILE_R, TILE_R, pFill)
        pFill.shader = null

        pFill.shader = LinearGradient(
            x, y, x, y + TILE_H * 0.45f,
            Color.argb(58, 255, 255, 255),
            Color.TRANSPARENT,
            Shader.TileMode.CLAMP,
        )
        c.drawRoundRect(r, TILE_R, TILE_R, pFill)
        pFill.shader = null

        pStroke.shader = null; pStroke.strokeWidth = 1.6f
        pStroke.color = Color.argb(if (glassDark) 130 else 185, 255, 255, 255)
        c.drawRoundRect(r, TILE_R, TILE_R, pStroke)

        val thumbs = folderMiniArtProvider?.invoke(card.ids) ?: emptyList()
        val padX = 16f
        val padY = 14f
        val gapX = 9f
        val gapY = 9f
        val miniW = (TILE_W - padX * 2f - gapX * 2f) / 3f
        val miniH = (TILE_H - padY * 2f - gapY) / 2f
        val miniRect = RectF()
        val clip = Path()
        for (i in 0 until minOf(6, maxOf(1, thumbs.size))) {
            val colIdx = i % 3
            val rowIdx = i / 3
            val mx = x + padX + colIdx * (miniW + gapX)
            val my = y + padY + rowIdx * (miniH + gapY)
            miniRect.set(mx, my, mx + miniW, my + miniH)
            val bmp = thumbs.getOrNull(i)
            if (bmp != null && !bmp.isRecycled) {
                c.save()
                clip.reset()
                clip.addRoundRect(miniRect, 9f, 9f, Path.Direction.CW)
                c.clipPath(clip)
                c.drawBitmap(bmp, null, miniRect, pBmp)
                c.restore()
            } else {
                pFill.color = Color.argb(46, 255, 255, 255)
                c.drawRoundRect(miniRect, 9f, 9f, pFill)
            }
            pStroke.strokeWidth = 0.8f
            pStroke.color = Color.argb(72, 255, 255, 255)
            c.drawRoundRect(miniRect, 9f, 9f, pStroke)
        }

        if (f > 0.1f) {
            pText.shader = null
            pText.typeface = NativeTypography.semibold
            pText.textSize = NativeTypography.optical(18f).coerceIn(15f, 22f)
            pText.textAlign = Paint.Align.CENTER
            pText.color = Color.WHITE
            pText.alpha = (235 * f).toInt()
            pText.setShadowLayer(4f, 0f, 2f, 0xAA000000.toInt())
            c.drawText(card.name.ifBlank { "Apps" }, x + TILE_W / 2f, y + TILE_H + 24f, pText)
            pText.clearShadowLayer()
            pText.alpha = 255
            pText.textAlign = Paint.Align.LEFT
            pText.typeface = REGULAR
        }
    }

    /** Full-bleed, rounded 16:9 artwork from the installed Android TV app's banner metadata or on-the-fly Apple tvOS generator. */
    private fun drawPackageBanner(c: Canvas, banner: Bitmap, card: NativeHomeConfig.Card, x: Float, y: Float, night: Boolean) {
        r.set(x, y, x + TILE_W, y + TILE_H)
        c.save()
        val clip = Path().apply { addRoundRect(r, TILE_R, TILE_R, Path.Direction.CW) }
        c.clipPath(clip)
        c.drawBitmap(banner, null, r, pBmp)
        c.restore()
        pStroke.shader = null; pStroke.strokeWidth = 1f
        pStroke.color = if (night) 0x45FFFFFF else 0x38FFFFFF
        c.drawRoundRect(r, TILE_R, TILE_R, pStroke)
    }

    private fun cleanBannerTitle(raw: String): String = when (raw.trim()) {
        "Google Play Store" -> "Play Store"
        "Google Play Games" -> "Play Games"
        "Google Play Movies & TV" -> "Play Movies"
        "Android TV Settings" -> "Settings"
        else -> raw.trim()
    }

    /** On-the-fly 16:9 Orpheon-style obsidian/clean banner card: centered [Logo Mark] + [Bold Wordmark] lockup. */
    private fun drawUnifiedAppCard(c: Canvas, ri: Int, ci: Int, x: Float, y: Float, night: Boolean, icon: Bitmap?, focus: Float) {
        val card = cfg.rows[ri].cards[ci]
        r.set(x, y, x + TILE_W, y + TILE_H)
        // Clean, rich matte obsidian surface (identical to Orpheon's native 16:9 tile)
        pFill.shader = null
        pFill.color = if (night) 0xFF0C0E13.toInt() else 0xFFF7F9FC.toInt()
        pFill.alpha = 255
        c.drawRoundRect(r, TILE_R, TILE_R, pFill)
        // Very subtle 1px edge hairline
        pStroke.shader = null; pStroke.strokeWidth = 1f
        pStroke.color = if (night) 0x26FFFFFF else 0x22000000
        c.drawRoundRect(r, TILE_R, TILE_R, pStroke)

        val px = (stickTiltX * 6f - navTiltX * 4f * navTiltMix) * focus
        val py = (stickTiltY * 4f + navTiltY * 3f * navTiltMix) * focus
        val label = cleanBannerTitle(card.name.ifBlank { labels[ri][ci] })

        if (icon != null && !icon.isRecycled) {
            val aspect = icon.width.toFloat() / icon.height.coerceAtLeast(1).toFloat()
            if (aspect > 1.38f) {
                val maxW = TILE_W * 0.74f
                val maxH = TILE_H * 0.60f
                val drawW = minOf(maxW, maxH * aspect)
                val drawH = drawW / aspect
                r.set(x + (TILE_W - drawW) / 2f + px, y + (TILE_H - drawH) / 2f + py,
                    x + (TILE_W + drawW) / 2f + px, y + (TILE_H + drawH) / 2f + py)
                c.drawBitmap(icon, null, r, pBmp)
            } else {
                // Optically centered [Mark] + [Bold Title] lockup matching Orpheon's exact proportions
                val iconSize = TILE_H * 0.46f
                val gap = 14f
                val maxTotalW = TILE_W - 44f
                pText.typeface = NativeTypography.bold
                pText.color = if (night) Color.WHITE else 0xFF141822.toInt()
                pText.textAlign = Paint.Align.LEFT
                var ts = 28f
                pText.textSize = ts
                while (ts > 19f && (iconSize + gap + pText.measureText(label)) > maxTotalW) {
                    ts -= 1f
                    pText.textSize = ts
                }
                val shown = if (iconSize + gap + pText.measureText(label) > maxTotalW) label.take(11) + "…" else label
                val textW = pText.measureText(shown)
                val totalW = iconSize + gap + textW
                val startX = x + (TILE_W - totalW) / 2f + px
                val iconY = y + (TILE_H - iconSize) / 2f + py
                val iconRect = RectF(startX, iconY, startX + iconSize, iconY + iconSize)
                c.save()
                val clipP = Path().apply { addRoundRect(iconRect, 14f, 14f, Path.Direction.CW) }
                c.clipPath(clipP)
                c.drawBitmap(icon, null, iconRect, pBmp)
                c.restore()

                val fm = pText.fontMetrics
                val baseY = y + TILE_H / 2f - (fm.ascent + fm.descent) / 2f + py * 0.8f
                c.drawText(shown, iconRect.right + gap, baseY, pText)
            }
        }
    }

    private fun drawActionCard(c: Canvas, card: NativeHomeConfig.Card, x: Float, y: Float, night: Boolean) {
        r.set(x, y, x + TILE_W, y + TILE_H)
        pFill.shader = null; pFill.color = if (night) 0xFF151B26.toInt() else 0xFFF1F5F9.toInt()
        c.drawRoundRect(r, TILE_R, TILE_R, pFill)
        pFill.color = Color.argb(34, Color.red(card.accent), Color.green(card.accent), Color.blue(card.accent))
        c.drawRoundRect(r, TILE_R, TILE_R, pFill)
        pStroke.color = Color.argb(if (night) 95 else 115, Color.red(card.accent), Color.green(card.accent), Color.blue(card.accent))
        c.drawRoundRect(r, TILE_R, TILE_R, pStroke)
        val cx = x + TILE_W / 2f; val cy = y + TILE_H / 2f
        val ink = if (night) Color.WHITE else 0xFF233449.toInt()
        when (card.action) {
            "search" -> NativeIcons.search(c, cx, cy, 34f, ink, 1f)
            "settings" -> NativeIcons.gear(c, cx, cy, 34f, ink, 1f)
            "store" -> NativeIcons.store(c, cx, cy, 34f, ink, 1f)
            "folder" -> {
                fillFolder(c, cx, cy, card.accent)
            }
            else -> Unit
        }
    }

    private fun fillFolder(c: Canvas, cx: Float, cy: Float, accent: Int) {
        val side = 28f; val gap = 7f
        for (row in 0..1) for (col in 0..1) {
            val left = cx - side - gap / 2 + col * (side + gap)
            val top = cy - side - gap / 2 + row * (side + gap)
            r.set(left, top, left + side, top + side); pFill.color = accent
            c.drawRoundRect(r, 7f, 7f, pFill)
        }
    }

    /** Screen-aligned shader over the pre-blurred wallpaper (one per theme, built once). */
    private fun blurShader(blur: Bitmap): BitmapShader {
        var sh = if (blur === blurDark) blurShDark else blurShLight
        if (sh == null) {
            sh = BitmapShader(blur, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            lm.setScale(W / blur.width, H / blur.height)
            sh.setLocalMatrix(lm)
            if (blur === blurDark) blurShDark = sh else blurShLight = sh
        }
        return sh
    }

    /**
     * Blurred backdrop for a panel drawn under canvas.translate(tx, ty) (the Control Centre). Content behind the panel is
     * covered rather than blurred - backdrop-filter has no API 30 equivalent - so only the wallpaper shows through.
     */
    fun drawBlurBackdrop(c: Canvas, rr: RectF, rad: Float, tx: Float, ty: Float, alpha: Float) {
        val blur = (if (darkMix >= .5f) blurDark else blurLight) ?: return
        val sh = blurShader(blur)
        lm.setScale(W / blur.width, H / blur.height); lm.postTranslate(-tx, -ty); sh.setLocalMatrix(lm)
        pGlass.shader = sh; pGlass.colorFilter = saturate; pGlass.alpha = (255 * alpha).toInt()
        c.drawRoundRect(rr, rad, rad, pGlass)
        pGlass.shader = null; pGlass.colorFilter = null; pGlass.alpha = 255
        lm.setScale(W / blur.width, H / blur.height); sh.setLocalMatrix(lm)
    }

    private val recFocusGrad = LinearGradient(0f, 0f, 0f, REC_H_HAS, 0xF7FFFFFF.toInt(), 0xE6EEF1F8.toInt(), Shader.TileMode.CLAMP)
    private val pDash = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f; pathEffect = DashPathEffect(floatArrayOf(6f, 5f), 0f) }
    private val lightFace: Typeface get() = NativeTypography.regular

    /** `.tile.ph`: dashed outline, "+" above the name (a configured placeholder slot). */
    private fun drawPlaceholder(c: Canvas, k: NativeHomeConfig.Card, x: Float, y: Float) {
        r.set(x, y, x + TILE_W, y + TILE_H)
        pFill.shader = if (darkMix >= .5f) appCardDark[0][0] else appCardLight[0][0]
        pFill.alpha = if (editMode) 180 else 118
        c.drawRoundRect(r, TILE_R, TILE_R, pFill)
        pFill.shader = null; pFill.alpha = 255
        r.inset(1f, 1f)
        if (editMode) {
            pDash.color = 0x59FFFFFF
            c.drawRoundRect(r, TILE_R - 1f, TILE_R - 1f, pDash)
        } else {
            pStroke.shader = null; pStroke.strokeWidth = 1f; pStroke.color = 0x28FFFFFF
            c.drawRoundRect(r, TILE_R - 1f, TILE_R - 1f, pStroke)
        }
        val cx = x + TILE_W / 2f
        pText.textAlign = Paint.Align.CENTER; pText.color = if (editMode) 0xD9FFFFFF.toInt() else 0x75FFFFFF
        pText.typeface = lightFace; pText.textSize = if (editMode) 42f else 36f
        c.drawText("+", cx, y + 78f, pText)
        pText.typeface = BOLD; pText.textSize = if (editMode) 18f else 16f
        c.drawText(if (k.name.isBlank()) "Add App" else k.name, cx, y + 116f, pText)
        pText.typeface = REGULAR
    }

    /** #recent (recent.css): empty hint, or the last launched app's art and name; focusable only in the second state. */
    private fun drawRecent(c: Canvas) {
        val a = (1f - scroll) * (1f - .7f * dimMix())        // .scrolled: fades out; ccopen/searchopen: .3
        if (a <= 0.01f) return
        val has = recentOn
        val f = if (has && zone == 1 && hdrIdx == HomeNav.RECENT) btnAmt else 0f
        val x = REC_X
        val y = REC_Y
        val w = REC_W
        val h = if (has) REC_H_HAS else REC_H_EMPTY
        val rad = 36f
        c.save()
        c.translate(0f, -28 * scroll)
        if (f > 0f) c.scale(1f + .04f * f, 1f + .04f * f, x + w / 2f, y + h / 2f)       // #recent.f scale(1.04)
        r.set(x, y, x + w, y + h)
        pFill.shader = null; pFill.color = Color.argb((128 * a).toInt(), 30, 34, 46)
        c.drawRoundRect(r, rad, rad, pFill)
        lm.setTranslate(x, y); dockSheen.setLocalMatrix(lm); pSheen.shader = dockSheen; pSheen.alpha = (255 * a).toInt()
        c.drawRoundRect(r, rad, rad, pSheen); pSheen.alpha = 255
        if (f > 0f) {                                       // bright focus, the same inversion the header buttons use
            lm.setTranslate(x, y); recFocusGrad.setLocalMatrix(lm)
            pFill.shader = recFocusGrad; pFill.alpha = (255 * f * a).toInt()
            c.drawRoundRect(r, rad, rad, pFill)
            pFill.shader = null; pFill.alpha = 255
        }
        pStroke.strokeWidth = 1f; pStroke.color = blend(0x33FFFFFF, 0xFFFFFFFF.toInt(), f); pStroke.alpha = (Color.alpha(pStroke.color) * a).toInt()
        c.drawRoundRect(r, rad, rad, pStroke)
        pText.textAlign = Paint.Align.LEFT; pText.shader = null
        pText.typeface = BOLD; pText.textSize = 15f; pText.letterSpacing = .08f
        val cap = blend(0xB2FFFFFF.toInt(), 0x9914161C.toInt(), f)
        pText.color = cap; pText.alpha = (Color.alpha(cap) * a).toInt()
        c.drawText("RECENTLY USED", x + 22, y + 33, pText)
        pText.letterSpacing = 0f
        if (!has) {
            pText.typeface = REGULAR; pText.textSize = 19f; pText.color = Color.WHITE; pText.alpha = (200 * a).toInt()
            c.drawText("Apps you open will appear here", x + 22, y + 72, pText)
        } else {
            val tx = x + 22
            val ty = y + 49
            val th = if (darkMix >= .5f) recentDark ?: recentLight else recentLight ?: recentDark
            if (th != null) {
                pBmp.alpha = (255 * a).toInt(); c.drawBitmap(th, tx, ty, pBmp); pBmp.alpha = 255
            } else {
                r.set(tx, ty, tx + RTHUMB_W, ty + RTHUMB_H)
                pFill.color = Color.argb((31 * a).toInt(), 255, 255, 255)
                c.drawRoundRect(r, 16f, 16f, pFill)
                val ink = blend(0xFFFFFFFF.toInt(), 0xFF14161C.toInt(), f)
                pText.typeface = BOLD; pText.textAlign = Paint.Align.CENTER; pText.textSize = 24f
                pText.color = ink; pText.alpha = (Color.alpha(ink) * a).toInt()
                c.drawText(recentInitials, tx + RTHUMB_W / 2f, ty + RTHUMB_H / 2f + 8.5f, pText)
                pText.textAlign = Paint.Align.LEFT
            }
            val ink = blend(0xFFFFFFFF.toInt(), 0xFF14161C.toInt(), f)
            pText.typeface = BOLD; pText.textSize = 21.6f; pText.color = ink; pText.alpha = (255 * a).toInt()
            val cy = ty + RTHUMB_H / 2f
            val n = recentLines.size
            for (i in 0 until n) c.drawText(recentLines[i], tx + RTHUMB_W + 17f, cy + 7.6f + (i - (n - 1) / 2f) * 26f, pText)
            pText.typeface = REGULAR
        }
        pText.typeface = REGULAR; pText.alpha = 255
        c.restore()
    }

    private fun drawToast(c: Canvas) {
        val t = toast
        if (t == null || toastMix <= 0f) return
        pText.typeface = NativeTypography.semibold
        pText.textAlign = Paint.Align.CENTER
        pText.textSize = NativeTypography.optical(22f).coerceIn(19f, 26f)
        pText.color = Color.WHITE
        val tw = pText.measureText(t)
        val cy = 54f
        r.set(W / 2f - tw / 2f - 36f, cy - 26f, W / 2f + tw / 2f + 36f, cy + 26f)
        pFill.shader = null; pFill.color = Color.argb((220 * toastMix).toInt(), 20, 24, 34)
        c.drawRoundRect(r, 30f, 30f, pFill)
        pStroke.shader = null; pStroke.strokeWidth = 1.4f; pStroke.color = Color.argb((95 * toastMix).toInt(), 255, 255, 255)
        c.drawRoundRect(r, 30f, 30f, pStroke)
        pText.alpha = (255 * toastMix).toInt()
        c.drawText(t, W / 2f, cy + 8f, pText)
        pText.typeface = REGULAR
    }

    /** Focused card index for tests: row, column (or -1, header index when the header has focus). */
    fun focusForTest(): IntArray = if (zone == 0) intArrayOf(vpos, col[vpos]) else intArrayOf(-1, hdrIdx)

    /** Lists of values that tests and the latency probe can read without reaching into drawing state. */
    fun cardNames(row: Int): List<String> = cfg.rows[row].cards.map { it.name }
}
