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
import kotlin.math.PI
import kotlin.math.sin

// Calls are answered locally first. No caller PCM goes to a web page before the local disclosure is played.
internal object KolBrowserBus {
    val localOnly = true
    private val observers=java.util.concurrent.CopyOnWriteArrayList<()->Unit>()
    fun observe(listener:()->Unit){observers.add(listener)}
    fun unobserve(listener:()->Unit){observers.remove(listener)}
    fun changed(){observers.forEach{runCatching{it()}}}
    @Volatile var digital=true
        private set
    @Synchronized fun selectDigital(value:Boolean){disarm();pageVerified=false;digital=value}
    class Session(number:String="") {
        // Store only the network-provided caller number, never a guessed number from AI.
        val callerNumber=number.trim().take(64).takeIf{it.matches(Regex("[+0-9][0-9 ()-]{2,63}"))}?.filter{it.isDigit()||it=='+'}.orEmpty()
        val receivedAtMillis=System.currentTimeMillis()
        val id=UUID.randomUUID().toString()
        val startedAt=System.nanoTime()
        @Volatile var connectedInMs=0L
        @Volatile var firstMediaInMs=0L
        @Volatile var greetingSubmitted=false
        @Volatile var greetingInMs=0L
        @Volatile var greetingDetail="Karşılama bekleniyor"
        @Volatile var answeredInMs=0L
        @Volatile var pageInMs=0L
        @Volatile var disclosureInMs=0L
        @Volatile var voiceClickInMs=0L
        @Volatile var micInMs=0L
        @Volatile var warm=false
        fun elapsed()=(System.nanoTime()-startedAt)/1_000_000L
        fun timings()="İlk ses: ${firstMediaInMs}ms • Cevap: ${answeredInMs}ms • Sayfa: ${pageInMs}ms • Bilgi: ${disclosureInMs}ms • Voice: ${voiceClickInMs}ms • Mic: ${micInMs}ms • Prompt: ${greetingInMs}ms • Çift yön: ${connectedInMs}ms"
        @Volatile var browserDetail="Arama algılandı"
        @Volatile var answered=false
        @Volatile var transferAllowed=false
        @Volatile var disclosurePlayed=false
        @Volatile var micReady=false
        @Volatile var voiceReady=false
        val input=ArrayBlockingQueue<ByteArray>(24)
        val output=ArrayBlockingQueue<ByteArray>(48)
        val nativeAudio=KolNativeRing()
        @Volatile var inputSignal:(()->Unit)?=null
        @Volatile var inputDrops=0L
        @Volatile var outputUnderruns=0L
        @Volatile var outputDrops=0L
        @Volatile var browserDrops=0L
        @Volatile var targetBufferFrames=12
        @Volatile var autoEndRequested=false
        @Volatile var farewellArmed=false
        @Volatile var farewellArmedAt=0L
        @Volatile var farewellCallerBaseline=0L
        @Volatile var autoEndCheckedAt=0L
        @Volatile var lastCallerSpeechMs=0L
        @Volatile var lastNativeRxMs=0L
        @Volatile var lastNativeTxMs=0L
        @Volatile var lastNativeCallerMs=0L
        @Volatile var liveDraft=""
        @Volatile var lastPlayedSpeechMs=0L
        @Volatile var outputReadySinceMs=0L
        @Volatile var summaryUiReady=false
        @Volatile var mediaEnded=false
        @Volatile var remoteConfig=KolExtensionConfig.Config()
        @Volatile var audioOptions=KolAudioPolicy.Options()
        @Volatile var diagnostic:KolAudioDiagnostic.Capture?=null
        @Volatile var lastGood=System.nanoTime()
    }
    @Volatile var pageVerified=false
        private set
    @Volatile var lastUnderruns=0L
        private set
    @Volatile var lastDrops=0L
        private set
    @Volatile var lastConnectionMs=0L
        private set
    @Volatile var pendingDraft=""
    @Volatile var lastFinishedId:String?=null
    @Volatile var homeReturnSerial=0L
    @Volatile var summarySessionId:String?=null
        private set
    @Volatile var summaryStatus="Sipariş özeti bekleniyor"
    @Synchronized fun publishSummary(s:Session,order:String,message:String){if(lastFinishedId==s.id){pendingDraft=order;summaryStatus=message}}
    @Synchronized fun releaseSummary(id:String){if(summarySessionId==id){summarySessionId=null;status=if(enabled)"Yeni arama bekleniyor" else "Otomatik cevaplama kapalı"}}
    @Volatile var lastGreeting="Henüz denenmedi"
        private set
    @Volatile var lastTimings="Henüz arama ölçülmedi"
        private set
    @Volatile var status="Otomatik cevaplama kapalı"
    @Volatile private var enabled=false
    @Volatile var session:Session?=null
        private set
    @Synchronized fun verified(ok:Boolean){pageVerified=ok}
    @Synchronized fun arm():Boolean{
        if(!digital||session!=null)return false
        if(enabled)return true;enabled=true;status="Gelen aramalar bekleniyor";changed();return true
    }
    @Synchronized fun ready():Boolean=enabled||session!=null
    @Synchronized fun begin(number:String):Session?{
        if(!enabled||session!=null||!digital)return null
        if(summarySessionId!=null){summarySessionId=null;summaryStatus="Önceki özet yeni arama nedeniyle durduruldu • mevcut taslak kontrol edilmeli"}
        return Session(number).also{session=it;status="Gelen arama • 300 ms sonra cevaplanacak";changed()}
    }
    @Synchronized fun finish(s:Session){
        if(session===s){
            s.diagnostic?.let{KolAudioDiagnostic.publish(it)}
            s.nativeAudio.close()
            lastFinishedId=s.id
            lastUnderruns=s.outputUnderruns;lastDrops=s.outputDrops+s.browserDrops
            lastConnectionMs=s.connectedInMs
            lastGreeting=s.greetingDetail
            lastTimings=(if(s.warm)"Ön yükleme • " else "Normal yükleme • ")+s.timings()
            s.transferAllowed=false;s.micReady=false;s.voiceReady=false;s.input.clear();s.output.clear()
            session=null;status=if(enabled)"Yeni arama bekleniyor" else "Otomatik cevaplama kapalı";changed()
        }
    }
    @Synchronized fun disarm(){
        enabled=false;summarySessionId=null
        session?.let{it.diagnostic?.let{d->KolAudioDiagnostic.publish(d)};it.nativeAudio.close();it.transferAllowed=false;it.micReady=false;it.voiceReady=false;it.input.clear();it.output.clear()}
        session=null;status="Otomatik cevaplama kapalı";changed()
    }
}

