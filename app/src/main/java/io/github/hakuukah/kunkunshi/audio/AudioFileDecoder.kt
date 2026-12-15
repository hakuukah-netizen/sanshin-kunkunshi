package io.github.hakuukah.kunkunshi.audio

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import io.github.hakuukah.kunkunshi.core.Resampler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext

/**
 * 端末内の音声ファイル（mp3 / m4a / wav など）を、解析用の 16kHz モノラルに変換する。
 *
 * 大きなファイルでもメモリを使い切らないよう、少しずつモノラルにして 16kHz へ変換しながら読む。
 */
object AudioFileDecoder {
    private const val CHUNK_SEC = 10

    suspend fun decode(context: Context, uri: Uri, maxSec: Int = MicListener.MAX_SEC): FloatArray =
        withContext(Dispatchers.IO) {
            var extractor: MediaExtractor? = null
            var codec: MediaCodec? = null
            try {
                val ex = MediaExtractor().also { extractor = it }
                ex.setDataSource(context, uri, null)
                val track = (0 until ex.trackCount).firstOrNull {
                    ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
                } ?: error("音声が見つかりませんでした")
                ex.selectTrack(track)
                val format = ex.getTrackFormat(track)
                var sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                validate(sampleRate, channels)
                val dec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!).also { codec = it }
                dec.configure(format, null, null, 0)
                dec.start()

                var pcmFloat = false
                val pending = FloatList() // 元の標本化周波数のモノラル（最大 CHUNK_SEC 秒ぶん）
                val result = FloatList() // 16kHz モノラル
                val maxOut = maxSec.toLong() * Resampler.ANALYSIS_RATE
                fun flush() {
                    if (pending.size == 0) return
                    val resampled = Resampler.resample(pending.toArray(), sampleRate)
                    for (v in resampled) result.add(v)
                    pending.clear()
                }

                val info = MediaCodec.BufferInfo()
                var inputDone = false
                var outputDone = false
                var idleAfterInput = 0
                while (!outputDone) {
                    coroutineContext.ensureActive()
                    if (!inputDone) {
                        val inIdx = dec.dequeueInputBuffer(10_000)
                        if (inIdx >= 0) {
                            val buf = dec.getInputBuffer(inIdx)!!
                            val size = ex.readSampleData(buf, 0)
                            if (size < 0) {
                                dec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                dec.queueInputBuffer(inIdx, 0, size, ex.sampleTime, 0)
                                ex.advance()
                            }
                        }
                    }
                    val outIdx = dec.dequeueOutputBuffer(info, 10_000)
                    when {
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            flush()
                            val f = dec.outputFormat
                            sampleRate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            validate(sampleRate, channels)
                            pcmFloat = f.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                                f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                        }
                        outIdx >= 0 -> {
                            idleAfterInput = 0
                            val out = dec.getOutputBuffer(outIdx)!!.order(ByteOrder.nativeOrder())
                            out.position(info.offset)
                            out.limit(info.offset + info.size)
                            // チャンネルを平均してモノラルにしながら溜める
                            if (pcmFloat) {
                                val fb = out.asFloatBuffer()
                                while (fb.remaining() >= channels) {
                                    var s = 0f
                                    repeat(channels) { s += fb.get() }
                                    pending.add(s / channels)
                                }
                            } else {
                                val sb = out.asShortBuffer()
                                while (sb.remaining() >= channels) {
                                    var s = 0f
                                    repeat(channels) { s += sb.get() / 32768f }
                                    pending.add(s / channels)
                                }
                            }
                            dec.releaseOutputBuffer(outIdx, false)
                            if (pending.size >= CHUNK_SEC * sampleRate) flush()
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                            if (result.size + pending.size.toLong() * Resampler.ANALYSIS_RATE / sampleRate >= maxOut) outputDone = true
                        }
                        inputDone -> {
                            // 壊れたファイルで終わりの合図が来ないときに、待ち続けないようにする
                            if (++idleAfterInput > 300) outputDone = true
                        }
                    }
                }
                flush()
                result.toArray()
            } finally {
                codec?.let { runCatching { it.stop() }; it.release() }
                extractor?.release()
            }
        }

    private fun validate(sampleRate: Int, channels: Int) {
        require(sampleRate in 8_000..192_000) { "対応していない音声です（標本化周波数 $sampleRate Hz）" }
        require(channels in 1..8) { "対応していない音声です（$channels チャンネル）" }
    }

    /** boxing を避けるための簡単な可変長 float 配列。 */
    private class FloatList {
        private var data = FloatArray(1 shl 16)
        var size = 0
            private set

        fun add(v: Float) {
            if (size == data.size) data = data.copyOf(data.size * 2)
            data[size++] = v
        }

        fun clear() {
            size = 0
        }

        fun toArray(): FloatArray = data.copyOf(size)
    }
}
