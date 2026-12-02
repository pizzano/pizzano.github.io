package io.github.sparkcyf.voicesipagent.app

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

// No caller metadata is injected into the authenticated ChatGPT WebView or remote settings.
internal object KolOrderMetadata {
    private val format=DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm",Locale.forLanguageTag("nb-NO")).withZone(ZoneId.of("Europe/Oslo"))
    fun decorate(s:KolBrowserBus.Session,draft:String):String {
        val clean=draft.trim()
        if(clean.isBlank()||clean.startsWith("INGEN BESTILLING"))return clean
        val phone=s.callerNumber.takeIf{it.isNotBlank()}?:"Skjult / ukjent"
        val header="MOTTATT: "+format.format(Instant.ofEpochMilli(s.receivedAtMillis))+"\nTELEFON: "+phone+"\n"
        // Retain the draft status on the first line and preserve all order lines within the local storage limit.
        val first=clean.substringBefore('\n')
        val rest=clean.substringAfter('\n',"")
        val result=first+"\n"+header+(if(rest.isBlank())"" else "\n"+rest)
        return if(result.length<=6000)result else header+"\nSJEKK: Utkast for langt. Se samtalehistorikken."
    }
}
