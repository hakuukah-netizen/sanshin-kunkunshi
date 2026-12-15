package io.github.hakuukah.kunkunshi.core

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * haku さんの教本の「涙そうそう」冒頭（本調子、合 = E）を使ったテスト。
 * 教本と同じく 1マス = 1拍、弾かない拍は ○、2つ書いたマスは半拍ずつ（小さい装飾の文字は省く）。
 * 拍の速さは仮に 150（1マス 0.4 秒）とする。
 */
class NadaSousouTest {
    private val columns = listOf(
        "四 ○ 中 中/上 ○ 合 ○/尺 ○ 中 中/工 ○ 合 ○/尺 ○ 中 六 工 合/尺 中",
        "上 乙 老 尺 四 ○ 工 ○ 合 ○ 乙 四 合 ○ 乙 四 四 ○ 上 四 中 ○ 合 ○",
        "乙 ○ 四 上 合 ○/尺 中 上 乙 四 上 上 ○ 合 ○ 合 ○ 乙 四 合 ○ 乙 四",
        "四 ○ 上 四 中 ○ 合 ○ 乙 ○ 四 上 合 ○/尺 中 上 乙 老 尺 四 ○ 合 上",
    )
    private val cells: List<List<String>> = columns.flatMap { it.split(" ") }.map { it.split("/") }
    private val root = 52
    private val bpm = 150.0

    private fun melody(): List<TestSynth.N> {
        val starts = ArrayList<Pair<Double, Double>>() // (拍, midi)
        for ((i, c) in cells.withIndex()) {
            for ((k, s) in c.withIndex()) {
                val sym = Symbol.fromChar(s) ?: continue
                starts += (i + k * 0.5) to (root + Tuning.HONCHOSHI.semitoneOf(sym)).toDouble()
            }
        }
        // ○ の拍は前の音をのばす（次に弾くまで鳴らす）
        return starts.mapIndexed { j, (beat, midi) ->
            val next = starts.getOrNull(j + 1)?.first ?: (beat + 1)
            TestSynth.N(midi, beat, next - beat)
        }
    }

    private val expected = cells.flatten()

    private fun labels(score: Score) = score.cells.flatMap { c -> c.slots.map { it.label.ifEmpty { "・" } } }

    private fun accuracy(e: List<String>, g: List<String>): Double {
        val d = Array(e.size + 1) { IntArray(g.size + 1) }
        for (i in 0..e.size) d[i][0] = i
        for (j in 0..g.size) d[0][j] = j
        for (i in 1..e.size) for (j in 1..g.size) {
            d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + if (e[i - 1] == g[j - 1]) 0 else 1)
        }
        return 1.0 - d[e.size][g.size].toDouble() / e.size
    }

    @Test
    fun matchesTextbookLayout() {
        val audio = TestSynth.render(melody(), bpm, noise = 0.01, seed = 5)
        val score = Transcriber(16000).transcribe(audio).score
        val got = labels(score)
        val acc = accuracy(expected, got)
        println("[涙そうそう] accuracy=${"%.2f".format(acc)} bpm=${score.bpm} root=${score.rootMidi} cells=${score.cells.size}/${cells.size}")
        println("  want: " + cells.joinToString(" ") { it.joinToString("") })
        println("  got : " + score.cells.joinToString(" ") { c -> c.slots.joinToString("") { it.label.ifEmpty { "・" } } })
        assertTrue("合の高さ", score.rootMidi == root)
        assertTrue("テンポ ${score.bpm}", score.bpm in 140.0..160.0)
        assertTrue(acc >= 0.85)
    }

    @Test
    fun rootIsNotShiftedByAFourth() {
        // 尺を除くと、合 = E でも合 = A でも同じ文字の表に当てはまる。低い音に近い E を選ぶこと
        val notes = melody().filter { (it.midi - root).toInt() != Tuning.HONCHOSHI.semitoneOf(Symbol.SHAKU) }
        val score = Transcriber(16000).transcribe(TestSynth.render(notes, bpm, noise = 0.01, seed = 5)).score
        println("[涙そうそう 尺なし] root=${score.rootMidi}")
        assertTrue("合の高さ ${score.rootMidi}", score.rootMidi == root)
    }
}
