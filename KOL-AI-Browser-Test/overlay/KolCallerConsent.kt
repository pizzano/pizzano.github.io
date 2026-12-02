package io.github.sparkcyf.voicesipagent.app

import android.content.Context
import android.media.AudioRecord
import android.media.AudioFormat
import android.media.MediaRecorder
import android.media.audiofx.NoiseSuppressor
import kotlin.math.sqrt
import java.io.File
import java.io.ByteArrayOutputStream
import kotlin.math.abs

// Local-only prerecorded announcement. No caller audio is stored or sent during this stage.
internal object KolConsentAudio {
    private fun file(ctx:Context)=File(ctx.filesDir,"kol-consent-24k.pcm")
    fun load(ctx:Context):ByteArray=runCatching {
        val f=file(ctx)
        if(f.length() in 48000L..576000L && f.length()%960L==0L) cleanAnnouncement(trimTrailingSilence(f.readBytes())) else ByteArray(0)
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
    // Reduce quiet-frame hiss in the LOCAL announcement only.
    // No duration or speech frames are removed; gentle gain smoothing avoids clicks.
    private fun cleanAnnouncement(bytes:ByteArray):ByteArray{
        val out=ByteArrayOutputStream(bytes.size)
        var previous=0.0
        var gain=1.0
        for(offset in bytes.indices step KolPcm.BYTES){
            val frame=KolPcm.decode(bytes.copyOfRange(offset,offset+KolPcm.BYTES),KolPcm.SAMPLES)
            val rms=sqrt(frame.sumOf{it.toDouble()*it.toDouble()}/frame.size)
            val peak=frame.maxOf{abs(it.toInt())}
            val target=if(rms<95.0&&peak<350)0.18 else 1.0
            for(i in frame.indices){
                gain+=(target-gain)*0.025
                previous+=(frame[i].toDouble()-previous)*0.82
                frame[i]=(previous*gain).toInt().coerceIn(-32768,32767).toShort()
            }
            out.write(KolPcm.encode(frame))
        }
        return out.toByteArray()
    }
    // Play only the local announcement through the phone speaker, never over a call.
    fun preview(ctx:Context,done:(Boolean)->Unit){
        Thread{
            var track:android.media.AudioTrack?=null
            var ok=false
            try{
                check(KolBrowserBus.session==null&&!KolBrowserBus.ready())
                val pcm=load(ctx)
                check(pcm.isNotEmpty())
                val t=android.media.AudioTrack.Builder()
                    .setAudioAttributes(android.media.AudioAttributes.Builder()
                        .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                        .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH).build())
                    .setAudioFormat(AudioFormat.Builder().setSampleRate(24000)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setBufferSizeInBytes(pcm.size).setTransferMode(android.media.AudioTrack.MODE_STATIC).build()
                track=t
                check(t.state==android.media.AudioTrack.STATE_INITIALIZED)
                check(t.write(pcm,0,pcm.size)==pcm.size)
                t.play()
                val end=android.os.SystemClock.elapsedRealtime()+pcm.size/48L+100L
                while(android.os.SystemClock.elapsedRealtime()<end&&KolBrowserBus.session==null&&!KolBrowserBus.ready())Thread.sleep(30)
                ok=KolBrowserBus.session==null&&!KolBrowserBus.ready()
            }catch(_:Exception){}finally{
                runCatching{track?.stop()};runCatching{track?.release()}
                android.os.Handler(android.os.Looper.getMainLooper()).post{done(ok)}
            }
        }.start()
    }
    fun available(ctx:Context)=load(ctx).isNotEmpty()
    fun durationSeconds(ctx:Context)=load(ctx).size/48000.0
    // A recording made by the operator, never an active telephone conversation.
    fun record(ctx:Context,done:(Boolean)->Unit){
        Thread {
            var rec:AudioRecord?=null
            var noise:NoiseSuppressor?=null
            var ok=false
            try{
                val min=AudioRecord.getMinBufferSize(24000,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT)
                check(min>0)
                val recorder=AudioRecord(MediaRecorder.AudioSource.MIC,24000,AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,maxOf(min,3840))
                rec=recorder
                check(recorder.state==AudioRecord.STATE_INITIALIZED)
                noise=runCatching{if(NoiseSuppressor.isAvailable())NoiseSuppressor.create(recorder.audioSessionId)?.apply{enabled=true} else null}.getOrNull()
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
                runCatching{rec?.stop()};runCatching{noise?.release()};runCatching{rec?.release()}
                done(ok)
            }
        }.start()
    }
}

