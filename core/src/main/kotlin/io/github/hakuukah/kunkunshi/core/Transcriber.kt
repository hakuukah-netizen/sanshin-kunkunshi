package io.github.hakuukah.kunkunshi.core

import kotlin.math.abs
import kotlin.math.roundToInt

/** 音の高さを工工四の文字に変える。 */
class SymbolMapper(
    private val tuning: Tuning,
    private val rootMidi: Int,
    private val centsOffset: Double,
    /** メロディーモードでは、合より低い音も1オクターブ上に移して書く（歌の低い音など）。 */
    private val foldLow: Boolean = false,
) {
    data class Mapped(val symbol: Symbol, val exact: Boolean, val deviation: Double)

    fun map(midi: Double, previous: Symbol?): Mapped {
        val rel = midi - centsOffset - rootMidi
        val semitone = rel.roundToInt()
        val deviation = abs(rel - semitone)
        val table = tuning.candidatesBySemitone
        val exact = table[semitone]
        if (exact != null) return Mapped(choose(exact, previous), true, deviation)
        // 三線の範囲より1オクターブ上下にずれた音（倍音や歌声を拾ったもの）は、オクターブを直して「要確認」にする
        // （範囲のすぐ外、1半音までのずれは調弦の狂いとみなして、いちばん近い文字に寄せる）
        // 合より低い音は三線では出ないので、上に移さない（ベースなどの音）
        if (semitone - tuning.maxSemitone > 1) {
            table[semitone - 12]?.let { return Mapped(choose(it, previous), false, deviation) }
        }
        if (foldLow && tuning.minSemitone - semitone > 1) {
            table[semitone + 12]?.let { return Mapped(choose(it, previous), false, deviation) }
        }
        // 表にない高さは、いちばん近い文字に寄せて「要確認」にする
        val nearest = table.keys.minBy { abs(it - rel) }
        return Mapped(choose(table.getValue(nearest), previous), false, abs(rel - nearest))
    }

    /** 同じ高さを複数の弦で出せるときは、前の音と同じ弦（指の移動が少ないほう）を選ぶ。 */
    private fun choose(candidates: List<Symbol>, previous: Symbol?): Symbol {
        if (candidates.size == 1 || previous == null) return candidates.first()
        return candidates.minBy { abs(it.string.ordinal - previous.string.ordinal) }
    }
}

/**
 * 音を拍の格子（1拍 = 1マス、半拍まで）に並べる。
 *
 * 音のないマスは2種類ある。前の音が鳴り続けている「のばし」（空白）と、音が止まっている「休み」（○）。
 * 通常は教本と同じく、弾かない拍を ○ にする（1マス = 1拍のリズムが残る）。
 * [compact] のときは、のばしの拍を省き、音が止まっている拍だけ ○ にする（リズムは分からなくなる）。
 */
object Quantizer {
    /** これより（半音単位で）外れた音は、三線の音ではないとみなす。 */
    const val MAX_DEVIATION = 1.5

    /** 裏拍（半拍）の音として書く最低の確かさ。 */
    var OFFBEAT_MIN_CONFIDENCE = 0.7

