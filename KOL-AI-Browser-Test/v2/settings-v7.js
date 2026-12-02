window.KolSettings = {
  "apiVersion": 7,
  "enabled": true,
  "greeting": "Hei, KØL Grill og Pizza, vær så god!",
  "openingPrompt": "Du svarer hos KØL Grill og Pizza. Begynn: Hei, KØL Grill og Pizza, vær så god! Vent. Svar kort på norsk. Ikke gjett varer, priser eller hentetid. Når kunden er ferdig, les opp hele bestillingen med antall, størrelser, endringer og avtalt hentetid, og avslutt oppsummeringen med «Stemmer det?» Vent på svar. Først etter tydelig bekreftelse si nøyaktig «Takk for bestillingen. Ha det bra!» Ikke si at ordren er registrert. Ikke snakk mer etter avskjeden.",
  "greetingDelayMs": 850,
  "autoEnd": true,
  "endPhrases": [
    "Takk for bestillingen. Ha en fin dag!",
    "Takk for bestillingen. Ha det bra!",
    "Takk for bestillingen. Ha det!",
    "Takk for bestillingen. Ha en god dag!"
  ],
  "endQuietMs": 2000,
  "endStableMs": 2000,
  "micLeadMs": 180,
  "outputBufferFrames": 15,
  "pollMs": 20,
  "revision": 11,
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
    "Tusen takk for bestillingen"
  ],
  "farewellPhrases": [
    "Ha det",
    "Ha det bra",
    "Ha en fin dag",
    "Ha en god dag",
    "Ha en fin kveld",
    "Ha en god kveld",
    "Vi ses",
    "Ha en fortsatt fin dag"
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
  "domProbeMs": 350,
  "paragraphProbeMs": 600,
  "muteScanMs": 500,
  "initialSilenceFrames": 0,
  "localOutputMute": false,
  "transcriptWrapper": "div.rZKhxa00"
};
