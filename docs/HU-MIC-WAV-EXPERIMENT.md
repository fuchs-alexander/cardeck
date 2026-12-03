# HU microphone → private WAV (debug experiment)

## Status and scope

Implementation only. **Not installed, no BMW microphone/decoder/reconnect acceptance.**
The separate synthetic native probe established Main100 + request `dataPort`
serialization. It did not establish BMW framing, Android decoding, Main100/Media102
coexistence or an HU audio-resource grant.

This is **not speech-only teardown**. The allowed fallback finalizes the WAV,
stops video, then uses the existing video-ended/audio-pause/retention path to
close the captured control session. Native `TEARDOWN /` carries the 42-byte
binary plist `{}` (no `streams`), not an empty HTTP body. Picture and music are
temporarily interrupted. The normal HU reconnect machinery may reconnect;
neither its timing nor successful automatic reconnect is guaranteed.
The existing retention preference is respected, not changed by the probe.

No injector, AudioRecord, audio playback, permission/app-op setter, volume/mute
setter, gain/AGC, HFP/SCO change, second control connection or new RTSP reader.
Claude still records through its existing **phone microphone**.

## Gate and lifecycle

* Debug build plus `debug.cardeck.voice_mic_probe` **exactly `1`**.
  The property is snapshotted at `AirPlayLink.runFlow` entry; changes require a
  new connection. Release does not read the property and is always disabled.
* Off/default/release: no probe socket, key, decoder, WAV, stream request or
  fallback. No setting or UI is added.
* Start only after the real assistant relay has established a fresh, uniquely
  owned Claude assist task on the current app display. It works without music.
  Prewarm, release/ButtonUp, requestUI and speechActive do not start a probe.
* Task disappearance needs two fresh ABSENT observations; UNKNOWN/CHANGED is not
  end proof. Session/network loss, a new assistant request and the hard timeout
  also stop the receiver. An unknown task can never start it.
* A session/speech lease owns one worker. After any potentially sent request it
  consumes its fallback right before requesting video stop. No reset/retry loop
  or autonomous restart after reconnect; a new own Voice lifecycle is required.

## Native transport boundary

`setupVoiceMic` serializes with the existing firmware plans. It uses
`nativeAirplaySetupPlan`, `nativeAirplayMarkPlanModes` and the existing atomic
control drainer/CSeq/nonces. The ordinary session pump remains the only reader.

The UDP socket is bound to the captured BMW `Network` **before** SETUP.
The request uses a positive, collision-checked connection ID and:

```
streamType=100
audioType=speechRecognition
audioFormat=134217728 (0x08000000)
sampleRate=24000, channels=1
spf=512, framesPerPacket=512
dataPort=<our already bound UDP receive port>
```

The response's dataPort is **not** our input port. A response must have
streamType100 and the exact connection ID. Explicit contradictory format/SPF
fields fail closed; absent optional echo fields do not prove BMW framing.
Both matching streamSetup and native recorded are required, within four seconds.
Unmatched/late Main100 events never configure Media102. The transaction remains
a tombstone until session end; later media plans cannot replace an in-flight
probe plan. A normal pre-existing Main100 plan finishes normally and makes the
probe ineligible.

**Remaining native boundary:** Kotlin routing is tested, but the closed-source
native registry and HU resources/modes with simultaneous Media102/Main100 have
not been demonstrated. No claim that `markPlanModes` proves a fresh speech
resource grant. A missing/mismatched response or absent packets is a failed
experiment, not a reason to cast handles, inject CSeq/nonces, alter Media102 or
try a series of guessed formats. An unsupported registry/resource/mode must
be reported explicitly before any subsequent activation is approved.

## Accepted packet/codec contract

Only RTP12 + ciphertext/tag16 + nonce8LE, AAD bytes4..11, ChaCha20-Poly1305
nonce `00000000 || nonce8LE`. HKDF-SHA512 uses the pairing sharedSecret,
`DataStream-Salt<decimalConnectionID>` and
`DataStream-Input-Encryption-Key`; never the output stream key.

Only the captured HU IP on the captured network/current session is accepted.
Max datagram4096 bytes; oversized/malformed/tag-invalid packets are rejected.
RTP extensions/CSRC/padding are unsupported. Sequence/PT are not authenticated
and are **not** used as identity/order proof. Authenticated nonce ordering:
eight pending packets, max displacement64, gap expiry50ms; no retransmission,
old speech replay or inserted old samples. Timestamp stride must match
512 samples per nonce, including loss and 32-bit timestamp wrap. SSRC must be0.

The only supported compressed framing is **one complete raw AAC-ELD AU per
authenticated RTP payload, 512 samples/AU**. No ADTS/LATM transport header,
RFC3640 AU-header aggregation, fragments, 480-SPF alternative or format
guessing after a codec failure. BMW adherence to this contract is untested.
The decoder is `audio/mp4a-latm`, ELD AOT39, ASC `f8 ec 20 00`.
Only explicitly confirmed PCM16/24kHz/mono is written; a missing PCM encoding
confirmation also stops the experiment. JVM tests validate configuration and
boundaries, **not successful MediaCodec decoding**.

