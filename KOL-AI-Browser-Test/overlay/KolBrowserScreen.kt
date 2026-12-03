package io.github.sparkcyf.voicesipagent.app

import android.content.Context
import android.content.Intent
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay


@Composable internal fun KolBrowserScreen(rt:GatewayRuntime,modifier:Modifier,requestDialer:()->Unit,chooseDialer:()->Unit,setTakeover:(Boolean)->Unit){
    val ctx=LocalContext.current
    val h by rt.health.collectAsState()
    val cur by rt.settingsFlow.collectAsState()
    remember{KolBrowserBus.selectDigital(true);true}
    DisposableEffect(Unit){onDispose{KolFirefoxBridge.stop();KolBrowserBus.disarm();rt.setTakeover(false)}}
    var tick by remember{mutableIntStateOf(0)}
    fun snapshot():List<Any?>{val a=KolBrowserBus.session;return listOf(a?.id,a?.answered,a?.voiceReady,a?.browserDetail,a?.connectedInMs,a?.outputDrops,a?.browserDrops,a?.outputUnderruns,KolBrowserBus.ready(),KolBrowserBus.status,KolBrowserBus.lastConnectionMs,KolBrowserBus.lastDrops,KolBrowserBus.lastUnderruns,KolFirefoxBridge.status,KolFirefoxBridge.isReady(),ctx.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO))}
    LaunchedEffect(Unit){var previous=snapshot();while(true){delay(if(KolBrowserBus.session==null)1000L else 750L);val next=snapshot();if(previous!=next){previous=next;tick++}}}
    DisposableEffect(Unit){val main=Handler(Looper.getMainLooper());val listener:()->Unit={main.post{tick++};Unit};KolBrowserBus.observe(listener);onDispose{KolBrowserBus.unobserve(listener)}}
    val activeSession=remember(tick){KolBrowserBus.session}
    val answered=remember(tick){activeSession?.answered==true}
    val armed=remember(tick){KolBrowserBus.ready()}
    val status=remember(tick){KolBrowserBus.status}
    LaunchedEffect(cur.takeover,armed){if(cur.takeover&&!KolBrowserBus.ready())rt.setTakeover(false)}
    val editable=!cur.takeover&&!h.dialerChangeRunning&&!h.takeoverOnPending
    val activeSlots=h.sims.map{it.slot}.toSet()
    val selectedSlots=activeSlots-cur.inboundExcludedSlots
    val oneSim=selectedSlots.size==1
    fun selectOnly(slot:Int){
        if(slot !in activeSlots)return
        rt.applySettings{old->old.copy(inboundExcludedSlots=(old.inboundExcludedSlots+activeSlots+setOf(0,1))-slot)}
    }
    val connected=h.shizuku.name=="CONNECTED"
    val mayEnable=editable&&h.holdsDialer&&connected&&oneSim
    var notice by remember{mutableStateOf("")}
    var announcementReady by remember{mutableStateOf(KolConsentAudio.available(ctx))}
    var recording by remember{mutableStateOf(false)}
    var stopped by remember{mutableStateOf(false)}
    fun recordAnnouncement(){
        if(recording||cur.takeover||h.takeoverOnPending||KolBrowserBus.session!=null)return
        recording=true
        notice="Kısa bilgilendirmeyi 4 saniye içinde tamamlayın."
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
                if(!KolBrowserBus.ready()&&KolBrowserBus.arm()){
                    rt.setKeepDefaultDialer(true)
                    rt.setMuteEarpiece(KolExtensionConfig.get(ctx).localOutputMute)
                    setTakeover(true)
                }
                delay(3000)
            }
        }
    }
    val micGranted=remember(tick){ctx.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED}
    val announcementDuration=remember(announcementReady,recording){KolConsentAudio.durationSeconds(ctx)}
    val power=ctx.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
    // Preserve a valid saved selection. Never choose between two ambiguous lines.
    LaunchedEffect(activeSlots,selectedSlots,editable,connected,h.systemSimSlot){
        if(connected&&editable&&!oneSim){
            val choice=activeSlots.singleOrNull()?:h.systemSimSlot?.takeIf{it in activeSlots}
            if(choice!=null)selectOnly(choice)
        }
    }
    LaunchedEffect(Unit){runCatching{rt.shizuku.start()}}
    LaunchedEffect(Unit){while(true){if(KolExtensionConfig.idle())KolExtensionConfig.refresh(ctx);delay(300000)}}
    val gatewayReady=cur.takeover&&h.cellularReady&&oneSim&&armed
    val ready=connected&&h.holdsDialer&&oneSim&&announcementReady&&gatewayReady&&KolFirefoxBridge.isReady()
    val gold=Color(0xFFF3D477)
    val mint=Color(0xFF9FE2B5)
    val muted=Color(0xFFA9C5BD)
    val panel=Color(0xFF103C33)
    val dark=Color(0xFF062D25)
    var popup by remember{mutableStateOf(false)}
    var testNumber by remember{mutableStateOf("")}
    LaunchedEffect(Unit){KolFirefoxBridge.start(ctx.applicationContext)}
    fun stopSystem(){
        stopped=true;KolBrowserBus.disarm();setTakeover(false);tick++
    }
    fun copyReport(){
        val t=KolAudioDiagnostic.reportText()+"\n"+(activeSession?.timings()?:KolBrowserBus.lastTimings)
        (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("PCM V4",t))
        notice="PCM raporu kopyalandı"
    }
    MaterialTheme(colorScheme=darkColorScheme(primary=gold,onPrimary=dark,background=dark,onBackground=Color.White,surface=panel,onSurface=Color.White,surfaceVariant=panel,onSurfaceVariant=muted)){
      Surface(modifier.fillMaxSize(),color=dark){
        Column(Modifier.fillMaxSize()){
          Column(Modifier.fillMaxWidth().padding(horizontal=12.dp,vertical=6.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween){
              Text("KØL Firefox",color=gold,fontWeight=FontWeight.Bold,style=MaterialTheme.typography.titleLarge)
              TextButton(onClick={popup=true}){Text("⚙ Ayarlar")}
            }
            Text(when{activeSession!=null->"● Görüşme aktif";stopped->"○ Sistem durdu";ready->"● Aramaya hazır";else->"○ Hazırlanıyor"},color=if(ready||activeSession!=null)mint else gold,style=MaterialTheme.typography.titleMedium)
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
              Text("Shizuku "+if(connected)"✓" else "○",color=if(connected)mint else muted,style=MaterialTheme.typography.bodySmall)
              Text("Telefon "+if(h.holdsDialer)"✓" else "○",color=if(h.holdsDialer)mint else muted,style=MaterialTheme.typography.bodySmall)
              Text("SIM "+if(oneSim)"✓" else "○",color=if(oneSim)mint else muted,style=MaterialTheme.typography.bodySmall)
              Text("ChatGPT "+if(KolFirefoxBridge.isReady()||activeSession?.voiceReady==true)"✓" else "○",color=muted,style=MaterialTheme.typography.bodySmall)
            }
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(4.dp)){
              OutlinedButton(onClick={runCatching{rt.shizuku.start();rt.shizuku.requestPermission()}.onFailure{notice="Shizuku izni gerekli"}},modifier=Modifier.weight(1f),contentPadding=PaddingValues(2.dp)){Text("Shizuku",style=MaterialTheme.typography.labelSmall)}
              OutlinedButton(onClick={if(!h.holdsDialer)requestDialer() else popup=true},modifier=Modifier.weight(1f),contentPadding=PaddingValues(2.dp)){Text("Telefon",style=MaterialTheme.typography.labelSmall)}
              Button(onClick={if(activeSession!=null){KolBrowserBus.finish(activeSession);tick++}else if(stopped){stopped=false;if(!announcementReady)popup=true}else stopSystem()},modifier=Modifier.weight(1f),contentPadding=PaddingValues(2.dp)){Text(if(activeSession!=null)"Kapat" else if(stopped)"Başlat" else "Durdur",style=MaterialTheme.typography.labelSmall)}
            }
            val a=activeSession
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
              listOf("Bağlantı" to ((a?.connectedInMs?:KolBrowserBus.lastConnectionMs).toString()+" ms"),"Kayıp" to (a?.let{it.outputDrops+it.browserDrops}?:KolBrowserBus.lastDrops).toString(),"Kesinti" to (a?.outputUnderruns?:KolBrowserBus.lastUnderruns).toString()).forEach{(k,v)->
               Card(modifier=Modifier.weight(1f),colors=CardDefaults.cardColors(containerColor=panel)){Column(Modifier.padding(7.dp),horizontalAlignment=Alignment.CenterHorizontally){Text(k,color=muted,style=MaterialTheme.typography.labelSmall);Text(v,color=gold,fontWeight=FontWeight.Bold)}}
              }
            }
            Button(onClick={copyReport()},modifier=Modifier.fillMaxWidth(),contentPadding=PaddingValues(4.dp)){Text("Performans raporu")}
            Text(a?.browserDetail?:if(!announcementReady)"Telefon ayarlarında kısa bilgilendirme kaydı gerekli" else KolFirefoxBridge.status,color=muted,style=MaterialTheme.typography.labelSmall,maxLines=2)
            if(notice.isNotBlank())Text(notice,color=gold,style=MaterialTheme.typography.labelSmall,maxLines=1)
          }
          Column(Modifier.fillMaxWidth().padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Button(onClick={runCatching{ctx.startActivity(Intent(Intent.ACTION_VIEW,android.net.Uri.parse("https://chatgpt.com/")).setPackage("org.mozilla.firefox"))}.onFailure{notice="Firefox açılmadı"}},modifier=Modifier.fillMaxWidth()){Text("Firefox'u aç")}
            OutlinedButton(onClick={(ctx.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("KØL pairing",KolFirefoxBridge.token));notice="Eşleştirme kodu kopyalandı"},modifier=Modifier.fillMaxWidth()){Text("Eşleştirme kodunu kopyala")}
            Text("Firefox eklentisine kodu gir, ChatGPT sayfasını yenile ve Voice'u elle aç.")
          }
        }
      }
      if(popup)AlertDialog(onDismissRequest={popup=false},title={Text("Ayarlar")},text={
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
         if(!h.holdsDialer)OutlinedButton(onClick=chooseDialer){Text("Varsayılan telefon uygulaması")}
         Text("SIM seçimi")
         h.sims.forEach{sim->Row(verticalAlignment=Alignment.CenterVertically){RadioButton(selected=selectedSlots.singleOrNull()==sim.slot,enabled=editable,onClick={selectOnly(sim.slot)});Text("SIM "+(sim.slot+1)+" · "+(sim.carrier?:""))}}
         Text("Bilgilendirme: "+if(announcementReady)"Hazır" else "Kayıt gerekli")
         Text("Du snakker med KI. Lyd sendes til ChatGPT.",style=MaterialTheme.typography.bodySmall)
         OutlinedButton(enabled=editable&&!recording,onClick={if(ctx.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED)recordAnnouncement() else requestMic.launch(android.Manifest.permission.RECORD_AUDIO)}){Text(if(recording)"Kaydediliyor" else "Bilgilendirme kaydet")}
         HorizontalDivider()
         OutlinedButton(enabled=activeSession==null,onClick={KolExtensionConfig.refresh(ctx){notice=it}}){Text("Prompt güncelle")}
         Text("İsteğe bağlı test ses kaydı")
         OutlinedTextField(value=testNumber,onValueChange={testNumber=it},label={Text("Test arayan numara")},singleLine=true)
         OutlinedButton(enabled=activeSession==null,onClick={runCatching{KolAudioDiagnostic.arm(testNumber);notice="Tek test araması hazır (2 dk)"}.onFailure{notice=it.message?:"Test hatası"}}){Text("Ses kaydı için tek test hazırla")}
         Row{TextButton(onClick={runCatching{KolAudioDiagnostic.play("js")}.onFailure{notice="Kayıt yok"}}){Text("JS sesi")};TextButton(onClick={runCatching{KolAudioDiagnostic.play("phone")}.onFailure{notice="Kayıt yok"}}){Text("Telefon sesi")}}
         TextButton(onClick={KolAudioDiagnostic.clear();notice="Test silindi"}){Text("Teşhisi sil")}
        }
      },confirmButton={TextButton(onClick={popup=false}){Text("Kapat")}})
    }
}
