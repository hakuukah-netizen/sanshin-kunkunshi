package io.github.hakuukah.kunkunshi.core

import kotlin.math.abs
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 学習済み音高モデル（SwiftF0 の形）を使う検出のテスト。モデルは偽物を使う。 */
class NeuralPitchDetectorTest {
    private val hop = NeuralPitchDetector.MODEL_HOP

    /** 256 サンプルごとに、音量から決めた高さを返す偽物（どこで区切って呼ばれても同じ答えになる）。 */
    private class LevelModel(val confidence: Float = 0.9f) : FramePitchModel {
        val calls = ArrayList<Int>()
        override fun pitch(audio: FloatArray): Pair<FloatArray, FloatArray> {
            calls += audio.size
            val n = audio.size / 256
            val hz = FloatArray(n) { k ->
                var s = 0.0
                for (i in k * 256 until (k + 1) * 256) s += audio[i] * audio[i]
                (100 + 1000 * sqrt(s / 256)).toFloat()
            }
            return hz to FloatArray(n) { confidence }
        }
    }

    @Test
    fun framesFollowModelPitchOnSameGridAsHarmonicDetector() {
        val audio = TestSynth.sine(220.0, 2.0)
        val model = FramePitchModel { a -> FloatArray(a.size / hop) { 220f } to FloatArray(a.size / hop) { 0.9f } }
        val frames = NeuralPitchDetector(model).analyze(audio)
        val reference = MelodyPitchDetector(16000).analyze(audio)
        assertEquals("時刻のそろい", reference.map { it.timeSec }, frames.map { it.timeSec })
        val voiced = frames.mapNotNull { it.midi }
        assertTrue(voiced.size > frames.size * 0.9)
        assertTrue(voiced.all { abs(it - 57.0) < 0.01 })
        // 確かさは倍音和のはっきり度と同じくらいの大きさに直す
        assertEquals(0.63, frames.first { it.midi != null }.clarity, 1e-6)
    }

    @Test
    fun lowConfidenceAndSilenceAreUnvoiced() {
        val tone = TestSynth.sine(220.0, 1.0)
        val audio = FloatArray(tone.size * 2).also { tone.copyInto(it) } // 後半は無音
        val unsure = FramePitchModel { a -> FloatArray(a.size / hop) { 220f } to FloatArray(a.size / hop) { 0.4f } }
        assertTrue(NeuralPitchDetector(unsure, voicedThreshold = 0.5).analyze(audio).all { it.midi == null })
        // しきい値を下げれば同じ確かさでも音ありになる（メロディーモード）
        assertTrue(NeuralPitchDetector(unsure, voicedThreshold = 0.3).analyze(audio).any { it.midi != null })
        // 無音の所は、モデルが高さを返しても使わない
        val sure = FramePitchModel { a -> FloatArray(a.size / hop) { 220f } to FloatArray(a.size / hop) { 0.99f } }
        val frames = NeuralPitchDetector(sure).analyze(audio)
        assertTrue(frames.filter { it.timeSec > 1.2 }.all { it.midi == null })
    }

    @Test
    fun longAudioIsSplitWithoutChangingResult() {
        // 音量がゆっくり変わる 9 秒の音。区切り幅 100 フレーム（1.6 秒）で区切っても、区切らない場合と同じになること
        val sr = 16000
        val audio = FloatArray(9 * sr) { i -> (0.3 * (1 + i.toDouble() / (9 * sr)) * kotlin.math.sin(2 * Math.PI * 220 * i / sr)).toFloat() }
        val whole = LevelModel()
        val split = LevelModel()
        val a = NeuralPitchDetector(whole, windowFrames = 10_000).analyze(audio)
        val b = NeuralPitchDetector(split, windowFrames = 100).analyze(audio)
        assertEquals(1, whole.calls.size)
        assertTrue("区切って呼ぶ", split.calls.size >= 5)
        // 1回に渡す長さは、区切り幅＋前後の余分まで
        assertTrue(split.calls.all { it <= (100 + NeuralPitchDetector.LEFT_FRAMES + NeuralPitchDetector.LOOKAHEAD_FRAMES) * hop })
        assertEquals(a.size, b.size)
        for (i in a.indices) assertEquals(a[i].midi!!, b[i].midi!!, 1e-9)
    }

    @Test
    fun transcriberUsesModelAndFallsBackWhenItFails() {
        val notes = listOf(64.0, 66.0, 67.0, 69.0, 71.0).mapIndexed { i, m -> TestSynth.N(m, i.toDouble(), 1.0) }
        val audio = TestSynth.render(notes, 120.0)
        // 正しい高さを返すモデル：音の高さはモデルのものが使われる（倍音和なら取れない 1 半音ずれを入れて確かめる）
        val shifted = FramePitchModel { a ->
            val n = a.size / hop
            val hz = FloatArray(n) { k ->
                val t = k * hop / 16000.0 - 0.5
                val m = notes.firstOrNull { t >= it.startBeat * 0.5 && t < (it.startBeat + it.beats) * 0.5 }?.midi ?: 64.0
                TestSynth.midiToHz(m + 1).toFloat()
            }
            hz to FloatArray(n) { 0.95f }
        }
        val t = Transcriber(16000, shifted)
        val withModel = t.transcribe(audio)
        assertTrue(t.usedPitchModel)
        assertTrue(withModel.notes.isNotEmpty())
        assertTrue("モデルの高さ", withModel.notes.all { n -> notes.any { abs(n.midi - (it.midi + 1)) < 0.3 } })

        // モデルが失敗したら、倍音和の方式でそのまま続ける
        val broken = FramePitchModel { error("このモデルは動かない") }
        val t2 = Transcriber(16000, broken)
        val fallback = t2.transcribe(audio)
        assertTrue(!t2.usedPitchModel)
        assertTrue(fallback.notes.all { n -> notes.any { abs(n.midi - it.midi) < 0.3 } })
        assertEquals(Transcriber(16000).transcribe(audio).score.cells, fallback.score.cells)
    }

    @Test(expected = java.util.concurrent.CancellationException::class)
    fun cancellationIsNotSwallowed() {
        val model = FramePitchModel { a -> FloatArray(a.size / hop) to FloatArray(a.size / hop) }
        Transcriber(16000, model).transcribe(TestSynth.sine(220.0, 2.0), isCancelled = { true })
    }

    @Test
    fun shortAudioGivesNoFrames() {
        assertTrue(NeuralPitchDetector(LevelModel()).analyze(FloatArray(100)).isEmpty())
    }
}
