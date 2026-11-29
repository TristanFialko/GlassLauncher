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

/** Full-screen, five-column app drawer. Package enumeration and icon decoding happen before [setApps]. */
class AllAppsView(
    context: Context,
    private val onLaunch: (App) -> Unit,
    private val onClose: () -> Unit,
) : View(context) {
    data class App(val packageName: String, val label: String, val icon: Bitmap?)

    companion object {
        const val COLUMNS = 5
        const val DESIGN_W = 1920f
        const val DESIGN_H = 1080f
        const val LEFT = 104f
        const val TOP = 224f
        const val CARD_W = 320f
        const val CARD_H = 164f
        const val GAP_X = 28f
        const val GAP_Y = 24f
        const val ROW_STRIDE = CARD_H + GAP_Y
        const val VISIBLE_ROWS = 4
        const val DEADZONE = 0.26f
        const val NAV_THROTTLE_MS = 175L
    }

    private data class Item(val app: App, val title: String, val initials: String)

    private val items = ArrayList<Item>()
    private var countLabel = "0 apps"
    private var headerTitle = "All apps"
    private var pageLabels = emptyArray<String>()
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
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val card = RectF()
    private val icon = RectF()
    private var selected = 0
    private var firstRow = 0
    private var dark = true
    private var lastStickAt = 0L
    private var lastWheelAt = 0L
    private var downIndex = -1
    private var pointerX = -1f
    private var pointerY = -1f

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    fun setApps(apps: List<App>, title: String = "All apps") {
        headerTitle = title
        val sorted = apps.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.label })
        items.clear()
        for (app in sorted) {
            val label = TextUtils.ellipsize(app.label, this.title, CARD_W - 148f, TextUtils.TruncateAt.END).toString()
            items.add(Item(app, label, NativeHomeConfig.initials(app.label)))
        }
        val pageCount = (items.size + COLUMNS - 1) / COLUMNS
        countLabel = "$pageCount rows · ${items.size} apps"
        pageLabels = Array(pageCount) { page -> "${page + 1} / $pageCount" }
        selected = selected.coerceIn(0, maxOf(0, items.lastIndex))
        ensureVisible()
        invalidate()
    }

    fun show(isDark: Boolean) {
        dark = isDark
        visibility = VISIBLE
        selected = selected.coerceIn(0, maxOf(0, items.lastIndex))
        ensureVisible()
        requestFocus()
        invalidate()
    }

    fun isOpen(): Boolean = visibility == VISIBLE

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (!isOpen()) return false
        if (event.repeatCount > 0 && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER ||
                keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER || keyCode == KeyEvent.KEYCODE_BUTTON_A)) return true
        when (keyCode) {
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> { onClose(); return true }
            KeyEvent.KEYCODE_DPAD_LEFT -> moveHorizontal(-1)
            KeyEvent.KEYCODE_DPAD_RIGHT -> moveHorizontal(1)
            KeyEvent.KEYCODE_DPAD_UP -> moveVertical(-1)
            KeyEvent.KEYCODE_DPAD_DOWN -> moveVertical(1)
            KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_BUTTON_L1 -> movePage(-1)
            KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_BUTTON_R1 -> movePage(1)
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER,
            KeyEvent.KEYCODE_BUTTON_A -> launchSelected()
            else -> return false
        }
        return true
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (!isOpen()) return false
        if (event.actionMasked == MotionEvent.ACTION_SCROLL) {
            val now = event.eventTime
            if (now - lastWheelAt >= 220L) {
                lastWheelAt = now
                moveVertical(if (event.getAxisValue(MotionEvent.AXIS_VSCROLL) < 0f) 1 else -1)
            }
            return true
        }
        if (event.actionMasked != MotionEvent.ACTION_MOVE ||
            (event.source and (InputDevice.SOURCE_GAMEPAD or InputDevice.SOURCE_JOYSTICK)) == 0) return super.onGenericMotionEvent(event)
        val x = event.getAxisValue(MotionEvent.AXIS_X)
        val y = event.getAxisValue(MotionEvent.AXIS_Y)
        val rx = event.getAxisValue(MotionEvent.AXIS_Z)
        val ry = event.getAxisValue(MotionEvent.AXIS_RZ)
        if (maxOf(kotlin.math.abs(x), kotlin.math.abs(y), kotlin.math.abs(rx), kotlin.math.abs(ry)) < DEADZONE) {
            lastStickAt = 0L
            return true
        }
        val now = event.eventTime
        if (now - lastStickAt < NAV_THROTTLE_MS) return true
        lastStickAt = now
        if (kotlin.math.abs(x) >= maxOf(kotlin.math.abs(y), kotlin.math.abs(rx), kotlin.math.abs(ry)) && kotlin.math.abs(x) > DEADZONE) {
            moveHorizontal(if (x < 0f) -1 else 1)
        } else if (kotlin.math.abs(y) >= maxOf(kotlin.math.abs(rx), kotlin.math.abs(ry)) && kotlin.math.abs(y) > DEADZONE) {
            moveVertical(if (y < 0f) -1 else 1)
        } else if (kotlin.math.abs(ry) > DEADZONE || kotlin.math.abs(rx) > DEADZONE) {
            moveVertical(if (ry > DEADZONE) 1 else if (ry < -DEADZONE) -1 else if (rx > 0f) 1 else -1)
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
                if (index >= 0 && index == downIndex) { selected = index; ensureVisible(); launchSelected() }
                downIndex = -1
                return true
            }
            MotionEvent.ACTION_CANCEL -> { downIndex = -1; return true }
        }
        return true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val scale = width / DESIGN_W
        canvas.save(); canvas.scale(scale, scale)
        canvas.drawColor(if (dark) 0xE90C111B.toInt() else 0xEEF0F2F6.toInt())
        header.color = if (dark) Color.WHITE else 0xFF17202C.toInt()
        canvas.drawText(headerTitle, LEFT, 112f, header)
        meta.color = if (dark) 0xB8D4DCE8.toInt() else 0xFF4E5A69.toInt()
        canvas.drawText(countLabel, LEFT, 150f, meta)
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
        canvas.restore()
    }

    private fun drawItem(canvas: Canvas, index: Int, col: Int, row: Int, focused: Boolean) {
        val x = LEFT + col * (CARD_W + GAP_X)
        val y = TOP + row * ROW_STRIDE
        card.set(x, y, x + CARD_W, y + CARD_H)
        fill.color = when {
            dark && focused -> 0xFF26364A.toInt()
            dark -> 0xFF18212D.toInt()
            focused -> 0xFFFFFFFF.toInt()
            else -> 0xFFFFFFFF.toInt()
        }
        canvas.drawRoundRect(card, 26f, 26f, fill)
        stroke.color = when {
            focused && dark -> 0xFF86D5E8.toInt()
            focused -> 0xFF357C9C.toInt()
            dark -> 0xFF344253.toInt()
            else -> 0xFFD5DBE4.toInt()
        }
        canvas.drawRoundRect(card, 26f, 26f, stroke)
        val app = items[index].app
        val iconLeft = x + 22f
        icon.set(iconLeft, y + 34f, iconLeft + 96f, y + 130f)
        if (app.icon != null) canvas.drawBitmap(app.icon, null, icon, iconPaint)
        else {
            fill.color = if (dark) 0xFF304255.toInt() else 0xFFE8EDF3.toInt()
            canvas.drawRoundRect(icon, 20f, 20f, fill)
            title.color = if (dark) Color.WHITE else 0xFF1D2B3B.toInt()
            title.textAlign = Paint.Align.CENTER
            canvas.drawText(items[index].initials, icon.centerX(), icon.centerY() + 10f, title)
            title.textAlign = Paint.Align.LEFT
        }
        title.color = if (dark) 0xFFF5F7FA.toInt() else 0xFF182231.toInt()
        canvas.drawText(items[index].title, x + 138f, y + 91f, title)
        if (focused) {
            fill.color = if (dark) 0xFF74D4E6.toInt() else 0xFF347D9E.toInt()
            canvas.drawCircle(x + CARD_W - 24f, y + CARD_H / 2f, 5f, fill)
        }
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

    private fun hit(x: Float, y: Float): Int {
        if (x < LEFT || y < TOP) return -1
        val col = ((x - LEFT) / (CARD_W + GAP_X)).toInt()
        val row = ((y - TOP) / ROW_STRIDE).toInt() + firstRow
        if (col !in 0 until COLUMNS || row * COLUMNS + col >= items.size) return -1
        return row * COLUMNS + col
    }
}
