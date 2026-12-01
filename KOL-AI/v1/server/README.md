# KØL AI Web Engine (test)
The Android app is a fixed telephone bridge. Keep cellular audio, SIM/Android permissions, encrypted archive, signed Firebase settings, local order ledger and Epson/SMS integration native. Move provider selection, provider credentials, audio protocol adapters and future AI model updates to a trusted server. The browser is a management panel only; it need not remain open.

## One-time phone setup
1. Shizuku
2. Firebase
3. Telephone permission
4. OpenAI (direct mode only; server key in web mode)
5. Web AI engine: enter the trusted TLS address `wss://YOUR-HOST/v1/phone` and separate server access token. Disable automatic answering before changing this connection. The address/token are encrypted with Android Keystore. The existing OpenAI key is never sent to the relay. Do not put either credential into Firebase, GitHub Pages or web panel settings.

## Server deployment
Run this directory as a persistent Node 22+ service or container with TLS termination and WebSocket support. GitHub Pages is static and cannot host this service. Configure these private environment variables on your hosting service:
- OPENAI_API_KEY (project API key)
- KOL_PHONE_TOKEN (generate a random secret, e.g. `openssl rand -hex 32`; put the same token in the phone's step 5)
- KOL_REALTIME_MODELS (comma-separated allowlisted IDs, defaults to the four existing models)
- KOL_MAX_CALLS (default 1)
- KOL_MAX_CALL_SECONDS (default 600)
- PORT (default 8080)

```sh
npm install
npm test
npm start
```

Expose only HTTPS/WSS via the reverse proxy; route `/v1/phone` WebSocket upgrades and `/health` to the service. Do not log Authorization headers, WebSocket payloads, or transcripts. Choose hosting/data retention and customer disclosure suitable for processing Norwegian customer calls. Health only confirms service startup, not provider access.

## Model changes without an APK rebuild
Add an approved model ID to the server registry (or implement a new provider adapter here), deploy server code/config, then select it in the signed control panel settings. The phone sends the model ID and signed business settings in the established Realtime-compatible protocol. Server checks the ID against its own allowlist, authenticates the device, and uses fixed provider URLs. No arbitrary upstream URLs or credentials are accepted from the panel. Existing direct mode remains an explicit local fallback; unsupported models fail closed. No automatic fallback after a call has started, avoiding duplicate order actions.

GPT Live 1.1 is experimental and OFF by default. To test only, set KOL_ENABLE_EXPERIMENTAL_LIVE=1 and KOL_LIVE_BACKEND_MODEL to an available Responses model. Live protocol translation is in live-adapter.mjs. Its estimated audio/transcript boundaries, initial greeting, silence, interruptions, order confirmation, tool results, end-call and usage must be verified with a real test SIM before customer use. Live duration billing is not yet represented by the legacy token estimates; unknown costs remain unpriced.

## Test release
Do not deploy to the current panel or set the current Firebase model until the test APK and relay are validated. Android permissions, Shizuku after restart, and installation cannot be managed solely from a static web page. New native phone or printer capabilities may still need an APK update; normal model additions and protocol changes belong on the server. Existing signed config revisions, local credential storage, and production dispatch test lock remain intact.
