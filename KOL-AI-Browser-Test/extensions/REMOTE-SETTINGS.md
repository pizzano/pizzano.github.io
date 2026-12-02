# Remote settings v2

Edit `settings-v2.js` on `kol-ai-browser-ux-v097`. APK v1.0.0 validates the JSON data and uses the latest valid copy on the next call. Existing v0.9.x builds retain `settings.js`. No downloaded code is executed. `openingPrompt`, greeting delay, auto-end, exact assistant closing phrases, quiet/stable intervals, microphone lead, output buffer and pump interval can be tuned within validated limits. Do not use a bare goodbye as a hangup command. If a live assistant transcript is unavailable, auto-end deliberately does not guess. Device testing required.
