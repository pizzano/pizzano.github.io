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
    private var homeRequested=false
    private var summaryFinalized=false
    private var visibleActivity=false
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
                showHomeAfterHangup()
                if(KolBrowserBus.summarySessionId==s.id&&!isFinishing){
                    if(postCall==null&&!summaryFinalized){
                        if(mediaEndWaitAt==0L)mediaEndWaitAt=android.os.SystemClock.elapsedRealtime()
                        if(s.mediaEnded)startSummary(s)
                        else if(android.os.SystemClock.elapsedRealtime()-mediaEndWaitAt>3000L){finishSummary(s,null,"Arama kapanışı doğrulanamadı • özet alınmadı")}
                        else handler.postDelayed(this,100L)
                    }
                }else if(postCall!=null&&!summaryFinalized)finishSummary(s,null,"Özet yeni arama nedeniyle durduruldu") else {if(s.liveDraft.isNotBlank()&&!summaryFinalized)finishSummary(s,null,"Yazılı özet yok") else finish()}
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
            if((s.autoEndRequested||s.localSpeech?.shouldEnd()==true)&&s.voiceReady&&!ending&&s.lastPlayedSpeechMs>0L&&android.os.SystemClock.elapsedRealtime()-s.lastPlayedSpeechMs>=s.remoteConfig.endQuietMs){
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
    override fun onResume(){super.onResume();visibleActivity=true;ownSession?.let{if(KolBrowserBus.session!==it){handler.removeCallbacks(watch);handler.post(watch)}}}
    override fun onPause(){visibleActivity=false;super.onPause()}
    // Bring the existing main activity forward without CLEAR_TOP (which would destroy
    // this WebView before the post-call summary is collected).
    private fun showHomeAfterHangup(){
        if(homeRequested||isFinishing||isDestroyed||!visibleActivity||KolBrowserBus.session!=null)return
        if(getSystemService(android.app.KeyguardManager::class.java)?.isKeyguardLocked==true)return
        homeRequested=true
        KolBrowserBus.homeReturnSerial++
        runCatching{startActivity(android.content.Intent(this,MainActivity::class.java)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP))}
            .onFailure{homeRequested=false}
    }
    private fun finishSummary(s:KolBrowserBus.Session,result:String?,failure:String="Son aramanın özeti alınamadı"){
        if(summaryFinalized||isDestroyed||isFinishing)return
        summaryFinalized=true
        postCall?.close();postCall=null
        val order=if(result!=null)KolOrderMetadata.decorate(s,result) else if(s.liveDraft.isNotBlank())KolOrderMetadata.decorate(s,"IKKE BEKREFTET • KONTROLLER\n\n"+s.liveDraft) else ""
        if(KolBrowserBus.lastFinishedId==s.id){
            KolBrowserBus.pendingDraft=order
            KolBrowserBus.summaryStatus=if(result!=null)"Sipariş taslağı hazır • kontrol gerekli" else if(order.isNotBlank())failure+" • konuşmadan taslak korundu" else failure+" • sipariş yok veya yakalanamadı"
        }
        if(order.isNotBlank()&&s.remoteConfig.localHistory)Thread{runCatching{KolLocalOrders.save(applicationContext,order)}}.start()
        showHomeAfterHangup()
        // Dispose the old browser before releasing the reservation for the next call.
        runCatching{harness?.close()};harness=null
        KolBrowserBus.releaseSummary(s.id)
        finish()
    }
    private fun startSummary(s:KolBrowserBus.Session){
        val bridge=harness
        if(bridge==null||bridge.rendererGone){finishSummary(s,null,"Özet alınamadı • tarayıcı yok");return}
        mic.visibility=android.view.View.GONE
        status.text="Telefon ses bağlantısı kapandı • yazılı sipariş özeti bekleniyor"
        // Independent deadline also covers exceptions when constructing the helper.
        handler.postDelayed({finishSummary(s,null,"Özet zaman aşımı")},s.remoteConfig.summaryTimeoutMs.toLong()+2000L)
        runCatching{
            postCall=KolPostCallSummary(this,s,bridge.web,{message->status.text=message;if(KolBrowserBus.summarySessionId==s.id)KolBrowserBus.summaryStatus=message}){result->finishSummary(s,result)}
            postCall?.start()
        }.onFailure{finishSummary(s,null,"Özet başlatılamadı")}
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
        layout.addView(Button(this).apply{text="WEB GELİŞTİRİCİ / HTML AĞACI";setOnClickListener{harness?.web?.let{KolDomDiagnostic.inspectTree(this@KolCallBrowserActivity,it)}}})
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
