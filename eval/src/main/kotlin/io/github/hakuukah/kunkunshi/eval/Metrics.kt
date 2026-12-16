package io.github.hakuukah.kunkunshi.eval

import io.github.hakuukah.kunkunshi.core.Score
import io.github.hakuukah.kunkunshi.core.Transcription
import kotlin.math.abs
import kotlin.math.roundToInt

/** 推定した1音（秒と高さ）。 */
data class EstNote(val onsetSec: Double, val midi: Double)

/**
 * 1つの音源の結果。値がないもの（正解が分からないもの）は null。
 *
 * - noteF   : 検出した音（工工四にする前）の一致（F 値、0〜1）。始まり ±0.1 秒・高さ ±0.5 半音。オクターブ違いは許す
 * - scoreF  : 工工四の文字を音に戻したものの一致（F 値）。始まりは ±1/4 拍。移調を許す（三線の曲はオクターブだけ）
 * - kks     : 工工四の文字の並びの一致率（編集距離）。○ とのばしは数えない
 * - kksRest : 同じく ○ も含めた一致率（教本どおりのリズムの書き方まで合っているか）
 * - rootOk  : 合の高さが正しいか（オクターブ違いも正しいとみなす）
 * - tempoRatio : 推定テンポ ÷ 正解テンポ（1.0 が正しい、2.0 は倍で取った）
 */
data class ItemResult(
    val id: String,
    val method: String,
    val noteF: Double?,
    val scoreF: Double?,
    val kks: Double?,
    val kksRest: Double?,
    val rootOk: Boolean?,
    val tempoRatio: Double?,
    val seconds: Double,
    val shift: Int?,
)

object Metrics {
    /**
     * 音ごとの一致の F 値（mir_eval の考え方: 1つの正解に1つの推定まで。対応づけは貪欲法なので、最大の対応よりわずかに厳しめ）。
     * @param octaveFree オクターブ違いを正しいとみなす
     */
    fun noteF(ref: List<RefNote>, est: List<EstNote>, onsetTol: Double, pitchTol: Double = 0.5, octaveFree: Boolean = false, shift: Int = 0): Double {
        if (ref.isEmpty() && est.isEmpty()) return 1.0
        if (ref.isEmpty() || est.isEmpty()) return 0.0
        val matched = matchCount(ref, est, onsetTol, pitchTol, octaveFree, shift)
        val p = matched.toDouble() / est.size
        val r = matched.toDouble() / ref.size
        return if (p + r == 0.0) 0.0 else 2 * p * r / (p + r)
    }

    private fun matchCount(ref: List<RefNote>, est: List<EstNote>, onsetTol: Double, pitchTol: Double, octaveFree: Boolean, shift: Int): Int {
        val sortedEst = est.sortedBy { it.onsetSec }
        val used = BooleanArray(sortedEst.size)
        var matched = 0
        var lo = 0
        for (r in ref.sortedBy { it.onsetSec }) {
            while (lo < sortedEst.size && sortedEst[lo].onsetSec < r.onsetSec - onsetTol) lo++
            var best = -1
            var bestD = Double.MAX_VALUE
            var j = lo
            while (j < sortedEst.size && sortedEst[j].onsetSec <= r.onsetSec + onsetTol) {
                if (!used[j]) {
                    var d = sortedEst[j].midi - shift - r.midi
                    if (octaveFree) d -= 12 * (d / 12).roundToInt()
                    val dt = abs(sortedEst[j].onsetSec - r.onsetSec)
                    if (abs(d) <= pitchTol && dt < bestD) { best = j; bestD = dt }
                }
                j++
            }
            if (best >= 0) { used[best] = true; matched++ }
        }
        return matched
    }

