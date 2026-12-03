# HU Microphone WAV Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans. Steps use checkbox syntax.

**Goal:** Debug-only speech-scoped HU-Main100 receive/decrypt/ELD-to-private-WAV experiment, no injection.

**Architecture:** One generation-bound probe owner with bounded receiver/crypto/decoder/WAV components. Native controls remain under the existing session drainer. If no supported selective teardown exists, use the user-approved global teardown/retention reconnect exactly once.

**Tech Stack:** Kotlin/JVM17, Android MediaCodec, native CarDeck JNI, JUnit/Robolectric, Gradle8.10.2.

**Spec:** `docs/superpowers/specs/2026-12-03-hu-microphone-wav-design.md`

## Global Constraints

- `debug.cardeck.voice_mic_probe` exactly `1` plus Debug; default and Release off.
- No product installation, props, UI, firewall/VPN/boot or audio-routing changes.
- Only main coordinator may use 8T for separately authorized synthetic native harness.
- No injector/AudioRecord/Claude changes; no Media102 repurposing/key reuse.
- No native offset calls, handle casts, binaries patched, or upstream requests.
- Limits:60s/probe,3MiB PCM/file,30MiB existing probe files; no deleting/overwriting.
- Existing Research WIP is not product code and must not be staged or removed.
- Mac JAVA_HOME=/opt/homebrew/opt/openjdk@17, ANDROID_HOME=/Users/afuchs/Library/Android/sdk.

## Review Focus

- Stale speech completion after reconnect must never close the new session.
- Voice with no playing music must still start and stop the experiment correctly.
- SETUP100 response must not reconfigure Media102 or reuse its key/ID.
- Stop racing receiver/decode must not free a live codec or leave WAV unfinalized.
- Reconnect while Voice remains visible must not open another probe/reconnect loop.

## Task 1: Deliver the complete generation-owned HU-WAV debug path

One task because native event correlation, speech lifecycle and reconnect
ownership form a single acceptance boundary; partial activation is unsafe.

**Files:**
- Create focused `audio/voicemic/` classes and corresponding tests.
- Modify `airplay/AirPlayLink.kt` only for isolated Main100 transaction,
  input-secret access and generation-checked experiment reconnect.
- Modify `SessionController.kt` and assistant-flow lifecycle owner only for
  explicit actual Voice start/end hooks independent of media-pause ownership.
- Add `docs/HU-MIC-WAV-EXPERIMENT.md` with limits, logs, fallback and stand test.

**Interfaces:**
- Receiver consumes authenticated complete AUs, owns only its UDP/key/codec/WAV.
- AirPlay transport consumes local port/connection ID/format, produces only
  matching Main100 response/error without replacing media state.
- Speech hook consumes actual own Voice lifecycle/generation, produces one
  scoped start and end; stale/foreign/task-uncertain callbacks do not start.
- Reconnect callback consumes captured session generation and reason, returns
  whether its current session was actually closed; idempotent per probe.
- Exact API signatures may follow existing surrounding patterns, documented in
  the task report so independent review can trace all integration contracts.

- [x] Read spec, domain docs, current flow; report any unsupported transport
      assumption before implementing activation.
- [x] Write failing tests for default/release/prewarm gates, speech without
      music, matching session/speech generations and exactly-once fallback.
- [x] Run targeted tests; preserve RED evidence in scratch, not product logs.
- [x] Implement smallest lifecycle/transport configuration satisfying tests.
- [x] Write failing tests with synthetic KDF/AEAD packets for wrong tag,
      nonce replay, malformed envelope, reordered/lost packet handling and
      explicit AU/SPF contract; implement bounded pipeline, verify GREEN.
- [x] Write failing tests using real temporary WAV files for header, even
      PCM alignment, limits, file collisions/budget and failure finalization;
      implement private WAV sink, verify GREEN.
- [x] Write failing integration-boundary tests for late Main100 replies,
      request attempts followed by timeout, stale-close versus new session,
      no Media102 replacement and no reconnect loop; implement hooks/runtime.
- [x] Add Android decoder adapter, resource-safe worker lifecycle and logs;
      JVM tests cover adapter boundaries, not fake successful MediaCodec decode.
- [x] Run complete quick suite and Spotless/Lint/Assemble/Remote Kotlin.
- [x] Self-review exact spec/plan coverage, write evidence report, no commit
      or push yet; coordinator performs independent review/final checks.

## Task 2: Review, native evidence, checks, commit and handoff

Coordinator owns device harness and documentation outside product worktree.

- [x] Finish timeboxed native/sealed-control investigation. Execute only
      reviewed synthetic harness on free8T; retain actual OUT/bplist evidence.
- [x] Remove exact own device artifacts/processes, compare new baseline and
      prove idle; release exclusive slot.
- [x] Independent task review of full implementation diff; fix blockers with
      covering RED/GREEN tests, re-review.
- [x] Independent whole-branch review plus final verification of all checks;
      attempt full replays and record unsupported HostNative separately.
- [x] Stage only product/tests/design/runbook, verify noreply identity, commit
      with repository hook and push new experiment branch to fork (authorized).
- [x] Notify Theme with commit/hash, no-install status, dependencies, expected
      global reconnect and staged stationary test; update root docs/todo.

Delivery: `dc5e15d` on `origin/exp-voice-mic-wav`, based on `4614dec`.
632 JVM tests, Spotless/Lint/Standard-Debug/Remote-Kotlin verified; task and
whole-branch reviews passed after regression fix I1 and safe diagnostics M1.
Theme notified; **not installed**. Native host replays and BMW speech/codec/
Main100+102/reconnect acceptance remain open. Research WIP was not staged.
