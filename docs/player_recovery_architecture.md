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
| Engine (Kotlin) | Watching a load for progress; emitting `PlaybackError.NoProgress(trigger, …)` and `DegradationSignal` | Choosing a decoder, retrying, deciding when to give up |
| Session (domain) | `PlaybackRecoveryPolicy`: the decoder ladder, the retry budget, the user-facing reason | Sniffing logs, reading mpv properties, knowing what a decoder is doing |
| UI | Rendering the reason, offering Retry | Inferring causes from messages |

## Facts the engine emits

- `PlaybackError.NoProgress` — `trigger` is `NO_DATA` (nothing arrived at all), `NO_PICTURE` (file
  opened, no frame ever presented), or `DECODER_INTEROP` (frame handoff reported broken). It also
  carries `hwdecInUse` and `hwdecPinnedByUser`, so policy can decide without guessing.
- `DegradationSignal.HwdecInteropFailed` — same information, but nothing failed *yet*: the session is
  alive and a sub-pipeline is broken. It exists so a recoverable observation does not have to be
  dressed up as an error, which would flash the error card for a session that is about to reload.

## The policy table

`PlaybackRecoveryPolicy` holds the only copy of the ladder (`HwdecMode.nextCheaper`:
direct → copy-back → software) and the only retry budget.

| Trigger | Decoder in use | Action |
|---|---|---|
| `NO_DATA` | any | Fail `PlayerUnresponsive` — a dead core cannot be reloaded in-process |
| `NO_PICTURE` / `DECODER_INTEROP` | hardware | Reload one rung cheaper |
| `NO_PICTURE` / `DECODER_INTEROP` | software | Fail `DemuxError` — nothing left to try |
| `NO_PICTURE` / `DECODER_INTEROP` | pinned by user | Fail `CodecCrash` — do not override an explicit choice |
| mpv decoder error | hardware | Reload with software (one attempt per source) |
| mpv decoder error | software or unreported | Fail `DemuxError` |
| any | budget spent | Fail `CodecCrash` |

Budgets are per source and reset when the source changes: two ladder steps, one decoder-error retry.

## Deadlines

`MediaLoadCoordinator.watchLoadProgress` samples every 500 ms and does not touch mpv — that is why it
still works when the event pump is wedged.

| Situation | Local | Network / LAN |
|---|---|---|
| No signal at all | 10 s | 30 s (must stay above mpv's `network-timeout`) |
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
