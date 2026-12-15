package io.github.hakuukah.kunkunshi.audio

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import io.github.hakuukah.kunkunshi.core.SpectrogramModel
import io.github.hakuukah.kunkunshi.core.VocalSeparator
import java.io.Closeable
import java.nio.FloatBuffer

/**
 * Spleeter（Deezer、MIT ライセンス）の歌用モデルを ONNX Runtime で動かす。
 * モデルはアプリに同梱していて、ネットには接続しない。
 */
class OnnxVocalModel(context: Context) : SpectrogramModel, Closeable {
    private val env = OrtEnvironment.getEnvironment()
    private val session: OrtSession

    init {
        val bytes = context.assets.open(MODEL_ASSET).use { it.readBytes() }
        val options = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(Runtime.getRuntime().availableProcessors().coerceIn(1, 4))
        }
        session = options.use { env.createSession(bytes, it) }
    }

    override fun vocals(magnitude: FloatArray, splits: Int): FloatArray {
        val shape = longArrayOf(2, splits.toLong(), VocalSeparator.SPLIT.toLong(), VocalSeparator.BINS.toLong())
        OnnxTensor.createTensor(env, FloatBuffer.wrap(magnitude), shape).use { input ->
            session.run(mapOf(session.inputNames.first() to input)).use { result ->
                val out = result[0] as OnnxTensor
                val buf = out.floatBuffer
                return FloatArray(buf.remaining()).also { buf.get(it) }
            }
        }
    }

    override fun close() = session.close()

    companion object {
        const val MODEL_ASSET = "models/spleeter-2stems-vocals-fp16.onnx"
    }
}
