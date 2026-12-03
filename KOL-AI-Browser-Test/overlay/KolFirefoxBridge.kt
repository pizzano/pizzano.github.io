package io.github.sparkcyf.voicesipagent.app

import android.content.Context
import android.os.SystemClock
import org.java_websocket.WebSocket
import org.java_websocket.server.WebSocketServer
import org.java_websocket.handshake.ClientHandshake
import org.json.JSONObject
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

// One local, explicitly paired peer. No network listener outside loopback.
internal object KolFirefoxBridge {
    @Volatile private var peer:WebSocket?=null
    @Volatile private var heartbeat=0L
    @Volatile private var voice=false
    @Volatile var status="Firefox bağlantısı bekleniyor"
        private set
    val token=ByteArray(16).also{SecureRandom().nextBytes(it)}.joinToString(""){"%02x".format(it.toInt() and 255)}
    private var server:WebSocketServer?=null
    private var timer:java.util.concurrent.ScheduledExecutorService?=null
    private var startedId=""
    private val offered=java.util.concurrent.atomic.AtomicLong()
    fun isReady()=peer?.isOpen==true&&voice&&SystemClock.elapsedRealtime()-heartbeat<3500
    @Synchronized fun start(ctx:Context){
        if(server!=null)return
        val s=object:WebSocketServer(InetSocketAddress("127.0.0.1",18765),1){
            override fun onStart(){status="Eşleştirme bekleniyor"}
            override fun onOpen(c:WebSocket,h:ClientHandshake){if(peer!=null)c.close(1008,"busy")}
            override fun onClose(c:WebSocket,code:Int,reason:String,remote:Boolean){if(peer===c){peer=null;voice=false;status="Firefox bağlantısı kesildi";KolBrowserBus.session?.let{KolBrowserBus.finish(it)}}}
            override fun onError(c:WebSocket?,e:Exception){status="Firefox köprüsü: "+e.javaClass.simpleName}
            override fun onMessage(c:WebSocket,raw:String){
                if(raw.length>1024){c.close(1008);return}
                val m=runCatching{JSONObject(raw)}.getOrNull()?:return
                if(peer!==c){
                    if(m.optString("type")!="pair"||m.optString("token")!=token||peer!=null){c.close(1008,"pair");return}
                    peer=c;heartbeat=SystemClock.elapsedRealtime();voice=false;c.send(JSONObject().put("type","paired").toString());status="Eşleşti • Firefox Voice'u aç";return
                }
                when(m.optString("type")){
                    "ready"->{heartbeat=SystemClock.elapsedRealtime();voice=m.optBoolean("ready");status=if(voice)"Firefox Voice hazır" else "Firefox Voice bekleniyor"}
                    "prompt"->{KolBrowserBus.session?.takeIf{it.id==m.optString("id")}?.let{it.greetingSubmitted=true;it.greetingDetail="Prompt gönderme düğmesine basıldı"}}
                    "voice-ended"->{KolBrowserBus.session?.takeIf{it.id==m.optString("id")}?.let{KolBrowserBus.finish(it)}}
                    "error"->{status=m.optString("detail").take(150)}
                }
            }
            override fun onMessage(c:WebSocket,data:ByteBuffer){
                val a=KolBrowserBus.session?:return
                if(peer!==c||!a.disclosurePlayed||!a.transferAllowed||a.id!=startedId||data.remaining()!=960)return
                val b=ByteArray(960);data.get(b)
                if(a.nativeAudio.offer(b)){a.lastNativeRxMs=SystemClock.elapsedRealtime();a.lastGood=System.nanoTime();offered.incrementAndGet()}else a.outputDrops++
            }
        }
        s.setConnectionLostTimeout(5);server=s;s.start()
        timer=Executors.newSingleThreadScheduledExecutor().also{it.scheduleAtFixedRate({runCatching{pump()}},0,10,TimeUnit.MILLISECONDS)}
    }
    private fun pump(){
        val a=KolBrowserBus.session
        val p=peer
        if(a==null){
            if(startedId.isNotEmpty()){if(p?.isOpen==true)p.send(JSONObject().put("type","stop").put("id",startedId).toString());startedId=""}
            return
        }
        if(!isReady()){if(startedId==a.id)KolBrowserBus.finish(a);return}
        if(!a.answered||!a.disclosurePlayed||p==null)return
        if(startedId!=a.id){
            if(startedId.isNotEmpty())p.send(JSONObject().put("type","stop").put("id",startedId).toString())
            a.input.clear();a.nativeAudio.clear();a.transferAllowed=true;a.micReady=true;a.micInMs=a.elapsed();a.voiceClickInMs=a.elapsed();a.pageInMs=a.elapsed()
            startedId=a.id
            p.send(JSONObject().put("type","start").put("id",a.id).put("prompt",a.remoteConfig.openingPrompt).toString())
            a.browserDetail="Firefox • ses aktarımı başladı"
        }
        if(a.lastNativeRxMs>0&&a.lastNativeCallerMs>0&&!a.voiceReady){a.voiceReady=true;a.connectedInMs=a.elapsed()}
        while(a.input.size>6){if(a.input.poll()!=null)a.inputDrops++}
        repeat(2){val frame=a.input.poll()?:return@repeat;if(p.hasBufferedData())a.inputDrops++ else p.send(frame)}
    }
    @Synchronized fun stop(){timer?.shutdownNow();timer=null;runCatching{server?.stop(500)};server=null;peer=null;voice=false;startedId="";status="Köprü kapalı"}
}
