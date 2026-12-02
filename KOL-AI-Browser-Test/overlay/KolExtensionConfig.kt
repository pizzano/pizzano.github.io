package io.github.sparkcyf.voicesipagent.app

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import org.json.JSONArray
import java.net.URL
import javax.net.ssl.HttpsURLConnection

// A remotely editable JS data file, not arbitrary code in the authenticated browser.
// Versioned, bounded data only. The last valid copy is cached. No arbitrary remote code.
internal object KolExtensionConfig {
    private const val URL_STRING="https://raw.githubusercontent.com/pizzano/pizzano.github.io/kol-ai-v3-web-engine/KOL-AI-Browser-Test/v3/engine-settings.js"
    private const val PREFIX="window.KolSettings = "
    private const val DEFAULT="Hei, KØL Grill og Pizza, vær så god!"
    private const val DEFAULT_PROMPT="Du svarer på telefonen hos KØL Grill og Pizza. Start direkte med «Hei, KØL Grill og Pizza, vær så god!» uten klart eller selvfølgelig. Vent på kunden. Bekreft bare nye opplysninger kort. Ikke gjenta hele bestillingen underveis. Oppsummer én gang når kunden er ferdig, be om bekreftelse, og avslutt etter bekreftelse med «Takk for bestillingen. Ha det bra!» Ikke si at ordren er registrert uten systembekreftelse."
    private val DEFAULT_END=listOf("Takk for bestillingen. Ha en fin dag!","Takk for bestillingen. Ha det bra!","Takk for bestillingen. Ha det!","Takk for bestillingen. Ha en god dag!")
    data class Config(val enabled:Boolean=true,val greeting:String=DEFAULT,val openingPrompt:String=DEFAULT_PROMPT,
        val greetingDelayMs:Int=600,val autoEnd:Boolean=true,val endPhrases:List<String> = DEFAULT_END,
        val endQuietMs:Int=2200,val endStableMs:Int=3500,val micLeadMs:Int=120,val outputBufferFrames:Int=9,val pollMs:Int=20,
        val revision:Int=0,val autoUnmute:Boolean=true,
        val startLabels:List<String> = listOf("Start Voice","Start voice mode","Start voice chat","Start talemodus","Start talesamtale","Start tale","Sesli sohbeti başlat"),
        val unmuteLabels:List<String> = listOf("Turn on microphone","Unmute microphone","Unmute","Slå på mikrofonen","Aktiver mikrofon"),
        val endLabels:List<String> = listOf("End Voice","End voice chat","Avslutt talesamtale","Avslutt talemodus","Avslutt tale"),
        val composerLabels:List<String> = listOf("Type","Skriv","Ask ChatGPT","Skriv en melding","Message","Melding","Yaz"),
        val sendLabels:List<String> = listOf("Send","Send text","Send message","Send tekst","Send melding","Send inn","Mesaj gönder"),
        val roleAttributes:List<String> = listOf("data-message-author-role","data-message-role"),
        val voiceStartTestIds:List<String> = listOf("voice-mode-button","composer-voice-button"),
        val sendTestIds:List<String> = listOf("send-button","voice-send-button"),
        val remoteSpeechThreshold:Int=18,val callerSpeechThreshold:Int=45,
        val localStt:Boolean=true,val localHistory:Boolean=true,val printEnabled:Boolean=true,val smsEnabled:Boolean=true,
        val sttConfidencePercent:Int=85,val receiptTitle:String="KØL Grill & Pizza",val smsPrefix:String="KØL Grill & Pizza: ",
        val captionTestIds:List<String> = listOf("voice-commentary-message"),
        val completionPhrases:List<String> = listOf("Takk for bestillingen","Tusen takk for bestillingen"),
        val farewellPhrases:List<String> = listOf("Ha det","Ha det bra","Ha en fin dag","Ha en god dag","Ha en fin kveld","Vi ses"),
        val summaryEnabled:Boolean=true,val summaryPrompt:String="Lag et kort, presist kjøkkenutkast fra KUN denne telefonsamtalen. Ta med antall, produktnavn, størrelse, endringer og avtalt hentetid. Ikke gjett. Ikke ta med personopplysninger. Marker confirmed true bare hvis kunden bekreftet hele siste bestilling. Hvis ingen bestilling, bruk tom items. Uklarheter i uncertainty. Ingen pris hvis ikke sikkert. Svar kun i det angitte formatet.",val summaryTimeoutMs:Int=45000,val summaryStableMs:Int=1500,
        val summaryStopLabels:List<String> = listOf("Stop generating","Stopp generering","Stop response"),val summaryStopIds:List<String> = listOf("stop-button"),
        val initialRingFrames:Int=50,val directPrintEnabled:Boolean=true,val receiptFontSize:Int=30,
        val readerSelectors:List<String> = listOf("p.kKnbIo6Y","div.rZKhxa00 p"),val assistantSelector:String="",val approvedAssistantSelector:String="",val domProbeMs:Int=200,val paragraphProbeMs:Int=500,val muteScanMs:Int=200,val initialSilenceFrames:Int=0,val localOutputMute:Boolean=false,val transcriptWrapper:String="div.rZKhxa00",val audioMode:String="adaptive",val outputGain:Int=100){
        fun browserJson()=JSONObject().put("autoEnd",autoEnd).put("endPhrases",JSONArray(endPhrases))
            .put("endQuietMs",endQuietMs).put("endStableMs",endStableMs).put("micLeadMs",micLeadMs)
            .put("autoUnmute",autoUnmute).put("startLabels",JSONArray(startLabels)).put("unmuteLabels",JSONArray(unmuteLabels))
            .put("endLabels",JSONArray(endLabels)).put("roleAttributes",JSONArray(roleAttributes))
            .put("voiceStartTestIds",JSONArray(voiceStartTestIds)).put("remoteSpeechThreshold",remoteSpeechThreshold)
            .put("callerSpeechThreshold",callerSpeechThreshold)
            .put("captionTestIds",JSONArray(captionTestIds)).put("completionPhrases",JSONArray(completionPhrases)).put("farewellPhrases",JSONArray(farewellPhrases))
            .put("readerSelectors",JSONArray(readerSelectors)).put("assistantSelector",approvedAssistantSelector).put("domProbeMs",domProbeMs).put("paragraphProbeMs",paragraphProbeMs).put("muteScanMs",muteScanMs).put("transcriptWrapper",transcriptWrapper).toString()
    }
    @Volatile private var current=Config()
    @Volatile private var initialized=false
    @Volatile private var updating=false
    @Volatile var status="Eklenti ayarları: yerel varsayılan"
        private set
    private fun parse(raw:String):Config {
        val s=raw.trim()
        require(s.startsWith(PREFIX)&&s.endsWith(";"))
        val o=JSONObject(s.removePrefix(PREFIX).dropLast(1))
        val version=o.optInt("apiVersion")
        require(version in 1..8)
        require(o.get("enabled") is Boolean&&o.get("greeting") is String)
        fun boundedText(v:String,max:Int)=v.trim().also{require(it.length in 1..max&&it.none{c->c.isISOControl()})}
        val greeting=boundedText(o.getString("greeting"),160)
        if(version==1)return Config(enabled=o.getBoolean("enabled"),greeting=greeting,openingPrompt="Begynn direkte med: «"+greeting+"» Vent på kunden.")
        val common=setOf("apiVersion","enabled","greeting","openingPrompt","greetingDelayMs","autoEnd","endPhrases","endQuietMs","endStableMs","micLeadMs","outputBufferFrames","pollMs")
        val extra=setOf("revision","autoUnmute","startLabels","unmuteLabels","endLabels","composerLabels","sendLabels","roleAttributes","voiceStartTestIds","sendTestIds","remoteSpeechThreshold","callerSpeechThreshold")
        val engine=setOf("localStt","localHistory","printEnabled","smsEnabled","sttConfidencePercent","receiptTitle","smsPrefix")
        val captions=setOf("captionTestIds","completionPhrases","farewellPhrases")
        val post=setOf("summaryEnabled","summaryPrompt","summaryTimeoutMs","summaryStableMs","summaryStopLabels","summaryStopIds","initialRingFrames","directPrintEnabled","receiptFontSize")
        val web=setOf("readerSelectors","assistantSelector","domProbeMs","paragraphProbeMs","muteScanMs","initialSilenceFrames","localOutputMute","transcriptWrapper")
        require(o.keys().asSequence().all{it in common||(version>=3&&it in extra)||(version>=4&&it in engine)||(version>=5&&it in captions)||(version>=6&&it in post)||(version>=7&&it in web)||(version==8&&it in setOf("audioMode","outputGain"))})
        fun number(key:String,range:IntRange):Int{val n=o.get(key);require(n is Int&&n in range);return n}
        require(o.get("autoEnd") is Boolean)
        val arr=o.getJSONArray("endPhrases")
        require(arr.length() in 1..8)
        val phrases=(0 until arr.length()).map{boundedText(arr.getString(it),160).also{t->require(t.lowercase(java.util.Locale.ROOT).contains("takk for bestillingen"))}}
        val basic=Config(o.getBoolean("enabled"),greeting,boundedText(o.getString("openingPrompt"),800),
            number("greetingDelayMs",0..2000),o.getBoolean("autoEnd"),phrases,
            number("endQuietMs",1800..6000),number("endStableMs",2000..8000),
            number("micLeadMs",60..240),number("outputBufferFrames",4..24),number("pollMs",15..40))
        if(version==2)return basic
        fun strings(key:String):List<String>{val ar=o.getJSONArray(key);require(ar.length() in 1..20);return (0 until ar.length()).map{boundedText(ar.getString(it),80)}.distinct()}
        fun ids(key:String)=strings(key).also{require(it.all{v->v.matches(Regex("[a-zA-Z0-9_-]{1,80}"))})}
        val roles=strings("roleAttributes");require(roles.all{it in setOf("data-message-author-role","data-message-role")})
        require(o.get("autoUnmute") is Boolean)
        val controls=basic.copy(revision=number("revision",0..1000000),autoUnmute=o.getBoolean("autoUnmute"),
            startLabels=strings("startLabels"),unmuteLabels=strings("unmuteLabels"),endLabels=strings("endLabels"),
            composerLabels=strings("composerLabels"),sendLabels=strings("sendLabels"),roleAttributes=roles,
            voiceStartTestIds=ids("voiceStartTestIds"),sendTestIds=ids("sendTestIds"),
            remoteSpeechThreshold=number("remoteSpeechThreshold",8..80),callerSpeechThreshold=number("callerSpeechThreshold",15..120))
        if(version==3)return controls
        fun flag(k:String):Boolean{require(o.get(k) is Boolean);return o.getBoolean(k)}
        val local=controls.copy(localStt=flag("localStt"),localHistory=flag("localHistory"),printEnabled=flag("printEnabled"),smsEnabled=flag("smsEnabled"),sttConfidencePercent=number("sttConfidencePercent",80..98),receiptTitle=boundedText(o.getString("receiptTitle"),100),smsPrefix=boundedText(o.getString("smsPrefix"),100))
        if(version==4)return local
        val live=local.copy(captionTestIds=ids("captionTestIds"),completionPhrases=strings("completionPhrases"),farewellPhrases=strings("farewellPhrases"))
        if(version==5)return live
        val base=live.copy(summaryEnabled=flag("summaryEnabled"),summaryPrompt=boundedText(o.getString("summaryPrompt"),1000),summaryTimeoutMs=number("summaryTimeoutMs",15000..60000),summaryStableMs=number("summaryStableMs",1000..5000),summaryStopLabels=strings("summaryStopLabels"),summaryStopIds=ids("summaryStopIds"),initialRingFrames=number("initialRingFrames",10..50),directPrintEnabled=flag("directPrintEnabled"),receiptFontSize=number("receiptFontSize",22..36))
        if(version==6)return base
        // Small CSS grammar: tag/class and selected semantic attributes only. No code, URLs or arbitrary attribute access.
        fun selector(raw:String):String{
            val v=raw.trim()
            require(v.length in 1..200)
            val atom=Regex("""(?:div|p|span|section|article|main|\.[A-Za-z0-9_-]+|\[data-testid="[A-Za-z0-9_-]+"\]|\[data-message-author-role="(?:assistant|user)"\]|\[data-message-role="(?:assistant|user)"\]|[ >])+""")
            require(atom.matches(v)&&v.any{it.isLetter()})
            return v
        }
        val ar=o.getJSONArray("readerSelectors");require(ar.length() in 1..8)
        val proposed=o.getString("assistantSelector").trim().let{if(it.isEmpty())it else selector(it)}
        return base.copy(readerSelectors=(0 until ar.length()).map{selector(ar.getString(it))}.distinct(),
            assistantSelector=proposed,domProbeMs=number("domProbeMs",150..800),paragraphProbeMs=number("paragraphProbeMs",300..2000),
            muteScanMs=number("muteScanMs",150..1000),initialSilenceFrames=number("initialSilenceFrames",0..200),localOutputMute=flag("localOutputMute"),transcriptWrapper=selector(o.optString("transcriptWrapper","div.rZKhxa00")),audioMode=o.optString("audioMode","adaptive").also{require(it in setOf("direct","standard","adaptive"))},outputGain=if(version==8)number("outputGain",50..150) else 100)
    }
    fun get(ctx:Context):Config{
        synchronized(this){
            if(!initialized){
                val cached=ctx.getSharedPreferences("kol_extension_config",Context.MODE_PRIVATE).getString("last_good",null)
                runCatching{val packaged=parse(ctx.assets.open("kol-v2-default-settings.js").bufferedReader().use{it.readText()});val saved=cached?.let{runCatching{parse(it)}.getOrNull()};current=if(saved!=null&&saved.revision>=packaged.revision)saved else packaged;status="JS ayarları • r"+current.revision}.onFailure{runCatching{current=parse(ctx.assets.open("kol-v2-default-settings.js").bufferedReader().use{it.readText()});status="Paketli JS ayarları • r"+current.revision}.onFailure{status="Yerel varsayılan • r0"}}
                initialized=true
            }
            val approved=ctx.getSharedPreferences("kol_extension_config",Context.MODE_PRIVATE).getString("approved_selector","")
            return current.copy(approvedAssistantSelector=current.assistantSelector.takeIf{it.isNotBlank()&&it==approved}.orEmpty())
        }
    }
    fun idle()=KolBrowserBus.session==null&&KolBrowserBus.summarySessionId==null
    @Synchronized fun approveSelector(ctx:Context,selector:String):String{
        check(idle())
        require(selector.isNotBlank()&&get(ctx).assistantSelector==selector)
        check(ctx.getSharedPreferences("kol_extension_config",Context.MODE_PRIVATE).edit().putString("approved_selector",selector).commit())
        return "Seçici onaylandı • sonraki aramada kullanılacak"
    }
    @Synchronized fun revokeSelector(ctx:Context):String{
        check(idle());ctx.getSharedPreferences("kol_extension_config",Context.MODE_PRIVATE).edit().remove("approved_selector").apply()
        return "Seçici onayı kaldırıldı"
    }
    @Synchronized fun rollback(ctx:Context):String{
        check(idle()&&!updating)
        val p=ctx.getSharedPreferences("kol_extension_config",Context.MODE_PRIVATE)
        val raw=p.getString("previous_good",null)?:return "Önceki sürüm bulunamadı"
        val next=parse(raw)
        check(p.edit().putString("last_good",raw).remove("previous_good").remove("approved_selector").putInt("skip_revision",current.revision).commit())
        current=next;status="Önceki ayarlar • r"+next.revision
        return status
    }
    @Synchronized fun refresh(ctx:Context,done:(String)->Unit={}){
        get(ctx)
        if(updating||!idle()){done("Arama veya güncelleme devam ediyor");return}
        updating=true
        val app=ctx.applicationContext
        Thread{
            val result=runCatching{
                val con=URL(URL_STRING).openConnection() as HttpsURLConnection
                try{
                    con.connectTimeout=5000;con.readTimeout=5000
                    con.instanceFollowRedirects=false
                    con.useCaches=false
                    con.setRequestProperty("Accept","text/plain")
                    require(con.responseCode==200)
                    val data=con.inputStream.use{input->
                        val out=java.io.ByteArrayOutputStream()
                        val buf=ByteArray(1024)
                        while(true){val n=input.read(buf);if(n<0)break;require(out.size()+n<=16384);out.write(buf,0,n)}
                        out.toString("UTF-8")
                    }
                    val next=parse(data)
                    synchronized(this@KolExtensionConfig){
                        val p=app.getSharedPreferences("kol_extension_config",Context.MODE_PRIVATE)
                        if(!idle())"Arama başladı • eski ayarlar korundu"
                        else if(next.revision<=maxOf(current.revision,p.getInt("skip_revision",0)))"JS ayarları • r"+current.revision
                        else{
                            val ed=p.edit().putString("last_good",data).remove("skip_revision")
                            val previous=p.getString("last_good",null)?:app.assets.open("kol-v2-default-settings.js").bufferedReader().use{it.readText()}
                            ed.putString("previous_good",previous)
                            check(ed.commit())
                            current=next
                            "Eklenti ayarları güncel • r"+next.revision
                        }
                    }
                }finally{con.disconnect()}
            }.getOrElse{e->"Ayar güncellemesi başarısız ("+e.javaClass.simpleName+") • son geçerli ayarlar"}
            status=result;updating=false
            Handler(Looper.getMainLooper()).post{done(result)}
        }.start()
    }
}
