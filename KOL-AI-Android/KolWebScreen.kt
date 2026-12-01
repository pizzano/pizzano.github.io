package io.github.sparkcyf.voicesipagent.app

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.text.InputType
import android.webkit.WebMessage
import android.webkit.WebMessagePort
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.util.concurrent.TimeUnit

private const val ORIGIN = "https://pizzano.github.io"
private const val PANEL_PATH = "/KOL-AI/v1/index.html"
private const val PANEL = ORIGIN + PANEL_PATH
private val webHttp = OkHttpClient.Builder().callTimeout(12, TimeUnit.SECONDS)
    .followRedirects(false).followSslRedirects(false).build()

private fun isPanel(u: Uri?): Boolean = u?.scheme == "https" &&
    u.host == "pizzano.github.io" && (u.port == -1 || u.port == 443) &&
    u.encodedPath == PANEL_PATH && u.userInfo == null

private fun permitted(u: Uri): Boolean {
    if (u.scheme != "https" || (u.port != -1 && u.port != 443) || u.userInfo != null) return false
    val p = u.encodedPath ?: return false
    return when(u.host) {
        "pizzano.github.io" -> isPanel(u)
        "raw.githubusercontent.com" -> p == "/pizzano/pizzano.github.io/kol-ai-hybrid/KOL-AI/config.json"
        "kol-grill-pizza-default-rtdb.firebaseio.com" -> p in setOf("/settings.json", "/catalog.json", "/exampleCalls.json") ||
            p.startsWith("/archives/") || p.startsWith("/remote/") || p.startsWith("/v1orders/") || p.startsWith("/v1config/")
        "kol-grill-pizza-1-default-rtdb.firebaseio.com" -> p == "/menu.json"
        else -> false
    }
}

