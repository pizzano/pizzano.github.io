package io.github.sparkcyf.voicesipagent.app

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import androidx.webkit.WebMessageCompat
import androidx.webkit.JavaScriptReplyProxy
import android.webkit.*
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

// Only created for a matched, explicitly armed test call, never for the normal browser.
internal class KolDigitalMicHarness(ctx:Context, private val session:KolBrowserBus.Session, warmed:WebView?=null):AutoCloseable {
    val web=warmed?:WebView(ctx)
    private val handler=Handler(Looper.getMainLooper())
    private var closed=false
    var rendererGone=false
        private set
    private var loaded=warmed!=null
    private var checkingPage=false
    private var nextPageProbe=0L
    fun whenPageVisible(ready:()->Unit){
        if(closed||!loaded||checkingPage||!trusted(web.url)||KolBrowserBus.session!==session)return
        if(rendered){if(session.pageInMs==0L)session.pageInMs=session.elapsed();ready();return}
        val now=android.os.SystemClock.elapsedRealtime();if(now<nextPageProbe)return;nextPageProbe=now+300L
        checkingPage=true
        val g=generation
        web.evaluateJavascript("Boolean(document.readyState!=='loading' && location.pathname==='/' && document.body && !document.querySelector('[data-message-author-role=\"assistant\"],[data-message-author-role=\"user\"]') && typeof window.KolPcmV4?.postMessage==='function' && document.querySelector('button[data-testid=\"voice-mode-button\"],button[data-testid=\"composer-voice-button\"],#prompt-textarea,[contenteditable=\"true\"][role=\"textbox\"],textarea[placeholder*=\"ChatGPT\"]'))"){result->
            checkingPage=false
            if(!closed&&generation==g&&loaded&&trusted(web.url)&&KolBrowserBus.session===session&&result=="true"){
                if(session.pageInMs==0L)session.pageInMs=session.elapsed()
                ready()
            }
        }
    }
    private var pcmReply:JavaScriptReplyProxy?=null
    private val sendPending=java.util.concurrent.atomic.AtomicBoolean(false)
    private val sendInput:Runnable=Runnable{
        sendPending.set(false)
        if(!closed&&session.transferAllowed&&session.micReady&&trusted(web.url)&&KolBrowserBus.session===session){
            val reply=pcmReply
            if(reply!=null){
                while(session.input.size>12){if(session.input.poll()!=null)session.inputDrops++}
                val a=session.input.poll();val b=session.input.poll()
                if(a!=null){val data=if(b!=null)a+b else a;runCatching{reply.postMessage(data)}.onFailure{session.inputDrops+=data.size/960;report("Binary mikrofon gönderim hatası: "+it.javaClass.simpleName)}}
                if(session.input.isNotEmpty()&&sendPending.compareAndSet(false,true))handler.postDelayed(sendInputAgain,10L)
            }
        }
    }
    private val sendInputAgain:Runnable=Runnable{sendInput.run()}
    private var busy=false
    private var controlAt=0L
    private var lastStatusPoll=0L
    private var reportAt=0L
    private var generation=0
    private var installed=false
    private var installAttempts=0
    private var nextInstall=0L
    private val script="(function(){const kolConfig="+session.remoteConfig.browserJson()+";\n"+ctx.assets.open("kol-digital-mic.js").bufferedReader().use{it.readText()}+"\n})();"
    @Volatile var detail="ChatGPT sayfası açılıyor"
        private set
    private fun report(message:String){detail=message;session.browserDetail=message}
    private fun trusted(url:String?):Boolean=runCatching{
        val u=Uri.parse(url?:return false)
        u.scheme=="https"&&u.host=="chatgpt.com"&&(u.port==-1||u.port==443)
    }.getOrDefault(false)
    private fun validPage(g:Int)=!closed&&generation==g&&loaded&&trusted(web.url)&&KolBrowserBus.session===session
    private fun valid(g:Int)=validPage(g)&&session.transferAllowed
    private var rendered=warmed!=null
    fun openTransferAfterDisclosure():Boolean{
        if(!validPage(generation)||!rendered||!session.answered||!session.disclosurePlayed)return false
        if(!session.transferAllowed){session.input.clear();session.nativeAudio.clear();session.transferAllowed=true;retryMic()}
        return true
    }
    fun preparePage(){
        if(closed||!loaded||!trusted(web.url)||KolBrowserBus.session!==session||!session.answered)return
        rendered=true
        web.settings.mediaPlaybackRequiresUserGesture=false
    }
    private var preMicPrepared=false
    fun hasLoadedPage()=loaded&&trusted(web.url)

