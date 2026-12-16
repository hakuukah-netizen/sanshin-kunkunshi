package io.github.hakuukah.kunkunshi.eval

import io.github.hakuukah.kunkunshi.core.Cell
import io.github.hakuukah.kunkunshi.core.Score
import io.github.hakuukah.kunkunshi.core.Slot
import io.github.hakuukah.kunkunshi.core.Symbol
import io.github.hakuukah.kunkunshi.core.Tuning
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 評価の物差しそのものが正しいことのテスト。 */
class EvalTest {
    @Test
    fun kksFileParses() {
        val k = KksFile.parse("# title: テスト\n# root: 50\n# bpm: 100\n合 ○ 四/上\n工")
        assertEquals("テスト", k.title)
        assertEquals(50, k.rootMidi)
        assertEquals(listOf(listOf("合"), listOf("○"), listOf("四", "上"), listOf("工")), k.cells)
        // ○ は前の音をのばす。四/上 は半拍ずつ
        val n = k.notesInBeats()
        assertEquals(listOf(0.0, 2.0, 2.5, 3.0), n.map { it.first })
        assertEquals(2.0, n[0].second, 1e-9)
        assertEquals(listOf(50, 55, 57, 62), n.map { it.third })
    }

    @Test
    fun repositorySongsAreValid() {
        val dir = listOf(File("songs"), File("eval/songs")).first { it.isDirectory }
        val files = dir.listFiles { f -> f.extension == "kks" }!!
        assertTrue(files.isNotEmpty())
        for (f in files) assertTrue(f.name, KksFile.read(f).cells.size >= 16)
    }

    @Test
    fun sequenceAccuracyCountsEdits() {
        assertEquals(1.0, Metrics.sequenceAccuracy(listOf("合", "四"), listOf("合", "四")), 1e-9)
        assertEquals(0.5, Metrics.sequenceAccuracy(listOf("合", "四"), listOf("合", "工")), 1e-9)
        assertEquals(0.0, Metrics.sequenceAccuracy(listOf("合"), listOf("四", "工", "五")), 1e-9)
    }

    @Test
    fun noteFMatchesOnsetAndPitch() {
        val ref = listOf(RefNote(1.0, 1.5, 60.0), RefNote(2.0, 2.5, 62.0))
        assertEquals(1.0, Metrics.noteF(ref, listOf(EstNote(1.05, 60.2), EstNote(1.98, 62.0)), 0.1), 1e-9)
        // 時刻がずれすぎ、高さ違い
        assertEquals(0.0, Metrics.noteF(ref, listOf(EstNote(1.3, 60.0), EstNote(2.0, 63.0)), 0.1), 1e-9)
        // オクターブ違いは octaveFree のときだけ正しい
        assertEquals(0.0, Metrics.noteF(ref.take(1), listOf(EstNote(1.0, 72.0)), 0.1), 1e-9)
        assertEquals(1.0, Metrics.noteF(ref.take(1), listOf(EstNote(1.0, 72.0)), 0.1, octaveFree = true), 1e-9)
        // 1つの正解に推定は1つまで（同じ音を2回出すと適合率が下がる）
        assertEquals(2.0 / 3, Metrics.noteF(ref.take(1), listOf(EstNote(1.0, 60.0), EstNote(1.02, 60.0)), 0.1), 1e-9)
    }

    @Test
    fun scoreNotesUseTheBeatGrid() {
        val score = Score(
            "t", Tuning.HONCHOSHI, 48, 120.0, 1.0,
            listOf(Cell(listOf(Slot(Symbol.AI))), Cell(listOf(Slot.REST)), Cell(listOf(Slot(Symbol.SHI), Slot(Symbol.KOU)))),
        )
        val n = Metrics.scoreNotes(score)
        assertEquals(listOf(1.0, 2.0, 2.25), n.map { it.onsetSec })
        assertEquals(listOf(48.0, 53.0, 60.0), n.map { it.midi })
        // 移調を許すと、オクターブ上の推定も一致
        val ref = n.map { RefNote(it.onsetSec, it.onsetSec + 0.2, it.midi - 12) }
        assertEquals(1.0 to 12, Metrics.bestShiftF(ref, n, 0.1, anyShift = false))
    }

    @Test
    fun cellsFromGridWritesRestsAndHalfBeats() {
        // 拍 0: 合、拍 1: なし、拍 2: 裏だけ 四
        val cells = Datasets.cellsFromGrid(listOf(0.0 to 48, 1.25 to 53), beat = 0.5, root = 48)
        assertEquals(listOf(listOf("合"), listOf("○"), listOf("○", "四")), cells)
    }

    @Test
    fun synthIsDeterministicAndHasThePitch() {
        val notes = listOf(PNote(0.1, 0.8, 57.0))
        val a = Synth.sanshin(notes, 16000, seed = 1)
        val b = Synth.sanshin(notes, 16000, seed = 1)
        assertTrue(a.contentEquals(b))
        val t = io.github.hakuukah.kunkunshi.core.Transcriber(16000).transcribe(a)
        assertTrue("音 ${t.notes}", t.notes.any { kotlin.math.abs(it.midi - 57.0) < 0.5 })
    }

    @Test
    fun alignerFindsTheShift() {
        // MIDI の音を 0.3 秒遅らせて合成した音で、ずれを見つけられる
        val midi = listOf(60, 64, 67, 65, 62, 60, 67, 69).mapIndexed { i, m -> MidiNote(0, 0, 0.5 + i * 0.4, 0.8 + i * 0.4, m, 100) }
        val audio = Synth.sanshin(midi.map { PNote(it.onsetSec + 0.3, 0.35, it.midi.toDouble()) }, 16000 * 5, seed = 2)
        assertEquals(0.3, Aligner.offsetSec(audio, midi), 0.04)
    }
}
