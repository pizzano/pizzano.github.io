package io.github.sparkcyf.voicesipagent.app

import android.content.Context
import android.media.AudioRecord
import android.media.AudioFormat
import android.media.MediaRecorder
import java.io.File
import java.io.ByteArrayOutputStream
import kotlin.math.PI
import kotlin.math.cos

// Local-only prerecorded announcement. No caller audio is stored or sent during this stage.
internal object KolConsentAudio {
    private fun file(ctx:Context)=File(ctx.filesDir,"kol-consent-24k.pcm")
    fun load(ctx:Context):ByteArray=runCatching {
        val f=file(ctx)
        if(f.length() in 48000L..576000L && f.length()%960L==0L) f.readBytes() else ByteArray(0)
    }.getOrDefault(ByteArray(0))
    fun available(ctx:Context)=load(ctx).isNotEmpty()
    // A recording made by the operator, never an active telephone conversation.
    fun record(ctx:Context,done:(Boolean)->Unit){
        Thread {
            var rec:AudioRecord?=null
            var ok=false
            try{
                val min=AudioRecord.getMinBufferSize(24000,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT)
                check(min>0)
                val recorder=AudioRecord(MediaRecorder.AudioSource.MIC,24000,AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,maxOf(min,3840))
                rec=recorder
                check(recorder.state==AudioRecord.STATE_INITIALIZED)
                recorder.startRecording()
                val data=ByteArrayOutputStream()
                val samples=ShortArray(480)
                // Record six seconds, padded to complete 20ms frames.
                repeat(300){
                    var offset=0
                    while(offset<480){
                        val n=recorder.read(samples,offset,480-offset)
                        check(n>0);offset+=n
                    }
                    data.write(KolPcm.encode(samples))
                }
                val target=file(ctx)
                val temp=File(ctx.filesDir,"kol-consent-24k.tmp")
                temp.writeBytes(data.toByteArray())
                check(temp.renameTo(target))
                ok=true
            }catch(_:Exception){}finally{
                runCatching{rec?.stop()};runCatching{rec?.release()}
                done(ok)
            }
        }.start()
    }
}

// Detect ONLY a sustained DTMF 1 (697 + 1209 Hz) on local incoming PCM.
// This is a conservative audio detector, not speech recognition.
internal class KolConsentTone {
    private var hits=0
    private fun power(frame:ShortArray,hz:Int):Double{
        val k=2*cos(2*PI*hz/24000.0)
        var q1=0.0;var q2=0.0
        for(x in frame){val q0=x.toDouble()+k*q1-q2;q2=q1;q1=q0}
        return q1*q1+q2*q2-k*q1*q2
    }
    fun accept(raw:ShortArray):Boolean {
        val f=KolPcm.resample(raw,480)
        val energy=f.sumOf{it.toDouble()*it}
        val lo=power(f,697);val hi=power(f,1209)
        val otherLow=maxOf(power(f,770),power(f,852),power(f,941))
        val otherHigh=maxOf(power(f,1336),power(f,1477),power(f,1633))
        val match=energy>480*180.0*180 && lo>otherLow*4 && hi>otherHigh*4 &&
            lo>hi*0.10 && hi>lo*0.10 && (lo+hi)>energy*100
        hits=if(match)hits+1 else 0
        return hits>=4
    }
}