internal class KolBrowserEndpoint(private val pcm:PcmFormat,private val app:Context):CallEndpoint,AutoCloseable {
    override val name="kol-manual-browser"
    private val timer=Executors.newSingleThreadScheduledExecutor()
    @Volatile private var closed=false
    @Volatile private var active:Leg?=null
    private val main=Handler(Looper.getMainLooper())
    private val disclosure=KolConsentAudio.load(app)
    private val disclosureReady=disclosure.isNotEmpty()
    override val status get()=EndpointStatus(!closed&&disclosureReady&&KolBrowserBus.ready(),"Manual browser transfer")
    override fun setIncomingCallHandler(handler:IncomingCallHandler?){}
    override fun addStatusListener(listener:EndpointStatusListener){}
    override fun removeStatusListener(listener:EndpointStatusListener){}
    @Synchronized override fun dial(target:String,caller:Party,line:Int?):CallLeg {
        val s=if(closed||!disclosureReady||active?.state?.let{it!=LegState.ENDED}==true)null else KolBrowserBus.begin(caller.number.orEmpty())
        val leg=Leg(UUID.randomUUID().toString(),target,s)
        if(s==null){leg.hangup(HangupCause.UNAVAILABLE);return leg}
        s.remoteConfig=KolExtensionConfig.get(app).copy(localStt=false,localHistory=false,summaryEnabled=false,printEnabled=false,smsEnabled=false)
        s.audioOptions=KolAudioPolicy.resolve(app,s.remoteConfig)
        s.diagnostic=KolAudioDiagnostic.claim(s.callerNumber)?:KolAudioDiagnostic.Capture(false)
        active=leg;leg.start();return leg
    }
    @Synchronized override fun close(){closed=true;active?.hangup(HangupCause.NORMAL);timer.shutdownNow()}
    private inner class Leg(id:String,target:String,private val s:KolBrowserBus.Session?):
        AbstractCallLeg(id,"kol-manual-browser",LegDirection.OUTBOUND,Party(target),target) {
        private val ended=AtomicBoolean(false)
        private var disclosureFrame=0
        private var initialToneFrame=0
        private var initialSilenceFrame=0
        private var waitingFrame=0
        private var ringbackFinished=false
        private var outputPrimed=false
        private var consecutiveUnderruns=0
        private var targetFrames=12
        private var targetInitialized=false
        private var lastUnderAt=0L
        private var stableFrames=0
        private var lastGoodPacket:ShortArray?=null
        private var fadeIn=false
        private var previousTail=0
        private val waitTone=ShortArray(24000){i->
            val envelope=minOf(1.0,i/240.0,(23999-i)/240.0)
            (sin(2*PI*425*i/24000.0)*2400*envelope).toInt().toShort()
        }
        private val port=object:MediaPort{
            override val format=pcm
            override val isClockSource=false
            override fun setClockListener(listener:FrameClockListener?){}
            override fun writeFrame(frame:ShortArray){
                if(!ended.get())s?.takeIf{it.disclosurePlayed&&it.transferAllowed&&it.micReady}?.let{call->call.lastNativeCallerMs=android.os.SystemClock.elapsedRealtime();if(frame.any{sample->kotlin.math.abs(sample.toInt())>call.remoteConfig.callerSpeechThreshold*32})call.lastCallerSpeechMs=android.os.SystemClock.elapsedRealtime();val packet=KolPcm.encode(frame);if(!call.input.offer(packet)){call.input.poll();call.inputDrops++;call.input.offer(packet)};call.diagnostic?.callerInput(call.input.size,call.inputDrops);call.inputSignal?.invoke()}
            }
            override fun readFrame():ShortArray{
                s?.lastNativeTxMs=android.os.SystemClock.elapsedRealtime()
                val frame=readFrameInternal()
                s?.let{it.diagnostic?.output(frame,it.nativeAudio.size(),it.outputUnderruns)}
                return frame
            }
            private fun readFrameInternal():ShortArray{
                val session=s?:return pcm.silence()
                if(ended.get())return pcm.silence()
                if(session.firstMediaInMs==0L)session.firstMediaInMs=session.elapsed()
                // Start the local ring immediately on the first available telephone PCM frame.
                // Play the complete disclosure before transferring caller audio to ChatGPT.
                if(initialSilenceFrame<session.remoteConfig.initialSilenceFrames){initialSilenceFrame++;return pcm.silence()}
                if(initialToneFrame<session.remoteConfig.initialRingFrames){
                    val offset=initialToneFrame++*480
                    val first=waitTone.copyOfRange(offset,offset+480)
                    for(i in first.indices){
                        val left=session.remoteConfig.initialRingFrames*480-offset-i
                        first[i]=(first[i]*minOf(1.0,left/240.0)).toInt().toShort()
                    }
                    return KolPcm.resample(first,pcm.frameSamples)
                }
                if(!session.disclosurePlayed){
                    val offset=disclosureFrame*KolPcm.BYTES
                    disclosureFrame++
                    if(offset<disclosure.size)return KolPcm.decode(disclosure.copyOfRange(offset,minOf(offset+KolPcm.BYTES,disclosure.size)).copyOf(KolPcm.BYTES),pcm.frameSamples)
                    session.disclosureInMs=session.elapsed()
                    session.disclosurePlayed=true;KolBrowserBus.changed()
                }
                if(session.transferAllowed&&session.voiceReady){
                    // Keep initial ringback until the browser output has a playable buffer.
                    // A single short gap should not discard already queued audio.
                    if(!outputPrimed){
                        if(!targetInitialized){targetFrames=session.audioOptions.frames.coerceIn(10,20);targetInitialized=true}
                        session.targetBufferFrames=targetFrames
                        if(session.nativeAudio.size()<targetFrames){
                            if(!ringbackFinished){val f=waitingFrame;waitingFrame=(waitingFrame+1)%250;if(f<50)return KolPcm.resample(waitTone.copyOfRange(f*480,f*480+480),pcm.frameSamples)}
                            return pcm.silence()
                        }
                        outputPrimed=true
                    }
                    val packet=session.nativeAudio.read(targetFrames)
                    if(packet==null){
                        session.outputUnderruns++;consecutiveUnderruns++;session.outputReadySinceMs=0L
                        stableFrames=0
                        val now=android.os.SystemClock.elapsedRealtime()
                        if(consecutiveUnderruns>=2){outputPrimed=false;if(now-lastUnderAt>1000L||lastUnderAt==0L){targetFrames=minOf(20,targetFrames+2);lastUnderAt=now};session.targetBufferFrames=targetFrames}
                        fadeIn=true
                        val old=lastGoodPacket
                        val tail=previousTail;previousTail=0
                        return ShortArray(pcm.frameSamples){i->val fade=1.0-i.toDouble()/pcm.frameSamples;val v=if(old!=null&&consecutiveUnderruns==1){val blend=minOf(1.0,i/32.0);tail*(1-blend)+old[i]*blend}else tail.toDouble();(v*fade).toInt().coerceIn(-32768,32767).toShort()}
                    }
                    consecutiveUnderruns=0;ringbackFinished=true
                    if(++stableFrames>=1500){stableFrames=0;val floor=session.audioOptions.frames.coerceIn(10,20);if(targetFrames>floor){targetFrames--;session.targetBufferFrames=targetFrames}}
                    if(session.outputReadySinceMs==0L)session.outputReadySinceMs=android.os.SystemClock.elapsedRealtime()
                    val out=KolPcm.resample(packet,pcm.frameSamples)
                    val gain=session.audioOptions.gain
                    if(gain!=100)for(i in out.indices)out[i]=(out[i].toInt()*gain/100).coerceIn(-32768,32767).toShort()
                    if(fadeIn){for(i in 0 until minOf(64,out.size))out[i]=(out[i].toInt()*i/64).toShort();fadeIn=false}
                    previousTail=out.lastOrNull()?.toInt()?:0
                    lastGoodPacket=out.copyOf()
                    if(out.any{kotlin.math.abs(it.toInt())>session.remoteConfig.remoteSpeechThreshold*32})session.lastPlayedSpeechMs=android.os.SystemClock.elapsedRealtime()
                    return out
                }
                // Local 425 Hz ringback: one second on, four seconds off (Norwegian ringback).
                // Permanently stop it for this call on the first ready duplex frame.
                if(ringbackFinished)return pcm.silence()
                val f=waitingFrame
                waitingFrame=(waitingFrame+1)%250
                if(f<50){
                    val offset=f*480
                    return KolPcm.resample(waitTone.copyOfRange(offset,offset+480),pcm.frameSamples)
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
                    if(now-started>=TimeUnit.MILLISECONDS.toNanos(300)){
                        s.lastGood=now
                        if(transition(LegState.CONNECTED)){
                            s.answeredInMs=s.elapsed()
                            s.answered=true;KolBrowserBus.changed()
                            s.browserDetail="Arama cevaplandı • hazır Voice kullanılıyor"
                            KolBrowserBus.status="Arama açık • ChatGPT bağlantısı bekleniyor"
                            publishMedia(port)
                            main.post{
                                val callSession=s ?: return@post
                                if(KolBrowserBus.session!==callSession||!callSession.answered)return@post
                                if(app.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked==true){
                                    callSession.browserDetail="Telefon kilitli • kilidi aç ve ChatGPT düğmesine bas"
                                    return@post
                                }
                                if(KolSingleScreenHost.attached)return@post
                                runCatching{app.startActivity(Intent(app,KolCallBrowserActivity::class.java)
                                    .putExtra("session_id",callSession.id)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))}
                                    .onFailure{callSession.browserDetail="ChatGPT otomatik açılamadı • elle aç"}
                            }
                        }
                    }
                }else if(!s.transferAllowed||!s.voiceReady){
                    if(now-started>TimeUnit.SECONDS.toNanos(35)){s.browserDetail="PCM bağlantısı kurulamadı • arama kapatılıyor";hangup(HangupCause.NORMAL)}
                }else if(s.remoteConfig.autoEnd&&s.autoEndRequested&&s.farewellArmed&&s.autoEndCheckedAt>0L&&android.os.SystemClock.elapsedRealtime()-s.autoEndCheckedAt<1500L&&s.lastPlayedSpeechMs>0L&&s.lastCallerSpeechMs<=s.farewellCallerBaseline&&android.os.SystemClock.elapsedRealtime()-maxOf(s.farewellArmedAt,s.lastPlayedSpeechMs,s.lastCallerSpeechMs)>=s.remoteConfig.endQuietMs){
                    s.diagnostic?.closing("Veda doğrulandı • telefon kapatılıyor",true)
                    hangup(HangupCause.NORMAL)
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
            s?.let{call->
                call.mediaEnded=true

            }
        }
    }
}
