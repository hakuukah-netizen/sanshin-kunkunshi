# 使っている外部のソフトウェアとモデル

| もの | 使い道 | ライセンス | 出典 |
|---|---|---|---|
| Spleeter 2stems 歌用モデル（`app/src/main/assets/models/spleeter-2stems-vocals-fp16.onnx`） | メロディーモードで歌を取り出す | MIT（Copyright (c) 2019-present Deezer） | https://github.com/deezer/spleeter |
| 上のモデルの ONNX 変換（fp16） | 同上 | Apache License 2.0（sherpa-onnx） | https://github.com/k2-fsa/sherpa-onnx/releases/tag/source-separation-models |
| SwiftF0 音高モデル（`app/src/main/assets/models/swift-f0.onnx`、135KB） | 音の高さを取る | MIT（Copyright (c) 2025-2026 Lars Nieradzik） | https://github.com/lars76/swift-f0 |
| ONNX Runtime for Android | モデルの計算 | MIT（Copyright (c) Microsoft Corporation） | https://github.com/microsoft/onnxruntime |
| Everything Claude Code（`.claude/`） | 開発の補助（アプリには入らない） | MIT | https://github.com/affaan-m/ECC |

Spleeter モデルファイルの SHA-256: `24cef84aedcd1fe87c0b743ef3370ad34dc1fabf6c9014d6128a75a538c7b668`
（`sherpa-onnx-spleeter-2stems-fp16.tar.bz2` の `vocals.fp16.onnx` をそのまま使用）

SwiftF0 モデルファイルの SHA-256: `6385e8c2ebc3872e82c9ff5946228de44cd3be77a750ea53698b7dbfe94b0a22`
（PyPI の `swift-f0` 0.3.0 に含まれる `swift_f0/model.onnx` をそのまま使用）
