package com.ssc.transmitter

import android.content.Context
import kotlin.math.abs

/**
 * Lightweight, stateful stereo DSP stage. This is deliberately not an HRTF renderer:
 * it provides crossfeed, stereo-width and bass shaping without convolution or extra
 * native dependencies. Processing is allocation-free in the audio sample loop.
 */
data class AudioDspPreset(
    val id: String,
    val title: String,
    val description: String,
    val crossfeed: Float,
    val width: Float,
    val bass: Float
)

object AudioDspPresets {
    val all = listOf(
        AudioDspPreset("off", "Off", "Unprocessed stereo; exact DSP bypass.", 0f, 1f, 0f),
        AudioDspPreset("natural", "Natural", "Gentle crossfeed with a touch of width and warmth.", 0.12f, 1.04f, 0.35f),
        AudioDspPreset("wide", "Wide", "Expands the stereo image without adding artificial reverb.", 0f, 1.28f, 0f),
        AudioDspPreset("cinema", "Cinema", "Wider presentation, subtle crossfeed and fuller low end.", 0.20f, 1.18f, 0.75f),
        AudioDspPreset("gaming", "Gaming", "Slightly widened stereo with no added bass emphasis.", 0.04f, 1.14f, 0f),
        AudioDspPreset("bass", "Bass Boost", "Adds controlled low-frequency weight.", 0.04f, 1f, 1.6f),
        AudioDspPreset("crossfeed", "Crossfeed", "Blends a filtered amount of each channel into the other.", 0.28f, 1f, 0f)
    )
    fun find(id: String?): AudioDspPreset = all.firstOrNull { it.id == id } ?: all[0]
}

object AudioDspStore {
    private const val PREFS = "nssc_audio_dsp"
    fun activeId(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("preset", "off") ?: "off"
    fun setActive(context: Context, id: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("preset", AudioDspPresets.find(id).id).apply()
    }
    fun load(context: Context, sampleRate: Int): AudioDspProcessor? {
        val preset = AudioDspPresets.find(activeId(context))
        return if (preset.id == "off") null else AudioDspProcessor(preset, sampleRate)
    }
}

/** One-pole low-pass crossfeed and mid/side width. No per-frame allocations. */
class AudioDspProcessor(preset: AudioDspPreset, sampleRate: Int) {
    @Volatile private var preset = preset
    @Volatile private var sampleRate = sampleRate.coerceAtLeast(8000)
    private var lowPassL = 0.0
    private var lowPassR = 0.0
    private var bassL = 0.0
    private var bassR = 0.0
    private var crossAlpha = coefficient(700.0, this.sampleRate)
    private var bassAlpha = coefficient(180.0, this.sampleRate)

    private fun coefficient(cutoff: Double, rate: Int): Double {
        val x = 2.0 * Math.PI * cutoff / rate.coerceAtLeast(8000)
        return (x / (1.0 + x)).coerceIn(0.0, 1.0)
    }

    fun reset() {
        lowPassL = 0.0; lowPassR = 0.0
        bassL = 0.0; bassR = 0.0
    }

    fun process(samples: FloatArray, rate: Int) {
        if (rate != sampleRate) {
            sampleRate = rate.coerceAtLeast(8000)
            crossAlpha = coefficient(700.0, sampleRate)
            bassAlpha = coefficient(180.0, sampleRate)
            reset()
        }
        val p = preset
        val cross = p.crossfeed.toDouble().coerceIn(0.0, 0.35)
        val width = p.width.toDouble().coerceIn(0.7, 1.4)
        val bass = p.bass.toDouble().coerceIn(0.0, 2.0)
        if (cross == 0.0 && width == 1.0 && bass == 0.0) return
        for (i in samples.indices step 2) {
            val j = i + 1
            val l = samples[i].toDouble()
            val r = if (j < samples.size) samples[j].toDouble() else l
            lowPassL += crossAlpha * (l - lowPassL)
            lowPassR += crossAlpha * (r - lowPassR)
            bassL += bassAlpha * (l - bassL)
            bassR += bassAlpha * (r - bassR)
            val mid = (l + r) * 0.5
            val side = (l - r) * 0.5 * width
            val shapedL = mid + side + (bassL * bass)
            val shapedR = mid - side + (bassR * bass)
            val outL = shapedL + (lowPassR - shapedL) * cross
            val outR = shapedR + (lowPassL - shapedR) * cross
            // A soft knee avoids hard digital clipping while retaining headroom.
            samples[i] = (outL / (1.0 + abs(outL) * 0.08)).coerceIn(-1.0, 0.9999999).toFloat()
            if (j < samples.size) samples[j] = (outR / (1.0 + abs(outR) * 0.08)).coerceIn(-1.0, 0.9999999).toFloat()
        }
    }
}
