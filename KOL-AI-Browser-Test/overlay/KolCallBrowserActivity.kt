package io.github.sparkcyf.voicesipagent.app

import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.content.Context

class KolCallBrowserActivity:Activity(){
    private val handler=Handler(Looper.getMainLooper())
    private var harness:KolDigitalMicHarness?=null
    private var ownSession:KolBrowserBus.Session?=null
    private lateinit var status:TextView
    private lateinit var mic:Button
    private var autoStarted=false
    private var greeting:KolVoiceGreeting?=null
    private var greetingInitialized=false
    private var greetingTick=0L
    private var ending=false
    private var postCall:KolPostCallSummary?=null
    private var mediaEndWaitAt=0L
    private var duplexReadyAt=0L
    private lateinit var browserContainer:LinearLayout
    private var usedWarm=false
    private var coldRetried=false
    private var fallbackAt=0L
    private var wakeLock:android.os.PowerManager.WakeLock?=null
    private val watch=object:Runnable{
        override fun run(){
            val s=ownSession
            if(s==null){finish();return}
            if(KolBrowserBus.session!==s){
                if(KolBrowserBus.summarySessionId==s.id&&!isFinishing){
                    if(postCall==null){
                        if(mediaEndWaitAt==0L)mediaEndWaitAt=android.os.SystemClock.elapsedRealtime()
                        if(s.mediaEnded)startSummary(s)
                        else if(android.os.SystemClock.elapsedRealtime()-mediaEndWaitAt>3000L){KolBrowserBus.summaryStatus="Arama kapanışı doğrulanamadı • özet alınmadı";KolBrowserBus.releaseSummary(s.id);finish()}
                        else handler.postDelayed(this,100L)
                    }
                }else finish()
                return
            }
            status.text=if(!s.disclosurePlayed)"Arayana kısa bilgilendirme oynatılıyor" else s.browserDetail+(if(s.connectedInMs>0) " • Bağlantı: "+s.connectedInMs+" ms" else "")
            if(harness?.rendererGone==true){
                if(s.voiceClickInMs==0L&&!coldRetried){
                    coldRetried=true;usedWarm=false
                    harness?.close();harness=null;autoStarted=false
                    attachBrowser(s,null)
                }else{
                    KolBrowserBus.finish(s);finish();return
                }
            }
            if(!autoStarted){
                harness?.whenPageVisible{
                    if(!autoStarted&&!isFinishing&&!isDestroyed&&KolBrowserBus.session===s){
                        harness?.preparePage()
                        if(s.disclosurePlayed){
                            autoStarted=true
                            if(!s.transferAllowed)activateMic(s)
                        }
                    }
                }
            }
            if(usedWarm&&!coldRetried&&s.disclosurePlayed&&!s.voiceReady&&s.voiceClickInMs==0L){
                if(fallbackAt==0L)fallbackAt=android.os.SystemClock.elapsedRealtime()+4000L
                if(android.os.SystemClock.elapsedRealtime()>=fallbackAt){
                    coldRetried=true
                    usedWarm=false
                    harness?.close();harness=null
                    autoStarted=false;s.pageInMs=0L;s.micInMs=0L
                    attachBrowser(s,null)
                }
            }
            if(s.voiceReady&&duplexReadyAt==0L)duplexReadyAt=android.os.SystemClock.elapsedRealtime()
            if(!s.voiceReady)duplexReadyAt=0L
            if(s.voiceReady&&android.os.SystemClock.elapsedRealtime()-duplexReadyAt>=s.remoteConfig.greetingDelayMs&&android.os.SystemClock.elapsedRealtime()>=greetingTick){
                greetingTick=android.os.SystemClock.elapsedRealtime()+300
                if(!greetingInitialized){
                    greetingInitialized=true
                    greeting=runCatching{harness?.let{KolVoiceGreeting(this@KolCallBrowserActivity,s,it.web)}}.getOrNull()
                }
                runCatching{greeting?.tick()}
            }
            greeting?.let{s.greetingDetail=it.status;status.text=status.text.toString()+" • "+it.status}
            if((s.autoEndRequested||s.localSpeech?.shouldEnd()==true)&&s.voiceReady&&!ending){
                ending=true
                KolBrowserBus.finish(s)
                handler.post(this)
                return
            }
            mic.visibility=if(s.micReady||s.voiceReady)android.view.View.GONE else android.view.View.VISIBLE
            status.text=status.text.toString()+" • "+(if(s.warm)"Ön yükleme" else "Normal yükleme")+"\n"+s.timings()+" • "+(s.localSpeech?.status?:"Yerel STT: yok")
            handler.postDelayed(this,100)
        }
    }
    private fun startSummary(s:KolBrowserBus.Session){
        val bridge=harness
        if(bridge==null||bridge.rendererGone){KolBrowserBus.summaryStatus="Özet alınamadı • tarayıcı yok";KolBrowserBus.releaseSummary(s.id);finish();return}
        mic.visibility=android.view.View.GONE
        status.text="Telefon ses bağlantısı kapandı • yazılı sipariş özeti bekleniyor"
        postCall=KolPostCallSummary(this,s,bridge.web,{status.text=it}){result->
            if(isDestroyed||isFinishing)return@KolPostCallSummary
            if(result!=null){
                val order=KolOrderMetadata.decorate(s,result)
                KolBrowserBus.pendingDraft=order
                KolBrowserBus.summaryStatus="Sipariş taslağı hazır • kontrol gerekli"
                if(s.remoteConfig.localHistory)Thread{runCatching{KolLocalOrders.save(applicationContext,order)}}.start()
            }else KolBrowserBus.summaryStatus="Son aramanın özeti alınamadı • varsa gösterilen taslak önceki aramaya ait"
            KolBrowserBus.releaseSummary(s.id)
            // No automatic printing or SMS; operator checks the extracted order first.
            finish()
        }
        postCall?.start()
    }
    private fun activateMic(s:KolBrowserBus.Session){
        if(KolBrowserBus.session!==s||!s.answered||!s.disclosurePlayed||isFinishing)return
        s.input.clear();s.output.clear();s.transferAllowed=true
        s.browserDetail="Dijital mikrofon hazırlanıyor • ardından Voice otomatik denenecek"
        harness?.preparePage()
        harness?.retryMic()
    }
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        val s=KolBrowserBus.session
        if(s==null||!s.answered||intent.getStringExtra("session_id")!=s.id){finish();return}
        ownSession=s
        val layout=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
        layout.addView(TextView(this).apply{text="KØL Browser • https://chatgpt.com";setPadding(16,12,16,8)})
        status=TextView(this).apply{text="Arama açık • ChatGPT yükleniyor";setPadding(16,4,16,8)}
        layout.addView(status)
        mic=Button(this).apply{text="Mikrofonu etkinleştir"}
        mic.setOnClickListener{
            if(KolBrowserBus.session!==s)return@setOnClickListener
            if(s.transferAllowed){harness?.retryMic();return@setOnClickListener}
            harness?.whenPageVisible{
                if(!isFinishing&&!isDestroyed&&KolBrowserBus.session===s&&s.disclosurePlayed&&!s.transferAllowed){
                    autoStarted=true
                    activateMic(s)
                }
            }
        }
        layout.addView(mic)
        val bar=LinearLayout(this)
        bar.addView(Button(this).apply{text="Ayarlara dön";setOnClickListener{finish()}},LinearLayout.LayoutParams(0,-2,1f))
        bar.addView(Button(this).apply{text="Yenile";setOnClickListener{if(KolBrowserBus.session===s){autoStarted=false;harness?.web?.reload()}}},LinearLayout.LayoutParams(0,-2,1f))
        bar.addView(Button(this).apply{text="Aramayı kapat";setOnClickListener{if(KolBrowserBus.session===s){KolBrowserBus.finish(s);handler.removeCallbacks(watch);handler.post(watch)}}},LinearLayout.LayoutParams(0,-2,1f))
        layout.addView(Button(this).apply{text="HTML teşhisini kopyala";setOnClickListener{harness?.web?.let{KolDomDiagnostic.copy(this@KolCallBrowserActivity,it)}}})
        layout.addView(Button(this).apply{text="METİN TESTİNİ KOPYALA";setOnClickListener{harness?.web?.let{KolDomDiagnostic.copyTextTest(this@KolCallBrowserActivity,it)}}})
        layout.addView(bar)
        setContentView(layout)
        browserContainer=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
        layout.addView(browserContainer,LinearLayout.LayoutParams(-1,0,1f))
        wakeLock=runCatching{
            (getSystemService(Context.POWER_SERVICE) as android.os.PowerManager)
                .newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK,"KOL:ActiveCall").apply{setReferenceCounted(false);acquire(11*60*1000L)}
        }.getOrNull()
        val warmed=KolWarmBrowser.take(this)
        usedWarm=warmed!=null
        attachBrowser(s,warmed)
        handler.post(watch)
    }
    private fun attachBrowser(s:KolBrowserBus.Session,warmed:android.webkit.WebView?){
        s.warm=warmed!=null
        val bridge=runCatching{KolDigitalMicHarness(this,s,warmed)}.getOrElse{
            runCatching{warmed?.destroy()}
            if(warmed!=null){usedWarm=false;coldRetried=true;attachBrowser(s,null)}
            else status.text="Tarayıcı açılamadı: "+it.javaClass.simpleName
            return
        }
        harness=bridge
        s.summaryUiReady=true
        browserContainer.addView(bridge.web,LinearLayout.LayoutParams(-1,-1))
    }
    override fun onDestroy(){
        handler.removeCallbacksAndMessages(null)
        postCall?.close();postCall=null
        ownSession?.let{it.summaryUiReady=false;KolBrowserBus.releaseSummary(it.id)}
        greeting=null
        wakeLock?.let{if(it.isHeld)it.release()};wakeLock=null
        harness?.close();harness=null
        ownSession?.let{s->
            if(KolBrowserBus.session===s){
                s.transferAllowed=false;s.voiceReady=false;s.micReady=false
                s.input.clear();s.output.clear()
                s.browserDetail="Arama beklemede • ChatGPT'yi tekrar açabilirsin"
            }
        }
        ownSession=null
        super.onDestroy()
    }
}
