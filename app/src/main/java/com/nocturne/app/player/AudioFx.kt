package com.nocturne.app.player

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import com.nocturne.app.data.Library
import java.nio.ByteBuffer
import kotlin.math.pow
import kotlin.math.pow

/**
 * Professional audio kit state: key (pitch) changer, tempo changer,
 * equalizer bands, bass boost, virtualizer, reverb and loudness.
 * Persisted in Library settings; applied by PlaybackService to the
 * player session. Presets are one-tap professional starting points.
 */
object AudioFx {

    data class Preset(
        val name: String,
        val keySemitones: Float = 0f,
        val tempo: Float = 1f,
        val bass: Int = 0,          // 0..1000
        val virtualizer: Int = 0,   // 0..1000
        val reverb: Int = -1,       // PresetReverb preset, -1 = off
        val loudnessMb: Int = 0,
        val reverbAmount: Int = 100,
        val eqBands: List<Int>? = null // millibels per band, null = flat
    )

    // PresetReverb: 0 SmallRoom 1 MediumRoom 2 LargeRoom 3 MediumHall
    // 4 LargeHall 5 Plate
    val presets = listOf(
        Preset("Normal"),
        Preset(
            "Lofi", keySemitones = -1f, tempo = 0.92f, bass = 250,
            reverb = 0, loudnessMb = 300, reverbAmount = 85,
            eqBands = listOf(100, 50, 0, -150, -300)
        ),
        Preset(
            "Slowed + Reverb", tempo = 0.82f, bass = 300,
            virtualizer = 250, reverb = 4, loudnessMb = 400,
            eqBands = listOf(400, 200, 0, -200, -400)
        ),
        Preset("Sped Up", keySemitones = 2f, tempo = 1.18f, bass = 150, loudnessMb = 200),
        Preset(
            "Nightcore", keySemitones = 4f, tempo = 1.25f, loudnessMb = 300,
            eqBands = listOf(200, 0, 200, 400, 500)
        ),
        Preset(
            "Bass Boost", bass = 800,
            eqBands = listOf(900, 600, 200, 0, 0)
        ),
        Preset(
            "Vocal", virtualizer = 200, loudnessMb = 300,
            eqBands = listOf(-300, -100, 500, 600, 300)
        ),
        Preset(
            "Concert Hall", virtualizer = 500, reverb = 4, loudnessMb = 300,
            eqBands = listOf(200, 100, 0, 200, 300)
        ),
        Preset(
            "8D Surround", virtualizer = 1000, reverb = 2, bass = 250,
            loudnessMb = 300
        ),
        Preset(
            "Deep Voice", keySemitones = -4f, tempo = 0.95f, bass = 400,
            loudnessMb = 400
        )
    )

    fun pitchRatio(): Float =
        2.0.pow((Library.fxKeySemitones / 12.0)).toFloat()

    fun applyPreset(preset: Preset) {
        Library.fxPreset = preset.name
        Library.fxKeySemitones = preset.keySemitones
        Library.fxTempo = preset.tempo
        Library.fxBass = preset.bass
        Library.fxVirtualizer = preset.virtualizer
        Library.fxReverb = preset.reverb
        Library.fxLoudnessMb = preset.loudnessMb
        Library.fxReverbAmount = preset.reverbAmount
        Library.fxEqEnabled = preset.eqBands != null
        Library.fxEqBands = preset.eqBands ?: emptyList()
        Library.saveFx()
        PlaybackService.instance?.applyAudioFx()
    }

    fun changed() {
        Library.fxPreset = "Custom"
        Library.saveFx()
        PlaybackService.instance?.applyAudioFx()
    }

    fun reset() = applyPreset(presets[0])
}

/**
 * Entire Audio Lab DSP inside the player pipeline: makeup gain,
 * 5-band EQ, bass shelf, stereo widening and Schroeder reverb.
 * Android system AudioEffects (Equalizer/BassBoost/Virtualizer/
 * PresetReverb/LoudnessEnhancer) caused low/no sound and crashes
 * when attached/changed during playback, so none are used.
 */
@androidx.media3.common.util.UnstableApi
class GainAudioProcessor : BaseAudioProcessor() {
    private var sampleRate = 44100
    private var channels = 2

    // Biquad state per band per channel: x1,x2,y1,y2
    private val bandFreqs = doubleArrayOf(60.0, 230.0, 910.0, 3600.0, 14000.0)
    private var coeffs: Array<DoubleArray>? = null
    private var coeffKey = ""
    private val state = Array(6) { Array(2) { DoubleArray(4) } }

    // Schroeder reverb: 4 combs + 2 allpass per channel
    private class Comb(val size: Int) {
        val buf = DoubleArray(size); var idx = 0; var lp = 0.0
    }
    private class Allpass(val size: Int) {
        val buf = DoubleArray(size); var idx = 0
    }
    private var combs: Array<Array<Comb>>? = null
    private var allpasses: Array<Array<Allpass>>? = null

