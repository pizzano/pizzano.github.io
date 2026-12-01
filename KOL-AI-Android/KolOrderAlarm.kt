package io.github.sparkcyf.voicesipagent.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import java.util.Locale

/** Process-owned local alert. Never uses OpenAI or speaks caller data. */
internal object KolOrderAlarm {
    private val main=Handler(Looper.getMainLooper())
    private const val channel="kol_order_pending_v1"
    private const val notificationId=702
    private lateinit var app: Context
    private var started=false
    private var tts: TextToSpeech?=null
    private var ttsReady=false
    private var tone: ToneGenerator?=null
    private var lastAt=0L
    private var lastCount=0
    private var wasInCall=false
    private var mutedUntil=0L
    private val tick=object: Runnable {
        override fun run() {
            try { runCatching { check() } } finally { main.postDelayed(this,2000) }
        }
    }
    @Synchronized fun init(context:Context) {
        if(started)return
        started=true
        app=context.applicationContext
        main.post {
            val nm=app.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(channel,"Nye telefonbestillinger",NotificationManager.IMPORTANCE_LOW).apply {
                description="Varsel om bestilling som venter på personalet"
                setSound(null,null)
            })
            tts=TextToSpeech(app) { status ->
                main.post {
                    ttsReady=status==TextToSpeech.SUCCESS
                    if(ttsReady) tts?.setAudioAttributes(AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_NOTIFICATION).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                }
            }
            main.post(tick)
        }
    }
    fun silence() { main.post { mutedUntil=SystemClock.elapsedRealtime()+60000;stopAudio() } }
    private fun stopAudio() { tts?.stop();tone?.stopTone();tone?.release();tone=null }
    private fun check() {
        val cfg=KolHybrid.state.value.advanced
        val count=KolOrders.pendingCount()
        val inCall=GatewayRuntime.get(app).health.value.calls.owned>0
        val nm=app.getSystemService(NotificationManager::class.java)
        if(inCall) {
            if(!wasInCall)stopAudio()
            wasInCall=true
            return
        }
        if(wasInCall){wasInCall=false;lastAt=0L}
        if(count==0 || !cfg.orderAlarmEnabled || !KolArchive.enabled.value) {
            if(lastCount>0)stopAudio()
            nm.cancel(notificationId)
            lastCount=0;lastAt=0L
            return
        }
        val now=SystemClock.elapsedRealtime()
        val fresh=count>lastCount
        if(fresh)mutedUntil=0L
        if(fresh || lastAt==0L || (cfg.orderAlarmRepeatSeconds>0 && now-lastAt>=cfg.orderAlarmRepeatSeconds*1000L)) {
            if(now>=mutedUntil) {
                lastAt=now
                runCatching {
                    nm.notify(notificationId,Notification.Builder(app,channel)
                        .setSmallIcon(R.drawable.ic_gateway).setContentTitle("KØL AI")
                        .setContentText("Ny telefonbestilling venter på bekreftelse.")
                        .setOnlyAlertOnce(true).setAutoCancel(false).build())
                }
                stopAudio()
                val language=if(cfg.orderAlarmLanguage=="tr")Locale.forLanguageTag("tr-TR") else Locale.forLanguageTag("nb-NO")
                val engine=tts
                if(ttsReady && engine!=null && engine.setLanguage(language)>=TextToSpeech.LANG_AVAILABLE) {
                    val args=Bundle().apply {putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME,cfg.orderAlarmVolume/100f)}
                    if(engine.speak(cfg.orderAlarmMessage,TextToSpeech.QUEUE_FLUSH,args,"kol-order-"+now)==TextToSpeech.ERROR)beep(cfg.orderAlarmVolume)
                } else beep(cfg.orderAlarmVolume)
            }
        }
        lastCount=count
    }
    private fun beep(volume:Int) {
        runCatching {
            tone=ToneGenerator(AudioManager.STREAM_NOTIFICATION,volume)
            tone?.startTone(ToneGenerator.TONE_PROP_BEEP2,700)
        }
    }
}
