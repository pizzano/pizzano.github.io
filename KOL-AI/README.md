# KØL AI 0.3 — Telefon sipariş asistanı
Panel: https://pizzano.github.io/KOL-AI/index.html
Package: no.kolgrill.ai.hybrid.

## Data ownership
Firebase /settings.json is the only runtime source for model, voice, prompt, timing and greeting. The panel's one-time migration imports the old GitHub configuration only into an empty database. Existing BETA public /menu.json is read-only. GitHub hosts code; APK owns Android permissions, Shizuku, SIM selection, local audio, and the API key. Active sessions snapshot validated settings. Use the embedded management WebView or the same browser URL.

## Archive
Enable encrypted archive on the phone and save its pairing code securely. Each engine-handled call stores caller number (if provided), timestamps, duration inputs, model, configuration version, model-generated transcripts, order summary and usage. AES-256-GCM with random 96-bit IV and record-bound AAD encrypts data before upload. Firebase path /archives/{deviceId}/calls/{callId} contains ciphertext only. The local queue is encrypted and retried while enabled. Order requests are queued at customer confirmation and the same ID updated at call end. No audio recordings. Transcription can be incomplete, especially when a call is interrupted. Old local records are not migrated. Pairing code is stored in private app preferences and panel memory; do not send it to GitHub, Firebase, chat, or others. Reinstalling without backing up the code can make records inaccessible. Open database still permits deletion, denial of service and modification of unsigned settings; encryption does not replace Firebase Authentication, security rules, retention policy and caller privacy notices for production.

## Remote management
Opt in locally while APK is open. The panel signs allowlisted commands with HMAC-SHA256. The APK checks signature, timestamp, activation time and replay ID. Commands: status, mute_on/off, takeover_on/off, sync, reconnect. Acknowledgments are signed and report requested state; queued is not proof of hardware success. Mute applies to subsequent calls; local hardware support varies. Turning takeover off may restore the previous dialer; turning it back on remotely requires the app to still hold dialer role. No arbitrary code, shell commands, permission changes or SIM selection through Firebase. Remote polling only while the UI session remains active; background or screen-lock behavior not verified.

## Order workflow
Customer speaks Norwegian; management UI primarily Turkish. Customer-confirmed summaries are order requests awaiting staff review, not kitchen-accepted orders. The new prompt preset in the panel replaces the legacy test prompt; save it to Firebase, then synchronize APK. Actual item/price validation, kitchen integration, SMS, Epson printing, full production authentication and device testing remain necessary. Inform callers about AI and transcription; review lawful processing, retention and access before actual customer use.

## Build
Workflow KOL AI v0.2 Hybrid APK (legacy workflow name); artifact KOL-AI-Hybrid-v0.2 (legacy artifact name). VersionName 0.3.0-review. Debug signing may require reinstall; preserve pairing code. Native changes require a rebuild, Firebase variables and panel code do not. BETA/DEMO and v0.1 untouched.
