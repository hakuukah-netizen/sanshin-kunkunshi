package io.github.hakuukah.kunkunshi.core

import java.util.concurrent.CancellationException
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 音の高さを推定する学習済みモデルの呼び出し口。SwiftF0（Lars Nieradzik、MIT ライセンス）と同じ形で、
 * 16kHz モノラルの音を受け取り、[NeuralPitchDetector.MODEL_HOP] サンプルごとの「高さ（Hz）」と「確かさ（0〜1）」を返す。
 * アプリでは ONNX Runtime で動かし、テストでは偽物を使う。
 */
fun interface FramePitchModel {
    /** @return (高さ Hz, 確かさ)。どちらも 256 サンプルごと、長さは audio.size / 256 前後。 */
    fun pitch(audio: FloatArray): Pair<FloatArray, FloatArray>
}

/**
 * 学習済みモデル（SwiftF0）で旋律の高さを取る。倍音和（[MelodyPitchDetector]）より、伴奏や歌が重なっても
 * 旋律の音を取り違えにくい（涙そうそうの前奏・夏の影の比較は docs/DEVLOG.md）。
 *
 * 出力は [MelodyPitchDetector] と同じ時刻・同じ音量のフレームにそろえるので、音の区切りから後ろは同じ処理を使える。
 * 長い録音は [windowFrames] ごとに、前後に少し余分を付けて区切って渡す（区切り目でも結果が変わらない幅）。
 */
class NeuralPitchDetector(
    private val model: FramePitchModel,
    private val sampleRate: Int = 16000,
    /** これより確かさが低いフレームは「音なし」とする。 */
    private val voicedThreshold: Double = 0.5,
    /**
     * モデルの確かさを、倍音和の「はっきり度」と同じくらいの大きさに直す係数。
     * 後ろの処理（裏拍を書くか、要確認にするか）のしきい値は倍音和に合わせて決めてあるため。
     */
    private val confidenceScale: Double = 0.7,
    private val windowFrames: Int = WINDOW_FRAMES,
    private val windowSize: Int = 2048,
    val hopSize: Int = 160,
    private val silenceRms: Double = 0.01,
) {
    init {
        require(sampleRate == 16000) { "SwiftF0 は 16kHz の音だけを受け付ける" }
    }

    fun analyze(samples: FloatArray, isCancelled: () -> Boolean = { false }): List<Frame> {
        val frames = ArrayList<Frame>()
        if (samples.size < windowSize) return frames
        val (hz, conf) = runModel(samples, isCancelled)
        var start = 0
        while (start + windowSize <= samples.size) {
            if ((frames.size and 255) == 0 && isCancelled()) throw CancellationException()
            val time = (start + windowSize / 2).toDouble() / sampleRate
            val rms = PitchDetector.rms(samples, start + windowSize / 4, windowSize / 2)
            val k = (time * sampleRate / MODEL_HOP).roundToInt().coerceIn(0, hz.size - 1)
            val c = if (hz.isEmpty()) 0.0 else conf[k].toDouble()
            val voiced = hz.isNotEmpty() && rms >= silenceRms && c >= voicedThreshold && hz[k] > 0f
            frames += if (voiced) {
                Frame(time, PitchDetector.hzToMidi(hz[k].toDouble()), rms, (c * confidenceScale).coerceIn(0.0, 1.0))
            } else {
                Frame(time, null, rms, 0.0)
            }
            start += hopSize
        }
        return frames
    }

    /** 区切って（前後に [LEFT_FRAMES]・[LOOKAHEAD_FRAMES] の余分を付けて）モデルを呼び、つなげる。 */
    private fun runModel(x: FloatArray, isCancelled: () -> Boolean): Pair<FloatArray, FloatArray> {
        val n = maxOf(1, x.size / MODEL_HOP)
        val hz = FloatArray(n)
        val conf = FloatArray(n)
        var start = 0
        while (start < n) {
            if (isCancelled()) throw CancellationException()
            val end = minOf(start + windowFrames, n)
            val left = maxOf(0, start - LEFT_FRAMES)
            val to = if (end < n) minOf(x.size, (end + LOOKAHEAD_FRAMES) * MODEL_HOP) else x.size
            val part = x.copyOfRange(left * MODEL_HOP, to)
            val (ph, pc) = model.pitch(part)
            for (i in start until end) {
                val j = i - left
                if (j >= ph.size || j >= pc.size) break
                // ほぼ無音の所では、モデルがでたらめな高さを返すことがあるので使わない
                val peak = peak(x, i * MODEL_HOP, MODEL_HOP)
                hz[i] = ph[j]
                conf[i] = if (peak < SILENCE_PEAK) 0f else pc[j]
            }
            start = end
        }
        return hz to conf
    }

    private fun peak(x: FloatArray, from: Int, len: Int): Float {
        var m = 0f
        for (i in from until minOf(x.size, from + len)) m = maxOf(m, abs(x[i]))
        return m
    }

    companion object {
        /** モデルの1フレームの長さ（サンプル）。 */
        const val MODEL_HOP = 256

        /** 一度に渡すフレーム数（約30秒）。 */
        const val WINDOW_FRAMES = 1875

        /** モデルが見る範囲の外まで余分を付ける（SwiftF0 の作者の値。これで区切っても結果が変わらない）。 */
        const val LEFT_FRAMES = 11
        const val LOOKAHEAD_FRAMES = 10

        const val SILENCE_PEAK = 1e-3f

        /** モデルに探させる高さの範囲（Hz）。三線と歌の範囲より少し広く。 */
        const val FMIN_HZ = 50f
        const val FMAX_HZ = 1100f
    }
}
