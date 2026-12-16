package io.github.hakuukah.kunkunshi.core

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * 実際の録音で、教本との一致率を測る（録音はリポジトリに入れないので、ない環境では飛ばす）。
 *
 * 使い方: 環境変数 KUNKUNSHI_EVAL_DIR に 16kHz・モノラル・16bit の WAV を置く。
 *   nada.wav … 涙そうそう（三線バージョン）の録画の音。教本の前奏から歌の途中まで。
 *   ./gradlew :core:test --tests '*RecordingEval*' -i
 *
 * 比べ方: 教本（[NADA_TEXTBOOK]）のどこから始まってどこで終わってもよいとして、
 * 文字の並び（○ を含む、1マスの中の2文字は別々に数える）の編集距離で一致率を出す。
 */
class RecordingEval {
    private val dir = System.getenv("KUNKUNSHI_EVAL_DIR")?.let(::File)

    @Test
    fun nadaSousou() {
        val f = dir?.resolve("nada.wav")
        assumeTrue("録音がないので飛ばす", f != null && f.exists())
        val audio = readWav(f!!)
        val variants = mapOf(
            "自動" to TranscribeOptions(),
            "合=E指定" to TranscribeOptions(rootMidi = 52),
        )
        val trackers = mapOf("旧方式（v0.7）" to null, "旋律の道筋（HMM）" to MelodyTracker())
        for ((tn, tr) in trackers) for ((name, opt) in variants) {
            val t = Transcriber(16000, tr).transcribe(audio, opt)
            report("$name $tn", t.score)
            report("$name $tn かんたん", Simplifier.simplify(t.score))
        }
    }

    @Test
    fun scaleDiagnostics() {
        for (name in listOf("nada.wav", "natsu.wav")) {
            val f = dir?.resolve(name)
            if (f == null || !f.exists()) continue
            val t = Transcriber(16000).transcribe(readWav(f))
            val names = listOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")
            val p = ScaleEstimator.profile(t.notes, t.root.centsOffset)
            println("[scale] $name ずれ=%.2f 分布: ".format(t.root.centsOffset) + names.indices.joinToString(" ") { "${names[it]}=%.1f".format(p[it]) })
            for (e in ScaleEstimator.rank(t.notes, t.root.centsOffset).take(6)) {
                println("[scale]   ${e.scale} 合=${names[e.rootPitchClass]} %.3f".format(e.score))
            }
        }
    }

    private fun labels(score: Score) = score.cells.flatMap { c -> c.slots.map { it.label.ifEmpty { "・" } } }

    private fun report(name: String, score: Score) {
        val got = labels(score)
        val r = fitAccuracy(NADA_TEXTBOOK, got)
        val nr = fitAccuracy(NADA_TEXTBOOK.filter { Symbol.fromChar(it) != null }, got.filter { Symbol.fromChar(it) != null })
        println(
            "[eval] %-14s 音だけ %.1f%% 一致 %.1f%%（教本 %d〜%d 文字, 誤り %d）合=%d ♩=%.1f マス=%d".format(
                name, nr.accuracy * 100, r.accuracy * 100, r.start, r.end, r.errors, score.rootMidi, score.bpm, score.cells.size,
            ),
        )
        println("        " + errorBreakdown(NADA_TEXTBOOK, got, score.tuning))
        println("        got: " + score.cells.joinToString(" ") { c -> c.slots.joinToString("") { it.label.ifEmpty { "・" } } })
    }

    data class FitResult(val accuracy: Double, val start: Int, val end: Int, val errors: Int)

