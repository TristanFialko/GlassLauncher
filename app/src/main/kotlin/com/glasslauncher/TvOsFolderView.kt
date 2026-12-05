package com.glasslauncher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.view.KeyEvent
import android.view.View
import androidx.dynamicanimation.animation.FloatValueHolder
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce

/**
 * Apple tvOS 26/27 Liquid Glass Open Folder overlay:
 * - Soft depth-of-field dim over live Home wallpaper
 * - Centered folder title at top (△ to rename)
 * - Floating translucent Liquid Glass sheet (52px corners, specular sheen, refractive rim)
 * - 3-column grid of full 16:9 app tiles with focus lift, glossy rim & clean PlayStation prompts
 */
class TvOsFolderView(
    context: Context,
    private val home: NativeHomeView,
    private val onLaunch: (packageName: String, label: String) -> Unit,
    private val onRemoveFromFolder: (folderCard: NativeHomeConfig.Card, packageName: String) -> Unit,
    private val onRenameFolder: (folderCard: NativeHomeConfig.Card) -> Unit,
) : View(context) {
    companion object {
        private const val W = 1920f
        private const val H = 1080f
        private const val COLS = 3
        private const val VISIBLE_ROWS = 2
    }

    data class Member(
        val packageName: String,
        val label: String,
        val banner: Bitmap?,
        val icon: Bitmap?,
    )

    private var openAmt = 0f
    private val openHolder = FloatValueHolder(0f)
    private var openSpring: SpringAnimation? = null
    private var focusAmt = 1f
    private val focusHolder = FloatValueHolder(1f)
    private var focusSpring: SpringAnimation? = null
    private var dark = true
    private var originX = W / 2f
    private var originY = H * 0.78f
    private var folderCard: NativeHomeConfig.Card? = null
    private var folderTitle = "Folder"
    private var members: List<Member> = emptyList()
    private var sel = 0

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = NativeTypography.bold; textAlign = Paint.Align.CENTER }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = NativeTypography.semibold; textAlign = Paint.Align.CENTER }
    private val rect = RectF()
    private val cardRect = RectF()
    private val clipPath = Path()

    init {
        visibility = GONE
        isFocusable = true
        isFocusableInTouchMode = true
        NativeTypography.addListener {
            titlePaint.typeface = NativeTypography.bold
            labelPaint.typeface = NativeTypography.semibold
            postInvalidate()
        }
    }

    fun isOpen(): Boolean = visibility == VISIBLE

    fun show(card: NativeHomeConfig.Card, items: List<Member>, darkTheme: Boolean, fromX: Float = W / 2f, fromY: Float = H * 0.78f) {
        folderCard = card
        folderTitle = card.name.ifBlank { "Folder" }
        members = items
        dark = darkTheme
        originX = fromX
        originY = fromY
        sel = sel.coerceIn(0, (items.size - 1).coerceAtLeast(0))
        visibility = VISIBLE
        requestFocus()
        DualSenseController.tickOverlay(context)
        openSpring?.cancel()
        openHolder.value = openAmt
        openSpring = SpringAnimation(openHolder).apply {
            spring = SpringForce(1f)
                .setStiffness(260f)
                .setDampingRatio(0.84f)
            addUpdateListener { _, value, _ ->
                openAmt = value.coerceIn(0f, 1.04f)
                invalidate()
            }
            animateToFinalPosition(1f)
        }
        pulseFocus()
    }

    private fun pulseFocus() {
        focusSpring?.cancel()
        focusAmt = 0.25f
        focusHolder.value = focusAmt
        focusSpring = SpringAnimation(focusHolder).apply {
            spring = SpringForce(1f)
                .setStiffness(SpringForce.STIFFNESS_MEDIUM)
                .setDampingRatio(0.72f)
            addUpdateListener { _, value, _ ->
                focusAmt = value.coerceIn(0f, 1.08f)
                invalidate()
            }
            animateToFinalPosition(1f)
        }
    }

    fun updateTitle(newTitle: String) {
        folderTitle = newTitle
        invalidate()
    }

    fun hide() {
        if (visibility != VISIBLE) return
        openSpring?.cancel()
        openHolder.value = openAmt
        openSpring = SpringAnimation(openHolder).apply {
            spring = SpringForce(0f)
                .setStiffness(SpringForce.STIFFNESS_MEDIUM)
                .setDampingRatio(SpringForce.DAMPING_RATIO_NO_BOUNCY)
            addUpdateListener { _, value, _ ->
                openAmt = value.coerceAtLeast(0f)
                if (openAmt <= 0.015f) {
                    openAmt = 0f
                    visibility = GONE
                }
                invalidate()
            }
            animateToFinalPosition(0f)
        }
        home.requestFocus()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val code = if (keyCode == KeyEvent.KEYCODE_BUTTON_B || keyCode == KeyEvent.KEYCODE_ESCAPE) KeyEvent.KEYCODE_BACK else keyCode
        when (code) {
            KeyEvent.KEYCODE_BACK -> {
                home.host.playBack()
                hide()
                return true
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                if (sel % COLS > 0) { sel--; home.host.playNav(); pulseFocus(); invalidate() }
                return true
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if (sel % COLS < COLS - 1 && sel + 1 < members.size) { sel++; home.host.playNav(); pulseFocus(); invalidate() }
                return true
            }
            KeyEvent.KEYCODE_DPAD_UP -> {
                if (sel >= COLS) { sel -= COLS; home.host.playNav(); pulseFocus(); invalidate() }
                return true
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                if (sel + COLS < members.size) { sel += COLS; home.host.playNav(); pulseFocus(); invalidate() }
                return true
            }
            KeyEvent.KEYCODE_BUTTON_Y -> {
                if (event.repeatCount == 0) {
                    val card = folderCard ?: return true
                    home.host.playClick()
                    onRenameFolder(card)
                }
                return true
            }
            KeyEvent.KEYCODE_BUTTON_X, KeyEvent.KEYCODE_MENU -> {
                if (event.repeatCount == 0 && sel in members.indices) {
                    val card = folderCard ?: return true
                    val m = members[sel]
                    home.host.playClick()
                    onRemoveFromFolder(card, m.packageName)
                }
                return true
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A -> {
                if (event.repeatCount == 0 && sel in members.indices) {
                    val m = members[sel]
                    home.host.playClick()
                    DualSenseController.tickConfirm(context)
                    hide()
                    onLaunch(m.packageName, m.label)
                }
                return true
            }
            else -> return true
        }
    }

    override fun onDraw(canvas: Canvas) {
        val p = openAmt.coerceIn(0f, 1f)
        if (p <= 0.01f) return
        val scale = width / W
        canvas.save()
        canvas.scale(scale, scale)

        val glassDark = GlassMotion.effectiveGlassDark(dark)

        // Full-screen depth-of-field dim
        fill.shader = null
        fill.color = if (glassDark) Color.argb((168 * p).toInt(), 8, 12, 22) else Color.argb((148 * p).toInt(), 210, 220, 236)
        canvas.drawRect(0f, 0f, W, H, fill)

        // Fluid Apple tvOS origin-morph directly out of (and back into) the folder's exact dock tile!
        val t = openAmt
        val sc = 0.24f + 0.76f * t
        val dx = (originX - W / 2f) * (1f - t)
        val dy = (originY - (224f + 318f)) * (1f - t)
        canvas.translate(dx, dy)
        canvas.scale(sc, sc, W / 2f, 224f + 318f)

        // Centered tvOS Folder Title above the Liquid Glass sheet
        val ink = if (glassDark) Color.WHITE else 0xFF141B26.toInt()
        titlePaint.typeface = NativeTypography.bold
        titlePaint.textSize = NativeTypography.sp(52f).coerceIn(42f, 64f)
        titlePaint.color = Color.argb((255 * p).toInt(), Color.red(ink), Color.green(ink), Color.blue(ink))
        titlePaint.setShadowLayer(8f, 0f, 3f, 0x66000000)
        canvas.drawText(folderTitle, W / 2f, 174f, titlePaint)
        titlePaint.clearShadowLayer()

        // Floating Apple tvOS 27 Liquid Glass folder sheet
        val boxW = 1220f
        val boxH = 636f
        val bx = (W - boxW) / 2f
        val by = 224f
        rect.set(bx, by, bx + boxW, by + boxH)

        // Soft ambient drop shadow
        fill.color = Color.argb((90 * p).toInt(), 0, 0, 0)
        canvas.drawRoundRect(RectF(bx + 4f, by + 18f, bx + boxW - 4f, by + boxH + 22f), 56f, 56f, fill)

        // Translucent frosted Liquid Glass body
        fill.shader = LinearGradient(
            bx, by, bx + boxW * 0.5f, by + boxH,
            if (glassDark) Color.argb((178 * p).toInt(), 42, 52, 70) else Color.argb((210 * p).toInt(), 246, 250, 255),
            if (glassDark) Color.argb((198 * p).toInt(), 20, 26, 38) else Color.argb((218 * p).toInt(), 224, 232, 245),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRoundRect(rect, 52f, 52f, fill)
        fill.shader = null

        // Specular top-edge glass sheen
        fill.shader = LinearGradient(
            bx, by, bx, by + 180f,
            Color.argb((54 * p).toInt(), 255, 255, 255),
            Color.TRANSPARENT,
            Shader.TileMode.CLAMP,
        )
        canvas.drawRoundRect(rect, 52f, 52f, fill)
        fill.shader = null

        // Crisp refractive outer rim
        stroke.strokeWidth = 2.2f
        stroke.color = if (glassDark) Color.argb((148 * p).toInt(), 255, 255, 255) else Color.argb((190 * p).toInt(), 255, 255, 255)
        canvas.drawRoundRect(rect, 52f, 52f, stroke)

        if (members.isEmpty()) {
            labelPaint.color = Color.argb((190 * p).toInt(), Color.red(ink), Color.green(ink), Color.blue(ink))
            labelPaint.textSize = NativeTypography.sp(26f)
            canvas.drawText("Empty Folder", W / 2f, by + boxH / 2f + 10f, labelPaint)
        } else {
            val cardW = 336f
            val cardH = 189f
            val gapX = 48f
            val gapY = 78f
            val gridW = COLS * cardW + (COLS - 1) * gapX
            val startX = bx + (boxW - gridW) / 2f
            val startY = by + 74f

            val selRow = sel / COLS
            val totalRows = (members.size + COLS - 1) / COLS
            val maxScroll = (totalRows - VISIBLE_ROWS).coerceAtLeast(0)
            val scrollRow = (selRow - (VISIBLE_ROWS - 1)).coerceIn(0, maxScroll)
            val firstIdx = scrollRow * COLS
            val lastIdx = minOf(members.size, firstIdx + COLS * VISIBLE_ROWS)

            for (i in firstIdx until lastIdx) {
                val m = members[i]
                val local = i - firstIdx
                val col = local % COLS
                val row = local / COLS
                val cx = startX + col * (cardW + gapX)
                val cy = startY + row * (cardH + gapY)
                val focused = i == sel

                canvas.save()
                if (focused) canvas.scale(1f + 0.075f * focusAmt, 1f + 0.075f * focusAmt, cx + cardW / 2f, cy + cardH / 2f)
                cardRect.set(cx, cy, cx + cardW, cy + cardH)
                clipPath.reset()
                clipPath.addRoundRect(cardRect, 26f, 26f, Path.Direction.CW)

                // Soft tile shadow when focused
                if (focused) {
                    fill.color = Color.argb((115 * p).toInt(), 0, 0, 0)
                    canvas.drawRoundRect(RectF(cx + 4f, cy + 12f, cx + cardW - 4f, cy + cardH + 16f), 26f, 26f, fill)
                }

                canvas.save()
                canvas.clipPath(clipPath)
                val art = m.banner
                if (art != null && !art.isRecycled) {
                    canvas.drawBitmap(art, null, cardRect, bmpPaint)
                } else {
                    fill.color = if (glassDark) 0xFF1B2230.toInt() else 0xFFE8EEF7.toInt()
                    canvas.drawRect(cardRect, fill)
                    val ic = m.icon
                    if (ic != null && !ic.isRecycled) {
                        val s = cardH * 0.56f
                        canvas.drawBitmap(ic, null, RectF(cx + (cardW - s) / 2f, cy + (cardH - s) / 2f, cx + (cardW + s) / 2f, cy + (cardH + s) / 2f), bmpPaint)
                    }
                }
                canvas.restore()

                stroke.strokeWidth = if (focused) 3.4f else 1.4f
                stroke.color = if (focused) Color.WHITE else Color.argb((85 * p).toInt(), 255, 255, 255)
                canvas.drawRoundRect(cardRect, 26f, 26f, stroke)
                canvas.restore()

                // App label under tile
                labelPaint.typeface = NativeTypography.semibold
                labelPaint.textSize = NativeTypography.sp(21f).coerceIn(18f, 26f)
                labelPaint.color = if (focused) ink else Color.argb((185 * p).toInt(), Color.red(ink), Color.green(ink), Color.blue(ink))
                val clipped = if (m.label.length > 22) m.label.take(21) + "…" else m.label
                canvas.drawText(clipped, cx + cardW / 2f, cy + cardH + 34f, labelPaint)
            }
        }

        PlayStationPrompts.drawCenteredBar(
            canvas,
            listOf(
                PlayStationPrompts.Item(PlayStationPrompts.Button.CROSS, "OPEN"),
                PlayStationPrompts.Item(PlayStationPrompts.Button.SQUARE, "REMOVE"),
                PlayStationPrompts.Item(PlayStationPrompts.Button.TRIANGLE, "RENAME"),
                PlayStationPrompts.Item(PlayStationPrompts.Button.CIRCLE, "CLOSE"),
            ),
            W / 2f,
            964f,
            textSize = 19f,
            alpha = p * 0.92f,
            gap = 32f,
        )
        canvas.restore()
    }
}
