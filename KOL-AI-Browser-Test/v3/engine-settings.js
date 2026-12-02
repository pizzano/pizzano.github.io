window.KolSettings = {
  "apiVersion": 8,
  "enabled": true,
  "greeting": "Hei, KØL Grill og Pizza, vær så god!",
  "openingPrompt": "Du tar telefonen hos KØL Grill og Pizza. Si først «Hei, KØL Grill og Pizza, vær så god!» i rolig, naturlig tempo. Vent på kunden. Svar kort på norsk, ett spørsmål om gangen. Ikke gjett varer, priser eller hentetid. Når kunden er ferdig, les opp hele bestillingen med antall, størrelse, endringer og avtalt hentetid. Spør «Stemmer det?» Vent på tydelig bekreftelse. Ved bekreftet bestilling: si nøyaktig «Takk for bestillingen. Ha det bra!» Ved avslutning uten bestilling: si «Takk for samtalen. Ha det bra!» ALLTID avslutt med «Ha det bra!», aldri andre avskjedsfraser. Si hele avskjeden sammen, uten ekstra ord. Vær stille etterpå. Ikke si at ordren er registrert.",
  "greetingDelayMs": 2000,
  "autoEnd": true,
  "endPhrases": [
    "Takk for bestillingen. Ha det bra!"
  ],
  "endQuietMs": 2000,
  "endStableMs": 2000,
  "micLeadMs": 120,
  "outputBufferFrames": 12,
  "pollMs": 20,
  "revision": 15,
  "autoUnmute": true,
  "startLabels": [
    "Start Voice",
    "Start voice mode",
    "Start voice chat",
    "Start talemodus",
    "Start talesamtale",
    "Start tale",
    "Sesli sohbeti başlat"
  ],
  "unmuteLabels": [
    "Turn on microphone",
    "Unmute microphone",
    "Unmute",
    "Slå på mikrofonen",
    "Aktiver mikrofon"
  ],
  "endLabels": [
    "End Voice",
    "End voice chat",
    "Avslutt talesamtale",
    "Avslutt talemodus",
    "Avslutt tale"
  ],
  "composerLabels": [
    "Type",
    "Skriv",
    "Ask ChatGPT",
    "Skriv en melding",
    "Message",
    "Melding",
    "Yaz"
  ],
  "sendLabels": [
    "Send",
    "Send text",
    "Send message",
    "Send tekst",
    "Send melding",
    "Send inn",
    "Mesaj gönder"
  ],
  "roleAttributes": [
    "data-message-author-role",
    "data-message-role"
  ],
  "voiceStartTestIds": [
    "voice-mode-button",
    "composer-voice-button"
  ],
  "sendTestIds": [
    "send-button",
    "voice-send-button"
  ],
  "remoteSpeechThreshold": 18,
  "callerSpeechThreshold": 45,
  "localStt": false,
  "localHistory": true,
  "printEnabled": true,
  "smsEnabled": true,
  "sttConfidencePercent": 85,
  "receiptTitle": "KØL Grill & Pizza",
  "smsPrefix": "KØL Grill & Pizza:",
  "captionTestIds": [
    "voice-commentary-message"
  ],
  "completionPhrases": [
    "Takk for bestillingen",
    "Takk for samtalen"
  ],
  "farewellPhrases": [
    "Ha det bra"
  ],
  "summaryEnabled": true,
  "summaryPrompt": "Lag et kort, presist kjøkkenutkast fra KUN denne telefonsamtalen. Ta med antall, produktnavn, størrelse, endringer og avtalt hentetid. Ikke gjett. Ikke ta med personopplysninger. Marker confirmed true bare hvis kunden bekreftet hele siste bestilling. Hvis ingen bestilling, bruk tom items. Uklarheter i uncertainty. Ingen pris hvis ikke sikkert. Svar kun i det angitte formatet.",
  "summaryTimeoutMs": 25000,
  "summaryStableMs": 1500,
  "summaryStopLabels": [
    "Stop generating",
    "Stopp generering",
    "Stop response",
    "Stopp svar"
  ],
  "summaryStopIds": [
    "stop-button"
  ],
  "initialRingFrames": 50,
  "directPrintEnabled": true,
  "receiptFontSize": 30,
  "readerSelectors": [
    "p.kKnbIo6Y",
    "div.rZKhxa00 p"
  ],
  "assistantSelector": "",
  "domProbeMs": 600,
  "paragraphProbeMs": 1800,
  "muteScanMs": 1000,
  "initialSilenceFrames": 0,
  "localOutputMute": false,
  "transcriptWrapper": "div.rZKhxa00",
  "audioMode": "adaptive",
  "outputGain": 100
};
