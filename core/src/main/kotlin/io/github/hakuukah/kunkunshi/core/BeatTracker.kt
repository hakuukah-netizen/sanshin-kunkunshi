package io.github.hakuukah.kunkunshi.core

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt

/**
 * 演奏のテンポの揺れについていく拍の位置の推定（動的計画法によるビート追跡）。
 *
 * [TempoEstimator] は曲全体で一定のテンポを1つ選ぶ。人の演奏は少しずつ速くなったり遅くなったりするので、
 * 一曲まるごと（数分）を一定のテンポで区切ると、途中から拍と音がずれて1マスずつずれていく。
 * そこで、全体のテンポを出発点にして、拍の間隔を少しずつ変えながら音の出だしに最もよく合う拍の並びを探す。
 *
 * やり方（Ellis 2007 の動的計画法を、拍の間隔も状態に持つ形にしたもの）:
 * - 音の出だしの位置に山を置いた「出だしらしさ」の列を作る（1拍 [FRAMES_PER_BEAT] コマ）。
 * - 「時刻 t に拍があり、直前の拍との間隔が p」の得点を、1つ前の拍の得点から順に求める。
 *   間隔は前の拍から1コマずつしか変えられない（テンポはなめらかに変わる）。
 * - 半拍の位置の音も少し得点に入れる（三線は半拍で弾くことも多い）。
 * - 何もない所に拍を置くと平均ぶん減点する（拍を詰め込んでテンポが速くなるのを防ぐ）。
 *
 * 一定のテンポで十分に合うとき（揺れの小さい演奏や短い録音）は、一定のテンポのままにする。
 */
object BeatTracker {
    /** 1拍をおよそ何コマに分けるか。拍の間隔はこのコマ単位で少しずつ変わる（1コマ ≒ 1.25%）。 */
    const val FRAMES_PER_BEAT = 80

    /** 計算に使う表の大きさの上限（コマ数 × 間隔の候補数）。おおよそ 25MB。超える長さの録音は一定テンポのまま。 */
    const val MAX_CELLS = 5_000_000L

    /** 拍の間隔を、全体のテンポからどこまで変えてよいか（±割合）。 */
    const val SPREAD = 0.15

    /** 拍の間隔を1コマ変えるごとの減点。小さいほどテンポの変化に素早くついていく。 */
    const val CHANGE_PENALTY = 0.3

    /** 半拍の位置の音の重み。 */
    const val HALF_WEIGHT = 0.5

    /** 揺れについていく拍の並びが、一定テンポよりこの倍率以上よく合うときだけ使う。 */
    const val PREFER_RATIO = 1.2

    private const val SIGMA = 0.02

    /**
     * @param tempo 一定のテンポでの推定（出発点）
     * @return 揺れについていくほうがよく合えば beatTimes つきの推定、そうでなければ [tempo] のまま
     */
    fun track(notes: List<DetectedNote>, tempo: TempoEstimate, durationSec: Double): TempoEstimate {
        if (notes.size < 8) return tempo
        val beats = follow(notes, 60.0 / tempo.bpm, durationSec) ?: return tempo
        if (beats.size < 4) return tempo
        val uniformFit = fit(notes, halfGrid(uniformBeats(tempo, notes, durationSec)))
        val followFit = fit(notes, halfGrid(beats))
        if (followFit < uniformFit * PREFER_RATIO) return tempo
        // 最初の音を含む拍から始める（それより前の拍は捨てる）
        val first = notes.minOf { it.startSec }
        val all = ArrayList(beats)
        // 追跡が最初の音より後から始まったときは、最初の拍の間隔で前に延ばす
        while (all[0] - first > (all[1] - all[0]) / 4) all.add(0, all[0] - (all[1] - all[0]))
        val startIdx = all.indices.lastOrNull { all[it] <= first + beatAt(all, it) / 4 } ?: 0
        val used = all.subList(startIdx, all.size).toList()
        val diffs = used.zipWithNext { a, b -> b - a }.sorted()
        val bpm = 60.0 / diffs[diffs.size / 2]
        return TempoEstimate((bpm * 2).roundToInt() / 2.0, used.first(), used)
    }

    private fun beatAt(beats: List<Double>, i: Int): Double =
        if (i + 1 < beats.size) beats[i + 1] - beats[i] else beats[i] - beats[i - 1]

