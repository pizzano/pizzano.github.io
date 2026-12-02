package io.github.sparkcyf.voicesipagent.app

import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/** Separate native call browser. Manual ChatGPT browser is unchanged. */
class KolCallBrowserActivity:Activity(){
    private val handler=Handler(Looper.getMainLooper())
    private var harness:KolDigitalMicHarness?=null
    private var ownSession:KolBrowserBus.Session?=null
    private lateinit var status:TextView
    private val watch=object:Runnable{
        override fun run(){
            val s=ownSession
            if(s==null||KolBrowserBus.session!==s){finish();return}
            status.text=s.browserDetail
            handler.postDelayed(this,150)
        }
    }
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        val s=KolBrowserBus.session
        if(s==null||!KolBrowserBus.digital||intent.getStringExtra("session_id")!=s.id){finish();return}
        ownSession=s
        val layout=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
        layout.addView(TextView(this).apply{text="KØL AI • https://chatgpt.com";setPadding(16,12,16,8)})
        status=TextView(this).apply{text="ChatGPT açılıyor";setPadding(16,4,16,8)}
        layout.addView(status)
        val bar=LinearLayout(this)
        bar.addView(Button(this).apply{text="Mikrofonu etkinleştir";setOnClickListener{harness?.retryMic()}},LinearLayout.LayoutParams(0,-2,2f))
        bar.addView(Button(this).apply{text="Kapat";setOnClickListener{finish()}},LinearLayout.LayoutParams(0,-2,1f))
        layout.addView(bar)
        setContentView(layout)
        val bridge=runCatching{KolDigitalMicHarness(this,s)}.getOrElse{
            s.browserDetail="Dijital tarayıcı açılamadı: "+it.javaClass.simpleName
            status.text=s.browserDetail
            return
        }
        harness=bridge
        layout.addView(bridge.web,LinearLayout.LayoutParams(-1,0,1f))
        handler.post(watch)
    }
    override fun onDestroy(){
        handler.removeCallbacksAndMessages(null)
        harness?.close();harness=null
        if(ownSession!=null&&KolBrowserBus.session===ownSession)KolBrowserBus.disarm()
        ownSession=null
        super.onDestroy()
    }
}
