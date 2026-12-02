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
    private const val URL_STRING="https://raw.githubusercontent.com/pizzano/pizzano.github.io/kol-ai-browser-ux-v097/KOL-AI-Browser-Test/extensions/settings-v2.js"
    private const val PREFIX="window.KolSettings = "
    private const val DEFAULT="Hei, KØL Grill og Pizza, vær så god!"
    private const val DEFAULT_PROMPT="Du svarer på telefonen nå. Begynn direkte med: «Hei, KØL Grill og Pizza, vær så god!» Ikke si «klart», «selvfølgelig» eller noe før hei. Vent så på kunden."
    private val DEFAULT_END=listOf("Takk for bestillingen. Ha en fin dag!","Takk for bestillingen. Ha det bra!","Takk for bestillingen. Ha det!","Takk for bestillingen. Ha en god dag!")
    data class Config(val enabled:Boolean=true,val greeting:String=DEFAULT,val openingPrompt:String=DEFAULT_PROMPT,
        val greetingDelayMs:Int=600,val autoEnd:Boolean=true,val endPhrases:List<String> = DEFAULT_END,
        val endQuietMs:Int=2200,val endStableMs:Int=3500,val micLeadMs:Int=120,val outputBufferFrames:Int=7,val pollMs:Int=20){
        fun browserJson()=JSONObject().put("autoEnd",autoEnd).put("endPhrases",JSONArray(endPhrases))
            .put("endQuietMs",endQuietMs).put("endStableMs",endStableMs).put("micLeadMs",micLeadMs).toString()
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
        require(version==1||version==2)
        require(o.get("enabled") is Boolean&&o.get("greeting") is String)
        fun boundedText(v:String,max:Int)=v.trim().also{require(it.length in 1..max&&it.none{c->c.isISOControl()})}
        val greeting=boundedText(o.getString("greeting"),160)
        if(version==1)return Config(enabled=o.getBoolean("enabled"),greeting=greeting,openingPrompt="Begynn direkte med: «"+greeting+"» Vent på kunden.")
        require(o.keys().asSequence().all{it in setOf("apiVersion","enabled","greeting","openingPrompt","greetingDelayMs","autoEnd","endPhrases","endQuietMs","endStableMs","micLeadMs","outputBufferFrames","pollMs")})
        fun number(key:String,range:IntRange):Int{val n=o.get(key);require(n is Int&&n in range);return n}
        require(o.get("autoEnd") is Boolean)
        val arr=o.getJSONArray("endPhrases")
        require(arr.length() in 1..8)
        val phrases=(0 until arr.length()).map{boundedText(arr.getString(it),160).also{t->require(t.lowercase(java.util.Locale.ROOT).contains("takk for bestillingen"))}}
        return Config(o.getBoolean("enabled"),greeting,boundedText(o.getString("openingPrompt"),800),
            number("greetingDelayMs",0..2000),o.getBoolean("autoEnd"),phrases,
            number("endQuietMs",1800..6000),number("endStableMs",2500..8000),
            number("micLeadMs",60..240),number("outputBufferFrames",4..12),number("pollMs",15..40))
    }
    fun get(ctx:Context):Config{
        synchronized(this){
            if(!initialized){
                val cached=ctx.getSharedPreferences("kol_extension_config",Context.MODE_PRIVATE).getString("last_good",null)
                if(cached!=null)runCatching{current=parse(cached);status="Eklenti ayarları: son geçerli sürüm"}
                initialized=true
            }
            return current
        }
    }
    @Synchronized fun refresh(ctx:Context,done:(String)->Unit={}){
        get(ctx)
        if(updating)return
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
                        while(true){val n=input.read(buf);if(n<0)break;require(out.size()+n<=8192);out.write(buf,0,n)}
                        out.toString("UTF-8")
                    }
                    val next=parse(data)
                    app.getSharedPreferences("kol_extension_config",Context.MODE_PRIVATE).edit().putString("last_good",data).apply()
                    current=next
                    "Eklenti ayarları güncel"
                }finally{con.disconnect()}
            }.getOrElse{"Eklenti erişilemedi • son geçerli ayarlar"}
            status=result;updating=false
            Handler(Looper.getMainLooper()).post{done(result)}
        }.start()
    }
}
