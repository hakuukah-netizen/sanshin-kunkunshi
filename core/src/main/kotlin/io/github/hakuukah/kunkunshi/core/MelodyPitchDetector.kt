package io.github.hakuukah.kunkunshi.core

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * いくつもの音が同時に鳴っている録音（歌・ベース・伴奏つき）から、いちばん目立つ旋律の高さを取る。
 *
 * YIN（[PitchDetector]）は1音だけのときは正確だが、ベースや和音が重なると高さを取れなくなる。
 * こちらは周波数ごとの強さを求め、「基本の高さとその整数倍（倍音）がそろって強い高さ」を選ぶ
 * （倍音和、harmonic summation）。ベースは低すぎて候補に入らず、伸ばしている和音は倍音が少ないので選ばれにくい。
 */
class MelodyPitchDetector(
    private val sampleRate: Int,
    private val windowSize: Int = 2048,
    val hopSize: Int = 160,
    private val minMidi: Double = 45.0,
    private val maxMidi: Double = 84.0,
    private val stepSemitones: Double = 0.1,
    private val harmonics: Int = 8,
    private val silenceRms: Double = 0.01,
    private val minClarity: Double = 0.35,
) {
    private val fftSize = windowSize * 2
    private val window = DoubleArray(windowSize) { 0.5 - 0.5 * cos(2 * PI * it / (windowSize - 1)) }
    private val candidates = generateSequence(minMidi) { it + stepSemitones }.takeWhile { it <= maxMidi }.toList().toDoubleArray()
    private val weights = DoubleArray(harmonics) { 0.84.pow(it) }

    /** 半音ごとの候補（[MelodyTracker] で使う）。semitones[k] = minMidi を切り上げた高さ + k。 */
    val semitoneBase: Int = kotlin.math.ceil(minMidi).toInt()
    val semitoneCount: Int = kotlin.math.floor(maxMidi).toInt() - semitoneBase + 1

    /**
     * フレームごとの「半音ごとの目立ち具合」。[analyze] で [keepSalience] のときだけ埋まる。
     * 無音のフレームは null。値は (強さ, 細かい高さ) の組を交互に並べたもの。
     */
    var salience: List<FloatArray?> = emptyList()
        private set
    var keepSalience: Boolean = false

    fun analyze(samples: FloatArray, isCancelled: () -> Boolean = { false }): List<Frame> {
        val frames = ArrayList<Frame>()
        if (samples.size < windowSize) return frames
        val re = DoubleArray(fftSize)
        val im = DoubleArray(fftSize)
        val mag = DoubleArray(fftSize / 2 + 1)
        val sal = DoubleArray(candidates.size)
        val binHz = sampleRate.toDouble() / fftSize
        var start = 0
        var last: Frame? = null
        val salOut = ArrayList<FloatArray?>()
        var lastSal: FloatArray? = null
        while (start + windowSize <= samples.size) {
            if ((frames.size and 255) == 0 && isCancelled()) throw java.util.concurrent.CancellationException()
            val time = (start + windowSize / 2).toDouble() / sampleRate
            // 音量は短い窓（YIN と同じ 1024）で測る。音の出だしを見つけるのに使うため
            val rms = PitchDetector.rms(samples, start + windowSize / 4, windowSize / 2)
            if (rms < silenceRms) {
                frames += Frame(time, null, rms, 0.0).also { last = null }
                if (keepSalience) salOut += null
                start += hopSize
                continue
            }
            // 高さは2フレームに1回だけ計算して、間は前の値を使う（計算を半分にする。窓が長いので精度は変わらない）
            val prev = last
            if (frames.size % 2 == 1 && prev != null) {
                frames += Frame(time, prev.midi, rms, prev.clarity).also { last = null }
                if (keepSalience) salOut += lastSal
                start += hopSize
                continue
            }
            for (i in 0 until fftSize) {
                re[i] = if (i < windowSize) samples[start + i] * window[i] else 0.0
                im[i] = 0.0
            }
            fft(re, im)
            // 振幅を圧縮して、大きい音1つに引っぱられにくくする
            for (k in mag.indices) mag[k] = sqrt(sqrt(re[k] * re[k] + im[k] * im[k]))
            var best = -1
            for ((c, m) in candidates.withIndex()) {
                val f0 = midiToHz(m)
                var s = 0.0
                for (h in 1..harmonics) {
                    val bin = f0 * h / binHz
                    if (bin >= mag.size - 2) break
                    s += weights[h - 1] * peakNear(mag, bin)
                }
                sal[c] = s
                if (best < 0 || s > sal[best]) best = c
            }
            // 1オクターブ下の候補は、その奇数倍音（基本の高さの 1, 3, 5 倍）にも音があるときだけ選ぶ。
            // 偶数倍音は今の候補の倍音と重なるので、それだけでは本当に低い音か区別できない
            val octaveDown = best - (12 / stepSemitones).toInt()
            if (octaveDown >= 0 && sal[octaveDown] > sal[best] * 0.9) {
                val f = midiToHz(candidates[octaveDown])
                val odd = peakNear(mag, f / binHz) + peakNear(mag, 3 * f / binHz)
                val even = peakNear(mag, 2 * f / binHz) + peakNear(mag, 4 * f / binHz)
                if (odd > even * 0.35) best = octaveDown
            }
            val sorted = sal.sortedArray()
            val median = sorted[sorted.size / 2]
            val clarity = if (sal[best] <= 0) 0.0 else ((sal[best] - median) / sal[best]).coerceIn(0.0, 1.0)
            val midi = if (clarity >= minClarity) refine(mag, candidates[best], binHz) else null
            frames += Frame(time, midi, rms, clarity).also { last = it }
            if (keepSalience) {
                val out = FloatArray(semitoneCount * 2)
                val med = median
                val top = sorted.last().coerceAtLeast(1e-9)
                for (c in candidates.indices) {
                    val k = kotlin.math.round(candidates[c]).toInt() - semitoneBase
                    if (k !in 0 until semitoneCount) continue
                    val v = ((sal[c] - med) / top).toFloat()
                    if (v > out[2 * k]) { out[2 * k] = v; out[2 * k + 1] = candidates[c].toFloat() }
                }
                for (k in 0 until semitoneCount) if (out[2 * k + 1] == 0f) out[2 * k + 1] = (semitoneBase + k).toFloat()
                salOut += out
                lastSal = out
            }
            start += hopSize
        }
        if (keepSalience) salience = salOut
        return frames
    }

    /** bin の近く（±1）でいちばん大きい値。 */
    private fun peakNear(mag: DoubleArray, bin: Double): Double {
        val b = bin.toInt()
        var m = 0.0
        for (k in maxOf(0, b - 1)..minOf(mag.size - 1, b + 2)) if (mag[k] > m) m = mag[k]
        return m
    }

    /** 倍音の山の位置から、高さを細かく求める。 */
    private fun refine(mag: DoubleArray, midi: Double, binHz: Double): Double {
        val f0 = midiToHz(midi)
        var sumW = 0.0
        var sumF = 0.0
        for (h in 1..4) {
            val target = f0 * h / binHz
            var k = target.toInt()
            for (j in maxOf(1, target.toInt() - 1)..minOf(mag.size - 2, target.toInt() + 2)) if (mag[j] > mag[k]) k = j
            if (k <= 0 || k >= mag.size - 1) continue
            val a = mag[k - 1]; val b = mag[k]; val c = mag[k + 1]
            val den = a - 2 * b + c
            val p = if (den == 0.0) 0.0 else 0.5 * (a - c) / den
            val f = (k + p) * binHz / h
            // 候補から半音の半分以上ずれた山は別の音なので使わない
            if (kotlin.math.abs(PitchDetector.hzToMidi(f) - midi) > 0.5) continue
            sumW += b
            sumF += b * f
        }
        return if (sumW == 0.0) midi else PitchDetector.hzToMidi(sumF / sumW)
    }

    companion object {
        fun midiToHz(m: Double): Double = 440.0 * 2.0.pow((m - 69) / 12)

        /** その場で計算する基数2の FFT。 */
        fun fft(re: DoubleArray, im: DoubleArray) = Fft.transform(re, im)
    }
}
