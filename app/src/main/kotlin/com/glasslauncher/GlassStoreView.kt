package com.glasslauncher

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ExecutorService

/** Native Liquid Glass app store with GitHub Releases APK download and PackageInstaller session install. */
class GlassStoreView(
    context: Context,
    private val home: NativeHomeView,
    private val worker: ExecutorService,
    private val onLaunch: (String, String) -> Unit,
    private val onClose: () -> Unit,
) : View(context) {

    data class Item(
        val name: String,
        val category: String,
        val packageId: String,
        val desc: String,
        val repo: String,
        val apkMatch: String,
        val url: String,
        var installed: Boolean = false,
        var status: String = "",
        var progress: Int = -1,
    )

    companion object {
        private const val W = NativeHomeView.W
        private const val H = NativeHomeView.H
        private const val COLS = 2
    }

    private val ui = Handler(Looper.getMainLooper())
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f }
    private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = NativeTypography.bold; textSize = 46f }
    private val cardTitle = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = NativeTypography.semibold; textSize = 27f }
    private val cardSub = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = NativeTypography.regular; textSize = 19f }
    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = NativeTypography.semibold; textSize = 17f }
    private val rect = RectF()

    private var items: List<Item> = emptyList()
    private var selected = 0
    private var scrollRow = 0
    private var dark = true
    private var heldDir = 0
    private val stickRepeat = object : Runnable {
        override fun run() {
            if (heldDir != 0 && isOpen()) {
                onKeyDown(heldDir, KeyEvent(KeyEvent.ACTION_DOWN, heldDir))
                postDelayed(this, 175L)
            }
        }
    }

    init {
        isFocusable = true
        isFocusableInTouchMode = true
    }

    fun isOpen(): Boolean = visibility == VISIBLE

    fun show(darkMode: Boolean, installedPackages: Set<String>) {
        dark = darkMode
        loadCatalog(installedPackages)
        visibility = VISIBLE
        requestFocus()
        invalidate()
    }

    private fun loadCatalog(installedPackages: Set<String>) {
        if (items.isEmpty()) {
            val loaded = mutableListOf<Item>()
            try {
                val json = JSONObject(context.assets.open("nativeui/glass_store_catalog.json").bufferedReader().use { it.readText() })
                val arr = json.getJSONArray("featured")
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    loaded.add(
                        Item(
                            name = o.optString("name"),
                            category = o.optString("category"),
                            packageId = o.optString("packageId"),
                            desc = o.optString("desc"),
                            repo = o.optString("repo"),
                            apkMatch = o.optString("apkMatch", ".apk"),
                            url = o.optString("url"),
                        )
                    )
                }
            } catch (_: Exception) {
            }
            items = loaded
        }
        items.forEach {
            it.installed = it.packageId.isNotEmpty() && installedPackages.contains(it.packageId)
            if (it.progress < 0) it.status = if (it.installed) "Installed · OK to Open" else if (it.repo.isNotEmpty() || it.url.isNotEmpty()) "OK to Download & Install" else "Search in Play Store"
        }
        selected = selected.coerceIn(0, (items.size - 1).coerceAtLeast(0))
    }

    override fun onGenericMotionEvent(e: MotionEvent): Boolean {
        if (!isOpen()) return false
        if (e.action == MotionEvent.ACTION_MOVE &&
            (e.isFromSource(InputDevice.SOURCE_JOYSTICK) || e.isFromSource(InputDevice.SOURCE_GAMEPAD))) {
            val x = e.getAxisValue(MotionEvent.AXIS_X)
            val y = e.getAxisValue(MotionEvent.AXIS_Y)
            val hx = e.getAxisValue(MotionEvent.AXIS_HAT_X)
            val hy = e.getAxisValue(MotionEvent.AXIS_HAT_Y)
            val ax = if (Math.abs(hx) > Math.abs(x)) hx else x
            val ay = if (Math.abs(hy) > Math.abs(y)) hy else y
            val dir = when {
                Math.abs(ax) < 0.26f && Math.abs(ay) < 0.26f -> 0
                Math.abs(ax) >= Math.abs(ay) -> if (ax > 0f) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
                else -> if (ay > 0f) KeyEvent.KEYCODE_DPAD_DOWN else KeyEvent.KEYCODE_DPAD_UP
            }
            if (dir == 0) {
                heldDir = 0; removeCallbacks(stickRepeat); return true
            }
            if (dir != heldDir) {
                heldDir = dir; removeCallbacks(stickRepeat)
                onKeyDown(dir, KeyEvent(KeyEvent.ACTION_DOWN, dir))
                postDelayed(stickRepeat, 230L)
            }
            return true
        }
        return super.onGenericMotionEvent(e)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (!isOpen()) return false
        if (items.isEmpty()) {
            if (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_ESCAPE || keyCode == KeyEvent.KEYCODE_BUTTON_B) {
                onClose(); return true
            }
            return true
        }
        when (keyCode) {
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_BUTTON_B -> { onClose(); return true }
            KeyEvent.KEYCODE_DPAD_LEFT -> if (selected % COLS > 0) selected--
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (selected % COLS < COLS - 1 && selected + 1 < items.size) selected++
            KeyEvent.KEYCODE_DPAD_UP -> if (selected >= COLS) selected -= COLS
            KeyEvent.KEYCODE_DPAD_DOWN -> if (selected + COLS < items.size) selected += COLS
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A -> {
                if (event.repeatCount == 0) activateSelected()
                return true
            }
            else -> return true
        }
        val row = selected / COLS
        if (row < scrollRow) scrollRow = row
        if (row >= scrollRow + 3) scrollRow = row - 2
        invalidate()
        return true
    }

    private fun activateSelected() {
        val item = items.getOrNull(selected) ?: return
        if (item.installed) {
            onClose()
            onLaunch(item.packageId, item.name)
            return
        }
        if (item.progress in 0..100) return
        if (item.repo.isEmpty() && item.url.isEmpty()) {
            home.showToast("Open Play Store to install ${item.name}")
            return
        }
        item.progress = 0
        item.status = "Resolving latest release..."
        invalidate()
        worker.execute { downloadAndInstall(item) }
    }

    private fun downloadAndInstall(item: Item) {
        try {
            val apkUrl = item.url.ifEmpty { resolveGithubApk(item.repo, item.apkMatch) }
            if (apkUrl.isNullOrEmpty()) {
                ui.post {
                    item.progress = -1
                    item.status = "No compatible APK found"
                    invalidate()
                }
                return
            }
            ui.post { item.status = "Downloading ${item.name}..."; invalidate() }
            val conn = (URL(apkUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15000
                readTimeout = 30000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "GlassLauncher/2.0")
            }
            val total = conn.contentLength.coerceAtLeast(1)
            val installer = context.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            val sessionId = installer.createSession(params)
            installer.openSession(sessionId).use { session ->
                session.openWrite("package.apk", 0, -1).use { out ->
                    conn.inputStream.use { input ->
                        val buf = ByteArray(16384)
                        var readTotal = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            out.write(buf, 0, n)
                            readTotal += n
                            val pct = ((readTotal * 100) / total).toInt().coerceIn(0, 99)
                            if (pct != item.progress) {
                                ui.post {
                                    item.progress = pct
                                    item.status = "Downloading... $pct%"
                                    invalidate()
                                }
                            }
                        }
                    }
                    session.fsync(out)
                }
                val intent = Intent(context, NativeHomeActivity::class.java)
                val pi = PendingIntent.getActivity(
                    context,
                    sessionId,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
                )
                ui.post {
                    item.progress = 100
                    item.status = "Confirm install prompt..."
                    invalidate()
                }
                session.commit(pi.intentSender)
            }
        } catch (t: Throwable) {
            ui.post {
                item.progress = -1
                item.status = "Download failed: ${t.javaClass.simpleName}"
                invalidate()
            }
        }
    }

    private fun resolveGithubApk(repo: String, match: String): String? {
        val conn = (URL("https://api.github.com/repos/$repo/releases/latest").openConnection() as HttpURLConnection).apply {
            connectTimeout = 12000
            readTimeout = 12000
            setRequestProperty("User-Agent", "GlassLauncher/2.0")
            setRequestProperty("Accept", "application/vnd.github+json")
        }
        val body = conn.inputStream.bufferedReader().use { it.readText() }
        val assets = JSONObject(body).optJSONArray("assets") ?: return null
        var fallbackApk: String? = null
        for (i in 0 until assets.length()) {
            val a = assets.getJSONObject(i)
            val url = a.optString("browser_download_url")
            val name = a.optString("name").lowercase()
            if (!name.endsWith(".apk")) continue
            if (fallbackApk == null) fallbackApk = url
            if (match.isNotEmpty() && name.contains(match.lowercase())) return url
        }
        return fallbackApk
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val scale = width / W
        canvas.save(); canvas.scale(scale, scale)

        fill.color = 0xAA060A12.toInt()
        canvas.drawRect(0f, 0f, W, H, fill)

        rect.set(140f, 84f, W - 140f, H - 84f)
        home.drawBlurBackdrop(canvas, rect, 48f, rect.left, rect.top, 1f)
        fill.color = if (dark) 0xDA141A26.toInt() else 0xECF0F4F9.toInt()
        canvas.drawRoundRect(rect, 48f, 48f, fill)
        stroke.color = if (dark) 0x42FFFFFF else 0x33000000
        canvas.drawRoundRect(rect, 48f, 48f, stroke)

        val ink = if (dark) Color.WHITE else 0xFF17202B.toInt()
        val subInk = if (dark) 0xB8E4EAF2.toInt() else 0xFF536071.toInt()
        NativeIcons.store(canvas, 212f, 152f, 20f, ink, 1f)
        titlePaint.color = ink
        canvas.drawText("Glass Store", 252f, 168f, titlePaint)
        cardSub.color = subInk
        canvas.drawText("Direct TV app installs via GitHub Releases · Circle to close", 540f, 164f, cardSub)

        val startX = 190f
        val startY = 220f
        val cardW = 748f
        val cardH = 204f
        val gapX = 44f
        val gapY = 28f

        for (r in 0 until 3) {
            for (c in 0 until COLS) {
                val idx = (scrollRow + r) * COLS + c
                if (idx >= items.size) continue
                val item = items[idx]
                val x = startX + c * (cardW + gapX)
                val y = startY + r * (cardH + gapY)
                val focused = idx == selected
                rect.set(x, y, x + cardW, y + cardH)
                fill.color = when {
                    focused -> if (dark) 0x38FFFFFF else 0xFFFFFFFF.toInt()
                    dark -> 0x1AFFFFFF
                    else -> 0x99FFFFFF.toInt()
                }
                canvas.drawRoundRect(rect, 32f, 32f, fill)
                stroke.strokeWidth = if (focused) 3f else 1.2f
                stroke.color = if (focused) (if (dark) Color.WHITE else 0xFF1B76FF.toInt()) else 0x2EFFFFFF
                canvas.drawRoundRect(rect, 32f, 32f, stroke)

                cardTitle.color = ink
                canvas.drawText(item.name, x + 32f, y + 58f, cardTitle)

                badgePaint.color = if (item.installed) 0xFF3ACB8A.toInt() else 0xFF5FA8FF.toInt()
                badgePaint.textAlign = Paint.Align.RIGHT
                canvas.drawText(if (item.installed) "INSTALLED" else item.category.uppercase(), x + cardW - 32f, y + 54f, badgePaint)
                badgePaint.textAlign = Paint.Align.LEFT

                cardSub.color = subInk
                canvas.drawText(item.desc, x + 32f, y + 104f, cardSub)

                cardSub.color = if (focused) ink else subInk
                canvas.drawText(item.status, x + 32f, y + 158f, cardSub)

                if (item.progress in 0..100) {
                    fill.color = 0x38FFFFFF
                    canvas.drawRoundRect(x + 32f, y + 174f, x + cardW - 32f, y + 184f, 5f, 5f, fill)
                    fill.color = 0xFF3ACB8A.toInt()
                    canvas.drawRoundRect(x + 32f, y + 174f, x + 32f + (cardW - 64f) * item.progress / 100f, y + 184f, 5f, 5f, fill)
                }
            }
        }

        canvas.restore()
    }
}
