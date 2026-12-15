package io.github.hakuukah.kunkunshi.core

import kotlin.math.ln
import kotlin.math.sqrt

/** 1フレーム分の解析結果。pitch が null のときは無音か音程が取れなかった。 */
data class Frame(val timeSec: Double, val midi: Double?, val rms: Double, val clarity: Double)

/**
 * YIN 法による単音の音程検出。三線は基本的に1音ずつ鳴らす楽器なので単音向けの手法を使う。
 *
 * @param minHz 検出する最低周波数。三線の合（男弦の開放）は低くても 100Hz 前後なので余裕を持たせる。
 * @param maxHz 検出する最高周波数。女弦の高い位置と倍音の誤検出を避けるため 1200Hz まで。
 */
class PitchDetector(
    private val sampleRate: Int,
    private val windowSize: Int = 1024,
    val hopSize: Int = 160,
    private val minHz: Double = 70.0,
    private val maxHz: Double = 1200.0,
    private val threshold: Double = 0.15,
    private val silenceRms: Double = 0.01,
) {
    fun analyze(samples: FloatArray, isCancelled: () -> Boolean = { false }): List<Frame> {
        val frames = ArrayList<Frame>()
        if (samples.size < windowSize) return frames
        val maxTau = minOf(windowSize / 2, (sampleRate / minHz).toInt())
        val minTau = maxOf(2, (sampleRate / maxHz).toInt())
        val diff = DoubleArray(maxTau + 1)
        var start = 0
        while (start + windowSize <= samples.size) {
            if ((frames.size and 255) == 0 && isCancelled()) throw java.util.concurrent.CancellationException()
            val time = (start + windowSize / 2).toDouble() / sampleRate
            val rms = rms(samples, start, windowSize)
            if (rms < silenceRms) {
                frames += Frame(time, null, rms, 0.0)
            } else {
                val (tau, clarity) = yin(samples, start, minTau, maxTau, diff)
                val midi = tau?.let { hzToMidi(sampleRate / it) }
                frames += Frame(time, midi, rms, clarity)
            }
            start += hopSize
        }
        return frames
    }

    private fun yin(x: FloatArray, start: Int, minTau: Int, maxTau: Int, d: DoubleArray): Pair<Double?, Double> {
        val w = windowSize / 2
        for (tau in 1..maxTau) {
            var sum = 0.0
            for (i in 0 until w) {
                val delta = x[start + i] - x[start + i + tau]
                sum += delta * delta
            }
            d[tau] = sum
        }
        // 累積平均で正規化した差分関数
        d[0] = 1.0
        var running = 0.0
        for (tau in 1..maxTau) {
            running += d[tau]
            d[tau] = if (running == 0.0) 1.0 else d[tau] * tau / running
        }
        var tau = minTau
        while (tau <= maxTau) {
            if (d[tau] < threshold) {
                while (tau + 1 <= maxTau && d[tau + 1] < d[tau]) tau++
                return refine(d, tau, maxTau) to (1.0 - d[tau])
            }
            tau++
        }
        return null to 0.0
    }

    /** 放物線補間で周期を細かく求める。 */
    private fun refine(d: DoubleArray, tau: Int, maxTau: Int): Double {
        if (tau <= 1 || tau >= maxTau) return tau.toDouble()
        val s0 = d[tau - 1]
        val s1 = d[tau]
        val s2 = d[tau + 1]
        val denom = 2 * (2 * s1 - s2 - s0)
        return if (denom == 0.0) tau.toDouble() else tau + (s2 - s0) / denom
    }

    companion object {
        fun hzToMidi(hz: Double): Double = 69.0 + 12.0 * ln(hz / 440.0) / ln(2.0)

        fun rms(x: FloatArray, start: Int, len: Int): Double {
            var s = 0.0
            for (i in start until start + len) s += x[i] * x[i]
            return sqrt(s / len)
        }
    }
}