    /** 揺れについていく拍の時刻の並び。求められないときは null。 */
    fun follow(notes: List<DetectedNote>, periodSec: Double, durationSec: Double): List<Double>? {
        // 1秒あたりのコマ数。テンポによらず1拍がおよそ同じコマ数になるようにする
        val fps = (FRAMES_PER_BEAT / periodSec).coerceIn(50.0, 400.0)
        val end = maxOf(durationSec, notes.maxOf { it.endSec }) + periodSec
        val n = (end * fps).toInt()
        val p0 = periodSec * fps
        val pMin = (p0 * (1 - SPREAD)).toInt().coerceAtLeast(2)
        val pMax = (p0 * (1 + SPREAD)).toInt().coerceAtLeast(pMin)
        val np = pMax - pMin + 1
        if (n <= 0 || n.toLong() * np > MAX_CELLS) return null
        val o = onsetEnvelope(notes, n, fps)
        val mean = o.average()
        // score[t*np + k]: 時刻 t に拍があり、直前の拍との間隔が pMin + k のときの最高点
        val score = FloatArray(n * np)
        // back: 1つ前の拍の間隔の番号の変化（-1, 0, +1）。始まりは 2
        val back = ByteArray(n * np)
        val base = mean * (1 + HALF_WEIGHT)
        for (t in 0 until n) {
            for (k in 0 until np) {
                val p = pMin + k
                val half = if (t - p / 2 >= 0) o[t - p / 2] else 0.0
                val local = o[t] + HALF_WEIGHT * half - base
                var best = 0.0
                var bk = 2
                val tp = t - p
                if (tp >= 0) {
                    for (dk in -1..1) {
                        val k2 = k + dk
                        if (k2 !in 0 until np) continue
                        val v = score[tp * np + k2] - CHANGE_PENALTY * abs(dk)
                        if (v > best) {
                            best = v
                            bk = dk
                        }
                    }
                }
                score[t * np + k] = (local + best).toFloat()
                back[t * np + k] = bk.toByte()
            }
        }
        // 最後の拍1つぶんの範囲で最高点の所から、さかのぼって拍を集める
        var bestIdx = -1
        var bestV = Float.NEGATIVE_INFINITY
        for (i in (n - pMax - 1).coerceAtLeast(0) * np until n * np) {
            if (score[i] > bestV) {
                bestV = score[i]
                bestIdx = i
            }
        }
        if (bestIdx < 0) return null
        var t = bestIdx / np
        var k = bestIdx % np
        val out = ArrayList<Double>()
        out += t.toDouble() / fps
        while (true) {
            val dk = back[t * np + k].toInt()
            if (dk == 2) break
            t -= pMin + k
            k += dk
            out += t.toDouble() / fps
        }
        out.reverse()
        return out
    }

    /** 音の出だしごとに小さな山（幅 [SIGMA] 秒）を置いた列。自信のある音ほど高い。 */
    internal fun onsetEnvelope(notes: List<DetectedNote>, n: Int, fps: Double): DoubleArray {
        val o = DoubleArray(n)
        val w = (4 * SIGMA * fps).toInt() + 1
        for (note in notes) {
            val c = note.startSec * fps
            val from = (c.toInt() - w).coerceAtLeast(0)
            val to = (c.toInt() + w).coerceAtMost(n - 1)
            for (t in from..to) {
                val d = (t - c) / fps
                o[t] += (0.3 + note.confidence) * exp(-d * d / (2 * SIGMA * SIGMA))
            }
        }
        return o
    }

    private fun uniformBeats(tempo: TempoEstimate, notes: List<DetectedNote>, durationSec: Double): List<Double> {
        val beat = 60.0 / tempo.bpm
        val end = maxOf(durationSec, notes.maxOf { it.endSec }) + beat
        val count = ((end - tempo.firstBeatSec) / beat).toInt() + 1
        return List(count.coerceAtLeast(2)) { tempo.firstBeatSec + it * beat }
    }

    /**
     * 拍の時刻の並びを半拍ごとの格子にする（偶数番目が拍の頭）。
     * 前後は端の拍の間隔のまま延ばす（拍の外にある音も、いちばん近い格子に入れられるように）。
     */
    fun halfGrid(beats: List<Double>, extend: Int = 8): DoubleArray {
        require(beats.size >= 2)
        val first = beats[1] - beats[0]
        val last = beats[beats.size - 1] - beats[beats.size - 2]
        val all = ArrayList<Double>(beats.size + 2 * extend)
        for (i in extend downTo 1) all += beats[0] - first * i
        all += beats
        for (i in 1..extend) all += beats.last() + last * i
        val out = DoubleArray(2 * (all.size - 1) + 1)
        for (i in 0 until all.size - 1) {
            out[2 * i] = all[i]
            out[2 * i + 1] = (all[i] + all[i + 1]) / 2
        }
        out[out.size - 1] = all.last()
        // 先頭の延長分を除いて、beats[0] が 0 番になるようにする
        return out.copyOfRange(2 * extend, out.size)
    }

    /** 音の出だしが格子にどれだけよく乗るか（[TempoEstimator] と同じ物差し）。 */
    internal fun fit(notes: List<DetectedNote>, grid: DoubleArray): Double {
        var total = 0.0
        for (note in notes) {
            val i = nearest(grid, note.startSec)
            val d = note.startSec - grid[i]
            val g = exp(-d * d / (2 * 0.025 * 0.025)) * (0.3 + note.confidence)
            total += g
            if (i % 2 == 0) total += 0.15 * g
        }
        return total / notes.size
    }

    /** 並んだ格子の中で t にいちばん近い番号（t が格子より前なら 0）。 */
    fun nearest(grid: DoubleArray, t: Double): Int {
        var lo = 0
        var hi = grid.size - 1
        if (t <= grid[0]) return 0
        if (t >= grid[hi]) return hi
        while (hi - lo > 1) {
            val mid = (lo + hi) ushr 1
            if (grid[mid] <= t) lo = mid else hi = mid
        }
        return if (t - grid[lo] <= grid[hi] - t) lo else hi
    }
}
