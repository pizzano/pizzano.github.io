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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay


@Composable internal fun KolBrowserScreen(rt:GatewayRuntime,modifier:Modifier,requestDialer:()->Unit,chooseDialer:()->Unit,setTakeover:(Boolean)->Unit){
    val ctx=LocalContext.current
    val h by rt.health.collectAsState()
    val cur by rt.settingsFlow.collectAsState()
    remember{KolBrowserBus.selectDigital(true);true}
    DisposableEffect(Unit){onDispose{KolWarmBrowser.clear();KolBrowserBus.disarm();rt.setTakeover(false)}}
    var tick by remember{mutableIntStateOf(0)}
    LaunchedEffect(Unit){while(true){delay(200);tick++}}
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
                if(KolBrowserBus.arm()){
                    rt.setKeepDefaultDialer(true)
                    rt.setMuteEarpiece(false)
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
    LaunchedEffect(Unit){while(true){if(KolBrowserBus.session==null)KolExtensionConfig.refresh(ctx);delay(60000)}}
    LaunchedEffect(stopped,announcementReady){
        while(!stopped){
            if(KolBrowserBus.session==null&&announcementReady&&power.isInteractive&&ctx.getSystemService(android.app.KeyguardManager::class.java)?.isKeyguardLocked!=true)KolWarmBrowser.ensure(ctx)
            delay(1000)
        }
    }
    var extensionStatus by remember{mutableStateOf("Eklenti altyapısı hazır • yerel güvenli mod")}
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
        Text("V0.9.6 • Otomatik karşılama")
        Text("Kurulum kontrolü",style=MaterialTheme.typography.titleMedium)
        Text("Mikrofon: "+if(micGranted)"İzin hazır" else "İzin gerekli")
        Text(remember(tick){KolWarmBrowser.status})
        Text(remember(tick){KolBrowserBus.lastTimings},style=MaterialTheme.typography.bodySmall)
        Text("Shizuku: "+if(connected)"Bağlı" else h.shizuku.name)
        if(h.shizukuDetail.isNotBlank())Text(h.shizukuDetail,style=MaterialTheme.typography.bodySmall)
        if(!connected)OutlinedButton(onClick={
            runCatching{rt.shizuku.start();rt.shizuku.requestPermission()}.onFailure{notice="Shizuku: "+it.message}
        }){Text("Shizuku bağlantısını başlat")}
        Text("Telefon: "+if(h.holdsDialer)"Hazır" else "İzin gerekli")
        if(!h.holdsDialer){
            OutlinedButton(onClick=requestDialer,enabled=editable){Text("Telefon izni")}
            OutlinedButton(onClick=chooseDialer,enabled=editable){Text("Varsayılan telefon uygulaması")}
        }
        HorizontalDivider()
        Text("Gelen aramalar için tek SIM seç")
        h.sims.forEach{sim->Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
            Text("SIM "+(sim.slot+1)+" "+(sim.carrier?:""))
            RadioButton(selected=selectedSlots.singleOrNull()==sim.slot,enabled=editable,onClick={selectOnly(sim.slot)})
        }}
        Text(if(stopped)"Sistem durduruldu" else if(cur.takeover||h.takeoverOnPending)"Otomatik cevaplama aktif" else "Otomatik başlatma • hazırlık bekleniyor")
        Text("Bilgilendirme kaydı: "+(if(announcementReady)"%.2f sn".format(java.util.Locale.US,announcementDuration) else "Kayıt gerekli"),style=MaterialTheme.typography.bodySmall)
        if(!announcementReady||stopped){
            OutlinedButton(enabled=editable&&!recording,onClick={
                if(ctx.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED)recordAnnouncement()
                else requestMic.launch(android.Manifest.permission.RECORD_AUDIO)
            }){Text(if(recording)"Bilgilendirme kaydediliyor..." else "Kısa bilgilendirme kaydet")}
            Text("Örnek: Du snakker med KI. Lyd sendes til ChatGPT.",style=MaterialTheme.typography.bodySmall)
        }
        if(!stopped){
            OutlinedButton(onClick={stopped=true;KolWarmBrowser.clear();KolBrowserBus.disarm();setTakeover(false);tick++}){Text("Sistemi durdur")}
        }else{
            OutlinedButton(enabled=!recording&&announcementReady,onClick={stopped=false}){Text("Otomatik sistemi başlat")}
            Text("Buradan kısa bilgilendirme kaydını yenileyebilirsiniz.",style=MaterialTheme.typography.bodySmall)
        }
        Text(status)
        Text(if(cur.takeover&&h.cellularReady&&oneSim&&armed)"ChatGPT Gateway ready • otomatik" else h.readinessDetail,style=MaterialTheme.typography.bodySmall)
        if(!cur.takeover){
            if(!connected)Text("Shizuku bağlantısı gerekli",color=MaterialTheme.colorScheme.error)
            if(!h.holdsDialer)Text("Varsayılan telefon uygulaması gerekli",color=MaterialTheme.colorScheme.error)
            if(!oneSim)Text("Yalnızca bir SIM seçin",color=MaterialTheme.colorScheme.error)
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
        Text("ChatGPT aramadan önce hazırlanır. Voice hazır olunca çalma sesi kesilir. Ön yükleme başarısız olursa normal bağlantı kullanılır.",style=MaterialTheme.typography.bodySmall)
        HorizontalDivider()
        Text("JavaScript eklentileri",style=MaterialTheme.typography.titleMedium)
        Text(extensionStatus,style=MaterialTheme.typography.bodySmall)
        OutlinedButton(enabled=activeSession==null,onClick={KolExtensionHost.test(ctx){extensionStatus=it}}){Text("Eklenti altyapısını test et")}
        Text(remember(tick){KolExtensionConfig.status},style=MaterialTheme.typography.bodySmall)
        OutlinedButton(enabled=activeSession==null,onClick={KolExtensionConfig.refresh(ctx){extensionStatus=it}}){Text("JavaScript ayarlarını güncelle")}
        Text("Karşılama: "+remember(tick){KolExtensionConfig.get(ctx).greeting},style=MaterialTheme.typography.bodySmall)
        Text("GitHub settings.js otomatik kontrol edilir. Ham uzaktan kod yürütülmez. Prompt ve menü eklenmedi.",style=MaterialTheme.typography.bodySmall)
        if(notice.isNotBlank())Text(notice)
    }
}
