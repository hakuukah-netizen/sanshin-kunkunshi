package io.github.hakuukah.kunkunshi.core

import kotlin.math.PI
import kotlin.math.sin

/** 音声ファイルの標本化周波数（44.1kHz など）を解析用の 16kHz に揃える。 */
object Resampler {
    const val ANALYSIS_RATE = 16000

    fun resample(input: FloatArray, fromRate: Int, toRate: Int = ANALYSIS_RATE): FloatArray {
        if (fromRate == toRate || input.isEmpty()) return input.copyOf()
        val ratio = fromRate.toDouble() / toRate
        val outLen = (input.size / ratio).toInt()
        val out = FloatArray(outLen)
        // 下げるときは折り返し雑音を防ぐため、窓付き sinc で帯域を絞る
        val cutoff = minOf(1.0, 1.0 / ratio)
        val half = 8
        for (i in 0 until outLen) {
            val center = i * ratio
            val c = center.toInt()
            var acc = 0.0
            var wsum = 0.0
            for (k in c - half * ratio.toInt().coerceAtLeast(1)..c + half * ratio.toInt().coerceAtLeast(1)) {
                if (k < 0 || k >= input.size) continue
                val t = (k - center) * cutoff
                val sinc = if (t == 0.0) 1.0 else sin(PI * t) / (PI * t)
                val win = 0.5 + 0.5 * kotlin.math.cos(PI * (k - center) / (half * ratio.coerceAtLeast(1.0) + 1))
                val w = sinc * win
                acc += input[k] * w
                wsum += w
            }
            out[i] = if (wsum == 0.0) 0f else (acc / wsum).toFloat()
        }
        return out
    }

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
