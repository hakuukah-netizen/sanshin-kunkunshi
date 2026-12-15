package io.github.hakuukah.kunkunshi.core

import kotlin.math.PI
import kotlin.math.sin

/** 音声ファイルの標本化周波数（44.1kHz など）を解析用の 16kHz に揃える。 */
object Resampler {
    const val ANALYSIS_RATE = 16000

    private const val HALF_TAPS = 8
    private const val TABLE_STEPS = 256

    fun resample(input: FloatArray, fromRate: Int, toRate: Int = ANALYSIS_RATE): FloatArray {
        if (fromRate == toRate || input.isEmpty()) return input.copyOf()
        val ratio = fromRate.toDouble() / toRate
        val outLen = (input.size / ratio).toInt()
        val out = FloatArray(outLen)
        // 下げるときは折り返し雑音を防ぐため、窓付き sinc で帯域を絞る。
        // sin/cos を毎回計算すると遅いので、カーネルを表にして引く。
        val cutoff = minOf(1.0, 1.0 / ratio)
        val reach = HALF_TAPS / cutoff
        val table = kernelTable()
        for (i in 0 until outLen) {
            val center = i * ratio
            val lo = kotlin.math.ceil(center - reach).toInt().coerceAtLeast(0)
            val hi = kotlin.math.floor(center + reach).toInt().coerceAtMost(input.size - 1)
            var acc = 0.0
            var wsum = 0.0
            for (k in lo..hi) {
                val u = (k - center) * cutoff
                val pos = kotlin.math.abs(u) * TABLE_STEPS
                val idx = pos.toInt()
                if (idx >= table.size - 1) continue
                val w = table[idx] + (table[idx + 1] - table[idx]) * (pos - idx)
                acc += input[k] * w
                wsum += w
            }
            out[i] = if (wsum == 0.0) 0f else (acc / wsum).toFloat()
        }
        return out
    }

    /** |u| = 0..HALF_TAPS の窓付き sinc を細かく刻んだ表。 */
    private val kernel: DoubleArray by lazy {
        DoubleArray(HALF_TAPS * TABLE_STEPS + 2) { j ->
            val u = j.toDouble() / TABLE_STEPS
            val sinc = if (u == 0.0) 1.0 else sin(PI * u) / (PI * u)
            val win = if (u >= HALF_TAPS) 0.0 else 0.5 + 0.5 * kotlin.math.cos(PI * u / HALF_TAPS)
            sinc * win
        }
    }

    private fun kernelTable(): DoubleArray = kernel

    /** ステレオなど複数チャンネルが交互に並んだ PCM をモノラルにする。 */
    fun toMono(interleaved: FloatArray, channels: Int): FloatArray {
        if (channels <= 1) return interleaved
        val n = interleaved.size / channels
        return FloatArray(n) { i ->
            var s = 0f
            for (ch in 0 until channels) s += interleaved[i * channels + ch]
            s / channels
        }
    }
}
