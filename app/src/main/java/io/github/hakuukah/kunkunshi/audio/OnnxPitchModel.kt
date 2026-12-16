package io.github.hakuukah.kunkunshi.audio

import android.content.Context
import io.github.hakuukah.kunkunshi.core.OnnxSwiftF0

/** アプリに同梱した SwiftF0 の音高モデル（135KB）を読み込む。ネットには接続しない。 */
object OnnxPitchModel {
    const val MODEL_ASSET = "models/swift-f0.onnx"

    fun load(context: Context): OnnxSwiftF0 =
        OnnxSwiftF0(context.assets.open(MODEL_ASSET).use { it.readBytes() }, Runtime.getRuntime().availableProcessors().coerceIn(1, 4))
}
