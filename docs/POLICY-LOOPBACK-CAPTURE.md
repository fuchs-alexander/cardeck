# Policy loopback capture contract

## Selection and gain

The existing `audio_capture_prefer_submix` preference is unchanged. With privileged capture selected,
root Shizuku starts the existing genuine UID-2000 helper. At **44100 Hz** it now tries a dynamic
AudioPolicy mix first:

- Exactly MEDIA (1), GAME (14) and ASSISTANCE_NAVIGATION_GUIDANCE (12);
  `LOOP_BACK` (2), **without RENDER**. Same-dimension usage rules are alternatives (OR),
  with no UID/capture-preset intersection. VOICE_COMMUNICATION (2), ALARM (4), NOTIFICATION (5),
  SONIFICATION (13), ASSISTANT (16) and all other usages are not added.
- PCM16 stereo, 44100 Hz. AudioRecord uses internal source 8 and the mix's registered,
  nonempty, non-`"0"` address.
- Manual AudioRecord construction: no `createAudioRecordSink`, Java `fixedVolume`,
  `allowPrivilegedPlaybackCapture`, volume API, normalization, or AGC.
- Native policy routing supplies unity gain independently of the phone's MEDIA index/mute.
  Matching tracks are diverted rather than rendered on the phone. Client track gains and
  VolumeShaper ducking still apply; output unity gain is **not** track normalization.
  This does **not** silence calls, alarms, notifications, or other unmatched usages.

### Navigation and ducking scope

The navigation extension changes only the usage whitelist of the existing single media mix.
There is no new focus policy/listener, capture-side gain adjustment, Alternate Audio/type-101 stream,
or timing/lead change. The existing session-exit pause/focus guard is unchanged.
Apps/framework remain responsible for requesting focus and ducking/pausing their own playback.
LOS24 automatic `duckPlayers` does not cover AAudio tracks: an AAudio Spotify session must react
through its app focus callback. Do not promise Spotify will always duck by 14 dB.

Separate 8T hardware evidence:
`logs/2026-12-01_22-18-34_8t-navigation-probe/RESULT.md` in the parent project
(`synthetic/transcript.txt`, source `8t/navigation-audio-probe/`). With the same policy/recorder
and controlled track shaper, MEDIA 440 Hz gain went from about 1 to 0.199948 and back to 1;
NAV 997 Hz stayed about 1.000011 while active. This proves native track-shaper mixing survives
the phone-volume-independent output, **not** automatic focus behavior or Maps/Spotify integration.
Real Maps usage/focus behavior and the product mix in the BMW still need verification.
There is no guaranteed iPhone-equivalent announcement level or ducking of the BMW's FM/other sources.
Lip-sync work concerns YouTube/video only; this navigation change does not tune music latency.

The device evidence predates this product integration: the external standalone probe on the 8T
captured synthetic live volume/mute changes at unity gain and a local Spotify music track with
native `0x600`/`NO_MEDIA_PROJECTION`. It does not prove this product build works.
YouTube is **not** validated by that probe; test in the parked car with working Internet.

## Explicitly degraded fallbacks

The helper falls back to legacy source-8 SUBMIX only after the policy owner has completed cleanup.
48000-Hz sessions use that legacy backend directly; no resampling or negotiation changes are made.
Shell Shizuku's existing direct capture path also remains legacy.

**Legacy SUBMIX depends on phone volume/mute. It is not full-volume capture.**
The pre-existing PlaybackCapture preference/fallback remains available but excludes effective
`NO_MEDIA_PROJECTION` sources, including the observed Spotify music track. It has **no**
new phone-volume-independence guarantee. Its existing phone mute/restore behavior is unchanged.
The navigation extension does not validate or guarantee NAV capture in PlaybackCapture: its
pre-existing usage matching, projection eligibility and source capture restrictions remain in force.
Legacy-SUBMIX navigation behavior is untested; no navigation/ducking guarantee is transferred to
either fallback from the standalone policy experiment.

Backend readiness is reported to the host before PCM is published. App and helper logs use
`AUDIO BACKEND: policy-loopback`, `AUDIO DEGRADED: ...`, or `AUDIO FATAL: ...`.
An IPC failure or unknown cleanup outcome is **not** treated as ordinary backend unavailability:
audio startup aborts rather than overlapping another backend.

## Ownership and shutdown

1. The policy owner retains even a partially failed registration, publishes the recorder before
   checking its state, and pauses the producer before recorder/policy release.
2. The helper sends a release request on stderr and waits for an explicit stdin acknowledgement.
   The host synchronously executes the existing producer-pause hook via AIDL before acknowledging.
   Startup errors, helper read errors, controlled EOF and normal stop use that same ordering.
3. Backend readiness rearms the host pause guard **before** exposing PCM. This avoids overwriting
   saved resume state through duplicate pause callbacks, including immediate sender EOF.
4. Only the helper capture thread releases its recorder; stdin EOF merely cancels it. Policy cleanup
   waits for the audio-handler barrier **and confirms native mix quiescence** before permitting an
   in-process legacy fallback. A normally returning unregister is insufficient on LOS24: its
   proxy can discard a native `removeMixes` error. Residual mixes or an unavailable query keep
   the owner unclosed and abort that fallback.
