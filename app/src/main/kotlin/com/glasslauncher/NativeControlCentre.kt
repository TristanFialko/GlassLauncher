package com.glasslauncher

import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuffColorFilter
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.KeyEvent
import androidx.dynamicanimation.animation.FloatValueHolder
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce

/**
 * Control Centre (S4) drawn natively: controlcentre.css geometry (right-hand panel 800 px wide, 32 px inset, 52 px
 * radius, 4-column grid, slide-in over 420 ms) with every tile of controlcentre.js. Rules and texts live in
 * [CcLogic]; state is read on the worker by [ControlCentreController] and arrives through the set* methods below
 * (UI thread), which also pre-wrap the subtitles so [draw] never formats or allocates.
 */
class NativeControlCentre(private val home: NativeHomeView) {
    companion object {
        const val PW = 800f
        const val INSET = 32f
        const val PR = 52f
        const val TILE_R = 48f
        const val GRID_X = 38f
        const val GRID_TOP = 148f
        private const val PAD_X = 24f
        private const val CHIP = 66f
        private const val TXT_GAP = 18f
        private const val DIM = .58f
        private const val BIG = 0
        private const val WIDE = 1
        private const val MINI = 3
        private val CLASS = intArrayOf(BIG, WIDE, WIDE, WIDE, WIDE, MINI, MINI, MINI)
        private val SUB_LINES = intArrayOf(0, 1, 1, 1, 1, 0, 0, 0)
    }

    var isOpen = false
    var sel = 0
    var selAmt = 1f
    /** 0 = body (tiles or profiles grid), 1 = Control Centre header icon, 2 = Profile header icon. */
    var headerFocus = 0
    var profileTabOpen = false
    var customiseOpen = false
    private var customiseSel = 0
    private var profileSel = 0
    private var connectedControllerName: String? = null

    data class CustomModule(val id: String, val label: String, val icon: Int)
    private val customModules = listOf(
        CustomModule("ctrl", "Controller", CcIcon.CONTROLLER),
        CustomModule("access", "Accessibility", CcIcon.ACCESSIBILITY),
        CustomModule("srch", "Search", CcIcon.SEARCH),
        CustomModule("settings", "Settings", CcIcon.SETTINGS),
        CustomModule("all_apps", "All Apps", CcIcon.DEVICE),
        CustomModule("store", "App Store", CcIcon.PROFILES),
        CustomModule("wallpapers", "Wallpapers", CcIcon.THEME),
        CustomModule("soundpack", "Sound Packs", CcIcon.VOLUME),
        CustomModule("screensaver", "Screensaver", CcIcon.SLEEP),
        CustomModule("prof", "Profiles", CcIcon.PROFILES),
    )
    private val ccPrefs by lazy { home.context.getSharedPreferences("glass_cc_custom", android.content.Context.MODE_PRIVATE) }
    private val customSlots = arrayOf("ctrl", "access", "srch")

    private fun loadCustomSlots() {
        val saved = ccPrefs.getString("slots", null)?.split(",")?.filter { it.isNotBlank() }
        if (saved != null && saved.size == 3) {
            for (i in 0..2) customSlots[i] = saved[i]
        }
        syncCustomSlotIcons()
    }

    private fun syncCustomSlotIcons() {
        for (i in 0..2) {
            val mod = customModules.firstOrNull { it.id == customSlots[i] } ?: customModules[i]
            tiles[CcLogic.T_CTRL + i] = CcTile("", "", false, mod.icon)
        }
    }
    private var tabMix = 0f
    private val tabValue = FloatValueHolder(0f)
    private var tabSpring: SpringAnimation? = null

    private fun setProfileTab(open: Boolean) {
        if (profileTabOpen == open) return
        profileTabOpen = open
        tabSpring?.cancel()
        tabValue.value = tabMix
        tabSpring = SpringAnimation(tabValue).apply {
            spring = SpringForce(if (open) 1f else 0f).setStiffness(SpringForce.STIFFNESS_MEDIUM).setDampingRatio(0.76f)
            addUpdateListener { _, value, _ -> tabMix = value.coerceIn(0f, 1f); home.invalidate() }
            animateToFinalPosition(if (open) 1f else 0f)
        }
    }

    @JvmField var sun: Bitmap? = null
    @JvmField var moon: Bitmap? = null

