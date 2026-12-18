# Speculative load watchdog & process self-kill retired (post-mortem)

> **Status: Superseded.** Gyro no longer runs a load-progress stall watchdog, liveness probe, or process-crashing wedge guard. This note records both the original hardware failure mode and why speculative watchdog detection was removed.

## Original failure mode

A buggy vendor `MediaCodec` can block on mpv's core thread inside `avcodec_send_packet -> MediaCodec::dequeueOutputBuffer`, holding `mp_dispatch_lock` so synchronous `mpv_get_property` / `mpv_command` calls wait for it.

## Why the speculative watchdog & self-kill were retired

1. **Slow HTTP/demux IO looks identical to a wedged codec.** During slow progressive HTTP downloads or high-latency seeks, FFmpeg/mpv legitimately holds the core demux/read loop while waiting on `network-timeout`. A Kotlin-side `getProperty("idle-active")` liveness probe times out against `mp_dispatch_lock` just like a real codec wedge, misclassifying normal slow streams as unrecoverable core hangs.
2. **Crashing the app and poisoning `hwdec` amplifies false positives.** Killing the process from the background observer and persisting a device-fingerprint lockout silently disables hardware decoding across the whole app until the user discovers a hidden reset button (or until an OS update).
3. **Prevention and native handling cover the practical paths safely:**
   - `VideoDecodeCapability` (`DecoderResolver.forLoad`) routes un-claimed containers/resolutions (including software-only emulators) to software decoding *before* `loadfile` enters MediaCodec.
   - `hwdec-software-fallback=5` delegates frame-level decoder fallback cleanly inside mpv without killing the process.
   - `network-timeout` and `end-file` errors surface real IO/format failures via `PlaybackRecoveryPolicy` (`RetryAfterDelay` for mid-stream network drops, `DemuxError` with explicit user Retry otherwise).
   - Native symbol archives (`mpv-libs-symbols-<abi>.tar.gz`, see `player_recovery_architecture.md`) remain in CI for diagnosing genuine native dumps.
