package io.github.hakuukah.kunkunshi.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** かんたん版（必要な音だけにそぎ落とした工工四）のテスト。 */
class SimplifierTest {
    /** "中 工/七 ○ 合" のような書き方から譜面を作る。 */
    private fun score(text: String, conf: Double = 0.9): Score = Score(
        title = "曲", tuning = Tuning.HONCHOSHI, rootMidi = 48, bpm = 120.0, firstBeatSec = 0.0,
        cells = text.split(" ").map { c ->
            Cell(c.split("/").map { s ->
                if (s == "○") Slot.REST else Slot(Symbol.fromChar(s), conf)
            })
        },
    )

    private fun text(s: Score) = s.cells.joinToString(" ") { c -> c.slots.joinToString("/") { it.label } }

    @Test
    fun keepsOneNotePerBeat() {
        // 半拍の音は表の音だけ残す。表が休みなら裏の音を使う
        assertEquals("中 工 尺 合", text(Simplifier.simplify(score("中 工/七 ○/尺 合"))))
    }

    @Test
    fun repeatedNoteBecomesHold() {
        // 同じ音が続いたら、2つ目からは ○（のばす）
        assertEquals("中 ○ ○ 工", text(Simplifier.simplify(score("中 中 中 工"))))
    }

    @Test
    fun removesShortOrnamentBetweenSameNotes() {
        // 同じ音のあいだに1拍だけはさまった隣の音（装飾）は消して、のばす
        assertEquals("工 ○ ○ 上", text(Simplifier.simplify(score("工 七 工 上"))))
    }

    @Test
    fun dropsUnsureNotes() {
        val s = score("中 工 尺 合").let { it.replaceSlot(1, 0, Slot(Symbol.KOU, 0.2, needsCheck = true)) }
        assertEquals("中 ○ 尺 合", text(Simplifier.simplify(s)))
    }

    @Test
    fun keepsTitleSettingsAndLength() {
        val src = score("中 工/七 ○ 合 合 上")
        val s = Simplifier.simplify(src)
        assertEquals(src.cells.size, s.cells.size)
        assertEquals(src.bpm, s.bpm, 0.0)
        assertEquals(src.rootMidi, s.rootMidi)
        assertTrue(s.title.endsWith("（かんたん）"))
        assertTrue(s.symbolCount < src.symbolCount)
    }

    @Test
    fun simplifyingTwiceChangesNothing() {
        val once = Simplifier.simplify(score("中 工/七 ○ 合 合 上 工 七 工"))
        assertEquals(text(once), text(Simplifier.simplify(once)))
        assertEquals(once.title, Simplifier.simplify(once).title)
    }
}
