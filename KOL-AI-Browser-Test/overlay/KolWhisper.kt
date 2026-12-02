package io.github.sparkcyf.voicesipagent.app

import android.content.Context
import android.os.SystemClock
import java.io.File
import java.util.Locale
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

internal object KolWhisper {
    val available=runCatching{System.loadLibrary("kolstt");true}.getOrDefault(false)
    external fun open(path:String):Long
    external fun decode(handle:Long,audio:ShortArray):ByteArray?
    external fun release(handle:Long)
    fun model(ctx:Context)=File(ctx.filesDir,"kol-whisper.bin")
}

// In-memory, independent channel taps. No audio files, network calls or media-thread inference.
internal class KolLocalSpeech(ctx:Context,private val session:KolBrowserBus.Session):AutoCloseable {
    private val model=KolWhisper.model(ctx)
    private val worker=ThreadPoolExecutor(1,1,0L,TimeUnit.MILLISECONDS,ArrayBlockingQueue<Runnable>(2))
    @Volatile private var stopped=false
    @Volatile private var handle=0L
    @Volatile private var failure=false
    @Volatile var status="Yerel STT: model bekleniyor"
        private set
    private class Channel {val data=ShortArray(480*600);var size=0;var quiet=0;var voiced=0}
    private val caller=Channel()
    private val assistant=Channel()
    private var lastSpeech=0L
    private var callerEpoch=0L
    private var assistantEpoch=0L
    private var farewellAt=0L
    private val summaries=ArrayDeque<String>()
    private val enabled=session.remoteConfig.localStt&&KolWhisper.available&&model.isFile
    init{
        if(!session.remoteConfig.localStt)status="Yerel STT: uzaktan kapalı"
        else if(!KolWhisper.available)status="Yerel STT: native kütüphane yok"
        else if(enabled)worker.execute{
            val h=runCatching{KolWhisper.open(model.absolutePath)}.getOrDefault(0L)
            handle=h
            status=if(h!=0L)"Yerel STT: hazır" else "Yerel STT: model açılamadı"
        }
    }
    @Synchronized fun tap(frame:ShortArray,isAssistant:Boolean){
        if(stopped||handle==0L||failure)return
        val samples=KolPcm.resample(frame,480)
        var peak=0
        for(v in samples)peak=maxOf(peak,kotlin.math.abs(v.toInt()))
        val threshold=(if(isAssistant)session.remoteConfig.remoteSpeechThreshold else session.remoteConfig.callerSpeechThreshold)*32768/1000
        val ch=if(isAssistant)assistant else caller
        if(peak>threshold){
            lastSpeech=SystemClock.elapsedRealtime()
            if(isAssistant)assistantEpoch++ else callerEpoch++
            farewellAt=0L
            ch.quiet=0;ch.voiced++
        }else if(ch.size>0)ch.quiet++
        if(ch.size==0&&peak<=threshold)return
        if(ch.size+480<=ch.data.size){samples.copyInto(ch.data,ch.size);ch.size+=480}
        if(ch.quiet>=30||ch.size==ch.data.size){
            val size=ch.size
            val useful=ch.voiced>=12
            val segment=if(useful)KolPcm.resample(ch.data.copyOf(size),size*2/3) else null
            ch.size=0;ch.quiet=0;ch.voiced=0
            if(segment!=null){
                val c=callerEpoch;val a=assistantEpoch
                try{worker.execute{recognize(segment,isAssistant,c,a)}}catch(_:java.util.concurrent.RejectedExecutionException){
                    failure=true;farewellAt=0L;status="Yerel STT: işlem yetişemedi • otomatik kapanış kapalı"
                }
            }
        }
    }
    private fun norm(t:String)=t.lowercase(Locale.ROOT).replace(Regex("[^\\p{L}\\p{N}]+")," ").trim()
    private fun recognize(audio:ShortArray,isAssistant:Boolean,c:Long,a:Long){
        if(stopped||handle==0L||failure)return
        val raw=runCatching{KolWhisper.decode(handle,audio)?.toString(Charsets.UTF_8)}.getOrNull()?:return
        val prob=raw.substringBefore('\n').toDoubleOrNull()?:return
        val spoken=raw.substringAfter('\n',"").trim().take(1500)
        if(spoken.isBlank())return
        synchronized(this){
            if(stopped||failure)return
            if(prob>=0.65){
                summaries.addLast((if(isAssistant)"AI: " else "Müşteri: ")+spoken)
                while(summaries.size>12)summaries.removeFirst()
            }
            val t=norm(spoken)
            if(isAssistant&&session.remoteConfig.autoEnd&&prob>=session.remoteConfig.sttConfidencePercent/100.0&&c==callerEpoch&&a==assistantEpoch&&
                session.remoteConfig.endPhrases.any{val end=norm(it);t==end||t.endsWith(" "+end)}){
                farewellAt=SystemClock.elapsedRealtime()
                status="Yerel STT: veda algılandı"
            }
        }
    }
    @Synchronized fun shouldEnd():Boolean=!stopped&&!failure&&farewellAt>0L&&SystemClock.elapsedRealtime()-maxOf(lastSpeech,farewellAt)>=session.remoteConfig.endQuietMs
    @Synchronized fun draft():String=summaries.joinToString("\n").takeLast(6000)
    override fun close(){
        synchronized(this){if(stopped)return;stopped=true;worker.queue.clear()}
        worker.execute{val h=handle;handle=0L;if(h!=0L)runCatching{KolWhisper.release(h)}}
        worker.shutdown()
    }
}
