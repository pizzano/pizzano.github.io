package io.github.sparkcyf.voicesipagent.app

import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context

class KolCallBrowserActivity:Activity(){
    private val handler=Handler(Looper.getMainLooper())
    private var harness:KolDigitalMicHarness?=null
    private var ownSession:KolBrowserBus.Session?=null
    private lateinit var status:TextView
    private lateinit var mic:Button
    private var autoStarted=false
    private var voicePrompt:KolVoicePrompt?=null
    private var voicePromptInitialized=false
    private val watch=object:Runnable{
        override fun run(){
            val s=ownSession
            if(s==null||KolBrowserBus.session!==s){finish();return}
            status.text=if(!s.disclosurePlayed)"Arayana kısa bilgilendirme oynatılıyor" else s.browserDetail+(if(s.connectedInMs>0) " • Bağlantı: "+s.connectedInMs+" ms" else "")
            // Try the saved prompt as soon as the rendered page is visible.
            // The original Voice startup never waits for the prompt callback or text reply.
            if(!autoStarted){
                harness?.whenPageVisible{
                    if(!autoStarted&&!isFinishing&&!isDestroyed&&KolBrowserBus.session===s){
                        if(!voicePromptInitialized){
                            voicePromptInitialized=true
                            voicePrompt=runCatching{harness?.let{KolVoicePrompt(this@KolCallBrowserActivity,s,it.web)}}.getOrNull()
                        }
                        runCatching{voicePrompt?.tick()}
                        if(s.disclosurePlayed){
                            autoStarted=true
                            if(!s.transferAllowed)activateMic(s)
                        }
                    }
                }
            }
            if(autoStarted&&s.transferAllowed)runCatching{voicePrompt?.tick()}
            voicePrompt?.let{status.text=status.text.toString()+" • "+it.status}
            handler.postDelayed(this,100)
        }
    }
    private fun activateMic(s:KolBrowserBus.Session){
        if(KolBrowserBus.session!==s||!s.answered||!s.disclosurePlayed||isFinishing)return
        s.input.clear();s.output.clear();s.transferAllowed=true
        s.browserDetail="Dijital mikrofon hazırlanıyor • ardından Voice otomatik denenecek"
        harness?.retryMic()
    }
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        val s=KolBrowserBus.session
        if(s==null||!s.answered||intent.getStringExtra("session_id")!=s.id){finish();return}
        ownSession=s
        val layout=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
        layout.addView(TextView(this).apply{text="KØL Browser • https://chatgpt.com";setPadding(16,12,16,8)})
        status=TextView(this).apply{text="Arama açık • ChatGPT yükleniyor";setPadding(16,4,16,8)}
        layout.addView(status)
        mic=Button(this).apply{text="Mikrofonu etkinleştir"}
        mic.setOnClickListener{
            if(KolBrowserBus.session!==s)return@setOnClickListener
            if(s.transferAllowed){harness?.retryMic();return@setOnClickListener}
            harness?.whenPageVisible{
                if(!isFinishing&&!isDestroyed&&KolBrowserBus.session===s&&s.disclosurePlayed&&!s.transferAllowed){
                    autoStarted=true
                    activateMic(s)
                }
            }
        }
        layout.addView(mic)
        layout.addView(Button(this).apply{text="Kayıtlı promptu kopyala";setOnClickListener{
            runCatching{val store=KolLocalStore(this@KolCallBrowserActivity);try{
                val text=(store.get("prompt")?:"")+"\n\n"+(store.get("menu")?:"")
                val clipboard=getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("KOL",text))
            }finally{store.close()}}
        }})
        val bar=LinearLayout(this)
        bar.addView(Button(this).apply{text="Ayarlara dön";setOnClickListener{finish()}},LinearLayout.LayoutParams(0,-2,1f))
        bar.addView(Button(this).apply{text="Yenile";setOnClickListener{harness?.web?.reload()}},LinearLayout.LayoutParams(0,-2,1f))
        bar.addView(Button(this).apply{text="Aramayı kapat";setOnClickListener{KolBrowserBus.finish(s);finish()}},LinearLayout.LayoutParams(0,-2,1f))
        layout.addView(bar)
        setContentView(layout)
        val bridge=runCatching{KolDigitalMicHarness(this,s)}.getOrElse{
            status.text="Tarayıcı açılamadı: "+it.javaClass.simpleName
            return
        }
        harness=bridge
        layout.addView(bridge.web,LinearLayout.LayoutParams(-1,0,1f))
        handler.post(watch)
    }
    override fun onDestroy(){
        handler.removeCallbacksAndMessages(null)
        voicePrompt=null
        harness?.close();harness=null
        ownSession?.let{s->
            if(KolBrowserBus.session===s){
                s.transferAllowed=false;s.voiceReady=false;s.micReady=false
                s.input.clear();s.output.clear()
                s.browserDetail="Arama beklemede • ChatGPT'yi tekrar açabilirsin"
            }
        }
        ownSession=null
        super.onDestroy()
    }
}
