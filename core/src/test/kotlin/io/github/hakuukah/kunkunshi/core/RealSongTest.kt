package io.github.hakuukah.kunkunshi.core

import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 実際の曲に近い条件での精度テスト。
 * 安里屋ユンタ（沖縄県民謡）の工工四を、三線の音と歌声（1オクターブ上、ビブラートとしゃくり付き）で合成し、
 * 書き起こした文字の並びを見本と比べる。
 */
class RealSongTest {
    // 列ごと（右の列から）。○ は休み。1マス = 1拍、♩=120、本調子
    private val columns = listOf(
        "中工七合七合七七五工四上",
        "中工合工合五工○四合上合",
        "上中合工合乙四中上老四○",
        "四合上合中工中合上老四合",
        "上中工合工五工合工四五四",
        "五四工合五七五合工中上合",
        "中工合工中上四○四合上合",
        "上中合工合乙四中上老四○",
    )
    private val cells = columns.joinToString("").map { it.toString() }
    private var root = 48

    private fun melody(): List<TestSynth.N> = cells.mapIndexedNotNull { i, c ->
        val s = Symbol.fromChar(c) ?: return@mapIndexedNotNull null
        TestSynth.N((root + Tuning.HONCHOSHI.semitoneOf(s)).toDouble(), i.toDouble(), 1.0)
    }

    /** 歌声：なめらかにつながり、ビブラートがあり、音の変わり目でしゃくる。 */
    private fun voice(notes: List<TestSynth.N>, bpm: Double, sr: Int, length: Int, octave: Int, gain: Double): FloatArray {
        val out = FloatArray(length)
        val beat = 60.0 / bpm
        val lead = 0.5
        var phase = 0.0
        var prevMidi = notes.first().midi
        var ni = 0
        for (i in 0 until length) {
            val t = i.toDouble() / sr - lead
            while (ni + 1 < notes.size && t >= notes[ni + 1].startBeat * beat) {
                prevMidi = notes[ni].midi
                ni++
            }
            val n = notes[ni]
            val since = t - n.startBeat * beat
            if (t < 0 || since > n.beats * beat) continue
            val glide = (since / 0.08).coerceIn(0.0, 1.0)
            val midi = prevMidi + (n.midi - prevMidi) * glide + 12 * octave + 0.45 * sin(2 * PI * 5.5 * t)
            val hz = TestSynth.midiToHz(midi)
            phase += 2 * PI * hz / sr
            val v = sin(phase) + 0.5 * sin(2 * phase) + 0.25 * sin(3 * phase)
            out[i] = (gain * v).toFloat()
        }
        return out
    }

    private fun render(voiceGain: Double, octave: Int = 1): FloatArray {
        val notes = melody()
        val inst = TestSynth.render(notes, 120.0, noise = 0.01, seed = 7)
        if (voiceGain == 0.0) return inst
        val v = voice(notes, 120.0, 16000, inst.size, octave, voiceGain)
        return FloatArray(inst.size) { inst[it] + v[it] }
    }

    /** 文字と休み（○）の並び。のばしの空白は数えない。 */
    /** バンド演奏：ベース（低い音）、和音の伴奏、太鼓の雑音、大きめの歌声。 */
    private fun band(voiceGain: Double, bassGain: Double, padGain: Double, drumGain: Double, sanshin: Boolean = true): FloatArray {
        val notes = melody()
        val sr = 16000
        val inst = TestSynth.render(notes, 120.0, noise = 0.005, seed = 7)
        if (!sanshin) inst.fill(0f)
        val v = voice(notes, 120.0, sr, inst.size, 1, voiceGain)
        val rnd = Random(3)
        val out = FloatArray(inst.size)
        val beat = 60.0 / 120
        // 2小節ごとに変わる和音（I, IV, V, I）
        val chordRoots = listOf(0, 5, 7, 0)
        for (i in out.indices) {
            val t = i.toDouble() / sr - 0.5
            var x = inst[i] + v[i]
            if (t >= 0) {
                val bar = (t / (beat * 8)).toInt() % 4
                val r = root - 12 + chordRoots[bar]
                val bassHz = TestSynth.midiToHz(r.toDouble())
                val inBeat = (t % beat) / beat
                x += (bassGain * kotlin.math.exp(-inBeat * 3) * (sin(2 * PI * bassHz * t) + 0.4 * sin(4 * PI * bassHz * t))).toFloat()
                for (k in listOf(12, 16, 19)) {
                    x += (padGain / 3 * sin(2 * PI * TestSynth.midiToHz((r + k).toDouble()) * t)).toFloat()
                }
                if (inBeat < 0.06) x += ((rnd.nextFloat() * 2 - 1) * drumGain * (1 - inBeat / 0.06)).toFloat()
            }
            out[i] = x
        }
        return out
    }

