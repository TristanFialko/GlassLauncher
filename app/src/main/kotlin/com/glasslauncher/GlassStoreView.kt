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
import android.text.Html
import android.util.LruCache
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.widget.EditText
import com.example.liquidglass.GlassMaterial
import com.example.liquidglass.LiquidGlassView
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
) : LiquidGlassView(context) {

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
        val previewUrl: String = "",
        val rating: String = "",
        var installed: Boolean = false,
        var status: String = "",
        var progress: Int = -1,
    )

    companion object {
        private const val W = NativeHomeView.W
        private const val H = NativeHomeView.H
        private const val COLS = 2
        private val CATEGORIES = arrayOf("Google Play", "All", "Updates", "Streaming", "Media", "Live TV", "Games", "Utilities", "Search")
        private const val ACTION_INSTALL_RESULT = "com.glasslauncher.ACTION_INSTALL_RESULT"
        private const val EXTRA_ITEM_PKG = "glass.install.pkg"
        private const val EXTRA_ITEM_NAME = "glass.install.name"
    }

    private val ui = Handler(Looper.getMainLooper())
    private val iconPool = GlassExecutors.io
    private val downloadPool = GlassExecutors.disk
    private val activeDownloads = java.util.concurrent.ConcurrentHashMap<String, Item>()
    private var installReceiverRegistered = false
    private val installReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
            val pkg = intent.getStringExtra(EXTRA_ITEM_PKG).orEmpty()
            val name = intent.getStringExtra(EXTRA_ITEM_NAME).orEmpty()
            val item = activeDownloads[pkg] ?: allItems.firstOrNull { it.packageId == pkg || it.name == name }
            when (status) {
                PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                    @Suppress("DEPRECATION")
                    val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                    if (confirm != null) {
                        try {
                            confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            ctx.startActivity(confirm)
                        } catch (t: Throwable) {
                            ui.post {
                                item?.progress = -1
                                item?.status = "Install prompt blocked: ${t.javaClass.simpleName}"
                                invalidate()
                            }
                        }
                    }
                }
                PackageInstaller.STATUS_SUCCESS -> {
                    activeDownloads.remove(pkg)
                    ui.post {
                        if (item != null) {
                            item.installed = true
                            item.progress = -1
                            item.status = "Installed · OK to Open"
                        }
                        if (pkg.isNotEmpty()) installedPkgs = installedPkgs + pkg
                        home.showToast("Installed ${name.ifEmpty { pkg }}")
                        invalidate()
                    }
                }
                else -> {
                    activeDownloads.remove(pkg)
                    val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)?.take(44)
                    ui.post {
                        if (item != null) {
                            item.progress = -1
                            item.status = if (status == PackageInstaller.STATUS_FAILURE_ABORTED) "Install cancelled" else (msg ?: "Install failed ($status)")
                        }
                        invalidate()
                    }
                }
            }
        }
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f }
    private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = NativeTypography.bold; textSize = 46f }
    private val tabPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = NativeTypography.semibold; textSize = 21f }
    private val iconLetter = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = NativeTypography.bold; textSize = 36f; textAlign = Paint.Align.CENTER }
    private val cardTitle = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = NativeTypography.semibold; textSize = 26f }
    private val cardSub = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = NativeTypography.regular; textSize = 18f }
    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = NativeTypography.semibold; textSize = 16f }
    init {
        NativeTypography.addListener {
            titlePaint.typeface = NativeTypography.bold
            tabPaint.typeface = NativeTypography.semibold
            iconLetter.typeface = NativeTypography.bold
            cardTitle.typeface = NativeTypography.semibold
            cardSub.typeface = NativeTypography.regular
            badgePaint.typeface = NativeTypography.semibold
            postInvalidate()
        }
    }
    private val rect = RectF()
    private val shotRect = RectF()
    private val clipPath = android.graphics.Path()
    private val iconCache = LruCache<String, Bitmap>(180)
    private val iconLoading = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private var cachedIconStyle = GlassMotion.iconStyle
    private val previewCache = LruCache<String, Bitmap>(16)
    private val previewLoading = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    fun trimMemory() {
        iconCache.trimToSize(36)
        previewCache.evictAll()
    }

    fun prewarmIcons() {
        worker.execute {
            if (allItems.isEmpty()) loadCatalog(installedPkgs)
            val top = allItems.take(48)
            for (item in top) requestItemIcon(item)
        }
    }

    fun refreshIconStyle() {
        cachedIconStyle = GlassMotion.iconStyle
        iconCache.evictAll()
        iconLoading.clear()
        requestVisibleIcons()
        invalidate()
    }

    private var allItems: List<Item> = emptyList()
    private var searchItems: List<Item> = emptyList()
    private var visibleItems: List<Item> = emptyList()
    private var lastQuery = ""
    private var searchOverlay = false
    private var searchQuery = ""
    private var searchRow = 1
    private var searchCol = 0
    private var searchNumMode = false
    private var searchInResults = false
    private var searchLiveIdx = 0
    private var liveMatches: List<Item> = emptyList()
    private val alphaKeys = arrayOf(
        arrayOf("q", "w", "e", "r", "t", "y", "u", "i", "o", "p"),
        arrayOf("a", "s", "d", "f", "g", "h", "j", "k", "l", "⌫"),
        arrayOf("z", "x", "c", "v", "b", "n", "m", ".", "-", " "),
        arrayOf("123", "space", "clear", "search"),
    )
    private val numKeys = arrayOf(
        arrayOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0"),
        arrayOf("-", "/", ":", ";", "(", ")", "+", "&", "@", "⌫"),
        arrayOf(".", ",", "?", "!", "'", "_", "#", "%", "*", " "),
        arrayOf("abc", "space", "clear", "search"),
    )
    private fun currentKeys() = if (searchNumMode) numKeys else alphaKeys
    private var catIndex = 1
    private var catFocus = false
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
        setBackgroundColor(Color.TRANSPARENT)
        material = GlassMaterial.CLEAR
        glassTint = Color.argb(14, 245, 250, 255)
        blurAmount = .032f; saturation = 136f; displacementScale = 36f
        bevelWidth = 28f; refractionHeight = 68f
        enableCompatibleRefraction(classicAberration = .36f, modernDispersion = .20f)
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

    fun isOpen(): Boolean = visibility == VISIBLE

    private fun ensureInstallReceiver() {
        if (installReceiverRegistered) return
        val filter = android.content.IntentFilter(ACTION_INSTALL_RESULT)
        try {
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                context.registerReceiver(installReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                context.registerReceiver(installReceiver, filter)
            }
            installReceiverRegistered = true
        } catch (_: Throwable) {}
    }

    override fun onDetachedFromWindow() {
        if (installReceiverRegistered) {
            try { context.unregisterReceiver(installReceiver) } catch (_: Throwable) {}
            installReceiverRegistered = false
        }
        super.onDetachedFromWindow()
    }

    fun show(darkMode: Boolean, installedPackages: Set<String>) {
        ensureInstallReceiver()
        dark = darkMode
        installedPkgs = installedPackages
        loadCatalog(installedPackages)
        filterCategory()
        requestVisibleIcons()
        visibility = VISIBLE
        requestFocus()
        openAnim?.cancel()
        openAnim = ValueAnimator.ofFloat(0f, 1f).apply {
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
                            iconUrl = o.optString("iconUrl", ""),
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
                    StoreAutoUpdater.pendingUpdates.containsKey(it.packageId) -> "Update Ready (${StoreAutoUpdater.pendingUpdates[it.packageId]?.newVersion}) · OK to Update"
                    it.installed -> "Installed · OK to Open"
                    it.url == "market://home" -> "Open Google Play"
                    it.url.startsWith("market://details") -> "Open in Google Play"
                    it.url.startsWith("market://") -> "Search in Google Play"
                    it.repo.isNotEmpty() || it.url.startsWith("http") -> "Direct APK · Auto-Latest"
                    it.category == "Google Play" && it.rating.isNotBlank() -> "★ ${it.rating} · Open in Google Play"
                    it.category == "Google Play" -> "Open in Google Play"
                    else -> "Open in Google Play"
                }
            }
        }
    }

    private fun requestVisibleIcons() {
        val start = (scrollRow * COLS).coerceAtLeast(0)
        val end = minOf(visibleItems.size, start + COLS * 12)
        for (i in start until end) {
            requestItemIcon(visibleItems[i])
        }
    }

    private fun decodeIconBytes(bytes: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= 160 && bounds.outHeight / (sample * 2) >= 160) sample *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    private fun requestItemIcon(item: Item) {
        val key = item.packageId.ifEmpty { item.name }
        if (iconCache.get(key) != null || !iconLoading.add(key)) return
        val styleSnapshot = GlassMotion.iconStyleFor(item.packageId)
        val globalStyleSnapshot = GlassMotion.iconStyle
        iconPool.execute {
            val hash = key.hashCode().toUInt().toString(16)
            val styledDir = java.io.File(context.cacheDir, "store_icons_styled/$styleSnapshot").apply { mkdirs() }
            val styledFile = java.io.File(styledDir, "$hash.png")
            // Tier 0: pre-styled disk cache — instant (<1ms), zero network or CPU styling
            if (styledFile.exists() && styledFile.length() > 300L) {
                val cached = try { BitmapFactory.decodeFile(styledFile.absolutePath) } catch (_: Throwable) { null }
                if (cached != null) {
                    ui.post {
                        iconLoading.remove(key)
                        if (GlassMotion.iconStyle == globalStyleSnapshot && GlassMotion.iconStyleFor(item.packageId) == styleSnapshot) {
                            iconCache.put(key, cached)
                            invalidate()
                        }
                    }
                    return@execute
                }
            }
            var bmp: Bitmap? = null
            var fromDashboard = false
            // Tier 1: homarr-labs/dashboard-icons transparent mark (matches Dock & All Apps exactly)
            try {
                AppDiscovery.resolveDashboardIconPng(item.name, styleSnapshot != "light", context.cacheDir)?.let {
                    bmp = decodeIconBytes(it)
                    if (bmp != null) fromDashboard = true
                }
            } catch (_: Throwable) {}
            if (bmp == null && item.installed && item.packageId.isNotEmpty()) {
                try {
                    val dr = context.packageManager.getApplicationIcon(item.packageId)
                    val out = Bitmap.createBitmap(144, 144, Bitmap.Config.ARGB_8888)
                    val c = Canvas(out)
                    dr.setBounds(0, 0, 144, 144)
                    dr.draw(c)
                    bmp = out
                } catch (_: Throwable) {}
            }
            val diskDir = java.io.File(context.cacheDir, "store_icons").apply { mkdirs() }
            val diskFile = java.io.File(diskDir, "$hash.png")
            if (bmp == null && diskFile.exists() && diskFile.length() > 300L) {
                try { bmp = BitmapFactory.decodeFile(diskFile.absolutePath) } catch (_: Throwable) {}
            }
            if (bmp == null && item.iconUrl.isNotEmpty()) {
                try {
                    val c = (URL(item.iconUrl).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 5000; readTimeout = 6000; instanceFollowRedirects = true
                        setRequestProperty("User-Agent", "GlassLauncher/2.0 AndroidTV")
                    }
                    if (c.responseCode in 200..299) {
                        bmp = decodeIconBytes(c.inputStream.use { it.readBytes() })
                    }
                    c.disconnect()
                } catch (_: Throwable) {}
            }
            // Tier 4: Google Play og:image by packageId
            if (bmp == null && item.packageId.isNotEmpty()) {
                try {
                    val pc = (URL("https://play.google.com/store/apps/details?id=${item.packageId}&hl=en").openConnection() as HttpURLConnection).apply {
                        connectTimeout = 4500; readTimeout = 5000; instanceFollowRedirects = true
                        setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/120 Safari/537.36")
                    }
                    if (pc.responseCode in 200..299) {
                        val html = pc.inputStream.bufferedReader().use { it.readText() }
                        val m = Regex("""<meta[^>]+property="og:image"[^>]+content="([^"]+)"""").find(html)
                        val ogUrl = m?.groupValues?.get(1)?.replace("&amp;", "&").orEmpty()
                        if (ogUrl.startsWith("http")) {
                            val ic = (URL(ogUrl).openConnection() as HttpURLConnection).apply {
                                connectTimeout = 4500; readTimeout = 5000; instanceFollowRedirects = true
                            }
                            if (ic.responseCode in 200..299) bmp = decodeIconBytes(ic.inputStream.use { it.readBytes() })
                            ic.disconnect()
                        }
                    }
                    pc.disconnect()
                } catch (_: Throwable) {}
            }
            // Tier 5: official iTunes App Store 256x256 artwork so every app gets its real native icon
            if (bmp == null) {
                try {
                    val q = URLEncoder.encode(item.name, "UTF-8")
                    val c = (URL("https://itunes.apple.com/search?term=$q&media=software&limit=1").openConnection() as HttpURLConnection).apply {
                        connectTimeout = 5000; readTimeout = 5000; instanceFollowRedirects = true
                    }
                    if (c.responseCode in 200..299) {
                        val body = c.inputStream.bufferedReader().use { it.readText() }
                        val results = JSONObject(body).optJSONArray("results")
                        val rawUrl = results?.optJSONObject(0)?.optString("artworkUrl100").orEmpty()
                        if (rawUrl.isNotBlank()) {
                            val hi = rawUrl.replace("100x100bb", "256x256bb")
                            val ic = (URL(hi).openConnection() as HttpURLConnection).apply {
                                connectTimeout = 5000; readTimeout = 5000; instanceFollowRedirects = true
                            }
                            if (ic.responseCode in 200..299) {
                                bmp = decodeIconBytes(ic.inputStream.use { it.readBytes() })
                            }
                            ic.disconnect()
                        }
                    }
                    c.disconnect()
                } catch (_: Throwable) {}
            }
            val rawBmp = bmp
            if (rawBmp != null && !fromDashboard && !diskFile.exists()) {
                try { diskFile.outputStream().use { rawBmp.compress(Bitmap.CompressFormat.PNG, 90, it) } } catch (_: Throwable) {}
            }
            val styledBmp = if (rawBmp != null) {
                AppDiscovery.styleSquareIcon(rawBmp, 160, styleSnapshot).also {
                    if (it !== rawBmp) rawBmp.recycle()
                    try { styledFile.outputStream().use { out -> it.compress(Bitmap.CompressFormat.PNG, 90, out) } } catch (_: Throwable) {}
                }
            } else null
            ui.post {
                iconLoading.remove(key)
                if (styledBmp != null && GlassMotion.iconStyle == globalStyleSnapshot && GlassMotion.iconStyleFor(item.packageId) == styleSnapshot) {
                    iconCache.put(key, styledBmp)
                    invalidate()
                }
            }
        }
    }

    private fun requestItemPreview(item: Item) {
        if (item.previewUrl.isBlank()) return
        val key = item.packageId.ifEmpty { item.name }
        if (previewCache.get(key) != null || !previewLoading.add(key)) return
        worker.execute {
            val bitmap = try {
                val connection = (URL(item.previewUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 5000; readTimeout = 6000; instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "GlassLauncher/2.0 AndroidTV")
                }
                connection.inputStream.use { BitmapFactory.decodeStream(it) }.also { connection.disconnect() }
            } catch (_: Throwable) { null }
            ui.post {
                previewLoading.remove(key)
                if (bitmap != null) { previewCache.put(key, bitmap); invalidate() }
            }
        }
    }

    private fun filterCategory() {
        val cat = CATEGORIES[catIndex]
        visibleItems = when (cat) {
            "Google Play" -> allItems.filter { it.category == "Google Play" || it.url.startsWith("market://") }
            "All" -> allItems
            "Updates" -> {
                val ready = allItems.filter { StoreAutoUpdater.pendingUpdates.containsKey(it.packageId) }
                if (ready.isEmpty()) {
                    StoreAutoUpdater.scheduleCheck(context, force = true, onDone = { ui.post { refreshItemStatus(allItems, installedPkgs); invalidate() } })
                }
                ready
            }
            "Search" -> searchItems
            else -> allItems.filter { it.category.equals(cat, ignoreCase = true) }
        }
        selected = 0
        scrollRow = 0
        requestVisibleIcons()
    }

    /** Instant 0ms ranked local search across all 1,596 apps as you type. */
    private fun rankLocalMatches(query: String): List<Item> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return allItems.take(8)
        val scored = ArrayList<Pair<Int, Item>>()
        for (it in allItems) {
            val nl = it.name.lowercase()
            val pl = it.packageId.lowercase()
            val dl = it.desc.lowercase()
            val score = when {
                nl == q -> 1000
                nl.startsWith(q) -> 600 - nl.length.coerceAtMost(80)
                nl.contains(" $q") -> 350 - nl.length.coerceAtMost(80)
                nl.contains(q) -> 200 - nl.length.coerceAtMost(80)
                pl.contains(q) -> 100
                dl.contains(q) -> 40
                else -> 0
            }
            if (score > 0) {
                // Boost curated streaming/TV apps slightly above obscure F-Droid tools on ties
                val boost = if (it.repo != "fdroid") 25 else 0
                scored.add((score + boost) to it)
            }
        }
        scored.sortByDescending { it.first }
        return scored.take(24).map { it.second }
    }

    private fun updateInstantSearch() {
        liveMatches = rankLocalMatches(searchQuery)
        searchLiveIdx = 0
        liveMatches.take(8).forEach { requestItemIcon(it) }
    }

    private fun promptSearch() {
        searchOverlay = true
        searchQuery = lastQuery
        searchRow = 1; searchCol = 0
        searchInResults = false
        updateInstantSearch()
        invalidate()
    }

    private fun runLiveSearch(query: String) {
        lastQuery = query
        searchOverlay = false
        searchInResults = false
        catFocus = false
        catIndex = CATEGORIES.lastIndex
        val instant = rankLocalMatches(query)
        searchItems = if (instant.isNotEmpty()) instant else listOf(
            Item(name = "Searching \"$query\"...", category = "Search", packageId = "", accent = 0xFF2684FF.toInt(), desc = "Querying F-Droid & Google Play...", repo = "", apkMatch = "", url = "")
        )
        filterCategory()
        invalidate()
        worker.execute {
            val found = instant.toMutableList()
            // 1. F-Droid live search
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
                                category = "Utilities",
                                packageId = pkg,
                                accent = 0xFF1976D2.toInt(),
                                desc = a.optString("summary", "Open-source Android APK (Auto-Latest)"),
                                repo = "fdroid",
                                apkMatch = ".apk",
                                url = "https://f-droid.org/repo/${pkg}_latest.apk",
                                iconUrl = a.optString("icon"),
                            )
                        )
                    }
                }
            } catch (_: Throwable) {}
            // 2. Public Google Play results
            found.addAll(searchGooglePlay(query).filter { candidate -> found.none { it.packageId == candidate.packageId } }.take(10))
            ui.post {
                searchItems = found
                searchOverlay = false
                catFocus = false
                refreshItemStatus(searchItems, installedPkgs)
                filterCategory()
                invalidate()
            }
        }
    }

    /** Parses Google's public Android Apps search page; actions still hand installation to the official Play app. */
    private fun searchGooglePlay(query: String): List<Item> {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val connection = try {
            (URL("https://play.google.com/store/search?q=$encoded&c=apps&hl=en&gl=US").openConnection() as HttpURLConnection).apply {
                connectTimeout = 7000; readTimeout = 9000; instanceFollowRedirects = true
                setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 11; Android TV) AppleWebKit/537.36 Chrome/120 Safari/537.36")
            }
        } catch (_: Throwable) { return emptyList() }
        val html = try {
            if (connection.responseCode !in 200..299) return emptyList()
            connection.inputStream.use { stream ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(16 * 1024)
                var total = 0
                while (true) {
                    val count = stream.read(buffer)
                    if (count < 0) break
                    total += count
                    if (total > 2 * 1024 * 1024) break
                    out.write(buffer, 0, count)
                }
                String(out.toByteArray(), Charsets.UTF_8)
            }
        } catch (_: Throwable) { "" } finally { connection.disconnect() }
        if (html.isEmpty()) return emptyList()

        val anchor = Regex("""(?is)<a\b([^>]*href="/store/apps/details\?id=([^"&]+)[^"]*"[^>]*)>(.*?)</a>""")
        val image = Regex("""(?is)<img\b[^>]*src="([^"]+)"[^>]*>""")
        val label = Regex("""(?i)aria-label="([^"]+)"""")
        val textBlock = Regex("""(?is)<div[^>]*class="Epkrse"[^>]*>(.*?)</div>""")
        val preview = Regex("""(?i)https://i\.ytimg\.com/vi/[^"'\\ ]+""")
        val ratingPattern = Regex("""(?<!\d)([0-5]\.\d)\s*(?:★|stars?)?""", RegexOption.IGNORE_CASE)
        val out = LinkedHashMap<String, Item>()
        for (match in anchor.findAll(html)) {
            val attrs = match.groupValues[1]
            val pkg = match.groupValues[2].trim()
            if (pkg.isBlank() || pkg in out) continue
            val body = match.groupValues[3]
            val rawName = label.find(attrs)?.groupValues?.get(1)
                ?: textBlock.find(body)?.groupValues?.get(1)?.replace(Regex("<[^>]+>"), " ")
            val visible = Html.fromHtml(body, Html.FROM_HTML_MODE_LEGACY).toString().replace(Regex("\\s+"), " ").trim()
            val name = rawName?.let { Html.fromHtml(it, Html.FROM_HTML_MODE_LEGACY).toString().trim() }
                ?.takeIf { it.isNotBlank() }
                ?: visible.split("  ", "\n").firstOrNull()?.takeIf { it.isNotBlank() }
                ?: pkg.substringAfterLast('.').replace(Regex("([a-z])([A-Z])"), "$1 $2")
            val iconUrl = image.find(body)?.groupValues?.get(1)?.replace("&amp;", "&").orEmpty()
            val shotUrl = preview.find(body)?.value?.replace("&amp;", "&").orEmpty()
            val rating = ratingPattern.find(visible)?.groupValues?.get(1).orEmpty()
            val description = visible.split(" · ", "\n").firstOrNull { it.isNotBlank() && !it.contains(name, true) }
                ?.take(120)?.ifBlank { "Google Play listing · Open in Play Store to install" }
                ?: "Google Play listing · Open in Play Store to install"
            out[pkg] = Item(
                name = name.take(64), category = "Google Play", packageId = pkg, accent = 0xFF168B52.toInt(),
                desc = description, repo = "", apkMatch = "", url = "market://details?id=${Uri.encode(pkg)}",
                iconUrl = iconUrl, previewUrl = shotUrl, rating = rating,
            )
            if (out.size >= 12) break
        }
        return out.values.toList()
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
        if (searchOverlay) return handleStoreSearchKey(keyCode, event)
        when (keyCode) {
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_BUTTON_B -> { home.host.playBack(); onClose(); return true }
            KeyEvent.KEYCODE_BUTTON_Y, KeyEvent.KEYCODE_SEARCH -> { if (event.repeatCount == 0) { home.host.playOpen(); promptSearch() }; return true }
            KeyEvent.KEYCODE_BUTTON_L1 -> {
                home.host.playNav()
                catIndex = (catIndex - 1 + CATEGORIES.size) % CATEGORIES.size
                filterCategory(); invalidate(); return true
            }
            KeyEvent.KEYCODE_BUTTON_R1 -> {
                home.host.playNav()
                catIndex = (catIndex + 1) % CATEGORIES.size
                if (CATEGORIES[catIndex] == "Search" && searchItems.isEmpty()) promptSearch()
                filterCategory(); invalidate(); return true
            }
        }
        if (catFocus) {
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    home.host.playNav()
                    catIndex = (catIndex - 1 + CATEGORIES.size) % CATEGORIES.size
                    filterCategory(); invalidate()
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    home.host.playNav()
                    catIndex = (catIndex + 1) % CATEGORIES.size
                    filterCategory(); invalidate()
                }
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    home.host.playNav()
                    if (CATEGORIES[catIndex] == "Search" && visibleItems.isEmpty()) { promptSearch(); return true }
                    catFocus = false; invalidate()
                }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_BUTTON_A -> {
                    home.host.playClick()
                    if (CATEGORIES[catIndex] == "Search") { promptSearch(); return true }
                    catFocus = false; invalidate()
                }
            }
            return true
        }
        if (visibleItems.isEmpty()) return true
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> if (selected % COLS > 0) { selected--; home.host.playNav() }
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (selected % COLS < COLS - 1 && selected + 1 < visibleItems.size) { selected++; home.host.playNav() }
            KeyEvent.KEYCODE_DPAD_UP -> if (selected >= COLS) { selected -= COLS; home.host.playNav() } else {
                home.host.playNav()
                catFocus = true; invalidate(); return true
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> if (selected + COLS < visibleItems.size) { selected += COLS; home.host.playNav() }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A -> {
                if (event.repeatCount == 0) { home.host.playClick(); activateSelected() }
                return true
            }
            else -> return true
        }
        val row = selected / COLS
        if (row < scrollRow) scrollRow = row
        if (row >= scrollRow + 3) scrollRow = row - 2
        requestVisibleIcons()
        invalidate()
        return true
    }

    private fun handleStoreSearchKey(keyCode: Int, event: KeyEvent): Boolean {
        if (event.repeatCount > 0 && keyCode !in setOf(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT)) return true
        val keys = currentKeys()
        when (keyCode) {
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_BUTTON_B -> {
                home.host.playBack(); searchOverlay = false; catFocus = false; invalidate(); return true
            }
            KeyEvent.KEYCODE_BUTTON_L1 -> {
                home.host.playNav()
                if (liveMatches.isNotEmpty()) searchInResults = !searchInResults
                invalidate(); return true
            }
            KeyEvent.KEYCODE_DEL, KeyEvent.KEYCODE_BUTTON_X -> {
                home.host.playBack(); searchQuery = searchQuery.dropLast(1); updateInstantSearch(); invalidate(); return true
            }
            KeyEvent.KEYCODE_BUTTON_Y -> {
                home.host.playClick(); searchQuery += " "; updateInstantSearch(); invalidate(); return true
            }
        }
        if (searchInResults) {
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_UP -> { home.host.playNav(); searchLiveIdx = (searchLiveIdx - 1).coerceAtLeast(0) }
                KeyEvent.KEYCODE_DPAD_DOWN -> { home.host.playNav(); searchLiveIdx = (searchLiveIdx + 1).coerceAtMost((minOf(5, liveMatches.size) - 1).coerceAtLeast(0)) }
                KeyEvent.KEYCODE_DPAD_RIGHT -> { home.host.playNav(); searchInResults = false }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A -> {
                    val chosen = liveMatches.getOrNull(searchLiveIdx)
                    if (chosen != null) {
                        home.host.playClick()
                        searchOverlay = false
                        searchInResults = false
                        catFocus = false
                        catIndex = CATEGORIES.lastIndex
                        searchItems = liveMatches
                        filterCategory()
                        selected = visibleItems.indexOfFirst { it === chosen }.coerceAtLeast(0)
                        activateSelected()
                        invalidate()
                        return true
                    }
                }
            }
            invalidate(); return true
        }
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> { home.host.playNav(); searchRow = (searchRow - 1).coerceAtLeast(0); searchCol = searchCol.coerceAtMost(keys[searchRow].lastIndex) }
            KeyEvent.KEYCODE_DPAD_DOWN -> { home.host.playNav(); searchRow = (searchRow + 1).coerceAtMost(keys.lastIndex); searchCol = searchCol.coerceAtMost(keys[searchRow].lastIndex) }
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                home.host.playNav()
                if (searchCol == 0 && liveMatches.isNotEmpty()) { searchInResults = true }
                else { searchCol = (searchCol - 1).coerceAtLeast(0) }
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> { home.host.playNav(); searchCol = (searchCol + 1).coerceAtMost(keys[searchRow].lastIndex) }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A -> {
                home.host.playClick()
                when (val k = keys[searchRow][searchCol]) {
                    "123", "abc" -> { searchNumMode = !searchNumMode; searchCol = 0 }
                    "space", " " -> { searchQuery += " "; updateInstantSearch() }
                    "⌫" -> { searchQuery = searchQuery.dropLast(1); updateInstantSearch() }
                    "clear" -> { searchQuery = ""; updateInstantSearch() }
                    "search" -> { if (searchQuery.isNotBlank()) runLiveSearch(searchQuery.trim()) else { searchOverlay = false; catFocus = false }; invalidate(); return true }
                    else -> { searchQuery += k; updateInstantSearch() }
                }
            }
            else -> {
                val codePoint = event.unicodeChar
                if (codePoint >= 0x20 && codePoint != 0x7f && (codePoint and KeyCharacterMap.COMBINING_ACCENT) == 0) {
                    searchQuery += String(Character.toChars(codePoint))
                    updateInstantSearch()
                }
            }
        }
        invalidate(); return true
    }

    private fun activateSelected() {
        val item = visibleItems.getOrNull(selected) ?: return
        if (item.packageId.isNotEmpty() && StoreAutoUpdater.pendingUpdates.containsKey(item.packageId)) {
            item.progress = 100
            item.status = "Installing pre-downloaded update..."
            invalidate()
            downloadPool.execute {
                val ok = StoreAutoUpdater.installPendingNow(context, item.packageId)
                if (!ok) ui.post { item.progress = -1; item.status = "Update failed"; invalidate() }
            }
            return
        }
        if (item.installed) {
            onClose()
            onLaunch(item.packageId, item.name)
            return
        }
        if (item.url.startsWith("market://")) {
            if (!openPlayStore(item.url)) home.showToast("Google Play Store is not available on this box")
            return
        }
        if (item.progress in 0..100) return
        if (item.repo.isEmpty() && item.url.isEmpty()) {
            if (!openPlayStore("market://details?id=${Uri.encode(item.packageId)}")) home.showToast("Google Play Store is not available for ${item.name}")
            return
        }
        if (android.os.Build.VERSION.SDK_INT >= 26 && !context.packageManager.canRequestPackageInstalls()) {
            try {
                val permIntent = Intent(
                    android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${context.packageName}"),
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(permIntent)
                home.showToast("Enable 'Allow from this source' for Glass Launcher, then press Install again")
                return
            } catch (_: Throwable) {}
        }
        item.progress = 0
        item.status = "Resolving latest version..."
        invalidate()
        downloadPool.execute { downloadAndInstall(item) }
    }

    private fun openPlayStore(uri: String): Boolean {
        if (uri == "market://home") {
            val playStore = try {
                context.packageManager.getLeanbackLaunchIntentForPackage("com.android.vending")
                    ?: context.packageManager.getLaunchIntentForPackage("com.android.vending")
            } catch (_: Throwable) { null }
            if (playStore != null) {
                return try {
                    playStore.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(playStore)
                    true
                } catch (_: Throwable) { false }
            }
        }
        val market = Intent(Intent.ACTION_VIEW, Uri.parse(uri)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try { context.startActivity(Intent(market).setPackage("com.android.vending")); return true } catch (_: Throwable) {}
        try { context.startActivity(market); return true } catch (_: Throwable) {}
        val parsed = Uri.parse(uri)
        val web = when {
            parsed.getQueryParameter("id") != null -> "https://play.google.com/store/apps/details?id=${Uri.encode(parsed.getQueryParameter("id"))}"
            parsed.getQueryParameter("q") != null -> "https://play.google.com/store/search?q=${Uri.encode(parsed.getQueryParameter("q"))}"
            else -> "https://play.google.com/store"
        }
        return try { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(web)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true } catch (_: Throwable) { false }
    }

    private fun downloadAndInstall(item: Item) {
        try {
            val apkUrl = resolveLatestApkUrl(item)
            if (apkUrl.isNullOrEmpty()) {
                ui.post { item.progress = -1; item.status = "No compatible APK found"; invalidate() }
                return
            }
            ui.post { item.status = "Downloading latest ${item.name}..."; invalidate() }
            val conn = (URL(apkUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15000; readTimeout = 30000; instanceFollowRedirects = true
                setRequestProperty("User-Agent", "GlassLauncher/2.0 AndroidTV")
            }
            if (conn.responseCode !in 200..299) {
                val code = conn.responseCode
                conn.disconnect()
                ui.post { item.progress = -1; item.status = "Download HTTP $code"; invalidate() }
                return
            }
            val total = conn.contentLength.coerceAtLeast(1)
            val installer = context.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                if (item.packageId.isNotEmpty()) setAppPackageName(item.packageId)
            }
            val sessionId = installer.createSession(params)
            val key = item.packageId.ifEmpty { item.name }
            activeDownloads[key] = item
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
                val callbackIntent = Intent(ACTION_INSTALL_RESULT).apply {
                    setPackage(context.packageName)
                    putExtra(EXTRA_ITEM_PKG, key)
                    putExtra(EXTRA_ITEM_NAME, item.name)
                }
                val pi = PendingIntent.getBroadcast(
                    context,
                    sessionId,
                    callbackIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
                )
                ui.post { item.progress = 100; item.status = "Opening install prompt..."; invalidate() }
                session.commit(pi.intentSender)
            }
        } catch (t: Throwable) {
            ui.post { item.progress = -1; item.status = "Install failed: ${t.javaClass.simpleName}"; invalidate() }
        }
    }

    /** Always resolves the live latest APK version from F-Droid API or GitHub Releases (including pre-releases). */
    private fun resolveLatestApkUrl(item: Item): String? {
        if (item.repo == "fdroid" || (item.url.startsWith("https://f-droid.org/repo/") && item.packageId.isNotEmpty())) {
            resolveFdroidLatestApk(item.packageId)?.let { return it }
            return item.url.takeIf { it.isNotEmpty() }
        }
        if (item.repo.contains("/")) {
            resolveGithubApk(item.repo, item.apkMatch)?.let { return it }
        }
        return item.url.takeIf { it.isNotEmpty() }
    }

    private fun resolveFdroidLatestApk(pkg: String): String? {
        if (pkg.isBlank()) return null
        return try {
            val conn = (URL("https://f-droid.org/api/v1/packages/$pkg").openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000; readTimeout = 8000; instanceFollowRedirects = true
                setRequestProperty("User-Agent", "GlassLauncher/2.0 AndroidTV")
            }
            if (conn.responseCode in 200..299) {
                val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                val ver = json.optLong("suggestedVersionCode", -1L)
                conn.disconnect()
                if (ver > 0L) "https://f-droid.org/repo/${pkg}_${ver}.apk" else null
            } else {
                conn.disconnect(); null
            }
        } catch (_: Throwable) { null }
    }

    private fun resolveGithubApk(repo: String, match: String): String? {
        val abis = android.os.Build.SUPPORTED_ABIS.map { it.lowercase() }
        fun pickFromAssets(assets: org.json.JSONArray?): String? {
            if (assets == null) return null
            val apks = mutableListOf<Pair<String, String>>()
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                val url = a.optString("browser_download_url")
                val name = a.optString("name").lowercase()
                if (name.endsWith(".apk") && url.isNotEmpty()) apks.add(name to url)
            }
            if (apks.isEmpty()) return null
            // 1. Prefer match + device ABI
            for (abi in abis) {
                apks.firstOrNull { (n, _) -> n.contains(abi) && (match.isEmpty() || n.contains(match.lowercase())) }?.let { return it.second }
            }
            // 2. Prefer match + universal
            apks.firstOrNull { (n, _) -> (n.contains("universal") || n.contains("all")) && (match.isEmpty() || n.contains(match.lowercase())) }?.let { return it.second }
            // 3. Prefer match
            if (match.isNotEmpty()) apks.firstOrNull { (n, _) -> n.contains(match.lowercase()) }?.let { return it.second }
            // 4. Prefer device ABI
            for (abi in abis) {
                apks.firstOrNull { (n, _) -> n.contains(abi) }?.let { return it.second }
            }
            return apks.first().second
        }
        // Try /releases/latest first
        try {
            val conn = (URL("https://api.github.com/repos/$repo/releases/latest").openConnection() as HttpURLConnection).apply {
                connectTimeout = 10000; readTimeout = 10000
                setRequestProperty("User-Agent", "GlassLauncher/2.0")
                setRequestProperty("Accept", "application/vnd.github+json")
            }
            if (conn.responseCode in 200..299) {
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                conn.disconnect()
                pickFromAssets(JSONObject(body).optJSONArray("assets"))?.let { return it }
            } else conn.disconnect()
        } catch (_: Throwable) {}
        // Fallback: /releases?per_page=6 (catches pre-release repos like CloudStream!)
        return try {
            val conn = (URL("https://api.github.com/repos/$repo/releases?per_page=6").openConnection() as HttpURLConnection).apply {
                connectTimeout = 10000; readTimeout = 10000
                setRequestProperty("User-Agent", "GlassLauncher/2.0")
                setRequestProperty("Accept", "application/vnd.github+json")
            }
            if (conn.responseCode in 200..299) {
                val arr = org.json.JSONArray(conn.inputStream.bufferedReader().use { it.readText() })
                conn.disconnect()
                for (i in 0 until arr.length()) {
                    pickFromAssets(arr.getJSONObject(i).optJSONArray("assets"))?.let { return it }
                }
            } else conn.disconnect()
            null
        } catch (_: Throwable) { null }
    }

    override fun onDraw(canvas: Canvas) {
        if (cachedIconStyle != GlassMotion.iconStyle) {
            cachedIconStyle = GlassMotion.iconStyle
            iconCache.evictAll()
            iconLoading.clear()
            requestVisibleIcons()
        }
        updateBackdropSource()
        val scale = width / W
        val p = openAmt.coerceIn(0f, 1f)
        val sc = 0.94f + 0.06f * p
        val backdropSave = canvas.save(); canvas.scale(scale, scale)
        fill.color = Color.argb((68 * p).toInt(), 6, 10, 18)
        canvas.drawRect(0f, 0f, W, H, fill)
        canvas.scale(sc, sc, W / 2f, H / 2f)

        rect.set(120f, 70f, W - 120f, H - 70f)
        fill.color = if (dark) Color.argb((84 * p).toInt(), 14, 18, 28) else Color.argb((120 * p).toInt(), 240, 244, 249)
        canvas.drawRoundRect(rect, 48f, 48f, fill)
        stroke.color = if (dark) 0x55FFFFFF else 0x33000000
        canvas.drawRoundRect(rect, 48f, 48f, stroke)
        canvas.restoreToCount(backdropSave)

        super.onDraw(canvas)

        canvas.save(); canvas.scale(scale, scale)
        canvas.scale(sc, sc, W / 2f, H / 2f)

        val ink = if (dark) Color.WHITE else 0xFF17202B.toInt()
        val subInk = if (dark) 0xB8E4EAF2.toInt() else 0xFF536071.toInt()
        NativeIcons.store(canvas, 192f, 134f, 20f, ink, p)
        titlePaint.color = ink
        canvas.drawText("App Store", 232f, 150f, titlePaint)
        cardSub.color = subInk
        PlayStationPrompts.drawBar(
            canvas,
            listOf(
                PlayStationPrompts.Item(PlayStationPrompts.Button.TRIANGLE, "SEARCH"),
                PlayStationPrompts.Item(PlayStationPrompts.Button.L1, "CATEGORIES"),
                PlayStationPrompts.Item(PlayStationPrompts.Button.CROSS, "INSTALL / OPEN"),
                PlayStationPrompts.Item(PlayStationPrompts.Button.CIRCLE, "CLOSE"),
            ),
            490f,
            138f,
            textSize = 18f,
            alpha = 0.92f,
            gap = 28f,
        )

        var tx = 172f
        val ty = 178f
        for (i in CATEGORIES.indices) {
            val baseLabel = CATEGORIES[i]
            val pendingCount = StoreAutoUpdater.pendingUpdates.size
            val label = if (baseLabel == "Updates" && pendingCount > 0) "Updates ($pendingCount)" else baseLabel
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
                if (bmp != null) {
                    canvas.save()
                    clipPath.reset()
                    clipPath.addRoundRect(rect, 28f, 28f, android.graphics.Path.Direction.CW)
                    canvas.clipPath(clipPath)
                    canvas.drawBitmap(bmp, null, rect, bmpPaint)
                    canvas.restore()
                } else {
                    fill.color = when (GlassMotion.iconStyle) {
                        "light" -> 0xFFE8EEF7.toInt()
                        "dark" -> 0xFF161B26.toInt()
                        else -> item.accent
                    }
                    canvas.drawRoundRect(rect, 28f, 28f, fill)
                    iconLetter.color = if (GlassMotion.iconStyle == "light") 0xFF1A202E.toInt() else Color.WHITE
                    canvas.drawText(item.name.take(2).uppercase(), x + 92f, y + 114f, iconLetter)
                }
                stroke.strokeWidth = 1.2f
                stroke.color = if (GlassMotion.iconStyle == "light") 0x26000000 else 0x33FFFFFF
                canvas.drawRoundRect(rect, 28f, 28f, stroke)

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

                val screenshot = previewCache.get(key)
                if (screenshot != null && !screenshot.isRecycled) {
                    shotRect.set(x + cardW - 252f, y + 34f, x + cardW - 28f, y + 166f)
                    rect.set(shotRect)
                    canvas.save()
                    clipPath.reset()
                    clipPath.addRoundRect(shotRect, 18f, 18f, android.graphics.Path.Direction.CW)
                    canvas.clipPath(clipPath)
                    canvas.drawBitmap(screenshot, null, shotRect, bmpPaint)
                    canvas.restore()
                }

                if (item.progress in 0..100) {
                    fill.color = 0x38FFFFFF
                    canvas.drawRoundRect(cx, y + 174f, x + cardW - 28f, y + 184f, 5f, 5f, fill)
                    fill.color = 0xFF3ACB8A.toInt()
                    canvas.drawRoundRect(cx, y + 174f, cx + (cardW - 212f) * item.progress / 100f, y + 184f, 5f, 5f, fill)
                }
            }
        }

        if (searchOverlay) drawSearchOverlay(canvas)

        canvas.restore()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val scale = w / W
        setPrimaryShape(RectF(120f * scale, 70f * scale, (W - 120f) * scale, (H - 70f) * scale), 48f * scale)
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (changedView === this && visibility != View.VISIBLE) backdropThrottler.stop()
    }

    /** OS-unified Liquid Glass Search keyboard: left live ranked app matches, right 4-row QWERTY glass keyboard. */
    private fun drawSearchOverlay(canvas: Canvas) {
        fill.color = Color.argb(115, 6, 10, 18)
        canvas.drawRect(0f, 0f, W, H, fill)

        val panel = RectF(108f, 118f, W - 108f, H - 148f)
        fill.color = Color.argb(175, 22, 26, 36)
        canvas.drawRoundRect(panel, 44f, 44f, fill)
        stroke.strokeWidth = 1.6f; stroke.color = Color.argb(115, 255, 255, 255)
        canvas.drawRoundRect(panel, 44f, 44f, stroke)

        // Top search bar (identical to NativeSearchView)
        val input = RectF(panel.left + 38f, panel.top + 36f, panel.right - 38f, panel.top + 132f)
        fill.color = Color.argb(95, 255, 255, 255)
        canvas.drawRoundRect(input, 28f, 28f, fill)
        stroke.strokeWidth = 1.4f; stroke.color = Color.argb(90, 255, 255, 255)
        canvas.drawRoundRect(input, 28f, 28f, stroke)
        NativeIcons.search(canvas, input.left + 44f, input.centerY(), 20f, Color.WHITE, 0.92f)
        cardTitle.textAlign = Paint.Align.LEFT
        cardTitle.textSize = 34f
        cardTitle.color = if (searchQuery.isEmpty()) Color.argb(150, 235, 240, 250) else Color.WHITE
        val displayQ = if (searchQuery.isEmpty()) "Search 1,596+ TV apps & APKs..." else searchQuery + "|"
        canvas.drawText(displayQ.take(54), input.left + 86f, input.centerY() + 12f, cardTitle)

        // Left pane: Instant Live Ranked Results
        val resPane = RectF(input.left, input.bottom + 28f, input.left + 580f, panel.bottom - 76f)
        fill.color = Color.argb(72, 14, 18, 28)
        canvas.drawRoundRect(resPane, 28f, 28f, fill)
        stroke.strokeWidth = 1.2f; stroke.color = Color.argb(if (searchInResults) 160 else 50, 255, 255, 255)
        canvas.drawRoundRect(resPane, 28f, 28f, stroke)

        badgePaint.textAlign = Paint.Align.LEFT
        badgePaint.color = Color.argb(165, 220, 230, 244)
        canvas.drawText(if (searchQuery.isEmpty()) "POPULAR APPS" else "INSTANT MATCHES (${liveMatches.size})", resPane.left + 26f, resPane.top + 36f, badgePaint)

        val shown = liveMatches.take(5)
        var ry = resPane.top + 56f
        val rowH = 92f
        for ((idx, item) in shown.withIndex()) {
            val focused = searchInResults && idx == searchLiveIdx
            val rr = RectF(resPane.left + 16f, ry, resPane.right - 16f, ry + rowH - 10f)
            if (focused) {
                fill.color = Color.WHITE
                canvas.drawRoundRect(rr, 22f, 22f, fill)
            } else {
                fill.color = Color.argb(32, 255, 255, 255)
                canvas.drawRoundRect(rr, 22f, 22f, fill)
            }
            val iconRect = RectF(rr.left + 14f, rr.top + 11f, rr.left + 74f, rr.top + 71f)
            val key = item.packageId.ifEmpty { item.name }
            val bmp = iconCache.get(key)
            if (bmp != null) {
                canvas.save()
                val cp = android.graphics.Path().apply { addRoundRect(iconRect, 14f, 14f, android.graphics.Path.Direction.CW) }
                canvas.clipPath(cp)
                canvas.drawBitmap(bmp, null, iconRect, bmpPaint)
                canvas.restore()
            } else {
                fill.color = item.accent
                canvas.drawRoundRect(iconRect, 14f, 14f, fill)
                requestItemIcon(item)
            }
            cardTitle.textSize = 23f
            cardTitle.color = if (focused) 0xFF141822.toInt() else Color.WHITE
            canvas.drawText(item.name.take(26), iconRect.right + 16f, rr.top + 38f, cardTitle)
            cardSub.textSize = 16f
            cardSub.color = if (focused) 0xFF475569.toInt() else Color.argb(180, 210, 220, 236)
            val sub = if (item.installed) "Installed · Open" else if (item.repo.isNotEmpty()) "${item.category} · Direct APK" else "${item.category} · Google Play"
            canvas.drawText(sub, iconRect.right + 16f, rr.top + 64f, cardSub)
            ry += rowH
        }

        // Right pane: OS Liquid Glass 4-row QWERTY Keyboard
        val kbLeft = resPane.right + 32f
        val kbRight = input.right
        val kbW = kbRight - kbLeft
        val gap = 12f
        val keyH = 104f
        val keys = currentKeys()
        var ky = input.bottom + 28f
        for (r in keys.indices) {
            val rowKeys = keys[r]
            val isBottom = r == keys.lastIndex
            val widths = if (isBottom) {
                val u = (kbW - gap * 3f) / 10f
                floatArrayOf(u * 2f, u * 4f, u * 2f, u * 2f)
            } else {
                val u = (kbW - gap * (rowKeys.size - 1)) / rowKeys.size
                FloatArray(rowKeys.size) { u }
            }
            var kx = kbLeft
            for (c in rowKeys.indices) {
                val kr = RectF(kx, ky, kx + widths[c], ky + keyH)
                val focused = !searchInResults && r == searchRow && c == searchCol
                fill.color = if (focused) Color.WHITE else Color.argb(72, 255, 255, 255)
                canvas.drawRoundRect(kr, 24f, 24f, fill)
                stroke.strokeWidth = if (focused) 2.4f else 1.1f
                stroke.color = if (focused) Color.WHITE else Color.argb(65, 255, 255, 255)
                canvas.drawRoundRect(kr, 24f, 24f, stroke)

                cardTitle.textAlign = Paint.Align.CENTER
                cardTitle.textSize = if (isBottom) 24f else 32f
                cardTitle.color = if (focused) 0xFF141822.toInt() else Color.WHITE
                val lbl = rowKeys[c]
                canvas.drawText(lbl, kr.centerX(), kr.centerY() + 11f, cardTitle)
                kx += widths[c] + gap
            }
            ky += keyH + 14f
        }
        cardTitle.textAlign = Paint.Align.LEFT
        cardTitle.textSize = 26f
        cardSub.textSize = 18f

        PlayStationPrompts.drawCenteredBar(
            canvas,
            listOf(
                PlayStationPrompts.Item(PlayStationPrompts.Button.CROSS, if (searchInResults) "INSTALL / OPEN" else "SELECT"),
                PlayStationPrompts.Item(PlayStationPrompts.Button.SQUARE, "DELETE"),
                PlayStationPrompts.Item(PlayStationPrompts.Button.TRIANGLE, "SPACE"),
                PlayStationPrompts.Item(PlayStationPrompts.Button.L1, "SWITCH"),
                PlayStationPrompts.Item(PlayStationPrompts.Button.CIRCLE, "CLOSE"),
            ),
            W / 2f,
            panel.bottom - 28f,
            textSize = 18f,
            alpha = 0.94f,
            gap = 30f,
        )
    }
}
