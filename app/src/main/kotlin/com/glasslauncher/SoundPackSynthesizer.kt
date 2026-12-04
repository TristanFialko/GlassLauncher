package com.glasslauncher

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * Synthesizes authentic UI navigation & confirmation WAV sound packs (PS5, PS4, PS3, PS2, Apple tvOS, Glass OS, Silent)
 * into app cacheDir so switching sound packs is instantaneous and works 100% offline.
 */
object SoundPackSynthesizer {
    data class Pack(val id: String, val label: String)

    val PACKS = listOf(
        Pack("glass", "Glass OS"),
        Pack("ps5", "PlayStation 5"),
        Pack("ps4", "PlayStation 4"),
        Pack("ps3", "PlayStation 3 XMB"),
        Pack("ps2", "PlayStation 2"),
        Pack("tvos", "Apple tvOS"),
        Pack("silent", "Silent"),
    )

    fun byId(id: String?): Pack = PACKS.firstOrNull { it.id == id } ?: PACKS.first()

    fun nextId(currentId: String?): String {
        val idx = PACKS.indexOfFirst { it.id == currentId }.coerceAtLeast(0)
        return PACKS[(idx + 1) % PACKS.size].id
    }

    /** Returns Pair(navWavFile, clickWavFile) for non-default synthesized packs, or null for glass/silent. */
    fun ensurePackFiles(context: Context, packId: String): Pair<File, File>? {
        if (packId == "glass" || packId == "silent") return null
        val dir = File(context.cacheDir, "soundpacks/$packId").apply { mkdirs() }
        val nav = File(dir, "nav.wav")
        val click = File(dir, "click.wav")
        if (!nav.exists() || nav.length() < 64) writeWav(nav, synthNav(packId))
        if (!click.exists() || click.length() < 64) writeWav(click, synthClick(packId))
        return nav to click
    }

    private const val SR = 44100

    private fun synthNav(pack: String): ShortArray = when (pack) {
        "ps5" -> tone(0.085, listOf(880.0 to 0.42, 1320.0 to 0.25, 1760.0 to 0.12), decay = 36.0, pitchSlide = 1.04)
        "ps4" -> tone(0.095, listOf(740.0 to 0.40, 1110.0 to 0.28, 1480.0 to 0.14), decay = 28.0, pitchSlide = 1.02)
        "ps3" -> tone(0.042, listOf(1680.0 to 0.48, 2520.0 to 0.22), decay = 78.0, pitchSlide = 0.96)
        "ps2" -> tone(0.130, listOf(523.25 to 0.36, 783.99 to 0.28, 1046.5 to 0.18), decay = 20.0, pitchSlide = 1.0)
        "tvos" -> tone(0.038, listOf(420.0 to 0.55, 840.0 to 0.18), decay = 85.0, pitchSlide = 0.88)
        else -> tone(0.06, listOf(900.0 to 0.4), decay = 45.0, pitchSlide = 1.0)
    }

    private fun synthClick(pack: String): ShortArray = when (pack) {
        "ps5" -> chord(0.16, listOf(587.33, 880.0, 1174.66), decay = 18.0)
        "ps4" -> chord(0.18, listOf(523.25, 783.99, 1046.5), decay = 16.0)
        "ps3" -> tone(0.075, listOf(1318.5 to 0.45, 1975.5 to 0.30, 2637.0 to 0.15), decay = 42.0, pitchSlide = 1.05)
        "ps2" -> chord(0.24, listOf(440.0, 659.25, 880.0, 1318.5), decay = 12.0)
        "tvos" -> tone(0.055, listOf(560.0 to 0.52, 1120.0 to 0.20), decay = 62.0, pitchSlide = 1.08)
        else -> tone(0.08, listOf(1100.0 to 0.45), decay = 38.0, pitchSlide = 1.0)
    }

    private fun tone(sec: Double, harmonics: List<Pair<Double, Double>>, decay: Double, pitchSlide: Double): ShortArray {
        val n = (SR * sec).toInt()
        val out = ShortArray(n)
        for (i in 0 until n) {
            val t = i.toDouble() / SR
            val env = (1.0 - exp(-t * 420.0)) * exp(-t * decay)
            val slide = 1.0 + (pitchSlide - 1.0) * (t / sec)
            var sum = 0.0
            for ((freq, amp) in harmonics) sum += amp * sin(2.0 * PI * freq * slide * t)
            out[i] = (sum * env * 26000.0).toInt().coerceIn(-32767, 32767).toShort()
        }
        return out
    }

    private fun chord(sec: Double, freqs: List<Double>, decay: Double): ShortArray {
        val n = (SR * sec).toInt()
        val out = ShortArray(n)
        val scale = 0.72 / freqs.size
        for (i in 0 until n) {
            val t = i.toDouble() / SR
            val env = (1.0 - exp(-t * 320.0)) * exp(-t * decay)
            var sum = 0.0
            freqs.forEachIndexed { idx, f ->
                val delay = idx * 0.014
                if (t >= delay) sum += scale * sin(2.0 * PI * f * (t - delay))
            }
            out[i] = (sum * env * 26000.0).toInt().coerceIn(-32767, 32767).toShort()
        }
        return out
    }

    private fun writeWav(file: File, samples: ShortArray) {
        val dataBytes = samples.size * 2
        val buf = ByteBuffer.allocate(44 + dataBytes).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("RIFF".toByteArray())
        buf.putInt(36 + dataBytes)
        buf.put("WAVEfmt ".toByteArray())
        buf.putInt(16)
        buf.putShort(1) // PCM
        buf.putShort(1) // Mono
        buf.putInt(SR)
        buf.putInt(SR * 2)
        buf.putShort(2)
        buf.putShort(16)
        buf.put("data".toByteArray())
        buf.putInt(dataBytes)
        for (s in samples) buf.putShort(s)
        FileOutputStream(file).use { it.write(buf.array()) }
    }
}
