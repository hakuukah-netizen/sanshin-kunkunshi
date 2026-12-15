package io.github.hakuukah.kunkunshi.audio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import io.github.hakuukah.kunkunshi.core.Resampler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import kotlin.math.sqrt

/**
 * マイクで再生中の音を聞き取る。
 *
 * 音はメモリ上にだけ溜め、[listen] の戻り値として解析に渡したら捨てる。ファイルには書かない。
 */
class MicListener(private val context: Context) {
    data class Level(val rms: Float, val elapsedSec: Double)

    private val _level = MutableStateFlow(Level(0f, 0.0))
    val level: StateFlow<Level> = _level

    @Volatile
    private var stopRequested = false

    fun stop() {
        stopRequested = true
    }

    /** 止められるか最大時間に達するまで聞き取り、16kHz モノラルの音を返す。RECORD_AUDIO の許可が必要。 */
    @SuppressLint("MissingPermission")
    suspend fun listen(maxSec: Int = MAX_SEC): FloatArray = withContext(Dispatchers.IO) {
        stopRequested = false
        _level.value = Level(0f, 0.0)
        val rate = Resampler.ANALYSIS_RATE
        val minBuf = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val bufSize = maxOf(minBuf, rate / 5 * 2)
        val record = AudioRecord(audioSource(), rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufSize)
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            error("マイクを開けませんでした")
        }
        val chunks = ArrayList<ShortArray>()
        var total = 0
        val buf = ShortArray(rate / 10)
        try {
            record.startRecording()
            check(record.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                "マイクを使えませんでした。ほかのアプリがマイクを使っていないか確かめてください"
            }
            while (coroutineContext.isActive && !stopRequested && total < maxSec * rate) {
                val n = record.read(buf, 0, buf.size)
                if (n < 0) error("マイクの読み取りが止まりました（$n）")
                if (n == 0) continue
                chunks += buf.copyOf(n)
                total += n
                var s = 0.0
                for (i in 0 until n) s += (buf[i] / 32768.0) * (buf[i] / 32768.0)
                _level.value = Level(sqrt(s / n).toFloat(), total.toDouble() / rate)
            }
        } finally {
            runCatching { record.stop() }
            record.release()
        }
        val out = FloatArray(total)
        var p = 0
        for (c in chunks) {
            for (v in c) out[p++] = v / 32768f
        }
        chunks.clear()
        out
    }

    /** 端末が対応していれば、雑音除去などの加工をしていない音を使う。 */
    private fun audioSource(): Int {
        val am = context.getSystemService(AudioManager::class.java)
        val unprocessed = am?.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"
        return if (unprocessed) MediaRecorder.AudioSource.UNPROCESSED else MediaRecorder.AudioSource.VOICE_RECOGNITION
    }

    companion object {
        const val MAX_SEC = 10 * 60
    }
}
