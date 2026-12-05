package com.glasslauncher

import android.app.Activity
import android.app.AlertDialog
import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.pm.PackageManager
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.net.Uri
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Trace
import android.provider.MediaStore
import android.util.Log
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Glass 2.0 native home screen, drawn with a custom View (docs/nativeui/PROTOTYPE.md). Runs in its own process (:native).
 *
 * N6: this activity is the only UI in GlassLauncher 2.0 and the sole HOME / Leanback launcher entry. A crash loop is
 * handled natively by [NativeRecovery] (safe mode: Kotlin search ranking, Rust core skipped), never by another UI.
 *
 * Threading: the UI thread only handles keys and draws. Config, artwork decoding/scaling, wallpaper blur, the
 * installed-app list (AppDiscovery) and Control Centre state (SystemControls) are loaded on one worker thread and
 * posted back.
 */
class NativeHomeActivity : Activity(), NativeHomeView.Host {
    private val worker: ExecutorService = Executors.newSingleThreadExecutor()
    private val aerialExecutor: ExecutorService = GlassExecutors.disk
    private val dashboardLogoExecutor: ExecutorService = GlassExecutors.io
    private val dashboardLogoLoading = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val ui = Handler(Looper.getMainLooper())
    private var view: NativeHomeView? = null
    private var allApps: AllAppsView? = null
    private var settingsView: TvOsSettingsView? = null
    private var profileView: ProfileSwitcherView? = null
    private var appOptionsView: Ps5AppOptionsView? = null
    private var folderView: TvOsFolderView? = null
    private var glassKeyboard: GlassKeyboardView? = null
    private var lastOverlayStickDir = 0
    private var lastOverlayStickMs = 0L
    private var storeView: GlassStoreView? = null
    private var videoView: android.view.TextureView? = null
    private var mediaPlayer: ExoPlayer? = null
    private var videoSurface: android.view.Surface? = null
    private var heroVideoView: android.view.TextureView? = null
    private var heroVideoSurface: android.view.Surface? = null
    private var heroPlayer: ExoPlayer? = null
    private var heroSlides: List<TmdbHero.Slide> = emptyList()
    private var heroSlideIndex = 0
    private var heroGeneration = 0
    @Volatile private var heroStreamingFocused = true
    private val heroPreviewRunnable = Runnable { startHeroTrailerPreview() }
    private val heroAdvanceRunnable = Runnable { advanceHeroSlide() }
    private var currentVideoUrl: String? = null
    @Volatile private var activeVideoThemeId: String? = null
    @Volatile private var liveVideoReadyId: String? = null
    @Volatile private var firstFrameRendered = false
    @Volatile private var surfaceFramesSinceFirstFrame = 0
    private var themeMediaCache: androidx.media3.datasource.cache.SimpleCache? = null
    private var themeCacheFactory: androidx.media3.datasource.cache.CacheDataSource.Factory? = null
    private val themePrefetchExec: ExecutorService = GlassExecutors.io
    private val prefetchedThemeUrls = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private var videoGeneration = 0
    private var idleVideoOverride = false
    private val failedAerialUrls = HashSet<String>()
    @Volatile private var previewAerialId: String? = null
    private val idleRunnable = Runnable { enterIdleScreensaver() }
    private var cfg: NativeHomeConfig? = null
    private var apps: AppDiscovery? = null
    private var sys: SystemControls? = null
    private var settings: SettingsLauncher? = null
    /** Launching, the app list, icons and Recently Used run here, never behind the (slow) artwork loads on [worker]. */
    private val pm: ExecutorService = Executors.newSingleThreadExecutor()
    /** Immutable snapshot, id -> label in Android's order; replaced wholesale on every refresh. */
    @Volatile private var installed: Map<String, String> = emptyMap()
    /** Category and install-time metadata used by the App Library and folders. */
    @Volatile private var installedCatalogMetadata: Map<String, Pair<String, Long>> = emptyMap()
    @Volatile private var appCatalog: List<AllAppsView.App> = emptyList()
    @Volatile private var homePins: List<String> = emptyList()
    @Volatile private var homeArtworkReady = false
    @Volatile private var recent: RecentApp? = null
    private var prefs: SharedPreferences? = null
    private var activeProfile = "Tristan"
    private var receiverOn = false
    @Volatile private var loaded = false
    private var sounds: SoundPool? = null
    private var audioThread: android.os.HandlerThread? = null
    private var audioHandler: Handler? = null
    private val loadedSounds = java.util.concurrent.ConcurrentHashMap.newKeySet<Int>()
    @Volatile private var lastNavSoundMs = 0L
    @Volatile private var lastAnySoundMs = 0L
    @Volatile private var sNav = 0
    @Volatile private var sClick = 0
    @Volatile private var sBack = 0
    @Volatile private var sOpen = 0
    private var probe: FrameLatencyProbe? = null
    private var asHome = false
    /** True when [NativeRecovery] detected a crash loop: Search skips the Rust core for this start. */
    private var safeMode = false
    /** Deletes the unconfirmed-start marker once this HOME start has survived NativeRecovery.HEALTHY_AFTER_MS. */
    private val confirmHealthy = Runnable { NativeRecovery.markHealthy(applicationContext) }
    private val ticker = object : Runnable {
        override fun run() { view?.tick(); ui.postDelayed(this, 10_000) }
    }