    private fun installOnLoadedPage(){
        if(closed||busy||!loaded||!trusted(web.url)||KolBrowserBus.session!==session||(!rendered&&!session.transferAllowed))return
        val g=generation
        busy=true
        // Do not replace browser media functions before ChatGPT has rendered its own page.
        web.evaluateJavascript("Boolean(document.body && typeof window.KolPcmV4?.postMessage==='function' && document.querySelector('button'))"){visible->
            if(!validPage(g)){busy=false;return@evaluateJavascript}
            if(visible!="true"){
                busy=false;report("ChatGPT sayfasının görünmesi bekleniyor")
                nextInstall=android.os.SystemClock.elapsedRealtime()+200
            }else{
                installAttempts++
                report("Dijital mikrofon hazırlanıyor")
                web.evaluateJavascript("if(!window.__kolDigitalMic){"+script+"\n;}window.__kolDigitalMic?.announceBridge();Boolean(window.__kolDigitalMic)"){result->
                    busy=false
                    if(!validPage(g))return@evaluateJavascript
                    installed=result=="true"
                    if(!installed){
                        nextInstall=android.os.SystemClock.elapsedRealtime()+500
                        report("Dijital ses bileşeni yüklenemedi")
                    }
                }
            }
        }
    }

    private val pump=object:Runnable{
        override fun run(){
            if(closed||KolBrowserBus.session!==session)return
            val nowControl=android.os.SystemClock.elapsedRealtime()
            if(!busy&&nowControl>=controlAt&&loaded&&trusted(web.url)&&(rendered||session.transferAllowed)){
                controlAt=nowControl+if(session.voiceReady)350L else 100L
                lastStatusPoll=nowControl
                if(!installed){
                    if(installAttempts<3&&android.os.SystemClock.elapsedRealtime()>=nextInstall)installOnLoadedPage()
                }else if(!session.transferAllowed&&!preMicPrepared){
                    // Only prepare the local virtual AudioContext; do not click Voice or send audio yet.
                    val g=generation
                    busy=true
                    web.evaluateJavascript("Boolean(window.__kolDigitalMic?.prepareMic())"){raw->
                        busy=false
                        if(validPage(g))preMicPrepared=raw=="true"
                    }
                }else if(session.answered&&rendered){
                    val g=generation

                    busy=true
                    val js="JSON.stringify((()=>{if(location.origin!=='https://chatgpt.com'||!window.__kolDigitalMic)return {};const a=window.__kolDigitalMic;if(a.prepareMic()&&a.claimVoice()&&!a.fastReady()){a.tryVoice();}return a.status();})())"
                    web.evaluateJavascript(js){raw->
                        busy=false
                        if(!validPage(g))return@evaluateJavascript
                        val state=runCatching{JSONObject(JSONTokener(raw?:"null").nextValue() as String)}.getOrNull()
                        val micPrepared=state?.optBoolean("prepared")==true
                        val inputReady=state?.optBoolean("micReady")==true
                        val returnReady=state?.optBoolean("returnReady")==true
                        val clicks=state?.optInt("clicks")?:0
                        val inCount=state?.optInt("packets")?:0
                        val outCount=state?.optInt("remoteFrames")?:0
                        if((clicks>0||inputReady)&&session.voiceClickInMs==0L)session.voiceClickInMs=session.elapsed()
                        session.micReady=micPrepared&&inputReady
                        if(session.micReady&&session.micInMs==0L)session.micInMs=session.elapsed()
                        val wasReady=session.voiceReady
                        session.voiceReady=session.disclosurePlayed&&session.transferAllowed&&session.micReady&&returnReady&&pcmReply!=null&&session.lastNativeRxMs>0L&&session.lastNativeTxMs>0L&&session.lastNativeCallerMs>0L
                        if(session.voiceReady&&!wasReady){
                            session.lastGood=System.nanoTime()
                            if(session.connectedInMs==0L)session.connectedInMs=(session.lastGood-session.startedAt)/1_000_000L
                        }
                        val now=android.os.SystemClock.elapsedRealtime()
                        if(now-reportAt>=400L){reportAt=now;report(when{
                            !micPrepared->"Mikrofon bekliyor • gerekirse sayfaya bir kez dokun"
                            !inputReady->"Mikrofon etkin • Voice başlatılıyor ($clicks deneme); gerekirse mavi düğmeye bas"
                            !session.transferAllowed->"Voice hazır • bilgilendirme / aktarım kapısı bekleniyor"
                            !returnReady->"Voice giriş hazır • cevap sesi bekleniyor"
                            !session.voiceReady->"PCM doğrulanıyor • native giriş/çıkış bekleniyor"
                            else->"Çift yönlü ses hazır • Giriş: $inCount / Dönüş: $outCount PCM • "+(state?.optString("endStatus")?:"")+" • Tampon: "+session.nativeAudio.size()+"/"+session.targetBufferFrames+" • Kesinti: "+session.outputUnderruns+" • Kayıp: "+(session.outputDrops+session.browserDrops)
                        })}
                        // Lite does not retain order drafts.
                        val armed=session.transferAllowed&&session.voiceReady&&state?.optBoolean("farewellArmed")==true
                        if(armed&&!session.farewellArmed){session.farewellArmedAt=android.os.SystemClock.elapsedRealtime();session.farewellCallerBaseline=session.lastCallerSpeechMs}
                        session.farewellArmed=armed
                        session.autoEndRequested=session.transferAllowed&&session.voiceReady&&state?.optBoolean("endCall")==true
                        session.autoEndCheckedAt=android.os.SystemClock.elapsedRealtime()
                        val error=state?.optString("bridgeError").orEmpty()
                        val capture=state?.optString("captureMode").orEmpty()
                        session.browserDrops=state?.optLong("remoteQueueDrops")?:0L
                        if(error.isNotBlank()&&!session.voiceReady)report(error) else if(session.voiceReady&&capture.isNotBlank())report("Çift yön hazır • "+capture+" • Giriş: "+inCount+" / Dönüş: "+outCount+" • Tampon: "+session.nativeAudio.size()+"/"+session.targetBufferFrames+" • Kesinti: "+session.outputUnderruns+" • Kayıp: "+(session.outputDrops+session.browserDrops)+" • "+state?.optString("endStatus").orEmpty())
                        session.diagnostic?.browser(outCount)
                        session.diagnostic?.transport(state?.optLong("workletSkipped")?:0L,state?.optLong("staleFrames")?:0L,state?.optLong("longTasks")?:0L,state?.optDouble("longTaskMax")?:0.0,state?.optDouble("longTaskTotal")?:0.0,state?.optLong("bridgeBatches")?:0L)
                        session.diagnostic?.closing(state?.optString("endStatus").orEmpty(),state?.optBoolean("endCall")==true)
                        session.diagnostic?.worklet(state?.optString("workletLoadError").orEmpty(),state?.optLong("workletLoadMs")?:0L,state?.optDouble("renderClockGap")?:0.0,state?.optLong("renderSeq")?:0L,state?.optDouble("deliveryGap")?:0.0,state?.optDouble("renderDelayMax")?:0.0)
                        session.diagnostic?.microphone(state?.optLong("inputDrops")?:0L,state?.optLong("micResyncs")?:0L,state?.optDouble("micRate",1.0)?:1.0,(state?.optString("captureMode").orEmpty()+" / "+state?.optString("micMode").orEmpty()))
                        if(session.micReady&&pcmReply!=null&&session.input.isNotEmpty()&&sendPending.compareAndSet(false,true))handler.post(sendInput)
                    }
                }
            }
            handler.postDelayed(this,if(session.voiceReady)350L else 100L)
        }
    }
    init{
        require(WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)&&WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_ARRAY_BUFFER)){"Android WebView binary desteği gerekli"}
        KolWarmRelay.install(web).receive={msg,reply->
            if(!closed&&trusted(web.url)&&KolBrowserBus.session===session){
                if(msg.type==WebMessageCompat.TYPE_STRING&&msg.data=="ready"){pcmReply=reply}
                if(msg.type==WebMessageCompat.TYPE_ARRAY_BUFFER){
                    val data=msg.arrayBuffer
                    if((data.size==960||data.size==1920)&&session.disclosurePlayed&&session.transferAllowed){
                        session.lastNativeRxMs=android.os.SystemClock.elapsedRealtime()
                        for(i in 0 until data.size step 960){val frame=if(data.size==960)data else data.copyOfRange(i,i+960);if(!session.nativeAudio.offer(frame))session.outputDrops++;session.diagnostic?.receive(frame,session.nativeAudio.size(),0,session.browserDrops,session.outputDrops)}
                        session.lastGood=System.nanoTime()
                    }
                }
            }
        }
        session.inputSignal={if(sendPending.compareAndSet(false,true))handler.post(sendInput)}
        web.settings.apply{
            javaScriptEnabled=true;domStorageEnabled=true;allowFileAccess=false;allowContentAccess=false
            mixedContentMode=WebSettings.MIXED_CONTENT_NEVER_ALLOW
            setSupportMultipleWindows(false);javaScriptCanOpenWindowsAutomatically=false
            // User explicitly armed this test session. This does not grant Android mic permission or fake a gesture.
            mediaPlaybackRequiresUserGesture=true
        }
        CookieManager.getInstance().apply{setAcceptCookie(true);setAcceptThirdPartyCookies(web,true)}
        web.webViewClient=object:WebViewClient(){
            override fun shouldInterceptRequest(view:WebView,request:WebResourceRequest):WebResourceResponse?=KolWorkletAsset.response(ctx,request)
            override fun shouldOverrideUrlLoading(view:WebView,request:WebResourceRequest):Boolean{
                if(!request.isForMainFrame)return false
                val u=request.url
                val allowed=u.scheme=="https"&&(u.port==-1||u.port==443)&&u.host in setOf("chatgpt.com","www.chatgpt.com","auth.openai.com","auth0.openai.com","login.openai.com","openai.com","www.openai.com")
                if(!allowed)report("Giriş yönlendirmesi engellendi: "+(u.host?:"bilinmiyor"))
                return !allowed
            }
            override fun onPageStarted(view:WebView,url:String?,favicon:android.graphics.Bitmap?){
                pcmReply=null;session.nativeAudio.clear();generation++;loaded=false;rendered=false;busy=false;installed=false;preMicPrepared=false;installAttempts=0;nextInstall=0
                session.micReady=false;session.voiceReady=false;session.transferAllowed=false;session.lastNativeRxMs=0L;session.lastNativeCallerMs=0L;report("Açılıyor: "+(url?.let{Uri.parse(it).host}?:""))
            }
            override fun onPageFinished(view:WebView,url:String?){
                if(trusted(url)){loaded=true;report("ChatGPT yüklendi • mikrofon başlangıcı hazırlanıyor") }
            }
            override fun onRenderProcessGone(view:WebView,detail:RenderProcessGoneDetail):Boolean{
                rendererGone=true;closed=true;loaded=false
                handler.removeCallbacksAndMessages(null)
                session.micReady=false;session.voiceReady=false
                session.input.clear();session.output.clear()
                report("Tarayıcı işlemi durdu")
                runCatching{(view.parent as? android.view.ViewGroup)?.removeView(view);view.destroy()}
                return true
            }
            override fun onReceivedError(view:WebView,request:WebResourceRequest,error:WebResourceError){
                if(request.isForMainFrame){loaded=false;session.voiceReady=false;report("Sayfa hatası: "+error.errorCode)}
            }
            override fun onReceivedHttpError(view:WebView,request:WebResourceRequest,error:WebResourceResponse){
                if(request.isForMainFrame){loaded=false;session.voiceReady=false;report("HTTP "+error.statusCode)}
            }
            override fun onReceivedSslError(view:WebView,handler:SslErrorHandler,error:android.net.http.SslError){
                handler.cancel();loaded=false;session.voiceReady=false;report("HTTPS bağlantısı doğrulanamadı")
            }
        }
        web.webChromeClient=object:WebChromeClient(){
            // Never fall back to a physical microphone while routing the caller.
            override fun onPermissionRequest(request:PermissionRequest){
                request.deny();report("ChatGPT gerçek mikrofon istedi • dijital kaynak henüz kabul edilmedi")
            }
        }
        if(warmed==null)web.loadUrl("https://chatgpt.com/")
        else report("Önceden yüklenen ChatGPT hazır")
        handler.post(pump)
    }
    fun retryMic(){
        if(closed||KolBrowserBus.session!==session||!session.transferAllowed)return
        web.settings.mediaPlaybackRequiresUserGesture=false
        if(!installed){nextInstall=0;installAttempts=0;return}
        if(trusted(web.url))web.evaluateJavascript("window.__kolDigitalMic?.prepareMic()",null)
    }
    fun endVoice(done:()->Unit){
        if(closed||!trusted(web.url)){done();return}
        web.evaluateJavascript("Boolean(window.__kolDigitalMic?.endVoice())"){done()}
    }
    override fun close(){
        session.inputSignal=null;pcmReply=null
        runCatching{KolWarmRelay.remove(web)}
        if(rendererGone){session.transferAllowed=false;session.input.clear();session.output.clear();return}
        closed=true;handler.removeCallbacksAndMessages(null);session.micReady=false;session.voiceReady=false;session.transferAllowed=false;session.input.clear();session.output.clear()
        runCatching{if(trusted(web.url))web.evaluateJavascript("window.__kolDigitalMic?.stop()",null)}
        runCatching{(web.parent as? android.view.ViewGroup)?.removeView(web);web.stopLoading();web.destroy()}
    }
}