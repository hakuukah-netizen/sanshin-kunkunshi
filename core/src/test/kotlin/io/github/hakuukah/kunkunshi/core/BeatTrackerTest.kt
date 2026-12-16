package io.github.hakuukah.kunkunshi.core

import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * テンポが揺れる演奏でも、1マス = 1拍の割り付けがずれないかのテスト。
 * 教本の涙そうそう（89マス）を4回くり返した約2分半の演奏を、音の並び（検出済みの音）として作り、
 * 時間をゆがめてテンポを揺らす。教本どおりに並ぶ割合を、一定テンポの場合と比べる。
 */
class BeatTrackerTest {
    private val columns = listOf(
        "四 ○ 中 中/上 ○ 合 ○/尺 ○ 中 中/工 ○ 合 ○/尺 ○ 中 六 工 合/尺 中",
        "上 乙 老 尺 四 ○ 工 ○ 合 ○ 乙 四 合 ○ 乙 四 四 ○ 上 四 中 ○ 合 ○",
        "乙 ○ 四 上 合 ○/尺 中 上 乙 四 上 上 ○ 合 ○ 合 ○ 乙 四 合 ○ 乙 四",
        "四 ○ 上 四 中 ○ 合 ○ 乙 ○ 四 上 合 ○/尺 中 上 乙 老 尺 四 ○ 合 上",
    )
    private val once: List<List<String>> = columns.flatMap { it.split(" ") }.map { it.split("/") }
    private val cells = List(4) { once }.flatten()
    private val root = 52

    /** 教本の並びを、拍の時刻 beatSec(拍の番号) で鳴らした音の並びにする。 */
    private fun notes(beatSec: (Double) -> Double, seed: Int = 1): List<DetectedNote> {
        val rnd = Random(seed)
        val starts = ArrayList<Pair<Double, Double>>()
        for ((i, c) in cells.withIndex()) {
            for ((k, s) in c.withIndex()) {
                val sym = Symbol.fromChar(s) ?: continue
                starts += (i + k * 0.5) to (root + Tuning.HONCHOSHI.semitoneOf(sym)).toDouble()
            }
        }
        return starts.mapIndexed { j, (beat, midi) ->
            val next = starts.getOrNull(j + 1)?.first ?: (beat + 1)
            // 人の弾くタイミングのばらつき（±15ミリ秒くらい）
            val jitter = (rnd.nextDouble() - 0.5) * 0.03
            DetectedNote(beatSec(beat) + jitter, beatSec(next) - 0.02, midi + (rnd.nextDouble() - 0.5) * 0.2, 0.6 + rnd.nextDouble() * 0.35)
        }
    }

    /** テンポが bpm の周りで ±depth 揺れ（周期 periodSec）、終わりまでに accel だけ速くなる演奏の拍の時刻。 */
    private fun warped(bpm: Double, depth: Double, accel: Double, periodBeats: Double = 120.0): (Double) -> Double {
        val total = cells.size.toDouble()
        val step = 0.01
        val table = DoubleArray((total / step).toInt() + 400)
        var t = 0.5
        for (i in table.indices) {
            table[i] = t
            val b = i * step
            val rate = 1 + depth * sin(2 * PI * b / periodBeats) + accel * b / total
            t += 60.0 / bpm / rate * step
        }
        return { beat -> table[(beat / step).toInt().coerceIn(0, table.size - 1)] }
    }

    private fun accuracy(score: Score): Double {
        val e = cells.flatten()
        val g = score.cells.flatMap { c -> c.slots.map { it.label.ifEmpty { "・" } } }
        val d = Array(e.size + 1) { IntArray(g.size + 1) }
        for (i in 0..e.size) d[i][0] = i
        for (j in 0..g.size) d[0][j] = j
        for (i in 1..e.size) for (j in 1..g.size) {
            d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + if (e[i - 1] == g[j - 1]) 0 else 1)
        }
        return 1.0 - d[e.size][g.size].toDouble() / e.size
    }

    private fun run(notes: List<DetectedNote>, follow: Boolean): Score {
        val duration = notes.maxOf { it.endSec } + 1
        val opts = TranscribeOptions(rootMidi = root, followTempo = follow)
        return Transcriber.arrange(notes, opts, duration).score
    }

    @Test
    fun followsDriftingTempo() {
        val cases = listOf(
            "一定 ♩153.7" to warped(153.7, 0.0, 0.0),
            "±2% の揺れ" to warped(150.0, 0.02, 0.0),
            "±4% の揺れ" to warped(150.0, 0.04, 0.0),
            "±3% の揺れ＋5% 速くなる" to warped(145.0, 0.03, 0.05),
        )
        for ((name, beatSec) in cases) {
            val ns = notes(beatSec)
            val fixed = accuracy(run(ns, follow = false))
            val followed = run(ns, follow = true)
            val acc = accuracy(followed)
            println("[テンポの揺れ $name] 一定テンポ ${"%.2f".format(fixed)} → 追跡 ${"%.2f".format(acc)} ♩${followed.bpm} 追跡=${followed.beatTimes != null}")
            assertTrue("$name: 追跡 $acc", acc >= 0.9)
            assertTrue("$name: 一定テンポより悪くならない", acc >= fixed - 0.02)
        }
    }

    @Test
    fun keepsUniformTempoForSteadyShortClip() {
        // 一定のテンポでちょうど合う短い演奏では、一定のテンポのまま（拍の時刻を持たない）
        val ns = notes({ b -> 0.5 + b * 60.0 / 150.0 }).filter { it.startSec < 30 }
        val score = run(ns, follow = true)
        assertNull(score.beatTimes)
        assertEquals(150.0, score.bpm, 1.0)
    }

    @Test
    fun halfGridAndNearest() {
        val g = BeatTracker.halfGrid(listOf(1.0, 2.0, 4.0), extend = 0)
        assertArrayEquals(doubleArrayOf(1.0, 1.5, 2.0, 3.0, 4.0), g, 1e-9)
        assertEquals(0, BeatTracker.nearest(g, 0.2))
        assertEquals(1, BeatTracker.nearest(g, 1.6))
        assertEquals(3, BeatTracker.nearest(g, 3.2))
        assertEquals(4, BeatTracker.nearest(g, 9.0))
    }

    @Test
    fun quantizerUsesBeatTimes() {
        // 拍の間隔が 0.5 秒 → 0.7 秒に変わる。拍の時刻どおりなら、どの音も表拍に入る
        val beats = listOf(0.0, 0.5, 1.0, 1.7, 2.4, 3.1)
        val ns = beats.dropLast(1).mapIndexed { i, t -> DetectedNote(t, t + 0.3, 52.0 + if (i % 2 == 0) 0 else 5, 0.9) }
        val mapper = SymbolMapper(Tuning.HONCHOSHI, 52, 0.0)
        val cells = Quantizer.quantize(ns, mapper, 120.0, 0.0, beatTimes = beats)
        assertEquals(listOf("合", "四", "合", "四", "合"), cells.map { c -> c.slots.joinToString("") { it.label } })
    }
}
