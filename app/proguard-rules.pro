# --- JNI boundary: libgyro_engine.so (Rust) resolves these names at runtime ---
# RegisterNatives binds the external methods, and the event/property callbacks
# (onEvent / onEndFile / onProperty*) are resolved by name through GetStaticMethodID
# inside the Rust event pump - neither survives R8 renaming. Keep the whole class.
-keep class dev.gyro.engine.GyroNative { *; }

# kotlinx.serialization 1.11.0 ships conditional consumer R8 rules (-if) that retain only
# active @Serializable companions and serializers, so package-wide rules are intentionally omitted.
