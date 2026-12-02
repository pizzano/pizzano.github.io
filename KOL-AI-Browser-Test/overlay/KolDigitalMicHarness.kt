package io.github.sparkcyf.voicesipagent.app

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.webkit.*
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

// Deliberately input-only. A successful PCM submission is not proof of remote recognition.
internal class KolDigitalMicHarness(ctx:Context):AutoCloseable {
    val web=WebView(ctx)
    private val handler=Handler(Looper.getMainLooper())
    private var closed=false
    private var busy=false
    private var loaded=false
    private var lastSession:KolBrowserBus.Session?=null
    private var ready=false
    @Volatile var detail="WebView hazırlanıyor"
        private set
    @Volatile var packets=0
        private set
    private fun trusted(url:String?):Boolean = runCatching {
        val u=Uri.parse(url?:return false)
        u.scheme=="https"&&u.host=="chatgpt.com"&&(u.port==-1||u.port==443)
    }.getOrDefault(false)
    private fun publishReady(value:Boolean){
        if(ready!=value){ready=value;if(KolBrowserBus.digital)KolBrowserBus.verified(value)}
    }
    private val pump=object:Runnable{
        override fun run(){
            if(closed)return
            if(loaded&&trusted(web.url)&&!busy&&KolBrowserBus.digital){
                val session=KolBrowserBus.session
                if(lastSession!=null&&session==null){
                    web.evaluateJavascript("window.__kolDigitalMic?.stop()",null)
                    publishReady(false)
                }
                lastSession=session
                val frames=JSONArray()
                if(session!=null)repeat(4){session.input.poll()?.let{frames.put(Base64.encodeToString(it,Base64.NO_WRAP))}}
                busy=true
                val js="JSON.stringify((()=>{if(location.origin!=='https://chatgpt.com'||!window.__kolDigitalMic)return {};const a=window.__kolDigitalMic;const ok="+(if(frames.length()>0)"a.push($frames)" else "true")+";return {...a.status(),ok};})())"
                web.evaluateJavascript(js){raw->
                    busy=false
                    if(closed||!loaded||!trusted(web.url)||!KolBrowserBus.digital)return@evaluateJavascript
                    val state=runCatching{JSONObject(JSONTokener(raw?:"null").nextValue() as String)}.getOrNull()
                    val r=state?.optBoolean("ready")==true
                    publishReady(r)
                    packets=state?.optInt("packets")?:0
                    detail=if(r)"Dijital mikrofon hazır • $packets PCM paketi" else "ChatGPT'de sesli sohbeti manuel başlat"
                    if(session!=null&&r&&state?.optBoolean("ok")==true&&frames.length()>0&&KolBrowserBus.session===session)session.lastGood=System.nanoTime()
                }
            }
            handler.postDelayed(this,40)
        }
    }
    init{
        web.settings.apply{javaScriptEnabled=true;domStorageEnabled=true;allowFileAccess=false;allowContentAccess=false;mixedContentMode=WebSettings.MIXED_CONTENT_NEVER_ALLOW;setSupportMultipleWindows(false);javaScriptCanOpenWindowsAutomatically=false;mediaPlaybackRequiresUserGesture=true}
        CookieManager.getInstance().apply{setAcceptCookie(true);setAcceptThirdPartyCookies(web,true)}
        web.webViewClient=object:WebViewClient(){
            override fun shouldOverrideUrlLoading(view:WebView,request:WebResourceRequest):Boolean {
                if(!request.isForMainFrame)return false
                val u=request.url
                val allowed=u.scheme=="https"&&(u.port==-1||u.port==443)&&u.host in setOf("chatgpt.com","www.chatgpt.com","auth.openai.com","auth0.openai.com","login.openai.com","openai.com","www.openai.com")
                if(!allowed){loaded=false;publishReady(false);KolBrowserBus.disarm();detail="Giriş yönlendirmesi: "+(u.host?:"bilinmeyen site")+" • Normal tarayıcıda giriş yöntemini kontrol edin."}
                return !allowed
            }
            override fun onPageStarted(view:WebView,url:String?,favicon:android.graphics.Bitmap?){loaded=false;publishReady(false);if(KolBrowserBus.digital)KolBrowserBus.disarm();detail="Açılıyor: "+(url?.let{Uri.parse(it).host}?:"")}
            override fun onPageFinished(view:WebView,url:String?){loaded=trusted(url)}
            override fun onReceivedError(view:WebView,request:WebResourceRequest,error:WebResourceError){if(request.isForMainFrame){loaded=false;publishReady(false);detail="Sayfa hatası "+error.errorCode}}
            override fun onReceivedHttpError(view:WebView,request:WebResourceRequest,error:WebResourceResponse){if(request.isForMainFrame){loaded=false;publishReady(false);detail="HTTP "+error.statusCode}}
            override fun onReceivedSslError(view:WebView,handler:SslErrorHandler,error:android.net.http.SslError){handler.cancel();loaded=false;publishReady(false);detail="Güvenli HTTPS bağlantısı doğrulanamadı."}
        }
        web.webChromeClient=object:WebChromeClient(){
            // A physical microphone or camera is never granted in digital mode.
            override fun onPermissionRequest(request:PermissionRequest){request.deny()}
        }
        if(WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)){
            val js=ctx.assets.open("kol-digital-mic.js").bufferedReader().use{it.readText()}
            WebViewCompat.addDocumentStartJavaScript(web,js,setOf("https://chatgpt.com"))
            web.loadUrl("https://chatgpt.com/")
            handler.post(pump)
        }else{detail="Android System WebView güncellemesi gerekli";web.loadData("DOCUMENT_START_SCRIPT unsupported","text/plain","UTF-8")}
    }
    override fun close(){closed=true;handler.removeCallbacksAndMessages(null);publishReady(false);if(KolBrowserBus.digital)KolBrowserBus.disarm();web.stopLoading();web.destroy()}
}