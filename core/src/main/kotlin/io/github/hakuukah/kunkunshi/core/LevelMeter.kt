package io.github.hakuukah.kunkunshi.core

import kotlin.math.log10

/** 聞き取り画面と小窓で使う、音量メーターと経過時間の表示。 */
object LevelMeter {
    private const val FLOOR_DB = -60.0

    /** 音量（RMS、0〜1）を -60dB〜0dB の範囲で 0〜1 にする。 */
    fun progress(rms: Float): Float {
        if (rms <= 0f) return 0f
        val db = 20 * log10(rms.toDouble())
        return ((db - FLOOR_DB) / -FLOOR_DB).toFloat().coerceIn(0f, 1f)
    }

    /** 聞き取りを始めて3秒たっても -45dB より小さければ「音が小さい」とみなす。 */
    fun isTooQuiet(rms: Float, elapsedSec: Double): Boolean =
        elapsedSec > 3.0 && progress(rms) < 0.25f

    fun formatElapsed(sec: Double): String {
        val s = sec.toInt()
        return "${s / 60}:${(s % 60).toString().padStart(2, '0')}"
    }
}
