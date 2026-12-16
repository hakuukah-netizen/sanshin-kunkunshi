package io.github.hakuukah.kunkunshi.core

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * 実際の録音で精度を比べるための道具（録音はリポジトリに入れない）。
 * 環境変数 EVAL_WAV（16kHz・モノラル・16bit の WAV）があるときだけ動き、検出した音と下書きを書き出す。
 * EVAL_OUT に書き出し先（.tsv）。EVAL_ROOT で合の高さを指定できる。
 */
class EvalDumpTest {
    @Test
    fun dump() {
        val wav: String? = System.getenv("EVAL_WAV")
        assumeTrue(wav != null)
        val samples = readWav16(File(requireNotNull(wav)))
        val melody = System.getenv("EVAL_MELODY") == "1"
        val root = System.getenv("EVAL_ROOT")?.toIntOrNull()
        val t = Transcriber(16000).transcribe(samples, TranscribeOptions(rootMidi = root, melody = melody))
        val out = File(System.getenv("EVAL_OUT") ?: "$wav.notes.tsv")
        out.printWriter().use { w ->
            w.println("# root=${t.root.rootMidi} offset=${t.root.centsOffset} bpm=${t.tempo.bpm} first=${t.tempo.firstBeatSec}")
            w.println("# cells=" + t.score.cells.joinToString(" ") { c -> c.slots.joinToString("/") { it.label.ifEmpty { "・" } } })
            for (n in t.notes) w.println("${n.startSec}\t${n.endSec}\t${n.midi}\t${n.confidence}\t${n.attack}")
        }
        println("wrote $out")
    }

    private fun readWav16(f: File): FloatArray {
        val b = ByteBuffer.wrap(f.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        var pos = 12
        while (pos + 8 <= b.limit()) {
            val id = String(ByteArray(4) { b.get(pos + it) })
            val size = b.getInt(pos + 4)
            if (id == "data") {
                val n = size / 2
                return FloatArray(n) { b.getShort(pos + 8 + it * 2) / 32768f }
            }
            pos += 8 + size + (size and 1)
        }
        error("data chunk なし")
    }
}
