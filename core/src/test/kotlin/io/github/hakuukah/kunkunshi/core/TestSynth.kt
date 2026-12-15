package io.github.hakuukah.kunkunshi.core

import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/** テスト用に三線らしい撥弦音を合成する（倍音加算）。 */
object TestSynth {
    data class N(val midi: Double, val startBeat: Double, val beats: Double)

    fun midiToHz(m: Double) = 440.0 * 2.0.pow((m - 69) / 12)

    fun render(notes: List<N>, bpm: Double, sampleRate: Int = 16000, leadSec: Double = 0.5, noise: Double = 0.0, seed: Int = 1): FloatArray {
        val beat = 60.0 / bpm
        val end = notes.maxOf { it.startBeat + it.beats } * beat + leadSec + 0.5
        val out = FloatArray((end * sampleRate).toInt())
        val rnd = Random(seed)
        for (n in notes) {
            val start = ((leadSec + n.startBeat * beat) * sampleRate).toInt()
            val len = (n.beats * beat * sampleRate).toInt()
            val hz = midiToHz(n.midi)
            // 倍音を重ねて減衰させる（撥弦楽器らしい音で、音程は正確）
            val phase0 = rnd.nextDouble() * 2 * PI
            for (i in 0 until len) {
                val p = start + i
                if (p >= out.size) break
                val t = i.toDouble() / sampleRate
                var v = 0.0
                for (h in 1..8) {
                    if (hz * h > sampleRate / 2.2) break
                    v += kotlin.math.exp(-t * (1.5 + 0.8 * h)) / h * sin(2 * PI * hz * h * t + phase0 * h)
                }
                val attack = minOf(1.0, i / (0.003 * sampleRate))
                out[p] += (0.4 * v * attack).toFloat()
            }
        }
        if (noise > 0) for (i in out.indices) out[i] += ((rnd.nextFloat() * 2 - 1) * noise).toFloat()
        return out
    }

    fun sine(hz: Double, sec: Double, sampleRate: Int = 16000): FloatArray =
        FloatArray((sec * sampleRate).toInt()) { (0.5 * sin(2 * PI * hz * it / sampleRate)).toFloat() }
}
