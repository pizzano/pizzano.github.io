package io.github.sparkcyf.voicesipagent.app

import android.content.Context
import android.content.Intent
import android.content.ClipData
import android.content.ClipboardManager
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
        Text("V0.8 • Otomatik bağlantı testi")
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
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
            Text("Otomatik cevaplama (test)")
            Switch(checked=cur.takeover||h.takeoverOnPending,enabled=cur.takeover||h.takeoverOnPending||mayEnable,onCheckedChange={on->
                if(!on){KolBrowserBus.disarm();setTakeover(false)}
                else if(mayEnable&&KolBrowserBus.arm()){
                    // Preserve the local listening path while waiting for manual transfer.
                    rt.setMuteEarpiece(false)
                    setTakeover(true)
                }
                tick++
            })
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
        Text("Test modu: Seçili SIM'e gelen aramalar ChatGPT'ye otomatik aktarılır. Yalnızca bu aktarımı bilen test katılımcılarıyla kullan. Sayfa hazır olduğunda mikrofon ve Voice otomatik başlatılır.",style=MaterialTheme.typography.bodySmall)
        HorizontalDivider()
        OutlinedTextField(prompt,{prompt=it},label={Text("Başlangıç promptu")},modifier=Modifier.fillMaxWidth(),minLines=4)
        OutlinedTextField(menu,{menu=it},label={Text("Menü")},modifier=Modifier.fillMaxWidth(),minLines=2)
        Button(onClick={notice=runCatching{store.save("prompt",prompt);store.save("menu",menu);"Kaydedildi"}.getOrElse{"Kayıt başarısız"}}){Text("Kaydet")}
        OutlinedButton(onClick={val clipboard=ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager;clipboard.setPrimaryClip(ClipData.newPlainText("KOL",prompt+"\n\n"+menu));notice="Prompt kopyalandı"}){Text("Promptu kopyala")}
        if(notice.isNotBlank())Text(notice)
    }
}
