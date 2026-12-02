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
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
private const val DEFAULT_PROMPT="Du er KI-assistent for en fiktiv test. Si at dette er en test. Snakk kort på norsk. Spør hva testpersonen ønsker. Bruk kun oppgitt meny. Gjenta antall, størrelse og tilvalg og spør om det stemmer. Ikke lov ekte bestilling, SMS eller hentetid. Lag et kort sammendrag merket TEST."
@Composable internal fun KolBrowserScreen(rt:GatewayRuntime,modifier:Modifier,requestDialer:()->Unit,chooseDialer:()->Unit,setTakeover:(Boolean)->Unit){
    val ctx=LocalContext.current
    val h by rt.health.collectAsState();val cur by rt.settingsFlow.collectAsState()
    val store=remember{KolLocalStore(ctx)};val harness=remember{KolLocalHarness(ctx)}
    DisposableEffect(Unit){onDispose{KolBrowserBus.disarm();rt.setTakeover(false);harness.close();store.close()}}
    var tick by remember{mutableIntStateOf(0)};LaunchedEffect(Unit){while(true){delay(400);tick++}}
    var digital by remember{KolBrowserBus.selectDigital(true);mutableStateOf(true)}
    val remote=if(digital) remember{KolDigitalMicHarness(ctx)} else null
    DisposableEffect(remote){onDispose{remote?.close()}}
    var notice by remember{mutableStateOf("")};var number by remember{mutableStateOf("")}
    var prompt by remember{mutableStateOf(runCatching{store.get("prompt")}.getOrNull()?:DEFAULT_PROMPT)}
    var menu by remember{mutableStateOf(runCatching{store.get("menu")}.getOrNull()?:"TEST: 1 × STOR KEBAB PIZZA")}
    var transcript by remember{mutableStateOf(runCatching{store.get("transcript")}.getOrNull()?:"")}
    var summary by remember{mutableStateOf(runCatching{store.get("summary")}.getOrNull()?:"")}
    val status=remember(tick){KolBrowserBus.status};val verified=remember(tick){KolBrowserBus.pageVerified};val armed=remember(tick){KolBrowserBus.ready()}
    LaunchedEffect(cur.takeover,armed){if(cur.takeover&&!armed)rt.setTakeover(false)}
    val editable=!cur.takeover&&!h.dialerChangeRunning&&!h.takeoverOnPending
    fun persist(id:String,value:String){notice=runCatching{store.save(id,value);"Yerel kayıt tamamlandı"}.getOrElse{"Kayıt başarısız"}}
    val scroll=rememberScrollState()
    val scope=rememberCoroutineScope()
    var browserY by remember{mutableIntStateOf(0)}
    val activeSession=remember(tick){KolBrowserBus.session}
    LaunchedEffect(activeSession,digital){if(activeSession!=null&&digital)scroll.animateScrollTo(browserY.coerceIn(0,scroll.maxValue))}
    Column(modifier.fillMaxSize().verticalScroll(scroll).padding(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
        Text("KØL AI Browser",style=MaterialTheme.typography.headlineMedium)
        Text("V0.3 • ChatGPT bağlantısı varsayılan")
        Text("1. Shizuku: "+when(h.shizuku.name){
            "CONNECTED"->"Bağlı"
            "STOPPED"->"Bağlantı kapalı"
            "BINDING"->"Bağlanıyor"
            "SHIZUKU_NOT_RUNNING"->"Sunucu bağlantısı yok"
            "PERMISSION_REQUIRED"->"İzin gerekli"
            "PERMISSION_DENIED"->"İzin reddedildi"
            else->"Bağlantı hatası"
        })
        if(h.shizukuDetail.isNotBlank())Text(h.shizukuDetail,style=MaterialTheme.typography.bodySmall)
        OutlinedButton(onClick={
            runCatching{
                rt.shizuku.start()
                rt.shizuku.requestPermission()
            }.onFailure{notice="Shizuku: "+(it.message?:"Bağlantı hatası")}
        }){Text("Shizuku bağlantısını başlat")}
        Text("2. Telefon: "+if(h.holdsDialer)"Hazır" else "İzin gerekli")
        OutlinedButton(onClick=requestDialer,enabled=editable){Text("Telefon izni")}
        OutlinedButton(onClick=chooseDialer){Text("Varsayılan telefon uygulaması")}
        HorizontalDivider();Text("3. Yerel dijital PCM")
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
            Text("ChatGPT dijital mikrofon")
            Switch(checked=digital,enabled=editable,onCheckedChange={v->KolBrowserBus.selectDigital(v);digital=v;tick++})
        }
        if(digital&&remote!=null){
            Text(remember(tick){remote.detail})
            Text("ChatGPT'de oturum aç, promptu gönder ve sayfaya bir kez dokun. Mikrofon etkin yazısını görünce numaranı gir ve ChatGPT otomatik cevaplamayı aç. Voice yalnızca mikrofon hazır olduğunda başlatılır.")
            AndroidView(factory={remote.web},modifier=Modifier.fillMaxWidth().height(540.dp).onGloballyPositioned{browserY=(it.positionInRoot().y+scroll.value).toInt()})
            Text("Giriş ve dönüş kanalı hazır olmadan test araması cevaplanmaz. Otomatik Voice ve ses dönüşü deneysel.")
        }else{
            AndroidView(factory={harness.web},modifier=Modifier.fillMaxWidth().height(110.dp))
            Button(enabled=editable,onClick={harness.selfTest{ok->notice=if(ok)"PCM testi başarılı" else "PCM testi başarısız";tick++}}){Text("Dijital ses testi")}
        }
        Text(status)
        OutlinedTextField(value=number,onValueChange={number=it},label={Text("Kendi test arayan numaran")},singleLine=true,enabled=editable,modifier=Modifier.fillMaxWidth())
        if(!digital){
            Button(enabled=verified&&editable,onClick={notice=if(KolBrowserBus.arm(number))"Yerel test için hazır" else "Geçersiz test numarası";tick++}){Text("Yerel echo testini hazırla")}
        }
        Text("Yalnızca bir test SIM'i seç")
        h.sims.forEach{sim->Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){Text("SIM "+(sim.slot+1)+" "+(sim.carrier?:""));Switch(checked=sim.slot !in cur.inboundExcludedSlots,enabled=editable,onCheckedChange={rt.setSimInbound(sim.slot,it)})}}
        val oneSim=h.sims.count{it.slot !in cur.inboundExcludedSlots}==1
        val prerequisites=verified&&h.holdsDialer&&h.shizuku.name=="CONNECTED"&&oneSim
        val mayEnable=editable&&prerequisites&&(if(digital) KolPcm.tester(number)!=null else armed)
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
            Text(if(digital)"ChatGPT otomatik cevaplama" else "Yerel echo otomatik cevaplama")
            Switch(checked=cur.takeover||h.takeoverOnPending,enabled=cur.takeover||h.takeoverOnPending||mayEnable,onCheckedChange={on->
                if(!on){KolBrowserBus.disarm();setTakeover(false);tick++}
                else if(mayEnable){
                    val ok=if(digital)KolBrowserBus.arm(number) else KolBrowserBus.ready()
                    if(ok){notice=if(digital)"ChatGPT otomatik cevaplama hazırlanıyor" else "Echo testi hazırlanıyor";tick++;setTakeover(true)}
                    else {notice="Bağlantı hazır değil";tick++}
                }
            })
        }
        if(digital){
            Text(if(cur.takeover)"İzinli test araması bekleniyor. Mikrofon önce, Voice sonra; iki kanal hazırsa en erken 2 saniyede cevaplanır."
                else "Hazır olmak için Shizuku, telefon rolü, mikrofon, tek SIM ve test numarası gerekli.")
            Text("Tek arama / 90 saniye. Ses kanalları hazır değilse otomatik bağlantı kurulmaz.")
        }
        Text(h.readinessDetail)
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){Text("Yerel sesi sustur (deneysel)");Switch(checked=cur.muteEarpiece,enabled=editable,onCheckedChange={rt.setMuteEarpiece(it)})}
        Text(if(digital)"ChatGPT modu: yalnızca izinli test numarası; iki PCM kanalı hazırlanır." else "Yerel echo: arayan kişi kendi sesini geri alır.")
        HorizontalDivider();Text("4. ChatGPT bağlantısı")
        Button(onClick={
            if(!digital&&editable){KolBrowserBus.selectDigital(true);digital=true;tick++}
            scope.launch{delay(350);scroll.animateScrollTo(browserY.coerceIn(0,scroll.maxValue))}
        },enabled=digital||editable){Text("ChatGPT dijital bağlantısını aç")}
        Text("Bu düğme ayrı tarayıcı açmaz ve hazır test aramasını kapatmaz.")
        OutlinedButton(enabled=editable&&!digital,onClick={ctx.startActivity(Intent(ctx,KolBrowserActivity::class.java))}){Text("Bağımsız fiziksel mikrofon testi")}
        Text("Fiziksel mikrofon testi telefon görüşmesine bağlı değildir.")
        OutlinedTextField(prompt,{prompt=it},label={Text("Başlangıç promptu")},modifier=Modifier.fillMaxWidth(),minLines=4)
        OutlinedTextField(menu,{menu=it},label={Text("Test menüsü")},modifier=Modifier.fillMaxWidth(),minLines=2)
        Button(onClick={persist("prompt",prompt);persist("menu",menu)}){Text("Prompt ve menüyü kaydet")}
        OutlinedButton(onClick={val clipboard=ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager;clipboard.setPrimaryClip(ClipData.newPlainText("KOL TEST",prompt+"\n\n"+menu));notice="Test promptu kopyalandı"}){Text("Test promptunu kopyala")}
        OutlinedTextField(transcript,{transcript=it},label={Text("Test dökümü (elle yapıştır)")},modifier=Modifier.fillMaxWidth(),minLines=3)
        OutlinedTextField(summary,{summary=it},label={Text("Test özeti (elle yapıştır)")},modifier=Modifier.fillMaxWidth(),minLines=3)
        Button(onClick={persist("transcript",transcript);persist("summary",summary)}){Text("Test metinlerini sakla")}
        OutlinedButton(onClick={runCatching{store.delete("transcript");store.delete("summary");transcript="";summary="";notice="Test metinleri silindi"}.onFailure{notice="Silme başarısız"}}){Text("Test metinlerini sil")}
        if(notice.isNotEmpty())Text(notice)
    }
}
