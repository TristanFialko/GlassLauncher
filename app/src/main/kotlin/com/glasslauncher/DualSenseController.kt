package com.glasslauncher

import android.content.Context
import android.hardware.input.InputManager
import android.os.Build
import android.os.VibrationEffect
import android.view.InputDevice

/**
 * Native DualSense (PS5) / DualShock 4 (PS4) / Gamepad detector, battery reader,
 * and subtle PS5-style micro-haptic rumble engine (API 24-36 safe).
 */
object DualSenseController {
    data class ControllerInfo(
        val name: String,
        val isPlayStation: Boolean,
        val batteryPct: Int, // 0..100, or -1 if unknown
    )

    @Volatile private var cachedInfo: ControllerInfo? = null
    @Volatile private var lastScanMs = 0L

    fun activeController(ctx: Context): ControllerInfo? {
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastScanMs < 4_000L) return cachedInfo
        lastScanMs = now
        val im = ctx.getSystemService(Context.INPUT_SERVICE) as? InputManager ?: return null
        var best: ControllerInfo? = null
        for (id in im.inputDeviceIds) {
            val dev = im.getInputDevice(id) ?: continue
            val src = dev.sources
            val rawName = dev.name ?: "Controller"
            val low = rawName.lowercase()
            val isKnownVendor = dev.vendorId == 0x054C || dev.vendorId == 0x045E || dev.vendorId == 0x057E || dev.vendorId == 0x2DC8
            val isNamedGamepad = "dualsense" in low || "dualshock" in low || "wireless controller" in low ||
                "xbox" in low || "gamepad" in low || "pro controller" in low || "8bitdo" in low
            val isGamepad = (src and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
                (src and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK ||
                isKnownVendor || isNamedGamepad
            if (!isGamepad || dev.isVirtual) continue
            val isPs = "dualsense" in low || "dualshock" in low || "wireless controller" in low ||
                "playstation" in low || "sony" in low || dev.vendorId == 0x054C
            val friendly = when {
                "dualsense" in low || (dev.vendorId == 0x054C && dev.productId == 0x0CE6) -> "DualSense"
                "dualshock" in low || (dev.vendorId == 0x054C && (dev.productId == 0x05C4 || dev.productId == 0x09CC)) -> "DualShock 4"
                isPs -> "PlayStation"
                "xbox" in low -> "Xbox"
                else -> rawName.take(16)
            }
            val pct = readBatteryPct(dev)
            val info = ControllerInfo(friendly, isPs, pct)
            if (isPs) {
                best = info
                break
            }
            if (best == null) best = info
        }
        cachedInfo = best
        return best
    }

    private fun readBatteryPct(dev: InputDevice): Int {
        if (Build.VERSION.SDK_INT >= 31) {
            try {
                val bs = dev.batteryState
                if (bs.isPresent) {
                    val cap = bs.capacity
                    if (cap in 0f..1f) return (cap * 100f).toInt().coerceIn(0, 100)
                }
            } catch (_: Throwable) {}
        }
        return -1
    }

    /** Subtle PS5 DualSense micro-haptic pulse (nav tick, confirm click, or overlay slide). */
    fun pulse(ctx: Context, durationMs: Long, amplitude: Int) {
        try {
            val im = ctx.getSystemService(Context.INPUT_SERVICE) as? InputManager ?: return
            for (id in im.inputDeviceIds) {
                val dev = im.getInputDevice(id) ?: continue
                val src = dev.sources
                val isGamepad = (src and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
                    (src and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
                if (!isGamepad || dev.isVirtual) continue
                if (Build.VERSION.SDK_INT >= 31) {
                    val vm = dev.vibratorManager
                    val v = vm.defaultVibrator
                    if (v.hasVibrator()) {
                        v.vibrate(VibrationEffect.createOneShot(durationMs, amplitude.coerceIn(1, 255)))
                        return
                    }
                } else {
                    @Suppress("DEPRECATION")
                    val v = dev.vibrator
                    if (v.hasVibrator()) {
                        if (Build.VERSION.SDK_INT >= 26) {
                            v.vibrate(VibrationEffect.createOneShot(durationMs, amplitude.coerceIn(1, 255)))
                        } else {
                            @Suppress("DEPRECATION")
                            v.vibrate(durationMs)
                        }
                        return
                    }
                }
            }
        } catch (_: Throwable) {}
    }

    fun tickTab(ctx: Context) = pulse(ctx, 10L, 48)
    fun tickConfirm(ctx: Context) = pulse(ctx, 14L, 72)
    fun tickOverlay(ctx: Context) = pulse(ctx, 18L, 84)
}
