package io.github.hakuukah.kunkunshi.core

import kotlin.math.abs
import kotlin.math.ln

/**
 * フレームごとの高さの候補から、つながりの自然な旋律を1本選ぶ（隠れマルコフモデルのビタビ法）。
 *
 * [MelodyPitchDetector] はフレームごとに「いちばん目立つ高さ」を選ぶので、伴奏の音が一瞬強くなると
 * そちらへ飛んでしまう。ここでは、各フレームの半音ごとの目立ち具合（[MelodyPitchDetector.salience]）を見て、
 * 「音が変わる回数が少なく、跳びが小さく、目立つ高さをなるべく通る」道筋を選ぶ。
 *
 * @param jumpCost 1半音離れるごとの罰（大きいほど跳びにくい）
 * @param changeCost 高さが変わるときの罰（大きいほど細かい揺れを無視する）
 * @param voicingCost 鳴っている⇔鳴っていないが切り替わるときの罰
 * @param unvoicedLevel 鳴っていない状態の当てはまり（目立ち具合がこれより低いフレームは無音を選びやすい）
 * @param jumpCap 跳びの罰はこの半音数で頭打ち（三線は合と七のような大きな跳びも普通にある）
 *
 * 値は涙そうそうの録画（教本64マス）と合成音のテストで選んだ（docs/DEVLOG.md 2026-12-16）。
 */
class MelodyTracker(
    val jumpCost: Double = 0.25,
    val changeCost: Double = 2.0,
    val voicingCost: Double = 3.0,
    val unvoicedLevel: Double = 0.25,
    val jumpCap: Int = 4,
) {
    fun track(
        frames: List<Frame>,
        salience: List<FloatArray?>,
        semitoneBase: Int,
        semitoneCount: Int,
        isCancelled: () -> Boolean = { false },
    ): List<Frame> {
        val n = frames.size
        if (n == 0 || salience.size != n) return frames
        val k = semitoneCount
        val u = k // 鳴っていない状態
        val states = k + 1
        val eps = 0.02
        val unvoicedEmit = ln(unvoicedLevel + eps)
        fun emit(t: Int, s: Int): Double {
            val sal = salience[t]
            if (s == u) return if (sal == null) 0.0 else unvoicedEmit
            if (sal == null) return ln(eps) * 3
            return ln(sal[2 * s].toDouble().coerceAtLeast(0.0) + eps)
        }
        val score = DoubleArray(states) { emit(0, it) }
        // 戻り道（どの状態から来たか）。状態は 41 個ほどなので 2 バイトで十分
        val back = Array(n) { ShortArray(states) }
        val next = DoubleArray(states)
        for (t in 1 until n) {
            if ((t and 1023) == 0 && isCancelled()) throw java.util.concurrent.CancellationException()
            // 鳴っている状態へ: 前が無音なら voicingCost、前が別の高さなら changeCost + 跳びの罰。
            // 全部の組を調べるので O(k²) だが、k は 40 程度なので5分の曲でも数千万回の足し算で済む
            var bestVoiced = 0
            for (s in 1 until k) if (score[s] > score[bestVoiced]) bestVoiced = s
            for (s in 0 until k) {
                var best = score[u] - voicingCost
                var arg = u
                if (score[s] > best) { best = score[s]; arg = s }
                for (p in 0 until k) {
                    if (p == s) continue
                    val v = score[p] - changeCost - jumpCost * minOf(abs(p - s), jumpCap)
                    if (v > best) { best = v; arg = p }
                }
                next[s] = best + emit(t, s)
                back[t][s] = arg.toShort()
            }
            val toU = maxOf(score[u], score[bestVoiced] - voicingCost)
            back[t][u] = (if (score[u] >= score[bestVoiced] - voicingCost) u else bestVoiced).toShort()
            next[u] = toU + emit(t, u)
            // 長い曲で値が小さくなり続けないよう、最大を 0 にそろえる（選ぶ道筋は変わらない）
            val top = next.max()
            for (i in 0 until states) score[i] = next[i] - top
        }
        val path = IntArray(n)
        path[n - 1] = (0 until states).maxBy { score[it] }
        for (t in n - 1 downTo 1) path[t - 1] = back[t][path[t]].toInt()
        return frames.mapIndexed { t, f ->
            val s = path[t]
            val sal = salience[t]
            if (s == u || sal == null) f.copy(midi = null)
            else if (f.midi != null && kotlin.math.round(f.midi).toInt() == semitoneBase + s) f
            else f.copy(midi = sal[2 * s + 1].toDouble(), clarity = maxOf(sal[2 * s].toDouble(), 0.0))
        }
    }
}
