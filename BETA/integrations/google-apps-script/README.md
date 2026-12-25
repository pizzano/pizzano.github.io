# BETA – Epson, SMS and email on approval, rejection and ready for pickup

## Separate Apps Script web apps
The two scripts are separate projects. **Do not replace the existing DEMO projects**: DEMO uses a different database and order schema.
- SMS only: copy `Approval.gs` and the adjacent `appsscript.json` into a new SMS Apps Script project.
- Email only: copy `email/Code.gs` and `email/appsscript.json` into a new email Apps Script project.
- No minute triggers, health polling, expiry workers, or order collection scans are required. Do not copy the old triggers into BETA.
- Both use BETA database `kol-grill-pizza-1-default-rtdb`, uppercase `ORDERS`, and the authoritative BETA approval event.

## Firebase and private properties
1. Back up live RTDB rules; review and merge the proposed `BETA/database.rules.json` without removing unrelated live rules. Install and verify using the Firebase console/emulator. GitHub Pages does not deploy Firebase rules.
2. Create a dedicated Firebase Authentication email/password service user in BETA (not the restaurant admin). Set `integrationServices/<service UID>: true` as admin. Do not publish credentials in GitHub or browser settings. Revoke access by removing this allowlist entry.
3. In **both** Apps Script projects, add private Script Properties: `BETA_API_KEY` (BETA Firebase web API key), `BETA_SERVICE_EMAIL`, `BETA_SERVICE_PASSWORD`, `BETA_SERVICE_UID`, `BETA_MODE=TEST`, `BETA_ACTIVE_SINCE` (current Unix epoch milliseconds). In SMS only: `TRACCAR_TOKEN` and `TEST_PHONE` (+47...). In email only: `TEST_EMAIL`. Do not copy credentials into source. TEST sends only to the configured test recipient; unmatched recipients are marked failed.
4. Deploy each script as a separate Web App: Execute as Me, access Anyone (webhook). Each has a different /exec URL. Public endpoint abuse can consume quotas; monitor and consider authenticated ingress for production. The approval event nonce and authoritative Firebase order protect sends; endpoints do not accept arbitrary recipients or messages.
5. The two /exec URLs and the SMS/email switches are shared by all devices in Firebase `/notificationSettings` (`smsEnabled`, `emailEnabled`, `smsWebAppUrl`, `emailWebAppUrl`). Edit them in BETA/orders.html as restaurant admin: settings icon, **Varslingsinnstillinger**. Only the admin UID can read or write them (root rule). Per-device SMS/email values are retired and removed. Epson settings stay local to each device.
6. Test using an isolated test project/order and your own recipients. Provider acceptance is **not** proof of handset/inbox delivery. Only switch BETA_MODE to LIVE after verifying results. The previous test orders are not retrospectively sent.

## Runtime behavior
Never add `print=silent` to the Apps Script Firebase PUT requests: Firebase rejects it on conditional (`if-match`) writes with HTTP 400 and no message is sent.

A successful Godta (approval) or Avvis (rejection, also the automatic one after five minutes) creates the pending delivery states in the same status write. The page sends only the order ID, the event nonce and `accepted`, `rejected` or `ready`; all text is written by the scripts. An automatic rejection more than 12 hours after the order was placed sends nothing. Publish the rules and both scripts before the page: older scripts refuse `rejected`. Each independent webhook reads one order, verifies nonce and age, claims its pending channel via ETag and writes one result. No periodic Firebase reads. Shared settings use one small SSE stream per browser, in the tab that owns the order streams. No SMS or email on Klar. Green = provider accepted, red = definite failure, yellow = pending/uncertain. Lost request? Reopen the order and click Send ventende varsler på nytt. Attempted/uncertain sends are not automatically repeated, because they might already have reached the provider. Manual Kontroller varslingsstatus reads only the integration record. No guaranteed background dispatch if the approving tab closes before launch.

Epson settings are device-local. Configure LAN IP (default 192.168.1.25), HTTPS and device ID local_printer; test connection without printing. Epson uses the 576-dot raster for 80 mm rolls. Skriv ut kopi is independent and prints a marked kitchen copy without sending messages or changing order status. Automatic print is attempted once; a missing response can mean paper already printed. Check printer before manual retry. No fiscal/POS receipt is generated.

Pressing Klar til henting sends a separate ready message with its own receipts (`integrations/readyAt`, `readySms`, `readyEmail`). An order that nobody marks ready leaves the work list fifteen minutes after its time, without any message. Klar til henting stays in the order window until it is pressed, and a late press sends the ready message as usual. Publish the rules and both scripts before the page.

The texts live in `admin/approval-integrations.js` (`TEXTS`) and can be changed by staff in the settings window (`notificationSettings/text…`). The page stores the finished text with the pending receipt (`text`, and `subject` for email) in the same admin-only status write; the script sends it and removes it when it claims the job. The request still carries no text. Changing a wording therefore needs no Apps Script deployment. The texts inside the scripts are only a fallback.
