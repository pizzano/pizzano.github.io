# KØL AI — local order preparation (prototype, not integrated)
No Firebase, cloud order storage, or upload of call transcripts. The active APK and existing voice bridge are unchanged by this folder.

## Architecture
- Existing 24 kHz mono PCM streams: assistant output and caller input kept separate. Tee copies to a bounded background queue; never block the media thread. Convert to 16 kHz for STT. If the queue overflows, mark the transcript incomplete, disable automatic order confirmation; audio continues.
- Benchmark whisper.cpp multilingual tiny, then base, on the restaurant device with Norwegian (not .en). Install verified model locally. No network speech recognition fallback. Measure real-time factor, latency, false recognition, CPU/thermal and audio underruns.
- VAD on both channels, monotonic timestamps; assistant-only final farewell with confidence gate; 2 seconds quiet on BOTH channels after recognition. Caller speech cancels pending hangup. Never trigger on mere silence. If STT is unavailable, manual hangup remains.
- Local order drafts: item, size, quantity, add/remove, sauce, pickup time, confirmed flag, confidence/incomplete flag. Preserve uncertainty; no invented price or time. Validate against a local menu snapshot. Keep confirmation tied to draft revision.
- Device-private encrypted storage using Android Keystore; minimal fields; no raw audio saved by default. Staff review, explicit retention/delete controls; no transcript or identifiers in GitHub config/logs. Explain AI processing and purpose to callers before forwarding audio.
- Local receipt adapter: existing Epson printer compatibility to be verified; preview and staff approval before print; durable idempotency key; no automatic retry on ambiguous printer acknowledgement.
- SMS adapter: Android SEND_SMS runtime permission, explicit local approval/opt-in and verified recipient (caller ID may be withheld or incorrect); send confirmed order summary only; no duplicate send; report carrier failure. No Firebase.
- Remote control: versioned validated config data / allowlisted operations, cache last-known-good; no arbitrary remote script inside authenticated ChatGPT WebView. Existing settings-v3 remains supported.
- Capture final chat/telephone end separately; use native call termination only for active session. Always keep manual stop and new-call reset.

## Prepared here
local-policy.js is an isolated, pure state-machine prototype, NOT loaded by the APK. Its inputs are simulated final transcripts / speech events / structured drafts; it does not perform STT, parse real orders, print, send SMS, save orders or end phone calls. Host integration and device tests are required.

## Tests before enabling
1. Two-second silence after assistant farewell; no early termination.
2. Customer speaks during pause: cancel.
3. Customer says farewell or assistant quotes it mid-order: no false hangup (additional quote/context testing required).
4. Confirmed vs unconfirmed revisions; missing words/prices and special instructions; no guessed menu item.
5. Offline model unavailable, noisy call, duplicate print/send, invalid recipient, connection failure.
6. Current ringback/disclosure and audio bridge unchanged; compare under load with STT on/off.
7. Local deletion and no network transmission of transcripts/orders except an approved SMS to the customer.
