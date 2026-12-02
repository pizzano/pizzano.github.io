# KØL AI v0.2 — digital microphone experiment
Only selected test SIM and one explicitly armed, consenting caller. No microphone permission is granted by this embedded WebView. No Firebase or Realtime API. No automatic login, prompt submission, or extraction.

1. Enable digital microphone mode. Log in manually if the site permits embedded WebView.
2. Paste the test prompt and start Voice manually. The UI must show "Dijital mikrofon hazır".
3. Enter your own consenting test caller number and arm exactly one SIM. Enable test answering.
4. Speak from the other phone. Verify the conversation's recognition on screen; PCM packet count alone is NOT proof.
5. End test. Disable takeover. Return audio is not routed to the caller in this version, and browser audio may play locally.

If document-start script, AudioContext, login, or Voice is unsupported, the test must remain unarmed. Not a working duplex system. Local echo mode is unchanged.
