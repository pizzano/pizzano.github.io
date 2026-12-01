package io.github.sparkcyf.voicesipagent.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

private const val db = "https://kol-grill-pizza-default-rtdb.firebaseio.com"
private const val panel = "https://pizzano.github.io/KOL-AI/index.html"
private val remoteHttp = OkHttpClient.Builder().callTimeout(8,TimeUnit.SECONDS).followRedirects(false).followSslRedirects(false).build()
private fun signRemote(k:String,v:String):String {
    val m=Mac.getInstance("HmacSHA256")
    m.init(SecretKeySpec(k.toByteArray(Charsets.UTF_8),"HmacSHA256"))
    return m.doFinal(v.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it.toInt() and 255) }
}
private class RemoteSession(code:String) {
    val id=code.substringBefore(":")
    val secret=code.substringAfter(":")
    val start=System.currentTimeMillis()
    val seen=mutableMapOf<String,Long>()
}
private suspend fun readRemote(s:RemoteSession):JSONObject?=withContext(Dispatchers.IO) {
    remoteHttp.newCall(Request.Builder().url(db+"/remote/"+s.id+"/command.json").header("Cache-Control","no-cache").build()).execute().use { r ->
        require(r.isSuccessful)
        val source=requireNotNull(r.body).source()
        source.request(4097)
        require(source.buffer.size<=4096)
        val raw=source.readUtf8()
        if(raw=="null") return@use null
        val j=JSONObject(raw)
        val id=j.optString("id")
        val issued=j.optLong("issued")
        val action=j.optString("action")
        val sig=j.optString("signature")
        val now=System.currentTimeMillis()
        s.seen.entries.removeAll { now-it.value>120000 }
        if(!id.matches(Regex("[a-f0-9]{32}")) || issued<s.start || issued<now-45000 || issued>now+10000 || id in s.seen ||
            action !in setOf("mute_on","mute_off","takeover_on","takeover_off","sync","reconnect","status") ||
            !sig.matches(Regex("[a-f0-9]{64}"))) return@use null
        val expected=signRemote(s.secret,listOf("command-v1",s.id,id,issued,action).joinToString("|"))
        if(!MessageDigest.isEqual(expected.toByteArray(),sig.toByteArray())) return@use null
        s.seen[id]=now
        j
    }
}
private suspend fun ackRemote(s:RemoteSession,j:JSONObject,result:String,rt:GatewayRuntime)=withContext(Dispatchers.IO) {
    val id=j.getString("id")
    val at=System.currentTimeMillis()
    val take=rt.settingsFlow.value.takeover
    val mute=rt.settingsFlow.value.muteEarpiece
    val ready=KolHybrid.ready.value
    val sig=signRemote(s.secret,listOf("ack-v1",s.id,id,at,result,take,mute,ready).joinToString("|"))
    val body=JSONObject().put("id",id).put("at",at).put("outcome",result).put("takeover",take)
        .put("muted",mute).put("ready",ready).put("signature",sig).toString()
    remoteHttp.newCall(Request.Builder().url(db+"/remote/"+s.id+"/ack.json")
        .put(body.toRequestBody("application/json".toMediaType())).build()).execute().use { require(it.isSuccessful) }
}
@Composable
internal fun KolRemotePanel(rt:GatewayRuntime) {
    val context=LocalContext.current
    val archive by KolArchive.enabled.collectAsState()
    val pending by KolArchive.pending.collectAsState()
    val archiveStatus by KolArchive.status.collectAsState()
    var session by remember { mutableStateOf<RemoteSession?>(null) }
    var message by remember { mutableStateOf("Kapalı") }
    var confirm by remember { mutableStateOf(false) }
    var confirmArchive by remember { mutableStateOf(false) }
    var showWeb by remember { mutableStateOf(true) }
    Text("KØL AI yönetim ve bağlantı")
    Text(archiveStatus+" · Bekleyen kayıt: "+pending)
    OutlinedButton(onClick={ if(archive) KolArchive.setEnabled(false) else confirmArchive=true }, enabled = !rt.settingsFlow.collectAsState().value.takeover) {
        Text(if(archive) "Görüşme arşivini kapat" else "Şifreli görüşme arşivini aç")
    }
    if(confirmArchive) AlertDialog(onDismissRequest={confirmArchive=false},title={Text("Görüşmeleri kaydet")},
        text={Text("Arayan numarası ve yazılı konuşma şifrelenir. Arayan bilgilendirilmelidir. Eşleştirme kodunu güvenli saklayın; kaybolursa arşiv açılamaz.")},
        confirmButton={TextButton(onClick={KolArchive.setEnabled(true);confirmArchive=false}){Text("Etkinleştir")}},
        dismissButton={TextButton(onClick={confirmArchive=false}){Text("Vazgeç")}})
    OutlinedButton(onClick={
        (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
            .setPrimaryClip(ClipData.newPlainText("KOL AI",KolArchive.pairingCode()))
    }) { Text("Panel eşleştirme kodunu kopyala") }
    Text("Uzaktan yönetim: "+message)
    if(session==null) OutlinedButton(onClick={confirm=true}) { Text("Uzaktan yönetimi aç") }
    else OutlinedButton(onClick={session=null;message="Kapalı"}){Text("Uzaktan yönetimi kapat")}
    if(confirm) AlertDialog(onDismissRequest={confirm=false},title={Text("Uzaktan yönetim açılsın mı?")},
        text={Text("Kendi deneme SIM kartınızı seçin. Eşleştirme kodunu yalnızca kendi panelinizde kullanın. Uygulamayı açık tutun.")},
        confirmButton={TextButton(onClick={session=RemoteSession(KolArchive.pairingCode());confirm=false;message="Aktif"}){Text("Aç")}},
        dismissButton={TextButton(onClick={confirm=false}){Text("Vazgeç")}})
    val current=session
    LaunchedEffect(current) {
        val s=current ?: return@LaunchedEffect
        while(isActive) {
            try {
                val j=readRemote(s)
                if(j!=null && session===s) {
                    val outcome=when(j.optString("action")) {
                        "mute_on"->{rt.setMuteEarpiece(true);"queued"}
                        "mute_off"->{rt.setMuteEarpiece(false);"queued"}
                        "takeover_off"->{rt.setTakeover(false);"queued"}
                        "takeover_on"->{
                            if(!KolHybrid.ready.value || !KolArchive.enabled.value || KolAiConfig.key.isBlank() || !rt.health.value.holdsDialer ||
                                rt.health.value.sims.none { it.slot !in rt.settingsFlow.value.inboundExcludedSlots }) "blocked"
                            else {rt.setTakeover(true);"queued"}
                        }
                        "sync"->{
                            if(rt.settingsFlow.value.takeover || rt.health.value.calls.owned>0) "blocked"
                            else {KolHybrid.refresh();if(KolHybrid.ready.value) "synced" else "failed"}
                        }
                        "reconnect"->{if(rt.settingsFlow.value.takeover){rt.runSetup();"queued"}else "blocked"}
                        else->"status"
                    }
                    delay(700)
                    if(session===s) ackRemote(s,j,outcome,rt)
                    message="Aktif · "+when(outcome){"queued"->"Komut alındı";"blocked"->"Komut engellendi";"synced"->"Ayarlar güncellendi";"failed"->"Güncelleme başarısız";else->"Durum gönderildi"}
                }
            } catch(e:CancellationException){throw e} catch(_:Exception){message="Firebase bağlantı hatası"}
            delay(3000)
        }
    }
    OutlinedButton(onClick={showWeb=!showWeb}){Text(if(showWeb)"Paneli gizle" else "Paneli göster")}
    if(showWeb) AndroidView(modifier=Modifier.fillMaxWidth().height(620.dp),factory={
        WebView(context).apply {
            settings.javaScriptEnabled=true
            settings.allowFileAccess=false
            settings.allowContentAccess=false
            settings.domStorageEnabled=false
            settings.javaScriptCanOpenWindowsAutomatically=false
            webViewClient=object:WebViewClient(){
                override fun shouldOverrideUrlLoading(view:WebView,request:WebResourceRequest):Boolean =
                    request.url.scheme!="https" || request.url.host!="pizzano.github.io" || request.url.path!="/KOL-AI/index.html"
                override fun shouldInterceptRequest(view:WebView,request:WebResourceRequest):WebResourceResponse?{
                    val u=request.url
                    val ok=u.scheme=="https" && when(u.host){
                        "pizzano.github.io"->u.path=="/KOL-AI/index.html"
                        "raw.githubusercontent.com"->u.path=="/pizzano/pizzano.github.io/kol-ai-hybrid/KOL-AI/config.json"
                        "kol-grill-pizza-default-rtdb.firebaseio.com"->u.path=="/settings.json" || u.path=="/catalog.json" || u.path=="/testOrders.json" || (u.path?:"").startsWith("/remote/") || (u.path?:"").startsWith("/archives/")
                        "kol-grill-pizza-1-default-rtdb.firebaseio.com"->u.path=="/menu.json"
                        else->false
                    }
                    return if(ok)null else WebResourceResponse("text/plain","utf-8",ByteArrayInputStream(ByteArray(0)))
                }
            }
            loadUrl(panel)
        }
    },onReset=null,onRelease={it.destroy()})
}
