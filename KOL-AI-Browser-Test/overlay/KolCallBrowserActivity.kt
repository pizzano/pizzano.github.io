package io.github.sparkcyf.voicesipagent.app
import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.FrameLayout

class KolCallBrowserActivity:Activity(){
    private var controller:KolInlineCall?=null
    private val handler=Handler(Looper.getMainLooper())
    private var id:String?=null
    private val listener:()->Unit={handler.post{if(KolBrowserBus.session?.id!=id)finish()};Unit}
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        id=intent.getStringExtra("session_id")
        if(id==null||KolBrowserBus.session?.id!=id){finish();return}
        val host=FrameLayout(this);setContentView(host)
        controller=KolInlineCall(this,host);KolBrowserBus.observe(listener)
    }
    override fun onDestroy(){KolBrowserBus.unobserve(listener);handler.removeCallbacksAndMessages(null);controller?.close();super.onDestroy()}
}
