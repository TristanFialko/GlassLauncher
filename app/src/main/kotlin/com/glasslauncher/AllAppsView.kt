package com.glasslauncher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.InputDevice
import android.text.TextPaint
import android.text.TextUtils
import com.example.liquidglass.GlassMaterial
import com.example.liquidglass.LiquidGlassView

/** Full-screen, five-column app drawer. Package enumeration and icon decoding happen before [setApps]. */
class AllAppsView(
    context: Context,
    private val onLaunch: (App) -> Unit,
    private val onClose: () -> Unit,
    private val onTogglePin: (App) -> Boolean = { false },
    private val onSoundNav: () -> Unit = {},
    private val onSoundClick: () -> Unit = {},
    private val onSoundBack: () -> Unit = {},
) : LiquidGlassView(context) {
    data class App(
        val packageName: String,
        val label: String,
        val icon: Bitmap?,
        val accent: Int = 0xFF547096.toInt(),
        val banner: Bitmap? = null,
        val category: String = "Utilities",
        val firstInstallTime: Long = 0L,
    )

    companion object {
        const val COLUMNS = 5
        const val DESIGN_W = 1920f
        const val DESIGN_H = 1080f
        const val LEFT = 104f
        const val TOP = 216f
        const val CARD_W = 320f
        const val CARD_H = 180f
        const val GAP_X = 28f
        const val GAP_Y = 18f
        const val ROW_STRIDE = CARD_H + GAP_Y
        const val CATEGORY_TOP = 172f
        const val CATEGORY_BOTTOM = 212f
        private const val CATEGORY_HIT_BASE = -1000
        const val VISIBLE_ROWS = 4
        const val DEADZONE = 0.26f
        const val NAV_THROTTLE_MS = 175L
        val CATEGORIES = arrayOf("All", "Streaming", "Music & Audio", "Games", "Utilities", "Recently Added", "A–Z")

        fun classifyCategory(label: String, packageName: String, deviceCategory: Int = -1): String {
            val value = (label + " " + packageName).lowercase(java.util.Locale.ROOT)
                .replace(Regex("[^a-z0-9]+"), " ").trim().replace(Regex("\\s+"), " ")
            fun hasAny(vararg terms: String) = terms.any { " $value ".contains(" $it ") }
            if (deviceCategory == android.content.pm.ApplicationInfo.CATEGORY_GAME ||
                hasAny("game", "games", "arcade", "emulator", "retroarch", "moonlight", "geforce now", "steam link")) return "Games"
            if (hasAny("netflix", "youtube", "prime video", "disney", "plex", "stremio", "kodi", "hulu", "max", "paramount", "peacock", "tubi", "crunchyroll", "google tv", "apple tv")) return "Streaming"
            if (hasAny("spotify", "music", "audio", "tidal", "deezer", "pandora", "podcast", "radio")) return "Music & Audio"
            return "Utilities"
        }
    }

    private data class Item(val app: App, val title: String)

    private val items = ArrayList<Item>()
    private var allApps = emptyList<App>()
    private var countLabel = "0 apps"
    private var headerTitle = "All apps"
    private var pageLabels = emptyArray<String>()
    private val categoryRects = Array(CATEGORIES.size) { RectF() }
    private var categoryIndex = 0
    private var categoryMode = false
    private val pinnedIds = HashSet<String>()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f }
    private val title = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = NativeTypography.semibold
        textSize = 27f
    }
    private val header = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = NativeTypography.semibold
        textSize = 44f
    }
    private val meta = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = NativeTypography.regular
        textSize = 21f
    }
    init {
        NativeTypography.addListener {
            title.typeface = NativeTypography.semibold
            header.typeface = NativeTypography.semibold
            meta.typeface = NativeTypography.regular
            postInvalidate()
        }
    }
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val card = RectF()
    private val cardClip = android.graphics.Path()
    private val icon = RectF()
    private var selected = 0
    private var firstRow = 0
    private var dark = true
    private var lastStickAt = 0L
    private var lastWheelAt = 0L
    private var downIndex = -1
    private var pointerX = -1f
    private var pointerY = -1f
    private var openAmt = 0f
    private var openAnim: android.animation.ValueAnimator? = null

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        setBackgroundColor(Color.TRANSPARENT)
        material = GlassMaterial.CLEAR
        glassTint = Color.argb(96, 10, 14, 24)
        blurAmount = .14f; saturation = 122f; displacementScale = 16f
        bevelWidth = 20f; refractionHeight = 36f
        enableCompatibleRefraction()
        enableDynamicBackground = false
        downsampleScale = recommendedGlassDownsample()
        globalDownsampleFactor = .25f
        enablePressEffect = false; enableSensorHighlight = false
    }

    private var backdropProvider: (() -> View)? = null
    private var movingBackdropProvider: (() -> Boolean)? = null
    private var boundBackdrop: View? = null
    private val backdropThrottler = GlassBackdropThrottler(this, moving = {
        movingBackdropProvider?.invoke() ?: (boundBackdrop is android.view.TextureView)
    })

    fun bindBackdrop(root: View) { backdropProvider = null; movingBackdropProvider = null; bindBackdropSource(root) }
    fun bindBackdrop(provider: () -> View, moving: () -> Boolean) {
        backdropProvider = provider; movingBackdropProvider = moving; updateBackdropSource()
    }
    private fun bindBackdropSource(source: View) {
        if (boundBackdrop === source) return
        boundBackdrop = source; backdropSource = source
        invalidate()
    }
    private fun updateBackdropSource() {
        backdropProvider?.invoke()?.let(::bindBackdropSource)
        val moving = movingBackdropProvider?.invoke() ?: (boundBackdrop is android.view.TextureView)
        backdropThrottler.setActive(moving && isOpen())
    }

    fun setPinnedIds(ids: Collection<String>) { pinnedIds.clear(); pinnedIds.addAll(ids); invalidate() }

    fun setApps(apps: List<App>, title: String = "All apps") {
        val sameHeader = (title == headerTitle && items.isNotEmpty())
        val prevPkg = if (sameHeader) items.getOrNull(selected)?.app?.packageName else null
        headerTitle = title
        allApps = apps
        if (!sameHeader) {
            categoryIndex = 0
            categoryMode = false
        }
        rebuildItems(preservePkg = prevPkg)
        invalidate()
    }

    private fun rebuildItems(preservePkg: String? = null) {
        val category = CATEGORIES[categoryIndex]
        val filtered = when (category) {
            "All", "A–Z", "Recently Added" -> allApps
            else -> allApps.filter { it.category == category }
        }
        val sorted = if (category == "Recently Added") {
            filtered.sortedWith(Comparator { a, b ->
                val newestFirst = b.firstInstallTime.compareTo(a.firstInstallTime)
                if (newestFirst != 0) newestFirst else String.CASE_INSENSITIVE_ORDER.compare(a.label, b.label)
            })
        } else filtered.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.label })
        items.clear()
        for (app in sorted) {
            val label = TextUtils.ellipsize(app.label, this.title, CARD_W - 148f, TextUtils.TruncateAt.END).toString()
            items.add(Item(app, label))
        }
        val pageCount = (items.size + COLUMNS - 1) / COLUMNS
        countLabel = "$pageCount rows · ${items.size} apps"
        pageLabels = Array(pageCount) { page -> "${page + 1} / $pageCount" }
        if (preservePkg != null) {
            val idx = items.indexOfFirst { it.app.packageName == preservePkg }
            selected = if (idx >= 0) idx else selected.coerceIn(0, maxOf(0, items.lastIndex))
        } else {
            selected = 0
            firstRow = 0
        }
        ensureVisible()
    }

    fun show(isDark: Boolean) {
        dark = isDark
        visibility = VISIBLE
        selected = selected.coerceIn(0, maxOf(0, items.lastIndex))
        ensureVisible()
        requestFocus()
        openAnim?.cancel()
        openAnim = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = GlassMotion.dur(260L)
            interpolator = NativeHomeView.EASE
            addUpdateListener {
                openAmt = it.animatedValue as Float
                alpha = openAmt
                val s = 0.965f + 0.035f * openAmt
                scaleX = s; scaleY = s
                invalidate()
            }
            start()
        }
        backdropThrottler.start()
    }

    fun isOpen(): Boolean = visibility == VISIBLE

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (!isOpen()) return false
        if (event.repeatCount > 0 && (keyCode == KeyEvent.KEYCODE_BUTTON_Y || keyCode == KeyEvent.KEYCODE_MENU || keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER ||
                keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER || keyCode == KeyEvent.KEYCODE_BUTTON_A)) return true
        when (keyCode) {
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_BUTTON_B -> { onSoundBack(); onClose(); return true }
            KeyEvent.KEYCODE_BUTTON_Y, KeyEvent.KEYCODE_MENU -> { if (event.repeatCount == 0) { onSoundClick(); toggleSelectedPin() }; return true }
            KeyEvent.KEYCODE_DPAD_LEFT -> { onSoundNav(); if (categoryMode) selectCategory(categoryIndex - 1) else moveHorizontal(-1) }
            KeyEvent.KEYCODE_DPAD_RIGHT -> { onSoundNav(); if (categoryMode) selectCategory(categoryIndex + 1) else moveHorizontal(1) }
            KeyEvent.KEYCODE_DPAD_UP -> { onSoundNav(); if (!categoryMode && firstRow == 0 && selected / COLUMNS == 0) { categoryMode = true; invalidate() } else moveVertical(-1) }
            KeyEvent.KEYCODE_DPAD_DOWN -> { onSoundNav(); if (categoryMode) { categoryMode = false; invalidate() } else moveVertical(1) }
            KeyEvent.KEYCODE_PAGE_UP -> { onSoundNav(); movePage(-1) }
            KeyEvent.KEYCODE_PAGE_DOWN -> { onSoundNav(); movePage(1) }
            KeyEvent.KEYCODE_BUTTON_L1 -> { if (event.repeatCount == 0) { onSoundNav(); selectCategory(categoryIndex - 1) } }
            KeyEvent.KEYCODE_BUTTON_R1 -> { if (event.repeatCount == 0) { onSoundNav(); selectCategory(categoryIndex + 1) } }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER,
            KeyEvent.KEYCODE_BUTTON_A -> { onSoundClick(); if (categoryMode) { categoryMode = false; invalidate() } else launchSelected() }
            else -> return false
        }
        return true
    }

    private var heldStickDir = 0
    private val stickRepeat = object : Runnable {
        override fun run() {
            if (heldStickDir != 0 && isOpen()) {
                when (heldStickDir) {
                    KeyEvent.KEYCODE_DPAD_LEFT -> if (categoryMode) selectCategory(categoryIndex - 1) else moveHorizontal(-1)
                    KeyEvent.KEYCODE_DPAD_RIGHT -> if (categoryMode) selectCategory(categoryIndex + 1) else moveHorizontal(1)
                    KeyEvent.KEYCODE_DPAD_UP -> moveVertical(-1)
                    KeyEvent.KEYCODE_DPAD_DOWN -> moveVertical(1)
                }
                postDelayed(this, NAV_THROTTLE_MS)
            }
        }
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (!isOpen()) return false
        if (event.actionMasked == MotionEvent.ACTION_SCROLL) {
            val now = event.eventTime
            if (now - lastWheelAt >= 220L) {
                lastWheelAt = now
                if (categoryMode) selectCategory(categoryIndex + if (event.getAxisValue(MotionEvent.AXIS_VSCROLL) < 0f) 1 else -1)
                else moveVertical(if (event.getAxisValue(MotionEvent.AXIS_VSCROLL) < 0f) 1 else -1)
            }
            return true
        }
        if (event.actionMasked != MotionEvent.ACTION_MOVE ||
            (event.source and (InputDevice.SOURCE_GAMEPAD or InputDevice.SOURCE_JOYSTICK)) == 0) return super.onGenericMotionEvent(event)
        val x = event.getAxisValue(MotionEvent.AXIS_X)
        val y = event.getAxisValue(MotionEvent.AXIS_Y)
        val hx = event.getAxisValue(MotionEvent.AXIS_HAT_X)
        val hy = event.getAxisValue(MotionEvent.AXIS_HAT_Y)
        val ax = if (kotlin.math.abs(hx) > kotlin.math.abs(x)) hx else x
        val ay = if (kotlin.math.abs(hy) > kotlin.math.abs(y)) hy else y
        val dir = when {
            kotlin.math.abs(ax) < DEADZONE && kotlin.math.abs(ay) < DEADZONE -> 0
            kotlin.math.abs(ax) >= kotlin.math.abs(ay) -> if (ax < 0f) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
            else -> if (ay < 0f) KeyEvent.KEYCODE_DPAD_UP else KeyEvent.KEYCODE_DPAD_DOWN
        }
        if (dir == 0) {
            heldStickDir = 0
            removeCallbacks(stickRepeat)
            return true
        }
        if (dir != heldStickDir) {
            heldStickDir = dir
            removeCallbacks(stickRepeat)
            when (dir) {
                KeyEvent.KEYCODE_DPAD_LEFT -> if (categoryMode) selectCategory(categoryIndex - 1) else moveHorizontal(-1)
                KeyEvent.KEYCODE_DPAD_RIGHT -> if (categoryMode) selectCategory(categoryIndex + 1) else moveHorizontal(1)
                KeyEvent.KEYCODE_DPAD_UP -> moveVertical(-1)
                KeyEvent.KEYCODE_DPAD_DOWN -> moveVertical(1)
            }
            postDelayed(stickRepeat, 230L)
        }
        return true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isOpen()) return false
        val scale = width / DESIGN_W
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downIndex = hit(event.x / scale, event.y / scale); return true }
            MotionEvent.ACTION_UP -> {
                val index = hit(event.x / scale, event.y / scale)
                if (index == downIndex && index <= CATEGORY_HIT_BASE && index > CATEGORY_HIT_BASE - CATEGORIES.size) {
                    selectCategory(CATEGORY_HIT_BASE - index)
                } else if (index >= 0 && index == downIndex) { selected = index; ensureVisible(); launchSelected() }
                downIndex = -1
                return true
            }
            MotionEvent.ACTION_CANCEL -> { downIndex = -1; return true }
        }
        return true
    }

    override fun onDraw(canvas: Canvas) {
        updateBackdropSource()
        val scale = width / DESIGN_W
        val p = openAmt.coerceIn(0f, 1f)
        val sc = 0.90f + 0.10f * p
        val backdropSave = canvas.save(); canvas.scale(scale, scale)
        canvas.drawColor(Color.argb((64 * p).toInt(), if (dark) 6 else 238, if (dark) 10 else 242, if (dark) 18 else 248))
        canvas.scale(sc, sc, DESIGN_W / 2f, DESIGN_H / 2f)
        card.set(64f, 44f, DESIGN_W - 64f, DESIGN_H - 44f)
        fill.color = if (dark) Color.argb((78 * p).toInt(), 14, 18, 28) else Color.argb((118 * p).toInt(), 240, 242, 246)
        canvas.drawRoundRect(card, 46f, 46f, fill)
        stroke.strokeWidth = 1.6f; stroke.color = if (dark) 0x52FFFFFF else 0x28000000
        canvas.drawRoundRect(card, 46f, 46f, stroke)
        canvas.restoreToCount(backdropSave)

        super.onDraw(canvas)

        canvas.save(); canvas.scale(scale, scale)
        canvas.scale(sc, sc, DESIGN_W / 2f, DESIGN_H / 2f)
        header.color = if (dark) Color.WHITE else 0xFF17202C.toInt()
        canvas.drawText(headerTitle, LEFT, 112f, header)
        meta.color = if (dark) 0xB8D4DCE8.toInt() else 0xFF4E5A69.toInt()
        canvas.drawText(countLabel, LEFT, 150f, meta)
        drawCategories(canvas)
        if (items.isEmpty()) {
            meta.color = if (dark) Color.WHITE else 0xFF182231.toInt()
            canvas.drawText("No launchable apps found", LEFT, TOP + 60f, meta)
            canvas.restore()
            return
        }
        val rows = minOf(VISIBLE_ROWS, (items.size + COLUMNS - 1) / COLUMNS)
        for (row in 0 until rows) {
            val dataRow = firstRow + row
            for (col in 0 until COLUMNS) {
                val index = dataRow * COLUMNS + col
                if (index >= items.size) break
                drawItem(canvas, index, col, row, index == selected)
            }
        }
        meta.textAlign = Paint.Align.RIGHT
        if (pageLabels.isNotEmpty()) canvas.drawText(pageLabels[firstRow], DESIGN_W - LEFT, 108f, meta)
        meta.textAlign = Paint.Align.LEFT
        val selectedApp = items.getOrNull(selected)?.app
        if (headerTitle == "All apps" && selectedApp != null) {
            meta.textAlign = Paint.Align.CENTER
            meta.color = if (dark) 0xB8D4DCE8.toInt() else 0xFF4E5A69.toInt()
            val pinAction = if (selectedApp.packageName in pinnedIds) "UNPIN" else "PIN TO HOME"
            PlayStationPrompts.drawCenteredBar(
                canvas,
                listOf(
                    PlayStationPrompts.Item(PlayStationPrompts.Button.CROSS, "OPEN"),
                    PlayStationPrompts.Item(PlayStationPrompts.Button.TRIANGLE, pinAction),
                    PlayStationPrompts.Item(PlayStationPrompts.Button.L1, "CATEGORIES"),
                    PlayStationPrompts.Item(PlayStationPrompts.Button.CIRCLE, "BACK"),
                ),
                DESIGN_W / 2f,
                DESIGN_H - 56f,
                textSize = 19f,
                alpha = 0.94f,
                gap = 34f,
            )
            meta.textAlign = Paint.Align.LEFT
        }
        canvas.restore()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val scale = w / DESIGN_W
        setPrimaryShape(RectF(64f * scale, 44f * scale, (DESIGN_W - 64f) * scale, (DESIGN_H - 44f) * scale), 46f * scale)
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (changedView === this && visibility != View.VISIBLE) backdropThrottler.stop()
    }

    private fun drawItem(canvas: Canvas, index: Int, col: Int, row: Int, focused: Boolean) {
        val x = LEFT + col * (CARD_W + GAP_X)
        val y = TOP + row * ROW_STRIDE
        val app = items[index].app
        canvas.save()
        if (focused) canvas.scale(1.04f, 1.04f, x + CARD_W / 2f, y + CARD_H / 2f)
        card.set(x, y, x + CARD_W, y + CARD_H)
        if (app.banner != null) {
            canvas.save()
            cardClip.reset()
            cardClip.addRoundRect(card, 26f, 26f, android.graphics.Path.Direction.CW)
            canvas.clipPath(cardClip)
            canvas.drawBitmap(app.banner, null, card, iconPaint)
            if (focused) {
                fill.color = 0x22FFFFFF
                canvas.drawRect(card, fill)
            }
            canvas.restore()
        } else {
            val baseBg = if (dark) 0xFF151923.toInt() else 0xFFFFFFFF.toInt()
            fill.color = baseBg
            canvas.drawRoundRect(card, 26f, 26f, fill)
            val ar = Color.red(app.accent); val ag = Color.green(app.accent); val ab = Color.blue(app.accent)
            fill.color = Color.argb(if (focused) (if (dark) 78 else 42) else (if (dark) 42 else 22), ar, ag, ab)
            canvas.drawRoundRect(card, 26f, 26f, fill)
            val iconLeft = x + 22f
            icon.set(iconLeft, y + 34f, iconLeft + 96f, y + 130f)
            if (app.icon != null) canvas.drawBitmap(app.icon, null, icon, iconPaint)
            else {
                fill.color = if (dark) 0xFF304255.toInt() else 0xFFE8EDF3.toInt()
                canvas.drawRoundRect(icon, 20f, 20f, fill)
                NativeIcons.grid(canvas, icon.centerX(), icon.centerY(), 20f, if (dark) Color.WHITE else 0xFF1D2B3B.toInt(), 1f)
            }
            title.color = if (dark) 0xFFF5F7FA.toInt() else 0xFF182231.toInt()
            canvas.drawText(items[index].title, x + 138f, y + 91f, title)
        }
        stroke.strokeWidth = if (focused) 3f else 1.5f
        stroke.color = when {
            focused -> if (dark) Color.WHITE else 0xFF1D2433.toInt()
            dark -> 0x33FFFFFF
            else -> 0x22000000
        }
        canvas.drawRoundRect(card, 26f, 26f, stroke)
        stroke.strokeWidth = 2f

        // Sleek compact "DOCK" pinned indicator pill in top-right corner when pinned to Home
        if (headerTitle == "All apps" && app.packageName in pinnedIds) {
            val badgeW = 92f
            val badgeH = 28f
            val bx = card.right - badgeW - 14f
            val by = card.top + 12f
            val br = RectF(bx, by, bx + badgeW, by + badgeH)
            fill.color = Color.argb(185, 16, 22, 34)
            canvas.drawRoundRect(br, 14f, 14f, fill)
            stroke.strokeWidth = 1.1f
            stroke.color = Color.argb(135, 255, 255, 255)
            canvas.drawRoundRect(br, 14f, 14f, stroke)
            fill.color = 0xFF34D364.toInt()
            canvas.drawCircle(bx + 15f, by + badgeH / 2f, 4.5f, fill)
            meta.textSize = NativeTypography.optical(14f).coerceIn(12f, 16f)
            meta.color = Color.WHITE
            canvas.drawText("DOCK", bx + 27f, by + 19f, meta)
            meta.textSize = 21f
        }
        canvas.restore()
    }

    private fun moveHorizontal(delta: Int) {
        if (items.isEmpty()) return
        val row = selected / COLUMNS
        val col = selected % COLUMNS
        val next = col + delta
        if (next in 0 until COLUMNS && row * COLUMNS + next < items.size) select(row * COLUMNS + next)
    }

    private fun moveVertical(delta: Int) {
        if (items.isEmpty()) return
        val next = (selected + delta * COLUMNS).coerceIn(0, items.lastIndex)
        if (next != selected) select(next)
    }

    private fun movePage(delta: Int) {
        if (items.isEmpty()) return
        select((selected + delta * COLUMNS * VISIBLE_ROWS).coerceIn(0, items.lastIndex))
    }

    private fun select(index: Int) {
        selected = index
        ensureVisible()
        invalidate()
    }

    private fun ensureVisible() {
        val row = selected / COLUMNS
        val maxFirst = maxOf(0, (items.size + COLUMNS - 1) / COLUMNS - VISIBLE_ROWS)
        if (row < firstRow) firstRow = row else if (row >= firstRow + VISIBLE_ROWS) firstRow = row - VISIBLE_ROWS + 1
        firstRow = firstRow.coerceIn(0, maxFirst)
    }

    private fun launchSelected() { items.getOrNull(selected)?.app?.let(onLaunch) }

    private fun toggleSelectedPin() {
        if (headerTitle != "All apps") return
        val app = items.getOrNull(selected)?.app ?: return
        if (onTogglePin(app)) pinnedIds.add(app.packageName) else pinnedIds.remove(app.packageName)
        invalidate()
    }

    private fun selectCategory(index: Int) {
        val next = index.coerceIn(0, CATEGORIES.lastIndex)
        if (next == categoryIndex) return
        categoryIndex = next
        categoryMode = true
        rebuildItems()
        invalidate()
    }

    private fun drawCategories(canvas: Canvas) {
        var x = LEFT
        title.textSize = 18f
        for (i in CATEGORIES.indices) {
            val label = CATEGORIES[i]
            val w = title.measureText(label) + 30f
            categoryRects[i].set(x, CATEGORY_TOP, x + w, CATEGORY_BOTTOM)
            val focused = categoryMode && i == categoryIndex
            fill.color = when {
                focused -> if (dark) Color.WHITE else 0xFF28364A.toInt()
                i == categoryIndex -> if (dark) 0x665C718D else 0x2234475E
                else -> if (dark) 0x331E2A3C else 0x11000000
            }
            canvas.drawRoundRect(categoryRects[i], 19f, 19f, fill)
            stroke.strokeWidth = 1.2f
            stroke.color = if (focused) (if (dark) 0xBFFFFFFF.toInt() else 0x9B28364A.toInt()) else if (dark) 0x24FFFFFF else 0x18000000
            canvas.drawRoundRect(categoryRects[i], 19f, 19f, stroke)
            title.textAlign = Paint.Align.CENTER
            title.color = if (focused) (if (dark) 0xFF17202C.toInt() else Color.WHITE) else if (dark) 0xFFF1F4F8.toInt() else 0xFF263447.toInt()
            canvas.drawText(label, categoryRects[i].centerX(), CATEGORY_TOP + 25f, title)
            x += w + 12f
        }
        title.textAlign = Paint.Align.LEFT; title.textSize = 27f
        meta.textAlign = Paint.Align.RIGHT; meta.textSize = 17f
        meta.color = if (dark) 0x99D4DCE8.toInt() else 0xFF667181.toInt()
        canvas.drawText("L1 / R1 · Change category", DESIGN_W - LEFT, CATEGORY_TOP + 25f, meta)
        meta.textAlign = Paint.Align.LEFT; meta.textSize = 21f
    }

    private fun hit(x: Float, y: Float): Int {
        if (y >= CATEGORY_TOP && y <= CATEGORY_BOTTOM) {
            for (i in categoryRects.indices) if (categoryRects[i].contains(x, y)) return CATEGORY_HIT_BASE - i
            return -1
        }
        if (x < LEFT || y < TOP) return -1
        val col = ((x - LEFT) / (CARD_W + GAP_X)).toInt()
        val row = ((y - TOP) / ROW_STRIDE).toInt() + firstRow
        if (col !in 0 until COLUMNS || row * COLUMNS + col >= items.size) return -1
        return row * COLUMNS + col
    }
}