5. Host process ownership is published before waiting for readiness. The Java `Process` is the
   Magisk **su client**, not proof of the daemon-created app_process helper's lifetime.
   The helper first publishes its PID, kernel `/proc/PID/stat` starttime and real/effective UID 2000.
   The root host verifies these directly before sending the private stdin `START` permit.
   The helper waits for that permit before framework initialization and checks EOF cancellation
   again before policy/legacy startup. No registration is authorized by launcher exit or a timeout.
   Closing cancels startup, closes stdin and reclaims the launcher, then independently verifies
   that the actual helper PID/starttime is gone. It also requires that helper's explicit clean-exit
   marker, emitted only after its synchronous resource/native-route cleanup completed. Helper
   death alone must not authorize replacement while a prior registration/death transaction might
   still be completing. A still-live helper, unreadable/unknown identity, absent identity handshake
   or absent clean-exit proof retains the source and blocks replacement (including retries).
   No identity handshake can therefore leave audio unavailable until the service is deliberately
   restarted; it is not silently converted to ordinary backend unavailability.
   After actual helper termination, the root service polls registered mixes
   for up to one second: asynchronous Binder-policy-death handling must have completed.
   This is deliberately conservative: unrelated dynamic mixes also prevent replacement/fallback;
   they are never unregistered by CarDeck. Missing query APIs/permissions fail closed.
6. AudioWorkerLifecycle's beforeStop/host-phase barrier and capture/pacer/sync worker joins are
   unchanged. Codec/AudioRecord release in AudioSender still waits for worker termination.
7. PCM-pump EOF and app-reader monitor aborts run through `submixPipeWorker`: a throwing fail-closed
   cleanup is logged and contained at the worker boundary, not passed to Android's process-fatal
   uncaught handler. The capture owner/blocked state is not cleared. Synchronous Binder close and
   replacement still throw on unknown cleanup; no recovery/reset path is added.

### Hard limits

The pause hook is best effort (media pause plus audio focus, bounded playback-state wait), not proof
that every producer obeyed it. A hanging live-host release acknowledgement retains the route rather
than intentionally bypassing the pause. Existing process startup/termination deadlines may escalate
to process death; parent EOF has a 1.5-second helper cleanup watchdog.

On **SIGKILL, native crash, parent death, or a watchdog halt**, AudioService cleans the dynamic policy
through Binder death. The host cannot run a producer-pause hook inside an already-dead process.
There may therefore be a **speaker window** before producers stop or routing settles. A killed or
crashed helper without completed-cleanup proof blocks audio replacement even if a momentary native
query is empty; it is not automatically recovered by assuming a timeout proves cleanup. This patch
does not claim hard-kill silence and makes no persistent global mute/max/restore changes to obtain it.
If cleanup cannot be confirmed, no fallback is started. Device verification is still required for
death handling, helper cancellation and platform hidden APIs (standalone platform: LOS24/Android17).

## Local implementation checklist

- [x] Read instructions; clean branch `feat-policy-loopback-capture` at `1d50204`.
- [x] Failing readiness, ownership, platform-configuration and quiescence tests observed.
- [x] Policy/recorder ownership and host pause acknowledgement integrated.
- [x] Existing preference, timing, display and legacy volume policy kept.
- [x] Initial full suite, Spotless, Lint and debug build recorded: 386 JVM tests.
- [x] First independent review: P1 su-client/helper lifetime and P2 native removal proof verified;
  separate failing regressions observed and addressed, including cancellation-before-registration.
- [x] Post-review full suite, Spotless, Lint and debug build recorded in review handoff:
  400 JVM tests, zero failures/errors; host-native replay still lacks its dylib.
- [x] Re-review worker-finally blocker: real-thread PCM EOF and reader-abort regressions with the
  real helper owner's missing-clean-exit failure observed RED, then GREEN after containment.
- [x] Independent final re-review approved commit/push; no remaining evidenced blockers.
- [ ] Product device verification, including YouTube in the parked car with Internet.
  Installation/device access is explicitly outside this patch delivery.

Test/build transcripts are local under
`/private/var/folders/7v/h8gr1dw17r993yc1mpgb0rxr0000gn/T/opencode/policy-*.log`.
No device commands or dependency installation were used.

## Navigation extension checklist

- [x] Clean `fix-navigation-policy-capture` at `69592c0`; 400-test baseline supplied by main session.
- [x] RED: owner whitelist, real framework criteria and actual usage matcher lacked NAV 12.
- [x] GREEN: exact 1/14/12 owner selection feeds real Android builders; usages 0..16 checked,
  including explicit call/alarm/notification/sonification/assistant exclusions.
- [x] Lifetime/cleanup, focus ownership, gain and timing/lead left unchanged.
- [x] Full offline checks: 401 JVM tests, zero failures/errors; Spotless, Lint (0 errors,
  124 warnings, 102 filtered by baseline) and debug assemble successful.
- [x] Independent re-review approved commit/push with no evidenced blockers.
