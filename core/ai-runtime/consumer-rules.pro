# JNI boundary: libgyro_llama.so resolves Java_dev_gyro_engine_GyroLlamaNative_* by name.
-keep class dev.gyro.engine.GyroLlamaNative { *; }

# ServiceLoader providers discovered dynamically by :core:engine at runtime.
-keep class dev.gyro.engine.SherpaOnnxSpeechRuntime { public <init>(); }
-keep class dev.gyro.engine.LlamaHyMt3Runtime { public <init>(); }
