package io.github.hakuukah.kunkunshi.core

import java.util.concurrent.CancellationException
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sqrt

/**
 * 分離モデルの呼び出し口。Spleeter（Deezer、MIT ライセンス）の歌用モデルと同じ形で、
 * 振幅スペクトル [2チャンネル, splits, 512フレーム, 1024周波数] を受け取り、同じ形の「歌の振幅」を返す。
 * アプリでは ONNX Runtime で動かし、テストでは偽物を使う。
 */
fun interface SpectrogramModel {
    fun vocals(magnitude: FloatArray, splits: Int): FloatArray
}

/**
 * 録音から歌声だけを取り出す（ボーカル分離）。メロディーモードで、伴奏の音を拾わないために使う。
 *
 * 16kHz の音を 44.1kHz に上げ、Spleeter と同じ STFT（4096 点、1024 ずらし）で振幅を求めてモデルに渡す。
 * 返ってきた歌の振幅を元の振幅で割った比（0〜1）を、元のスペクトルに掛けて音に戻す。
 * 長い曲でもメモリを使いすぎないよう、[segmentSec] ごとに区切り、[overlapSec] 重ねてなめらかにつなぐ。
 * 音はこの中だけで使い、保存も送信もしない。
 */
class VocalSeparator(
    private val segmentSec: Double = 20.0,
    private val overlapSec: Double = 1.0,
    private val model: SpectrogramModel,
) {
    constructor(model: SpectrogramModel) : this(20.0, 1.0, model)

    private val window = DoubleArray(N_FFT) { 0.5 - 0.5 * cos(2 * PI * it / N_FFT) }

    /** @param x 16kHz モノラル。@return 同じ長さの、歌だけの音（16kHz）。 */
    fun separate(
        x: FloatArray,
        isCancelled: () -> Boolean = { false },
        onProgress: (Double) -> Unit = {},
    ): FloatArray {
        val rate = Resampler.ANALYSIS_RATE
        val seg = (segmentSec * rate).toInt()
        val ov = (overlapSec * rate).toInt().coerceAtMost(seg / 2)
        val out = FloatArray(x.size)
        var start = 0
        while (start < x.size) {
            if (isCancelled()) throw CancellationException()
            val end = minOf(x.size, start + seg)
            val part = separateSegment(x.copyOfRange(start, end), isCancelled)
            // 前の区切りと重なる部分は、直線的に入れ替えてつなぐ
            for (i in part.indices) {
                val fadeIn = if (start > 0 && i < ov) (i + 0.5f) / ov else 1f
                out[start + i] = out[start + i] * (1f - fadeIn) + part[i] * fadeIn
            }
            onProgress(end.toDouble() / x.size)
            if (end == x.size) break
            start = end - ov
        }
        return out
    }

    private fun separateSegment(x16: FloatArray, isCancelled: () -> Boolean): FloatArray {
        val up = Resampler.resample(x16, Resampler.ANALYSIS_RATE, MODEL_RATE)
        val n = up.size
        // 前後に半窓、後ろにさらに1窓ぶん 0 を足す（最後まで窓がかかるように）
        val padded = DoubleArray(N_FFT / 2 + n + N_FFT / 2 + N_FFT)
        for (i in 0 until n) padded[N_FFT / 2 + i] = up[i].toDouble()
        val frames = 1 + (padded.size - N_FFT) / HOP
        val specRe = Array(frames) { FloatArray(BINS) }
        val specIm = Array(frames) { FloatArray(BINS) }
        val splits = ceil(frames.toDouble() / SPLIT).toInt()
        val mag = FloatArray(2 * splits * SPLIT * BINS)
        val re = DoubleArray(N_FFT)
        val im = DoubleArray(N_FFT)
        for (t in 0 until frames) {
            if ((t and 63) == 0 && isCancelled()) throw CancellationException()
            for (i in 0 until N_FFT) {
                re[i] = padded[t * HOP + i] * window[i]
                im[i] = 0.0
            }
            Fft.transform(re, im)
            for (k in 0 until BINS) {
                specRe[t][k] = re[k].toFloat()
                specIm[t][k] = im[k].toFloat()
                val m = sqrt(re[k] * re[k] + im[k] * im[k]).toFloat()
                // 2チャンネル（左右）に同じモノラルを入れる
                mag[t * BINS + k] = m
                mag[splits * SPLIT * BINS + t * BINS + k] = m
            }
        }
        if (isCancelled()) throw CancellationException()
        val voc = model.vocals(mag, splits)
        require(voc.size == mag.size) { "モデルの出力の大きさが違います（${voc.size}）" }
        // 音に戻す（重ね合わせ）
        val y = DoubleArray(padded.size)
        val norm = DoubleArray(padded.size)
        for (t in 0 until frames) {
            if ((t and 63) == 0 && isCancelled()) throw CancellationException()
            java.util.Arrays.fill(re, 0.0)
            java.util.Arrays.fill(im, 0.0)
            for (k in 0 until BINS) {
                val m = mag[t * BINS + k]
                // 左右の平均を歌の振幅とし、元の振幅との比（0〜1）をかける
                val v = (voc[t * BINS + k] + voc[splits * SPLIT * BINS + t * BINS + k]) / 2
                val gain = if (m <= 1e-8f) 0.0 else (v / m).toDouble().coerceIn(0.0, 1.0)
                re[k] = specRe[t][k] * gain
                im[k] = specIm[t][k] * gain
                if (k > 0) {
                    re[N_FFT - k] = re[k]
                    im[N_FFT - k] = -im[k]
                }
            }
            // 逆変換：共役をとって順変換し、もう一度共役をとって N で割る
            for (i in 0 until N_FFT) im[i] = -im[i]
            Fft.transform(re, im)
            for (i in 0 until N_FFT) {
                val s = re[i] / N_FFT * window[i]
                y[t * HOP + i] += s
                norm[t * HOP + i] += window[i] * window[i]
            }
        }
        val outUp = FloatArray(n) { i ->
            val p = N_FFT / 2 + i
            if (norm[p] < 1e-8) 0f else (y[p] / norm[p]).toFloat()
        }
        val down = Resampler.resample(outUp, MODEL_RATE, Resampler.ANALYSIS_RATE)
        return FloatArray(x16.size) { if (it < down.size) down[it] else 0f }
    }

    companion object {
        const val MODEL_RATE = 44100
        const val N_FFT = 4096
        const val HOP = 1024
        const val BINS = 1024
        const val SPLIT = 512
    }
}
