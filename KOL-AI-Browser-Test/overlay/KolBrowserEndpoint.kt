package io.github.sparkcyf.voicesipagent.app

import android.content.Context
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
    class Session {
        val id=UUID.randomUUID().toString()
        @Volatile var browserDetail="Arama beklemede • ChatGPT'yi elle aç"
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
        return Session().also{session=it;status="Gelen arama • 2 saniye sonra cevaplanacak"}
    }
    @Synchronized fun finish(s:Session){
        if(session===s){
            s.transferAllowed=false;s.micReady=false;s.voiceReady=false;s.input.clear();s.output.clear()
            session=null;status=if(enabled)"Yeni arama bekleniyor" else "Otomatik cevaplama kapalı"
        }
    }
    @Synchronized fun disarm(){
        enabled=false
        session?.let{it.transferAllowed=false;it.micReady=false;it.voiceReady=false;it.input.clear();it.output.clear()}
        session=null;status="Otomatik cevaplama kapalı"
    }
}

internal class KolBrowserEndpoint(private val pcm:PcmFormat,private val app:Context):CallEndpoint,AutoCloseable {
    override val name="kol-manual-browser"
    private val timer=Executors.newSingleThreadScheduledExecutor()
    @Volatile private var closed=false
    @Volatile private var active:Leg?=null
    private val greeting=runCatching{app.assets.open("kol-waiting.pcm").use{it.readBytes()}}.getOrDefault(ByteArray(0))
    private val greetingReady=greeting.isNotEmpty()&&greeting.size%KolPcm.BYTES==0
    override val status get()=EndpointStatus(!closed&&greetingReady&&KolBrowserBus.ready(),"Manual browser transfer")
    override fun setIncomingCallHandler(handler:IncomingCallHandler?){}
    override fun addStatusListener(listener:EndpointStatusListener){}
    override fun removeStatusListener(listener:EndpointStatusListener){}
    @Synchronized override fun dial(target:String,caller:Party,line:Int?):CallLeg {
        val s=if(closed||!greetingReady||active?.state?.let{it!=LegState.ENDED}==true)null else KolBrowserBus.begin(caller.number.orEmpty())
        val leg=Leg(UUID.randomUUID().toString(),target,s)
        if(s==null){leg.hangup(HangupCause.UNAVAILABLE);return leg}
        active=leg;leg.start();return leg
    }
    @Synchronized override fun close(){closed=true;active?.hangup(HangupCause.NORMAL);timer.shutdownNow()}
    private inner class Leg(id:String,target:String,private val s:KolBrowserBus.Session?):
        AbstractCallLeg(id,"kol-manual-browser",LegDirection.OUTBOUND,Party(target),target) {
        private val ended=AtomicBoolean(false)
        private var waitingFrame=0
        private val greetingFrames=greeting.size/KolPcm.BYTES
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
                // Play the local Norwegian waiting/consent message, with a 12-second pause between repetitions.
                val i=waitingFrame
                waitingFrame=(waitingFrame+1)%(greetingFrames+600)
                if(i>=greetingFrames)return pcm.silence()
                val offset=i*KolPcm.BYTES
                return KolPcm.decode(greeting.copyOfRange(offset,offset+KolPcm.BYTES),pcm.frameSamples)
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
                            s.browserDetail="Arama cevaplandı • ChatGPT'yi elle aç"
                            KolBrowserBus.status="Arama açık • ChatGPT bağlantısı bekleniyor"
                            publishMedia(port)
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
