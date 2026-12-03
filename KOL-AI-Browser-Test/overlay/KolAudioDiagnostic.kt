package io.github.sparkcyf.voicesipagent.app
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.SystemClock
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min

// One explicit, expiring, number-matched self-test. Audio stays in RAM; never uploaded.
// Only AI output at the two local boundaries is captured, not caller microphone audio.
internal object KolAudioDiagnostic{
    private var armedNumber:String?=null
    private var expires=0L
    private var last:Capture?=null
    private var player:AudioTrack?=null
    @Synchronized fun arm(number:String){
        require(KolExtensionConfig.idle())
        armedNumber=KolPcm.tester(number)?:throw IllegalArgumentException("8 haneli test numarası gerekli")
        expires=SystemClock.elapsedRealtime()+120000
    }
    @Synchronized fun claim(number:String):Capture?{
        if(SystemClock.elapsedRealtime()>expires){armedNumber=null;return null}
        if(armedNumber==null||KolPcm.tester(number)!=armedNumber)return null
        armedNumber=null;last=null
        return Capture()
    }
    @Synchronized fun publish(c:Capture){c.finished=true;last=c}
    @Synchronized fun clear(){armedNumber=null;last=null;runCatching{player?.stop()};runCatching{player?.release()};player=null}
    @Synchronized fun reportText()=(KolBrowserBus.session?.diagnostic?:last)?.report()?.toString(2)?:"Henüz arama ölçülmedi"
    @Synchronized fun state():String{
        if(SystemClock.elapsedRealtime()>expires)armedNumber=null
        return if(armedNumber!=null)"Test araması bekleniyor (2 dk, yalnız seçilen numara)" else last?.report()?.toString(2)?:"Test kaydı yok"
    }
    @Synchronized fun play(which:String){
        require(KolExtensionConfig.idle())
        val c=last?:error("Test kaydı yok")
        val a=c.audio(which);require(a.isNotEmpty())
        runCatching{player?.stop()};runCatching{player?.release()}
        val track=AudioTrack.Builder().setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(24000).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(a.size).build()
        player=track
        check(track.write(a,0,a.size)==a.size);track.play()
    }
    class Capture(private val recordAudio:Boolean=true){
        private val maxBytes=24000*2*30
        private val received=java.io.ByteArrayOutputStream()
        private val sent=java.io.ByteArrayOutputStream()
        private val begun=SystemClock.elapsedRealtimeNanos()
        private var firstRx=0L;private var lastRx=0L;private var firstTx=0L;private var lastTx=0L
        private var rx=0L;private var tx=0L;private var gaps=0L;private var maxGap=0L;private var maxRxGap=0L
        private var qMin=48;private var qMax=0;private var browserFrames=0;private var browserDrops=0L;private var nativeDrops=0L;private var underruns=0L
        private var frameSamples=0
        private var skipped=0L;private var stale=0L;private var tasks=0L;private var taskMax=0.0;private var taskTotal=0.0;private var batches=0L
        @Synchronized fun transport(s:Long,old:Long,n:Long,m:Double,total:Double,b:Long){skipped=max(skipped,s);stale=max(stale,old);tasks=max(tasks,n);taskMax=max(taskMax,m);taskTotal=max(taskTotal,total);batches=max(batches,b)}
        private var closingStatus="";private var closingRequested=false
        @Synchronized fun closing(status:String,requested:Boolean){closingStatus=status.take(240);closingRequested=requested}
        private var workletError="";private var workletMs=0L;private var workletRenderGap=0.0;private var workletSeq=0L;private var jsDeliveryGap=0.0;private var jsDeliveryDelay=0.0
        @Synchronized fun worklet(error:String,loadMs:Long,renderGap:Double,seq:Long,delivery:Double,delay:Double){workletError=error.take(240);workletMs=loadMs;workletRenderGap=max(workletRenderGap,renderGap);workletSeq=max(workletSeq,seq);jsDeliveryGap=max(jsDeliveryGap,delivery);jsDeliveryDelay=max(jsDeliveryDelay,delay)}
        private var pairCount=0L;private var pairGapMax=0L;private var priorGap=-1L;
        private var shortGaps=0L;private var gap10to30=0L;private var inputMax=0;private var callerDrops=0L;private var micDrops=0L;private var micResyncs=0L;private var micRate=1.0;private var captureMode=""
        @Synchronized fun callerInput(q:Int,drops:Long){inputMax=max(inputMax,q);callerDrops=drops}
        @Synchronized fun microphone(drops:Long,resyncs:Long,rate:Double,mode:String){micDrops=drops;micResyncs=resyncs;micRate=rate;captureMode=mode}
        @Volatile var finished=false
        private val windows=org.json.JSONArray()
        private var windowAt=0L;private var windowRx=0L;private var windowTx=0L
        @Synchronized fun browser(n:Int){browserFrames=max(browserFrames,n)}
        @Synchronized fun receive(b:ByteArray,q:Int,generated:Int,bd:Long,nd:Long){
            if(finished)return
            val now=SystemClock.elapsedRealtimeNanos();if(firstRx==0L)firstRx=now
            if(lastRx!=0L)maxRxGap=max(maxRxGap,(now-lastRx)/1000000);lastRx=now
            rx++;qMin=min(qMin,q);qMax=max(qMax,q);if(generated>0)browserFrames=generated;browserDrops=bd;nativeDrops=nd
            if(recordAudio&&received.size()+b.size<=maxBytes)received.write(b)
        }
        @Synchronized fun output(a:ShortArray,q:Int,under:Long){
            if(finished||firstRx==0L)return
            val now=SystemClock.elapsedRealtimeNanos();if(firstTx==0L)firstTx=now
            if(lastTx!=0L){val ms=(now-lastTx)/1000000;maxGap=max(maxGap,ms);if(ms>30)gaps++ else if(ms<10)shortGaps++ else gap10to30++;if(priorGap>=30&&ms<10){pairCount++;pairGapMax=max(pairGapMax,priorGap+ms)};priorGap=ms}
            lastTx=now;tx++;
            if(windowAt==0L)windowAt=now
            if(now-windowAt>=10_000_000_000L){if(windows.length()<65)windows.put(JSONObject().put("seconds",(now-begun)/1e9).put("rx",rx-windowRx).put("tx",tx-windowTx).put("queue",q).put("drops",nativeDrops).put("underruns",under));windowAt=now;windowRx=rx;windowTx=tx}
            frameSamples=a.size;qMin=min(qMin,q);qMax=max(qMax,q);underruns=under
            if(recordAudio&&sent.size()+960<=maxBytes)sent.write(KolPcm.encode(a))
        }
        private fun rate(n:Long,f:Long,l:Long)=if(n>1&&l>f)kotlin.math.round((n-1)*10000000000.0/(l-f))/10.0 else 0.0
        @Synchronized fun report()=JSONObject().put("engine","V4 binary native").put("version","4.2.0 ULTRA LITE").put("worklet_backpressure_drops",skipped).put("stale_pcm_drops",stale).put("main_long_tasks",tasks).put("main_long_task_max_ms",taskMax).put("main_long_task_total_ms",taskTotal).put("bridge_batches",batches).put("windows_10s",windows).put("expected_frames_sec",50).put("js_received_frames",rx).put("phone_read_frames",tx).put("js_frames_sec",rate(rx,firstRx,lastRx)).put("phone_frames_sec",rate(tx,firstTx,lastTx)).put("browser_generated",max(browserFrames.toLong(),rx)).put("browser_status_counter",browserFrames).put("browser_drops",browserDrops).put("native_drops",nativeDrops).put("underruns",underruns).put("queue_min",if(rx==0L)0 else qMin).put("queue_max",qMax).put("max_bridge_gap_ms",maxRxGap).put("max_phone_gap_ms",maxGap).put("phone_gaps_over_30ms",gaps).put("phone_gaps_under_10ms",shortGaps).put("phone_paired_callbacks",pairCount).put("phone_pair_max_ms",pairGapMax).put("phone_gaps_10_to_30ms",gap10to30).put("caller_queue_max",inputMax).put("caller_native_drops",callerDrops).put("mic_js_drops",micDrops).put("mic_resyncs",micResyncs).put("mic_playback_rate",micRate).put("capture_mode",captureMode).put("closing_status",closingStatus).put("closing_requested",closingRequested).put("worklet_load_error",workletError).put("worklet_load_ms",workletMs).put("worklet_render_gap_ms",workletRenderGap).put("worklet_render_frames",workletSeq).put("js_delivery_gap_ms",jsDeliveryGap).put("js_delivery_delay_max_ms",jsDeliveryDelay).put("phone_frame_samples",frameSamples).put("capture_rate_hz",24000).put("recorded_js_seconds",received.size()/48000.0).put("recorded_phone_seconds",sent.size()/48000.0)
        @Synchronized fun audio(which:String)=when(which){"js"->received.toByteArray();"phone"->sent.toByteArray();else->throw IllegalArgumentException()}
    }
}
