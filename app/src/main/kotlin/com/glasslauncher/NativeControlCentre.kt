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
        private const val GRID_X = 38f      // border 1 + padding 32 + grid padding 5
        private const val GRID_TOP = 148f
        private const val PAD_X = 24f
        private const val CHIP = 66f
        private const val TXT_GAP = 18f
        private const val DIM = .58f
        private const val BIG = 0
        private const val WIDE = 1
        private const val MINI = 3
        private val CLASS = intArrayOf(BIG, WIDE, WIDE, WIDE, WIDE, MINI, MINI, MINI, MINI)
        private val SUB_LINES = intArrayOf(0, 1, 1, 1, 1, 0, 0, 0, 0)
    }

    var isOpen = false
    var sel = 0
    var selAmt = 1f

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
        CcTile("", "", false, CcIcon.PROFILES),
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
    private val semi: Typeface = NativeTypography.semibold
    private val reg: Typeface = NativeHomeView.REGULAR
    private val panelSheen = LinearGradient(0f, 0f, PW * .82f, 1016f * .57f, 0x21FFFFFF, 0x0EFFFFFF, Shader.TileMode.CLAMP)
    private val tileSheen = LinearGradient(0f, 0f, 300f, 210f, 0x25FFFFFF, 0x11FFFFFF, Shader.TileMode.CLAMP)
    private val focusSheen = LinearGradient(0f, 0f, 300f, 210f, 0x4AFFFFFF, 0x29FFFFFF, Shader.TileMode.CLAMP)
    private val lm = Matrix()
    private val r = RectF()
    private var aSel: ValueAnimator? = null
    private val setSel = NativeHomeView.Setter { selAmt = it }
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

    // ---------------- input ----------------
    fun open(focus: Int = CcLogic.T_THEME) {
        isOpen = true; sel = focus; selAmt = 1f
        home.host.controlCentreAction("open", 0)
    }

    fun onKey(code: Int, e: KeyEvent): Boolean {
        when (code) {
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_BUTTON_B -> { home.closeControlCentre(); return true }
            KeyEvent.KEYCODE_DPAD_UP -> return move(CcLogic.NAV[sel][CcLogic.UP])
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
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A -> {
                if (e.repeatCount > 0) return true      // holding OK must not toggle repeatedly
                home.host.playClick()
                if (sel == CcLogic.T_SRCH) home.closeControlCentre()
                home.host.controlCentreAction(CcLogic.IDS[sel], 0)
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
        aSel = home.anim(aSel, 0f, 1f, 115, NativeHomeView.EASE, setSel)
    }

    // ---------------- drawing ----------------
    fun draw(c: Canvas, mix: Float) {
        scrim.alpha = (255 * minOf(1f, mix * 1.2f)).toInt()
        c.drawRect(0f, 0f, NativeHomeView.W, NativeHomeView.H, scrim)
        val x = NativeHomeView.W - INSET - PW + (1f - mix) * (PW + INSET + 60)
        val y = INSET
        val h = GRID_TOP + CcLogic.rowY(3) + CcLogic.ROW_H[3] + 38f
        c.save()
        c.translate(x, y)
        r.set(0f, 0f, PW, h)
        home.drawBlurBackdrop(c, r, PR, x, y, mix)
        fill.shader = null; fill.color = Color.argb((96 * mix).toInt(), 20, 24, 34)
        c.drawRoundRect(r, PR, PR, fill)
        fill.shader = panelSheen; fill.alpha = (180 * mix).toInt()
        c.drawRoundRect(r, PR, PR, fill)
        fill.shader = null
        stroke.strokeWidth = 1.2f; stroke.color = Color.argb((64 * mix).toInt(), 255, 255, 255)
        c.drawRoundRect(r, PR, PR, stroke)

        // Top-right tvOS 27 header bar: Time, Home badge, active Control Centre pill, Profile initials
        val hy = 72f
        val profCx = PW - 64f
        fill.color = Color.argb((196 * mix).toInt(), 64, 80, 108)
        c.drawCircle(profCx, hy, 28f, fill)
        text.textAlign = Paint.Align.CENTER; text.typeface = semi; text.textSize = 20f; text.color = Color.WHITE; text.alpha = (255 * mix).toInt()
        c.drawText(NativeHomeConfig.initials(home.host.activeProfileName()), profCx, hy + 7f, text)

        val pillCx = profCx - 66f
        fill.color = Color.argb((240 * mix).toInt(), 255, 255, 255)
        c.drawCircle(pillCx, hy, 26f, fill)
        NativeIcons.sliders(c, pillCx, hy, 15f, 0xFF171B24.toInt(), mix)

        val homeCx = pillCx - 60f
        fill.color = Color.argb((54 * mix).toInt(), 255, 255, 255)
        c.drawCircle(homeCx, hy, 24f, fill)
        NativeIcons.home(c, homeCx, hy, 14f, Color.WHITE, mix)

        text.textAlign = Paint.Align.RIGHT; text.typeface = semi; text.color = Color.WHITE; text.alpha = (255 * mix).toInt()
        text.textSize = 40f
        c.drawText(home.ccTime, homeCx - 54f, hy + 13f, text)

        for (i in 0 until CcLogic.COUNT) {
            drawTile(c, i, GRID_X + CcLogic.tileX(i), GRID_TOP + CcLogic.tileY(i), CcLogic.tileW(i), CcLogic.tileH(i),
                if (isOpen && i == sel) selAmt else 0f, mix)
        }
        c.restore()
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
        lm.setTranslate(tx, y)
        tileSheen.setLocalMatrix(lm); focusSheen.setLocalMatrix(lm)

        if (cls == MINI && f > 0.05f) {
            fill.shader = null
            fill.color = Color.argb((242 * a * f).toInt(), 255, 255, 255)
            c.drawRoundRect(r, radius, radius, fill)
        } else {
            fill.shader = tileSheen; fill.alpha = (235 * a * (1f - f * .5f)).toInt()
            c.drawRoundRect(r, radius, radius, fill)
            if (f > 0f) {
                fill.shader = focusSheen; fill.alpha = (255 * a * f).toInt()
                c.drawRoundRect(r, radius, radius, fill)
            }
        }
        fill.shader = null
        stroke.strokeWidth = 1.4f
        stroke.color = Color.argb(((56 + 135 * f) * a).toInt(), 255, 255, 255)
        c.drawRoundRect(r, radius, radius, stroke)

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
                c.drawText(CcLogic.TITLES[i], txX, topY, text)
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
            CcIcon.VOLUME -> NativeIcons.airplay(c, cx, cy, s, ink, a)
            CcIcon.VOLUME_MUTED -> NativeIcons.speaker(c, cx, cy, s, ink, a, true)
            CcIcon.SLEEP -> NativeIcons.timer(c, cx, cy, s, ink, a)
            CcIcon.CONTROLLER -> NativeIcons.gamepad(c, cx, cy, s, ink, a)
            CcIcon.ACCESSIBILITY -> NativeIcons.accessibility(c, cx, cy, s, ink, a)
            CcIcon.PROFILES -> NativeIcons.personLock(c, cx, cy, s, ink, a)
            CcIcon.SETTINGS -> NativeIcons.gear(c, cx, cy, s, ink, a)
            CcIcon.SEARCH -> NativeIcons.search(c, cx, cy, s, ink, a)
            CcIcon.THEME -> NativeIcons.moon(c, cx, cy, s, ink, a)
            else -> NativeIcons.device(c, cx, cy, s, ink, a)
        }
    }
}
