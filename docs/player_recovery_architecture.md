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
| Engine (Kotlin) | **Resolving the decoder from device facts** (`DecoderResolver`: codec table + configured default), emitting `PlaybackFact` on a single channel | Retrying, degrading after a failure, guessing stalls from timers, killing the process |
| Session (domain) | `PlaybackRecoveryPolicy`: network reconnect policy, retry budget, user-facing failure reason | Sniffing logs, reading mpv properties, knowing what a decoder is doing |
| UI | Rendering the reason, offering Retry / explicit Software Retry | Inferring causes from messages |

Two consequences worth keeping in mind:

- **Decoder resolution is not policy.** "No hardware decoder claims this codec at this size" is a
  machine fact, so it belongs in `DecoderResolver` — one resolver, one answer, used both for the
  engine-wide `hwdec` option and for the per-file `loadfile` option (`NO_HARDWARE_CLAIM`).
- **Frame-level decode fallback & IO timeouts belong inside mpv.** mpv already implements
  `hwdec-software-fallback=5` and `network-timeout`. An outer Kotlin progress-poll loop +
  `probeCoreResponsive()` + `WedgedCoreGuard` process self-kill was removed because blocking HTTP
  demux/reads legitimately hold `mp_dispatch_lock` past fixed timeouts and falsely triggered
  irreversible hardware-decode poisoning and process crashes.
- **What happens after a failure is policy.** The engine never reloads, never picks a cheaper
  decoder, and never decides to give up.
- **The engine is a process-lifetime singleton.** `libmpv` is initialized once per process; normal switches and exits use `stop` + `detachSurface` + `epoch++`, and `EGL_CONTEXT_LOST` rebuilds only the EGL/render context without touching `mpv_handle`. `release()` / `native_destroy` exists only for test teardown and process exit, not runtime engine recreation.

## Facts the engine emits

All of it travels on one channel — `PlayerEngine.facts: Flow<PlaybackFact>` — so a policy never has
to reconstruct an input from a mix of snapshot fields and callbacks:

- `PlaybackFact.EndFileError` — mpv ended the file with `reason=error`, carrying `afterFileLoaded`
  and `mpvErrorCode`.
- `PlaybackFact.SourceUnavailable` — the source could not be opened at all (missing / refused).
- `PlaybackFact.Unattributed` — the engine could not classify it.

The snapshot still carries a `PlaybackError` for the UI and media3; both are produced from the same
classification at the same moment, so they cannot disagree. No layer above the engine decides from
`PlaybackSnapshot.error`.

Every load also logs one line — `decoder: value=… reason=… mime=… size=…` — because `hwdec-current`
stays empty until a decoder runs, and "which decoder did we ask for" is otherwise unknowable.

## The policy table

`PlaybackRecoveryPolicy` is stateless: facts in, action out. The only thing that accumulates — the
budget — is a separate object (`RecoveryBudget`) whose lifetime is the source, so it cannot leak
from one file to the next.

| Trigger | Context | Action |
|---|---|---|
| `EndFileError` | Network, `afterFileLoaded = true`, retryable error code, budget remaining | `RetryAfterDelay` (reconnect at last known position without changing `hwdec`) |
| `EndFileError` | Local, pre-open failure, unretryable format (`-12`/`-17`), or budget spent | Fail `DemuxError` |
| `SourceUnavailable` | — | `Ignore`; the session layer reports it with its own URI (`FileNotFound` / `PermissionDenied`) |
| `Unattributed` | — | Fail `Unknown` |

Budgets are per source and reset when the source changes (network retries only).
There is no "the user pinned a decoder" case: the GUI settings layer is applied last and always wins
over an `hwdec` written in mpv.conf, so such a state cannot exist to be respected.

## When adding a new failure mode

1. Can the engine observe it? → emit a `PlaybackFact` from a deterministic native signal (not a
   speculative timer), and stop there.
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
