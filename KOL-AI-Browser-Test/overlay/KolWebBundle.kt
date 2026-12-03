package io.github.sparkcyf.voicesipagent.app
import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import java.util.concurrent.atomic.AtomicBoolean
internal object KolWebBundle {
    private const val SOURCE="https://raw.githubusercontent.com/pizzano/pizzano.github.io/kol-ai-v4-native-engine/KOL-AI-Browser-Test/v4/manifest.json"
    private val names=setOf("index.html","style.css","settings.js","audio.js","call.js","orders.js","printer.js","sms.js","app.js")
    data class Bundle(val revision:Int,val files:Map<String,String>)
    private val busy=AtomicBoolean(false)
    @Volatile var status="Paketli web"
        private set
    private fun parse(s:String):Bundle{
        require(s.toByteArray(Charsets.UTF_8).size<=262144)
        val o=JSONObject(s);require(o.getInt("api")==1)
        val rev=o.getInt("revision");require(rev in 1..1000000)
        val f=o.getJSONObject("files");require(f.keys().asSequence().toSet()==names)
        return Bundle(rev,names.associateWith{f.getString(it).also{v->require(v.length in 1..100000)}})
    }
    private fun prefs(ctx:Context)=ctx.getSharedPreferences("kol_web_v4",Context.MODE_PRIVATE)
    private fun bundled(ctx:Context)=ctx.assets.open("kol-web-bundle.json").bufferedReader().use{it.readText()}
    fun get(ctx:Context):Bundle=runCatching{parse(prefs(ctx).getString("active",null)?:bundled(ctx))}.getOrElse{parse(bundled(ctx))}
    @Synchronized fun rollback(ctx:Context):Boolean{
        if(!KolExtensionConfig.idle()||busy.get())return false
        val p=prefs(ctx);val raw=p.getString("previous",null)?:bundled(ctx)
        val next=parse(raw);val current=get(ctx)
        if(!p.edit().putString("active",raw).remove("previous").putInt("skip",maxOf(current.revision,p.getInt("skip",0))).commit())return false
        status="Web geri alındı • r"+next.revision;return true
    }
    fun refresh(ctx:Context,done:(Boolean)->Unit){
        if(!KolExtensionConfig.idle()||!busy.compareAndSet(false,true)){done(false);return}
        val app=ctx.applicationContext
        Thread{
            var changed=false
            try{
                val c=URL(SOURCE).openConnection() as HttpsURLConnection
                val raw=try{c.instanceFollowRedirects=false;c.connectTimeout=5000;c.readTimeout=5000;c.useCaches=false;require(c.responseCode==200)
                    c.inputStream.use{input->val out=java.io.ByteArrayOutputStream();val b=ByteArray(4096);while(true){val n=input.read(b);if(n<0)break;require(out.size()+n<=262144);out.write(b,0,n)};out.toString("UTF-8")}
                }finally{c.disconnect()}
                val next=parse(raw)
                synchronized(this){
                    val p=prefs(app);val current=get(app)
                    if(KolExtensionConfig.idle()&&next.revision>maxOf(current.revision,p.getInt("skip",0))){
                        check(p.edit().putString("previous",p.getString("active",null)?:bundled(app)).putString("active",raw).remove("skip").commit());changed=true;status="Web güncel • r"+next.revision
                    }else status="Web • r"+current.revision
                }
            }catch(e:Exception){status="Web hata: "+e.javaClass.simpleName+" • eski sürüm korundu"}
            finally{busy.set(false);Handler(Looper.getMainLooper()).post{done(changed)}}
        }.start()
    }
}