    override fun onCreate(b: Bundle?) {
        Trace.beginSection("Glass:nativeCreate")
        try {
            super.onCreate(b)
            SvgIcons.loadOfficialSymbols(assets)
            val bootPrefs = getSharedPreferences("glass_native_home", MODE_PRIVATE)
            NativeTypography.setBoldText(bootPrefs.getBoolean("glass.boldText", false))
            NativeTypography.setTextSizeStep(bootPrefs.getInt("glass.textSizeStep", 3))
            val bootFontId = bootPrefs.getString("glass.fontId", "gta6_vice") ?: "gta6_vice"
            NativeTypography.load(assets, bootFontId)
            installCrashHandler(applicationContext)
            asHome = isHomeLaunch(intent)
            // As HOME, an earlier start that never confirmed itself healthy counts as a crash; at the limit this start runs
            // in safe mode (NativeRecovery). It always continues: there is no other UI to hand HOME to.
            if (asHome) {
                safeMode = NativeRecovery.recordStart(applicationContext, System.currentTimeMillis())
                ui.postDelayed(confirmHealthy, NativeRecovery.HEALTHY_AFTER_MS)
            }
            window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
            apps = AppDiscovery(this)
            prefs = getSharedPreferences("glass_native_home", MODE_PRIVATE)
            activeProfile = prefs?.getString(PREF_ACTIVE_PROFILE, "Tristan") ?: "Tristan"
            if (activeProfile !in readProfiles()) activeProfile = readProfiles().firstOrNull() ?: "Tristan"
            sys = SystemControls(this)
            settings = SettingsLauncher(this)
            val c = try {
                val saved = prefs?.getString(layoutKey(activeProfile), null)
                    ?: if (activeProfile == "Tristan") prefs?.getString(PREF_LAYOUT, null) else null
                if (saved.isNullOrBlank()) NativeHomeConfig.load(assets) else NativeHomeConfig.parse(saved)
            } catch (e: Exception) { Log.e(TAG, "home layout; using defaults", e); NativeHomeConfig.load(assets) }
            cfg = c
            normalizeHomeConfig(c)
            val v = NativeHomeView(this, c, this)
            val savedTheme = prefs?.getBoolean(themeKey(activeProfile), v.dark)
            if (savedTheme != null && savedTheme != v.dark) v.setDark(savedTheme)
            view = v
            v.setGiantIdleClockEnabled(prefs?.getBoolean(PREF_GIANT_CLOCK, true) ?: true)
            GlassMotion.speedScale = prefs?.getFloat("glass.animSpeed", 1.0f) ?: 1.0f
            GlassMotion.glassIntensity = prefs?.getFloat("glass.glassIntensity", 0.35f) ?: 0.35f
            val drawer = AllAppsView(
                this,
                onLaunch = { app ->
                    closeAllApps()
                    launchApp(app.packageName, app.label)
                },
                onClose = { closeAllApps() },
                onTogglePin = { app -> toggleHomePin(app) },
                onSoundNav = { playNav() },
                onSoundClick = { playClick() },
                onSoundBack = { playBack() },
            )
            drawer.visibility = View.GONE
            allApps = drawer
            cc = ControlCentreController(this, v, sys!!, settings!!, worker, ui) { playNav() }
            cc?.openSearch = { openSearch() }
            @Suppress("DEPRECATION")
            v.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            // Home, then Search above it, then a toast layer so toasts stay visible over Search (glass.js toast z-order).
            val engine = SearchEngine(searchExec, MainLooperScheduler(), searchFacts, if (safeMode) SafeModeBackend else RustBackend) { Log.i(TAG, it) }   // route changes only, never per key
            val s = NativeSearchView(this, searchHost, engine, IconSource { pkg, size -> searchIcon(pkg, size) }, pm)
            s.applyGlassIntensity(GlassMotion.glassIntensity)
            search = s
            val settingsScreen = TvOsSettingsView(this, v, onClose = { closeSettingsScreen() }) { category, option -> onSettingsAction(category, option) }
            settingsScreen.activeSoundPackProvider = { prefs?.getString("glass.soundPack", "ps5") ?: "ps5" }
            GlassMotion.glassStyle = prefs?.getString("glass.glassStyle", "auto") ?: "auto"
            GlassMotion.iconStyle = prefs?.getString("glass.iconStyle", "auto") ?: "auto"
            GlassMotion.loadAppIconStyles(prefs?.getString("glass.appIconStyles", null))
            GlassMotion.reduceTransparency = prefs?.getBoolean("glass.reduceTransparency", false) ?: false
            settingsScreen.statusProvider = { cat, opt ->
                when {
                    cat == 0 && opt == 0 -> if (v.dark) "Dark" else "Light"
                    cat == 0 && opt == 1 -> GlassMotion.glassStyleLabel()
                    cat == 0 && opt == 2 -> GlassMotion.iconStyleLabel()
                    cat == 0 && opt == 3 -> NativeTypography.activeLabel()
                    cat == 0 && opt == 4 -> NativeTypography.textSizeLabel()
                    cat == 0 && opt == 5 -> if (NativeTypography.boldText) "On" else "Off"
                    cat == 0 && opt == 6 -> GlassMotion.intensityLabel()
                    cat == 0 && opt == 7 -> GlassMotion.speedLabel()
                    cat == 0 && opt == 8 -> if (GlassMotion.reduceTransparency) "On" else "Off"
                    cat == 0 && opt == 9 -> if (prefs?.getBoolean("glass.tmdbEnabled", true) == true) "On" else "Off"
                    cat == 0 && opt == 10 -> "Configured"
                    cat == 0 && opt == 11 -> if (prefs?.getBoolean("glass.heroTrailersEnabled", true) == true) "On" else "Off"
                    cat == 1 && opt == 0 -> AerialCatalog.byId(prefs?.getString("glass.bgId", "aerial_cali")).title
                    cat == 1 && opt == 1 -> {
                        val mins = prefs?.getInt("glass.idleMins", 2) ?: 2
                        if (mins <= 0) "Never" else "$mins min"
                    }
                    cat == 1 && opt == 2 -> if (prefs?.getString(PREF_IDLE_VIDEO, null).isNullOrBlank()) "Aerial wallpaper" else "Custom video"
                    cat == 1 && opt == 3 -> if (prefs?.getString(PREF_IDLE_VIDEO, null).isNullOrBlank()) "Already Aerial" else "Reset to Aerial"
                    cat == 2 && opt == 0 -> SoundPackSynthesizer.byId(prefs?.getString("glass.soundPack", "ps5")).label
                    cat == 2 && opt == 1 -> "${((prefs?.getFloat("glass.soundVolume", 0.85f) ?: 0.85f) * 100).toInt()}%"
                    cat == 3 && opt == 0 -> activeProfile
                    cat == 4 && opt == 0 -> if (GlassControllerService.isRunning()) "Enabled" else "Off"
                    cat == 6 && opt == 1 -> if (prefs?.getBoolean("glass.autoUpdateApks", true) == true) "On" else "Off"
                    else -> null
                }
            }
            settingsScreen.visibility = View.GONE
            settingsView = settingsScreen
            val profileScreen = ProfileSwitcherView(
                this,
                v,
                worker,
                prefs,
                onSelect = { selectProfile(it) },
                onAdd = { addProfile() },
                onRename = { renameProfile(it) },
                onClose = { closeProfileSwitcher() },
            )
            profileScreen.visibility = View.GONE
            profileView = profileScreen
            val storeScreen = GlassStoreView(this, v, worker, onLaunch = { pkg, label -> pm.execute { launchPackage(pkg, label) } }, onClose = { closeStore() })
            storeScreen.visibility = View.GONE
            storeView = storeScreen
            ui.postDelayed({ storeScreen.prewarmIcons() }, 1800L)
            val toastLayer = object : View(this) { override fun onDraw(c: android.graphics.Canvas) { v.drawToastLayer(c) } }
            v.toastLayer = toastLayer
            val homeForeground = object : View(this) {
                init { isFocusable = false; isClickable = false; setBackgroundColor(Color.TRANSPARENT) }
                override fun onDraw(c: android.graphics.Canvas) { v.drawForeground(c) }
            }
            v.attachGlassForeground(homeForeground)
            val bgVideo = android.view.TextureView(this).apply {
                surfaceTextureListener = object : android.view.TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(st: android.graphics.SurfaceTexture, w: Int, h: Int) {
                        videoSurface = android.view.Surface(st)
                        currentVideoUrl?.let { startAerialVideo(it) }
                    }
                    override fun onSurfaceTextureSizeChanged(st: android.graphics.SurfaceTexture, w: Int, h: Int) = Unit
                    override fun onSurfaceTextureDestroyed(st: android.graphics.SurfaceTexture): Boolean {
                        stopAerialVideo(); videoSurface?.release(); videoSurface = null; return true
                    }
                    override fun onSurfaceTextureUpdated(st: android.graphics.SurfaceTexture) {
                        if (firstFrameRendered) {
                            val curId = mediaPlayer?.currentMediaItem?.mediaId
                            if (curId != null && curId == activeVideoThemeId) {
                                surfaceFramesSinceFirstFrame++
                                if (surfaceFramesSinceFirstFrame >= 2 && liveVideoReadyId != curId) {
                                    liveVideoReadyId = curId
                                    settingsView?.notifyLiveFrameReady(curId)
                                }
                            }
                        }
                    }
                }
            }
            videoView = bgVideo
            val heroVideo = android.view.TextureView(this).apply {
                alpha = 0f
                visibility = View.VISIBLE
                surfaceTextureListener = object : android.view.TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(st: android.graphics.SurfaceTexture, w: Int, h: Int) {
                        heroVideoSurface = android.view.Surface(st)
                    }
                    override fun onSurfaceTextureSizeChanged(st: android.graphics.SurfaceTexture, w: Int, h: Int) = Unit
                    override fun onSurfaceTextureDestroyed(st: android.graphics.SurfaceTexture): Boolean {
                        stopHeroTrailerPreview(); heroVideoSurface?.release(); heroVideoSurface = null; return true
                    }
                    override fun onSurfaceTextureUpdated(st: android.graphics.SurfaceTexture) = Unit
                }
            }
            heroVideoView = heroVideo
            val full = android.widget.FrameLayout.LayoutParams(android.widget.FrameLayout.LayoutParams.MATCH_PARENT, android.widget.FrameLayout.LayoutParams.MATCH_PARENT)
            val backdropStack = android.widget.FrameLayout(this).apply {
                clipChildren = false
                clipToPadding = false
                setBackgroundColor(0xFF0B0B14.toInt())
                addView(v, full); addView(bgVideo, full); addView(heroVideo, full)
            }
            // Pure full-bleed screensaver with zero clock overlay
            v.idleClockOverlay = null
            val glassBackdropProvider: () -> View = { backdropStack }
            val movingBackdropProvider: () -> Boolean = {
                v.videoActive || heroVideo.visibility == View.VISIBLE && heroVideo.alpha > .01f
            }
            val overlayOpenProvider: () -> Boolean = {
                s.isOpen || drawer.isOpen() || settingsScreen.isOpen() || profileScreen.isOpen() || storeScreen.isOpen() ||
                    folderView?.isOpen() == true || glassKeyboard?.isOpen() == true
            }
            val glassSurfaceLayer = NativeGlassSurfaces(this, v, glassBackdropProvider, movingBackdropProvider, overlayOpenProvider)
            glassSurfaces = glassSurfaceLayer
            glassSurfaceLayer.applyGlassIntensity(GlassMotion.glassIntensity)
            v.glassSurfaceSync = { glassSurfaceLayer.sync() }
            v.onFocusAppChanged = { pkg, label ->
                val isStream = isStreamingApp(pkg, label)
                if (heroStreamingFocused != isStream) {
                    heroStreamingFocused = isStream
                    v.setHeroStreamingFocused(isStream)
                    syncBackdropLayerVisibility()
                }
            }
            // Wrap backdrop + Home glass + Home dock apps so overlays (Search, All Apps, Store, Profiles)
            // refract the real Home app cards underneath instead of cutting them off.
            val homeScene = android.widget.FrameLayout(this).apply {
                clipChildren = false
                clipToPadding = false
                setBackgroundColor(0xFF0B0B14.toInt())
                addView(backdropStack, full)
                addView(glassSurfaceLayer, full)
                addView(homeForeground, full)
            }
            val overlayBackdropProvider: () -> View = { homeScene }
            val appOpts = Ps5AppOptionsView(this, v) { action, pkg, label ->
                handlePs5AppOption(action, pkg, label)
            }
            appOptionsView = appOpts
            val tvFolder = TvOsFolderView(
                this,
                v,
                onLaunch = { pkg, label -> launchApp(pkg, label) },
                onRemoveFromFolder = { card, pkg ->
                    if (v.removeAppFromFolder(card, pkg)) {
                        if (card.ids.isEmpty()) folderView?.hide() else openFolder(card)
                        allApps?.setPinnedIds(allDockPinnedIds())
                        v.showToast("Removed from ${card.name}")
                    }
                },
                onRenameFolder = { card -> showRenameFolderDialog(card) },
            )
            folderView = tvFolder
            v.folderMiniArtProvider = { ids ->
                ids.take(6).map { pkgId ->
                    appCatalog.firstOrNull { it.packageName == pkgId }?.let { it.banner ?: it.icon }
                }
            }
            v.onOpenAppOptions = { card ->
                val resolvedPkg = NativeHomeConfig.resolveForLaunch(card, installed) ?: card.id
                val isFolder = card.action == "folder"
                val isPinned = resolvedPkg in allDockPinnedIds()
                appOpts.show(resolvedPkg, card.name.ifBlank { resolvedPkg }, isPinned, isFolder, v.dark)
            }
            v.onOpenThemesShortcut = {
                settingsScreen.show(v.dark, "wallpaper")
                val curId = prefs?.getString("glass.bgId", AerialCatalog.ITEMS.first().id)
                settingsScreen.beginAerialPreview(curId)
            }
            val kb = GlassKeyboardView(this, v)
            glassKeyboard = kb
            val root = android.widget.FrameLayout(this)
            root.setBackgroundColor(0xFF0B0B14.toInt())
            root.addView(homeScene, full); root.addView(drawer, full); root.addView(s, full); root.addView(settingsScreen, full); root.addView(profileScreen, full); root.addView(storeScreen, full); root.addView(tvFolder, full); root.addView(appOpts, full); root.addView(kb, full); root.addView(toastLayer, full)
            setContentView(root)
            profileScreen.bindBackdrop(glassBackdropProvider, movingBackdropProvider)
            drawer.bindBackdrop(overlayBackdropProvider, movingBackdropProvider)
            s.bindBackdrop(overlayBackdropProvider, movingBackdropProvider) { bgVideo }
            settingsScreen.bindBackdrop(glassBackdropProvider, movingBackdropProvider)
            settingsScreen.liveVideoProvider = { bgVideo }
            settingsScreen.liveVideoReadyProvider = { liveVideoReadyId }
            settingsScreen.onPrefetchThemes = { urls -> prefetchThemeVideos(urls) }
            storeScreen.bindBackdrop(overlayBackdropProvider, movingBackdropProvider)
            v.requestFocus()
            probe = FrameLatencyProbe.attachIfRequested(this, "native")
            if (probe == null) {
                AerialCatalog.byId(prefs?.getString("glass.bgId", "aerial_cali")).videoUrl?.let { startAerialVideo(it) }
            }
            if (prefs?.getBoolean("glass.tmdbEnabled", true) == true) ui.postDelayed({ loadTmdbHero() }, 900L)
            ui.postDelayed({
                aerialExecutor.execute {
                    val store = prefs ?: return@execute
                    val selectedId = store.getString("glass.bgId", AerialCatalog.ITEMS.first().id)
                    AerialCatalog.restoreCached(store)
                    ui.post {
                        settingsView?.setAerialItems(selectedId)
                        if (settingsView?.isAerialPreview() != true) syncAerialPlayback(selectedId)
                    }
                    val loaded = AerialCatalog.refreshLatest(store) { previewAerialId ?: selectedId }
                    Log.i(TAG, "Apple Aerial catalog refresh=$loaded items=${AerialCatalog.ITEMS.size}")
                    ui.post {
                        settingsView?.setAerialItems(selectedId)
                        if (settingsView?.isAerialPreview() != true) syncAerialPlayback(selectedId)
                    }
                }
            }, 3000L)
            ui.postDelayed({ initSounds(c) }, 250L)
            ui.postDelayed({
                ProfileAvatars.init(assets, cacheDir)
                ProfileAvatars.prewarmAll()
            }, 3500L)
            ui.postDelayed({ StoreAutoUpdater.scheduleCheck(this, onToast = { msg -> ui.post { view?.showToast(msg) } }) }, 15_000L)
            val dark0 = v.dark
            wallLoading[if (dark0) 1 else 0] = true   // the first wallpaper is on its way
            worker.execute { loadAssets(c, v, dark0) }
            v.restoreFocus(b?.getIntArray(STATE_FOCUS))
            pm.execute { loadRecent(); loadInstalled() }
            registerPackageReceiver()
        } finally { Trace.endSection() }
    }

    /**
     * The current theme's wallpaper (shade baked in) and blurred backdrop, baked shadows and card art; then the other
     * theme's blurred backdrop and art. Its full-size wallpaper is not kept: [wallpaperNeeded] decodes it on a theme flip.
     */
    private fun loadAssets(cfg: NativeHomeConfig, view: NativeHomeView, dark: Boolean) {
        Trace.beginSection("Glass:nativeLoadAssets")
        try {
            val am = assets
            val wl = wall(cfg, dark, true)
            val bl = wl?.let { NativeArt.blurred(it, 240, 135, 3) }   // from the unshaded wallpaper, so before shaded()
            val ws = wl?.let { NativeArt.shaded(it) }
            val ds = NativeArt.shadow(NativeHomeView.DOCK_W.toInt(), NativeHomeView.DOCK_H.toInt(), NativeHomeView.DOCK_R, 44f, 0xFF000000.toInt())
            val ts = NativeArt.shadow(NativeHomeView.TILE_W.toInt(), NativeHomeView.TILE_H.toInt(), NativeHomeView.TILE_R, 14f, 0xFF000000.toInt())
            ui.post {
                if (dark) view.blurDark = bl else view.blurLight = bl
                view.dockShadow = ds; view.tileShadow = ts
                wallLoading[if (dark) 1 else 0] = false
                view.wallpaperLoaded(dark, ws)
            }
            loadArt(cfg, view, dark)
            val w2 = wall(cfg, !dark, false)
            val b2 = w2?.let { NativeArt.blurred(it, 240, 135, 3) }
            w2?.recycle()   // never handed to the view, so no display list holds it
            ui.post {
                if (dark) view.blurLight = b2 else view.blurDark = b2
                view.invalidate()
            }
            loadArt(cfg, view, !dark)   // the other theme's art is warmed so switching never flashes (home.js:21)
            val sun = NativeArt.decode(am, "moonsun/sun-filled.png", 48, 48)
            val moon = NativeArt.decode(am, "moonsun/moon-filled.png", 48, 48)
            ui.post { view.cc.sun = sun; view.cc.moon = moon }
            Log.i(TAG, "assets ready")
        } catch (t: Throwable) {
            Log.e(TAG, "assets", t)
        } finally {
            Trace.endSection()
            ui.post { homeArtworkReady = true; applyHomePins() }
        }
    }

    private fun loadArt(cfg: NativeHomeConfig, view: NativeHomeView, dark: Boolean) {
        for (ri in cfg.rows.indices) {
            for (ci in cfg.rows[ri].cards.indices) {
                val k = cfg.rows[ri].cards[ci]
                val path = if (k.placeholder) "" else HomeArt.artPath(k, dark)
                if (path.isEmpty()) continue
                val bm: Bitmap? = NativeArt.card(assets, path, NativeHomeView.TILE_W.toInt(), NativeHomeView.TILE_H.toInt(), NativeHomeView.TILE_R, k.bg)
                ui.post { (if (dark) view.artDark else view.artLight)[ri][ci] = bm; view.invalidate() }
            }
        }
    }

    /**
     * Cards without configured art: the override image, else the installed app's own icon (home.js setTileIcon). Runs on [pm]
     * once the app list is known and again whenever it changes. AppDiscovery.iconPng caches the PNG per package (bounded LRU).
     */
    private fun loadCardIcons(cfg: NativeHomeConfig, view: NativeHomeView) {
        val snap = installed
        val w = NativeHomeView.TILE_W.toInt()
        val h = NativeHomeView.TILE_H.toInt()
        for (ri in cfg.rows.indices) for (ci in cfg.rows[ri].cards.indices) {
            val k = cfg.rows[ri].cards[ci]
            val pkg = NativeHomeConfig.resolveForLaunch(k, snap)
            val bm: Bitmap? = when (HomeArt.source(k, cfg.overrides, pkg)) {
                HomeArt.Source.OVERRIDE -> NativeArt.card(assets, HomeArt.override(cfg.overrides, pkg ?: k.id)!!, w, h, NativeHomeView.TILE_R, k.bg, true)
                HomeArt.Source.PACKAGE_ICON -> {
                    val icon = if (k.useAppIcon) apps?.iconPng(pkg!!)?.let { NativeArt.decodeBytes(it, 256, 256) }
                        else packageIcon(pkg!!, w, h, NativeHomeView.TILE_R, k.bg)
                    if (icon != null && k.useAppIcon) k.accent = dominantAccent(icon, k.accent)
                    icon
                }
                else -> null
            }
            val pkgStyle = GlassMotion.iconStyleFor(pkg)
            val forceStyledBanner = pkgStyle == "dark" || pkgStyle == "light" || GlassMotion.hasAppIconStyleOverride(pkg)
            val nativeBanner = if (!forceStyledBanner && pkg != null && pkg in snap && k.useAppIcon) loadTvBanner(pkg, w, h, NativeHomeView.TILE_R) else null
            val generatedBanner = if (nativeBanner == null && pkg != null && pkg in snap && k.useAppIcon) {
                apps?.buildAppleTvBanner(pkg, k.name, 512, 288, null)
            } else null
            if (pkg != null && pkg in snap && k.useAppIcon && nativeBanner == null) requestDashboardLogos(view, ri, ci, pkg, k.name)
            ui.post {
                view.cardIcon[ri][ci] = bm
                if (nativeBanner != null) view.cardBanner[ri][ci] = nativeBanner
                else if (generatedBanner != null) view.cardBanner[ri][ci] = generatedBanner
                view.invalidate()
            }
        }
    }

    /** Resolves homarr-labs/dashboard-icons logos for every installed app so All Apps & Folders match the Dock 1:1. */
    private fun warmAllDashboardBanners(drawerApps: List<AllAppsView.App>) {
        for (app in drawerApps) {
            val pkgStyle = GlassMotion.iconStyleFor(app.packageName)
            val forceStyled = pkgStyle == "dark" || pkgStyle == "light" || GlassMotion.hasAppIconStyleOverride(app.packageName)
            if (!forceStyled && loadTvBanner(app.packageName, 480, 270, 24f) != null) continue
            val key = "${app.packageName}:catalog:$pkgStyle"
            if (!dashboardLogoLoading.add(key)) continue
            try {
                dashboardLogoExecutor.execute {
                    try {
                        val logo = apps?.dashboardLogoPng(app.label, darkBackground = (pkgStyle != "light"))
                            ?.let { NativeArt.decodeBytes(it, 256, 256) }
                        val tvBanner = if (logo != null) apps?.buildAppleTvBanner(app.packageName, app.label, 512, 288, logo) else null
                        logo?.recycle()
                        if (tvBanner != null) {
                            ui.post {
                                appCatalog = appCatalog.map { cur ->
                                    if (cur.packageName == app.packageName) cur.copy(banner = tvBanner) else cur
                                }
                                allApps?.setApps(appCatalog)
                                view?.invalidate()
                            }
                        }
                    } finally {
                        dashboardLogoLoading.remove(key)
                    }
                }
            } catch (_: java.util.concurrent.RejectedExecutionException) { dashboardLogoLoading.remove(key) }
        }
    }

    private fun requestDashboardLogos(view: NativeHomeView, row: Int, column: Int, packageId: String, label: String) {
        val pkgStyle = GlassMotion.iconStyleFor(packageId)
        val requestKey = "$packageId:appletv:$pkgStyle"
        if (!dashboardLogoLoading.add(requestKey)) return
        try {
            dashboardLogoExecutor.execute {
                val logo = apps?.dashboardLogoPng(label, darkBackground = (pkgStyle != "light"))?.let { NativeArt.decodeBytes(it, 256, 256) }
                val tvBanner = if (logo != null) apps?.buildAppleTvBanner(packageId, label, 512, 288, logo) else null
                ui.post {
                    dashboardLogoLoading.remove(requestKey)
                    val current = cfg?.rows?.getOrNull(row)?.cards?.getOrNull(column)
                    if (tvBanner != null && current?.id == packageId && current.name == label) {
                        view.cardBanner[row][column]?.let { old -> if (old !== tvBanner && !old.isRecycled) old.recycle() }
                        view.cardBanner[row][column] = tvBanner
                        view.cardLogoDark[row][column] = null
                        view.cardLogoLight[row][column] = null
                        // Keep appCatalog + AllAppsView banner 100% identical to the Home dock!
                        appCatalog = appCatalog.map { app ->
                            if (app.packageName == packageId) app.copy(banner = tvBanner) else app
                        }
                        allApps?.setApps(appCatalog)
                        view.invalidate()
                    } else {
                        tvBanner?.recycle()
                    }
                    logo?.recycle()
                }
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) { dashboardLogoLoading.remove(requestKey) }
    }

    /** Extracts a vibrant brand accent color from [bm] for cohesive 16:9 card tinting. */
    private fun dominantAccent(bm: Bitmap, fallback: Int): Int {
        var rSum = 0L; var gSum = 0L; var bSum = 0L; var count = 0L
        val stepX = maxOf(1, bm.width / 16)
        val stepY = maxOf(1, bm.height / 16)
        val hsv = FloatArray(3)
        var y = 0
        while (y < bm.height) {
            var x = 0
            while (x < bm.width) {
                val px = bm.getPixel(x, y)
                if (Color.alpha(px) > 180) {
                    Color.colorToHSV(px, hsv)
                    if (hsv[1] > 0.25f && hsv[2] > 0.2f) {
                        rSum += Color.red(px); gSum += Color.green(px); bSum += Color.blue(px); count++
                    }
                }
                x += stepX
            }
            y += stepY
        }
        return if (count > 0) Color.rgb((rSum / count).toInt(), (gSum / count).toInt(), (bSum / count).toInt()) else fallback
    }

    /** Loads Android TV's native 16:9 Leanback banner if the app provides one. */
    private fun loadTvBanner(pkg: String, w: Int, h: Int, radius: Float): Bitmap? {
        return try {
            val d = packageManager.getApplicationBanner(pkg) ?: return null
            val bw = d.intrinsicWidth.coerceAtLeast(320)
            val bh = d.intrinsicHeight.coerceAtLeast(180)
            val raw = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
            val c = android.graphics.Canvas(raw)
            d.setBounds(0, 0, bw, bh); d.draw(c)
            NativeArt.fit(raw, w, h, radius, 0xFF151821.toInt(), false)
        } catch (_: Throwable) { null }
    }

    /** The installed app's own icon at w x h on [bg], contained like a `.sq` image; null if Android has none. */
    private fun packageIcon(pkg: String, w: Int, h: Int, radius: Float, bg: Int): Bitmap? {
        val png = apps?.iconPng(pkg) ?: return null
        val src = NativeArt.decodeBytes(png, w, h) ?: return null
        return NativeArt.fit(src, w, h, radius, bg, true)
    }

    private fun loadInstalled() {
        Trace.beginSection("Glass:nativeInstalledApps")
        try {
            val a = JSONArray(apps!!.installedAppsCatalogJson())
            val m = LinkedHashMap<String, String>()
            val metadata = LinkedHashMap<String, Pair<String, Long>>()
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                if (o.optBoolean("show", true)) {
                    val id = o.getString("id")
                    val name = o.optString("name")
                    m[id] = name
                    metadata[id] = AllAppsView.classifyCategory(name, id, o.optInt("deviceCategory", -1)) to o.optLong("firstInstallTime", 0L)
                }
            }
            installed = m
            installedCatalogMetadata = metadata
            val drawerApps = ArrayList<AllAppsView.App>()
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                val pkg = o.optString("id")
                val name = o.optString("name").trim()
                if (!o.optBoolean("show", true) || pkg.isEmpty() || name.isEmpty() || pkg in HIDDEN_HOME_PACKAGES || pkg == packageName) continue
                val bitmap = apps?.iconPng(pkg)?.let { NativeArt.decodeBytes(it, 96, 96) }
                val accent = if (bitmap != null) dominantAccent(bitmap, 0xFF547096.toInt()) else 0xFF547096.toInt()
                val pkgStyle = GlassMotion.iconStyleFor(pkg)
                val forceStyled = pkgStyle == "dark" || pkgStyle == "light" || GlassMotion.hasAppIconStyleOverride(pkg)
                val banner = (if (!forceStyled) loadTvBanner(pkg, AllAppsView.CARD_W.toInt(), AllAppsView.CARD_H.toInt(), 24f) else null)
                    ?: apps?.buildAppleTvBanner(pkg, name, 480, 270, null)
                val (category, firstInstallTime) = metadata[pkg] ?: ("Utilities" to 0L)
                drawerApps.add(AllAppsView.App(pkg, name, bitmap, accent, banner, category, firstInstallTime))
            }
            appCatalog = drawerApps
            val drawerPackages = drawerApps.mapTo(HashSet()) { it.packageName }
            val userInstalledApps = (0 until a.length()).mapNotNull { index ->
                val app = a.optJSONObject(index) ?: return@mapNotNull null
                val pkg = app.optString("id")
                pkg.takeIf { it.isNotBlank() && it in drawerPackages }
            }
            homePins = resolveHomePins(m, userInstalledApps)
            ui.post {
                allApps?.setApps(drawerApps)
                allApps?.setPinnedIds(allDockPinnedIds())
                applyHomePins()
            }
            warmAllDashboardBanners(drawerApps)
            apps?.warmIntents(m.keys)
        } catch (t: Throwable) {
            // like the WebView when the bridge fails: an empty list, so launches still try the configured id
            Log.e(TAG, "installed apps", t)
        } finally { Trace.endSection() }
        loaded = true
        val c = cfg
        val v = view
        if (c != null && v != null) {
            try { loadCardIcons(c, v) } catch (t: Throwable) { Log.w(TAG, "card icons", t) }
            refreshRecent()
        }
    }

    // ---------------- Recently Used (recent.js) ----------------
    private fun loadRecent() {
        val value = prefs?.getString(recentKey(activeProfile), null)
            ?: if (activeProfile == "Tristan") prefs?.getString(PREF_RECENT, null) else null
        recent = HomeRecents.decode(value)
    }

    /** Re-evaluates the panel against the current app list: visibility, name, icon. Worker thread only. */
    private fun refreshRecent() {
        val v = view ?: return
        val c = cfg ?: return
        val rec = recent
        val snap = installed
        if (!HomeRecents.isValid(rec, snap.keys)) { ui.post { if (recent == rec) v.clearRecent() }; return }
        rec!!
        val cards = c.rows.flatMap { it.cards }
        val def = HomeRecents.find(rec, cards, snap)
        val name = def?.name?.takeIf { it.isNotEmpty() } ?: rec.name
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = NativeHomeView.BOLD; textSize = 21.6f }
        val lines = HomeText.wrap(name, NativeHomeView.REC_W - 44f - NativeHomeView.RTHUMB_W - 17f, 2) { p.measureText(it) }
        val w = NativeHomeView.RTHUMB_W.toInt()
        val h = NativeHomeView.RTHUMB_H.toInt()
        var light: Bitmap? = null
        var dark: Bitmap? = null
        try {
            val ov = HomeArt.override(c.overrides, rec.id)
            if (def != null && HomeArt.source(def, c.overrides, rec.id) == HomeArt.Source.ART) {
                val lp = HomeArt.artPath(def, false)
                val dp = HomeArt.artPath(def, true)
                light = NativeArt.card(assets, lp, w, h, 16f, 0)
                dark = if (dp == lp) light else NativeArt.card(assets, dp, w, h, 16f, 0)
            } else if (ov != null) {
                light = NativeArt.card(assets, ov, w, h, 16f, 0, true); dark = light
            } else {
                light = packageIcon(rec.id, w, h, 16f, 0); dark = light
            }
        } catch (t: Throwable) { Log.w(TAG, "recent icon", t) }
        val initials = NativeHomeConfig.initials(rec.name)
        ui.post { if (recent == rec) v.setRecent(lines, initials, light, dark) }
    }

    private fun recordLaunch(pkg: String, name: String) {
        val rec = HomeRecents.toRecord(pkg, name) ?: return
        if (rec == recent) return refreshRecent()
        recent = rec
        prefs?.edit()?.putString(recentKey(activeProfile), HomeRecents.encode(rec))?.apply()
        refreshRecent()
    }

    // ---------------- package changes ----------------
    private val packageRefresh = Runnable { if (!pm.isShutdown) pm.execute { loadInstalled() } }
    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            ui.removeCallbacks(packageRefresh)
            ui.postDelayed(packageRefresh, 800)           // installs/updates send bursts; one refresh per burst
        }
    }

    private fun registerPackageReceiver() {
        val f = IntentFilter()
        f.addAction(Intent.ACTION_PACKAGE_ADDED); f.addAction(Intent.ACTION_PACKAGE_REMOVED)
        f.addAction(Intent.ACTION_PACKAGE_REPLACED); f.addAction(Intent.ACTION_PACKAGE_CHANGED)
        f.addDataScheme("package")
        registerReceiver(packageReceiver, f)
        receiverOn = true
    }

    private fun initSounds(cfg: NativeHomeConfig) {
        if (!cfg.soundEnabled) return
        val thread = android.os.HandlerThread("GlassAudio", android.os.Process.THREAD_PRIORITY_AUDIO).apply { start() }
        audioThread = thread
        audioHandler = Handler(thread.looper)
        val sp = SoundPool.Builder().setMaxStreams(6)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            ).build()
        sp.setOnLoadCompleteListener { _, sampleId, status ->
            if (status == 0) loadedSounds.add(sampleId)
        }
        sounds = sp
        // Asset I/O stays off the UI thread. Queued ahead of loadAssets, so the sounds are ready long before the artwork.
        worker.execute { loadUiSounds(sp); loadKeySounds(sp) }
    }

    private fun loadUiSounds(sp: SoundPool) {
        val packId = prefs?.getString("glass.soundPack", "ps5") ?: "ps5"
        try {
            val prev = intArrayOf(sNav, sClick, sBack, sOpen).distinct().filter { it != 0 }
            val ids = SoundPackSynthesizer.loadInto(assets, sp, packId)
            sNav = ids.nav; sClick = ids.click; sBack = ids.back; sOpen = ids.open
            if (prev.isNotEmpty()) {
                // Delay unload so any in-flight sound finishes cleanly without a mid-waveform pop
                audioHandler?.postDelayed({
                    prev.forEach { oldId ->
                        loadedSounds.remove(oldId)
                        try { sp.unload(oldId) } catch (_: Throwable) {}
                    }
                }, 600L)
            }
        } catch (e: Exception) { Log.w(TAG, "sounds", e) }
    }

    /** glass.js KEY_SOUNDS: sounds/keys/<kind>/d*.mp3, a random variant per key press. Worker thread (asset I/O). */
    private fun loadKeySounds(sp: SoundPool) {
        sKeys = KeyKind.values().map { k ->
            val dir = "sounds/keys/" + k.name.lowercase(java.util.Locale.ROOT)
            (assets.list(dir) ?: emptyArray()).sorted().mapNotNull { f ->
                try { assets.openFd("$dir/$f").use { sp.load(it, 1) } } catch (e: Exception) { Log.w(TAG, "key sound $f", e); null }
            }.toIntArray()
        }.toTypedArray()
    }

    override fun playNav() { play(sNav, isNav = true) }
    override fun playClick() { play(sClick, isNav = false) }
    override fun playBack() { play(if (sBack != 0) sBack else sNav, isNav = false) }
    override fun playOpen() { play(if (sOpen != 0) sOpen else sClick, isNav = false) }
    override fun profileNames(): Array<String> = readProfiles().toTypedArray()
    override fun profileAvatarBitmap(name: String): Bitmap? {
        val url = ProfileAvatars.savedUrl(prefs, name) ?: return null
        val bmp = ProfileAvatars.cachedBitmap(url)
        if (bmp == null) {
            ProfileAvatars.loadBitmap(url, worker) { ui.post { view?.invalidate() } }
        }
        return bmp
    }
    override fun selectProfileByName(name: String) = selectProfile(name)
    override fun addNewProfile() = addProfile()
    override fun renameProfileByName(name: String) = renameProfile(name)

    private fun play(id: Int, isNav: Boolean = false) {
        val sp = sounds ?: return
        if (id == 0 || id !in loadedSounds) return
        val now = android.os.SystemClock.uptimeMillis()
        if (isNav) {
            if (now - lastNavSoundMs < 65L) return
            lastNavSoundMs = now
        } else {
            if (now - lastAnySoundMs < 28L) return
        }
        lastAnySoundMs = now
        val baseVol = cfg?.soundVolume ?: 0.85f
        val userVol = prefs?.getFloat("glass.soundVolume", baseVol) ?: baseVol
        val safeVol = (userVol * 0.65f).coerceIn(0f, 0.65f)
        if (safeVol <= 0.01f) return
        val h = audioHandler
        if (h != null) {
            h.post { try { sp.play(id, safeVol, safeVol, 1, 0, 1f) } catch (_: Throwable) {} }
        } else {
            try { sp.play(id, safeVol, safeVol, 1, 0, 1f) } catch (_: Throwable) {}
        }
    }

    override fun launch(card: NativeHomeConfig.Card) {
        when (card.action) {
            "all_apps" -> { openAllApps(); return }
            "search" -> { openSearch(); return }
            "settings" -> { openSettingsScreen(); return }
            "store" -> { showStorePicks(); return }
            "folder" -> { openFolder(card); return }
            "empty_slot" -> return
        }
        // resolved on [pm], i.e. after the app list has loaded (the WebView resolves synchronously at boot)
        pm.execute { launchPackage(NativeHomeConfig.resolveForLaunch(card, installed), card.name) }
    }

    override fun persistHomeLayout(json: String) {
        prefs?.edit()?.putString(layoutKey(activeProfile), json)?.apply()
        if (loaded) {
            val config = try { NativeHomeConfig.parse(json) } catch (_: Exception) { null } ?: return
            val inFolders = config.rows.flatMap { row -> row.cards.filter { it.action == "folder" }.flatMap { it.ids } }.toHashSet()
            val order = config.rows.flatMap { row -> row.cards.filter { it.action.isEmpty() && !it.placeholder && it.id.isNotBlank() && it.id !in inFolders }.map { it.id } }
            homePins = HomePins.normalize(order, installed.keys, view?.homeAppSlotCount() ?: order.size)
            prefs?.edit()?.putString(pinsKey(activeProfile), JSONArray(homePins).toString())?.apply()
            allApps?.setPinnedIds(homePins + inFolders)
        }
    }

    override fun activeProfileName(): String = activeProfile
    override fun saveProfileTheme(dark: Boolean) { prefs?.edit()?.putBoolean(themeKey(activeProfile), dark)?.apply() }
    override fun openSettingsScreen() = openSettingsScreen("main")
    override fun openSettingsPage(kind: String) = openSettingsScreen(kind)
    override fun openWallpapersChooser() {
        openSettingsScreen("wallpaper")
        onSettingsAction("Wallpapers & Themes", "Choose Aerials, PS & Xbox Themes")
    }
    override fun openSoundPacksPage() {
        val home = view ?: return
        allApps?.visibility = View.GONE
        profileView?.visibility = View.GONE
        storeView?.visibility = View.GONE
        if (search?.isOpen == true) search?.close(restoreFocus = false)
        settingsView?.openSoundPacksDirect(home.dark)
    }
    override fun openAppStore() = launch(NativeHomeConfig.Card().apply { action = "store"; name = "App Store" })

    override fun openProfileSwitcher() {
        val home = view ?: return
        search?.close(); allApps?.visibility = View.GONE; settingsView?.visibility = View.GONE; storeView?.visibility = View.GONE
        if (home.cc.isOpen) home.closeControlCentre()
        home.setProfileSwitcherOpen(true)
        profileView?.show(readProfiles().toTypedArray(), activeProfile, home.dark)
    }

    private fun closeProfileSwitcher() { profileView?.visibility = View.GONE; view?.setProfileSwitcherOpen(false); view?.requestFocus() }
    private fun closeSettingsScreen() {
        if (settingsView?.isAerialPreview() == true) cancelAerialPreview()
        settingsView?.visibility = View.GONE
        view?.requestFocus()
    }

    private fun openSettingsScreen(kind: String) {
        val home = view ?: return
        if (settingsView?.isAerialPreview() == true) cancelAerialPreview()
        search?.close(); allApps?.visibility = View.GONE; profileView?.visibility = View.GONE; storeView?.visibility = View.GONE
        home.setProfileSwitcherOpen(false)
        if (home.cc.isOpen) home.closeControlCentre()
        settingsView?.show(home.dark, kind)
    }

    private fun onSettingsAction(category: String, option: String) {
        when {
            option.startsWith("Toggle Light") || option == "Appearance Mode" -> view?.let { it.setDark(!it.dark); settingsView?.invalidate() }
            option.startsWith("Liquid Glass Intensity") -> {
                val delta = when {
                    option.endsWith(":-1") -> -0.10f
                    option.endsWith(":+1") -> 0.10f
                    else -> 0.10f
                }
                val next = if (option == "Liquid Glass Intensity" && GlassMotion.glassIntensity >= 0.99f) 0f
                else (GlassMotion.glassIntensity + delta).coerceIn(0f, 1f)
                GlassMotion.glassIntensity = (Math.round(next * 10f) / 10f)
                prefs?.edit()?.putFloat("glass.glassIntensity", GlassMotion.glassIntensity)?.apply()
                glassSurfaces?.applyGlassIntensity(GlassMotion.glassIntensity)
                search?.applyGlassIntensity(GlassMotion.glassIntensity)
                settingsView?.invalidate()
            }
            option.startsWith("Animation Speed") -> {
                val delta = when {
                    option.endsWith(":-1") -> -0.25f
                    option.endsWith(":+1") -> 0.25f
                    else -> 0.25f
                }
                val next = if (option == "Animation Speed" && GlassMotion.speedScale >= 1.99f) 0.5f
                else (GlassMotion.speedScale + delta).coerceIn(0.5f, 2.0f)
                GlassMotion.speedScale = (Math.round(next * 4f) / 4f)
                prefs?.edit()?.putFloat("glass.animSpeed", GlassMotion.speedScale)?.apply()
                settingsView?.invalidate()
            }
            option == "Preview & Select Aerial Wallpaper" || option == "Choose Aerials & PlayStation Themes" || option == "Choose Aerials, PS & Xbox Themes" -> {
                ui.removeCallbacks(heroPreviewRunnable); ui.removeCallbacks(heroAdvanceRunnable)
                stopHeroTrailerPreview()
                videoView?.alpha = 1f
                val id = prefs?.getString("glass.bgId", AerialCatalog.ITEMS.first().id)
                previewAerialId = id
                settingsView?.beginAerialPreview(id)
                view?.setAerialPreviewMode(true)
                syncAerialPlayback(id)
            }
            option == "Toggle Hero Trailer Previews" || option == "Hero Trailer Previews" -> {
                val next = !(prefs?.getBoolean("glass.heroTrailersEnabled", true) ?: true)
                prefs?.edit()?.putBoolean("glass.heroTrailersEnabled", next)?.apply()
                if (!next) {
                    ui.removeCallbacks(heroPreviewRunnable)
                    stopHeroTrailerPreview()
                } else if (heroSlides.isNotEmpty()) {
                    showHeroSlide(heroSlideIndex)
                }
                settingsView?.invalidate()
                view?.showToast(if (next) "Hero trailer previews enabled" else "Hero trailer previews disabled (posters only)")
            }
            option == "Toggle Giant Liquid Glass Clock" || option == "Giant Liquid Glass Clock" -> {
                val next = !(prefs?.getBoolean(PREF_GIANT_CLOCK, true) ?: true)
                prefs?.edit()?.putBoolean(PREF_GIANT_CLOCK, next)?.apply()
                view?.setGiantIdleClockEnabled(next)
                settingsView?.invalidate()
                view?.showToast(if (next) "Giant Liquid Glass Clock enabled" else "Giant Liquid Glass Clock disabled")
            }
            option == "Screensaver Timeout" -> {
                val cur = prefs?.getInt("glass.idleMins", 2) ?: 2
                val next = when (cur) { 1 -> 2; 2 -> 5; 5 -> 10; 10 -> 0; else -> 1 }
                prefs?.edit()?.putInt("glass.idleMins", next)?.apply()
                settingsView?.invalidate()
                view?.showToast(if (next <= 0) "Screensaver timeout: Never" else "Screensaver timeout: $next min")
            }
            option == "Choose Local Screensaver Video" -> openScreensaverVideoPicker()
            option == "Use Aerial Wallpaper for Screensaver" || option == "Reset Screensaver to Aerial" -> {
                prefs?.edit()?.remove(PREF_IDLE_VIDEO)?.apply()
                settingsView?.invalidate()
                view?.showToast("Aerial wallpaper will play when the screensaver starts")
            }
            category == "Wallpaper" && option.startsWith("Preview:") -> {
                val id = option.removePrefix("Preview:")
                previewAerialId = id
                previewAerial(id)
            }
            category == "Wallpaper" && option.startsWith("Apply:") -> applyAerial(option.removePrefix("Apply:"))
            category == "Wallpaper" && option == "Cancel" -> cancelAerialPreview()
            option == "Glass Style" -> {
                val next = when (GlassMotion.glassStyle) {
                    "auto" -> "dark"
                    "dark" -> "light"
                    else -> "auto"
                }
                GlassMotion.glassStyle = next
                prefs?.edit()?.putString("glass.glassStyle", next)?.apply()
                view?.invalidate()
                settingsView?.invalidate()
                view?.showToast("Glass Style: ${GlassMotion.glassStyleLabel()}")
            }
            option.startsWith("SetFont:") -> {
                val fid = option.removePrefix("SetFont:")
                NativeTypography.load(assets, fid)
                prefs?.edit()?.putString("glass.fontId", NativeTypography.activeId)?.apply()
                view?.invalidate()
                settingsView?.invalidate()
                allApps?.invalidate()
                storeView?.invalidate()
                profileView?.invalidate()
                appOptionsView?.invalidate()
                view?.showToast("Font: ${NativeTypography.activeLabel()}")
            }
            option.startsWith("SetTextSize:") -> {
                val step = option.removePrefix("SetTextSize:").toIntOrNull() ?: 3
                NativeTypography.setTextSizeStep(step)
                prefs?.edit()?.putInt("glass.textSizeStep", NativeTypography.textSizeStep)?.apply()
                view?.invalidate()
                settingsView?.invalidate()
                allApps?.invalidate()
                storeView?.invalidate()
                profileView?.invalidate()
                appOptionsView?.invalidate()
            }
            option == "Bold Text" -> {
                val next = !NativeTypography.boldText
                NativeTypography.setBoldText(next)
                prefs?.edit()?.putBoolean("glass.boldText", next)?.apply()
                view?.invalidate()
                settingsView?.invalidate()
                allApps?.invalidate()
                storeView?.invalidate()
                profileView?.invalidate()
                appOptionsView?.invalidate()
                view?.showToast("Bold Text: ${if (next) "On" else "Off"}")
            }
            option == "Icon Style" -> {
                val next = when (GlassMotion.iconStyle) {
                    "auto" -> "light"
                    "light" -> "dark"
                    "dark" -> "vibrant"
                    else -> "auto"
                }
                GlassMotion.iconStyle = next
                prefs?.edit()?.putString("glass.iconStyle", next)?.apply()
                val c = cfg; val h = view
                if (c != null && h != null) pm.execute { loadInstalled(); loadCardIcons(c, h) }
                storeView?.refreshIconStyle()
                settingsView?.invalidate()
                view?.showToast("Icon Style: ${GlassMotion.iconStyleLabel()}")
            }
            option == "Reduce Transparency" -> {
                GlassMotion.reduceTransparency = !GlassMotion.reduceTransparency
                prefs?.edit()?.putBoolean("glass.reduceTransparency", GlassMotion.reduceTransparency)?.apply()
                view?.invalidate()
                settingsView?.invalidate()
                view?.showToast("Reduce Transparency: ${if (GlassMotion.reduceTransparency) "On" else "Off"}")
            }
            option == "Auto-Update Direct APKs" -> {
                val next = !(prefs?.getBoolean("glass.autoUpdateApks", true) ?: true)
                prefs?.edit()?.putBoolean("glass.autoUpdateApks", next)?.apply()
                if (next) StoreAutoUpdater.scheduleCheck(this, force = true, onToast = { msg -> ui.post { view?.showToast(msg) } })
                settingsView?.invalidate()
                view?.showToast("Auto-Update Direct APKs: ${if (next) "On" else "Off"}")
            }
            option == "TMDB API Key" -> {
                glassKeyboard?.show(
                    title = "TMDB API Key",
                    initialText = prefs?.getString("glass.tmdbKey", "") ?: "",
                    placeholder = "Enter TMDB v3 API Key…",
                    confirmButton = "save",
                    darkTheme = view?.dark ?: true,
                ) { raw ->
                    val key = raw.trim()
                    prefs?.edit()?.putString("glass.tmdbKey", key)?.apply()
                    settingsView?.invalidate()
                    if (prefs?.getBoolean("glass.tmdbEnabled", true) == true) loadTmdbHero()
                    view?.showToast(if (key.isNotEmpty()) "TMDB API Key saved" else "TMDB API Key reset to default")
                }
            }
            option == "Toggle TMDB / Top Movies Hero" || option == "Top Movies / TMDB Hero" || option == "Top Shelf Movies & Series" -> {
                val next = !(prefs?.getBoolean("glass.tmdbEnabled", true) ?: true)
                prefs?.edit()?.putBoolean("glass.tmdbEnabled", next)?.apply()
                if (next) loadTmdbHero() else {
                    ui.removeCallbacks(heroPreviewRunnable); ui.removeCallbacks(heroAdvanceRunnable)
                    stopHeroTrailerPreview()
                    view?.setHeroSlide(null, null, null, null, null)
                    heroSlides.forEach { slide -> try { slide.poster.recycle(); if (slide.backdrop !== slide.poster) slide.backdrop.recycle(); slide.logo?.recycle() } catch (_: Throwable) {} }
                    heroSlides = emptyList()
                }
                syncBackdropLayerVisibility()
                settingsView?.invalidate()
                view?.showToast(if (next) "Top Shelf Movies & Series enabled" else "Top Shelf Movies & Series disabled")
            }
            option == "Who's Watching?" || option == "Manage Profiles" || option == "Manage Profiles & Avatars" -> openProfileSwitcher()
            option == "Add New Profile" -> addProfile()
            option == "Reset Home Layout" -> {
                val edit = prefs?.edit()?.remove(layoutKey(activeProfile))?.remove(pinsKey(activeProfile))
                if (activeProfile == "Tristan") edit?.remove(PREF_LAYOUT)
                edit?.apply(); recreate()
            }
            option == "All Apps" || option == "Open All Apps Library" -> openAllApps()
            option.contains("Wi-Fi") -> openSystemSettings("wifi")
            option.startsWith("Bluetooth") -> openSystemSettings("bluetooth")
            category == "Audio" && option.startsWith("SetSoundPack:") -> {
                val packId = option.removePrefix("SetSoundPack:")
                prefs?.edit()?.putString("glass.soundPack", packId)?.apply()
                sounds?.let { sp -> worker.execute { loadUiSounds(sp); ui.postDelayed({ playOpen() }, 120L) } }
                val label = SoundPackSynthesizer.byId(packId).label
                settingsView?.invalidate()
                view?.showToast("Sound Pack: $label")
            }
            option == "UI Sound Volume" -> {
                val cur = prefs?.getFloat("glass.soundVolume", 0.85f) ?: 0.85f
                val next = when {
                    cur >= 0.95f -> 0.80f
                    cur >= 0.75f -> 0.60f
                    cur >= 0.55f -> 0.40f
                    cur >= 0.35f -> 0.20f
                    else -> 1.0f
                }
                prefs?.edit()?.putFloat("glass.soundVolume", next)?.apply()
                playClick()
                settingsView?.invalidate()
                view?.showToast("UI Sound Volume: ${(next * 100).toInt()}%")
            }
            option == "Sound Pack Theme" -> {
                val next = SoundPackSynthesizer.nextId(prefs?.getString("glass.soundPack", "ps5"))
                prefs?.edit()?.putString("glass.soundPack", next)?.apply()
                sounds?.let { sp -> worker.execute { loadUiSounds(sp); ui.postDelayed({ playOpen() }, 120L) } }
                val label = SoundPackSynthesizer.byId(next).label
                settingsView?.invalidate()
                view?.showToast("Sound Pack: $label")
            }
            option == "Sound Settings" || option == "Android Sound Settings" -> openSystemSettings("sound")
            option.startsWith("Accessibility Settings") || option.startsWith("OS-Wide DS4") -> openSystemSettings("accessibility")
            option == "Android App Settings" -> openSystemSettings("apps")
            option == "Device Information" -> openSystemSettings("device")
            option == "Date & Time" -> openSystemSettings("datetime")
            option == "Controller Shortcuts" -> {
                val svc = if (GlassControllerService.isRunning()) "OS-wide DS4 ON" else "Enable in Accessibility"
                view?.showToast("× Select · ○ Back · △ Search (Pin in All Apps) · L1 Search · R1 / Options Controls · Hold PS Sleep TV · $svc")
            }
            option == "About Glass OS" -> view?.showToast("Glass OS 2.0 · Kotlin + Rust · Android ${android.os.Build.VERSION.RELEASE}")
            option == "Volume" -> view?.showToast("Use Left / Right on Audio in Control Centre or TV remote")
        }
    }

    private fun isStreamingApp(pkg: String, label: String): Boolean {
        val s = "$pkg $label".lowercase(java.util.Locale.ROOT)
        if (s.contains("settings") || s.contains("vending") || s.contains("playgames") || s.contains("retroarch") || s.contains("music")) return false
        // Automatic Android TV detection for ANY future streaming/video app installed via Play Store or APK!
        if (android.os.Build.VERSION.SDK_INT >= 26 && pkg.isNotBlank()) {
            val isVideoCat = try {
                packageManager.getApplicationInfo(pkg, 0).category == android.content.pm.ApplicationInfo.CATEGORY_VIDEO
            } catch (_: Throwable) { false }
            if (isVideoCat) return true
        }
        return listOf(
            "netflix", "prime", "amazonvideo", "disney", "appletv", "atve", "hbo", "wbd.stream",
            "hulu", "stremio", "cloudstream", "nuvio", "crunchyroll", "plex", "jellyfin", "emby",
            "kodi", "youtube", "smarttube", "tubi", "pluto", "paramount", "peacock", "orpheon",
            "tivimate", "televizo", "sparkle", "iptv", "mubi", "shudder", "viki", "hidive",
            "stream", "video", "movie", "cinema", "anime", "vod", "tv", "show", "player", "bbc", "itvx", "dazn", "espn", "fubo", "sling",
        ).any { it in s }
    }

    /** Hides the live video TextureView while Widescreen Top Shelf Movie/Series Hero is active on a focused streaming app. */
    private fun syncBackdropLayerVisibility() {
        val home = view ?: return
        val heroShowing = !home.idleMode && settingsView?.isAerialPreview() != true &&
            heroStreamingFocused &&
            prefs?.getBoolean("glass.tmdbEnabled", true) == true && heroSlides.isNotEmpty()
        videoView?.alpha = if (heroShowing) 0f else 1f
    }

    private fun previewAerial(id: String) {
        failedAerialUrls.clear()
        val background = AerialCatalog.byId(id)
        view?.setPlayStationTheme(if (background.applyTint) background.themeColors else null)
        if (background.videoUrl == null) {
            stopAerialVideo()
            currentVideoUrl = null
            activeVideoThemeId = null
            liveVideoReadyId = null
            videoView?.visibility = View.INVISIBLE
        } else {
            videoView?.visibility = View.VISIBLE
            videoView?.alpha = 1f
            activeVideoThemeId = background.id
            if (currentVideoUrl == background.videoUrl && mediaPlayer != null && firstFrameRendered) {
                // Same underlying stream (e.g. PlayStation color-graded wave variants) — instant live preview!
                liveVideoReadyId = background.id
            } else {
                liveVideoReadyId = null
                startAerialVideo(background.videoUrl, background.id)
            }
        }
    }

    private fun syncAerialPlayback(id: String?) {
        val background = AerialCatalog.byId(id)
        view?.setPlayStationTheme(if (background.applyTint) background.themeColors else null)
        if (background.videoUrl == null) {
            if (currentVideoUrl != null || mediaPlayer != null) stopAerialVideo()
            currentVideoUrl = null
            activeVideoThemeId = null
            liveVideoReadyId = null
            videoView?.visibility = View.INVISIBLE
        } else {
            videoView?.visibility = View.VISIBLE
            activeVideoThemeId = background.id
            if (background.videoUrl != currentVideoUrl || mediaPlayer == null) {
                liveVideoReadyId = null
                startAerialVideo(background.videoUrl, background.id)
            } else if (firstFrameRendered) {
                liveVideoReadyId = background.id
            }
        }
    }

    private fun cancelAerialPreview() {
        val selectedId = prefs?.getString("glass.bgId", AerialCatalog.ITEMS.first().id) ?: AerialCatalog.ITEMS.first().id
        settingsView?.endAerialPreview()
        previewAerialId = null
        view?.setAerialPreviewMode(false)
        syncAerialPlayback(selectedId)
        syncBackdropLayerVisibility()
    }

    private fun applyAerial(id: String) {
        val selected = AerialCatalog.byId(id)
        prefs?.edit()?.putString("glass.bgId", selected.id)?.apply()
        failedAerialUrls.clear()
        settingsView?.endAerialPreview()
        previewAerialId = null
        view?.setAerialPreviewMode(false)
        previewAerial(selected.id)
        syncBackdropLayerVisibility()
        settingsView?.show(view?.dark ?: true, "display")
        view?.showToast("Wallpaper selected: ${selected.title}")
    }

    private fun openSystemSettings(kind: String) {
        closeSettingsScreen()
        val launcher = settings ?: return
        pm.execute { if (!launcher.open(kind)) ui.post { view?.showToast("That settings page is not available on this box.") } }
    }

    private fun renameProfile(oldName: String) {
        glassKeyboard?.show(
            title = "Rename Profile",
            initialText = oldName,
            placeholder = "Profile name…",
            confirmButton = "save",
            darkTheme = view?.dark ?: true,
        ) { raw ->
            val nextName = raw.trim().take(20)
            if (nextName.isBlank() || nextName == oldName) return@show
            val list = readProfiles().toMutableList()
            val idx = list.indexOf(oldName)
            if (idx < 0 || nextName in list) { view?.showToast("Profile name unavailable"); return@show }
            list[idx] = nextName
            val edit = prefs?.edit()?.putString(PREF_PROFILES, JSONArray(list).toString())
            prefs?.getString(layoutKey(oldName), null)?.let { edit?.putString(layoutKey(nextName), it)?.remove(layoutKey(oldName)) }
            prefs?.getString(pinsKey(oldName), null)?.let { edit?.putString(pinsKey(nextName), it)?.remove(pinsKey(oldName)) }
            if (prefs?.contains(themeKey(oldName)) == true) {
                edit?.putBoolean(themeKey(nextName), prefs?.getBoolean(themeKey(oldName), true) ?: true)?.remove(themeKey(oldName))
            }
            if (activeProfile == oldName) {
                activeProfile = nextName
                edit?.putString(PREF_ACTIVE_PROFILE, nextName)
                view?.syncProfileName(nextName)
            }
            edit?.apply()
            ProfileAvatars.renameProfile(prefs, oldName, nextName)
            profileView?.show(list.toTypedArray(), activeProfile, view?.dark ?: true)
            view?.showToast("Renamed to $nextName")
        }
    }

    private fun readProfiles(): List<String> {
        val raw = prefs?.getString(PREF_PROFILES, null) ?: return listOf("Tristan", "Guest")
        return try {
            val values = JSONArray(raw)
            (0 until values.length()).map { values.getString(it) }.filter { it.isNotBlank() }.distinct().take(4).ifEmpty { listOf("Tristan") }
        } catch (_: Exception) { listOf("Tristan", "Guest") }
    }

    private fun selectProfile(name: String) {
        if (name == activeProfile) { closeProfileSwitcher(); return }
        val old = activeProfile
        val edit = prefs?.edit()?.putString(PREF_ACTIVE_PROFILE, name)
        if (prefs?.contains(layoutKey(name)) != true) {
            val saved = prefs?.getString(layoutKey(old), null) ?: prefs?.getString(PREF_LAYOUT, null)
            if (saved != null) edit?.putString(layoutKey(name), saved)
        }
        edit?.apply(); recreate()
    }

    private fun addProfile() {
        val profiles = readProfiles().toMutableList()
        if (profiles.size >= 4) { view?.showToast("Up to four profiles are supported"); return }
        val name = "Guest ${profiles.count { it.startsWith("Guest") } + 1}"
        profiles.add(name)
        prefs?.edit()?.putString(PREF_PROFILES, JSONArray(profiles).toString())?.apply()
        selectProfile(name)
    }

    private fun layoutKey(profile: String) = "layout.profile.$profile"
    private fun pinsKey(profile: String) = "home.pins.profile.$profile"
    private fun recentKey(profile: String) = "recent.profile.$profile"
    private fun themeKey(profile: String) = "theme.profile.$profile"

    private fun resolveHomePins(snapshot: Map<String, String>, firstRunApps: List<String>): List<String> {
        val config = cfg ?: return emptyList()
        val capacity = config.rows.sumOf { row -> row.cards.count { it.action.isEmpty() || it.action == "empty_slot" } }
        val key = pinsKey(activeProfile)
        val saved = prefs?.getString(key, null)
        val firstRunCount = minOf(6, capacity)
        val candidates = if (saved != null) {
            try { val array = JSONArray(saved); (0 until array.length()).map { array.optString(it) } } catch (_: Exception) { emptyList() }
        } else firstRunApps.take(firstRunCount)
        val pins = HomePins.normalize(candidates, snapshot.keys, capacity)
        if (saved == null || pins != candidates) prefs?.edit()?.putString(key, JSONArray(pins).toString())?.apply()
        return pins
    }

    private fun handlePs5AppOption(action: String, pkg: String, label: String) {
        when (action) {
            "open" -> {
                val card = view?.focusedCard()
                if (card != null && card.action == "folder") openFolder(card)
                else launchApp(pkg, label)
            }
            "move" -> view?.startEditFromOptions()
            "folder" -> {
                val msg = view?.createNewFolderForFocusedApp(pkg)
                if (msg != null) view?.showToast(msg)
            }
            "icon_style", "icon_style:prev" -> {
                val styleLabel = GlassMotion.cycleAppIconStyle(pkg, reverse = action.endsWith(":prev"))
                prefs?.edit()?.putString("glass.appIconStyles", GlassMotion.saveAppIconStylesJson())?.apply()
                refreshSingleAppIcon(pkg, label)
                storeView?.refreshIconStyle()
                view?.showToast("$label Icon: $styleLabel")
            }
            "pin" -> {
                val app = appCatalog.firstOrNull { it.packageName == pkg }
                if (app != null) toggleHomePin(app)
            }
            "info" -> {
                try {
                    startActivity(
                        Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:$pkg"))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                } catch (_: Throwable) { view?.showToast("Cannot open App Info") }
            }
            "uninstall" -> {
                try {
                    @Suppress("DEPRECATION")
                    startActivity(
                        Intent(Intent.ACTION_DELETE, android.net.Uri.parse("package:$pkg"))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                } catch (_: Throwable) { view?.showToast("Cannot uninstall system app") }
            }
        }
    }

    private fun refreshSingleAppIcon(pkg: String, label: String) {
        val home = view ?: return
        val config = cfg ?: return
        GlassExecutors.io.execute {
            val pkgStyle = GlassMotion.iconStyleFor(pkg)
            val forceStyled = pkgStyle == "dark" || pkgStyle == "light" || GlassMotion.hasAppIconStyleOverride(pkg)
            val nativeBanner = if (!forceStyled) loadTvBanner(pkg, 512, 288, NativeHomeView.TILE_R) else null
            val logo = if (nativeBanner == null) {
                apps?.dashboardLogoPng(label, darkBackground = (pkgStyle != "light"))?.let { NativeArt.decodeBytes(it, 256, 256) }
            } else null
            val newBanner = nativeBanner ?: apps?.buildAppleTvBanner(pkg, label, 512, 288, logo)
            logo?.recycle()
            if (newBanner != null) {
                ui.post {
                    for (ri in config.rows.indices) for (ci in config.rows[ri].cards.indices) {
                        val card = config.rows[ri].cards[ci]
                        if (card.action.isEmpty() && card.id == pkg) {
                            home.cardBanner[ri][ci] = newBanner
                            home.cardLogoDark[ri][ci] = null
                            home.cardLogoLight[ri][ci] = null
                        }
                    }
                    appCatalog = appCatalog.map { cur ->
                        if (cur.packageName == pkg) cur.copy(banner = newBanner) else cur
                    }
                    allApps?.setApps(appCatalog)
                    home.invalidate()
                }
            }
        }
    }

    private fun folderMemberIds(): Set<String> {
        val c = cfg ?: return emptySet()
        val out = HashSet<String>()
        for (row in c.rows) for (card in row.cards) {
            if (card.action == "folder") out.addAll(card.ids)
        }
        return out
    }

    private fun allDockPinnedIds(): Set<String> {
        val c = cfg ?: return emptySet()
        val out = HashSet<String>()
        for (row in c.rows) for (card in row.cards) {
            if (card.action == "folder") out.addAll(card.ids)
            else if (card.action.isEmpty() && !card.placeholder && card.id.isNotBlank()) out.add(card.id)
        }
        return out
    }

    private fun standaloneDockIds(): List<String> {
        val c = cfg ?: return emptyList()
        val out = ArrayList<String>()
        val inFolders = folderMemberIds()
        for (row in c.rows) for (card in row.cards) {
            if (card.action.isEmpty() && !card.placeholder && card.id.isNotBlank() && card.id !in inFolders) {
                out.add(card.id)
            }
        }
        return out
    }

    private fun applyHomePins() {
        if (!homeArtworkReady) return
        val home = view ?: return
        val config = cfg ?: return
        val inFolders = folderMemberIds()
        val byPkg = appCatalog.associateBy { it.packageName }
        val ordered = homePins.filter { it !in inFolders }.mapNotNull { byPkg[it] }
        home.setPinnedApps(ordered)
        val actualStandalone = standaloneDockIds()
        homePins = actualStandalone
        prefs?.edit()
            ?.putString(pinsKey(activeProfile), JSONArray(actualStandalone).toString())
            ?.putString(layoutKey(activeProfile), NativeHomeConfig.encode(config))
            ?.apply()
        allApps?.setPinnedIds(allDockPinnedIds())
        if (!pm.isShutdown) pm.execute { try { loadCardIcons(config, home) } catch (t: Throwable) { Log.w(TAG, "pinned home icons", t) } }
    }

    private fun toggleHomePin(app: AllAppsView.App): Boolean {
        val folderCard = cfg?.rows?.asSequence()
            ?.flatMap { it.cards.asSequence() }
            ?.firstOrNull { it.action == "folder" && app.packageName in it.ids }
        if (folderCard != null) {
            view?.removeAppFromFolder(folderCard, app.packageName)
            homePins = standaloneDockIds().filterNot { it == app.packageName }
            prefs?.edit()?.putString(pinsKey(activeProfile), JSONArray(homePins).toString())?.apply()
            allApps?.setPinnedIds(allDockPinnedIds())
            applyHomePins()
            view?.showToast("${app.label} removed from Home")
            return false
        }
        val current = standaloneDockIds()
        val next = HomePins.toggle(current, app.packageName, installed.keys, view?.homeAppSlotCount() ?: 0)
        if (next == null) {
            if (app.packageName !in current) view?.showToast("Home is full. Unpin an app first.")
            val pinnedNow = app.packageName in allDockPinnedIds()
            allApps?.setPinnedIds(allDockPinnedIds())
            return pinnedNow
        }
        homePins = next
        prefs?.edit()?.putString(pinsKey(activeProfile), JSONArray(next).toString())?.apply()
        applyHomePins()
        val pinnedNow = app.packageName in allDockPinnedIds()
        allApps?.setPinnedIds(allDockPinnedIds())
        view?.showToast(if (pinnedNow) "${app.label} pinned to Home" else "${app.label} removed from Home")
        return pinnedNow
    }

    private fun normalizeHomeConfig(config: NativeHomeConfig) {
        var changed = false
        for (row in config.rows) for (card in row.cards) {
            if (card.action in setOf("all_apps", "store", "settings", "search")) {
                card.name = ""; card.id = ""; card.match = ""; card.icon = ""; card.dark = ""
                card.ids.clear(); card.action = "empty_slot"; card.placeholder = true; card.useAppIcon = false
                changed = true
            }
        }
        if (changed) persistHomeLayout(NativeHomeConfig.encode(config))
    }

    private fun openFolder(folder: NativeHomeConfig.Card) {
        val fv = folderView ?: return
        val members = folder.ids.mapNotNull { id ->
            val app = appCatalog.firstOrNull { it.packageName == id }
            val label = app?.label ?: installed[id] ?: return@mapNotNull null
            TvOsFolderView.Member(id, label, app?.banner, app?.icon)
        }
        val (ox, oy) = view?.focusedTileCenter() ?: (960f to 840f)
        fv.show(folder, members, view?.dark ?: true, ox, oy)
    }

    private fun showRenameFolderDialog(card: NativeHomeConfig.Card) {
        glassKeyboard?.show(
            title = "Rename Folder",
            initialText = card.name.ifBlank { "Folder" },
            placeholder = "Folder name…",
            confirmButton = "save",
            darkTheme = view?.dark ?: true,
        ) { raw ->
            val name = raw.trim().ifBlank { "Folder" }
            view?.renameFolder(card, name)
            folderView?.updateTitle(name)
        }
    }

    private fun showStorePicks() {
        val home = view ?: return
        if (search?.isOpen == true) search?.close()
        allApps?.visibility = View.GONE
        settingsView?.visibility = View.GONE
        profileView?.visibility = View.GONE
        storeView?.visibility = View.GONE
        if (home.cc.isOpen) home.closeControlCentre()
        storeView?.show(home.dark, installed.keys)
        home.invalidate()
    }

    private fun closeStore() {
        storeView?.visibility = View.GONE
        view?.invalidate()
        view?.requestFocus()
    }

    private fun loadTmdbHero() {
        val key = prefs?.getString("glass.tmdbKey", null)?.takeIf { it.isNotBlank() } ?: DEFAULT_TMDB_KEY
        worker.execute {
            val slides = TmdbHero.fetchTrending(key)
            ui.post {
                if (slides.isNotEmpty()) {
                    heroSlides.forEach { old -> if (slides.none { it.poster === old.poster }) { old.poster.recycle(); if (old.backdrop !== old.poster) old.backdrop.recycle(); old.logo?.recycle() } }
                    heroSlides = slides
                    heroSlideIndex = 0
                    showHeroSlide(0)
                } else view?.showToast("Could not reach movie feed — check Wi-Fi")
            }
        }
    }

    private fun showHeroSlide(index: Int) {
        if (heroSlides.isEmpty()) return
        ui.removeCallbacks(heroPreviewRunnable)
        ui.removeCallbacks(heroAdvanceRunnable)
        stopHeroTrailerPreview()
        heroSlideIndex = index.mod(heroSlides.size)
        val slide = heroSlides[heroSlideIndex]
        view?.setHeroSlide(slide.title, slide.subtitle, slide.poster, slide.backdrop, slide.logo)
        syncBackdropLayerVisibility()
        // Give the featured title room to breathe before a muted preview begins.
        if (!slide.trailerUrl.isNullOrBlank()) ui.postDelayed(heroPreviewRunnable, HERO_TRAILER_LINGER_MS)
        ui.postDelayed(heroAdvanceRunnable, HERO_SLIDE_DURATION_MS)
    }

    private fun advanceHeroSlide() {
        if (view?.idleMode == true || heroSlides.isEmpty()) return
        showHeroSlide(heroSlideIndex + 1)
    }

    private fun startHeroTrailerPreview() {
        if (prefs?.getBoolean("glass.heroTrailersEnabled", true) != true) return
        if (view?.idleMode == true || settingsView?.isOpen() == true || search?.isOpen == true || heroVideoSurface == null || heroSlides.isEmpty()) return
        val url = heroSlides[heroSlideIndex].trailerUrl ?: return
        stopHeroTrailerPreview()
        val generation = ++heroGeneration
        val player = ExoPlayer.Builder(this).build().apply { volume = 0f }
        heroPlayer = player
        player.addListener(object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                fitHeroTexture(videoSize)
            }
            override fun onPlaybackStateChanged(state: Int) {
                if (generation != heroGeneration || heroPlayer !== player) return
                if (state == Player.STATE_READY) {
                    heroVideoView?.visibility = View.VISIBLE
                    view?.setHeroTrailerActive(true)
                    heroVideoView?.animate()?.alpha(1f)?.setDuration(850L)?.start()
                }
            }
            override fun onPlayerError(error: PlaybackException) {
                if (generation == heroGeneration && heroPlayer === player) stopHeroTrailerPreview()
            }
        })
        try {
            player.setVideoSurface(heroVideoSurface)
            player.setMediaItem(MediaItem.fromUri(url))
            player.prepare()
            player.playWhenReady = true
        } catch (t: Throwable) {
            Log.w(TAG, "Hero trailer preview failed", t)
            stopHeroTrailerPreview()
        }
    }

    private fun stopHeroTrailerPreview() {
        heroGeneration++
        heroVideoView?.animate()?.cancel()
        heroVideoView?.alpha = 0f
        view?.setHeroTrailerActive(false)
        val old = heroPlayer
        heroPlayer = null
        try { old?.release() } catch (_: Throwable) {}
    }

    /** Preserve the trailer's aspect ratio and center-crop it into the television's full-screen hero surface. */
    private fun fitHeroTexture(video: VideoSize) {
        val texture = heroVideoView ?: return
        if (video.width <= 0 || video.height <= 0 || texture.width <= 0 || texture.height <= 0) return
        val sourceAspect = video.width * video.pixelWidthHeightRatio / video.height
        val targetAspect = texture.width.toFloat() / texture.height
        val sx = if (sourceAspect > targetAspect) sourceAspect / targetAspect else 1f
        val sy = if (sourceAspect < targetAspect) targetAspect / sourceAspect else 1f
        texture.setTransform(Matrix().apply { setScale(sx, sy, texture.width / 2f, texture.height / 2f) })
    }

    private fun cachedThemeFile(url: String): java.io.File {
        val dir = java.io.File(cacheDir, "themes").apply { mkdirs() }
        return java.io.File(dir, "${url.hashCode().toUInt().toString(16)}.mp4")
    }

    private fun ensureThemeCacheFactory(): androidx.media3.datasource.cache.CacheDataSource.Factory {
        themeCacheFactory?.let { return it }
        val cacheDirFile = java.io.File(cacheDir, "exo_theme_cache").apply { mkdirs() }
        val evictor = androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor(80L * 1024L * 1024L)
        val db = androidx.media3.database.StandaloneDatabaseProvider(this)
        val cache = androidx.media3.datasource.cache.SimpleCache(cacheDirFile, evictor, db)
        themeMediaCache = cache
        val httpFactory = androidx.media3.datasource.DefaultHttpDataSource.Factory()
            .setConnectTimeoutMs(5000)
            .setReadTimeoutMs(8000)
            .setAllowCrossProtocolRedirects(true)
        val upstream = androidx.media3.datasource.DefaultDataSource.Factory(this, httpFactory)
        return androidx.media3.datasource.cache.CacheDataSource.Factory()
            .setCache(cache)
            .setUpstreamDataSourceFactory(upstream)
            .setFlags(androidx.media3.datasource.cache.CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
            .also { themeCacheFactory = it }
    }

    /** Warms the opening ~1.5 MB of all 9 visible grid theme streams into SimpleCache so hovering them plays instantly. */
    private fun prefetchThemeVideos(urls: List<String>) {
        if (themePrefetchExec.isShutdown) return
        val factory = try { ensureThemeCacheFactory() } catch (_: Throwable) { return }
        for (url in urls.take(9)) {
            if (!url.startsWith("http") || !prefetchedThemeUrls.add(url)) continue
            themePrefetchExec.execute {
                try {
                    val ds = factory.createDataSource()
                    val spec = androidx.media3.datasource.DataSpec.Builder()
                        .setUri(android.net.Uri.parse(url))
                        .setPosition(0L)
                        .setLength(1536L * 1024L)
                        .build()
                    androidx.media3.datasource.cache.CacheWriter(ds, spec, null, null).cache()
                } catch (_: Throwable) {
                    prefetchedThemeUrls.remove(url)
                }
            }
        }
    }

    private fun startAerialVideo(url: String, themeId: String? = activeVideoThemeId) {
        currentVideoUrl = url
        activeVideoThemeId = themeId
        firstFrameRendered = false
        surfaceFramesSinceFirstFrame = 0
        liveVideoReadyId = null
        val surf = videoSurface ?: return
        val generation = ++videoGeneration
        val localCache = if (!AerialCatalog.isAllowedAppleUrl(url) && url.startsWith("http")) cachedThemeFile(url) else null
        val playUri = if (localCache != null && localCache.exists() && localCache.length() > 32_768L) {
            android.net.Uri.fromFile(localCache)
        } else {
            if (localCache != null) {
                worker.execute {
                    val tmp = java.io.File(localCache.parentFile, "${localCache.name}.part")
                    try {
                        val c = (java.net.URL(url).openConnection() as java.net.HttpURLConnection).apply {
                            connectTimeout = 8000; readTimeout = 15000; instanceFollowRedirects = true
                        }
                        if (c.responseCode in 200..299 && c.contentLengthLong in 1L..28_000_000L) {
                            c.inputStream.use { inp -> tmp.outputStream().use { out -> inp.copyTo(out) } }
                            if (tmp.length() > 32_768L) tmp.renameTo(localCache) else tmp.delete()
                        }
                        c.disconnect()
                    } catch (_: Throwable) { tmp.delete() }
                }
            }
            android.net.Uri.parse(url)
        }
        try {
            // Reuse persistent ExoPlayer + SimpleCache so hardware MediaCodec stays warm across theme switches!
            val existing = mediaPlayer
            val player = if (existing != null) {
                existing
            } else {
                val loadControl = androidx.media3.exoplayer.DefaultLoadControl.Builder()
                    .setBufferDurationsMs(4_000, 16_000, 50, 200)
                    .build()
                val mediaSourceFactory = try {
                    androidx.media3.exoplayer.source.DefaultMediaSourceFactory(ensureThemeCacheFactory())
                } catch (_: Throwable) {
                    androidx.media3.exoplayer.source.DefaultMediaSourceFactory(this)
                }
                ExoPlayer.Builder(this)
                    .setLoadControl(loadControl)
                    .setMediaSourceFactory(mediaSourceFactory)
                    .build()
                    .apply {
                        volume = 0f
                        repeatMode = Player.REPEAT_MODE_ONE
                        addListener(object : Player.Listener {
                            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                                if (mediaPlayer === this@apply) {
                                    firstFrameRendered = false
                                    surfaceFramesSinceFirstFrame = 0
                                    liveVideoReadyId = null
                                }
                            }
                            override fun onRenderedFirstFrame() {
                                if (mediaPlayer === this@apply) {
                                    val renderedId = currentMediaItem?.mediaId
                                    if (renderedId != null && renderedId == activeVideoThemeId) {
                                        firstFrameRendered = true
                                        surfaceFramesSinceFirstFrame = 0
                                        view?.setVideoActive(true)
                                    }
                                }
                            }
                            override fun onPlaybackStateChanged(state: Int) {
                                if (mediaPlayer === this@apply && state == Player.STATE_READY) {
                                    try { play(); view?.setVideoActive(true) } catch (_: Throwable) { stopAerialVideo() }
                                }
                            }
                            override fun onPlayerError(error: PlaybackException) {
                                if (mediaPlayer === this@apply) {
                                    val failedUrl = currentVideoUrl
                                    firstFrameRendered = false
                                    liveVideoReadyId = null
                                    stopAerialVideo()
                                    if (failedUrl != null && AerialCatalog.isAllowedAppleUrl(failedUrl)) {
                                        failedAerialUrls.add(failedUrl)
                                        val compatible = AerialCatalog.compatibleFallback(failedAerialUrls)
                                        if (compatible != null) {
                                            Log.w(TAG, "Aerial playback failed; trying compatible Apple aerial")
                                            startAerialVideo(compatible, activeVideoThemeId)
                                        } else restoreIdleVideoFallback()
                                    } else restoreIdleVideoFallback()
                                }
                            }
                        })
                    }.also { mediaPlayer = it }
            }
            if (generation != videoGeneration) return
            player.setVideoSurface(surf)
            player.setMediaItem(MediaItem.Builder().setMediaId(themeId ?: url).setUri(playUri).build())
            player.prepare()
            player.playWhenReady = true
        } catch (t: Throwable) {
            if (generation == videoGeneration) {
                stopAerialVideo()
                if (AerialCatalog.isAllowedAppleUrl(url)) {
                    failedAerialUrls.add(url)
                    val compatible = AerialCatalog.compatibleFallback(failedAerialUrls)
                    if (compatible != null) startAerialVideo(compatible, activeVideoThemeId) else restoreIdleVideoFallback()
                } else restoreIdleVideoFallback()
            }
        }
    }

    private fun stopAerialVideo() {
        videoGeneration++
        firstFrameRendered = false
        liveVideoReadyId = null
        val oldPlayer = mediaPlayer
        mediaPlayer = null
        try { oldPlayer?.release() } catch (_: Throwable) {}
        view?.setVideoActive(false)
    }

    private fun restoreIdleVideoFallback() {
        if (!idleVideoOverride || view?.idleMode != true) return
        idleVideoOverride = false
        syncAerialPlayback(prefs?.getString("glass.bgId", AerialCatalog.ITEMS.first().id))
    }

    private fun resetIdleTimer() {
        ui.removeCallbacks(idleRunnable)
        if (probe == null) ui.postDelayed(idleRunnable, 5L * 60_000L)
    }

    private fun enterIdleScreensaver() {
        val home = view ?: return
        ui.removeCallbacks(heroPreviewRunnable); ui.removeCallbacks(heroAdvanceRunnable)
        stopHeroTrailerPreview()
        home.setIdle(true)
        videoView?.alpha = 1f
        val custom = prefs?.getString(PREF_IDLE_VIDEO, null)?.takeIf { it.isNotBlank() }
        val uri = custom ?: AerialCatalog.byId(prefs?.getString("glass.bgId", "aerial_cali")).videoUrl ?: return
        idleVideoOverride = custom != null
        if (uri != currentVideoUrl || mediaPlayer == null) startAerialVideo(uri)
    }

    private fun leaveIdleScreensaver() {
        val home = view ?: return
        if (!home.idleMode) return
        home.setIdle(false)
        if (idleVideoOverride) {
            idleVideoOverride = false
            val selected = prefs?.getString("glass.bgId", AerialCatalog.ITEMS.first().id)
            syncAerialPlayback(selected)
        }
        stopHeroTrailerPreview()
        if (prefs?.getBoolean("glass.tmdbEnabled", true) == true && heroSlides.isNotEmpty()) showHeroSlide(heroSlideIndex)
        syncBackdropLayerVisibility()
    }

    private fun openScreensaverVideoPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "video/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("video/mp4", "video/quicktime"))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        try { startActivityForResult(intent, REQUEST_IDLE_VIDEO) }
        catch (_: Throwable) { openMediaStoreScreensaverPicker() }
    }

    private fun openMediaStoreScreensaverPicker() {
        if (checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE), REQUEST_IDLE_VIDEO_STORAGE)
            return
        }
        view?.showToast("Looking for local MP4 and MOV videos…")
        worker.execute {
            val videos = mutableListOf<Pair<Uri, String>>()
            try {
                val collection = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                val projection = arrayOf(
                    MediaStore.Video.Media._ID,
                    MediaStore.Video.Media.DISPLAY_NAME,
                    MediaStore.Video.Media.MIME_TYPE,
                    MediaStore.Video.Media.DURATION
                )
                contentResolver.query(collection, projection, null, null, "${MediaStore.Video.Media.DATE_ADDED} DESC")?.use { cursor ->
                    val idColumn = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
                    val nameColumn = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
                    val mimeColumn = cursor.getColumnIndex(MediaStore.Video.Media.MIME_TYPE)
                    val durationColumn = cursor.getColumnIndex(MediaStore.Video.Media.DURATION)
                    while (cursor.moveToNext() && videos.size < MAX_IDLE_VIDEO_CHOICES) {
                        val name = cursor.getString(nameColumn).orEmpty()
                        val mime = if (mimeColumn >= 0) cursor.getString(mimeColumn).orEmpty().lowercase(java.util.Locale.ROOT) else ""
                        val lowerName = name.lowercase(java.util.Locale.ROOT)
                        if (!lowerName.endsWith(".mp4") && !lowerName.endsWith(".mov") && mime != "video/mp4" && mime != "video/quicktime") continue
                        val id = cursor.getLong(idColumn)
                        val durationMs = if (durationColumn >= 0) cursor.getLong(durationColumn).coerceAtLeast(0L) else 0L
                        val duration = if (durationMs > 0L) " · ${formatVideoDuration(durationMs)}" else ""
                        videos.add(Uri.withAppendedPath(collection, id.toString()) to "$name$duration")
                    }
                }
            } catch (t: Throwable) {
                Log.w(TAG, "local screensaver video scan failed", t)
            }
            ui.post {
                if (videos.isEmpty()) {
                    view?.showToast("No local MP4 or MOV videos found")
                    return@post
                }
                AlertDialog.Builder(this)
                    .setTitle("Choose Screensaver Video")
                    .setItems(videos.map { it.second }.toTypedArray()) { _, index -> saveScreensaverVideo(videos[index].first) }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
        }
    }

    private fun saveScreensaverVideo(uri: Uri) {
        prefs?.edit()?.putString(PREF_IDLE_VIDEO, uri.toString())?.apply()
        view?.showToast("Screensaver video saved")
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_IDLE_VIDEO || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        val name = try {
            contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        } catch (_: Throwable) { null }.orEmpty().lowercase(java.util.Locale.ROOT)
        val mime = try { contentResolver.getType(uri)?.lowercase(java.util.Locale.ROOT) } catch (_: Throwable) { null }
        val supported = name.endsWith(".mp4") || name.endsWith(".mov") || mime == "video/mp4" || mime == "video/quicktime"
        if (!supported) { view?.showToast("Choose an MP4 or MOV video"); return }
        try {
            val flags = data.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION
            contentResolver.takePersistableUriPermission(uri, flags)
        } catch (_: Throwable) {
            // Some providers grant a durable document URI without exposing persistable-permission support.
        }
        prefs?.edit()?.putString(PREF_IDLE_VIDEO, uri.toString())?.apply()
        view?.showToast("Screensaver video saved")
    }

    private fun openAllApps() {
        val drawer = allApps ?: return
        val home = view ?: return
        if (search?.isOpen == true) search?.close()
        settingsView?.visibility = View.GONE
        profileView?.visibility = View.GONE
        storeView?.visibility = View.GONE
        if (home.cc.isOpen) home.closeControlCentre()
        drawer.setPinnedIds(allDockPinnedIds())
        drawer.show(home.dark)
        home.invalidate()
    }

    private fun closeAllApps() {
        allApps?.visibility = View.GONE
        view?.invalidate()
        view?.requestFocus()
    }

    override fun launchRecent() {
        val rec = recent ?: return
        pm.execute {
            val c = cfg
            val name = if (c != null) HomeRecents.displayName(rec, c.rows.flatMap { it.cards }, installed) else rec.name
            launchPackage(rec.id, name)
        }
    }

    /** Header Search button, the Control Centre's Search tile: the native Search overlay (docs/nativeui/SEARCH.md). */
    override fun openSearch() {
        val v = view ?: return
        val s = search ?: return
        if (s.isOpen) return
        ui.removeCallbacks(heroPreviewRunnable)
        stopHeroTrailerPreview()
        if (v.cc.isOpen) v.closeControlCentre()
        s.setBackdrops(v.blurLight, v.blurDark)
        s.setDark(v.dark)
        v.setSearchOpen(true)
        s.open()
        v.invalidate()
    }

    // ---- Search (NativeSearchView) ----
    private var search: NativeSearchView? = null
    private var glassSurfaces: NativeGlassSurfaces? = null
    private val searchExec: ExecutorService = Executors.newSingleThreadExecutor()
    @Volatile private var sKeys: Array<IntArray> = emptyArray()   // KeyKind.ordinal -> SoundPool ids (a few variants each, glass.js mkKeyPool)
    private val keyRandom = java.util.Random()

    /**
     * Runs on [searchExec]; the fields are read at call time. Both facts throw on failure (not ready, PackageManager error) so
     * SearchEngine applies the fact policy instead of caching a swallowed error as "no apps" / "no such settings page".
     */
    private val searchFacts = NativeSearchFacts({ apps!!.installedAppsJsonOrThrow() }) { kind -> settings!!.hasOrThrow(kind) }

    /** Runs on [pm]. */
    private fun searchIcon(pkg: String, size: Int): Bitmap? {
        val png = apps?.iconPng(pkg) ?: return null
        return NativeArt.decodeBytes(png, size, size)
    }

    private val searchHost = object : SearchHost {
        override fun launchApp(id: String, name: String) = this@NativeHomeActivity.launchApp(id, name)
        override fun openSettings(kind: String) = this@NativeHomeActivity.openSettings(kind)
        override fun toggleTheme(): Boolean {
            val v = view ?: return false
            v.setDark(!v.dark); search?.setDark(v.dark)
            return v.dark
        }
        override fun openControlCentre(focusVolume: Boolean) { view?.openControlCentre(focusVolume) }
        override fun toast(text: String) { view?.showToast(text) }
        override fun playNav() = this@NativeHomeActivity.playNav()
        override fun playClick() = this@NativeHomeActivity.playClick()
        override fun playKey(kind: KeyKind) {
            val ids = sKeys.getOrNull(kind.ordinal) ?: return
            if (ids.isEmpty()) return
            val sp = sounds ?: return
            val vol = cfg?.keyVolume ?: return
            sp.play(ids[keyRandom.nextInt(ids.size)], vol, vol, 1, 0, 1f)
        }
        override fun onSearchClosed(restoreFocus: Boolean) { view?.setSearchOpen(false); view?.requestFocus() }
    }

    /**
     * glass.js G.launch(): click sound is the caller's; a successful launch is recorded in Recently Used, a failed one
     * toasts "<name> is not installed on this box." Search results should come through here too so they are recorded.
     */
    fun launchApp(pkg: String, name: String) { pm.execute { launchPackage(pkg, name) } }

    private fun launchPackage(pkg: String?, name: String) {
        if (pkg.isNullOrEmpty() || apps?.launch(pkg) != true) { ui.post { view?.showToast("$name is not installed on this box.") }; return }
        recordLaunch(pkg, name)
    }

    /** startActivity is a binder round trip into system_server, so it runs on [pm] like app launches (the Control Centre uses its worker). */
    override fun openSettings(kind: String) {
        openSettingsScreen(kind)
    }

    override fun controlCentreAction(id: String, delta: Int) { cc?.handle(id, delta) }

    // ---- Control Centre hooks (ControlCentreController) ----
    private var cc: ControlCentreController? = null
    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, perms, results)
        cc?.onPermissionResult()
        if (code == REQUEST_IDLE_VIDEO_STORAGE) {
            if (results.firstOrNull() == PackageManager.PERMISSION_GRANTED) openMediaStoreScreensaverPicker()
            else view?.showToast("Allow media access to browse local screensaver videos")
        }
    }

    override fun exitPrototype() { if (!asHome) finish() }

    /** Index 0 light, 1 dark: that wallpaper's decode is queued on [worker]. UI thread only. */
    private val wallLoading = BooleanArray(2)

    /**
     * A theme's full-size wallpaper, or null. theme.js:11: a dark wallpaper that fails to decode falls back to the light
     * one at brightness .4 / saturation .8. [mutable] lets NativeArt.shaded bake the shade in place. Worker thread.
     */
    private fun wall(cfg: NativeHomeConfig, isDark: Boolean, mutable: Boolean): Bitmap? {
        // Old profiles can still contain the mountain artwork paths. Never use them: the visual backdrop is the
        // selected Apple Aerial video; if streaming fails, keep a dark neutral canvas instead of stale static art.
        return null
    }

    /** NativeHomeView keeps only the on-screen theme's wallpaper; a theme flip decodes the other one again here. */
    override fun wallpaperNeeded(dark: Boolean): Boolean {
        val c = cfg ?: return false
        val v = view ?: return false
        val i = if (dark) 1 else 0
        if (wallLoading[i]) return true
        try {
            worker.execute {
                Trace.beginSection("Glass:nativeWallpaper")
                val bm = try { wall(c, dark, true)?.let { NativeArt.shaded(it) } } catch (t: Throwable) { Log.e(TAG, "wallpaper", t); null } finally { Trace.endSection() }
                ui.post { wallLoading[i] = false; v.wallpaperLoaded(dark, bm) }
            }
        } catch (e: java.util.concurrent.RejectedExecutionException) { return false }
        wallLoading[i] = true
        return true
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val volumeKey = e.keyCode == KeyEvent.KEYCODE_VOLUME_UP || e.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || e.keyCode == KeyEvent.KEYCODE_VOLUME_MUTE
        resetIdleTimer()
        if (view?.idleMode == true) {
            if (e.action == KeyEvent.ACTION_DOWN) leaveIdleScreensaver()
            return true
        }
        if (e.action == KeyEvent.ACTION_DOWN && volumeKey) cc?.onVolumeKey()
        val kb = glassKeyboard
        if (kb != null && kb.isOpen() && !volumeKey) {
            if (e.action == KeyEvent.ACTION_DOWN) kb.onKeyDown(if (e.keyCode == KeyEvent.KEYCODE_BUTTON_B) KeyEvent.KEYCODE_BACK else e.keyCode, e)
            probe?.onKeyDispatched(e)
            return true
        }
        val opts = appOptionsView
        if (opts != null && opts.isOpen() && !volumeKey) {
            if (e.action == KeyEvent.ACTION_DOWN) opts.onKeyDown(if (e.keyCode == KeyEvent.KEYCODE_BUTTON_B) KeyEvent.KEYCODE_BACK else e.keyCode, e)
            probe?.onKeyDispatched(e)
            return true
        }
        val fv = folderView
        if (fv != null && fv.isOpen() && !volumeKey) {
            if (e.action == KeyEvent.ACTION_DOWN) fv.onKeyDown(if (e.keyCode == KeyEvent.KEYCODE_BUTTON_B) KeyEvent.KEYCODE_BACK else e.keyCode, e)
            probe?.onKeyDispatched(e)
            return true
        }
        val s = search
        if (s != null && s.isOpen && !volumeKey) {
            // Search owns every key while open; key-ups are swallowed so Back's up never reaches the home view.
            if (e.action == KeyEvent.ACTION_DOWN) s.onKeyDown(if (e.keyCode == KeyEvent.KEYCODE_BUTTON_B) KeyEvent.KEYCODE_BACK else e.keyCode, e)
            probe?.onKeyDispatched(e)
            return true
        }
        val profiles = profileView
        if (profiles != null && profiles.isOpen() && !volumeKey) {
            if (e.action == KeyEvent.ACTION_DOWN) profiles.onKeyDown(if (e.keyCode == KeyEvent.KEYCODE_BUTTON_B) KeyEvent.KEYCODE_BACK else e.keyCode, e)
            probe?.onKeyDispatched(e); return true
        }
        val settings = settingsView
        if (settings != null && settings.isOpen() && !volumeKey) {
            if (e.action == KeyEvent.ACTION_DOWN) settings.onKeyDown(if (e.keyCode == KeyEvent.KEYCODE_BUTTON_B) KeyEvent.KEYCODE_BACK else e.keyCode, e)
            probe?.onKeyDispatched(e); return true
        }
        if (e.keyCode == KeyEvent.KEYCODE_BUTTON_MODE && e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 8) {
            if (!GlassControllerService.requestSleep()) view?.showToast("Enable Glass Controller in Accessibility to power off TV")
            return true
        }
        val store = storeView
        if (store != null && store.isOpen() && !volumeKey) {
            if (e.action == KeyEvent.ACTION_DOWN) store.onKeyDown(if (e.keyCode == KeyEvent.KEYCODE_BUTTON_B) KeyEvent.KEYCODE_BACK else e.keyCode, e)
            probe?.onKeyDispatched(e); return true
        }
        val drawer = allApps
        if (drawer != null && drawer.isOpen() && !volumeKey) {
            if (e.action == KeyEvent.ACTION_DOWN) drawer.onKeyDown(if (e.keyCode == KeyEvent.KEYCODE_BUTTON_B) KeyEvent.KEYCODE_BACK else e.keyCode, e)
            probe?.onKeyDispatched(e)
            return true
        }
        val r = super.dispatchKeyEvent(e)
        probe?.onKeyDispatched(e)
        return r
    }

    /** Native DualSense / DualShock 4 Left Analog Stick navigation across ALL overlays (Settings, Themes, Store, All Apps, Options). */
    override fun dispatchGenericMotionEvent(ev: android.view.MotionEvent): Boolean {
        val isStick = (ev.source and android.view.InputDevice.SOURCE_JOYSTICK) == android.view.InputDevice.SOURCE_JOYSTICK &&
            ev.action == android.view.MotionEvent.ACTION_MOVE
        val overlayActive = (glassKeyboard?.isOpen() == true) ||
            (appOptionsView?.isOpen() == true) ||
            (folderView?.isOpen() == true) ||
            (search?.isOpen == true) ||
            (profileView?.isOpen() == true) ||
            (settingsView?.isOpen() == true) ||
            (storeView?.isOpen() == true) ||
            (allApps?.isOpen() == true)
        if (isStick && overlayActive) {
            val x = ev.getAxisValue(android.view.MotionEvent.AXIS_X)
            val y = ev.getAxisValue(android.view.MotionEvent.AXIS_Y)
            val dir = when {
                kotlin.math.abs(x) < 0.52f && kotlin.math.abs(y) < 0.52f -> 0
                kotlin.math.abs(x) >= kotlin.math.abs(y) -> if (x < 0f) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
                else -> if (y < 0f) KeyEvent.KEYCODE_DPAD_UP else KeyEvent.KEYCODE_DPAD_DOWN
            }
            if (dir == 0) {
                lastOverlayStickDir = 0
                return true
            }
            val now = android.os.SystemClock.uptimeMillis()
            val delay = if (dir != lastOverlayStickDir) 0L else 195L
            if (now - lastOverlayStickMs >= delay) {
                lastOverlayStickDir = dir
                lastOverlayStickMs = now
                dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, dir))
            }
            return true
        }
        return super.dispatchGenericMotionEvent(ev)
    }

    /** Back from a launched app (or any pause): the clock/theme catch up, in-flight focus animations settle, focus stays where it was. */
    override fun onResume() {
        super.onResume(); view?.settle(); ui.post(ticker); cc?.onResume(); resetIdleTimer()
        allApps?.setPinnedIds(allDockPinnedIds())
        if (probe == null && mediaPlayer == null) currentVideoUrl?.let { startAerialVideo(it) }
        if (heroSlides.isNotEmpty() && prefs?.getBoolean("glass.tmdbEnabled", true) == true) showHeroSlide(heroSlideIndex)
    }
    override fun onPause() {
        ui.removeCallbacks(ticker); ui.removeCallbacks(idleRunnable); ui.removeCallbacks(heroPreviewRunnable); ui.removeCallbacks(heroAdvanceRunnable)
        cc?.onPause(); stopAerialVideo(); stopHeroTrailerPreview(); super.onPause()
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        view?.let { out.putIntArray(STATE_FOCUS, it.focusState()) }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            storeView?.trimMemory()
        }
    }

    override fun onDestroy() {
        ui.removeCallbacks(confirmHealthy)
        probe?.detach()
        cc?.onDestroy()
        ui.removeCallbacks(packageRefresh)
        if (receiverOn) { receiverOn = false; try { unregisterReceiver(packageReceiver) } catch (e: IllegalArgumentException) { Log.w(TAG, "receiver", e) } }
        searchExec.shutdownNow()
        try { themeMediaCache?.release() } catch (_: Throwable) {}
        themeMediaCache = null
        worker.shutdownNow()
        pm.shutdownNow()
        heroSlides.forEach { try { it.poster.recycle(); it.backdrop.recycle() } catch (_: Throwable) {} }
        audioHandler?.removeCallbacksAndMessages(null)
        audioThread?.quitSafely()
        audioThread = null
        audioHandler = null
        loadedSounds.clear()
        sounds?.release()
        super.onDestroy()
    }

    /** For instrumented tests. */
    fun homeView(): NativeHomeView? = view
    fun installedLoaded(): Boolean = loaded

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        asHome = asHome || isHomeLaunch(intent)
    }

    companion object {
        private const val TAG = "GlassNative"
        private const val STATE_FOCUS = "glass.focus"
        private const val PREF_RECENT = "recent"
        private const val PREF_LAYOUT = "layout.default"
        private const val PREF_PROFILES = "profiles"
        private const val PREF_ACTIVE_PROFILE = "profile.active"
        private const val PREF_GIANT_CLOCK = "screensaver.giantClock"
        private const val PREF_IDLE_VIDEO = "screensaver.videoUri"
        private const val REQUEST_IDLE_VIDEO = 7204
        private const val REQUEST_IDLE_VIDEO_STORAGE = 7205
        private const val MAX_IDLE_VIDEO_CHOICES = 200
        private const val HERO_TRAILER_LINGER_MS = 7_000L
        private const val DEFAULT_TMDB_KEY = "a729023cacd3adefb7647852df4a29e3"
        private const val HERO_SLIDE_DURATION_MS = 24_000L
        private val HIDDEN_HOME_PACKAGES = setOf("com.stremio.one", "com.glasslauncher.utilityhub")
        @Volatile private var crashHandlerInstalled = false

        private fun formatVideoDuration(durationMs: Long): String {
            val seconds = durationMs / 1000L
            return if (seconds >= 3600L) "%d:%02d:%02d".format(seconds / 3600L, (seconds / 60L) % 60L, seconds % 60L)
            else "%d:%02d".format(seconds / 60L, seconds % 60L)
        }

        /** A HOME or Leanback-launcher intent makes this the launcher root: Back at the root then does nothing. */
        @JvmStatic fun isHomeLaunch(intent: Intent?): Boolean =
            intent != null && (intent.hasCategory(Intent.CATEGORY_HOME) || intent.hasCategory(Intent.CATEGORY_LEANBACK_LAUNCHER))

        /** Records crashes for NativeRecovery's safe mode, then lets the default handler kill the process. */
        private fun installCrashHandler(app: android.content.Context) {
            if (crashHandlerInstalled) return
            crashHandlerInstalled = true
            val previous = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { t, e ->
                try { NativeRecovery.recordCrash(app, System.currentTimeMillis(), e) } catch (_: Throwable) {}
                previous?.uncaughtException(t, e)
            }
        }
    }
}
