package io.github.sparkcyf.voicesipagent.app

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebResourceRequest
import android.webkit.WebChromeClient
import android.webkit.PermissionRequest
import android.webkit.WebSettings
import android.webkit.RenderProcessGoneDetail
import org.json.JSONObject
import org.json.JSONTokener
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import android.util.Base64

// The update verifier is deliberately disabled until a trusted public key is provisioned.
// No downloaded JavaScript is executed on the authenticated ChatGPT WebView.
internal object KolExtensionHost {
    private const val TRUSTED_PUBLIC_KEY=""
    fun verifyUpdate(payload:ByteArray,signature:ByteArray):Boolean=runCatching{
        if(TRUSTED_PUBLIC_KEY.isBlank()||payload.size !in 1..65536||signature.size !in 1..1024)return false
        val key=KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(Base64.decode(TRUSTED_PUBLIC_KEY,Base64.DEFAULT)))
        Signature.getInstance("SHA256withRSA").run{initVerify(key);update(payload);verify(signature)}
    }.getOrDefault(false)
    fun test(ctx:Context,done:(String)->Unit){
        val code=runCatching{ctx.assets.open("kol-extension.js").bufferedReader().use{it.readText()}}.getOrElse{done("Eklenti dosyası bulunamadı");return}
        if(code.length>65536){done("Eklenti boyutu geçersiz");return}
        val w=runCatching{WebView(ctx.applicationContext)}.getOrElse{done("Eklenti motoru açılamadı");return}
        val handler=Handler(Looper.getMainLooper())
        var ended=false
        fun finish(result:String){
            if(ended)return
            ended=true;handler.removeCallbacksAndMessages(null)
            runCatching{w.stopLoading();w.destroy()}
            done(result)
        }
        w.settings.apply{
            javaScriptEnabled=true
            domStorageEnabled=false
            allowFileAccess=false
            allowContentAccess=false
            blockNetworkLoads=true
            mixedContentMode=WebSettings.MIXED_CONTENT_NEVER_ALLOW
            javaScriptCanOpenWindowsAutomatically=false
            setSupportMultipleWindows(false)
        }
        w.webChromeClient=object:WebChromeClient(){
            override fun onPermissionRequest(request:PermissionRequest){request.deny()}
        }
        w.webViewClient=object:WebViewClient(){
            override fun shouldOverrideUrlLoading(view:WebView,request:WebResourceRequest)=true
            override fun onRenderProcessGone(view:WebView,detail:RenderProcessGoneDetail):Boolean{finish("Eklenti motoru durdu");return true}
            override fun onPageFinished(view:WebView,url:String?){
                if(ended)return
                val input=JSONObject().put("type","selfTest").put("apiVersion",1)
                val script=code+"\n;JSON.stringify(window.KolExtension.onEvent("+input.toString()+"));"
                view.evaluateJavascript(script){raw->
                    val ok=runCatching{JSONObject(JSONTokener(raw?:"null").nextValue() as String).optBoolean("ok")}.getOrDefault(false)
                    finish(if(ok)"Yerel JS motoru hazır • uzak ayarları ayrı düğmeden güncelle" else "Eklenti testi başarısız")
                }
            }
        }
        handler.postDelayed({finish("Eklenti testi zaman aşımı")},3000)
        w.loadDataWithBaseURL(null,"<html><body></body></html>","text/html","UTF-8",null)
    }
}
