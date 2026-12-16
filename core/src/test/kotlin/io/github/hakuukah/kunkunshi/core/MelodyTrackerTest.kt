package io.github.hakuukah.kunkunshi.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 旋律の道筋選び（ビタビ法）のきまりを確かめる。 */
class MelodyTrackerTest {
    private val base = 45
    private val count = 40

    /** フレームごとに「半音 → 目立ち具合」を与えて、MelodyPitchDetector と同じ形のデータを作る。 */
    private fun build(spec: List<Map<Int, Float>?>): Pair<List<Frame>, List<FloatArray?>> {
        val frames = ArrayList<Frame>()
        val sal = ArrayList<FloatArray?>()
        for ((t, m) in spec.withIndex()) {
            if (m == null) {
                frames += Frame(t * 0.01, null, 0.0, 0.0)
                sal += null
                continue
            }
            val a = FloatArray(count * 2) { if (it % 2 == 1) (base + it / 2).toFloat() else 0f }
            for ((midi, v) in m) a[2 * (midi - base)] = v
            val best = m.maxBy { it.value }
            frames += Frame(t * 0.01, best.key.toDouble(), 0.1, best.value.toDouble())
            sal += a
        }
        return frames to sal
    }

    private fun track(spec: List<Map<Int, Float>?>): List<Int?> {
        val (f, s) = build(spec)
        return MelodyTracker().track(f, s, base, count).map { it.midi?.let { m -> Math.round(m).toInt() } }
    }

    @Test
    fun shortJumpToAccompanimentIsIgnored() {
        // 60 がずっと鳴っていて、途中の 4 フレーム（0.04 秒）だけ伴奏の 67 のほうが目立つ
        val spec = List(100) { t -> if (t in 40..43) mapOf(60 to 0.5f, 67 to 0.8f) else mapOf(60 to 0.8f, 67 to 0.3f) }
        val got = track(spec)
        assertEquals(List(100) { 60 }, got)
    }

    @Test
    fun octaveFlickerIsIgnored() {
        val spec = List(100) { t -> if (t % 10 == 3) mapOf(57 to 0.6f, 69 to 0.7f) else mapOf(57 to 0.8f, 69 to 0.4f) }
        assertEquals(List(100) { 57 }, track(spec))
    }

    @Test
    fun realNoteChangesAndBigJumpsAreKept() {
        // 合 → 七（17 半音上）→ 合 のような大きな跳びも、0.2 秒ずつ続けば残す
        val spec = List(60) { t ->
            when (t / 20) {
                0 -> mapOf(48 to 0.8f)
                1 -> mapOf(65 to 0.8f, 48 to 0.2f)
                else -> mapOf(48 to 0.8f)
            }
        }
        val got = track(spec)
        assertEquals(48, got[10])
        assertEquals(65, got[30])
        assertEquals(48, got[50])
    }

    @Test
    fun silenceStaysSilent() {
        val spec = List(30) { t -> if (t in 10..19) null else mapOf(60 to 0.8f) }
        val got = track(spec)
        assertNull(got[15])
        assertEquals(60, got[5])
        assertEquals(60, got[25])
    }
}
