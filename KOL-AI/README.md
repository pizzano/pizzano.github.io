# KØL AI v0.2.4 Hybrid (test)
Package: no.kolgrill.ai.hybrid. Use only your own test SIM; disable takeover in older APKs first.

## Single source of truth
- Firebase https://kol-grill-pizza-default-rtdb.firebaseio.com/settings.json owns mutable AI configuration. The web panel edits it. The APK reads it, validates schema 1, and snapshots it per call. The legacy GitHub config.json is only a one-time seed for an empty database, never a runtime fallback.
- The existing BETA public menu is read only from https://kol-grill-pizza-1-default-rtdb.firebaseio.com/menu.json. No writes to BETA/DEMO.
- GitHub holds code and optional WebView presentation. GitHub view updates are independent of Firebase settings and do not grant native privileges. Bundled presentation remains usable on download failure.
- Android owns SIM selection, default dialer, Shizuku, takeover, local audio mute, and the API key in process memory. These must remain local on an open test database. Synchronize Firebase successfully before enabling new test calls. Active calls retain their settings snapshot.
- Web panel: https://pizzano.github.io/KOL-AI/index.html. Its published settings do not prove device sync; use the native status to confirm. Sync is explicit/on screen open, not a live command channel.
- Local test history contains up to 50 unverified model-generated summaries. Explicitly reviewed synthetic test summaries can be exported to Firebase /testOrders; retry uses the same key. Clearing local history does not delete Firebase records. No real customer data, transcripts, audio, credentials, SMS, or production orders in the open database.
- Remote commands (mute, takeover, SIM, reconnect) require authenticated device/control channel, allowlisted commands, local opt-in, expiry, acknowledgment, and native permission checks. Not implemented. Never accept executable code or arbitrary native commands from Firebase.

## Build and test
Workflow: KOL AI v0.2 Hybrid APK. Artifact: KOL-AI-Hybrid-v0.2. Debug signing may require reinstall on a different CI signing key. Native changes require APK rebuild; Firebase settings and compatible GitHub view changes do not. Check model, version, menu and successful Firebase sync before a supervised call. Validate real device audio separately. Source and GPL license included.
