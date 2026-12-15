# ONNX Runtime はネイティブ側から Java のクラスを名前で探すので、名前を変えない
-keep class ai.onnxruntime.** { *; }
