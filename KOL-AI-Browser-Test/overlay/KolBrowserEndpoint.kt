package io.github.sparkcyf.voicesipagent.app

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.app.KeyguardManager
import io.github.sparkcyf.voicesipagent.voice.*
import java.util.UUID
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

// Calls are answered locally first. No caller PCM goes to a web page until the operator explicitly enables transfer.
internal object KolBrowserBus {
    val localOnly = true
    @Volatile var digital=true
        private set
    @Synchronized fun selectDigital(value:Boolean){disarm();pageVerified=false;digital=value}
    class Session(val callerKey:String?,val preapproved:Boolean) {
        val id=UUID.randomUUID().toString()
        @Volatile var browserDetail="Arama algılandı"
        @Volatile var answered=false
        @Volatile var transferAllowed=false
        @Volatile var micReady=false
        @Volatile var voiceReady=false
        val input=ArrayBlockingQueue<ByteArray>(8)
        val output=ArrayBlockingQueue<ByteArray>(8)
        @Volatile var lastGood=System.nanoTime()
    }
    @Volatile var pageVerified=false
        private set
    @Volatile var status="Otomatik cevaplama kapalı"
    @Volatile private var enabled=false
    private var nextApproved:String?=null
    private var nextApprovedUntil=0L
    @Synchronized fun approveNext(s:Session){
        if(session!==s||!s.transferAllowed||s.callerKey==null)return
        nextApproved=s.callerKey
        nextApprovedUntil=System.nanoTime()+TimeUnit.MINUTES.toNanos(5)
    }
    @Volatile var session:Session?=null
        private set
    @Synchronized fun verified(ok:Boolean){pageVerified=ok}
    @Synchronized fun arm():Boolean{
        if(!digital||session!=null)return false
        enabled=true;status="Gelen aramalar bekleniyor";return true
    }
    @Synchronized fun ready():Boolean=enabled||session!=null
    @Synchronized fun begin(number:String):Session?{
        if(!enabled||session!=null||!digital)return null
        val key=KolPcm.tester(number)
        val preapproved=key!=null&&key==nextApproved&&System.nanoTime()<nextApprovedUntil
        nextApproved=null;nextApprovedUntil=0L
        return Session(key,preapproved).also{session=it;status="Gelen arama • 2 saniye sonra cevaplanacak"}
    }
    @Synchronized fun finish(s:Session){
        if(session===s){
            s.transferAllowed=false;s.micReady=false;s.voiceReady=false;s.input.clear();s.output.clear()
            session=null;status=if(enabled)"Yeni arama bekleniyor" else "Otomatik cevaplama kapalı"
        }
    }
    @Synchronized fun disarm(){
        enabled=false;nextApproved=null;nextApprovedUntil=0L
        session?.let{it.transferAllowed=false;it.micReady=false;it.voiceReady=false;it.input.clear();it.output.clear()}
        session=null;status="Otomatik cevaplama kapalı"
    }
}

internal class KolBrowserEndpoint(private val pcm:PcmFormat,private val app:Context):CallEndpoint,AutoCloseable {
    override val name="kol-manual-browser"
    private val timer=Executors.newSingleThreadScheduledExecutor()
    @Volatile private var closed=false
    @Volatile private var active:Leg?=null
    private val main=Handler(Looper.getMainLooper())
    override val status get()=EndpointStatus(!closed&&KolBrowserBus.ready(),"Manual browser transfer")
    override fun setIncomingCallHandler(handler:IncomingCallHandler?){}
    override fun addStatusListener(listener:EndpointStatusListener){}
    override fun removeStatusListener(listener:EndpointStatusListener){}
    @Synchronized override fun dial(target:String,caller:Party,line:Int?):CallLeg {
        val s=if(closed||active?.state?.let{it!=LegState.ENDED}==true)null else KolBrowserBus.begin(caller.number.orEmpty())
        val leg=Leg(UUID.randomUUID().toString(),target,s)
        if(s==null){leg.hangup(HangupCause.UNAVAILABLE);return leg}
        active=leg;leg.start();return leg
    }
    @Synchronized override fun close(){closed=true;active?.hangup(HangupCause.NORMAL);timer.shutdownNow()}
    private inner class Leg(id:String,target:String,private val s:KolBrowserBus.Session?):
        AbstractCallLeg(id,"kol-manual-browser",LegDirection.OUTBOUND,Party(target),target) {
        private val ended=AtomicBoolean(false)
        private val port=object:MediaPort{
            override val format=pcm
            override val isClockSource=false
            override fun setClockListener(listener:FrameClockListener?){}
            override fun writeFrame(frame:ShortArray){
                if(!ended.get())s?.takeIf{it.transferAllowed&&it.micReady}?.let{KolPcm.offer(it.input,KolPcm.encode(frame))}
            }
            override fun readFrame():ShortArray{
                val session=s?:return pcm.silence()
                if(ended.get())return pcm.silence()
                if(session.transferAllowed&&session.voiceReady){
                    return session.output.poll()?.let{KolPcm.decode(it,pcm.frameSamples)}?:pcm.silence()
                }
                return pcm.silence()
            }
        }
        private var watchdog:java.util.concurrent.ScheduledFuture<*>?=null
        fun start(){
            transition(LegState.RINGING)
            val started=System.nanoTime()
            watchdog=timer.scheduleAtFixedRate({
                val now=System.nanoTime()
                if(KolBrowserBus.session!==s||s==null){
                    hangup(HangupCause.NORMAL)
                }else if(state==LegState.RINGING){
                    if(now-started>=TimeUnit.SECONDS.toNanos(2)){
                        s.lastGood=now
                        if(transition(LegState.CONNECTED)){
                            s.answered=true
                            s.browserDetail="Arama cevaplandı • ChatGPT açılıyor"
                            KolBrowserBus.status="Arama açık • ChatGPT bağlantısı bekleniyor"
                            publishMedia(port)
                            main.post{
                                val callSession=s ?: return@post
                                if(KolBrowserBus.session!==callSession||!callSession.answered)return@post
                                if(app.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked==true){
                                    callSession.browserDetail="Telefon kilitli • kilidi aç ve ChatGPT düğmesine bas"
                                    return@post
                                }
                                runCatching{app.startActivity(Intent(app,KolCallBrowserActivity::class.java)
                                    .putExtra("session_id",callSession.id)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))}
                                    .onFailure{callSession.browserDetail="ChatGPT otomatik açılamadı • elle aç"}
                            }
                        }
                    }
                }else if(!s.transferAllowed||!s.voiceReady){
                    if(now-started>TimeUnit.SECONDS.toNanos(180))hangup(HangupCause.NORMAL)
                }else if(now-s.lastGood>TimeUnit.SECONDS.toNanos(10)||now-started>TimeUnit.MINUTES.toNanos(10)){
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
