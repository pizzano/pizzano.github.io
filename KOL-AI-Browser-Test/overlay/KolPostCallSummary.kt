package io.github.sparkcyf.voicesipagent.app
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.webkit.WebView
import org.json.JSONObject
import org.json.JSONArray
import org.json.JSONTokener

internal class KolPostCallSummary(ctx:Context,private val session:KolBrowserBus.Session,private val web:WebView,private val status:(String)->Unit,private val done:(String?)->Unit):AutoCloseable {
    private val handler=Handler(Looper.getMainLooper())
    private val script=ctx.assets.open("kol-summary.js").bufferedReader().use{it.readText()}
    private val config=session.remoteConfig
    private val marker="KOL_"+session.id.replace("-","")
    private val anchor=config.openingPrompt.take(70).trim()
    private val promptAnchor="KJØKKENUTKAST"
    private val request=promptAnchor+": "+config.summaryPrompt+" Svar med "+marker+"_BEGIN etterfulgt av gyldig JSON og "+marker+"_END. JSON: {\"confirmed\":false,\"items\":[{\"qty\":1,\"name\":\"\",\"size\":\"\",\"notes\":[\"\"]}],\"pickup\":\"\",\"uncertainty\":\"\"}. Bruk tom streng for ukjent. Ingen markdown."
    private val args=JSONObject().put("marker",marker).put("callAnchor",anchor).put("prompt",request).put("promptAnchor",promptAnchor)
        .put("endLabels",JSONArray(config.endLabels)).put("composerLabels",JSONArray(config.composerLabels)).put("sendLabels",JSONArray(config.sendLabels)).put("sendIds",JSONArray(config.sendTestIds))
        .put("stopLabels",JSONArray(config.summaryStopLabels)).put("stopIds",JSONArray(config.summaryStopIds)).put("stableMs",config.summaryStableMs).toString()
    private var ended=false
    private var busy=false
    private var sent=false
    private var started=0L
    fun start(){started=SystemClock.elapsedRealtime();handler.post(poll)}
    private fun trusted():Boolean=runCatching{val u=Uri.parse(web.url.orEmpty());u.scheme=="https"&&u.host=="chatgpt.com"&&(u.port==-1||u.port==443)}.getOrDefault(false)
    private val poll=object:Runnable{
        override fun run(){
            if(ended)return
            if(KolBrowserBus.summarySessionId!=session.id||SystemClock.elapsedRealtime()-started>config.summaryTimeoutMs){complete(null);return}
            if(!busy&&trusted()){
                busy=true
                // After submission a document reload must fail closed, never resubmit the prompt.
                val code=if(sent)"JSON.stringify(window.__kolSummaryTick?window.__kolSummaryTick($args):{state:'error'})" else script+"\n;JSON.stringify(window.__kolSummaryTick?window.__kolSummaryTick($args):{state:'error'})"
                runCatching{web.evaluateJavascript(code){raw->
                    busy=false
                    if(ended)return@evaluateJavascript
                    val result=runCatching{JSONObject(JSONTokener(raw?:"null").nextValue() as String)}.getOrNull()
                    when(result?.optString("state")){
                        "voice"->status("Telefon kapatıldı • Voice sonlandırılıyor")
                        "transcript"->status("Görüşmenin yazıya aktarılması bekleniyor")
                        "compose"->status("Sipariş özeti isteniyor")
                        "reply"->{sent=true;status("ChatGPT yazılı siparişi hazırlıyor")}
                        "done"->complete(runCatching{format(result.getString("payload"))}.getOrNull())
                        "error"->complete(null)
                    }
                }}.onFailure{busy=false;complete(null)}
            }
            if(!ended)handler.postDelayed(this,400L)
        }
    }
    private fun format(payload:String):String{
        require(payload.length<=12000)
        val o=JSONObject(payload)
        require(o.keys().asSequence().toSet()==setOf("confirmed","items","pickup","uncertainty")&&o.get("confirmed") is Boolean)
        fun field(obj:JSONObject,key:String,max:Int):String{val v=obj.get(key);require(v is String&&v.length<=max&&v.none{it.isISOControl()});return v.trim()}
        val items=o.getJSONArray("items");require(items.length() in 0..30)
        if(items.length()==0)return "INGEN BESTILLING • KONTROLLER"
        val lines=mutableListOf(if(o.getBoolean("confirmed"))"KUNDEBEKREFTET • KONTROLLER" else "IKKE BEKREFTET • KONTROLLER")
        val pickup=field(o,"pickup",80);if(pickup.isNotBlank())lines.add("HENTING: "+pickup)
        for(i in 0 until items.length()){
            val it=items.getJSONObject(i);require(it.keys().asSequence().toSet()==setOf("qty","name","size","notes"))
            val q=it.get("qty");require(q is Int&&q in 1..99)
            val name=field(it,"name",100);require(name.isNotBlank())
            val size=field(it,"size",50)
            lines.add("");lines.add(q.toString()+" × "+listOf(size,name).filter{v->v.isNotBlank()}.joinToString(" "))
            val notes=it.getJSONArray("notes");require(notes.length()<=12)
            for(j in 0 until notes.length()){val n=notes.get(j);require(n is String&&n.length<=100&&n.none{v->v.isISOControl()});if(n.isNotBlank())lines.add("  "+n.trim())}
        }
        val uncertainty=field(o,"uncertainty",300);if(uncertainty.isNotBlank()){lines.add("");lines.add("SJEKK: "+uncertainty)}
        return lines.joinToString("\n").also{require(it.length<=6000)}
    }
    private fun complete(result:String?){if(ended)return;close();done(result)}
    override fun close(){ended=true;handler.removeCallbacksAndMessages(null)}
}