    fun quantize(
        notes: List<DetectedNote>,
        mapper: SymbolMapper,
        bpm: Double,
        firstBeatSec: Double,
        lowConfidence: Double = 0.45,
        compact: Boolean = false,
        /** テンポの揺れについていく拍の時刻（各マスの頭）。null なら bpm と firstBeatSec の一定の格子。 */
        beatTimes: List<Double>? = null,
    ): List<Cell> {
        if (notes.isEmpty()) return listOf(Cell.EMPTY)
        val half = 60.0 / bpm / 2
        val grid = beatTimes?.takeIf { it.size >= 2 }?.let { BeatTracker.halfGrid(it, extend = 0) }
        // 半拍の格子の何番目か。拍の時刻があればその格子、なければ一定の間隔
        fun halfIndex(t: Double): Int {
            if (grid == null) return ((t - firstBeatSec) / half).roundToInt().coerceAtLeast(0)
            if (t <= grid.last()) return BeatTracker.nearest(grid, t)
            // 最後の拍より後は、最後の間隔のまま延ばす
            val step = grid[grid.size - 1] - grid[grid.size - 2]
            return grid.size - 1 + ((t - grid.last()) / step).roundToInt()
        }
        fun halfTime(i: Int): Double {
            if (grid == null) return firstBeatSec + i * half
            if (i < grid.size) return grid[i]
            return grid.last() + (i - grid.size + 1) * (grid[grid.size - 1] - grid[grid.size - 2])
        }
        // 半拍の位置ごとに、いちばん自信のある音を1つだけ残す
        val byHalf = sortedMapOf<Int, DetectedNote>()
        for (n in notes) {
            val idx = halfIndex(n.startSec)
            val cur = byHalf[idx]
            if (cur == null || n.confidence > cur.confidence) byHalf[idx] = n
        }
        val lastHalf = byHalf.lastKey()
        val beats = lastHalf / 2 + 1
        val cells = ArrayList<Cell>(beats)
        var previous: Symbol? = null
        fun slotFor(n: DetectedNote?): Slot {
            if (n == null) return Slot(null)
            val m = mapper.map(n.midi, previous)
            // 三線で出せる高さから大きく外れた音（ベースや雑音）は書かない
            if (m.deviation > MAX_DEVIATION) return Slot.REST
            previous = m.symbol
            val check = !m.exact || n.confidence < lowConfidence || m.deviation > 0.35
            return Slot(m.symbol, n.confidence, check, n.startSec)
        }
        val ends = notes.map { it.startSec to it.endSec }
        for (b in 0 until beats) {
            val on = byHalf[2 * b]
            val off = byHalf[2 * b + 1]
            if (on == null && off == null) {
                if (!compact) {
                    // 弾かない拍は ○（教本と同じ書き方。のばしも休みも ○）
                    cells += Cell(listOf(Slot.REST))
                    continue
                }
                // 詰めるときは、のばしは省き、音が止まっている拍だけ ○（続く休みは1つ）
                val mid = halfTime(2 * b + 1)
                val sounding = ends.any { (s, e) -> s < mid && e > mid }
                if (!sounding && cells.lastOrNull()?.slots?.singleOrNull()?.rest != true) cells += Cell(listOf(Slot.REST))
                continue
            }
            val first = if (on == null) Slot.REST else slotFor(on)
            // 裏拍の音は、はっきりしたものだけ書く。表と同じ文字なら同じ音の続き（歌や伴奏の揺れ）とみなす
            val second = off?.takeIf { it.confidence >= OFFBEAT_MIN_CONFIDENCE }?.let { slotFor(it) }
                ?.takeIf { it.symbol != null && it.symbol != first.symbol }
            cells += if (second == null) Cell(listOf(first)) else Cell(listOf(first, second))
        }
        return cells.ifEmpty { listOf(Cell.EMPTY) }
    }
}

/** 解析の設定。null の項目は自動で推定する。 */
data class TranscribeOptions(
    val tuning: Tuning = Tuning.HONCHOSHI,
    val rootMidi: Int? = null,
    val bpm: Double? = null,
    val firstBeatSec: Double? = null,
    val title: String = "無題",
    val compact: Boolean = false,
    /** 三線以外の曲のメロディーを、三線で弾ける高さに移して書く。 */
    val melody: Boolean = false,
    /** 拍の時刻（各マスの頭）。bpm と一緒に指定すると、テンポの揺れについていく区切りをそのまま使う。 */
    val beatTimes: List<Double>? = null,
    /** テンポの揺れについていく拍の推定を使うか（オフにすると一定のテンポ）。 */
    val followTempo: Boolean = true,
)

/** 途中経過も含めた解析結果。修正画面で調弦やテンポを変えたときに音の検出からやり直さずに済む。 */
data class Transcription(
    val notes: List<DetectedNote>,
    val root: RootEstimate,
    val tempo: TempoEstimate,
    val score: Score,
)

/**
 * 音声（モノラル、-1〜1）から工工四の下書きを作る。
 * 音声はこの関数の中だけで使い、どこにも保存しない。
 */
