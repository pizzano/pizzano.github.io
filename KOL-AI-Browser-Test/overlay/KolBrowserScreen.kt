package io.github.sparkcyf.voicesipagent.app

import android.content.Context
import android.content.Intent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

private const val DEFAULT_PROMPT="Du er KI-assistent for en test. Si at dette er en test. Snakk kort på norsk. Spør hva personen ønsker. Bruk kun oppgitt meny. Gjenta antall, størrelse og tilvalg og spør om det stemmer. Ikke lov ekte bestilling, SMS eller hentetid. Lag et kort sammendrag merket TEST."

@Composable internal fun KolBrowserScreen(rt:GatewayRuntime,modifier:Modifier,requestDialer:()->Unit,chooseDialer:()->Unit,setTakeover:(Boolean)->Unit){
    val ctx=LocalContext.current
    val h by rt.health.collectAsState()
    val cur by rt.settingsFlow.collectAsState()
    val store=remember{KolBrowserBus.selectDigital(true);KolLocalStore(ctx)}
    DisposableEffect(Unit){onDispose{KolBrowserBus.disarm();rt.setTakeover(false);store.close()}}
    var tick by remember{mutableIntStateOf(0)}
    LaunchedEffect(Unit){while(true){delay(200);tick++}}
    val activeSession=remember(tick){KolBrowserBus.session}
    val answered=remember(tick){activeSession?.answered==true}
    val armed=remember(tick){KolBrowserBus.ready()}
    val status=remember(tick){KolBrowserBus.status}
    LaunchedEffect(cur.takeover,armed){if(cur.takeover&&!armed)rt.setTakeover(false)}
    val editable=!cur.takeover&&!h.dialerChangeRunning&&!h.takeoverOnPending
    val oneSim=h.sims.count{it.slot !in cur.inboundExcludedSlots}==1
    val connected=h.shizuku.name=="CONNECTED"
    val mayEnable=editable&&h.holdsDialer&&connected&&oneSim
    var notice by remember{mutableStateOf("")}
    var announcementReady by remember{mutableStateOf(KolConsentAudio.available(ctx))}
    var recording by remember{mutableStateOf(false)}
    var stopped by remember{mutableStateOf(false)}
    fun recordAnnouncement(){
        if(recording||cur.takeover||h.takeoverOnPending||KolBrowserBus.session!=null)return
        recording=true
        notice="Kısa bilgilendirmeyi şimdi söyleyin (6 saniyeye kadar)."
        KolConsentAudio.record(ctx.applicationContext){ok->
            Handler(Looper.getMainLooper()).post{
                recording=false
                announcementReady=KolConsentAudio.available(ctx)
                notice=if(ok)"Bilgilendirme kaydedildi" else "Ses kaydı başarısız"
            }
        }
    }
    val requestMic=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){granted->
        if(granted)recordAnnouncement() else notice="Bilgilendirme kaydı için mikrofon izni gerekli"
    }
    LaunchedEffect(mayEnable,announcementReady,recording,stopped){
        if(mayEnable&&announcementReady&&!recording&&!stopped){
            while(true){
                if(KolBrowserBus.arm()){
                    rt.setMuteEarpiece(false)
                    setTakeover(true)
                }
                delay(3000)
            }
        }
    }
    var prompt by remember{mutableStateOf(runCatching{store.get("prompt")}.getOrNull()?:DEFAULT_PROMPT)}
    var menu by remember{mutableStateOf(runCatching{store.get("menu")}.getOrNull()?:"TEST: 1 × STOR KEBAB PIZZA")}
    fun openBrowser(){
        val s=KolBrowserBus.session
        if(s!=null&&s.answered){
            ctx.startActivity(Intent(ctx,KolCallBrowserActivity::class.java).putExtra("session_id",s.id).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP))
        }else if(s==null){
            ctx.startActivity(Intent(ctx,KolBrowserActivity::class.java))
        }
    }
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
        Text("KØL AI Browser",style=MaterialTheme.typography.headlineMedium)
        Text("V0.9 • Hız optimizasyonu")
        Text("Shizuku: "+if(connected)"Bağlı" else h.shizuku.name)
        if(h.shizukuDetail.isNotBlank())Text(h.shizukuDetail,style=MaterialTheme.typography.bodySmall)
        OutlinedButton(onClick={
            runCatching{rt.shizuku.start();rt.shizuku.requestPermission()}.onFailure{notice="Shizuku: "+it.message}
        }){Text("Shizuku bağlantısını başlat")}
        Text("Telefon: "+if(h.holdsDialer)"Hazır" else "İzin gerekli")
        OutlinedButton(onClick=requestDialer,enabled=editable){Text("Telefon izni")}
        OutlinedButton(onClick=chooseDialer,enabled=editable){Text("Varsayılan telefon uygulaması")}
        HorizontalDivider()
        Text("Gelen aramalar için SIM seç")
        h.sims.forEach{sim->Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
            Text("SIM "+(sim.slot+1)+" "+(sim.carrier?:""))
            Switch(checked=sim.slot !in cur.inboundExcludedSlots,enabled=editable,onCheckedChange={rt.setSimInbound(sim.slot,it)})
        }}
        Text(if(stopped)"Sistem durduruldu" else if(cur.takeover||h.takeoverOnPending)"Otomatik cevaplama aktif" else "Otomatik başlatma • hazırlık bekleniyor")
        if(!announcementReady||stopped){
            OutlinedButton(enabled=editable&&!recording,onClick={
                if(ctx.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED)recordAnnouncement()
                else requestMic.launch(android.Manifest.permission.RECORD_AUDIO)
            }){Text(if(recording)"Bilgilendirme kaydediliyor..." else "Kısa bilgilendirme kaydet")}
            Text("Örnek: Hei, du snakker med KI. Samtalen sendes til ChatGPT.",style=MaterialTheme.typography.bodySmall)
        }
        if(!stopped){
            OutlinedButton(onClick={stopped=true;KolBrowserBus.disarm();setTakeover(false);tick++}){Text("Sistemi durdur")}
        }else{
            Text("Yeniden başlatmak için uygulamayı tekrar açın.",style=MaterialTheme.typography.bodySmall)
        }
        Text(status)
        Text(h.readinessDetail,style=MaterialTheme.typography.bodySmall)
        if(!cur.takeover){
            if(!connected)Text("Shizuku bağlantısı gerekli",color=MaterialTheme.colorScheme.error)
            if(!h.holdsDialer)Text("Varsayılan telefon uygulaması gerekli",color=MaterialTheme.colorScheme.error)
            if(!oneSim)Text("Bir SIM seç",color=MaterialTheme.colorScheme.error)
        }
        HorizontalDivider()
        if(activeSession!=null){
            Text(remember(tick){activeSession.browserDetail})
        }
        Button(onClick={openBrowser()},enabled=activeSession==null||answered,modifier=Modifier.fillMaxWidth()){
            Text(if(answered)"ChatGPT aç • aramaya bağla" else "ChatGPT aç")
        }
        if(activeSession!=null){
            OutlinedButton(onClick={KolBrowserBus.finish(activeSession);tick++},modifier=Modifier.fillMaxWidth()){Text("Aramayı kapat")}
        }
        Text("Seçili SIM'e gelen aramalar 1 saniyede cevaplanır. Bilgilendirme kaydının sonundaki sessizlik azaltılır; Voice hazır olana kadar hafif bekleme tonu çalar. Arama sonlandığında yeni arama beklenir.",style=MaterialTheme.typography.bodySmall)
        HorizontalDivider()
        OutlinedTextField(prompt,{prompt=it},label={Text("Başlangıç promptu")},modifier=Modifier.fillMaxWidth(),minLines=4)
        OutlinedTextField(menu,{menu=it},label={Text("Menü")},modifier=Modifier.fillMaxWidth(),minLines=2)
        Button(onClick={notice=runCatching{store.save("prompt",prompt);store.save("menu",menu);"Kaydedildi"}.getOrElse{"Kayıt başarısız"}}){Text("Kaydet")}
        OutlinedButton(onClick={val clipboard=ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager;clipboard.setPrimaryClip(ClipData.newPlainText("KOL",prompt+"\n\n"+menu));notice="Prompt kopyalandı"}){Text("Promptu kopyala")}
        if(notice.isNotBlank())Text(notice)
    }
}
