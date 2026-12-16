package io.github.hakuukah.kunkunshi.eval

import io.github.hakuukah.kunkunshi.core.Symbol
import io.github.hakuukah.kunkunshi.core.TranscribeOptions
import io.github.hakuukah.kunkunshi.core.Tuning
import java.io.File

/** 正解の1音（実際に鳴っている高さと時刻）。 */
data class RefNote(val onsetSec: Double, val offsetSec: Double, val midi: Double)

/**
 * 1つの音源の正解。
 *
 * @param notes 実際に鳴っている旋律の音（秒と高さ）。どの評価でも使う
 * @param cells 工工四の正解（1マス = 1拍、"○" は弾かない拍、2つなら半拍ずつ）。分かるときだけ
 * @param rootMidi 合の高さ。三線で弾いた音源のときだけ（メロディーモードの曲は移すので決まらない）
 * @param bpm, firstBeatSec 拍の速さと最初の拍の位置。分かるときだけ（--oracle-tempo で使う）
 */
data class Reference(
    val notes: List<RefNote>,
    val cells: List<List<String>>? = null,
    val tuning: Tuning = Tuning.HONCHOSHI,
    val rootMidi: Int? = null,
    val bpm: Double? = null,
    val firstBeatSec: Double? = null,
    /**
     * 合をどこに置いても同じくらい当てはまる旋律（本調子で合と四を入れ替えても表に収まる曲など）では、
     * 合の高さは1つに決まらない。そのとき推定した合がこの中（12で割った余り）にあれば正しいとみなし、
     * 工工四の正解もその合で作り直して比べる。
     */
    val altRootClasses: Set<Int> = emptySet(),
    val cellsForRoot: ((Int) -> List<List<String>>)? = null,
)

/**
 * 評価に使う1つの音源。
 *
 * @param set どの集まりか（synth / mutech / local）
 * @param song 曲の id、[condition] 音の条件（clean、band など）
 * @param audio 16kHz・モノラルの音。必要になったときに作る（読む）
 */
class EvalItem(
    val set: String,
    val song: String,
    val condition: String,
    val options: TranscribeOptions,
    /** 正解。mp3 の頭のずれを音から求める項目では、音を読んでから決まる。 */
    private val lazyReference: Lazy<Reference>,
    val audio: () -> FloatArray,
) {
    val reference: Reference get() = lazyReference.value

    val id: String get() = "$set/$song/$condition"
}

/**
 * 工工四の正解ファイル（.kks）。
 *
 * ```
 * # title: 安里屋ユンタ
 * # root: 48          （合の MIDI 番号。48 = C3）
 * # bpm: 120
 * # tuning: 本調子     （本調子 / 二揚げ / 三下げ）
 * # source: 出典やライセンス
 * 中 工 七 合 ○ 中/上 ...
 * ```
 * マスは空白で区切り、行は読む順につなげる。"○" は弾かない拍（前の音をのばす）、"/" で半拍ずつに分ける。
 * "#" で始まる行は見出し（key: value）かコメント。
 */
data class KksFile(
    val title: String,
    val tuning: Tuning,
    val rootMidi: Int,
    val bpm: Double,
    val cells: List<List<String>>,
    val meta: Map<String, String>,
) {
    companion object {
        fun parse(text: String, fallbackTitle: String = "無題"): KksFile {
            val meta = LinkedHashMap<String, String>()
            val cells = ArrayList<List<String>>()
            for (raw in text.lines()) {
                val line = raw.trim()
                if (line.isEmpty()) continue
                if (line.startsWith("#")) {
                    val kv = line.removePrefix("#").split(":", limit = 2)
                    if (kv.size == 2) meta[kv[0].trim()] = kv[1].trim()
                    continue
                }
                for (tok in line.split(Regex("\\s+"))) {
                    val slots = tok.split("/")
                    require(slots.size in 1..2) { "1マスは1つか2つ: $tok" }
                    for (s in slots) require(s == "○" || Symbol.fromChar(s) != null) { "工工四の文字ではない: $s" }
                    cells += slots
                }
            }
            val tuning = Tuning.entries.firstOrNull { it.label == meta["tuning"] } ?: Tuning.HONCHOSHI
            return KksFile(
                title = meta["title"] ?: fallbackTitle,
                tuning = tuning,
                rootMidi = meta["root"]?.toInt() ?: 48,
                bpm = meta["bpm"]?.toDouble() ?: 120.0,
                cells = cells,
                meta = meta,
            )
        }

        fun read(file: File): KksFile = parse(file.readText(), file.nameWithoutExtension)
    }

    /**
     * 弾く音の並び（拍の位置、MIDI）。"○" は前の音をのばす。
     * 音の長さは次の音まで（最後の音は1拍）。
     */
    fun notesInBeats(): List<Triple<Double, Double, Int>> {
        val starts = ArrayList<Pair<Double, Int>>()
        for ((i, c) in cells.withIndex()) {
            for ((k, s) in c.withIndex()) {
                val sym = Symbol.fromChar(s) ?: continue
                starts += (i + k * 0.5) to rootMidi + tuning.semitoneOf(sym)
            }
        }
        return starts.mapIndexed { j, (beat, midi) ->
            val next = starts.getOrNull(j + 1)?.first ?: (beat + 1)
            Triple(beat, next - beat, midi)
        }
    }
}

/** 音と正解の注記（.notes.tsv）。1行 = 1音、「始まり秒 [tab] 終わり秒 [tab] MIDI」。 */
object NotesTsv {
    fun read(file: File): List<RefNote> = file.readLines()
        .map { it.trim() }
        .filter { it.isNotEmpty() && !it.startsWith("#") }
        .map { line ->
            val p = line.split(Regex("[\\t ,]+"))
            RefNote(p[0].toDouble(), p[1].toDouble(), p[2].toDouble())
        }
}
