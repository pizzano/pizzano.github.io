package io.github.sparkcyf.voicesipagent.app

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.webkit.*
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

// Only created for a matched, explicitly armed test call, never for the normal browser.
internal class KolDigitalMicHarness(ctx:Context, private val session:KolBrowserBus.Session):AutoCloseable {
    val web=WebView(ctx)
    private val handler=Handler(Looper.getMainLooper())
    private var closed=false
    private var loaded=false
    private var checkingPage=false
    private var promptBusy=false
    private var promptStage=0
    private var promptFailed=false
    private val promptMarker="KOL-OPPSETT-"+session.id
    private val startupPrompt=runCatching{KolPrompt.load(ctx)+"\nOppsett-ID: "+promptMarker}.getOrNull()
    private val promptDeadline=android.os.SystemClock.elapsedRealtime()+35000L

    // Fill only the visible composer in a fresh chat; never overwrite a user's draft.
    // A send attempt is latched before dispatch so navigation cannot send it twice.
    fun preparePrompt(ready:()->Unit){
        if(closed||KolBrowserBus.session!==session||!loaded||!trusted(web.url)||promptBusy)return
        if(promptStage==3){ready();return}
        if(promptFailed)return
        val text=startupPrompt
        if(text==null||android.os.SystemClock.elapsedRealtime()>promptDeadline){
            promptFailed=true
            report("Prompt otomatik gönderilemedi • elle gönderip mikrofonu etkinleştir")
            return
        }
        val g=generation
        val stage=promptStage
        if(stage==1)promptStage=2
        promptBusy=true
        val js="""
            (() => {
              if(location.origin!=='https://chatgpt.com')return 'blocked';
              const text=${JSONObject.quote(text)}, marker=${JSONObject.quote(promptMarker)}, stage=$stage;
              const norm=s=>String(s||'').replace(/\s+/g,' ').trim();
              const shown=e=>!!e&&e.getClientRects().length>0;
              const turns=[...document.querySelectorAll('[data-message-author-role]')];
              const sent=turns.find(e=>e.getAttribute('data-message-author-role')==='user'&&norm(e.innerText||e.textContent).includes(marker));
              if(sent){
                const answer=turns.slice(turns.indexOf(sent)+1).find(e=>e.getAttribute('data-message-author-role')==='assistant'&&norm(e.innerText||e.textContent));
                const stop=[...document.querySelectorAll('button[data-testid="stop-button"],button[data-testid="stop-generating-button"]')].some(shown);
                return answer&&!stop?'ready':'waiting';
              }
              if(stage===2)return 'waiting';
              if(location.pathname!=='/'||turns.length)return 'blocked';
              const box=document.querySelector('#prompt-textarea');
              if(!shown(box))return 'retry';
              const value=()=>norm(box.value!==undefined?box.value:box.innerText||box.textContent);
              if(stage===0){
                if(value()===norm(text))return 'filled';
                if(value())return 'blocked';
                box.focus();
                if(box instanceof HTMLTextAreaElement){
                  Object.getOwnPropertyDescriptor(HTMLTextAreaElement.prototype,'value').set.call(box,text);
                  box.dispatchEvent(new Event('input',{bubbles:true}));
                }else if(box.isContentEditable){
                  document.execCommand('insertText',false,text);
                }else return 'blocked';
                return value()===norm(text)?'filled':'retry';
              }
              if(value()!==norm(text))return 'blocked';
              const send=document.querySelector('button[data-testid="send-button"]');
              if(!shown(send)||send.disabled||send.getAttribute('aria-disabled')==='true')return 'retry';
              send.click();
              return 'submitted';
            })()
        """.trimIndent()
        web.evaluateJavascript(js){raw->
            promptBusy=false
            if(closed||KolBrowserBus.session!==session||generation!=g)return@evaluateJavascript
            when(raw){
                "\"filled\""->{promptStage=1;report("Prompt hazır • gönderiliyor")}
                "\"submitted\"", "\"waiting\""->{promptStage=2;report("Prompt gönderildi • ChatGPT hazırlanıyor")}
                "\"ready\""->{promptStage=3;report("Prompt hazır • Voice başlatılıyor");ready()}
                "\"retry\""->{if(stage==1)promptStage=1}
                "\"blocked\""->{promptFailed=true;report("Otomatik prompt durdu • yeni sohbeti kontrol edip elle gönder")}
                else->{if(stage==0)report("Prompt alanı bekleniyor")}
            }
        }
    }
    fun whenPageVisible(ready:()->Unit){
        if(closed||!loaded||checkingPage||!trusted(web.url)||KolBrowserBus.session!==session)return
        checkingPage=true
        val g=generation
        web.evaluateJavascript("Boolean(document.readyState==='complete' && document.body && document.body.innerText.trim().length>0 && document.querySelector('button'))"){result->
            checkingPage=false
            if(!closed&&generation==g&&loaded&&trusted(web.url)&&KolBrowserBus.session===session&&result=="true")ready()
        }
    }
    private var busy=false
    private var generation=0
    private var installed=false
    private var installAttempts=0
    private var nextInstall=0L
    private val script=ctx.assets.open("kol-digital-mic.js").bufferedReader().use{it.readText()}
    @Volatile var detail="ChatGPT sayfası açılıyor"
        private set
    private fun report(message:String){detail=message;session.browserDetail=message}
    private fun trusted(url:String?):Boolean=runCatching{
        val u=Uri.parse(url?:return false)
        u.scheme=="https"&&u.host=="chatgpt.com"&&(u.port==-1||u.port==443)
    }.getOrDefault(false)
    private fun valid(g:Int)=!closed&&generation==g&&loaded&&trusted(web.url)&&KolBrowserBus.session===session&&session.transferAllowed

