package io.github.hakuukah.kunkunshi.eval

import io.github.hakuukah.kunkunshi.core.NoteSegmenter
import io.github.hakuukah.kunkunshi.core.PitchDetector
import io.github.hakuukah.kunkunshi.core.Simplifier
import io.github.hakuukah.kunkunshi.core.TranscribeOptions
import io.github.hakuukah.kunkunshi.core.Transcriber
import io.github.hakuukah.kunkunshi.core.Transcription

/**
 * 比べる方式。新しい方式を試すときは、ここに1つ足して `--methods 名前` で選ぶ。
 * 音は 16kHz・モノラル、-1〜1。
 */
interface Method {
    val id: String
    val description: String
    fun transcribe(samples: FloatArray, options: TranscribeOptions): Transcription
}

object Methods {
    private val sr = Synth.SR

    val all: List<Method> = listOf(
        object : Method {
            override val id = "current"
            override val description = "今のアプリの方式（倍音和で旋律を取る、詳しい版）"
            override fun transcribe(samples: FloatArray, options: TranscribeOptions) = Transcriber(sr).transcribe(samples, options)
        },
        object : Method {
            override val id = "current-simple"
            override val description = "今のアプリの方式のかんたん版（1拍1音、装飾と低自信を消す）"
            override fun transcribe(samples: FloatArray, options: TranscribeOptions): Transcription {
                val t = Transcriber(sr).transcribe(samples, options)
                return t.copy(score = Simplifier.simplify(t.score))
            }
        },
        object : Method {
            override val id = "yin"
            override val description = "比較用: 最初の版の YIN（単音向け）で音を取り、あとは今の方式と同じ"
            override fun transcribe(samples: FloatArray, options: TranscribeOptions): Transcription {
                val x = Transcriber.normalize(samples)
                val frames = PitchDetector(sr).analyze(x)
                val seg = if (options.melody) NoteSegmenter(pitchFromWholeNote = true) else NoteSegmenter()
                val notes = Transcriber.withoutBass(seg.segment(frames).filter { it.midi in Transcriber.SANSHIN_MIDI_RANGE })
                return Transcriber.arrange(notes, options, samples.size.toDouble() / sr)
            }
        },
    )

    fun byId(id: String): Method = all.firstOrNull { it.id == id }
        ?: error("方式 '$id' はない。使えるもの: ${all.joinToString { it.id }}")
}
