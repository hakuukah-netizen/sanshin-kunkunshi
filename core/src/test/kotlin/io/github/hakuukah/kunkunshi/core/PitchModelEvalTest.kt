package io.github.hakuukah.kunkunshi.core

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * 音高検出の方式を、実際の録音で教本と比べる（手元での比較用。録音はリポジトリに入れない）。
 *
 * 環境変数 EVAL_DIR に、16kHz モノラルの WAV（nada16k.wav）と、ほかの方式で取ったフレームの高さ
 * （frames_<方式>_nada.csv、1行 = 「秒,MIDI（無音は空）,確かさ」）を置いて実行する。
 * フレームより後ろ（音の区切り・調弦・テンポ・工工四への並べ方）はアプリと同じ処理を使う。
 */
class PitchModelEvalTest {
    // 録画は前奏の3マス目あたりから始まる。前奏の終わり（工）のあと、教本にない間奏が約4秒あり、歌は 16.8 秒から
    private val intro = cellsOf(
        "中 中/上 ○ 合 ○/尺 ○ 中 中/工 ○ 合 ○/尺 ○ 中 六 工 合/尺 中",
        "上 乙 老 尺 四 ○ 工",
    )
    private val verse = cellsOf("合 ○ 乙 四 合 ○ 乙 四 四 ○ 上 四 中 ○ 合 ○ 乙 ○ 四 上 合 ○/尺 中 上 乙 四 上 上 ○ 合 ○")

    private fun cellsOf(vararg cols: String) = cols.flatMap { it.split(" ") }.flatMap { it.split("/") }

    private val root = 52
    private val introEndSec = 12.6
    private val verseStartSec = 16.8

    @Test
    fun compareDetectors() {
        val dir = System.getenv("EVAL_DIR")?.let(::File)
        assumeTrue(dir != null && File(dir, "nada16k.wav").exists())
        val audio = Transcriber.normalize(readWav(File(dir!!, "nada16k.wav")))
        val base = MelodyPitchDetector(16000).analyze(audio)
        val sources = linkedMapOf("harmonic-sum(now)" to base)
        dir.listFiles { f -> f.name.startsWith("frames_") && f.name.endsWith("_nada.csv") }!!.sorted().forEach { f ->
            val name = f.name.removePrefix("frames_").removeSuffix("_nada.csv")
            val fr = framesFromCsv(f, base)
            sources[name] = fr
            // その方式が無音とした所だけ、今の方式の高さで埋める
            if (System.getenv("EVAL_CLARITY") != null) sources["$name/clarity=hs"] = fr.mapIndexed { i, x -> x.copy(clarity = base[i].clarity) }
            System.getenv("EVAL_CSCALE")?.split(",")?.forEach { k ->
                sources["$name/conf*$k"] = fr.map { x -> x.copy(clarity = x.clarity * k.toDouble()) }
            }
            if (System.getenv("EVAL_FALLBACK") != null) sources["$name+hs"] = fr.mapIndexed { i, x -> if (x.midi == null) base[i] else x }
        }
        csvModel(File(dir, "swiftraw_nada.csv"))?.let { m ->
            sources["swift(app path)"] = NeuralPitchDetector(m).analyze(audio)
        }
        listOf("../app/src/main/assets/models/swift-f0.onnx").map(::File).firstOrNull { it.exists() }?.let { f ->
            OnnxSwiftF0(f.readBytes()).use { sources["SwiftF0(app)"] = NeuralPitchDetector(it).analyze(audio) }
        }
        val out = StringBuilder()
        for ((name, frames) in sources) {
            val notes = Transcriber.withoutBass(NoteSegmenter().segment(frames).filter { it.midi in Transcriber.SANSHIN_MIDI_RANGE })
            val auto = Transcriber.arrange(notes, TranscribeOptions(rootMidi = root), audio.size / 16000.0)
            val (ai, av) = score(auto.score)
            val (si, sv) = score(Simplifier.simplify(auto.score))
            // テンポと拍の位置を、どの方式にも同じやり方で教本に一番合うよう選んだ場合（上限の目安）
            var best = Triple(0.0, 0.0, "")
            for (bpm10 in 1100..1700 step 10) for (off in 0 until 20) {
                val bpm = bpm10 / 10.0
                val first = off * (60.0 / bpm) / 20
                val s = Transcriber.arrange(notes, TranscribeOptions(rootMidi = root, bpm = bpm, firstBeatSec = first), audio.size / 16000.0).score
                val (i, v) = score(s)
                if (i + v > best.first + best.second) best = Triple(i, v, "♩$bpm")
            }
            // リズムを見ない「弾いた音の並び」の一致率（音高検出そのものの良さ）
            val mapper = SymbolMapper(Tuning.HONCHOSHI, root, 0.0)
            var prev: Symbol? = null
            val seq = notes.mapNotNull { n ->
                val m = mapper.map(n.midi, prev)
                if (m.deviation > Quantizer.MAX_DEVIATION) null else { prev = m.symbol; n.startSec to m.symbol.char }
            }
            // 同じ文字が続くものは1つにまとめて比べる（のばした音が2つに割れても数えない）
            fun dedup(l: List<String>) = l.filter { it != "○" }.fold(listOf<String>()) { a, c -> if (a.lastOrNull() == c) a else a + c }
            val ni = lcsF1(dedup(intro), dedup(seq.filter { it.first < introEndSec }.map { it.second }))
            val nv = lcsF1(dedup(verse), dedup(seq.filter { it.first >= verseStartSec }.map { it.second }))
            if (System.getenv("EVAL_VERBOSE") != null) println("  $name notes: " + seq.joinToString(" ") { "%.1f%s".format(it.first, it.second) })
            val line = "%-22s notes %.0f%% %.0f%% | auto ♩%.0f intro %.0f%% verse %.0f%% | simple %.0f%% %.0f%% | bestTempo %.0f%% %.0f%% %s".format(
                name, ni * 100, nv * 100, auto.score.bpm, ai * 100, av * 100, si * 100, sv * 100, best.first * 100, best.second * 100, best.third,
            )
            println(line)
            out.appendLine(line)
        }
        File(dir, "result.txt").writeText(out.toString())
    }

