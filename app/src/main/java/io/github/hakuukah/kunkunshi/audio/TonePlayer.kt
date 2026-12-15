package io.github.hakuukah.kunkunshi.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import io.github.hakuukah.kunkunshi.core.Score
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlin.coroutines.coroutineContext
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin

/**
 * 工工四の音を合成して鳴らす。直した譜面が合っているか、耳で確かめるために使う。
 *
 * 再生は常に1つだけ。新しく鳴らすと前の再生は止まる。合成は少しずつ行い、メインスレッドでは計算しない。
 */
class TonePlayer(private val scope: CoroutineScope) {
    private val rate = 22050

    @OptIn(ExperimentalCoroutinesApi::class)
    private val audioDispatcher = Dispatchers.IO.limitedParallelism(1)
    private var job: Job? = null

    fun stop() {
        job?.cancel()
        job = null
    }

    /** 1音だけ鳴らす。 */
    fun playNote(midi: Int) = start(listOf(0.0 to midi), 0.6)

    /** 譜面を通しで鳴らす。空欄のマスは前の音をのばす。 */
    fun playScore(score: Score) {
        val beat = 60.0 / score.bpm
        val events = ArrayList<Pair<Double, Int>>()
        for ((i, cell) in score.cells.withIndex()) {
            val n = cell.slots.size
            for ((s, slot) in cell.slots.withIndex()) {
                val sym = slot.symbol ?: continue
                events += (i + s.toDouble() / n) * beat to score.rootMidi + score.tuning.semitoneOf(sym)
            }
        }
        if (events.isNotEmpty()) start(events, score.cells.size * beat + 1.0)
    }

    private fun start(events: List<Pair<Double, Int>>, totalSec: Double) {
        val previous = job
        job = scope.launch(audioDispatcher) {
            previous?.cancelAndJoinQuietly()
            stream(events, totalSec)
        }
    }

    private suspend fun Job.cancelAndJoinQuietly() {
        cancel()
        join()
    }

    private suspend fun stream(events: List<Pair<Double, Int>>, totalSec: Double) {
        val chunk = rate / 4
        val minBuf = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val track = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
                .setAudioFormat(
                    AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build(),
                )
                .setBufferSizeInBytes(maxOf(minBuf, chunk * 2 * 2))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        }.getOrNull() ?: return
        try {
            track.play()
            val total = (totalSec * rate).toInt()
            val buf = ShortArray(chunk)
            var pos = 0
            var first = 0
            while (pos < total) {
                coroutineContext.ensureActive()
                val n = minOf(chunk, total - pos)
                // まだ鳴り終わらない音だけを見る
                while (first < events.size && nextStart(events, first) * rate < pos - rate * 3) first++
                for (i in 0 until n) {
                    var v = 0.0
                    val p = pos + i
                    var k = first
                    while (k < events.size && events[k].first * rate <= p) {
                        val endSample = nextStart(events, k) * rate + rate / 20
                        if (p < endSample) v += voice(events[k].second, (p - events[k].first * rate) / rate)
                        k++
                    }
                    buf[i] = (v.coerceIn(-1.0, 1.0) * 32767).toInt().toShort()
                }
                track.write(buf, 0, n)
                pos += n
            }
        } finally {
            runCatching { track.pause(); track.flush() }
            track.release()
        }
    }

    private fun nextStart(events: List<Pair<Double, Int>>, k: Int): Double =
        if (k + 1 < events.size) events[k + 1].first else Double.MAX_VALUE / 4

    private fun voice(midi: Int, t: Double): Double {
        if (t > 3.0) return 0.0
        val hz = 440.0 * 2.0.pow((midi - 69) / 12.0)
        var v = 0.0
        for (h in 1..5) v += exp(-t * (2.0 + h)) / h * sin(2 * PI * hz * h * t)
        return v * 0.35 * minOf(1.0, t / 0.004)
    }
}
