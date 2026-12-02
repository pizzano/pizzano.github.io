package io.github.sparkcyf.voicesipagent.app

import io.github.sparkcyf.voicesipagent.voice.*
import java.util.UUID
import android.content.Context
import android.content.Intent
import android.app.KeyguardManager
import android.os.Handler
import android.os.Looper
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

// No remote WebView, network, order processing, microphone or recording in this test path.
internal object KolBrowserBus {
    val localOnly = true // disables legacy SIP, not the explicitly armed WebView microphone
    @Volatile var digital=false
        private set
    @Synchronized fun selectDigital(value:Boolean){disarm();pageVerified=false;digital=value}
    class Session {
        val id=UUID.randomUUID().toString()
        @Volatile var browserDetail="ChatGPT ekranı açılıyor"
        val input=ArrayBlockingQueue<ByteArray>(8)
        val output=ArrayBlockingQueue<ByteArray>(8)
        @Volatile var lastGood=System.nanoTime()
        @Volatile var voiceReady=false
    }
    @Volatile var pageVerified=false
        private set
    @Volatile var status="Yerel ses testi gerekli"
    @Volatile private var allowed:String?=null
    private var armedUntil=0L
    @Volatile var session:Session?=null
        private set
    @Synchronized fun verified(ok:Boolean){pageVerified=ok;if(!digital){if(!ok){allowed=null;session=null};status=if(ok)"Yerel PCM testi başarılı" else "PCM hazır değil"}}
    @Synchronized fun arm(number:String):Boolean {
        if((!digital&&!pageVerified)||session!=null)return false
        allowed=KolPcm.tester(number)?:return false
        armedUntil=System.nanoTime()+TimeUnit.SECONDS.toNanos(90)
        status="Bir kişisel test araması için hazır";return true
    }
    @Synchronized fun ready():Boolean {
        if(allowed!=null&&System.nanoTime()>armedUntil){allowed=null;status="Test süresi doldu"}
        return (digital||pageVerified)&&(allowed!=null||session!=null)
    }
    @Synchronized fun begin(number:String):Session? {
        val n=KolPcm.tester(number)?:return null
        if(!ready()||session!=null||allowed!=n)return null
        allowed=null
        return Session().also{session=it;status=if(digital)"ChatGPT ses kanalı hazırlanıyor" else "Yerel tarayıcı PCM echo testi"}
    }
    @Synchronized fun finish(s:Session){if(session===s){session=null;status="Arama sonlandı • "+s.browserDetail}}
    @Synchronized fun disarm(){allowed=null;session=null;status="Test kapalı"}
}
internal class KolBrowserEndpoint(private val pcm:PcmFormat,private val app:Context):CallEndpoint,AutoCloseable {
    private val main=Handler(Looper.getMainLooper())
    override val name="kol-local-browser-test"
    private val timer=Executors.newSingleThreadScheduledExecutor()
    @Volatile private var closed=false
    @Volatile private var active:Leg?=null
    override val status get()=EndpointStatus(!closed&&KolBrowserBus.ready(),"Local browser diagnostic")
    override fun setIncomingCallHandler(handler:IncomingCallHandler?){}
    override fun addStatusListener(listener:EndpointStatusListener){}
    override fun removeStatusListener(listener:EndpointStatusListener){}
    @Synchronized override fun dial(target:String,caller:Party,line:Int?):CallLeg {
        val s=if(closed||active?.state?.let{it!=LegState.ENDED}==true)null else KolBrowserBus.begin(caller.number.orEmpty())
        val leg=Leg(UUID.randomUUID().toString(),target,s)
        if(s==null){leg.hangup(HangupCause.UNAVAILABLE);return leg}
        active=leg;leg.start()
        if(KolBrowserBus.digital){
            main.post{
                if(KolBrowserBus.session!==s)return@post
                if(app.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked==true){
                    s.browserDetail="Telefon kilitli; ekranın kilidini aç"
                    return@post
                }
                runCatching{
                    app.startActivity(Intent(app,KolCallBrowserActivity::class.java)
                        .putExtra("session_id",s.id)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
                }.onFailure{s.browserDetail="Tarayıcı açılamadı: "+it.javaClass.simpleName}
            }
        }
        return leg
    }
    @Synchronized override fun close(){closed=true;active?.hangup(HangupCause.NORMAL);timer.shutdownNow()}
    private inner class Leg(id:String,target:String,private val s:KolBrowserBus.Session?):
        AbstractCallLeg(id,"kol-local-browser-test",LegDirection.OUTBOUND,Party(target),target) {
        private val ended=AtomicBoolean(false)
        private val port=object:MediaPort{
            override val format=pcm
            override val isClockSource=false
            override fun setClockListener(listener:FrameClockListener?){}
            override fun writeFrame(frame:ShortArray){if(!ended.get())s?.let{KolPcm.offer(it.input,KolPcm.encode(frame))}}
            override fun readFrame():ShortArray=s?.output?.poll()?.let{KolPcm.decode(it,pcm.frameSamples)}?:pcm.silence()
        }
        private var watchdog:java.util.concurrent.ScheduledFuture<*>?=null
        fun start(){
            transition(LegState.RINGING)
            val started=System.nanoTime()
            val digital=KolBrowserBus.digital
            if(!digital&&transition(LegState.CONNECTED))publishMedia(port)
            watchdog=timer.scheduleAtFixedRate({
                val now=System.nanoTime()
                if(KolBrowserBus.session!==s||s==null){
                    hangup(HangupCause.NORMAL)
                }else if(state==LegState.RINGING){
                    // Wait at least two seconds after the inbound bridge starts; never answer before both media paths are ready.
                    if(s.voiceReady && now-started>=TimeUnit.SECONDS.toNanos(2)){
                        s.lastGood=now
                        if(transition(LegState.CONNECTED))publishMedia(port)
                    }else if(now-started>TimeUnit.SECONDS.toNanos(20))hangup(HangupCause.UNAVAILABLE)
                }else if(now-s.lastGood>TimeUnit.SECONDS.toNanos(5)||now-started>TimeUnit.SECONDS.toNanos(80)){
                    hangup(HangupCause.NORMAL)
                }
            },100,100,TimeUnit.MILLISECONDS)
        }
        override fun ring(){}
        override fun answer(){}
        override fun sendDtmf(digit:Char,durationMs:Int){}
        override fun hangup(cause:HangupCause){
            if(!ended.compareAndSet(false,true))return
            watchdog?.cancel(false);s?.let{KolBrowserBus.finish(it);it.input.clear();it.output.clear()}
            transition(LegState.ENDED,cause)
        }
    }
}