    /**
     * 夏の影（正解の譜面なし）: 分離した歌を RMVPE で取った音の並びを基準に、メロディーモードの音の並びがどれだけ合うか。
     * 半音に丸めた高さの並び（同じ高さの連続は1つ）で、共通部分列の F 値を見る。
     */
    @Test
    fun compareMelodyNotes() {
        val dir = System.getenv("EVAL_DIR")?.let(::File)
        assumeTrue(dir != null && File(dir, "frames_rmvpe_t0.03_natsu_voc.csv").exists())
        fun notesOf(frames: List<Frame>) = Transcriber.withoutBass(
            NoteSegmenter(pitchFromWholeNote = true).segment(frames).filter { it.midi in Transcriber.SANSHIN_MIDI_RANGE },
        )
        fun seq(n: List<DetectedNote>) = n.map { Math.round(it.midi).toString() }.fold(listOf<String>()) { a, c -> if (a.lastOrNull() == c) a else a + c }
        val out = StringBuilder()
        for (stem in listOf("natsu_voc", "natsu")) {
            val audio = Transcriber.normalize(readWav(File(dir!!, "${stem}16k.wav")))
            val base = MelodyPitchDetector(16000).analyze(audio)
            val ref = seq(notesOf(framesFromCsv(File(dir, "frames_rmvpe_t0.03_natsu_voc.csv"), base)))
            val cands = linkedMapOf("harmonic-sum" to base)
            csvModel(File(dir, "swiftraw_$stem.csv"))?.let { m ->
                for (t in listOf(0.3, 0.5)) cands["swift(app) t$t"] = NeuralPitchDetector(m, voicedThreshold = t).analyze(audio)
            }
            for ((name, fr) in cands) {
                val g = seq(notesOf(fr))
                val line = "%-10s %-18s noteF1 %.0f%% (ref %d notes, got %d)".format(stem, name, lcsF1(ref, g) * 100, ref.size, g.size)
                println(line)
                out.appendLine(line)
            }
        }
        File(dir, "result_melody.txt").writeText(out.toString())
    }

    /** Python で書き出した SwiftF0 の生の出力（1行 = 「Hz,確かさ」、256 サンプルごと）を返す偽物のモデル。 */
    private fun csvModel(f: File): FramePitchModel? {
        if (!f.exists()) return null
        val rows = f.readLines().filter { it.isNotBlank() }.map { it.split(",").let { p -> p[0].toFloat() to p[1].toFloat() } }
        return FramePitchModel { a ->
            val n = minOf(rows.size, a.size / NeuralPitchDetector.MODEL_HOP)
            FloatArray(n) { rows[it].first } to FloatArray(n) { rows[it].second }
        }
    }

