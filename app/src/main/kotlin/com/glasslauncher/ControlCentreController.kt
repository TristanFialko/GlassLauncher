package com.glasslauncher

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.util.Log
import java.util.concurrent.ExecutorService
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Control Centre actions and live state (controlcentre.js open/refresh/activate, MainActivity glassResume and
 * glassVolumeSync). Every SystemControls / SettingsLauncher / SharedPreferences call runs on [worker]; results are
 * posted to the UI thread as ready-made tiles. Polling runs only while the panel is open and the activity resumed.
 *
 * The host wires [openSearch] (native Search is built separately) and forwards onResume / onPause / volume keys /
 * permission results.
 */
internal class ControlCentreController(
    private val act: Activity,
    private val view: NativeHomeView,
    private val sys: SystemControls,
    private val settings: SettingsLauncher,
    private val worker: ExecutorService,
    private val ui: Handler,
    private val playNav: () -> Unit,
) {
    /** Called on the UI thread when the Search tile is activated (the panel has already been closed). */
    var openSearch: (() -> Unit)? = null

    private val gate = CcPollGate()
    private var resumed = false
    private val polling = AtomicBoolean(false)       // a poll pass is in flight on the worker
    @Volatile private var volume: CcVolume? = null
    @Volatile private var output = ""
    private val settingsOk = HashMap<String, Boolean>()   // worker thread only

    private val pollTick = object : Runnable {
        override fun run() {
            if (gate.update(view.cc.isOpen, resumed) == CcPollGate.STOP) return
            pollOnce()
            ui.postDelayed(this, CcPollGate.INTERVAL_MS)
        }
    }
    private val resumeRefresh = Runnable { if (view.cc.isOpen) refreshAll() }
    private val volumeSync = Runnable { if (view.cc.isOpen) refreshVolume() }

    // ---------------- host hooks (UI thread) ----------------
    fun onResume() {
        resumed = true
        ui.removeCallbacks(resumeRefresh)
        if (view.cc.isOpen) ui.postDelayed(resumeRefresh, CcPollGate.RESUME_DELAY_MS)   // back from a Settings screen
        syncPolling()
    }

    fun onPause() {
        resumed = false
        ui.removeCallbacks(resumeRefresh); ui.removeCallbacks(volumeSync)
        syncPolling()
    }

    fun onDestroy() { ui.removeCallbacks(pollTick); ui.removeCallbacks(resumeRefresh); ui.removeCallbacks(volumeSync) }

    /** A hardware volume key went down: the system changes the volume, we re-read it shortly after. */
    fun onVolumeKey() {
        if (!view.cc.isOpen) return
        ui.removeCallbacks(volumeSync)
        ui.postDelayed(volumeSync, CcPollGate.VOLUME_SYNC_DELAY_MS)
    }

    fun onPermissionResult() { if (view.cc.isOpen) refreshWifi() }

    private fun syncPolling() {
        when (gate.update(view.cc.isOpen, resumed)) {
            CcPollGate.START -> { ui.removeCallbacks(pollTick); ui.postDelayed(pollTick, CcPollGate.INTERVAL_MS) }
            CcPollGate.STOP -> ui.removeCallbacks(pollTick)
        }
    }

    private var sleepMinutes = 0
    private val sleepTrigger = Runnable {
        sleepMinutes = 0
        view.cc.setTile(CcLogic.T_SLEEP, CcTile("Off", "Timer off", false, CcIcon.SLEEP))
        if (!GlassControllerService.requestSleep()) {
            view.showToast("Enable Glass Controller in Accessibility to auto-sleep TV")
        }
    }

    /** NativeHomeView.Host.controlCentreAction entry point. */
    fun handle(id: String, delta: Int) {
        when (id) {
            "open" -> {
                view.tick()
                refreshAll()
                syncPolling()
                askLocationOnce()
            }
            "power" -> {
                view.closeControlCentre()
                if (!GlassControllerService.requestSleep()) {
                    view.showToast("Enable Glass Controller in Accessibility to power off TV")
                    openSettings("accessibility")
                }
            }
            "theme" -> {
                val nextDark = !view.dark
                view.setDark(nextDark)
                view.cc.setTile(
                    CcLogic.T_THEME,
                    CcTile(if (nextDark) "On" else "Off", if (nextDark) "Dark appearance" else "Light appearance", nextDark, CcIcon.THEME),
                )
            }
            "wifi" -> openSettings("wifi")
            "sleep" -> {
                sleepMinutes = when (sleepMinutes) { 0 -> 15; 15 -> 30; 30 -> 60; else -> 0 }
                ui.removeCallbacks(sleepTrigger)
                if (sleepMinutes > 0) {
                    ui.postDelayed(sleepTrigger, sleepMinutes * 60_000L)
                    view.cc.setTile(CcLogic.T_SLEEP, CcTile("${sleepMinutes}m", "Sleeps in ${sleepMinutes} min", true, CcIcon.SLEEP))
                    view.showToast("Sleep timer set for $sleepMinutes minutes")
                } else {
                    view.cc.setTile(CcLogic.T_SLEEP, CcTile("Off", "Timer off", false, CcIcon.SLEEP))
                    view.showToast("Sleep timer cancelled")
                }
            }
            "ctrl" -> { view.closeControlCentre(); view.host.openSettingsPage("remote") }
            "access" -> { view.closeControlCentre(); openSettings("accessibility") }
            "prof" -> { view.closeControlCentre(); view.host.openProfileSwitcher() }
            "srch" -> { view.closeControlCentre(); (openSearch ?: { view.showToast("Search is not ready yet") }).invoke() }
            "settings" -> { view.closeControlCentre(); view.host.openSettingsScreen() }
            "all_apps" -> { view.closeControlCentre(); view.host.launch(NativeHomeConfig.Card().apply { action = "all_apps"; name = "All Apps" }) }
            "store" -> { view.closeControlCentre(); view.host.openAppStore() }
            "wallpapers" -> { view.closeControlCentre(); view.host.openWallpapersChooser() }
            "screensaver" -> { view.closeControlCentre(); view.setIdle(true) }
            "soundpack" -> { view.closeControlCentre(); view.host.openSoundPacksPage() }
            "vol" -> if (delta == 0) toggleMute() else adjustVolume(delta)
        }
    }

    private fun openSettings(kind: String) {
        worker.submitQuietly {
            val ok = settings.open(kind)
            if (!ok) ui.post { view.showToast("This box has no such settings screen") }
        }
    }

    private fun toggleMute() {
        val v = volume
        if (v == null || !v.available || v.fixed) { view.showToast(CcLogic.FIXED_VOLUME_TOAST); return }
        worker.submitQuietly { publishVolume(sys.toggleMute()) }
    }

    private fun adjustVolume(dir: Int) {
        worker.submitQuietly {
            val cur = CcLogic.volume(sys.volumeInfo(), output)
            if (!cur.available || cur.fixed) return@submitQuietly
            val n = CcLogic.volumeTarget(cur.cur, cur.max, dir)
            if (n == cur.cur) return@submitQuietly
            publishVolume(sys.setVolume(n))
            ui.post { playNav() }
        }
    }

    // ---------------- reads (worker) ----------------
    private fun publishVolume(json: String?) {
        val v = CcLogic.volume(json, output)
        volume = v
        ui.post { view.cc.setVolume(v) }
    }

    fun refreshVolume() = worker.submitQuietly { publishVolume(sys.volumeInfo()) }

    private fun refreshWifi() = worker.submitQuietly {
        val t = CcLogic.wifi(sys.wifiInfo())
        ui.post { view.cc.setTile(CcLogic.T_WIFI, t) }
    }

    /** open / resume: everything, including the audio output label and live tile states. */
    fun refreshAll() = worker.submitQuietly {
        output = CcLogic.audioOutput(sys.audioOutput())
        val wifi = CcLogic.wifi(sys.wifiInfo())
        val vol = CcLogic.volume(sys.volumeInfo(), output)
        volume = vol
        ui.post {
            val cc = view.cc
            val dark = view.dark
            cc.setTile(CcLogic.T_WIFI, wifi)
            cc.setTile(CcLogic.T_THEME, CcTile(if (dark) "On" else "Off", if (dark) "Dark appearance" else "Light appearance", dark, CcIcon.THEME))
            cc.setVolume(vol)
        }
    }

    /** Every 2 s: volume and Wi-Fi only. */
    private fun pollOnce() {
        if (!polling.compareAndSet(false, true)) return
        worker.submitQuietly {
            try {
                val vol = CcLogic.volume(sys.volumeInfo(), output)
                val wifi = CcLogic.wifi(sys.wifiInfo())
                volume = vol
                ui.post { view.cc.setVolume(vol); view.cc.setTile(CcLogic.T_WIFI, wifi) }
            } finally { polling.set(false) }
        }
    }

    private fun hasSettings(kind: String): Boolean = settingsOk.getOrPut(kind) { settings.has(kind) }

    /** S8: the very first Control Centre open asks for ACCESS_FINE_LOCATION (SSID needs it on Android 10+). */
    private fun askLocationOnce() = worker.submitQuietly {
        val p = act.getSharedPreferences("glass_native_cc", Context.MODE_PRIVATE)
        if (!p.getBoolean("locasked", false)) {
            p.edit().putBoolean("locasked", true).apply()
            sys.requestLocationPermission()
        }
    }

    private fun ExecutorService.submitQuietly(block: () -> Unit) {
        try {
            execute {
                try { block() } catch (t: Throwable) { Log.w("GlassNative", "control centre", t) }
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) { /* activity is shutting down */ }
    }
}