    private fun symbolsOf(score: Score): List<String> =
        score.cells.flatMap { c -> c.slots.mapNotNull { it.label.ifEmpty { null } } }
            .dropLastWhile { it == Slot.REST_MARK }

    private val expected get() = cells.dropLastWhile { it == "○" }

    private fun accuracy(expected: List<String>, got: List<String>): Double {
        val d = Array(expected.size + 1) { IntArray(got.size + 1) }
        for (i in 0..expected.size) d[i][0] = i
        for (j in 0..got.size) d[0][j] = j
        for (i in 1..expected.size) for (j in 1..got.size) {
            d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + if (expected[i - 1] == got[j - 1]) 0 else 1)
        }
        return 1.0 - d[expected.size][got.size].toDouble() / expected.size
    }

    private fun run(audio: FloatArray, label: String, options: TranscribeOptions = TranscribeOptions()): Score {
        val score = Transcriber(16000).transcribe(audio, options).score
        val exp = expected
        val acc = accuracy(exp, symbolsOf(score))
        val empty = score.cells.count { it.isEmpty }
        println("[$label] accuracy=${"%.2f".format(acc)} cells=${score.cells.size} empty=$empty bpm=${score.bpm} root=${score.rootMidi}")
        println("  got: " + score.cells.joinToString("") { c -> c.slots.joinToString("") { it.label.ifEmpty { "・" } } })
        return score
    }

    @Test
    fun sanshinOnlyIsAccurateAndDense() {
        val score = run(render(0.0), "三線のみ")
        assertTrue(accuracy(expected, symbolsOf(score)) >= 0.9)
        // のばし（空白）はほとんど出ない
        assertTrue(score.cells.count { it.isEmpty } <= 3)
    }

    @Test
    fun sanshinWithSingingVoice() {
        val score = run(render(0.25), "歌声つき")
        assertTrue(accuracy(expected, symbolsOf(score)) >= 0.75)
        assertTrue(score.cells.count { it.isEmpty } <= 6)
    }

    @Test
    fun sanshinWithUnisonVoice() {
        val score = run(render(0.25, octave = 0), "同じ高さの歌声")
        assertTrue(accuracy(expected, symbolsOf(score)) >= 0.7)
    }

    @Test
    fun otherKeysKeepTheSameSymbols() {
        for (r in listOf(45, 46, 47, 49, 50, 51, 52)) {
            root = r
            val score = run(render(0.2), "合=$r")
            assertTrue("合=$r", score.rootMidi == r)
        }
        root = 48
    }

    @Test
    fun bandRecording() {
        val score = run(band(voiceGain = 0.3, bassGain = 0.3, padGain = 0.15, drumGain = 0.3), "バンド演奏")
        assertTrue(score.rootMidi == root)
        assertTrue(accuracy(expected, symbolsOf(score)) >= 0.6)
    }

    @Test
    fun loudVoiceBand() {
        val score = run(band(voiceGain = 0.6, bassGain = 0.4, padGain = 0.2, drumGain = 0.4), "歌が大きいバンド演奏")
        assertTrue(accuracy(expected, symbolsOf(score)) >= 0.6)
    }

    @Test
    fun melodyModeForSongWithoutSanshin() {
        // 三線なしの歌（ボーカル分離のあとを想定：歌と、取り切れなかった少しの伴奏）を、
        // メロディーモードで三線の工工四に移す
        val score = run(
            band(voiceGain = 0.5, bassGain = 0.03, padGain = 0.02, drumGain = 0.05, sanshin = false),
            "メロディーモード", TranscribeOptions(melody = true),
        )
        assertTrue(accuracy(expected, symbolsOf(score)) >= 0.6)
    }
}
