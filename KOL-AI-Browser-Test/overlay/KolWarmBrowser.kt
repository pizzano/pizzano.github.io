package io.github.sparkcyf.voicesipagent.app

import android.content.Context
import android.content.MutableContextWrapper
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.net.Uri
import android.webkit.*
import android.view.ViewGroup

// Main-thread-owned, single fresh, idle page. Never starts Voice or captures audio.
internal object KolWarmBrowser {
    private val handler=Handler(Looper.getMainLooper())
    private var slot:WebView?=null
    private var context:MutableContextWrapper?=null
    private var created=0L
    private var ready=false
    private var checking=false
    private var generation=0
    private var nextAllowed=0L
    private var preparedConfig:String?=null
    private var nextHealth=0L
    var status="Ön yükleme bekliyor"
        private set
    fun trusted(url:String?):Boolean=runCatching{
        val u=Uri.parse(url.orEmpty())
        u.scheme=="https"&&u.host=="chatgpt.com"&&(u.port==-1||u.port==443)
    }.getOrDefault(false)
    fun configure(web:WebView){
        web.settings.apply{
            javaScriptEnabled=true;domStorageEnabled=true;allowFileAccess=false;allowContentAccess=false
            mixedContentMode=WebSettings.MIXED_CONTENT_NEVER_ALLOW
            setSupportMultipleWindows(false);javaScriptCanOpenWindowsAutomatically=false
            mediaPlaybackRequiresUserGesture=false
        }
        CookieManager.getInstance().apply{setAcceptCookie(true);setAcceptThirdPartyCookies(web,true)}
    }
    fun ensure(ctx:Context){
        if(KolBrowserBus.session!=null)return
        if(!KolBrowserBus.ready()){if(slot!=null)clear();return}
        val now=SystemClock.elapsedRealtime()
        if(slot!=null){if(preparedConfig!=null&&preparedConfig!=KolExtensionConfig.get(ctx).browserJson().toString()&&!ready){clear()}else{if(!checking&&(!ready||now>=nextHealth))slot?.let{probe(it,generation)};return}}
        if(now<nextAllowed)return
        clear()
        val wrapper=MutableContextWrapper(ctx.applicationContext)
        val w=runCatching{WebView(wrapper)}.getOrElse{status="Ön yükleme yok • normal bağlantı";nextAllowed=now+15000;return}
        slot=w;context=wrapper;created=now;ready=false;status="ChatGPT hazırlanıyor"
        val g=++generation
        fun fail(message:String){
            if(slot!==w||generation!=g)return
            clear();nextAllowed=SystemClock.elapsedRealtime()+15000;status=message
        }
        configure(w)
        if(runCatching{KolWarmRelay.install(w)}.isFailure){fail("Dijital köprü hazırlanamadı");return}
        w.webChromeClient=object:WebChromeClient(){
            override fun onPermissionRequest(request:PermissionRequest){request.deny()}
        }
        w.webViewClient=object:WebViewClient(){
            override fun shouldInterceptRequest(view:WebView,request:WebResourceRequest):WebResourceResponse?=KolWorkletAsset.response(ctx,request)
            override fun shouldOverrideUrlLoading(view:WebView,request:WebResourceRequest):Boolean{
                val u=request.url
                return request.isForMainFrame&&!(u.scheme=="https"&&(u.port==-1||u.port==443)&&u.host in setOf("chatgpt.com","www.chatgpt.com","auth.openai.com","auth0.openai.com","login.openai.com","openai.com"))
            }
            override fun onPageStarted(view:WebView,url:String?,favicon:android.graphics.Bitmap?){ready=false;checking=false}
            override fun onPageFinished(view:WebView,url:String?){if(trusted(url))probe(w,g)}
            override fun onReceivedError(view:WebView,request:WebResourceRequest,error:WebResourceError){
                if(request.isForMainFrame)fail("Ön yükleme başarısız • normal bağlantı")
            }
            override fun onReceivedHttpError(view:WebView,request:WebResourceRequest,error:WebResourceResponse){
                if(request.isForMainFrame)fail("Ön yükleme HTTP hatası • normal bağlantı")
            }
            override fun onReceivedSslError(view:WebView,handler:SslErrorHandler,error:android.net.http.SslError){
                handler.cancel();fail("Ön yükleme HTTPS hatası • normal bağlantı")
            }
            override fun onRenderProcessGone(view:WebView,detail:RenderProcessGoneDetail):Boolean{
                fail("Ön yükleme yeniden hazırlanacak");return true
            }
        }
        w.loadUrl("https://chatgpt.com/")
        handler.postDelayed({if(slot===w&&generation==g&&!ready)status="ChatGPT giriş / sayfa bekleniyor"},20000)
    }
    private fun probe(w:WebView,g:Int){
        if(slot!==w||generation!=g||checking||!trusted(w.url))return
        checking=true
        w.evaluateJavascript("""Boolean((location.pathname==='/'||!!window.__kolDigitalMic)&&document.readyState!=='loading'&&document.body&&!document.querySelector('[data-message-author-role="assistant"],[data-message-author-role="user"]')&&typeof window.KolPcmV4?.postMessage==='function'&&document.querySelector('button[data-testid="voice-mode-button"],button[data-testid="composer-voice-button"],#prompt-textarea,[contenteditable="true"][role="textbox"],textarea[placeholder*="ChatGPT"]'))"""){result->
            if(slot!==w||generation!=g)return@evaluateJavascript
            checking=false
            if(result=="true"){
                val config=KolExtensionConfig.get(w.context).browserJson().toString()
                val body=w.context.assets.open("kol-digital-mic.js").bufferedReader().use{it.readText()}
                val js="(function(){if(location.origin!=='https://chatgpt.com')return false;if(!window.__kolDigitalMic){const kolConfig="+config+";\n"+body+"\n}return Boolean(window.__kolDigitalMic?.warmVoice());})()"
                checking=true
                w.evaluateJavascript(js){staged->
                    if(slot!==w||generation!=g)return@evaluateJavascript
                    checking=false;preparedConfig=config
                    ready=staged=="true";nextHealth=SystemClock.elapsedRealtime()+3000
                    status=if(ready)"ChatGPT sayfası ve sanal mikrofon hazır" else "ChatGPT hazırlanıyor"
                    if(!ready)handler.postDelayed({probe(w,g)},250)
                }
            }
            else handler.postDelayed({probe(w,g)},250)
        }
    }
    fun peek()=slot
    fun isReady()=ready
    fun take(activity:Context):WebView?{
        val w=slot?:return null
        if(!trusted(w.url)||(!ready&&Uri.parse(w.url.orEmpty()).path!="/")){
            clear();return null
        }
        generation++;handler.removeCallbacksAndMessages(null)
        slot=null;ready=false;checking=false;preparedConfig=null
        context?.baseContext=activity;context=null
        status="Önceden açılan sayfa kullanılıyor"
        return w
    }
    fun clear(){
        generation++;handler.removeCallbacksAndMessages(null)
        val w=slot;slot=null;context=null;ready=false;checking=false;preparedConfig=null
        if(w!=null){
            runCatching{KolWarmRelay.remove(w);(w.parent as? ViewGroup)?.removeView(w);w.stopLoading();w.destroy()}
        }
        status="Ön yükleme bekliyor"
    }
}