    // tile state: written and read on the UI thread only
    private val tiles = arrayOf(
        CcTile("", "", false, CcIcon.POWER),
        CcTile("", "…", false, CcIcon.WIFI_OFF),
        CcTile("Off", "Light appearance", false, CcIcon.THEME),
        CcTile("", "…", false, CcIcon.VOLUME),
        CcTile("Off", "Timer off", false, CcIcon.SLEEP),
        CcTile("", "", false, CcIcon.CONTROLLER),
        CcTile("", "", false, CcIcon.ACCESSIBILITY),
        CcTile("", "", false, CcIcon.SEARCH),
    )
    private val subLines = Array(CcLogic.COUNT) { arrayOf("") }
    private var volPct = -1
    private var volMuted = false

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG)
    private val scrim = Paint()
    private val bmp = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val semi: Typeface get() = NativeTypography.semibold
    private val reg: Typeface = NativeHomeView.REGULAR
    private val panelSheen = LinearGradient(0f, 0f, PW * .82f, 1016f * .57f, 0x21FFFFFF, 0x0EFFFFFF, Shader.TileMode.CLAMP)
    private val tileSheen = LinearGradient(0f, 0f, 300f, 210f, 0x25FFFFFF, 0x11FFFFFF, Shader.TileMode.CLAMP)
    private val focusSheen = LinearGradient(0f, 0f, 300f, 210f, 0x4AFFFFFF, 0x29FFFFFF, Shader.TileMode.CLAMP)
    private val lm = Matrix()
    private val r = RectF()
    private var selectionSpring: SpringAnimation? = null
    private val selectionValue = FloatValueHolder(1f)
    private var tintColor = 0
    private var tintFilter: PorterDuffColorFilter? = null

    init {
        stroke.style = Paint.Style.STROKE
        scrim.shader = LinearGradient(0f, 0f, NativeHomeView.W, 0f, intArrayOf(0x00060810, 0x00060810, 0x57060810), floatArrayOf(0f, .38f, 1f), Shader.TileMode.CLAMP)
        for (i in 0 until CcLogic.COUNT) layout(i)
    }

    // ---------------- state (UI thread) ----------------
    fun setTile(i: Int, t: CcTile) { tiles[i] = t; layout(i); home.invalidate() }

    fun setVolume(v: CcVolume) {
        volPct = if (v.available) v.pct else -1
        volMuted = v.muted
        setTile(CcLogic.T_VOL, v.tile)
    }

    /** Sound / Display dim when this box has no such settings page (registry.hasSettings). */
    fun setShortcutDim(i: Int, dim: Boolean) {
        val t = tiles[i]
        if (t.dim != dim) setTile(i, CcTile(t.value, t.sub, t.on, t.icon, dim))
    }

    private fun subWidth(i: Int): Float = when (CLASS[i]) {
        BIG -> CcLogic.tileW(i) - 60f
        else -> CcLogic.tileW(i) - PAD_X - (PAD_X + CHIP + TXT_GAP)
    }

    private fun layout(i: Int) {
        if (SUB_LINES[i] == 0) return
        text.typeface = reg; text.textSize = 20f
        subLines[i] = wrap(tiles[i].sub, subWidth(i), SUB_LINES[i])
    }

    /** Greedy word wrap into at most [maxLines] lines; the last line is ellipsized. */
    private fun wrap(s: String, maxW: Float, maxLines: Int): Array<String> {
        if (s.isEmpty()) return arrayOf("")
        val out = ArrayList<String>(maxLines)
        var rest = s
        while (rest.isNotEmpty() && out.size < maxLines) {
            if (text.measureText(rest) <= maxW) { out.add(rest); rest = ""; break }
            if (out.size == maxLines - 1) { out.add(ellipsize(rest, maxW)); rest = ""; break }
            var n = text.breakText(rest, true, maxW, null)
            val sp = rest.lastIndexOf(' ', n - 1)
            if (sp > 0) n = sp
            out.add(rest.substring(0, n).trimEnd())
            rest = rest.substring(n).trimStart()
        }
        return out.toTypedArray()
    }

    private fun ellipsize(s: String, max: Float): String {
        if (text.measureText(s) <= max) return s
        var e: String = s
        while (e.length > 1 && text.measureText("$e…") > max) e = e.substring(0, e.length - 1)
        return "$e…"
    }

    private fun refreshConnectedController() {
        connectedControllerName = try {
            android.view.InputDevice.getDeviceIds().asSequence()
                .mapNotNull { android.view.InputDevice.getDevice(it) }
                .firstOrNull { dev ->
                    !dev.isVirtual &&
                        ((dev.sources and android.view.InputDevice.SOURCE_GAMEPAD) == android.view.InputDevice.SOURCE_GAMEPAD ||
                            (dev.sources and android.view.InputDevice.SOURCE_JOYSTICK) == android.view.InputDevice.SOURCE_JOYSTICK)
                }?.name?.takeIf { it.isNotBlank() }?.let { raw ->
                    when {
                        raw.contains("DualSense", true) -> "DualSense"
                        raw.contains("Wireless Controller", true) || raw.contains("DualShock", true) || raw.contains("Sony", true) -> "DualShock 4"
                        else -> raw.take(22)
                    }
                }
        } catch (_: Throwable) { null }
    }

    // ---------------- input ----------------
    fun open(focus: Int = CcLogic.T_THEME) {
        isOpen = true; sel = focus; selAmt = 1f; headerFocus = 0; profileTabOpen = false; customiseOpen = false; tabMix = 0f; profileSel = 0
        loadCustomSlots()
        refreshConnectedController()
        home.host.playOpen()
        home.host.controlCentreAction("open", 0)
    }

    fun onKey(code: Int, e: KeyEvent): Boolean {
        // In-built Control Centre Customisation overlay (no separate menu needed!)
        if (customiseOpen) {
            when (code) {
                KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BUTTON_X -> {
                    home.host.playBack(); customiseOpen = false; home.invalidate(); return true
                }
                KeyEvent.KEYCODE_DPAD_UP -> if (customiseSel >= 2) { customiseSel -= 2; home.host.playNav(); home.invalidate() }
                KeyEvent.KEYCODE_DPAD_DOWN -> if (customiseSel + 2 <= customModules.lastIndex) { customiseSel += 2; home.host.playNav(); home.invalidate() }
                KeyEvent.KEYCODE_DPAD_LEFT -> if (customiseSel % 2 == 1) { customiseSel--; home.host.playNav(); home.invalidate() }
                KeyEvent.KEYCODE_DPAD_RIGHT -> if (customiseSel % 2 == 0 && customiseSel + 1 <= customModules.lastIndex) { customiseSel++; home.host.playNav(); home.invalidate() }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A -> {
                    if (e.repeatCount == 0) {
                        val mod = customModules[customiseSel]
                        val existing = customSlots.indexOf(mod.id)
                        if (existing >= 0) {
                            // Rotate slot to next unused module
                            val fallback = customModules.firstOrNull { it.id !in customSlots } ?: customModules[0]
                            customSlots[existing] = fallback.id
                        } else {
                            // Shift into active 3-slot dock
                            customSlots[0] = customSlots[1]
                            customSlots[1] = customSlots[2]
                            customSlots[2] = mod.id
                        }
                        ccPrefs.edit().putString("slots", customSlots.joinToString(",")).apply()
                        syncCustomSlotIcons()
                        home.host.playClick()
                        home.invalidate()
                    }
                }
            }
            return true
        }
        // Header bar: Control Centre icon (1) and Profile icon (2) are two separate focusable/clickable buttons.
        if (headerFocus != 0) {
            when (code) {
                KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_BUTTON_B -> {
                    headerFocus = 0; home.host.playBack(); home.closeControlCentre(); return true
                }
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_BUTTON_L1 -> {
                    if (headerFocus == 2) {
                        headerFocus = 1; setProfileTab(false); home.host.playNav(); home.invalidate()
                    }
                    return true
                }
                KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_BUTTON_R1 -> {
                    if (headerFocus == 1) {
                        headerFocus = 2
                        profileSel = home.host.profileNames().indexOf(home.host.activeProfileName()).coerceAtLeast(0)
                        setProfileTab(true); home.host.playNav(); home.invalidate()
                    }
                    return true
                }
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    headerFocus = 0; home.host.playNav(); home.invalidate(); return true
                }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A -> {
                    if (e.repeatCount > 0) return true
                    if (headerFocus == 1) {
                        setProfileTab(false); headerFocus = 0; home.host.playClick(); home.invalidate()
                    } else {
                        profileSel = home.host.profileNames().indexOf(home.host.activeProfileName()).coerceAtLeast(0)
                        setProfileTab(true); headerFocus = 0; home.host.playOpen(); home.invalidate()
                    }
                    return true
                }
                else -> return true
            }
        }
        if (profileTabOpen) {
            val profiles = home.host.profileNames()
            val maxIdx = profiles.size // last slot is "+ Add Profile"
            when (code) {
                KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_BUTTON_B -> {
                    home.host.playBack()
                    setProfileTab(false); headerFocus = 0
                    home.invalidate(); return true
                }
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    if (profileSel % 2 == 1) { profileSel--; home.host.playNav(); home.invalidate() }
                    else { home.host.playNav(); setProfileTab(false); headerFocus = 0; home.invalidate() }
                    return true
                }
                KeyEvent.KEYCODE_BUTTON_L1 -> {
                    home.host.playNav()
                    setProfileTab(false); headerFocus = 0
                    home.invalidate(); return true
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    if (profileSel % 2 == 0 && profileSel + 1 <= maxIdx) { profileSel++; home.host.playNav(); home.invalidate() }
                    return true
                }
                KeyEvent.KEYCODE_DPAD_UP -> {
                    if (profileSel >= 2) { profileSel -= 2; home.host.playNav(); home.invalidate() }
                    else { headerFocus = 2; home.host.playNav(); home.invalidate() }
                    return true
                }
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    if (profileSel + 2 <= maxIdx) { profileSel += 2; home.host.playNav(); home.invalidate() }
                    return true
                }
                KeyEvent.KEYCODE_BUTTON_X -> {
                    if (e.repeatCount == 0 && profileSel < profiles.size) {
                        home.host.playClick()
                        home.host.renameProfileByName(profiles[profileSel])
                    }
                    return true
                }
                KeyEvent.KEYCODE_BUTTON_Y -> {
                    if (e.repeatCount == 0 && profileSel < profiles.size) {
                        home.host.playOpen()
                        home.closeControlCentre()
                        home.host.openProfileSwitcher()
                    }
                    return true
                }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A -> {
                    if (e.repeatCount > 0) return true
                    home.host.playClick()
                    if (profileSel == profiles.size) home.host.addNewProfile()
                    else {
                        home.host.selectProfileByName(profiles[profileSel])
                        home.closeControlCentre()
                    }
                    home.invalidate()
                    return true
                }
                else -> return true
            }
        }
        if (code == KeyEvent.KEYCODE_BUTTON_R1 && e.repeatCount == 0) {
            profileSel = home.host.profileNames().indexOf(home.host.activeProfileName()).coerceAtLeast(0)
            setProfileTab(true); headerFocus = 0
            home.host.playOpen(); home.invalidate(); return true
        }
        when (code) {
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_BUTTON_B -> { home.host.playBack(); home.closeControlCentre(); return true }
            KeyEvent.KEYCODE_DPAD_UP -> {
                val up = CcLogic.NAV[sel][CcLogic.UP]
                if (up < 0) {
                    headerFocus = 1
                    home.host.playNav()
                    home.invalidate()
                    return true
                }
                return move(up)
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> return move(CcLogic.NAV[sel][CcLogic.DOWN])
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                if (sel == CcLogic.T_VOL) { home.host.controlCentreAction("vol", -1); return true }
                return move(CcLogic.NAV[sel][CcLogic.LEFT])
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if (sel == CcLogic.T_VOL) { home.host.controlCentreAction("vol", 1); return true }
                return move(CcLogic.NAV[sel][CcLogic.RIGHT])
            }
            KeyEvent.KEYCODE_TAB -> { selectNav(CcLogic.tab(sel, if (e.isShiftPressed) -1 else 1)); return true }
            KeyEvent.KEYCODE_BUTTON_X -> {
                if (e.repeatCount == 0) {
                    customiseOpen = true; customiseSel = 0
                    home.host.playOpen(); home.invalidate()
                }
                return true
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A -> {
                if (e.repeatCount > 0) return true      // holding OK must not toggle repeatedly
                home.host.playClick()
                val actionId = if (sel >= CcLogic.T_CTRL) customSlots[sel - CcLogic.T_CTRL] else CcLogic.IDS[sel]
                if (actionId == "srch") home.closeControlCentre()
                home.host.controlCentreAction(actionId, 0)
                return true
            }
            // hardware volume keys belong to the system; the activity re-reads the volume ~250 ms later
            KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE -> return false
            else -> return true     // the panel is modal: nothing reaches the home screen behind it
        }
    }

    private fun move(to: Int): Boolean {
        if (to >= 0 && to != sel) selectNav(to)
        return true
    }

    private fun selectNav(to: Int) {
        sel = to
        home.host.playNav()
        selectionSpring?.cancel()
        selectionValue.value = 0f
        selectionSpring = SpringAnimation(selectionValue).apply {
            spring = SpringForce(1f).setStiffness(SpringForce.STIFFNESS_MEDIUM).setDampingRatio(.62f)
            addUpdateListener { _, value, _ -> selAmt = value; home.invalidate() }
            animateToFinalPosition(1f)
        }
    }

    // ---------------- drawing ----------------
    fun draw(c: Canvas, mix: Float) {
        scrim.alpha = (255 * minOf(1f, mix * 1.2f)).toInt()
        c.drawRect(0f, 0f, NativeHomeView.W, NativeHomeView.H, scrim)
        val x = NativeHomeView.W - INSET - PW + (1f - mix) * 140f
        val y = INSET
        c.save()
        c.translate(x, y)
        val sc = 0.95f + 0.05f * mix
        c.scale(sc, sc, PW / 2f, NativeHomeView.H / 2f)
        // Floating Control Centre header matches tvOS 27: time on left, CC switch badge + profile avatar on right.
        val hy = 72f
        text.textAlign = Paint.Align.LEFT; text.typeface = semi; text.color = Color.WHITE; text.alpha = (255 * mix).toInt()
        text.textSize = 38f
        c.drawText(home.ccTime, GRID_X + 12f, hy + 13f, text)
        val badgeCx = PW - 130f
        val avatarCx = PW - 58f
        // Two separate clickable/focusable header buttons:
        // Control Centre icon (1) sits directly over the aligned LiquidGlassView lens (no opaque grey fill!);
        // Profile icon (2) is the circular avatar right beside it.
        val ccFocused = headerFocus == 1
        val profFocused = headerFocus == 2
        val ccR = if (ccFocused) 30f else 26f
        stroke.strokeWidth = if (ccFocused) 3.2f else 1.5f
        stroke.color = Color.argb(((if (ccFocused) 255 else 175) * mix).toInt(), 255, 255, 255)
        c.drawCircle(badgeCx, hy, if (ccFocused) ccR + 4f else ccR, stroke)
        NativeIcons.controlCentre(c, badgeCx, hy, if (ccFocused) 15.5f else 14f, Color.WHITE, mix)

        val avR = if (profFocused) 30f else 26f
        val hdrBmp = home.host.profileAvatarBitmap(home.host.activeProfileName())
        if (hdrBmp != null) {
            drawAvatarCircle(c, hdrBmp, avatarCx, hy, avR, mix)
        } else {
            fill.color = Color.argb((240 * mix).toInt(), 148, 183, 216)
            c.drawCircle(avatarCx, hy, avR, fill)
            text.textAlign = Paint.Align.CENTER; text.typeface = semi; text.textSize = if (profFocused) 22f else 20f
            text.color = Color.argb((255 * mix).toInt(), 22, 32, 44)
            c.drawText(NativeHomeConfig.initials(home.host.activeProfileName()), avatarCx, hy + 7f, text)
        }
        if (profFocused || profileTabOpen) {
            stroke.strokeWidth = if (profFocused) 3.2f else 2.0f
            stroke.color = Color.argb(((if (profFocused) 255 else 185) * mix).toInt(), 255, 255, 255)
            c.drawCircle(avatarCx, hy, avR + (if (profFocused) 4f else 2f), stroke)
        }
        text.textAlign = Paint.Align.LEFT

        if (customiseOpen) {
            drawCustomiseTab(c, mix)
            c.restore()
            return
        }

        if (profileTabOpen || tabMix > 0.02f) {
            c.save()
            c.translate((1f - tabMix) * 42f, 0f)
            drawProfileTab(c, mix * tabMix)
            c.restore()
            if (tabMix >= 0.98f) {
                c.restore()
                return
            }
        }

        val tilesAlpha = mix * (1f - tabMix)
        if (tilesAlpha > 0.02f) {
            c.save()
            c.translate(-tabMix * 42f, 0f)
            for (i in 0 until CcLogic.COUNT) {
                drawTile(c, i, GRID_X + CcLogic.tileX(i), GRID_TOP + CcLogic.tileY(i), CcLogic.tileW(i), CcLogic.tileH(i),
                    if (isOpen && headerFocus == 0 && !profileTabOpen && i == sel) selAmt else 0f, tilesAlpha)
            }
            // Controller connection status badge below the circular buttons.
            val ctrlStatus = connectedControllerName?.let { "$it · Connected" } ?: "No Controller Connected"
            val badgeY = GRID_TOP + 690f
            text.textAlign = Paint.Align.CENTER; text.typeface = semi; text.textSize = 18f
            val pillW = text.measureText(ctrlStatus) + 56f
            val pillCx = PW / 2f
            r.set(pillCx - pillW / 2f, badgeY - 20f, pillCx + pillW / 2f, badgeY + 20f)
            fill.color = Color.argb((84 * tilesAlpha).toInt(), 16, 22, 34)
            c.drawRoundRect(r, 20f, 20f, fill)
            stroke.strokeWidth = 1.2f; stroke.color = Color.argb((75 * tilesAlpha).toInt(), 255, 255, 255)
            c.drawRoundRect(r, 20f, 20f, stroke)
            fill.color = if (connectedControllerName != null) Color.argb((240 * tilesAlpha).toInt(), 58, 218, 128) else Color.argb((140 * tilesAlpha).toInt(), 180, 190, 205)
            c.drawCircle(r.left + 22f, badgeY, 6f, fill)
            text.color = Color.argb((235 * tilesAlpha).toInt(), 245, 248, 255)
            c.drawText(ctrlStatus, pillCx + 8f, badgeY + 6f, text)
            text.textAlign = Paint.Align.LEFT

            PlayStationPrompts.drawCenteredBar(
                c,
                listOf(
                    PlayStationPrompts.Item(PlayStationPrompts.Button.CROSS, when (headerFocus) { 1 -> "CONTROLS"; 2 -> "PROFILES"; else -> "SELECT" }),
                    PlayStationPrompts.Item(PlayStationPrompts.Button.SQUARE, "CUSTOMISE"),
                    PlayStationPrompts.Item(PlayStationPrompts.Button.R1, "PROFILES"),
                    PlayStationPrompts.Item(PlayStationPrompts.Button.CIRCLE, "CLOSE"),
                ),
                PW / 2f,
                GRID_TOP + 754f,
                textSize = 17f,
                alpha = tilesAlpha * 0.92f,
                gap = 20f,
            )
            c.restore()
        }
        c.restore()
    }

    /** In-built Control Centre Customisation panel (press Square inside Control Centre to add/swap quick modules). */
    private fun drawCustomiseTab(c: Canvas, mix: Float) {
        text.textAlign = Paint.Align.LEFT; text.typeface = semi; text.textSize = 26f
        text.color = Color.argb((240 * mix).toInt(), 255, 255, 255)
        c.drawText("Customise Quick Controls", GRID_X + 12f, GRID_TOP + 22f, text)
        text.typeface = reg; text.textSize = 17f
        text.color = Color.argb((175 * mix).toInt(), 215, 226, 240)
        c.drawText("Toggle modules for the bottom 3 circular quick-action slots.", GRID_X + 12f, GRID_TOP + 50f, text)

        val cardW = 342f
        val cardH = 92f
        val gapX = 24f
        val gapY = 14f
        val startX = GRID_X + 8f
        val startY = GRID_TOP + 76f

        for (i in customModules.indices) {
            val mod = customModules[i]
            val col = i % 2
            val row = i / 2
            val x = startX + col * (cardW + gapX)
            val y = startY + row * (cardH + gapY)
            val focused = i == customiseSel
            val slotIdx = customSlots.indexOf(mod.id)
            val active = slotIdx >= 0

            r.set(x, y, x + cardW, y + cardH)
            fill.color = if (focused) Color.argb((245 * mix).toInt(), 255, 255, 255)
            else Color.argb(((if (active) 76 else 42) * mix).toInt(), 255, 255, 255)
            c.drawRoundRect(r, 34f, 34f, fill)
            stroke.strokeWidth = if (focused) 2.5f else 1.4f
            stroke.color = if (focused) Color.WHITE else if (active) Color.argb((200 * mix).toInt(), 48, 209, 88) else Color.argb((64 * mix).toInt(), 255, 255, 255)
            c.drawRoundRect(r, 34f, 34f, stroke)

            val ink = if (focused) 0xFF141822.toInt() else Color.WHITE
            drawIcon(c, mod.icon, x + 46f, y + cardH / 2f, 20f, mix, ink)
            text.textAlign = Paint.Align.LEFT; text.typeface = semi; text.textSize = 21f; text.color = ink
            c.drawText(mod.label, x + 84f, y + 48f, text)
            text.typeface = reg; text.textSize = 15f
            text.color = if (active) (if (focused) 0xFF138A36.toInt() else 0xFF34D364.toInt())
            else if (focused) 0xFF536071.toInt() else Color.argb((170 * mix).toInt(), 210, 222, 238)
            c.drawText(if (active) "✓ ACTIVE · SLOT ${slotIdx + 1}" else "+ ADD TO DOCK", x + 84f, y + 74f, text)
        }

        PlayStationPrompts.drawCenteredBar(
            c,
            listOf(
                PlayStationPrompts.Item(PlayStationPrompts.Button.CROSS, "TOGGLE MODULE"),
                PlayStationPrompts.Item(PlayStationPrompts.Button.CIRCLE, "DONE"),
            ),
            PW / 2f,
            GRID_TOP + 754f,
            textSize = 18f,
            alpha = mix * 0.92f,
            gap = 28f,
        )
    }

    /** 1:1 Apple tvOS 27 inline 2-column circular Profile Grid inside Control Centre (matches user reference photo). */
    private fun drawProfileTab(c: Canvas, mix: Float) {
        val profiles = home.host.profileNames()
        val activeName = home.host.activeProfileName()
        val col1X = GRID_X + 185f
        val col2X = PW - GRID_X - 185f
        val startY = GRID_TOP + 96f
        val rowStep = 238f
        val avatarColors = intArrayOf(0xFF2B7FFF.toInt(), 0xFF22B89A.toInt(), 0xFF9366FF.toInt(), 0xFFF26D5B.toInt())
        val total = profiles.size + 1

        for (i in 0 until total) {
            val isAdd = i == profiles.size
            val focused = i == profileSel
            val name = if (isAdd) "Add Profile" else profiles[i]
            val isActive = !isAdd && name == activeName
            val cx = if (i % 2 == 0) col1X else col2X
            val cy = startY + (i / 2) * rowStep
            val rad = if (focused) 84f else 74f

            c.save()
            val profBmp = if (isAdd) null else home.host.profileAvatarBitmap(name)
            if (isAdd) {
                fill.color = Color.argb((148 * mix).toInt(), 36, 40, 54)
                c.drawCircle(cx, cy, rad, fill)
            } else if (profBmp != null) {
                drawAvatarCircle(c, profBmp, cx, cy, rad, mix)
            } else {
                val col = avatarColors[i % avatarColors.size]
                fill.color = Color.argb((240 * mix).toInt(), Color.red(col), Color.green(col), Color.blue(col))
                c.drawCircle(cx, cy, rad, fill)
            }

            if (isAdd) {
                stroke.strokeWidth = 1.8f; stroke.color = Color.argb((140 * mix).toInt(), 255, 255, 255)
                c.drawCircle(cx, cy, rad, stroke)
            }
            if (focused) {
                stroke.strokeWidth = 4.2f; stroke.color = Color.argb((250 * mix).toInt(), 255, 255, 255)
                c.drawCircle(cx, cy, rad + 7f, stroke)
            }

            text.textAlign = Paint.Align.CENTER
            if (isAdd) {
                setText(semi, 58f, 255f * mix, Color.WHITE)
                c.drawText("+", cx, cy + 19f, text)
            } else if (profBmp == null) {
                setText(semi, 42f, 255f * mix, Color.WHITE)
                c.drawText(NativeHomeConfig.initials(name), cx, cy + 15f, text)
            }

            if (isActive) {
                val bx = cx + rad * 0.72f
                val by = cy - rad * 0.72f
                fill.color = Color.argb((250 * mix).toInt(), 46, 209, 102)
                c.drawCircle(bx, by, 20f, fill)
                stroke.strokeWidth = 2.4f; stroke.color = Color.WHITE
                c.drawCircle(bx, by, 20f, stroke)
                setText(semi, 22f, 255f * mix, Color.WHITE)
                c.drawText("✓", bx, by + 8f, text)
            }

            setText(semi, 24f, (if (focused) 255f else 215f) * mix, Color.WHITE)
            c.drawText(name, cx, cy + rad + 36f, text)
            c.restore()
        }
        text.textAlign = Paint.Align.LEFT

        PlayStationPrompts.drawCenteredBar(
            c,
            listOf(
                PlayStationPrompts.Item(PlayStationPrompts.Button.CROSS, "SWITCH"),
                PlayStationPrompts.Item(PlayStationPrompts.Button.SQUARE, "RENAME"),
                PlayStationPrompts.Item(PlayStationPrompts.Button.TRIANGLE, "PHOTO"),
                PlayStationPrompts.Item(PlayStationPrompts.Button.L1, "CONTROLS"),
            ),
            PW / 2f,
            GRID_TOP + 754f,
            textSize = 17f,
            alpha = mix * 0.92f,
            gap = 22f,
        )
    }

    private fun base(y: Float, lineH: Float, size: Float): Float = y + lineH / 2f + size * .35f

    private fun drawTile(c: Canvas, i: Int, x: Float, y: Float, w: Float, h: Float, f: Float, mix: Float) {
        val t = tiles[i]
        val a = if (t.dim) mix * DIM else mix
        val cls = CLASS[i]
        val s = 1f + .024f * f
        c.save()
        c.scale(s, s, x + w / 2f, y + h / 2f)

        val tx = if (cls == MINI) x + (w - minOf(w, h)) / 2f else x
        val tw = if (cls == MINI) minOf(w, h) else w
        val radius = when (cls) { BIG -> 56f; WIDE -> h / 2f; else -> tw / 2f }
        r.set(tx, y, tx + tw, y + h)
        // The shape and refraction come from a LiquidGlassView behind this sharp content pass.
        if (cls == MINI && f > .01f) {
            fill.color = Color.argb((235 * a * f).toInt(), 255, 255, 255)
            c.drawRoundRect(r, radius, radius, fill)
        }
        if (f > .01f) {
            stroke.strokeWidth = 2.2f
            stroke.color = Color.argb((205 * a * f).toInt(), 255, 255, 255)
            c.drawRoundRect(r, radius, radius, stroke)
        }

        val ink = if (cls == MINI && f > 0.5f) 0xFF171B24.toInt() else Color.WHITE
        when (cls) {
            BIG -> {
                val iconY = y + h * .40f
                drawIcon(c, t.icon, x + w / 2f, iconY, 54f, a, ink)
                text.textAlign = Paint.Align.CENTER
                setText(semi, 28f, (240 + 15 * f) * a, ink)
                c.drawText(CcLogic.TITLES[i], x + w / 2f, y + h * .77f, text)
            }
            MINI -> {
                drawIcon(c, t.icon, tx + tw / 2f, y + h / 2f, 26f, a, ink)
                if (i == CcLogic.T_CTRL && connectedControllerName != null) {
                    fill.color = Color.argb((245 * a).toInt(), 58, 218, 128)
                    c.drawCircle(tx + tw - 22f, y + 22f, 7f, fill)
                }
            }
            else -> {
                val chipR = 32f
                val ccx = x + 22f + chipR
                val ccy = y + h / 2f
                fill.color = if (i == CcLogic.T_WIFI && t.on) Color.argb((230 * a).toInt(), 30, 167, 253)
                else Color.argb(((if (t.on) 78 else 42) * a).toInt(), 255, 255, 255)
                c.drawCircle(ccx, ccy, chipR, fill)
                drawIcon(c, t.icon, ccx, ccy, 19f, a, Color.WHITE)

                val txX = ccx + chipR + 18f
                val txW = x + w - 24f - txX
                text.textAlign = Paint.Align.LEFT
                val hasBar = i == CcLogic.T_VOL && volPct >= 0
                val hasSub = subLines[i].isNotEmpty() && subLines[i][0].isNotEmpty()
                val topY = if (hasSub || hasBar) y + h * .43f else y + h * .55f
                setText(semi, 24f, (245 + 10 * f) * a, Color.WHITE)
                val tileTitle = if (i == CcLogic.T_WIFI && t.icon == CcIcon.ETHERNET) "Ethernet" else CcLogic.TITLES[i]
                c.drawText(tileTitle, txX, topY, text)
                if (t.value.isNotEmpty() && i == CcLogic.T_VOL) {
                    text.textAlign = Paint.Align.RIGHT
                    setText(semi, 20f, 209 * a, Color.WHITE)
                    c.drawText(t.value, x + w - 24f, topY, text)
                    text.textAlign = Paint.Align.LEFT
                }
                if (hasBar) {
                    val by = topY + 14f
                    fill.color = Color.argb((58 * a).toInt(), 255, 255, 255)
                    c.drawRoundRect(txX, by, txX + txW, by + 8f, 4f, 4f, fill)
                    val pct = if (volMuted || volPct < 0) 0 else volPct
                    if (pct > 0) {
                        fill.color = Color.argb((226 * a).toInt(), 255, 255, 255)
                        c.drawRoundRect(txX, by, txX + txW * pct / 100f, by + 8f, 4f, 4f, fill)
                    }
                } else if (hasSub) {
                    setText(reg, 19f, (176 + 32 * f) * a, Color.WHITE)
                    c.drawText(subLines[i][0], txX, topY + 28f, text)
                }
            }
        }
        c.restore()
    }

    private fun drawAvatarCircle(c: Canvas, bmp: Bitmap, cx: Float, cy: Float, rad: Float, mix: Float) {
        val sh = android.graphics.BitmapShader(bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        val d = rad * 2f
        val sc = maxOf(d / bmp.width, d / bmp.height)
        val mx = Matrix().apply {
            setScale(sc, sc)
            postTranslate(cx - bmp.width * sc / 2f, cy - bmp.height * sc / 2f)
        }
        sh.setLocalMatrix(mx)
        fill.shader = sh
        fill.alpha = (255 * mix).toInt().coerceIn(0, 255)
        c.drawCircle(cx, cy, rad, fill)
        fill.shader = null
        fill.alpha = 255
    }

    private fun setText(tf: Typeface, size: Float, alpha: Float, color: Int = Color.WHITE) {
        text.typeface = tf; text.textSize = size; text.color = color; text.alpha = alpha.toInt().coerceIn(0, 255)
    }

    private fun drawIcon(c: Canvas, icon: Int, cx: Float, cy: Float, s: Float, a: Float, ink: Int = Color.WHITE) {
        when (icon) {
            CcIcon.POWER -> NativeIcons.power(c, cx, cy, s, ink, a)
            CcIcon.WIFI -> NativeIcons.wifi(c, cx, cy, s, ink, a, true)
            CcIcon.WIFI_OFF -> NativeIcons.wifi(c, cx, cy, s, ink, a, false)
            CcIcon.ETHERNET -> NativeIcons.ethernet(c, cx, cy, s, ink, a)
            CcIcon.BLUETOOTH -> NativeIcons.bluetooth(c, cx, cy, s, ink, a, true)
            CcIcon.BLUETOOTH_OFF -> NativeIcons.bluetooth(c, cx, cy, s, ink, a, false)
            CcIcon.VOLUME -> NativeIcons.speaker(c, cx, cy, s, ink, a, false)
            CcIcon.VOLUME_MUTED -> NativeIcons.speaker(c, cx, cy, s, ink, a, true)
            CcIcon.SLEEP -> NativeIcons.timer(c, cx, cy, s, ink, a)
            CcIcon.CONTROLLER -> NativeIcons.gamepad(c, cx, cy, s, ink, a)
            CcIcon.ACCESSIBILITY -> NativeIcons.accessibility(c, cx, cy, s, ink, a)
            CcIcon.PROFILES -> NativeIcons.personCircle(c, cx, cy, s, ink, a)
            CcIcon.SETTINGS -> NativeIcons.gear(c, cx, cy, s, ink, a)
            CcIcon.SEARCH -> NativeIcons.search(c, cx, cy, s, ink, a)
            CcIcon.THEME -> if (home.dark) NativeIcons.moon(c, cx, cy, s, ink, a) else NativeIcons.sun(c, cx, cy, s, ink, a)
            else -> NativeIcons.device(c, cx, cy, s, ink, a)
        }
    }
}