    private fun installOnLoadedPage(){
        if(closed||busy||!loaded||!trusted(web.url)||KolBrowserBus.session!==session||!session.transferAllowed)return
        val g=generation
        busy=true
        // Do not replace browser media functions before ChatGPT has rendered its own page.
        web.evaluateJavascript("Boolean(document.body && document.body.innerText.trim().length>0 && document.querySelector('button'))"){visible->
            if(!valid(g)){busy=false;return@evaluateJavascript}
            if(visible!="true"){
                busy=false;report("ChatGPT sayfasının görünmesi bekleniyor")
                nextInstall=android.os.SystemClock.elapsedRealtime()+200
            }else{
                installAttempts++
                report("Dijital mikrofon hazırlanıyor")
                web.evaluateJavascript(script+"\n;Boolean(window.__kolDigitalMic)"){result->
                    busy=false
                    if(!valid(g))return@evaluateJavascript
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
            if(!busy&&loaded&&trusted(web.url)&&session.transferAllowed){
                if(!installed){
                    if(installAttempts<3&&android.os.SystemClock.elapsedRealtime()>=nextInstall)installOnLoadedPage()
                }else{
                    val g=generation
                    val frames=JSONArray()
                    repeat(4){session.input.poll()?.let{frames.put(Base64.encodeToString(it,Base64.NO_WRAP))}}
                    busy=true
                    val js="JSON.stringify((()=>{if(location.origin!=='https://chatgpt.com'||!window.__kolDigitalMic)return {};const a=window.__kolDigitalMic;if(a.prepareMic()&&a.begin()&&a.status().prepared){a.tryVoice();}const ok="+(if(frames.length()>0)"a.push($frames)" else "true")+";return {...a.status(),ok,output:a.take()};})())"
                    web.evaluateJavascript(js){raw->
                        busy=false
                        if(!valid(g))return@evaluateJavascript
                        val state=runCatching{JSONObject(JSONTokener(raw?:"null").nextValue() as String)}.getOrNull()
                        val micPrepared=state?.optBoolean("prepared")==true
                        val inputReady=state?.optBoolean("micReady")==true
                        val returnReady=state?.optBoolean("returnReady")==true
                        val clicks=state?.optInt("clicks")?:0
                        val inCount=state?.optInt("packets")?:0
                        val outCount=state?.optInt("remoteFrames")?:0
                        session.micReady=micPrepared&&inputReady
                        val wasReady=session.voiceReady
                        session.voiceReady=session.micReady&&returnReady
                        if(session.voiceReady&&!wasReady){
                            session.lastGood=System.nanoTime()
                            if(session.connectedInMs==0L)session.connectedInMs=(session.lastGood-session.startedAt)/1_000_000L
                        }
                        report(when{
                            !micPrepared->"Mikrofon bekliyor • gerekirse sayfaya bir kez dokun"
                            !inputReady->"Mikrofon etkin • Voice başlatılıyor ($clicks deneme); gerekirse mavi düğmeye bas"
                            !returnReady->"Voice giriş hazır • cevap sesi bekleniyor"
                            else->"Çift yönlü ses hazır • Giriş: $inCount / Dönüş: $outCount PCM"
                        })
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
        web.settings.apply{
            javaScriptEnabled=true;domStorageEnabled=true;allowFileAccess=false;allowContentAccess=false
            mixedContentMode=WebSettings.MIXED_CONTENT_NEVER_ALLOW
            setSupportMultipleWindows(false);javaScriptCanOpenWindowsAutomatically=false
            // User explicitly armed this test session. This does not grant Android mic permission or fake a gesture.
            mediaPlaybackRequiresUserGesture=true
        }
        CookieManager.getInstance().apply{setAcceptCookie(true);setAcceptThirdPartyCookies(web,true)}
        web.webViewClient=object:WebViewClient(){
            override fun shouldOverrideUrlLoading(view:WebView,request:WebResourceRequest):Boolean{
                if(!request.isForMainFrame)return false
                val u=request.url
                val allowed=u.scheme=="https"&&(u.port==-1||u.port==443)&&u.host in setOf("chatgpt.com","www.chatgpt.com","auth.openai.com","auth0.openai.com","login.openai.com","openai.com","www.openai.com")
                if(!allowed)report("Giriş yönlendirmesi engellendi: "+(u.host?:"bilinmiyor"))
                return !allowed
            }
            override fun onPageStarted(view:WebView,url:String?,favicon:android.graphics.Bitmap?){
                generation++;loaded=false;busy=false;installed=false;installAttempts=0;nextInstall=0
                session.micReady=false;session.voiceReady=false;report("Açılıyor: "+(url?.let{Uri.parse(it).host}?:""))
            }
            override fun onPageFinished(view:WebView,url:String?){
                if(trusted(url)){loaded=true;report("ChatGPT yüklendi • mikrofon başlangıcı hazırlanıyor") }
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
        web.loadUrl("https://chatgpt.com/")
        handler.post(pump)
    }
    fun retryMic(){
        if(closed||KolBrowserBus.session!==session||!session.transferAllowed)return
        web.settings.mediaPlaybackRequiresUserGesture=false
        if(!installed){nextInstall=0;installAttempts=0;return}
        if(trusted(web.url))web.evaluateJavascript("window.__kolDigitalMic?.prepareMic()",null)
    }
    override fun close(){
        closed=true;handler.removeCallbacksAndMessages(null);session.micReady=false;session.voiceReady=false;session.transferAllowed=false;session.input.clear();session.output.clear()
        if(trusted(web.url))web.evaluateJavascript("window.__kolDigitalMic?.stop()",null)
        web.stopLoading();web.destroy()
    }
}