    companion object {
        /** 教本の涙そうそう（右の列から、1マスは空白区切り、2文字のマスは / 区切り）。 */
        val NADA_COLUMNS = listOf(
            "四 ○ 中 中/上 ○ 合 ○/尺 ○ 中 中/工 ○ 合 ○/尺 ○ 中 六 工 合/尺 中",
            "上 乙 老 尺 四 ○ 工 ○ 合 ○ 乙 四 合 ○ 乙 四 四 ○ 上 四 中 ○ 合 ○",
            "乙 ○ 四 上 合 ○/尺 中 上 乙 四 上 上 ○ 合 ○ 合 ○ 乙 四 合 ○ 乙 四",
            "四 ○ 上 四 中 ○ 合 ○ 乙 ○ 四 上 合 ○/尺 中 上 乙 老 尺 四 ○ 合 上",
        )
        /** 録画に入っている範囲（前奏31マス＋歌の部分33マス）。 */
        val NADA_TEXTBOOK: List<String> = NADA_COLUMNS.flatMap { it.split(" ") }.take(64).flatMap { it.split("/") }

        /**
         * 正解の一部分に、聞き取った並び全体を当てはめる（正解の前後は飛ばしてよい）。
         * 一致率 = 1 − 誤り ÷ 当てはめた正解の長さ。
         */
        fun fitAccuracy(ref: List<String>, got: List<String>): FitResult {
            val n = ref.size
            val m = got.size
            // d[i][j]: ref の i 文字目まで・got の j 文字目までの最小の誤り。ref の頭は飛ばしてよい
            val d = Array(n + 1) { IntArray(m + 1) }
            val st = Array(n + 1) { IntArray(m + 1) }
            // 正解は全部使う。聞き取りの頭と終わり（録画の前後の余分）は飛ばしてよい
            for (i in 0..n) { d[i][0] = i; st[i][0] = 0 }
            for (j in 1..m) { d[0][j] = 0; st[0][j] = 0 }
            for (i in 1..n) for (j in 1..m) {
                val sub = d[i - 1][j - 1] + if (ref[i - 1] == got[j - 1]) 0 else 1
                val del = d[i - 1][j] + 1
                val ins = d[i][j - 1] + 1
                if (sub <= del && sub <= ins) { d[i][j] = sub; st[i][j] = st[i - 1][j - 1] }
                else if (del <= ins) { d[i][j] = del; st[i][j] = st[i - 1][j] }
                else { d[i][j] = ins; st[i][j] = st[i][j - 1] }
            }
            val e = (0..m).minOf { d[n][it] }
            return FitResult(1.0 - e.toDouble() / n, 0, n, e)
        }

        /** 誤りの内訳（正解 → 聞き取り）。音→別の音は半音差ごとに数える。 */
        fun errorBreakdown(ref: List<String>, got: List<String>, tuning: Tuning): String {
            val n = ref.size
            val d0 = Array(n + 1) { IntArray(got.size + 1) }
            for (i in 0..n) d0[i][0] = i
            for (i in 1..n) for (j in 1..got.size) d0[i][j] = minOf(d0[i - 1][j] + 1, d0[i][j - 1] + 1, d0[i - 1][j - 1] + if (ref[i - 1] == got[j - 1]) 0 else 1)
            // 聞き取りのうち正解に当たる範囲だけ比べる（終わりの余分は除く）
            val m = (0..got.size).minBy { d0[n][it] }
            val d = Array(n + 1) { IntArray(m + 1) }
            for (i in 0..n) d[i][0] = i
            for (j in 0..m) d[0][j] = 0
            for (i in 1..n) for (j in 1..m) d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + if (ref[i - 1] == got[j - 1]) 0 else 1)
            val counts = sortedMapOf<String, Int>()
            fun add(k: String) { counts[k] = (counts[k] ?: 0) + 1 }
            var i = n; var j = m
            while (i > 0 || j > 0) {
                if (i > 0 && j > 0 && d[i][j] == d[i - 1][j - 1] + if (ref[i - 1] == got[j - 1]) 0 else 1) {
                    val a = ref[i - 1]; val b = got[j - 1]
                    if (a != b) {
                        val sa = Symbol.fromChar(a); val sb = Symbol.fromChar(b)
                        when {
                            sa == null && sb != null -> add("○→音")
                            sa != null && sb == null -> add("音→○")
                            sa != null && sb != null -> add("音違い" + (tuning.semitoneOf(sb) - tuning.semitoneOf(sa)).let { if (it > 0) "+$it" else "$it" })
                            else -> add("その他")
                        }
                    }
                    i--; j--
                } else if (i > 0 && d[i][j] == d[i - 1][j] + 1) { add(if (Symbol.fromChar(ref[i - 1]) == null) "○抜け" else "音抜け"); i-- }
                else if (i == 0) break
                else { add(if (Symbol.fromChar(got[j - 1]) == null) "○余分" else "音余分"); j-- }
            }
            return "内訳: " + counts.entries.joinToString(" ") { "${it.key}=${it.value}" }
        }

        fun readWav(f: File): FloatArray {
            val b = ByteBuffer.wrap(f.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
            b.position(12)
            while (b.remaining() >= 8) {
                val id = ByteArray(4).also { b.get(it) }.toString(Charsets.US_ASCII)
                val size = b.int
                if (id == "data") {
                    val n = minOf(size, b.remaining()) / 2
                    return FloatArray(n) { b.short / 32768f }
                }
                b.position(b.position() + size + (size and 1))
            }
            error("WAV の data がない")
        }
    }
}