    /** 工工四の文字を、鳴らす音（秒と高さ）に戻す。 */
    fun scoreNotes(score: Score): List<EstNote> {
        val beat = 60.0 / score.bpm
        val out = ArrayList<EstNote>()
        for ((i, c) in score.cells.withIndex()) {
            for ((k, s) in c.slots.withIndex()) {
                val sym = s.symbol ?: continue
                val t = if (score.compact) s.sourceSec ?: continue else score.firstBeatSec + (i + 0.5 * k) * beat
                out += EstNote(t, (score.rootMidi + score.tuning.semitoneOf(sym)).toDouble())
            }
        }
        return out
    }

    /** 移調を許して、いちばん合う移し方で比べる。三線の曲（[anyShift] = false）はオクターブ違いだけ許す。 */
    fun bestShiftF(ref: List<RefNote>, est: List<EstNote>, onsetTol: Double, anyShift: Boolean): Pair<Double, Int> {
        val shifts = if (anyShift) (-24..24).sortedBy { kotlin.math.abs(it) } else listOf(0, -12, 12, -24, 24)
        var best = -1.0 to 0
        for (s in shifts) {
            val f = noteF(ref, est, onsetTol, shift = s)
            if (f > best.first + 1e-9) best = f to s
        }
        return best
    }

    /** 文字の並びの一致率（1 - 編集距離 / 正解の長さ、0 未満は 0）。 */
    fun sequenceAccuracy(expected: List<String>, got: List<String>): Double {
        if (expected.isEmpty()) return if (got.isEmpty()) 1.0 else 0.0
        var prev = IntArray(got.size + 1) { it }
        for (i in 1..expected.size) {
            val cur = IntArray(got.size + 1)
            cur[0] = i
            for (j in 1..got.size) {
                cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (expected[i - 1] == got[j - 1]) 0 else 1)
            }
            prev = cur
        }
        return (1.0 - prev[got.size].toDouble() / expected.size).coerceAtLeast(0.0)
    }

    /** 工工四の文字の並び。のばしの空欄も、正解の書き方（弾かない拍は ○）に合わせて ○ にする。 */
    fun labels(score: Score): List<String> = score.cells.flatMap { c -> c.slots.map { it.label.ifEmpty { "○" } } }

    private fun symbolsOnly(x: List<String>) = x.filter { it != "○" && it != "・" }

    /** 先頭と最後の ○ やのばしは比べない（音の出だしの前後）。 */
    private fun trim(x: List<String>) = x.dropWhile { it == "○" || it == "・" }.dropLastWhile { it == "○" || it == "・" }

    fun evaluate(item: EvalItem, method: String, t: Transcription, seconds: Double): ItemResult {
        val ref = item.reference
        val score = t.score
        val raw = t.notes.map { EstNote(it.startSec, it.midi) }
        val noteF = if (ref.notes.isEmpty()) null else noteF(ref.notes, raw, 0.1, octaveFree = true)
        val refBeat = ref.bpm?.let { 60.0 / it } ?: (60.0 / score.bpm)
        val (scoreF, shift) = if (ref.notes.isEmpty()) null to null
        else bestShiftF(ref.notes, scoreNotes(score), (refBeat / 4).coerceAtLeast(0.08), anyShift = item.options.melody)
        val got = labels(score)
        val altOk = ref.rootMidi != null && ((score.rootMidi % 12 + 12) % 12) in ref.altRootClasses
        val refCells = if (altOk && ref.cellsForRoot != null) ref.cellsForRoot.invoke(score.rootMidi) else ref.cells
        val kks = refCells?.let { sequenceAccuracy(symbolsOnly(it.flatten()), symbolsOnly(got)) }
        val kksRest = refCells?.let { sequenceAccuracy(trim(it.flatten()), trim(got)) }
        val rootOk = ref.rootMidi?.let { ((score.rootMidi - it) % 12 + 12) % 12 == 0 || altOk }
        val tempoRatio = ref.bpm?.let { score.bpm / it }
        return ItemResult(item.id, method, noteF, scoreF, kks, kksRest, rootOk, tempoRatio, seconds, shift)
    }
}
