package com.glasslauncher

import android.animation.ValueAnimator
import android.app.AlertDialog
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.widget.EditText
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ExecutorService

/** Full tvOS Liquid Glass App Store with live F-Droid + GitHub search, real cached app icons, & PackageInstaller. */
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
        val accent: Int,
        val desc: String,
        val repo: String,
        val apkMatch: String,
        val url: String,
        val iconUrl: String = "",
        var installed: Boolean = false,
        var status: String = "",
        var progress: Int = -1,
    )

    companion object {
        private const val W = NativeHomeView.W
        private const val H = NativeHomeView.H
        private const val COLS = 2
        private val CATEGORIES = arrayOf("All", "Streaming", "Media", "Live TV", "Games", "Utilities", "Search")
    }

    private val ui = Handler(Looper.getMainLooper())
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f }
    private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = NativeTypography.bold; textSize = 46f }
    private val tabPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = NativeTypography.semibold; textSize = 21f }
    private val iconLetter = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = NativeTypography.bold; textSize = 36f; textAlign = Paint.Align.CENTER }
    private val cardTitle = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = NativeTypography.semibold; textSize = 26f }
    private val cardSub = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = NativeTypography.regular; textSize = 18f }
    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = NativeTypography.semibold; textSize = 16f }
    private val rect = RectF()
    private val iconCache = LruCache<String, Bitmap>(64)
    private val iconLoading = HashSet<String>()

    private var allItems: List<Item> = emptyList()
    private var searchItems: List<Item> = emptyList()
    private var visibleItems: List<Item> = emptyList()
    private var lastQuery = ""
    private var catIndex = 0
    private var selected = 0
    private var scrollRow = 0
    private var dark = true
    private var openAmt = 0f
    private var openAnim: ValueAnimator? = null
    private var installedPkgs: Set<String> = emptySet()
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
        installedPkgs = installedPackages
        loadCatalog(installedPackages)
        filterCategory()
        visibility = VISIBLE
        requestFocus()
        openAnim?.cancel()
        openAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 260L
            interpolator = NativeHomeView.EASE
            addUpdateListener { openAmt = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    private fun loadCatalog(installedPackages: Set<String>) {
        if (allItems.isEmpty()) {
            val loaded = mutableListOf<Item>()
            try {
                val json = JSONObject(context.assets.open("nativeui/glass_store_catalog.json").bufferedReader().use { it.readText() })
                val arr = json.getJSONArray("featured")
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val hex = o.optString("color", "#2684FF")
                    val col = try { Color.parseColor(hex) } catch (_: Exception) { 0xFF2684FF.toInt() }
                    val repo = o.optString("repo")
                    val owner = repo.substringBefore("/", "")
                    val fallbackIcon = if (owner.isNotEmpty()) "https://github.com/$owner.png?size=128" else ""
                    loaded.add(
                        Item(
                            name = o.optString("name"),
                            category = o.optString("category"),
                            packageId = o.optString("packageId"),
                            accent = col,
                            desc = o.optString("desc"),
                            repo = repo,
                            apkMatch = o.optString("apkMatch", ".apk"),
                            url = o.optString("url"),
                            iconUrl = o.optString("iconUrl", fallbackIcon),
                        )
                    )
                }
            } catch (_: Exception) {
            }
            allItems = loaded
        }
        refreshItemStatus(allItems, installedPackages)
    }

    private fun refreshItemStatus(list: List<Item>, installedPackages: Set<String>) {
        list.forEach {
            it.installed = it.packageId.isNotEmpty() && installedPackages.contains(it.packageId)
            if (it.progress < 0) {
                it.status = when {
                    it.installed -> "Installed · OK to Open"
                    it.repo.isNotEmpty() || it.url.isNotEmpty() -> "OK to Download & Install"
                    else -> "OK to Open in Play Store"
                }
            }
            requestItemIcon(it)
        }
    }

    private fun requestItemIcon(item: Item) {
        val key = item.packageId.ifEmpty { item.name }
        if (iconCache.get(key) != null || !iconLoading.add(key)) return
        worker.execute {
            var bmp: Bitmap? = null
            if (item.installed && item.packageId.isNotEmpty()) {
                try {
                    val dr = context.packageManager.getApplicationIcon(item.packageId)
                    val out = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888)
                    val c = Canvas(out)
                    dr.setBounds(0, 0, 128, 128)
                    dr.draw(c)
                    bmp = out
                } catch (_: Throwable) {}
            }
            if (bmp == null && item.iconUrl.isNotEmpty()) {
                try {
                    val c = (URL(item.iconUrl).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 6000; readTimeout = 6000; instanceFollowRedirects = true
                    }
                    bmp = c.inputStream.use { BitmapFactory.decodeStream(it) }
                } catch (_: Throwable) {}
            }
            ui.post {
                iconLoading.remove(key)
                if (bmp != null) { iconCache.put(key, bmp); invalidate() }
            }
        }
    }

    private fun filterCategory() {
        val cat = CATEGORIES[catIndex]
        visibleItems = when (cat) {
            "All" -> allItems
            "Search" -> searchItems
            else -> allItems.filter { it.category.equals(cat, ignoreCase = true) }
        }
        selected = 0
        scrollRow = 0
    }

    private fun promptSearch() {
        val input = EditText(context).apply {
            hint = "Search any app (e.g. Stremio, VLC, Firefox...)"
            setText(lastQuery)
            setSingleLine(true)
        }
        AlertDialog.Builder(context)
            .setTitle("Search App Store")
            .setView(input)
            .setPositiveButton("Search") { _, _ ->
                val q = input.text?.toString()?.trim().orEmpty()
                if (q.isNotEmpty()) runLiveSearch(q)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun runLiveSearch(query: String) {
        lastQuery = query
        catIndex = CATEGORIES.lastIndex
        searchItems = listOf(Item(name = "Searching \"$query\"...", category = "Search", packageId = "", accent = 0xFF2684FF.toInt(), desc = "Querying F-Droid & GitHub TV releases...", repo = "", apkMatch = "", url = ""))
        filterCategory()
        invalidate()
        worker.execute {
            val found = mutableListOf<Item>()
            // 1. Local catalog matches
            allItems.filter { it.name.contains(query, true) || it.desc.contains(query, true) }.forEach { found.add(it) }
            // 2. F-Droid live search
            try {
                val enc = URLEncoder.encode(query, "UTF-8")
                val conn = (URL("https://search.f-droid.org/api/search_apps?q=$enc").openConnection() as HttpURLConnection).apply {
                    connectTimeout = 8000; readTimeout = 8000; setRequestProperty("User-Agent", "GlassLauncher/2.0")
                }
                val apps = JSONObject(conn.inputStream.bufferedReader().use { it.readText() }).optJSONArray("apps")
                if (apps != null) {
                    for (i in 0 until minOf(8, apps.length())) {
                        val a = apps.getJSONObject(i)
                        val name = a.optString("name")
                        val url = a.optString("url")
                        val pkg = url.substringAfterLast("/", "")
                        if (name.isEmpty() || pkg.isEmpty() || found.any { it.packageId == pkg }) continue
                        found.add(
                            Item(
                                name = name,
                                category = "F-Droid",
                                packageId = pkg,
                                accent = 0xFF1976D2.toInt(),
                                desc = a.optString("summary", "Open-source Android app"),
                                repo = "",
                                apkMatch = "",
                                url = "https://f-droid.org/repo/${pkg}_latest.apk",
                                iconUrl = a.optString("icon"),
                            )
                        )
                    }
                }
            } catch (_: Throwable) {}
            // 3. GitHub Android TV repos
            try {
                val enc = URLEncoder.encode("$query android tv", "UTF-8")
                val conn = (URL("https://api.github.com/search/repositories?q=$enc&per_page=8").openConnection() as HttpURLConnection).apply {
                    connectTimeout = 8000; readTimeout = 8000; setRequestProperty("User-Agent", "GlassLauncher/2.0")
                }
                val repos = JSONObject(conn.inputStream.bufferedReader().use { it.readText() }).optJSONArray("items")
                if (repos != null) {
                    for (i in 0 until repos.length()) {
                        val r = repos.getJSONObject(i)
                        val full = r.optString("full_name")
                        val name = r.optString("name")
                        val avatar = r.optJSONObject("owner")?.optString("avatar_url").orEmpty()
                        if (full.isEmpty() || found.any { it.repo.equals(full, true) }) continue
                        found.add(
                            Item(
                                name = name,
                                category = "GitHub",
                                packageId = "",
                                accent = 0xFF334155.toInt(),
                                desc = r.optString("description", "GitHub Android TV release").take(68),
                                repo = full,
                                apkMatch = ".apk",
                                url = "",
                                iconUrl = avatar,
                            )
                        )
                    }
                }
            } catch (_: Throwable) {}
            ui.post {
                searchItems = if (found.isEmpty()) listOf(
                    Item(
                        name = "Search \"$query\" on Play Store",
                        category = "Play Store",
                        packageId = "",
                        accent = 0xFF0F9D58.toInt(),
                        desc = "Open Google Play Store results for $query",
                        repo = "",
                        apkMatch = "",
                        url = "market://search?q=${URLEncoder.encode(query, "UTF-8")}",
                    )
                ) else found
                refreshItemStatus(searchItems, installedPkgs)
                filterCategory()
                invalidate()
            }
        }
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
        when (keyCode) {
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_BUTTON_B -> { onClose(); return true }
            KeyEvent.KEYCODE_BUTTON_Y, KeyEvent.KEYCODE_SEARCH -> { if (event.repeatCount == 0) promptSearch(); return true }
            KeyEvent.KEYCODE_BUTTON_L1 -> {
                catIndex = (catIndex - 1 + CATEGORIES.size) % CATEGORIES.size
                filterCategory(); invalidate(); return true
            }
            KeyEvent.KEYCODE_BUTTON_R1 -> {
                catIndex = (catIndex + 1) % CATEGORIES.size
                if (CATEGORIES[catIndex] == "Search" && searchItems.isEmpty()) promptSearch()
                filterCategory(); invalidate(); return true
            }
        }
        if (visibleItems.isEmpty()) return true
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> if (selected % COLS > 0) selected--
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (selected % COLS < COLS - 1 && selected + 1 < visibleItems.size) selected++
            KeyEvent.KEYCODE_DPAD_UP -> if (selected >= COLS) selected -= COLS else {
                catIndex = (catIndex - 1 + CATEGORIES.size) % CATEGORIES.size
                filterCategory(); invalidate(); return true
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> if (selected + COLS < visibleItems.size) selected += COLS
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
        val item = visibleItems.getOrNull(selected) ?: return
        if (item.installed) {
            onClose()
            onLaunch(item.packageId, item.name)
            return
        }
        if (item.url.startsWith("market://")) {
            try { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(item.url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            catch (_: Exception) { home.showToast("Play Store unavailable") }
            return
        }
        if (item.progress in 0..100) return
        if (item.repo.isEmpty() && item.url.isEmpty()) {
            try {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=${item.packageId}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: Exception) {
                home.showToast("Play Store is unavailable for ${item.name}")
            }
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
                ui.post { item.progress = -1; item.status = "No compatible APK found"; invalidate() }
                return
            }
            ui.post { item.status = "Downloading ${item.name}..."; invalidate() }
            val conn = (URL(apkUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15000; readTimeout = 30000; instanceFollowRedirects = true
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
                                ui.post { item.progress = pct; item.status = "Downloading... $pct%"; invalidate() }
                            }
                        }
                    }
                    session.fsync(out)
                }
                val intent = Intent(context, NativeHomeActivity::class.java)
                val pi = PendingIntent.getActivity(context, sessionId, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
                ui.post { item.progress = 100; item.status = "Confirm install prompt..."; invalidate() }
                session.commit(pi.intentSender)
            }
        } catch (t: Throwable) {
            ui.post { item.progress = -1; item.status = "Download failed: ${t.javaClass.simpleName}"; invalidate() }
        }
    }

    private fun resolveGithubApk(repo: String, match: String): String? {
        val conn = (URL("https://api.github.com/repos/$repo/releases/latest").openConnection() as HttpURLConnection).apply {
            connectTimeout = 12000; readTimeout = 12000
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
        val p = openAmt.coerceIn(0f, 1f)
        canvas.save()
        canvas.scale(scale, scale)
        fill.color = Color.argb((178 * p).toInt(), 6, 10, 18)
        canvas.drawRect(0f, 0f, W, H, fill)

        val sc = 0.94f + 0.06f * p
        canvas.scale(sc, sc, W / 2f, H / 2f)

        rect.set(120f, 70f, W - 120f, H - 70f)
        home.drawBlurBackdrop(canvas, rect, 48f, rect.left, rect.top, p)
        fill.color = if (dark) Color.argb((222 * p).toInt(), 20, 26, 38) else Color.argb((238 * p).toInt(), 240, 244, 249)
        canvas.drawRoundRect(rect, 48f, 48f, fill)
        stroke.color = if (dark) 0x42FFFFFF else 0x33000000
        canvas.drawRoundRect(rect, 48f, 48f, stroke)

        val ink = if (dark) Color.WHITE else 0xFF17202B.toInt()
        val subInk = if (dark) 0xB8E4EAF2.toInt() else 0xFF536071.toInt()
        NativeIcons.store(canvas, 192f, 134f, 20f, ink, p)
        titlePaint.color = ink
        canvas.drawText("App Store", 232f, 150f, titlePaint)
        cardSub.color = subInk
        canvas.drawText("Triangle: Search any app · L1 / R1: Categories · Circle: Close", 490f, 146f, cardSub)

        var tx = 172f
        val ty = 178f
        for (i in CATEGORIES.indices) {
            val label = CATEGORIES[i]
            val tw = tabPaint.measureText(label) + 42f
            val active = i == catIndex
            rect.set(tx, ty, tx + tw, ty + 42f)
            fill.color = if (active) (if (dark) Color.WHITE else 0xFF1B76FF.toInt()) else (if (dark) 0x24FFFFFF else 0x1A000000)
            canvas.drawRoundRect(rect, 21f, 21f, fill)
            tabPaint.color = if (active) (if (dark) 0xFF17202B.toInt() else Color.WHITE) else ink
            canvas.drawText(label, tx + 21f, ty + 28f, tabPaint)
            tx += tw + 14f
        }

        val startX = 172f
        val startY = 248f
        val cardW = 768f
        val cardH = 204f
        val gapX = 40f
        val gapY = 24f

        for (r in 0 until 3) {
            for (c in 0 until COLS) {
                val idx = (scrollRow + r) * COLS + c
                if (idx >= visibleItems.size) continue
                val item = visibleItems[idx]
                val x = startX + c * (cardW + gapX)
                val y = startY + r * (cardH + gapY)
                val focused = idx == selected
                rect.set(x, y, x + cardW, y + cardH)
                fill.color = when {
                    focused -> if (dark) 0x3AFFFFFF else 0xFFFFFFFF.toInt()
                    dark -> 0x1CFFFFFF
                    else -> 0xA8FFFFFF.toInt()
                }
                canvas.drawRoundRect(rect, 32f, 32f, fill)
                stroke.strokeWidth = if (focused) 3f else 1.2f
                stroke.color = if (focused) (if (dark) Color.WHITE else 0xFF1B76FF.toInt()) else 0x2EFFFFFF
                canvas.drawRoundRect(rect, 32f, 32f, stroke)

                val key = item.packageId.ifEmpty { item.name }
                val bmp = iconCache.get(key)
                rect.set(x + 26f, y + 34f, x + 158f, y + 166f)
                fill.color = item.accent
                canvas.drawRoundRect(rect, 28f, 28f, fill)
                if (bmp != null) {
                    canvas.save()
                    val clipP = android.graphics.Path().apply { addRoundRect(rect, 28f, 28f, android.graphics.Path.Direction.CW) }
                    canvas.clipPath(clipP)
                    canvas.drawBitmap(bmp, null, rect, bmpPaint)
                    canvas.restore()
                } else {
                    iconLetter.color = Color.WHITE
                    canvas.drawText(item.name.take(2).uppercase(), x + 92f, y + 114f, iconLetter)
                }

                val cx = x + 184f
                cardTitle.color = ink
                canvas.drawText(item.name, cx, y + 66f, cardTitle)

                badgePaint.color = if (item.installed) 0xFF3ACB8A.toInt() else 0xFF5FA8FF.toInt()
                badgePaint.textAlign = Paint.Align.RIGHT
                canvas.drawText(if (item.installed) "INSTALLED" else item.category.uppercase(), x + cardW - 28f, y + 62f, badgePaint)
                badgePaint.textAlign = Paint.Align.LEFT

                cardSub.color = subInk
                canvas.drawText(item.desc, cx, y + 108f, cardSub)

                cardSub.color = if (focused) ink else subInk
                canvas.drawText(item.status, cx, y + 156f, cardSub)

                if (item.progress in 0..100) {
                    fill.color = 0x38FFFFFF
                    canvas.drawRoundRect(cx, y + 174f, x + cardW - 28f, y + 184f, 5f, 5f, fill)
                    fill.color = 0xFF3ACB8A.toInt()
                    canvas.drawRoundRect(cx, y + 174f, cx + (cardW - 212f) * item.progress / 100f, y + 184f, 5f, 5f, fill)
                }
            }
        }

        canvas.restore()
    }
}
