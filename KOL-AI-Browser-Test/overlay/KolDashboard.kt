package io.github.sparkcyf.voicesipagent.app
import android.content.Context
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.webkit.*
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import androidx.webkit.JavaScriptReplyProxy
import org.json.JSONObject
import java.io.ByteArrayInputStream
import android.os.Handler
import android.os.Looper

// Synthetic local origin; never attach this bridge to ChatGPT. No outbound web requests.
internal class KolDashboard(private val ctx:Context,private val snapshot:()->JSONObject,private val control:(String)->Unit):AutoCloseable{
    private val origin="https://kol-dashboard.invalid"
    val web=WebView(ctx)
    @Volatile private var bundle=KolWebBundle.get(ctx)
    private var closed=false
    private var printing=false
    private var dialogOpen=false
    private var lastPrint=0L
    private var lastCommand=0L
    private val handler=Handler(Looper.getMainLooper())
    private fun send(reply:JavaScriptReplyProxy,o:JSONObject){if(!closed)runCatching{reply.postMessage(o.toString())}}
    private fun notify(reply:JavaScriptReplyProxy,s:String)=send(reply,JSONObject().put("type","message").put("message",s))
    private fun confirm(title:String,body:String,yes:()->Unit){
        if(dialogOpen||closed)return
        dialogOpen=true
        AlertDialog.Builder(ctx).setTitle(title).setMessage(body).setNegativeButton("İptal",null).setPositiveButton("Onayla"){_,_->yes()}.create().apply{setOnDismissListener{dialogOpen=false};show()}
    }
    private fun load(){if(!closed){bundle=KolWebBundle.get(ctx);web.loadUrl(origin+"/index.html")}}
    private val auto=object:Runnable{override fun run(){
        if(closed)return
        if(KolExtensionConfig.idle()&&!dialogOpen&&!printing)KolWebBundle.refresh(ctx){if(KolExtensionConfig.idle()&&!dialogOpen&&!printing&&KolWebBundle.get(ctx).revision!=bundle.revision)load()}
        handler.postDelayed(this,60000)
    }}
    init{
        web.settings.apply{javaScriptEnabled=true;domStorageEnabled=false;allowFileAccess=false;allowContentAccess=false;mixedContentMode=WebSettings.MIXED_CONTENT_NEVER_ALLOW;javaScriptCanOpenWindowsAutomatically=false;setSupportMultipleWindows(false);cacheMode=WebSettings.LOAD_NO_CACHE}
        web.webChromeClient=object:WebChromeClient(){override fun onPermissionRequest(request:PermissionRequest){request.deny()}}
        web.webViewClient=object:WebViewClient(){
            override fun shouldOverrideUrlLoading(view:WebView,request:WebResourceRequest)=true
            override fun shouldInterceptRequest(view:WebView,request:WebResourceRequest):WebResourceResponse{
                val u=request.url;val n=u.path?.removePrefix("/").orEmpty()
                val s=if(u.scheme=="https"&&u.host=="kol-dashboard.invalid"&&u.port==-1&&u.query==null&&request.method=="GET")bundle.files[n] else null
                if(s==null)return WebResourceResponse("text/plain","UTF-8",403,"Forbidden",emptyMap(),ByteArrayInputStream(ByteArray(0)))
                val mime=when{n.endsWith(".html")->"text/html";n.endsWith(".css")->"text/css";else->"application/javascript"}
                return WebResourceResponse(mime,"UTF-8",200,"OK",mapOf("Cache-Control" to "no-store","Content-Security-Policy" to "default-src 'none'; script-src 'self'; style-src 'self'; connect-src 'none'; base-uri 'none'; form-action 'none'; frame-src 'none'"),ByteArrayInputStream(s.toByteArray(Charsets.UTF_8)))
            }
            override fun onReceivedSslError(view:WebView,handler:SslErrorHandler,error:android.net.http.SslError){handler.cancel()}
        }
        if(WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)){
            WebViewCompat.addWebMessageListener(web,"KolNative",setOf(origin)){_,msg,source,isMain,reply->
                if(!closed&&isMain&&source.scheme=="https"&&source.host=="kol-dashboard.invalid"&&source.port==-1&&web.url==origin+"/index.html"){
                    val raw=msg.data.orEmpty();if(raw.length<=340000)runCatching{val o=JSONObject(raw);require(raw.length<=16000||o.optString("command")=="printRaster");handle(o,reply)}.onFailure{notify(reply,"İşlem reddedildi: "+it.javaClass.simpleName)}
                }
            }
            load();handler.postDelayed(auto,1000)
        }else web.loadData("<p>WebView güncellemesi gerekli. Yerel kurulum ekranını kullanın.</p>","text/html","UTF-8")
    }
    private fun handle(o:JSONObject,reply:JavaScriptReplyProxy){
        val cmd=o.getString("command");val a=o.optJSONObject("args")?:JSONObject()
        fun text()=a.getString("text").trim().also{require(it.length in 1..6000)}
        if(cmd=="state"){send(reply,snapshot().put("type","state").put("rasterPrint",true).put("audioDiagnostic",true).put("diagnosticStatus",KolAudioDiagnostic.state()).put("webRevision",bundle.revision).put("configRevision",KolExtensionConfig.get(ctx).revision).put("updateStatus",KolWebBundle.status));return}
        val now=android.os.SystemClock.elapsedRealtime();if(now-lastCommand<250)return;lastCommand=now
        when(cmd){
            "setup","browser"->control(cmd)
            "start","stop","hangup"->confirm("Telefon motoru",cmd+" işlemini onayla"){control(cmd)}
            "update"->KolWebBundle.refresh(ctx){if(KolExtensionConfig.idle()&&!dialogOpen&&!printing&&KolWebBundle.get(ctx).revision!=bundle.revision)load() else notify(reply,KolWebBundle.status)}
            "rollback"->confirm("Web geri dönüş","Önceki web sürümü açılsın mı?"){if(KolWebBundle.rollback(ctx))load() else notify(reply,"Geri dönüş başarısız")}
            "settingsRefresh"->KolExtensionConfig.refresh(ctx){notify(reply,it)}
            "settingsRollback"->confirm("Ayarlar","Önceki ayarlar uygulansın mı?"){notify(reply,runCatching{KolExtensionConfig.rollback(ctx)}.getOrDefault("Geri dönüş başarısız"))}
            "diagnosticArm"->{val n=a.getString("number");confirm("Yalnız kendi test araman","Belirtilen numaradan 2 dakika içinde gelecek tek aramada yalnız yapay zekâ çıkışı kaydedilir. En fazla 30 saniye, RAM içinde, yükleme yok."){notify(reply,runCatching{KolAudioDiagnostic.arm(n);"Test hazır"}.getOrElse{it.message?:"Test reddedildi"})}}
            "diagnosticPlay"->{val which=a.getString("which");notify(reply,runCatching{KolAudioDiagnostic.play(which);"Test sesi çalıyor"}.getOrElse{it.message?:"Kayıt yok"})}
            "diagnosticCopy"->{val t=KolAudioDiagnostic.reportText();(ctx.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("PCM V4",t));notify(reply,"PCM raporu kopyalandı")}
            "diagnosticClear"->{KolAudioDiagnostic.clear();notify(reply,"Test silindi")}
            "audioSet"->{val m=a.getString("mode");val f=a.getInt("frames");val g=a.getInt("gain");confirm("Ses testi","Sonraki arama: "+m+" / "+f+" kare / %"+g){notify(reply,if(runCatching{KolAudioPolicy.set(ctx,m,f,g)}.isSuccess)"Sonraki aramada uygulanacak" else "Ayar reddedildi")}}
            "draft"->confirm("Yerel sipariş","Son taslağı göster?"){send(reply,JSONObject().put("type","draft").put("text",KolBrowserBus.pendingDraft))}
            "history"->confirm("Yerel geçmiş","Geçmişi göster?"){Thread{val t=runCatching{KolLocalOrders.history(ctx).take(15).joinToString("\n\n").take(50000)}.getOrDefault("");handler.post{send(reply,JSONObject().put("type","history").put("text",t))}}.start()}
            "save"->{val t=text();confirm("Sipariş kaydet",t.take(500)){Thread{val ok=runCatching{KolLocalOrders.save(ctx,t)}.isSuccess;handler.post{notify(reply,if(ok)"Kaydedildi" else "Kayıt hatası")}}.start()}}
            "sms"->{val t=text();confirm("SMS taslağı",t.take(500)){runCatching{ctx.startActivity(Intent(Intent.ACTION_SENDTO,Uri.parse("smsto:")).putExtra("sms_body",t))}.onFailure{notify(reply,"SMS açılamadı")}}}
            "printRaster"->{
                val ip=a.getString("ip");val proto=a.getString("protocol");require(KolExtensionConfig.idle()&&KolEpsonPrinter.isLocalIp(ip)&&proto in setOf("http","https"))
                if(printing||dialogOpen||now-lastPrint<5000)return
                val raster=KolEpsonPrinter.parseRaster(a.getJSONArray("chunks"))
                val image=raster.preview()
                val view=android.widget.ImageView(ctx).apply{setImageBitmap(image);adjustViewBounds=true;setBackgroundColor(android.graphics.Color.WHITE);contentDescription="Yazdırılacak fiş"}
                val scroll=android.widget.ScrollView(ctx).apply{addView(view)}
                dialogOpen=true
                AlertDialog.Builder(ctx).setTitle("Epson "+proto+"://"+ip).setView(scroll).setNegativeButton("İptal",null).setPositiveButton("Yazdır"){_,_->
                    if(!printing&&KolExtensionConfig.idle()){
                        printing=true;lastPrint=android.os.SystemClock.elapsedRealtime();Thread{val result=runCatching{KolEpsonPrinter.send(raster,ip,proto)}.getOrElse{"Epson: "+it.javaClass.simpleName+" • fişi kontrol et"};handler.post{printing=false;notify(reply,result)}}.start()
                    }
                }.create().apply{setOnDismissListener{dialogOpen=false;view.setImageDrawable(null);image.recycle()};show()}
            }
            "print"->{val t=text();val ip=a.getString("ip");val proto=a.getString("protocol");val font=a.getInt("font");require(KolExtensionConfig.idle()&&KolEpsonPrinter.isLocalIp(ip)&&proto in setOf("http","https")&&font in 22..36&&!t.startsWith("INGEN BESTILLING"));if(printing||now-lastPrint<5000)return
                confirm("Epson "+proto+"://"+ip,t.take(500)){if(!printing){printing=true;lastPrint=android.os.SystemClock.elapsedRealtime();Thread{val result=runCatching{KolEpsonPrinter.print("KØL Grill & Pizza",t,font,ip,proto)}.getOrElse{"Epson: "+it.javaClass.simpleName+" • fişi kontrol et, otomatik tekrar yok"};handler.post{printing=false;notify(reply,result)}}.start()}}
            }
            else->notify(reply,"Bilinmeyen komut")
        }
    }
    override fun close(){closed=true;handler.removeCallbacksAndMessages(null);runCatching{web.stopLoading();web.destroy()}}
}
