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

// Experimental duplex: only an explicitly armed session may send or receive PCM.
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
                    lastSession=null
                    publishReady(false)
                    web.loadUrl("https://chatgpt.com/")
                    handler.postDelayed(this,40)
                    return
                }
                lastSession=session
                val frames=JSONArray()
                if(session!=null)repeat(4){session.input.poll()?.let{frames.put(Base64.encodeToString(it,Base64.NO_WRAP))}}
                busy=true
                val activeJs=if(session!=null)"if(a.prepareMic()&&a.begin()&&a.status().prepared){a.tryVoice();}" else "a.prepareMic();"
                val js="JSON.stringify((()=>{if(location.origin!=='https://chatgpt.com'||!window.__kolDigitalMic)return {};const a=window.__kolDigitalMic;$activeJs const ok="+(if(frames.length()>0)"a.push($frames)" else "true")+";return {...a.status(),ok,output:a.take()};})())"
                web.evaluateJavascript(js){raw->
                    busy=false
                    if(closed||!loaded||!trusted(web.url)||!KolBrowserBus.digital)return@evaluateJavascript
                    val state=runCatching{JSONObject(JSONTokener(raw?:"null").nextValue() as String)}.getOrNull()
                    val available=state?.optBoolean("installed")==true&&state.optBoolean("activated")&&state.optBoolean("prepared")
                    publishReady(available)
                    packets=state?.optInt("packets")?:0
                    val micPrepared=state?.optBoolean("prepared")==true
                    val inputReady=state?.optBoolean("micReady")==true
                    val returnReady=state?.optBoolean("returnReady")==true
                    val returned=state?.optInt("remoteFrames")?:0
                    val clicks=state?.optInt("clicks")?:0
                    detail=if(session==null){
                        if(available)"Mikrofon etkin • ChatGPT hazır • test aramasını hazırla" else if(state?.optBoolean("installed")!=true)"Dijital mikrofon bileşeni yüklenmedi" else "Mikrofon bekliyor: oturum aç ve ChatGPT sayfasına bir kez dokun"
                    }else "Mikrofon etkin: $micPrepared • Voice: $clicks deneme • Giriş: $inputReady ($packets PCM) • Dönüş: $returnReady ($returned PCM)"
                    if(session!=null&&KolBrowserBus.session===session){
                        session.voiceReady=micPrepared&&inputReady&&returnReady
                        val output=state?.optJSONArray("output")
                        if(session.voiceReady&&output!=null){
                            repeat(minOf(output.length(),6)){i->
                                runCatching{Base64.decode(output.getString(i),Base64.NO_WRAP)}.getOrNull()?.takeIf{it.size==KolPcm.BYTES}?.let{KolPcm.offer(session.output,it)}
                            }
                        }
                        if(session.voiceReady&&state?.optBoolean("ok")==true&&(frames.length()>0||(output?.length()?:0)>0))session.lastGood=System.nanoTime()
                    }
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
            override fun onPageFinished(view:WebView,url:String?){loaded=trusted(url);if(loaded)detail="Sayfa yüklendi • dijital mikrofon kontrol ediliyor"}
            override fun onReceivedError(view:WebView,request:WebResourceRequest,error:WebResourceError){if(request.isForMainFrame){loaded=false;publishReady(false);detail="Sayfa hatası "+error.errorCode}}
            override fun onReceivedHttpError(view:WebView,request:WebResourceRequest,error:WebResourceResponse){if(request.isForMainFrame){loaded=false;publishReady(false);detail="HTTP "+error.statusCode}}
            override fun onReceivedSslError(view:WebView,handler:SslErrorHandler,error:android.net.http.SslError){handler.cancel();loaded=false;publishReady(false);detail="Güvenli HTTPS bağlantısı doğrulanamadı."}
        }
        web.webChromeClient=object:WebChromeClient(){
            override fun onProgressChanged(view:WebView,newProgress:Int){
                if(!loaded&&trusted(view.url)&&newProgress<100)detail="ChatGPT yükleniyor: %$newProgress"
            }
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