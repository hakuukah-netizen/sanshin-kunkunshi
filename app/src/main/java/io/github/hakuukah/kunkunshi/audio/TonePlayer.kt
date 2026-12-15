package io.github.hakuukah.kunkunshi.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import io.github.hakuukah.kunkunshi.core.Score
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin

/** 工工四の音を合成して鳴らす。直した譜面が合っているか、耳で確かめるために使う。 */
class TonePlayer {
    private val rate = 22050

    @Volatile
    private var track: AudioTrack? = null

    fun stop() {
        track?.let { runCatching { it.pause(); it.flush(); it.release() } }
        track = null
    }

    /** 1音だけ鳴らす。 */
    suspend fun playNote(midi: Int, sec: Double = 0.6) = play(render(listOf(0.0 to midi), sec))

    /** 譜面を通しで鳴らす。空欄のマスは前の音をのばす。 */
    suspend fun playScore(score: Score) {
        val beat = 60.0 / score.bpm
        val events = ArrayList<Pair<Double, Int>>()
        for ((i, cell) in score.cells.withIndex()) {
            val n = cell.slots.size
            for ((s, slot) in cell.slots.withIndex()) {
                val sym = slot.symbol ?: continue
                events += (i + s.toDouble() / n) * beat to score.rootMidi + score.tuning.semitoneOf(sym)
            }
        }
        if (events.isNotEmpty()) play(render(events, score.cells.size * beat + 1.0))
    }

    private fun render(events: List<Pair<Double, Int>>, totalSec: Double): ShortArray {
        val out = FloatArray((totalSec * rate).toInt())
        for ((k, e) in events.withIndex()) {
            val (t0, midi) = e
            val hz = 440.0 * 2.0.pow((midi - 69) / 12.0)
            val start = (t0 * rate).toInt()
            val end = if (k + 1 < events.size) (events[k + 1].first * rate).toInt() + rate / 20 else out.size
            for (i in start until minOf(end, out.size)) {
                val t = (i - start).toDouble() / rate
                var v = 0.0
                for (h in 1..5) v += exp(-t * (2.0 + h)) / h * sin(2 * PI * hz * h * t)
                out[i] += (v * 0.35 * minOf(1.0, t / 0.004)).toFloat()
            }
        }
        return ShortArray(out.size) { (out[it].coerceIn(-1f, 1f) * 32767).toInt().toShort() }
    }

    private suspend fun play(pcm: ShortArray) = withContext(Dispatchers.IO) {
        stop()
        val t = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
            .setAudioFormat(
                AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build(),
            )
            .setBufferSizeInBytes(pcm.size * 2)
            .setTransferMode(AudioTrack.MODE_STATIC)
            .build()
        t.write(pcm, 0, pcm.size)
        track = t
        t.play()
    }
}
