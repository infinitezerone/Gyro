# Playback recovery: who owns what

One page, because this is the part that keeps drifting.

## The rule

**The engine reports facts. The session layer decides policy.**

A fact is "no frame was presented for 6 s while `hwdec=mediacodec`". A policy is "that is worth one
retry with `mediacodec-copy`". Facts belong where the evidence is; policy belongs where the user and
the product live. Every time these two got mixed, the same rule appeared in two layers and drifted
apart.

## Ownership

| Layer | Owns | Does not own |
|---|---|---|
| Native (Rust) | Reporting broken sub-pipelines (`aimagereader` handoff, VO re-arm gate), self-repairing mpv state | Deciding to reload the file |
| Engine (Kotlin) | **Resolving the decoder from device facts** (`DecoderResolver`: codec table, remembered wedge, configured default), watching a load for progress, emitting `PlaybackFact` on a single channel | Retrying, degrading after a failure, deciding when to give up |
| Session (domain) | `PlaybackRecoveryPolicy`: the decoder ladder, the retry budget, the user-facing reason | Sniffing logs, reading mpv properties, knowing what a decoder is doing |
| UI | Rendering the reason, offering Retry | Inferring causes from messages |

Two consequences worth keeping in mind:

- **Decoder resolution is not policy.** "No hardware decoder claims this codec at this size" is a
  machine fact, so it belongs next to the EGL probe and the remembered wedge — one resolver, one
  answer, used both for the engine-wide `hwdec` option and for the per-file `loadfile` option.
- **What happens after a failure is policy.** The engine never reloads, never picks a cheaper
  decoder, and never decides to give up.
- **The engine is a process-lifetime singleton.** `libmpv` is initialized once per process; normal switches and exits use `stop` + `detachSurface` + `epoch++`, and `EGL_CONTEXT_LOST` rebuilds only the EGL/render context without touching `mpv_handle`. `release()` / `native_destroy` exists only for test teardown and process exit, not runtime engine recreation.

## Facts the engine emits

All of it travels on one channel — `PlayerEngine.facts: Flow<PlaybackFact>` — so a policy never has
to reconstruct an input from a mix of snapshot fields and callbacks:

- `PlaybackFact.NoProgress` — `cause` is `NO_DATA` (nothing arrived while core still answers), `CORE_UNRESPONSIVE` (nothing arrived and liveness probe timed out), `NO_PICTURE` (file
  opened, no frame presented), or `DECODER_INTEROP`. Carries `decoderInUse`, resolved through
  `PlaybackSnapshot.effectiveDecoderLabel()` so an unreported decoder falls back to what this load
  actually asked for instead of "software".
- `PlaybackFact.DecoderFailed` — mpv ended the file with `reason=error`.
- `PlaybackFact.SourceUnavailable` — the source could not be opened at all (missing / refused).
- `PlaybackFact.PipelineBroken` — a sub-pipeline reported itself broken while the session is alive
  (`HWDEC_INTEROP`, `VIDEO_OUTPUT_DROPPED`). Not an error: nothing failed to load.
- `PlaybackFact.Unattributed` — the engine could not classify it.

The snapshot still carries a `PlaybackError` for the UI and media3; both are produced from the same
classification at the same moment, so they cannot disagree. No layer above the engine decides from
`PlaybackSnapshot.error`.

Every load also logs one line — `decoder: value=… reason=… mime=… size=…` — because `hwdec-current`
stays empty until a decoder runs, and "which decoder did we ask for" is otherwise unknowable.

## The policy table

`PlaybackRecoveryPolicy` holds the only copy of the ladder (`HwdecMode.nextCheaper`:
direct → copy-back → software). It is stateless: facts in, action out. The only thing that
accumulates — the budget — is a separate object (`RecoveryBudget`) whose lifetime is the source, so
it cannot leak from one file to the next.

| Trigger | Decoder in use | Action |
|---|---|---|
| `NoProgress(CORE_UNRESPONSIVE)` | any | Fail `PlayerUnresponsive` — a dead core cannot be reloaded in-process |
| `NoProgress(NO_DATA)` | any | Fail `DemuxError` (core answered probe; stop stalled load without killing process) |
| `NoProgress(NO_PICTURE)` / `PipelineBroken` | hardware | Reload one rung cheaper |
| `NoProgress(NO_PICTURE)` / `PipelineBroken` | software | Fail `DemuxError` — nothing left to try |
| `DecoderFailed` | hardware | Reload with software (one attempt per source) |
| `DecoderFailed` | software or unreported | Fail `DemuxError` |
| `SourceUnavailable` | — | `Ignore`; the session layer reports it with its own URI |
| any | budget spent | Fail `CodecCrash` |

Budgets are per source and reset when the source changes: two ladder steps, one decoder-error retry.
There is no "the user pinned a decoder" case: the GUI settings layer is applied last and always wins
over an `hwdec` written in mpv.conf, so such a state cannot exist to be respected.

## Deadlines

`MediaLoadCoordinator.watchLoadProgress` samples every 500 ms and does not touch mpv — that is why it
still works when the event pump is wedged.

| Situation | Local | Network / LAN |
|---|---|---|
| No signal at all | 10 s | 40 s (must stay above mpv's own abort at 24–31 s) |
| Loaded but no picture | 6 s | 15 s |
| Paused by the user | stops watching after 60 s | same |

`isFileLoaded` is deliberately not treated as progress. It is a state; treating it as a sign of life
is what once let a loaded-but-blind file re-arm the window forever.

## When adding a new failure mode

1. Can the engine observe it? → emit a fact (error or signal) with enough context, and stop there.
2. Does it need a retry? → add a row to the policy table, not a reload call in the engine.
3. Does the user need to see it? → add a `PlaybackFailureReason` and one string per locale.

If a change needs an `if` in two layers, the split is wrong.

## Appendix: attributing a wedged core

A stack from a device only names offsets (`libmpv.so+0x38457c`) because the shipped library is
stripped. The `mpv-libs-symbols-<abi>.tar.gz` release asset and the `SHA256SUMS-<abi>.txt` next to
it are what make it readable:

```bash
# 1. Prove the symbols belong to the shipped build: same bytes after stripping.
cp libmpv.so /tmp/libmpv_unstripped.so
llvm-strip --strip-unneeded -o /tmp/libmpv_stripped.so /tmp/libmpv_unstripped.so
sha256sum /tmp/libmpv_stripped.so           # must equal SHA256SUMS-<abi>.txt

# 2. Translate every frame the dump reported for that module.
grep -o "pc [0-9a-f]*" stack.txt | awk '{print $2}' | sort -u |
  xargs llvm-addr2line -e /tmp/libmpv_unstripped.so -f -C
```

This is how `mpv_get_property → mp_dispatch_lock` and
`core_thread → run_playloop → write_video → send_packet → avcodec_send_packet` were identified; the
same offsets read as three anonymous addresses before that.
