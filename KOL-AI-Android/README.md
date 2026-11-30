# KØL AI Android – supervised test v0.1

The branch is separate from production BETA/DEMO. This overlay modifies the GPL Voice SIP Agent at a pinned revision. The workflow builds a separate debug APK (package no.kolgrill.ai.test). Upstream GPL license applies to the modified application; original source + overlay are provided.

**Experimental only.** Disable the original Voice SIP Agent takeover before testing. Start Shizuku; install the separate APK; enter an API key locally in the masked field (held only in process memory), enable takeover, authorize Shizuku, select only a test SIM and place a test call from another phone. The AI identifies itself as a test. It cannot accept real orders in this revision. Each call is capped at 3 minutes. Disable takeover immediately after testing and restore the previous dialer. No API key should be committed to GitHub or sent in chat. A production deployment must use a backend or other supported secure token issuing architecture, and call disclosure/consent and privacy safeguards.

Next stages: menu lookup and validated order confirmation, local order queue/history, pickup time calculation, Firebase write via existing approved backend, Epson idempotent print and SMS on confirmed orders. Not implemented in v0.1.
