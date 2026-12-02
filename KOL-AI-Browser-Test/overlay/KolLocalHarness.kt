package io.github.sparkcyf.voicesipagent.app
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebResourceRequest
import org.json.JSONArray
import org.json.JSONTokener
internal class KolLocalHarness(ctx:Context):AutoCloseable {
    val web=WebView(ctx)
    private val handler=Handler(Looper.getMainLooper())
    private var closed=false
    private var busy=false
    private var loaded=false
    private val url="file:///android_asset/kol-pcm-test.html"
    private val pump=object:Runnable {
        override fun run(){
            if(closed)return
            val s=KolBrowserBus.session
            if(loaded&&!busy&&s!=null&&!KolBrowserBus.digital){
                val frames=mutableListOf<ByteArray>();repeat(4){s.input.poll()?.let{frames.add(it)}}
                if(frames.isNotEmpty())exchange(frames){result->
                    if(KolBrowserBus.session===s&&result!=null){result.forEach{KolPcm.offer(s.output,it)};s.lastGood=System.nanoTime()}
                }
            }
            handler.postDelayed(this,20)
        }
    }
    init {
        web.settings.apply{javaScriptEnabled=true;blockNetworkLoads=true;allowFileAccess=false;allowContentAccess=false;domStorageEnabled=false}
        web.webViewClient=object:WebViewClient(){
            override fun shouldOverrideUrlLoading(view:WebView,request:WebResourceRequest)=true
            override fun onPageFinished(view:WebView,finishedUrl:String){if(finishedUrl==url&&!closed)loaded=true}
        }
        web.loadUrl(url);handler.post(pump)
    }
    private fun exchange(frames:List<ByteArray>,done:(List<ByteArray>?)->Unit){
        if(closed||busy||!loaded){done(null);return}
        busy=true
        val arr=JSONArray();frames.forEach{arr.put(Base64.encodeToString(it,Base64.NO_WRAP))}
        web.evaluateJavascript("JSON.stringify(window.kolEcho($arr))"){raw->
            busy=false
            if(closed)return@evaluateJavascript
            val result=runCatching{
                val parsed=JSONTokener(raw?:"null").nextValue() as String
                val values=JSONArray(parsed);require(values.length()==frames.size)
                List(values.length()){i->Base64.decode(values.getString(i),Base64.NO_WRAP).also{require(it.size==KolPcm.BYTES)}}
            }.getOrNull()
            done(result)
        }
    }
    fun selfTest(done:(Boolean)->Unit){
        if(KolBrowserBus.session!=null||KolBrowserBus.digital){done(false);return}
        val frames=List(4){j->KolPcm.encode(ShortArray(480){i->((i*191+j*31)%65536-32768).toShort()})}
        exchange(frames){result->val ok=result!=null&&frames.indices.all{frames[it].contentEquals(result[it])};KolBrowserBus.verified(ok);done(ok)}
    }
    override fun close(){closed=true;handler.removeCallbacksAndMessages(null);KolBrowserBus.verified(false);web.stopLoading();web.destroy()}
}