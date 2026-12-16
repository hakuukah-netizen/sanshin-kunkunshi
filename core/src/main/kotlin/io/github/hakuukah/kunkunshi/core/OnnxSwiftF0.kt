package io.github.hakuukah.kunkunshi.core

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.Closeable
import java.nio.FloatBuffer

/**
 * SwiftF0（Lars Nieradzik、MIT ライセンス）の音高モデルを ONNX Runtime で動かす。
 * 16kHz の音をそのまま渡すと、256 サンプルごとの高さ（Hz）と確かさが返る。
 *
 * ONNX Runtime は :core では compileOnly（Android アプリでは onnxruntime-android、テストでは JVM 版を使う）。
 * 同じ API なので、本物のモデルを使ったテストをこのクラスそのものに対して PC 上で行える。
 */
class OnnxSwiftF0(modelBytes: ByteArray, threads: Int = 2) : FramePitchModel, Closeable {
    private val env = OrtEnvironment.getEnvironment()
    private val session: OrtSession = OrtSession.SessionOptions().use { o ->
        o.setIntraOpNumThreads(threads)
        env.createSession(modelBytes, o)
    }

    override fun pitch(audio: FloatArray): Pair<FloatArray, FloatArray> {
        OnnxTensor.createTensor(env, FloatBuffer.wrap(audio), longArrayOf(1, audio.size.toLong())).use { input ->
            OnnxTensor.createTensor(env, FloatBuffer.wrap(floatArrayOf(NeuralPitchDetector.FMIN_HZ)), longArrayOf()).use { fmin ->
                OnnxTensor.createTensor(env, FloatBuffer.wrap(floatArrayOf(NeuralPitchDetector.FMAX_HZ)), longArrayOf()).use { fmax ->
                    session.run(mapOf("audio" to input, "fmin" to fmin, "fmax" to fmax), setOf("pitch", "confidence")).use { r ->
                        return floats(r.get("pitch").get() as OnnxTensor) to floats(r.get("confidence").get() as OnnxTensor)
                    }
                }
            }
        }
    }

    /** 出力は float のことも double のこともある（配布モデルの pitch は double）。どちらも float にそろえる。 */
    private fun floats(t: OnnxTensor): FloatArray = when (t.info.type) {
        OnnxJavaType.DOUBLE -> t.doubleBuffer.let { b -> FloatArray(b.remaining()) { b.get().toFloat() } }
        OnnxJavaType.FLOAT -> t.floatBuffer.let { b -> FloatArray(b.remaining()).also { b.get(it) } }
        else -> error("SwiftF0 の出力の型が想定外: ${t.info.type}")
    }

    override fun close() = session.close()
}
