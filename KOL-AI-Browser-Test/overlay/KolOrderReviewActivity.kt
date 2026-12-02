package io.github.sparkcyf.voicesipagent.app

import android.app.Activity
import android.os.Bundle
import android.content.Intent
import android.net.Uri
import android.widget.*
import android.view.ViewGroup
import android.webkit.WebView
import android.webkit.WebViewClient
import android.print.PrintManager
import android.content.Context

// Staff review only: drafts are not proof of a confirmed customer order.
class KolOrderReviewActivity:Activity(){
    private lateinit var editor:EditText
    private lateinit var state:TextView
    private var printWeb:WebView?=null
    private var printing=false
    private var printedText:String?=null
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        val config=KolExtensionConfig.get(this)
        val box=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(20,20,20,20)}
        box.addView(TextView(this).apply{text="KØL • Yerel sipariş taslağı (kontrol gerekli)";textSize=20f})
        editor=EditText(this).apply{minLines=5;setText((intent.getStringExtra("draft")?:KolBrowserBus.pendingDraft).take(6000))}
        box.addView(editor,LinearLayout.LayoutParams(-1,-2))
        state=TextView(this);box.addView(state)
        fun button(label:String,action:()->Unit){box.addView(Button(this).apply{text=label;setOnClickListener{action()}})}
        if(config.localHistory)button("Yerel kaydet"){val t=editor.text.toString().trim();if(t.isBlank())return@button
            state.text=if(runCatching{KolLocalOrders.save(this,t)}.isSuccess)"Yerel kayıt tamam" else "Kayıt başarısız"}
        if(config.localHistory)button("Son yerel kayıt"){state.text=runCatching{editor.setText(KolLocalOrders.last(this));"Son kayıt açıldı"}.getOrDefault("Kayıt yok")}
        if(config.localHistory)button("Yerel geçmişi aç"){val orders=runCatching{KolLocalOrders.history(this)}.getOrDefault(emptyList());if(orders.isNotEmpty())android.app.AlertDialog.Builder(this).setTitle("Yerel siparişler").setItems(orders.map{it.replace("\n"," ").take(90)}.toTypedArray()){_,i->editor.setText(orders[i])}.show() else state.text="Kayıt yok"}
        button("Bekleyen taslağı temizle"){KolBrowserBus.pendingDraft="";editor.setText("");state.text="Bekleyen taslak temizlendi"}
        button("Yerel geçmişi sil"){android.app.AlertDialog.Builder(this).setMessage("Yerel siparişleri sil?").setPositiveButton("Sil"){_,_->KolLocalOrders.clear(this);state.text="Yerel kayıtlar silindi"}.setNegativeButton("İptal",null).show()}
        if(config.smsEnabled)button("SMS taslağı"){val t=editor.text.toString().trim();if(t.isNotBlank())runCatching{startActivity(Intent(Intent.ACTION_SENDTO,Uri.parse("smsto:")).putExtra("sms_body",config.smsPrefix+" "+t))}.onFailure{state.text="SMS uygulaması açılamadı"}}
        if(config.printEnabled&&config.directPrintEnabled)button("Epson • doğrudan yazdır"){
            val t=editor.text.toString().trim()
            if(t.isBlank()||printing||t.startsWith("INGEN BESTILLING"))return@button
            val again=printedText==t
            android.app.AlertDialog.Builder(this).setMessage(if(again)"Bu fiş daha önce gönderildi veya sonucu belirsiz. Yazıcıyı kontrol ettin mi?" else "Siparişi kontrol ettin mi? Epson'a gönderilsin mi?")
                .setPositiveButton("Yazdır"){_,_->
                    if(!printing){printing=true;printedText=t;state.text="Epson'a gönderiliyor"
                        Thread{
                            val result=runCatching{KolEpsonPrinter.print(config.receiptTitle,t,config.receiptFontSize)}.getOrElse{"Epson: bağlantı / sertifika / yazdırma hatası. Fişi kontrol et; otomatik tekrar yok."}
                            runOnUiThread{printing=false;if(!isDestroyed)state.text=result}
                        }.start()
                    }
                }.setNegativeButton("İptal",null).show()
        }
        if(config.printEnabled)button("Android fiş önizleme / yazdır"){val t=editor.text.toString().trim();if(t.isBlank())return@button
            printWeb?.destroy();val web=WebView(this);printWeb=web
            web.settings.javaScriptEnabled=false;web.settings.blockNetworkLoads=true
            web.webViewClient=object:WebViewClient(){override fun onPageFinished(v:WebView,url:String?){
                if(printWeb!==v)return
                runCatching{(getSystemService(Context.PRINT_SERVICE) as PrintManager).print("KOL siparis",v.createPrintDocumentAdapter("KOL siparis"),null)}.onFailure{state.text="Yazdırma açılamadı"}
            }}
            web.loadDataWithBaseURL(null,"<html><body><h2>"+android.text.TextUtils.htmlEncode(config.receiptTitle)+"</h2><pre style='white-space:pre-wrap;font:16px monospace'>"+android.text.TextUtils.htmlEncode(t)+"</pre></body></html>","text/html","UTF-8",null)
        }
        button("Whisper model dosyası seç"){startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply{type="application/octet-stream";addCategory(Intent.CATEGORY_OPENABLE)},71)}
        setContentView(ScrollView(this).apply{addView(box)})
    }
    @Deprecated("Legacy activity result")
    override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?){
        super.onActivityResult(requestCode,resultCode,data)
        if(requestCode!=71||resultCode!=RESULT_OK)return
        val uri=data?.data?:return
        state.text="Model yerel olarak kopyalanıyor"
        Thread{
            val ok=runCatching{
                check(KolBrowserBus.session==null)
                val file=KolWhisper.model(this);val tmp=java.io.File(filesDir,"kol-whisper.tmp")
                try{contentResolver.openInputStream(uri)!!.use{input->tmp.outputStream().use{out->
                    val b=ByteArray(65536);var size=0L
                    while(true){val n=input.read(b);if(n<0)break;size+=n;require(size<=200_000_000);out.write(b,0,n)}
                    require(size>=10_000_000)
                }};check(tmp.renameTo(file))}finally{tmp.delete()}
            }.isSuccess
            runOnUiThread{state.text=if(ok)"Model kopyalandı • sonraki aramada test et" else "Model kopyalanamadı"}
        }.start()
    }
    override fun onDestroy(){printWeb?.destroy();printWeb=null;super.onDestroy()}
}
