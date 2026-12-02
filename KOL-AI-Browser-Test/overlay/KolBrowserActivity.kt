package io.github.sparkcyf.voicesipagent.app

import android.app.Activity
import android.os.Bundle
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.PermissionRequest
import android.content.Intent
import android.net.Uri
import android.widget.LinearLayout
import android.widget.Button
import android.widget.TextView

// This is a compatibility browser, not an automated consumer ChatGPT integration.
// No privileged interfaces, script injection, PCM, credentials, or telephony data cross this boundary.
class KolBrowserActivity:Activity(){
    private lateinit var web:WebView
    private var micEnabled=false
    private lateinit var micStatus:TextView
    private fun trusted(uri:Uri):Boolean=uri.scheme=="https"&&uri.host=="chatgpt.com"&&(uri.port==-1||uri.port==443)
    private fun hasMic():Boolean=checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)==android.content.pm.PackageManager.PERMISSION_GRANTED
    private fun enableMic(){
        if(!trusted(Uri.parse(web.url.orEmpty()))){micStatus.text="Önce chatgpt.com sayfasını açın";return}
        if(hasMic()){micEnabled=true;micStatus.text="Mikrofon izni hazır. Voice'u yeniden başlatın."}
        else requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO),79)
    }
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        val layout=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
        val notice=TextView(this).apply{text="KØL Browser • kişisel uyumluluk testi • telefon sesi bağlı değil";setPadding(16,16,16,16)}
        layout.addView(notice)
        micStatus=TextView(this).apply{text="Mikrofon: kapalı";setPadding(16,4,16,4)}
        layout.addView(micStatus)
        layout.addView(Button(this).apply{text="Mikrofonu etkinleştir";setOnClickListener{enableMic()}})
        val controls=LinearLayout(this)
        fun button(label:String,click:()->Unit){controls.addView(Button(this).apply{text=label;setOnClickListener{click()}})}
        button("Ana sayfa"){web.loadUrl("https://chatgpt.com/")}
        button("Tarayıcıda aç"){runCatching{startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("https://chatgpt.com/")))}}
        button("HTML teşhisini kopyala"){KolDomDiagnostic.copy(this,web)}
        layout.addView(Button(this).apply{text="WEB GELİŞTİRİCİ / HTML AĞACI";setOnClickListener{KolDomDiagnostic.inspectTree(this@KolBrowserActivity,web)}})
        button("Kapat"){finish()};layout.addView(controls)
        web=WebView(this);layout.addView(web,LinearLayout.LayoutParams(-1,0,1f));setContentView(layout)
        web.settings.apply{javaScriptEnabled=true;domStorageEnabled=true;allowFileAccess=false;allowContentAccess=false;mixedContentMode=android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW;javaScriptCanOpenWindowsAutomatically=false;setSupportMultipleWindows(false)}
        android.webkit.CookieManager.getInstance().apply{setAcceptCookie(true);setAcceptThirdPartyCookies(web,true)}
        web.webViewClient=object:WebViewClient(){
            override fun shouldOverrideUrlLoading(view:WebView,request:WebResourceRequest):Boolean{
                if(!request.isForMainFrame)return false
                val u=request.url
                val allowed=u.scheme=="https"&&(u.port==-1||u.port==443)&&u.host in setOf("chatgpt.com","www.chatgpt.com","auth.openai.com","auth0.openai.com","login.openai.com","openai.com","www.openai.com")
                if(!allowed)notice.text="Giriş yönlendirmesi: "+(u.host?:"bilinmeyen site")+" • Harici tarayıcıda açıp giriş yapın."
                return !allowed
            }
            override fun onPageStarted(view:WebView,url:String?,favicon:android.graphics.Bitmap?){notice.text="KØL Browser • "+(url?.let{Uri.parse(it).host}?:"");if(!trusted(Uri.parse(url.orEmpty()))){micEnabled=false;micStatus.text="Mikrofon: kapalı"}}
            override fun onReceivedError(view:WebView,request:WebResourceRequest,error:android.webkit.WebResourceError){if(request.isForMainFrame)notice.text="Sayfa açılamadı ("+error.errorCode+"). Tarayıcıda aç seçeneğini deneyin."}
            override fun onReceivedHttpError(view:WebView,request:WebResourceRequest,error:android.webkit.WebResourceResponse){if(request.isForMainFrame)notice.text="HTTP "+error.statusCode+" • Tarayıcıda aç seçeneğini deneyin."}
            override fun onReceivedSslError(view:WebView,handler:android.webkit.SslErrorHandler,error:android.net.http.SslError){handler.cancel();notice.text="Güvenli HTTPS bağlantısı doğrulanamadı."}
        }
        web.webChromeClient=object:WebChromeClient(){
            override fun onPermissionRequest(request:PermissionRequest){
                val audioOnly=request.resources.toSet()==setOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE)
                if(trusted(request.origin)&&trusted(Uri.parse(web.url.orEmpty()))&&audioOnly&&micEnabled&&hasMic()){
                    request.grant(arrayOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE))
                    micStatus.text="WebView mikrofon izni verildi"
                }else{
                    request.deny()
                    micStatus.text=when{
                        !trusted(request.origin)->"Mikrofon isteği başka bir adresten geldi; reddedildi."
                        !audioOnly->"Yalnızca mikrofon isteğine izin verilir."
                        !hasMic()->"Android mikrofon izni kapalı."
                        else->"Önce Mikrofonu etkinleştir düğmesine basın."
                    }
                }
            }
            override fun onPermissionRequestCanceled(request:PermissionRequest){
                if(trusted(request.origin))micStatus.text="Mikrofon isteği iptal edildi. Voice'u yeniden başlatın."
            }
        }
        web.loadUrl("https://chatgpt.com/")
    }
    override fun onRequestPermissionsResult(requestCode:Int,permissions:Array<out String>,grantResults:IntArray){
        super.onRequestPermissionsResult(requestCode,permissions,grantResults)
        if(requestCode==79){micEnabled=hasMic()&&trusted(Uri.parse(web.url.orEmpty()));micStatus.text=if(micEnabled)"Mikrofon izni hazır. Voice\u0027u yeniden başlatın." else "Mikrofon izni verilmedi."}
    }
    override fun onDestroy(){micEnabled=false;if(::web.isInitialized){web.stopLoading();web.destroy()};super.onDestroy()}
}
