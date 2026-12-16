package io.github.hakuukah.kunkunshi.core

import java.io.File
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** アプリに同梱した本物の SwiftF0 モデルを、アプリと同じクラスで動かすテスト（JVM 版 ONNX Runtime）。 */
class OnnxSwiftF0Test {
    private val modelFile = listOf("../app/src/main/assets/models/swift-f0.onnx", "app/src/main/assets/models/swift-f0.onnx")
        .map(::File).first { it.exists() }

    @Test
    fun realModelFindsSinePitch() {
        OnnxSwiftF0(modelFile.readBytes()).use { model ->
            val audio = TestSynth.sine(220.0, 1.0)
            val (hz, conf) = model.pitch(audio)
            assertTrue("256 サンプルごと", abs(audio.size / NeuralPitchDetector.MODEL_HOP - hz.size) <= 1)
            assertEquals(hz.size, conf.size)
            val mid = hz.size / 2
            assertTrue("高さ ${hz[mid]}", abs(PitchDetector.hzToMidi(hz[mid].toDouble()) - 57.0) < 0.3)
            assertTrue("確かさ ${conf[mid]}", conf[mid] > 0.5f)
        }
    }

    @Test
    fun transcriberUsesRealModelOnSynthesizedSanshinPhrase() {
        val notes = listOf(52.0, 57.0, 59.0, 62.0, 64.0, 62.0, 59.0, 57.0).mapIndexed { i, m -> TestSynth.N(m, i.toDouble(), 1.0) }
        val audio = TestSynth.render(notes, 120.0, noise = 0.01, seed = 3)
        OnnxSwiftF0(modelFile.readBytes()).use { model ->
            val t = Transcriber(16000, model)
            val result = t.transcribe(audio, TranscribeOptions(rootMidi = 52))
            assertTrue("モデルを使えた: ${t.pitchModelError}", t.usedPitchModel)
            val got = result.notes.map { Math.round(it.midi).toDouble() }
            println("[SwiftF0] notes=$got")
            assertTrue("音の高さ ${got}", notes.map { it.midi }.count { it in got } >= 7)
        }
    }
}
