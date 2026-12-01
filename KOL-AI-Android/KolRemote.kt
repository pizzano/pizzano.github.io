package io.github.sparkcyf.voicesipagent.app

import android.os.SystemClock
import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** Explicit locally enabled remote session. No outbound cellular call commands. */
internal object KolRemote {
    private const val db="https://kol-grill-pizza-default-rtdb.firebaseio.com"
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    private val http=OkHttpClient.Builder().callTimeout(10,TimeUnit.SECONDS).retryOnConnectionFailure(false)
        .followRedirects(false).followSslRedirects(false).build()
    private val streamHttp=http.newBuilder().readTimeout(90,TimeUnit.SECONDS).callTimeout(0,TimeUnit.SECONDS).build()
    private val lock=Any()
    private class Session(code:String){
        val device=code.substringBefore(":")
        val secret=code.substringAfter(":")
        val start=System.currentTimeMillis()
        val expires=SystemClock.elapsedRealtime()+8*60*60*1000L
        val seen=LinkedHashMap<String,Long>()
        @Volatile var call:Call?=null
        @Volatile var job:Job?=null
    }
    @Volatile private var session:Session?=null
    @Volatile var message="Kapalı"
        private set
    fun enabled()=session?.let{SystemClock.elapsedRealtime()<it.expires}==true
    fun stop(){synchronized(lock){
        val old=session;session=null;message="Kapalı"
        old?.call?.cancel();old?.job?.cancel()
    }}
    fun start(rt:GatewayRuntime){synchronized(lock){
        stop()
        val s=Session(KolArchive.pairingCode())
        session=s;message="Bağlanıyor"
        s.job=scope.launch {
            val expiry=launch {delay(8*60*60*1000L);if(session===s)stop()}
            try { listen(s,rt) } finally {expiry.cancel();s.call?.cancel();if(session===s){session=null;message="Kapalı"}}
        }
    }}
    private fun active(s:Session)=session===s&&SystemClock.elapsedRealtime()<s.expires
    private fun sign(s:Session,text:String):String {
        val mac=Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(s.secret.toByteArray(Charsets.UTF_8),"HmacSHA256"))
        return mac.doFinal(text.toByteArray(Charsets.UTF_8)).joinToString(""){"%02x".format(it.toInt() and 255)}
    }
    private fun valid(s:Session,j:JSONObject):Boolean {
        if(!active(s))return false
        val id=j.optString("id")
        val at=j.optLong("issued")
        val action=j.optString("action")
        val sig=j.optString("signature")
        val now=System.currentTimeMillis()
        s.seen.entries.removeAll{now-it.value>120000}
        if(!id.matches(Regex("[a-f0-9]{32}"))||at<s.start||at<now-45000||at>now+10000||
            id in s.seen||!sig.matches(Regex("[a-f0-9]{64}")))return false
        val body=if(action=="approve_order"){
            val orderId=j.optString("orderId")
            val minutes=j.optInt("minutes",-1)
            if(j.optInt("v")!=2||!orderId.matches(Regex("[a-fA-F0-9]{8}-[a-fA-F0-9]{4}-[a-fA-F0-9]{4}-[a-fA-F0-9]{4}-[a-fA-F0-9]{12}"))||minutes !in 1..99)return false
            listOf("command-v2",s.device,id,at,action,orderId,minutes).joinToString("|")
        }else{
            if(action !in setOf("mute_on","mute_off","takeover_on","takeover_off","sync","reconnect","status"))return false
            listOf("command-v1",s.device,id,at,action).joinToString("|")
        }
        if(!MessageDigest.isEqual(sign(s,body).toByteArray(),sig.toByteArray()))return false
        s.seen[id]=now
        return true
    }
    private suspend fun handle(s:Session,j:JSONObject,rt:GatewayRuntime){
        if(!valid(s,j))return
        val action=j.optString("action")
        val outcome=if(action=="sync"){
            if(!active(s))"blocked" else {KolHybrid.refresh();if(KolHybrid.usable())"synced" else "failed"}
        }else synchronized(lock){
            if(!active(s))"blocked" else when(action){
                "mute_on"->{rt.setMuteEarpiece(true);"queued"}
                "mute_off"->{rt.setMuteEarpiece(false);"queued"}
                "takeover_off"->{rt.setTakeover(false);"queued"}
                "takeover_on"->{
                    if(!KolHybrid.usable()||!KolArchive.enabled.value||KolAiConfig.key.isBlank()||!rt.health.value.holdsDialer||
                        rt.health.value.sims.none{it.slot !in rt.settingsFlow.value.inboundExcludedSlots})"blocked"
                    else {rt.setTakeover(true);"queued"}
                }
                "reconnect"->if(rt.settingsFlow.value.takeover){rt.runSetup();"queued"}else "blocked"
                "approve_order"->if(KolDispatch.ready()&&KolArchive.enabled.value&&KolOrders.approve(j.getString("orderId"),j.getInt("minutes")))"queued" else "blocked"
                else->"status"
            }
        }
        if(!active(s))return
        val id=j.getString("id");val at=System.currentTimeMillis()
        val take=rt.settingsFlow.value.takeover;val mute=rt.settingsFlow.value.muteEarpiece;val ready=KolHybrid.usable()
        val sig=sign(s,listOf("ack-v1",s.device,id,at,outcome,take,mute,ready).joinToString("|"))
        val body=JSONObject().put("id",id).put("at",at).put("outcome",outcome).put("takeover",take)
            .put("muted",mute).put("ready",ready).put("signature",sig)
        runCatching {
            http.newCall(Request.Builder().url(db+"/remote/"+s.device+"/ack.json")
                .put(body.toString().toRequestBody("application/json".toMediaType())).build()).execute().use{require(it.isSuccessful)}
        }
    }
    private suspend fun listen(s:Session,rt:GatewayRuntime){
        var wait=2000L
        while(active(s)&&currentCoroutineContext().isActive){
            try{
                val call=streamHttp.newCall(Request.Builder().url(db+"/remote/"+s.device+"/command.json")
                    .header("Accept","text/event-stream").build())
                s.call=call
                if(!active(s)){call.cancel();return}
                call.execute().use{r->
                    require(r.isSuccessful&&r.header("Content-Type","")?.startsWith("text/event-stream")==true)
                    message="Aktif · imzalı SSE"
                    wait=2000
                    val source=requireNotNull(r.body).source()
                    var event="";val data=StringBuilder()
                    while(active(s)&&!source.exhausted()){
                        val line=source.readUtf8LineStrict(8192L)
                        when{
                            line.startsWith("event:")->event=line.substringAfter(':').trim()
                            line.startsWith("data:")->{require(data.length+line.length<=8192);data.append(line.substringAfter(':').trimStart())}
                            line.isEmpty()->{
                                if(event in setOf("cancel","auth_revoked"))error("stream rejected")
                                if(event=="put"){
                                    val packet=JSONObject(data.toString())
                                    if(packet.optString("path")=="/")packet.optJSONObject("data")?.let{handle(s,it,rt)}
                                }
                                event="";data.setLength(0)
                            }
                        }
                    }
                }
            }catch(e:CancellationException){throw e}catch(_:Exception){if(active(s))message="Bağlantı yenileniyor"}
            finally{s.call=null}
            if(active(s)){delay(wait);wait=(wait*2).coerceAtMost(60000)}
        }
    }
}