    override fun onConfigure(
        inputAudioFormat: AudioProcessor.AudioFormat
    ): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        sampleRate = inputAudioFormat.sampleRate
        channels = inputAudioFormat.channelCount.coerceIn(1, 2)
        val scale = sampleRate / 44100.0
        combs = Array(2) {
            intArrayOf(1116, 1188, 1277, 1356).map {
                Comb((it * scale).toInt().coerceAtLeast(1))
            }.toTypedArray()
        }
        allpasses = Array(2) {
            intArrayOf(556, 441).map {
                Allpass((it * scale).toInt().coerceAtLeast(1))
            }.toTypedArray()
        }
        coeffKey = ""
        return inputAudioFormat
    }

    private fun peaking(freq: Double, gainDb: Double, q: Double): DoubleArray {
        val a = 10.0.pow(gainDb / 40.0)
        val w = 2.0 * Math.PI * freq / sampleRate
        val alpha = kotlin.math.sin(w) / (2.0 * q)
        val cos = kotlin.math.cos(w)
        val b0 = 1 + alpha * a; val b1 = -2 * cos; val b2 = 1 - alpha * a
        val a0 = 1 + alpha / a; val a1 = -2 * cos; val a2 = 1 - alpha / a
        return doubleArrayOf(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)
    }

    private fun lowShelf(freq: Double, gainDb: Double): DoubleArray {
        val a = 10.0.pow(gainDb / 40.0)
        val w = 2.0 * Math.PI * freq / sampleRate
        val alpha = kotlin.math.sin(w) / 2.0 * kotlin.math.sqrt(2.0)
        val cos = kotlin.math.cos(w)
        val sq = 2.0 * kotlin.math.sqrt(a) * alpha
        val b0 = a * ((a + 1) - (a - 1) * cos + sq)
        val b1 = 2 * a * ((a - 1) - (a + 1) * cos)
        val b2 = a * ((a + 1) - (a - 1) * cos - sq)
        val a0 = (a + 1) + (a - 1) * cos + sq
        val a1 = -2 * ((a - 1) + (a + 1) * cos)
        val a2 = (a + 1) + (a - 1) * cos - sq
        return doubleArrayOf(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)
    }

    private fun ensureCoeffs() {
        val key = "${Library.fxEqEnabled}|${Library.fxEqBands}|" +
            "${Library.fxBass}|$sampleRate"
        if (key == coeffKey && coeffs != null) return
        coeffKey = key
        val list = ArrayList<DoubleArray>()
        // Bass shelf first (0..1000 -> 0..12 dB at 100 Hz)
        list.add(lowShelf(100.0, Library.fxBass / 1000.0 * 12.0))
        for (i in bandFreqs.indices) {
            val db = if (Library.fxEqEnabled) {
                Library.fxEqBands.getOrElse(i) { 0 } / 100.0
            } else 0.0
            list.add(peaking(bandFreqs[i], db, 1.0))
        }
        coeffs = list.toTypedArray()
        for (b in state) for (c in b) c.fill(0.0)
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        ensureCoeffs()
        val gain = 10.0.pow(Library.fxLoudnessMb / 2000.0)
        val widen = Library.fxVirtualizer / 1000.0 // 0..1
        // Parallel reverb (Freeverb): dry signal is NEVER reduced;
        // wet is added underneath at a controlled level, so sound
        // quality/volume cannot drop. Amount bar = wet level.
        val wetLevel = if (Library.fxReverb >= 0) {
            (Library.fxReverbAmount.coerceIn(0, 100) / 100.0) * 0.35
        } else 0.0
        val feedback = 0.70 + (Library.fxReverb.coerceAtLeast(0)) * 0.028
        val output = replaceOutputBuffer(inputBuffer.remaining())
        val frames = inputBuffer.remaining() / (2 * channels)
        val cs = coeffs!!
        for (f in 0 until frames) {
            val samples = DoubleArray(2)
            for (ch in 0 until channels) {
                var x = inputBuffer.short / 32768.0
                for (b in cs.indices) {
                    val c = cs[b]; val st = state[b][ch]
                    val y = c[0] * x + c[1] * st[0] + c[2] * st[1] -
                        c[3] * st[2] - c[4] * st[3]
                    st[1] = st[0]; st[0] = x
                    st[3] = st[2]; st[2] = y
                    x = y
                }
                samples[ch] = x
            }
            if (channels == 1) samples[1] = samples[0]
            // Stereo widening (mid/side)
            if (widen > 0 && channels == 2) {
                val mid = (samples[0] + samples[1]) / 2
                val side = (samples[0] - samples[1]) / 2 * (1 + widen)
                samples[0] = mid + side
                samples[1] = mid - side
            }
            for (ch in 0 until channels) {
                var x = samples[ch]
                if (wetLevel > 0 && combs != null) {
                    var wet = 0.0
                    for (comb in combs!![ch]) {
                        val out = comb.buf[comb.idx]
                        comb.lp = out * 0.8 + comb.lp * 0.2
                        comb.buf[comb.idx] = x + comb.lp * feedback
                        comb.idx = (comb.idx + 1) % comb.size
                        wet += out
                    }
                    wet /= 4.0
                    for (ap in allpasses!![ch]) {
                        val bufOut = ap.buf[ap.idx]
                        val y = -wet + bufOut
                        ap.buf[ap.idx] = wet + bufOut * 0.5
                        ap.idx = (ap.idx + 1) % ap.size
                        wet = y
                    }
                    x += wet * wetLevel
                }
                val scaled = (x * gain * 32768.0).toInt()
                    .coerceIn(-32768, 32767)
                output.putShort(scaled.toShort())
            }
        }
        output.flip()
    }
}
