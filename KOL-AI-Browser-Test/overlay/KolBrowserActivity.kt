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
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        val layout=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
        val notice=TextView(this).apply{text="KØL Browser • kişisel uyumluluk testi • telefon sesi bağlı değil";setPadding(16,16,16,16)}
        layout.addView(notice)
        val controls=LinearLayout(this)
        fun button(label:String,click:()->Unit){controls.addView(Button(this).apply{text=label;setOnClickListener{click()}})}
        button("Ana sayfa"){web.loadUrl("https://chatgpt.com/")}
        button("Tarayıcıda aç"){runCatching{startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("https://chatgpt.com/")))}}
        button("Kapat"){finish()};layout.addView(controls)
        web=WebView(this);layout.addView(web,LinearLayout.LayoutParams(-1,0,1f));setContentView(layout)
        web.settings.apply{javaScriptEnabled=true;domStorageEnabled=true;allowFileAccess=false;allowContentAccess=false;mixedContentMode=android.webkit.WebSettings.MIXED_CONTENT_NEVER;javaScriptCanOpenWindowsAutomatically=false;setSupportMultipleWindows(false)}
        web.webViewClient=object:WebViewClient(){
            override fun shouldOverrideUrlLoading(view:WebView,request:WebResourceRequest):Boolean{
                val u=request.url
                return u.scheme!="https"||u.host !in setOf("chatgpt.com","auth.openai.com","auth0.openai.com")
            }
            override fun onReceivedSslError(view:WebView,handler:android.webkit.SslErrorHandler,error:android.net.http.SslError){handler.cancel()}
        }
        web.webChromeClient=object:WebChromeClient(){override fun onPermissionRequest(request:PermissionRequest){request.deny()}}
        web.loadUrl("https://chatgpt.com/")
    }
    override fun onDestroy(){if(::web.isInitialized){web.stopLoading();web.destroy()};super.onDestroy()}
}
