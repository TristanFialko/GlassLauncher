package com.glasslauncher

import android.accessibilityservice.AccessibilityService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent

/**
 * OS-wide DualShock 4 / gamepad shortcuts:
 * - PS button tap -> Home
 * - PS button long-press (700 ms) -> Lock / Sleep (triggers HDMI-CEC TV power-off)
 * - Circle (BUTTON_B) outside Glass Launcher -> Back
 */
class GlassControllerService : AccessibilityService() {
    companion object {
        private const val LONG_PRESS_MS = 700L
        @Volatile var instance: GlassControllerService? = null
            private set

        fun isRunning(): Boolean = instance != null

        fun requestSleep(): Boolean {
            val svc = instance ?: return false
            disconnectControllers(svc)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && svc.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)) {
                return true
            }
            return svc.performGlobalAction(GLOBAL_ACTION_POWER_DIALOG)
        }

        private fun disconnectControllers(ctx: android.content.Context) {
            try {
                val adapter = android.bluetooth.BluetoothAdapter.getDefaultAdapter() ?: return
                adapter.getProfileProxy(ctx, object : android.bluetooth.BluetoothProfile.ServiceListener {
                    override fun onServiceConnected(profile: Int, proxy: android.bluetooth.BluetoothProfile) {
                        try {
                            val disc = proxy.javaClass.getMethod("disconnect", android.bluetooth.BluetoothDevice::class.java)
                            for (dev in proxy.connectedDevices) {
                                try { disc.invoke(proxy, dev) } catch (_: Throwable) {}
                            }
                        } catch (_: Throwable) {}
                        try { adapter.closeProfileProxy(profile, proxy) } catch (_: Throwable) {}
                    }
                    override fun onServiceDisconnected(profile: Int) = Unit
                }, 4)
            } catch (_: Throwable) {}
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private var activePackage: String? = null
    private var psLongTriggered = false
    private val psLongPress = Runnable {
        psLongTriggered = true
        requestSleep()
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onDestroy() {
        handler.removeCallbacks(psLongPress)
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString()
        if (!pkg.isNullOrEmpty()) activePackage = pkg
    }

    override fun onInterrupt() {
        handler.removeCallbacks(psLongPress)
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        when (event.keyCode) {
            KeyEvent.KEYCODE_BUTTON_MODE -> {
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                    psLongTriggered = false
                    handler.removeCallbacks(psLongPress)
                    handler.postDelayed(psLongPress, LONG_PRESS_MS)
                    return true
                }
                if (event.action == KeyEvent.ACTION_UP) {
                    handler.removeCallbacks(psLongPress)
                    if (!psLongTriggered) performGlobalAction(GLOBAL_ACTION_HOME)
                    return true
                }
                return true
            }
            KeyEvent.KEYCODE_BUTTON_B -> {
                if (activePackage == packageName) return false
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                    return performGlobalAction(GLOBAL_ACTION_BACK)
                }
            }
        }
        return false
    }
}