## Files, limits, cleanup

Private `files/voice-mic-probe/s<session>_v<speech>_<uuid>.wav`, CREATE_NEW.
Never overwrite/delete prior evidence. Mono PCM16LE/24000Hz with final RIFF sizes.
Limits:60s from resource readiness (including SETUP), 3MiB PCM per file,
30MiB directory budget including active-file reservations. No new file when
the whole-file reservation exceeds the remaining budget.

Stop closes/unblocks the socket. Only the worker releases its codec after
receive/decode returns, drains EOS (bounded500ms), finalizes the WAV and clears
its input key; then requests global fallback. A blocked platform codec call
cannot be safely force-released: resources can remain until that call returns.
I/O/finalization failure is logged, not called a successfully finalized WAV.
Global fallback is conservative even if native SETUP failed after entry or
timed out: it might already have been transmitted.

The host atomically checks captured assistant generation **and client identity**
before video stop. The experiment-triggered video-ended callback is guarded too, including its
eventual client close. A late old callback cannot close a new client.
The fallback waits at most10s for that callback and reports whether the captured
control session was actually closed; this is **not HU reconnect evidence**.
No `disconnect`, `cancelConnecting`, AUTO_STOP, force-stop or MEDIA_PLAY fallback.

## Reading the evidence

`HUMIC:` logs only status/correlation, port/format, counters, PCM frames/peak/RMS
(at most once/second), and a relative WAV path. No new key, secret, raw packet,
decoded PCM or speech-content log. Native request-attempt status is not a
BMW audio proof. Treat stages separately:

1. request attempted/sent through native transport;
2. setup-accepted + recorded, matching connection;
3. authenticated-packets increasing;
4. decoded-PCM-frames increasing;
5. WAV-finalized;
6. actual listening confirms intelligible speech from the **BMW microphone**.

Only stage6 is the microphone result. A nonzero RMS or SETUP200 is not enough.
Keep recordings private; do not stage WAV files, export/upload them automatically
or publish product identities/logs.

### Fixed failure diagnostics

Failure lines retain `stopped`, `finalize-failed` or `unblock-failed` and add
`phase=<OPEN|SETUP|RECEIVE_DECODE|FINALIZE|UNBLOCK> code=<fixed code> exception=<class>`.
Only the experiment's typed errors can supply these allowlisted codes:

* `UNSUPPORTED_SSRC`: authenticated SSRC is not0.
* `UNSUPPORTED_SPF_FRAMING`: authenticated AU timestamp/nonce stride violates
  the existing raw-ELD512 contract; no alternate framing is attempted.
* `UNSUPPORTED_NONCE_WINDOW`: authenticated nonce displacement exceeds64.
* `UNSUPPORTED_FRAMING`: decoder AU input violates the existing nonempty/
  bounded-payload contract.
* `ELD_DECODER_UNAVAILABLE`: no advertised decoder for the fixed ELD format.
* `PCM_FORMAT_NOT_CONFIRMED`: required rate/channel/PCM-encoding fields missing.
* `PCM_FORMAT_UNSUPPORTED`: confirmed fields do not match PCM16/24kHz/mono.
* `DECODER_INPUT_STALLED` / `EOS_INPUT_STALLED`: existing bounded input-buffer
  acquisition failed during decode / EOS.
* `EOS_TIMEOUT`: the existing EOS drain loop expired.

Unknown provider/codec/I/O errors use `code=UNKNOWN`, the fixed phase and a
class name capped at80 characters. Exception messages, causes, suppressed
errors and stack traces are not logged or parsed for classification. These
codes add diagnosis only, not a new parser, format retry or decoder-success
claim; platform calls can still block as documented above.

## Later stand test — requires separate install/device permission

No commands in this runbook have been applied to a phone by this task.

1. In a parked car, obtain a stable approved build/session. Announce the
   experiment's short picture/music interruption before setting the debug
   property; reconnect so the new connection snapshots it.
2. Start the existing own assistant Voice lifecycle without phone interaction
   or push-to-talk holding. Speak a short agreed sentence toward the BMW mic.
3. End Voice; otherwise expect the60s limit. Observe the explicit global
   interruption and whether the HU reconnects normally. Do not promise immediate
   reconnect and do not repeatedly restart the probe to hide a failure.
4. After the separately coordinated device readout, listen to the private WAV.
   Record distinct results for setup, authenticated packets, decoder output,
   intelligibility/source and reconnect. No audible source proof → no success.
5. Set the probe off under that device permission and start a new connection.
   Verify no further HUMIC resources/requests. Do not delete the WAV evidence.

Injector/echo and Claude recognition are separate acceptance work.
