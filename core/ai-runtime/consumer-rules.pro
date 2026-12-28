# JNI boundary: libgyro_llama.so resolves Java_dev_gyro_engine_GyroLlamaNative_* by name.
-keep class dev.gyro.engine.GyroLlamaNative { *; }

# JNI boundary: sherpa-onnx-static-link-onnxruntime ships an empty proguard.txt, while
# libsherpa-onnx-jni.so resolves config fields (e.g. VadModelConfig) by name via GetFieldID.
-keep class com.k2fsa.sherpa.onnx.** { *; }

# ServiceLoader providers discovered dynamically by :core:engine at runtime.
-keep class dev.gyro.engine.SherpaOnnxSpeechRuntime { public <init>(); }
-keep class dev.gyro.engine.LlamaHyMt3Runtime { public <init>(); }
