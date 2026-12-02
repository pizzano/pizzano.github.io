package io.github.sparkcyf.voicesipagent.app

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.net.URL
import javax.net.ssl.HttpsURLConnection

// A remotely editable JS data file, not arbitrary code in the authenticated browser.
// Only a bounded greeting and enabled flag are accepted. The last valid copy is cached.
internal object KolExtensionConfig {
    private const val URL_STRING="https://raw.githubusercontent.com/pizzano/pizzano.github.io/kol-ai-browser-greeting-v096/KOL-AI-Browser-Test/extensions/settings.js"
    private const val PREFIX="window.KolSettings = "
    private const val DEFAULT="Hei, vær så god, KØL Grill & Pizza!"
    data class Config(val enabled:Boolean=true,val greeting:String=DEFAULT)
    @Volatile private var current=Config()
    @Volatile private var initialized=false
    @Volatile private var updating=false
    @Volatile var status="Eklenti ayarları: yerel varsayılan"
        private set
    private fun parse(raw:String):Config {
        val s=raw.trim()
        require(s.startsWith(PREFIX)&&s.endsWith(";"))
        val o=JSONObject(s.removePrefix(PREFIX).dropLast(1))
        require(o.optInt("apiVersion")==1)
        require(o.keys().asSequence().all{it in setOf("apiVersion","enabled","greeting")})
        require(o.get("enabled") is Boolean&&o.get("greeting") is String)
        val greeting=o.getString("greeting").trim()
        require(greeting.length in 1..160&&greeting.none{it.isISOControl()})
        return Config(o.getBoolean("enabled"),greeting)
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
