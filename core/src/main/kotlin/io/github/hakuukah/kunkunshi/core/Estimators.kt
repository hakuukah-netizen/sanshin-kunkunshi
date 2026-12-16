package io.github.hakuukah.kunkunshi.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sin

/** 合（男弦の開放）の高さを推定した結果。centsOffset は全体の高さのずれ（半音単位、-0.5〜0.5）。 */
data class RootEstimate(val rootMidi: Int, val centsOffset: Double, val fitRatio: Double)

object RootEstimator {
    /** 三線の合として現実的な範囲（E2〜D#4 付近）。 */
    val ROOT_RANGE = 40..63

    /**
     * @param melody 三線以外の曲のメロディーを三線に移すとき。合の高さは実際の楽器の高さではなく
     *   「どこまで移すか」なので、範囲を曲に合わせて広く探し、メロディーが表と音域に収まる移し方を選ぶ。
     */
    fun estimate(notes: List<DetectedNote>, tuning: Tuning, preferredRoot: Int = 48, melody: Boolean = false): RootEstimate {
        if (notes.isEmpty()) return RootEstimate(preferredRoot, 0.0, 0.0)
        // 三線は平均律からずれて調弦されることが多いので、まず全体のずれを円周平均で求める
        var sx = 0.0
        var sy = 0.0
        for (n in notes) {
            val a = 2 * PI * (n.midi - floor(n.midi))
            sx += cos(a) * n.confidence
            sy += sin(a) * n.confidence
        }
        var offset = atan2(sy, sx) / (2 * PI)
        if (offset > 0.5) offset -= 1.0
        if (offset < -0.5) offset += 1.0
        val semis = tuning.candidatesBySemitone.keys
        val total = notes.sumOf { it.confidence }.coerceAtLeast(1e-9)
        // 曲のいちばん低いあたりの音（下から5%）。三線の旋律は合の近くまで降りるので、合はこの音に近いはず
        val low = notes.map { it.midi - offset }.sorted().let { it[(it.size * 0.05).toInt()] }
        var best = RootEstimate(preferredRoot, offset, -1.0)
        var bestScore = Double.NEGATIVE_INFINITY
        // メロディーは中心（中央値）が合の1オクターブ下〜上あたりに来るよう、中心から探す範囲を決める
        val center = NoteSegmenter.median(notes.map { it.midi - offset })
        val range = if (melody) (center.roundToInt() - 21)..(center.roundToInt() + 3) else ROOT_RANGE
        for (root in range) {
            var fit = 0.0
            for (n in notes) {
                val s = (n.midi - offset).roundToInt() - root
                // 三線の範囲より上の音は、1オクターブ下で数える（歌を拾ったときなど。SymbolMapper と同じ扱い）
                val inTable = if (melody) s in semis
                else s in semis || (s > tuning.maxSemitone + 1 && s - 12 in semis)
                if (inTable) fit += n.confidence
            }
            val ratio = fit / total
            // 本調子では、合を完全4度ずらしても同じ文字の表に当てはまることが多い（例: 合 = E と A）。
            // そのときは、低い音が合に近いほうを選ぶ。さらに同点なら、よくある高さ（preferredRoot）に近いほう
            val gap = low - root
            // 歌を1オクターブ上で拾った場合もあるので、オクターブ違いは同じとみなす
            val lowPenalty = if (gap >= -1) (gap.coerceAtLeast(0.0) % 12.0) * 0.004 else 0.0
            val score = if (melody) {
                // メロディーの中心が三線の音域のまん中あたり（合の9半音上、中のあたり）に来る移し方を少し優先する
                ratio - abs(center - root - 9.0) * 0.008
            } else {
                ratio - lowPenalty - abs(root - preferredRoot) * 0.002
            }
            if (score > bestScore) {
                bestScore = score
                best = RootEstimate(root, offset, ratio)
            }
        }
        return best
    }
}

/**
 * @param beatTimes テンポの揺れについていく場合の、各拍（1マス）の頭の時刻。null なら一定のテンポ（bpm と firstBeatSec で決まる）。
 */
data class TempoEstimate(val bpm: Double, val firstBeatSec: Double, val beatTimes: List<Double>? = null)

object TempoEstimator {
    /**
     * 音の出だしが「拍か半拍」に最もよく乗るテンポと拍の位置を探す。
     * 速いテンポほど細かい格子になり当てはまりやすいので、民謡でよくある 100 前後を少し優先する。
     */
    fun estimate(
        notes: List<DetectedNote>,
        minBpm: Double = 50.0,
        maxBpm: Double = 200.0,
        fixedBpm: Double? = null,
    ): TempoEstimate {
        if (notes.size < 4) return TempoEstimate(fixedBpm ?: 100.0, notes.firstOrNull()?.startSec ?: 0.0)
        val onsets = notes.map { it.startSec }
        val weights = notes.map { 0.3 + it.confidence }
        val sigma = 0.025
        var best = TempoEstimate(100.0, onsets.first())
        var bestScore = Double.NEGATIVE_INFINITY
        var bpm = fixedBpm ?: minBpm
        val last = fixedBpm ?: maxBpm
        while (bpm <= last) {
            val beat = 60.0 / bpm
            val grid = beat / 2
            // 拍の頭は1拍ぶんの範囲で探す（半拍だけだと弱起の曲で表裏を取り違える）
            val phases = 48
            for (p in 0 until phases) {
                val phase = onsets.first() + beat * p / phases
                var fit = 0.0
                var onBeat = 0.0
                for (i in onsets.indices) {
                    val pos = (onsets[i] - phase) / grid
                    val d = (pos - pos.roundToInt()) * grid
                    val g = exp(-d * d / (2 * sigma * sigma)) * weights[i]
                    fit += g
                    if (pos.roundToInt() % 2 == 0) onBeat += g
                }
                // 表拍に多く乗るほうを拍の頭にする。格子が細かいほど当てはまりやすいので罰を入れる
                val prior = -0.5 * (ln(bpm / 100.0) / 0.35).let { it * it }
                val score = fit / onsets.size + 0.15 * onBeat / onsets.size + 0.08 * prior
                if (score > bestScore) {
                    bestScore = score
                    best = TempoEstimate(bpm, phase)
                }
            }
            bpm += 0.5
        }
        // 拍の頭を、最初の音を含む拍の頭まで戻す（それより前の無音にはマスを作らない）
        val beat = 60.0 / best.bpm
        var first = best.firstBeatSec
        while (first - onsets.first() > beat / 4) first -= beat
        return TempoEstimate(best.bpm, first)
    }
}