class Transcriber(private val sampleRate: Int) {
    fun transcribe(
        samples: FloatArray,
        options: TranscribeOptions = TranscribeOptions(),
        isCancelled: () -> Boolean = { false },
    ): Transcription {
        val normalized = normalize(samples)
        // 歌や伴奏が重なっていても旋律を取れる倍音和の方式を使う（YIN より混ざった音に強い）
        val frames = MelodyPitchDetector(sampleRate).analyze(normalized, isCancelled)
        val segmenter = if (options.melody) NoteSegmenter(pitchFromWholeNote = true) else NoteSegmenter()
        val notes = withoutBass(segmenter.segment(frames).filter { it.midi in SANSHIN_MIDI_RANGE })
        return arrange(notes, options, samples.size.toDouble() / sampleRate)
    }

    companion object {
        /** 三線で出る音の高さの範囲（倍音や雑音を除くため）。 */
        val SANSHIN_MIDI_RANGE = 38.0..88.0

        /**
         * 旋律よりずっと低い音（ベースやギターの低音）を除く。
         * 三線の旋律は合（いちばん低い音）から1オクターブ半くらいの幅に収まる。
         * 高いほうの音（上から25%）より [BASS_BELOW] 半音以上低い音は旋律ではないとみなす。
         * （低い音がたくさん鳴る曲でも、高いほうの音を基準にすればずれない）
         */
        fun withoutBass(notes: List<DetectedNote>): List<DetectedNote> {
            if (notes.size < 8) return notes
            val sorted = notes.map { it.midi }.sorted()
            val upper = sorted[(sorted.size * 0.75).toInt().coerceAtMost(sorted.size - 1)]
            return notes.filter { it.midi > upper - BASS_BELOW }
        }

        const val BASS_BELOW = 16.0

        /** 検出済みの音から、調弦・テンポを決めて工工四に並べる。 */
        fun arrange(notes: List<DetectedNote>, options: TranscribeOptions, durationSec: Double): Transcription {
            val auto = RootEstimator.estimate(notes, options.tuning, melody = options.melody)
            val root = options.rootMidi?.let { auto.copy(rootMidi = it) } ?: auto
            // テンポを指定されたときは推定しない（並べ直しを速くするため）
            val tempo = if (options.bpm != null && options.firstBeatSec != null) {
                TempoEstimate(options.bpm, options.firstBeatSec, options.beatTimes)
            } else {
                val auto = TempoEstimator.estimate(notes, fixedBpm = options.bpm)
                val uniform = TempoEstimate(options.bpm ?: auto.bpm, options.firstBeatSec ?: auto.firstBeatSec)
                // テンポを指定されていなければ、演奏の揺れについていく拍の位置を探す
                if (options.bpm == null && options.firstBeatSec == null && options.followTempo) {
                    BeatTracker.track(notes, uniform, durationSec)
                } else {
                    uniform
                }
            }
            val mapper = SymbolMapper(options.tuning, root.rootMidi, root.centsOffset, foldLow = options.melody)
            val cells = Quantizer.quantize(
                notes, mapper, tempo.bpm, tempo.firstBeatSec, compact = options.compact, beatTimes = tempo.beatTimes,
            )
            val score = Score(
                title = options.title,
                tuning = options.tuning,
                rootMidi = root.rootMidi,
                bpm = tempo.bpm,
                firstBeatSec = tempo.firstBeatSec,
                cells = cells,
                durationSec = durationSec,
                compact = options.compact,
                melody = options.melody,
                beatTimes = tempo.beatTimes,
            )
            return Transcription(notes, root, tempo, score)
        }

        /**
         * 音量をそろえる。最大値ではなく「大きめの部分の音量（上位5%）」を基準にするので、
         * マイクに触れたときのクリック音が1つあっても全体が小さくならない。
         */
        fun normalize(x: FloatArray): FloatArray {
            val block = 1024
            val n = x.size / block
            if (n == 0) return x.copyOf()
            val levels = DoubleArray(n) { PitchDetector.rms(x, it * block, block) }
            levels.sort()
            val ref = levels[(n * 0.95).toInt().coerceAtMost(n - 1)]
            if (ref < 1e-6) return x.copyOf()
            val g = (0.25 / ref).toFloat()
            return FloatArray(x.size) { x[it] * g }
        }
    }
}
