package io.github.sparkcyf.voicesipagent.app

import android.content.Context
import android.media.AudioRecord
import android.media.AudioFormat
import android.media.MediaRecorder
import java.io.File
import java.io.ByteArrayOutputStream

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