private class KolWebClient(
    private val context: Context,
    private val rt: GatewayRuntime,
    private val requestDialer: () -> Unit,
    private val chooseDialer: () -> Unit,
    private val setTakeover: (Boolean) -> Unit,
    private val refresh: () -> Unit
) : WebViewClient() {
    private var port: WebMessagePort? = null
    private var dialogOpen = false
    private var disposed = false
    private val dispatchIo = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private var dispatchBusy = false
    private var testedPrint = false
    private var testedSms = false
    private val cache=KolWebCache(context,PANEL)
    @Volatile private var candidate:KolWebCache.Page?=null
    @Volatile private var fallbackNext=false
    private var pageReady=false
    private var generation=0
    private var currentView:WebView?=null

    fun close() { runCatching { port?.close() }; port = null }
    fun dispose() { disposed = true; close(); currentView=null; dispatchIo.shutdown() }

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
        !request.isForMainFrame || !isPanel(request.url)

    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
        if (!permitted(request.url)) return WebResourceResponse("text/plain", "UTF-8", ByteArrayInputStream(byteArrayOf()))
        if (!request.isForMainFrame || !isPanel(request.url)) return null
        val page=cache.load(fallbackNext)
        fallbackNext=false
        candidate=page
        val headers=mapOf("Content-Security-Policy" to "default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src data: blob:; connect-src https://kol-grill-pizza-default-rtdb.firebaseio.com https://kol-grill-pizza-1-default-rtdb.firebaseio.com https://raw.githubusercontent.com; frame-src 'none'; object-src 'none'; base-uri 'none'; form-action 'none'",
            "Cache-Control" to "no-store","X-Content-Type-Options" to "nosniff")
        return WebResourceResponse("text/html","UTF-8",200,"OK",headers,ByteArrayInputStream(page.html.toByteArray(Charsets.UTF_8)))
    }

    override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) { close();generation++;pageReady=false;currentView=view }
    override fun onPageFinished(view: WebView, url: String?) {
        if(disposed || !isPanel(url?.let(Uri::parse)) || !isPanel(view.url?.let(Uri::parse))) return
        close()
        val pageGeneration=generation
        main.postDelayed({
            if(!disposed && generation==pageGeneration && !pageReady && candidate?.source=="network"){
                fallbackNext=true;view.reload()
            }
        },10000L)
        val channel = view.createWebMessageChannel()
        val local = channel[0]
        port = local
        local.setWebMessageCallback(object : WebMessagePort.WebMessageCallback() {
            override fun onMessage(p: WebMessagePort, message: WebMessage) {
                if(disposed || port !== p || !isPanel(view.url?.let(Uri::parse))) return
                val raw = message.data ?: return
                if(raw.length > 512) return
                val j = runCatching { JSONObject(raw) }.getOrNull() ?: return
                if(j.optInt("v") != 1) return
                val id = j.optString("id")
                val action = j.optString("action")
                if(!id.matches(Regex("[0-9]{1,12}"))) return
                if(action!="panel.ready"&&!pageReady)return
                val result = runCatching { command(action,j) }.getOrElse { false to "Komut uygulanamadı." }
                val reply = JSONObject().put("v",1).put("id",id).put("action",action)
                    .put("ok",result.first).put("result",result.second).put("status",snapshot())
                if(action=="orders.snapshot" && result.first) reply.put("orders",KolOrders.snapshot())
                runCatching { p.postMessage(WebMessage(reply.toString())) }
            }
        })
        runCatching { view.postWebMessage(WebMessage("KOL_ENGINE_V1", arrayOf(channel[1])), Uri.parse(ORIGIN)) }
            .onFailure { close(); runCatching { channel[1].close() } }
    }

    private fun snapshot(): JSONObject {
        val h = rt.health.value
        val cfg = KolHybrid.state.value
        val s = rt.settingsFlow.value
        return JSONObject().put("takeover",s.takeover).put("cellularReady",h.cellularReady)
            .put("ready",KolHybrid.usable()).put("version",cfg.version).put("model",cfg.model)
            .put("shizuku",h.shizuku.name).put("archive",KolArchive.enabled.value)
            .put("remoteEnabled",KolRemote.enabled()).put("remoteStatus",KolRemote.message)
            .put("webSource",candidate?.source?:"—").put("syncStatus",KolHybrid.syncMessage.value)
            .put("openAiStatus",KolAiConfig.status).put("keyReady",KolAiConfig.key.isNotBlank()).put("calls",h.calls.owned)
            .put("orderCount",KolOrders.pendingCount()).put("orderRevision",KolOrders.revision()).put("dispatchReady",KolDispatch.ready()).put("dispatch",KolDispatch.publicStatus()).put("dispatchBusy",dispatchBusy)
            .put("sims",h.sims.joinToString { "SIM " + it.slot + " " + it.carrier + if(it.slot in s.inboundExcludedSlots) " (kapalı)" else " (açık)" })
    }
    private fun ask(title: String, text: String, action: () -> Unit): Pair<Boolean,String> {
        if(dialogOpen) return false to "Açık onay penceresini kapat."
        dialogOpen = true
        AlertDialog.Builder(context).setTitle(title).setMessage(text)
            .setPositiveButton("Onayla") { _, _ -> if(!disposed) action() }
            .setNegativeButton("Vazgeç", null).create().apply {
                setOnDismissListener { dialogOpen = false }
                show()
            }
        return true to "Telefonda onay bekleniyor."
    }
    private fun keyDialog(): Pair<Boolean,String> {
        if(rt.settingsFlow.value.takeover) return false to "Önce otomatik cevabı kapat."
        if(dialogOpen) return false to "Açık onay penceresini kapat."
        dialogOpen = true
        val input = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            isSingleLine = true
            hint = "sk-..."
        }
        AlertDialog.Builder(context).setTitle("OpenAI API anahtarı")
            .setMessage("Android Keystore ile şifreli saklanır. Web sayfasına gönderilmez.")
            .setView(input).setPositiveButton("Kullan") { _, _ ->
                val key = input.text.toString().trim()
                if(!disposed && !rt.settingsFlow.value.takeover && !KolAiConfig.save(key)) dispatchResult("Anahtar kaydedilemedi.")
                input.text.clear()
            }.setNeutralButton("Anahtarı kaldır") { _, _ -> if(!rt.settingsFlow.value.takeover && !KolAiConfig.clear()) dispatchResult("Anahtar diskte silinemedi. Uygulama verisini temizle.") }
            .setNegativeButton("Vazgeç", null).create().apply {
                setOnDismissListener { input.text.clear(); dialogOpen = false }
                show()
            }
        return true to "Yerel anahtar penceresi açıldı."
    }
    private fun dispatchResult(message:String) {
        if(!disposed) AlertDialog.Builder(context).setTitle("Epson / SMS").setMessage(message).setPositiveButton("Tamam",null).show()
    }
    private fun backgroundDispatch(work:()->String): Pair<Boolean,String> {
        if(dispatchBusy)return false to "Önceki işlem sürüyor."
        dispatchBusy=true
        dispatchIo.execute {
            val result=runCatching { work() }.getOrDefault("İşlem doğrulanamadı.")
            main.post { dispatchBusy=false;dispatchResult(result) }
        }
        return true to "İşlem başlatıldı."
    }
    private fun configureDispatch():Pair<Boolean,String> {
        if(dispatchBusy||dialogOpen)return false to "Önceki işlem sürüyor."
        dialogOpen=true
        val c=KolDispatch.current()
        val layout=android.widget.LinearLayout(context).apply { orientation=android.widget.LinearLayout.VERTICAL;setPadding(24,12,24,12) }
        fun field(label:String,value:String,secret:Boolean=false):EditText {
            layout.addView(android.widget.TextView(context).apply{text=label})
            return EditText(context).apply {
                setSingleLine(true);setText(value)
                if(secret)inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                layout.addView(this)
            }
        }
        val host=field("Epson yerel IP",c.host)
        val dev=field("Epson device ID",c.device)
        val url=field("AI Apps Script /exec URL",c.url)
        val secret=field("64 hex HMAC anahtarı (boş: eskiyi koru)","",true)
        AlertDialog.Builder(context).setTitle("Yerel güvenli bağlantı ayarları").setView(layout)
            .setPositiveButton("Kaydet"){_,_->
                if(KolDispatch.configure(host.text.toString().trim(),dev.text.toString().trim(),url.text.toString().trim(),secret.text.toString().trim())){
                    testedPrint=false;testedSms=false;dispatchResult("Kaydedildi. Fiş ve SMS testlerini yeniden yap.")
                }else dispatchResult("Ayarlar geçersiz veya kaydedilemedi.")
                secret.text.clear()
            }.setNegativeButton("Vazgeç",null).create().apply{setOnDismissListener{dialogOpen=false;secret.text.clear()};show()}
        return true to "Yerel ayarlar açıldı."
    }
    private fun command(action: String, args: JSONObject): Pair<Boolean,String> {
        val s = rt.settingsFlow.value
        val h = rt.health.value
        return when(action) {
            "panel.ready" -> {
                pageReady=true
                candidate?.let { page -> dispatchIo.execute { runCatching { cache.promote(page) } } }
                true to "Panel bağlantısı doğrulandı."
            }
            "panel.rollback" -> ask("Web arayüzünü geri al","Önceki çalışan yerel web sürümü açılsın mı?"){
                if(cache.rollback()){fallbackNext=true;currentView?.reload()}else dispatchResult("Önceki web sürümü henüz yok.")
            }
            "panel.reload" -> {currentView?.reload();true to "Web sürümü kontrol ediliyor."}
            "remote.enable" -> ask("Uzaktan yönetim","Eşleştirilmiş tarayıcılar 8 saat boyunca imzalı motor ve sipariş onay komutları verebilsin mi?"){KolRemote.start(rt)}
            "remote.disable" -> {KolRemote.stop();true to "Uzaktan yönetim kapatıldı."}
            "engine.status" -> true to "Durum"
            "orders.snapshot" -> true to "Siparişler"
            "orders.silence" -> { KolOrderAlarm.silence(); true to "Alarm 60 saniye susturuldu." }
            "orders.dismiss" -> {
                val id=args.optString("orderId")
                if(!id.matches(Regex("[a-fA-F0-9]{8}-[a-fA-F0-9]{4}-[a-fA-F0-9]{4}-[a-fA-F0-9]{4}-[a-fA-F0-9]{12}"))) false to "Geçersiz sipariş."
                else ask("Sipariş talebini kaldır", "Bu talep işleme alınmayacak. SMS veya fiş gönderilmeyecek.") { KolOrders.dismiss(id) }
            }
            "orders.approve" -> {
                val minutes=args.optInt("minutes",-1)
                val id=args.optString("orderId")
                val preview=KolOrders.approvalPreview(id,minutes)
                if(preview==null)false to "Sipariş, dakika, telefon numarası veya gönderim hazırlığı geçersiz."
                else ask("Godta · Fiş + SMS",preview){ if(!KolOrders.approve(id,minutes))dispatchResult("Onay kaydedilemedi; hiçbir gönderim başlatılmadı.") }
            }
            "dispatch.configure" -> configureDispatch()
            "dispatch.print_test" -> if(dispatchBusy)false to "Test sürüyor." else ask("Test fişi","Epson'a bir test fişi gönderilsin mi?"){
                KolDispatch.disarm()
                backgroundDispatch {
                    val result=KolDispatch.testPrinter()
                    testedPrint=result=="accepted"
                    if(testedPrint)"Epson kabul etti. Fiziksel fişi kontrol et." else "Epson sonucu belirsiz. TLS, Wi-Fi ve IP kontrol et. Otomatik tekrar yok."
                }
            }
            "dispatch.sms_test" -> if(dispatchBusy)false to "Test sürüyor." else ask("Test SMS","Apps Script TEST_PHONE numarasına bir test SMS'i gönderilsin mi?"){
                KolDispatch.disarm()
                backgroundDispatch {
                    val result=KolDispatch.testSms()
                    testedSms=result=="accepted"
                    if(testedSms)"Gateway kabul etti. Test telefonunda SMS'i kontrol et." else "SMS sonucu belirsiz. Otomatik tekrar yok."
                }
            }
            "dispatch.confirm_tests" -> if(dispatchBusy||!testedPrint||!testedSms)false to "İki test de başarılı olmalı." else ask("Fiziksel test doğrulaması","Test fişini gördün ve kendi telefonunda test SMS'ini aldın mı?"){
                if(!KolDispatch.confirmTests(true,true))dispatchResult("Test durumu kaydedilemedi.")
            }
            "dispatch.verify" -> if(dispatchBusy)false to "Kontrol sürüyor." else backgroundDispatch {
                val c=KolDispatch.current()
                if(KolDispatch.verifyLive(c,KolDispatch.health()))"SMS Gateway LIVE modunda doğrulandı." else "Gateway LIVE doğrulanmadı. Ayrı Apps Script kurulumunu kontrol et."
            }
            "dispatch.arm" -> if(dispatchBusy)false to "Test sürüyor." else ask("Gerçek gönderimi aç","Onaylanan siparişler gerçek Epson fişi ve müşteri SMS'i oluşturacak. Testler tamamlandı mı?"){
                if(!KolDispatch.arm())dispatchResult("Testler veya LIVE kontrolü eksik.")
            }
            "dispatch.disarm" -> {KolDispatch.disarm();true to "Yeni gönderimler kapatıldı."
            }
            "engine.stop" -> { setTakeover(false); true to "Kapatma istendi." }
            "engine.start" -> {
                if(!KolHybrid.usable() || KolAiConfig.key.isBlank() || !KolArchive.enabled.value ||
                    h.sims.none { it.slot !in s.inboundExcludedSlots }) false to "Firebase, API, arşiv ve aktif SIM gerekli."
                else ask("Otomatik cevap", "Seçili SIM kartta AI cevaplaması açılsın mı? Bu geliştirme sürümü personel kontrolü içindir.") {
                    setTakeover(true)
                }
            }
            "config.refresh" -> { refresh(); true to "Ayar yenileme istendi." }
            "key.edit" -> keyDialog()
            "shizuku.permission" -> ask("Shizuku", "Shizuku izin isteği açılsın mı?") { rt.shizuku.requestPermission() }
            "shizuku.setup" -> if(s.takeover) { rt.runSetup(); true to "Bağlantı yenileme istendi." } else false to "Önce otomatik cevabı başlat."
            "dialer.request" -> ask("Telefon izni", "Varsayılan telefon uygulaması seçilsin mi?") { requestDialer() }
            "dialer.settings" -> { chooseDialer(); true to "Android ayarları açılıyor." }
            "audio.mute" -> { rt.setMuteEarpiece(true); true to "Sonraki arama için ses ayarı istendi." }
            "audio.unmute" -> { rt.setMuteEarpiece(false); true to "Sonraki arama için ses ayarı istendi." }
            "archive.enable" -> if(s.takeover) false to "Önce otomatik cevabı kapat." else ask("Şifreli görüşme arşivi", "Arayan numarası ve metin şifreli saklanır. Müşteri bilgilendirilmelidir.") { if(!rt.settingsFlow.value.takeover) KolArchive.setEnabled(true) }
            "archive.disable" -> if(s.takeover) false to "Önce otomatik cevabı kapat." else ask("Arşivi kapat", "Yeni görüşme kaydı durdurulsun mu?") { if(!rt.settingsFlow.value.takeover) { KolRemote.stop(); KolDispatch.disarm(); KolArchive.setEnabled(false) } }
            "archive.copy" -> ask("Eşleştirme kodu", "Arşiv erişim anahtarını panoya kopyala. Yalnızca kendi güvenilir cihazında kullan.") {
                (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                    .setPrimaryClip(ClipData.newPlainText("KOL AI",KolArchive.pairingCode()))
            }
            "sim.0.on", "sim.0.off", "sim.1.on", "sim.1.off" -> {
                val slot = action.split(".")[1].toInt()
                val on = action.endsWith(".on")
                if(h.calls.owned>0) false to "Aktif görüşme bitmeli."
                else ask("SIM " + slot, if(on) "Bu SIM'de gelen aramaları AI cevaplasın mı?" else "Bu SIM normal telefon aramalarına dönsün mü?") {
                    if(rt.health.value.calls.owned == 0) rt.setSimInbound(slot,on)
                }
            }
            else -> false to "Desteklenmeyen komut."
        }
    }
}

@Composable
internal fun KolWebScreen(rt: GatewayRuntime, modifier: Modifier, requestDialer: () -> Unit,
    chooseDialer: () -> Unit, setTakeover: (Boolean) -> Unit) {
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    BackHandler {
        AlertDialog.Builder(context).setTitle("KØL AI güvenli kontrol")
            .setMessage("Web paneli çalışmasa bile otomatik cevabı buradan kapatabilirsin.")
            .setPositiveButton("Otomatik cevabı kapat") { _, _ -> setTakeover(false) }
            .setNegativeButton("Panele dön",null).show()
    }
    AndroidView(modifier=modifier.fillMaxSize(), factory={ ctx ->
        WebView(ctx).apply {
            setBackgroundColor(0xff0b211d.toInt())
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.javaScriptCanOpenWindowsAutomatically = false
            settings.setSupportMultipleWindows(false)
            settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
            webViewClient = KolWebClient(ctx,rt,requestDialer,chooseDialer,setTakeover) { scope.launch { KolHybrid.refresh() } }
            loadUrl(PANEL)
        }
    }, onReset=null, onRelease={ v -> (v.webViewClient as? KolWebClient)?.dispose(); v.stopLoading(); v.destroy() })
}
