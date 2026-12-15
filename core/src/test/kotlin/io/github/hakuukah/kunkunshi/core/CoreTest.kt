package io.github.hakuukah.kunkunshi.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class TuningTest {
    @Test
    fun honchoshiMatchesCommonTable() {
        val t = Tuning.HONCHOSHI
        val expected = mapOf("合" to 0, "乙" to 2, "老" to 4, "四" to 5, "上" to 7, "中" to 9, "尺" to 11,
            "工" to 12, "五" to 14, "六" to 16, "七" to 17, "八" to 19)
        for ((c, s) in expected) assertEquals(c, s, t.semitoneOf(Symbol.fromChar(c)!!))
    }

    @Test
    fun tuningsShiftStrings() {
        assertEquals(7, Tuning.NIAGE.semitoneOf(Symbol.SHI))
        assertEquals(10, Tuning.SANSAGE.semitoneOf(Symbol.KOU))
        assertEquals(12, Tuning.HONCHOSHI.semitoneOf(Symbol.KOU))
    }
}

class PitchDetectorTest {
    @Test
    fun detectsSinePitch() {
        val frames = PitchDetector(16000).analyze(TestSynth.sine(220.0, 0.5))
        val voiced = frames.mapNotNull { it.midi }
        assertTrue(voiced.size > 10)
        assertTrue(voiced.all { abs(it - 57.0) < 0.1 })
    }
}

class SymbolMapperTest {
    @Test
    fun mapsWithCentsOffset() {
        val m = SymbolMapper(Tuning.HONCHOSHI, 48, 0.3)
        assertEquals(Symbol.SHI, m.map(53.3, null).symbol)
        val off = m.map(49.3, null)
        assertTrue(!off.exact)
    }
}

class TranscriberTest {
    private val rate = 16000

    /** 合〜八の音階を4分音符で弾いたものを、文字と拍の位置まで正しく起こせるか。 */
    @Test
    fun transcribesScaleInQuarterNotes() {
        val symbols = listOf("合", "乙", "老", "四", "上", "中", "尺", "工", "五", "六", "七", "八", "工", "尺", "上", "四")
        val notes = symbols.mapIndexed { i, c ->
            TestSynth.N(48.0 + Tuning.HONCHOSHI.semitoneOf(Symbol.fromChar(c)!!), i.toDouble(), 1.0)
        }
        val audio = TestSynth.render(notes, bpm = 96.0, sampleRate = rate)
        val result = Transcriber(rate).transcribe(audio)
        assertEquals(48, result.score.rootMidi)
        assertEquals(96.0, result.score.bpm, 3.0)
        val got = result.score.cells.map { it.slots.first().symbol?.char }
        val acc = accuracy(symbols, got)
        assertTrue("一致率 $acc 結果 $got", acc >= 0.9)
    }

    /** 8分音符まじりで、ずれた調弦（合 = 50 + 0.3半音）でも起こせるか。 */
    @Test
    fun transcribesEighthNotesWithDetunedRoot() {
        val seq = listOf("工" to 1.0, "七" to 0.5, "工" to 0.5, "尺" to 1.0, "上" to 1.0, "四" to 0.5, "上" to 0.5,
            "尺" to 1.0, "工" to 2.0, "五" to 1.0, "工" to 1.0, "尺" to 1.0, "上" to 1.0, "四" to 2.0)
        var t = 0.0
        val notes = seq.map { (c, len) ->
            TestSynth.N(50.3 + Tuning.HONCHOSHI.semitoneOf(Symbol.fromChar(c)!!), t, len).also { t += len }
        }
        val audio = TestSynth.render(notes, bpm = 110.0, sampleRate = rate, noise = 0.003)
        val result = Transcriber(rate).transcribe(audio, TranscribeOptions(bpm = 110.0))
        assertEquals("root ${result.root} notes ${result.notes.map { "%.2f".format(it.midi) }}", 50, result.score.rootMidi)
        val got = result.score.cells.flatMap { c -> c.slots.mapNotNull { it.symbol?.char } }
        val acc = accuracy(seq.map { it.first }, got)
        assertTrue("一致率 $acc 結果 $got", acc >= 0.85)
        // 8分音符の拍（2つ目のマス）が2つ割りになっていること
        assertEquals(2, result.score.cells[1].slots.size)
    }

    @Test
    fun emptyAudioGivesEmptyScore() {
        val result = Transcriber(rate).transcribe(FloatArray(rate))
        assertNotNull(result.score)
        assertTrue(result.score.symbolCount == 0)
    }

    /** 編集距離ベースの一致率（1 - 距離/正解の長さ）。 */
    private fun accuracy(expected: List<String>, got: List<String?>): Double {
        val g = got.filterNotNull()
        val d = Array(expected.size + 1) { IntArray(g.size + 1) }
        for (i in 0..expected.size) d[i][0] = i
        for (j in 0..g.size) d[0][j] = j
        for (i in 1..expected.size) for (j in 1..g.size) {
            d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + if (expected[i - 1] == g[j - 1]) 0 else 1)
        }
        return 1.0 - d[expected.size][g.size].toDouble() / expected.size
    }
}

class ResamplerTest {
    @Test
    fun keepsPitchWhenDownsampling() {
        val src = FloatArray(44100) { (0.5 * kotlin.math.sin(2 * Math.PI * 330.0 * it / 44100)).toFloat() }
        val out = Resampler.resample(src, 44100, 16000)
        assertTrue(abs(out.size - 16000) <= 2)
        val frames = PitchDetector(16000).analyze(out).mapNotNull { it.midi }
        assertTrue(frames.isNotEmpty())
        assertTrue(frames.all { abs(it - PitchDetector.hzToMidi(330.0)) < 0.15 })
    }
}