    /** 今の方式のフレームの高さを CSV に書き出す（ほかの曲で Python 側と比べるため）。 */
    @Test
    fun dumpHarmonicSumFrames() {
        val dir = System.getenv("EVAL_DIR")?.let(::File)
        assumeTrue(dir != null && System.getenv("EVAL_DUMP") != null)
        dir!!.listFiles { f -> f.name.endsWith("16k.wav") }!!.forEach { f ->
            val frames = MelodyPitchDetector(16000).analyze(Transcriber.normalize(readWav(f)))
            val stem = f.name.removeSuffix("16k.wav")
            fun write(name: String, fr: List<Frame>) = File(dir, "frames_${name}_$stem.csv").writeText(
                fr.joinToString("\n") { "%.4f,%s,%.3f".format(it.timeSec, it.midi?.let { m -> "%.3f".format(m) } ?: "", it.clarity) },
            )
            write("hs", frames)
            csvModel(File(dir, "swiftraw_$stem.csv"))?.let { m ->
                val x = Transcriber.normalize(readWav(f))
                write("appswift", NeuralPitchDetector(m).analyze(x))
            }
        }
    }

    private fun score(s: Score): Pair<Double, Double> {
        val beat = 60.0 / s.bpm
        val labels = s.cells.mapIndexed { i, c -> (s.firstBeatSec + i * beat) to c.slots.map { it.label.ifEmpty { "・" } } }
        val a = labels.filter { it.first < introEndSec }.flatMap { it.second }
        val b = labels.filter { it.first >= verseStartSec }.flatMap { it.second }
        return accuracy(intro, a) to accuracy(verse, b)
    }

    /** 共通部分列の長さから、取りこぼし（再現率）と余分（適合率）の両方を見る F 値。 */
    private fun lcsF1(e: List<String>, g: List<String>): Double {
        if (e.isEmpty() || g.isEmpty()) return 0.0
        val d = Array(e.size + 1) { IntArray(g.size + 1) }
        for (i in 1..e.size) for (j in 1..g.size) {
            d[i][j] = if (e[i - 1] == g[j - 1]) d[i - 1][j - 1] + 1 else maxOf(d[i - 1][j], d[i][j - 1])
        }
        val l = d[e.size][g.size].toDouble()
        val r = l / e.size
        val p = l / g.size
        return if (l == 0.0) 0.0 else 2 * p * r / (p + r)
    }

    private fun accuracy(e: List<String>, g: List<String>): Double {
        val d = Array(e.size + 1) { IntArray(g.size + 1) }
        for (i in 0..e.size) d[i][0] = i
        for (j in 0..g.size) d[0][j] = j
        for (i in 1..e.size) for (j in 1..g.size) {
            d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + if (e[i - 1] == g[j - 1]) 0 else 1)
        }
        return (1.0 - d[e.size][g.size].toDouble() / e.size).coerceAtLeast(0.0)
    }

    /** 別の方式の高さを、今の方式と同じ時刻・音量のフレームに載せる（音の区切りに使う音量はそろえる）。 */
    private fun framesFromCsv(f: File, base: List<Frame>): List<Frame> {
        val rows = f.readLines().filter { it.isNotBlank() }.map { line ->
            val p = line.split(",")
            Triple(p[0].toDouble(), p[1].takeIf { it.isNotBlank() && it != "nan" }?.toDouble(), p[2].toDouble())
        }
        val hop = rows[1].first - rows[0].first
        return base.map { fr ->
            val r = rows[((fr.timeSec - rows[0].first) / hop).let { Math.round(it).toInt() }.coerceIn(0, rows.size - 1)]
            if (fr.rms < 0.01) fr.copy(midi = null, clarity = 0.0) else fr.copy(midi = r.second, clarity = r.third)
        }
    }

    private fun readWav(f: File): FloatArray {
        RandomAccessFile(f, "r").use { raf ->
            val bytes = ByteArray(raf.length().toInt()).also { raf.readFully(it) }
            val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            var pos = 12
            while (pos + 8 <= bytes.size) {
                val id = String(bytes, pos, 4)
                val size = bb.getInt(pos + 4)
                if (id == "data") {
                    val n = size / 2
                    return FloatArray(n) { bb.getShort(pos + 8 + it * 2) / 32768f }
                }
                pos += 8 + size
            }
        }
        error("no data chunk")
    }
}
