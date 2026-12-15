package io.github.hakuukah.kunkunshi.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** ボーカル分離の前後の計算（STFT、マスク、元に戻す、区切りのつなぎ目）のテスト。モデルは偽物を使う。 */
class VocalSeparatorTest {
    private fun rms(x: FloatArray, from: Int = 0, to: Int = x.size): Double =
        kotlin.math.sqrt((from until to).sumOf { x[it].toDouble() * x[it] } / (to - from))

    @Test
    fun passThroughModelKeepsTheSound() {
        // モデルが「全部歌」と答えれば、元の音がほぼそのまま戻る（高い音は 11kHz で切れるが 16kHz の音には関係ない）
        val x = TestSynth.render(listOf(TestSynth.N(60.0, 0.0, 4.0), TestSynth.N(67.0, 4.0, 4.0)), 120.0)
        val y = VocalSeparator { mag, _ -> mag }.separate(x)
        assertEquals(x.size, y.size)
        val err = FloatArray(x.size) { x[it] - y[it] }
        // 端（最初と最後の 0.1 秒）を除いて比べる
        val a = 1600; val b = x.size - 1600
        assertTrue("誤差 ${rms(err, a, b)} / 元 ${rms(x, a, b)}", rms(err, a, b) < rms(x, a, b) * 0.05)
    }

    @Test
    fun silentModelRemovesTheSound() {
        val x = TestSynth.render(listOf(TestSynth.N(60.0, 0.0, 4.0)), 120.0)
        val y = VocalSeparator { mag, _ -> FloatArray(mag.size) }.separate(x)
        assertTrue(rms(y) < rms(x) * 0.01)
    }

    @Test
    fun longAudioIsProcessedInSegmentsWithoutGaps() {
        // 区切って処理しても、つなぎ目で音が欠けたり倍になったりしない
        val x = TestSynth.sine(330.0, 50.0)
        var calls = 0
        val y = VocalSeparator(segmentSec = 12.0) { mag, _ -> calls++; mag }.separate(x)
        assertTrue("区切って呼ばれる: $calls", calls >= 4)
        val step = 16000 / 2
        for (s in 1 until x.size / step - 1) {
            val r = rms(y, s * step, (s + 1) * step)
            assertTrue("$s 区間 $r", abs(r - rms(x, s * step, (s + 1) * step)) < 0.02)
        }
    }

    @Test
    fun modelInputHasSpleeterShape() {
        var shapeOk = false
        VocalSeparator { mag, splits ->
            shapeOk = mag.size == 2 * splits * 512 * 1024
            mag
        }.separate(TestSynth.sine(440.0, 3.0))
        assertTrue(shapeOk)
    }

    @Test
    fun canBeCancelled() {
        try {
            VocalSeparator { mag, _ -> mag }.separate(TestSynth.sine(440.0, 30.0), isCancelled = { true })
            assertTrue("止まらなかった", false)
        } catch (_: java.util.concurrent.CancellationException) {
        }
    }
}
