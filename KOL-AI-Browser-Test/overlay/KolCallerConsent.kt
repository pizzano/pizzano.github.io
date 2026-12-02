package io.github.sparkcyf.voicesipagent.app

import android.content.Context
import android.media.AudioRecord
import android.media.AudioFormat
import android.media.MediaRecorder
import java.io.File
import java.io.ByteArrayOutputStream
import kotlin.math.abs

// Local-only prerecorded announcement. No caller audio is stored or sent during this stage.
internal object KolConsentAudio {
    private fun file(ctx:Context)=File(ctx.filesDir,"kol-consent-24k.pcm")
    fun load(ctx:Context):ByteArray=runCatching {
        val f=file(ctx)
        if(f.length() in 48000L..576000L && f.length()%960L==0L) trimTrailingSilence(f.readBytes()) else ByteArray(0)
    }.getOrDefault(ByteArray(0))
    // Keep the full spoken disclosure, including up to 100 ms after the last audible frame.
    // Never shorten a recording by a fixed cutoff.
    private fun trimTrailingSilence(bytes:ByteArray):ByteArray {
        val frames=bytes.size/KolPcm.BYTES
        var end=frames
        var start=0
        // Trim only near-zero leading PCM, retaining 100 ms before the first audible frame.
        while(start<frames){
            val offset=start*KolPcm.BYTES
            var peak=0
            for(i in offset until offset+KolPcm.BYTES step 2){
                val sample=((bytes[i].toInt() and 255) or (bytes[i+1].toInt() shl 8)).toShort().toInt()
                peak=maxOf(peak,abs(sample))
            }
            if(peak>48)break
            start++
        }
        if(start==frames)return bytes
        start=maxOf(0,start-5)
        // Only remove consecutive, effectively silent frames at the very end.
        while(end>0){
            val offset=(end-1)*KolPcm.BYTES
            var peak=0
            for(i in offset until offset+KolPcm.BYTES step 2){
                val sample=((bytes[i].toInt() and 255) or (bytes[i+1].toInt() shl 8)).toShort().toInt()
                peak=maxOf(peak,abs(sample))
            }
            if(peak>48)break
            end--
        }
        if(end==0)return bytes
        val keep=minOf(frames,maxOf(start+50,end+5))
        return if(start==0&&keep==frames)bytes else bytes.copyOfRange(start*KolPcm.BYTES,keep*KolPcm.BYTES)
    }
    fun available(ctx:Context)=load(ctx).isNotEmpty()
    fun durationSeconds(ctx:Context)=load(ctx).size/48000.0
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
                // Record up to four seconds; the operator must finish the disclosure within this window.
                repeat(200){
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

