# A wedged playback core is terminal

Decision: **we do not try to recover from it — we end the process.** No engine rebuild, no retry
ladder. This note records why, so the question is not reopened every few months.

## What the failure is

A vendor decoder can block inside `MediaCodec` forever. It does so on mpv's core thread, inside the
synchronous decode call:

```
core_thread → mp_play_files → run_playloop → write_video → send_packet → avcodec_send_packet
  → MediaCodec::dequeueOutputBuffer        ← never returns
```

Every property read and write from Kotlin then parks on `mp_dispatch_lock` waiting for that thread,
including the `loadfile` queued by a retry. The engine instance is unusable and cannot be repaired:
`mpv_terminate_destroy` also waits for the decoder thread, so even teardown may hang.

## Why not recover

1. **There is no release right.** ExoPlayer can `release()` a stuck codec because it owns the codec;
   VLC can destroy its module. Here the codec lives inside FFmpeg's wrapper, called from mpv's core
   thread — we have no seam to release, time out, or cancel it. That is the whole difference from
   the players that do recover.
2. **Every recovery path costs more than it saves.** Rebuilding the engine means a new JNI entry, a
   never-verified sequence (abandon → create → re-attach surface → reload), and a leaked native
   instance (~100–200 MB) because the wedged one cannot be destroyed. Restarting the process means
   rebuilding external-playback result reporting, PIP, background audio and the playlist.
3. **It fails once per device, not once per play.** The decoder is either broken on this hardware or
   it is not. A user who hits it can reopen the app and — with the capability check below — usually
   never see it again.
4. **The cheap part is already done.** Not entering the broken path is worth far more than escaping
   it, and it costs a table lookup.

## What we do instead

| Layer | Behaviour |
|---|---|
| Prevention | `VideoDecodeCapability` starts the load on software decoding when no hardware decoder claims the format; this is what makes the emulator playable at all |
| Detection | The load watchdog samples progress every 500 ms off the event path (10 s local, 40 s network — above mpv's own abort); on timeout it runs a 2 s liveness probe and reports `CORE_UNRESPONSIVE` only if the core fails to answer (otherwise `NO_DATA`) |
| Reporting | The error card says the player stopped responding and points at the decoder setting, instead of blaming the file |
| Ending | `WedgedCoreGuard` writes the position, remembers the build fingerprint, and raises a fatal exception on a plain thread |
| Next launch | `HwdecValues.forDevice` resolves to software decoding while that fingerprint matches, so the restarted process does not walk into the same decoder |

## Why crash instead of showing an error

The engine is process-wide and has no release path, so a wedged core does not cost the user one
file — it costs every file until the process dies, with a foreground service still running. An error
card with a Retry button that provably does nothing (it queues `loadfile` behind the same blocked
call) is a worse outcome than an honest crash.

Persisting the fingerprint before dying is what keeps this from becoming a crash loop: the second
launch starts on software decoding and plays.

## Evidence

The failure was identified by symbolising a device stack against the unstripped archive published by
`build-mpv-libs.yml` (see the appendix in `player_recovery_architecture.md`). Before that, the same
frames read as three anonymous offsets and the diagnosis was guesswork.
