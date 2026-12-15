package io.github.hakuukah.kunkunshi.core

/** 検出した1音。midi は小数（半音未満のずれを含む）。 */
data class DetectedNote(
    val startSec: Double,
    val endSec: Double,
    val midi: Double,
    val confidence: Double,
    /** 弾いた瞬間の音量の跳ね上がり（直前の何倍か）。撥弦の三線は大きく、歌は小さい。 */
    val attack: Double = 1.0,
)

/**
 * フレーム列を音の並びに区切る。
 *
 * 三線は弾いた瞬間に音量が跳ね上がり、その後減衰する。そこで
 * 「音量の急な立ち上がり」と「音程の変化」の両方を音の始まりとして扱う。
 */
class NoteSegmenter(
    private val onsetRatio: Double = 1.6,
    private val minGapSec: Double = 0.06,
    private val minNoteSec: Double = 0.05,
    private val pitchChangeSemitones: Double = 0.8,
    private val pitchChangeFrames: Int = 4,
    private val pitchStableSemitones: Double = 0.6,
    private val releaseFrames: Int = 6,
    /** 歌声向け。出だしのしゃくり（約0.06秒）を除いた音全体の中央値を高さにする。 */
    private val pitchFromWholeNote: Boolean = false,
) {
    fun segment(frames: List<Frame>): List<DetectedNote> {
        if (frames.size < 2) return emptyList()
        val hop = frames[1].timeSec - frames[0].timeSec
        val found = findOnsets(frames, hop)
        val onsets = found.map { it.first }
        val notes = ArrayList<DetectedNote>()
        val byAttack = ArrayList<Boolean>()
        for ((k, onset) in onsets.withIndex()) {
            val limit = if (k + 1 < onsets.size) onsets[k + 1] else frames.size
            // 無音が続いたら音の終わりとする
            var end = onset
            var silent = 0
            var i = onset
            while (i < limit) {
                if (frames[i].midi == null) {
                    silent++
                    if (silent >= releaseFrames) break
                } else {
                    silent = 0
                    end = i
                }
                i++
            }
            val voiced = (onset..end).mapNotNull { idx -> frames[idx].midi?.let { idx to it } }
            if (voiced.size < 3) continue
            val startSec = frames[onset].timeSec - hop / 2
            val endSec = frames[end].timeSec + hop / 2
            if (endSec - startSec < minNoteSec) continue
            // 弾いた直後の安定した部分（最初の0.3秒）の中央値を音の高さにする
            val head = if (pitchFromWholeNote) {
                voiced.filter { frames[it.first].timeSec - frames[onset].timeSec >= 0.06 }.ifEmpty { voiced }
            } else {
                voiced.filter { frames[it.first].timeSec - frames[onset].timeSec <= 0.3 }.ifEmpty { voiced }
            }
            val midi = median(head.map { it.second })
            val clarity = voiced.map { frames[it.first].clarity }.average()
            val voicedRatio = voiced.size.toDouble() / (end - onset + 1)
            val before = (maxOf(0, onset - 6) until onset).minOfOrNull { frames[it].rms } ?: 0.0
            val peak = (onset until minOf(limit, onset + 6)).maxOf { frames[it].rms }
            val attack = if (!found[k].second) 1.0 else (peak / before.coerceAtLeast(1e-4)).coerceAtMost(100.0)
            notes += DetectedNote(startSec, endSec, midi, (clarity * voicedRatio).coerceIn(0.0, 1.0), attack)
            byAttack += found[k].second
        }
        return mergeGlides(notes, byAttack)
    }

    /**
     * 弾き直しのない「高さの変化」で区切った音が、前の音と同じ高さなら1つにまとめる。
     * 歌声のしゃくりやビブラートで、同じ音が2つに割れるのを防ぐ。
     */
    private fun mergeGlides(notes: List<DetectedNote>, byAttack: List<Boolean>): List<DetectedNote> {
        val out = ArrayList<DetectedNote>(notes.size)
        for ((i, n) in notes.withIndex()) {
            val prev = out.lastOrNull()
            if (prev != null && !byAttack[i] && kotlin.math.abs(n.midi - prev.midi) < 0.5 && n.startSec - prev.endSec < 0.08) {
                out[out.size - 1] = prev.copy(endSec = n.endSec)
            } else {
                out += n
            }
        }
        return out
    }

    /** 音の始まりのフレームと、それが弾いた音量の立ち上がり（true）か高さの変化（false）か。 */
    private fun findOnsets(frames: List<Frame>, hop: Double): List<Pair<Int, Boolean>> {
        val minGap = (minGapSec / hop).toInt().coerceAtLeast(1)
        val onsets = ArrayList<Pair<Int, Boolean>>()
        var last = -minGap
        var currentPitch: Double? = null
        var changeRun = 0
        for (i in frames.indices) {
            val f = frames[i]
            val lookback = (maxOf(0, i - 5) until i).map { frames[it].rms }
            val floor = lookback.minOrNull() ?: 0.0
            val attack = f.midi != null && f.rms > floor * onsetRatio && (i == 0 || frames[i - 1].rms < f.rms)
            val wasSilent = i > 0 && frames[i - 1].midi == null && f.midi != null
            var isOnset = (attack || wasSilent) && i - last >= minGap
            if (!isOnset && f.midi != null && currentPitch != null &&
                kotlin.math.abs(f.midi - currentPitch) >= pitchChangeSemitones
            ) {
                changeRun++
                // 新しい高さが落ち着いてから区切る（しゃくりの途中の高さでは区切らない）
                val run = (i - changeRun + 1..i).mapNotNull { frames[it].midi }
                val stable = run.size == changeRun && (run.max() - run.min()) <= pitchStableSemitones
                if (!stable && changeRun >= pitchChangeFrames) changeRun = pitchChangeFrames - 1
                if (stable && changeRun >= pitchChangeFrames && i - last >= minGap) {
                    onsets += (i - pitchChangeFrames + 1) to false
                    last = i - pitchChangeFrames + 1
                    currentPitch = f.midi
                    changeRun = 0
                    continue
                }
            } else {
                changeRun = 0
            }
            if (isOnset) {
                // 立ち上がりの数フレームは音量が増え続けるので、山の手前まで進めて重複を避ける
                onsets += i to true
                last = i
                currentPitch = f.midi
            } else if (f.midi != null && currentPitch == null) {
                currentPitch = f.midi
            } else if (f.midi == null) {
                currentPitch = null
            }
        }
        return onsets
    }

    companion object {
        fun median(values: List<Double>): Double {
            val s = values.sorted()
            return if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2
        }
    }
}
