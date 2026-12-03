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
    LaunchedEffect(Unit){while(true){if(KolExtensionConfig.idle())KolExtensionConfig.refresh(ctx);delay(60000)}}
    LaunchedEffect(stopped,announcementReady){
        while(!stopped){
            if(KolBrowserBus.session==null&&KolBrowserBus.summarySessionId==null&&announcementReady&&power.isInteractive&&ctx.getSystemService(android.app.KeyguardManager::class.java)?.isKeyguardLocked!=true)KolWarmBrowser.ensure(ctx)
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
    var showSettings by remember{mutableStateOf(false)}
    var nativeRecovery by remember{mutableStateOf(false)}
    val homeReturn=remember(tick){KolBrowserBus.homeReturnSerial}
    LaunchedEffect(homeReturn){if(homeReturn>0)showSettings=false}
    var previewing by remember{mutableStateOf(false)}
    val gatewayReady=cur.takeover&&h.cellularReady&&oneSim&&armed
    val ready=connected&&h.holdsDialer&&oneSim&&announcementReady&&gatewayReady
    val selectedSim=h.sims.firstOrNull{it.slot in selectedSlots}
    val warmStatus=remember(tick){KolWarmBrowser.status}
    val lastMs=remember(tick){KolBrowserBus.lastConnectionMs}
    val lastGreeting=remember(tick){KolBrowserBus.lastGreeting}
    val gold=Color(0xFFF3D477)
    val mint=Color(0xFF9FE2B5)
    val muted=Color(0xFFA9C5BD)
    val panel=Color(0xFF103C33)
    val dark=Color(0xFF062D25)
    fun stopSystem(){
        stopped=true;KolWarmBrowser.clear();KolBrowserBus.disarm();setTakeover(false);tick++
    }
    val currentSnapshot=rememberUpdatedState<()->org.json.JSONObject>({
        val active=KolBrowserBus.session
        val audio=active?.audioOptions?:KolAudioPolicy.resolve(ctx,KolExtensionConfig.get(ctx))
        org.json.JSONObject().put("state",when{active!=null->"Görüşme aktif";stopped->"Sistem durduruldu";ready->"Aramaya hazır";else->"Hazırlanıyor"})
            .put("detail",active?.browserDetail?:KolBrowserBus.status).put("sim",selectedSim?.let{"SIM "+(it.slot+1)+" · "+(it.carrier?:"")}?: "SIM seçimi gerekli")
            .put("active",active!=null).put("ready",ready).put("lastMs",KolBrowserBus.lastConnectionMs).put("summary",KolBrowserBus.summaryStatus)
            .put("underruns",active?.outputUnderruns?:KolBrowserBus.lastUnderruns).put("drops",active?.let{it.outputDrops+it.browserDrops}?:KolBrowserBus.lastDrops)
            .put("buffer",active?.let{it.nativeAudio.size().toString()+"/"+it.targetBufferFrames}?:audio.frames.toString()).put("audioMode",audio.mode)
    })
    val currentControl=rememberUpdatedState<(String)->Unit>({cmd->when(cmd){
        "setup"->{nativeRecovery=true;showSettings=true};"start"->{if(announcementReady&&!recording&&!previewing)stopped=false else {nativeRecovery=true;showSettings=true}};"stop"->stopSystem();"hangup"->{KolBrowserBus.session?.let{KolBrowserBus.finish(it)};Unit};"browser"->if(!previewing&&KolBrowserBus.summarySessionId==null)openBrowser();else->Unit
    }})
    if(!nativeRecovery){
        val dashboard=remember{KolDashboard(ctx,{currentSnapshot.value.invoke()},{currentControl.value.invoke(it)})}
        DisposableEffect(dashboard){onDispose{dashboard.close()}}
        Column(modifier.fillMaxSize()){
            TextButton(onClick={nativeRecovery=true;showSettings=true},modifier=Modifier.fillMaxWidth()){Text("Yerel kurulum / kurtarma")}
            androidx.compose.ui.viewinterop.AndroidView(factory={dashboard.web},modifier=Modifier.weight(1f).fillMaxWidth())
        }
        return
    }
    MaterialTheme(colorScheme=darkColorScheme(primary=gold,onPrimary=dark,background=dark,onBackground=Color.White,surface=panel,onSurface=Color.White,surfaceVariant=panel,onSurfaceVariant=muted)){
        Surface(modifier.fillMaxSize(),color=dark){
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),verticalArrangement=Arrangement.spacedBy(14.dp)){
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween){
                    Column{
                        Text("KØL AI",color=gold,style=MaterialTheme.typography.headlineMedium,fontWeight=FontWeight.Bold)
                        Text("Telefon asistanı · v4.0.0",color=muted,style=MaterialTheme.typography.bodySmall)
                    }
                    OutlinedButton(onClick={nativeRecovery=false;showSettings=false}){Text("Web ana ekran")}
                }
                if(!showSettings){
                    Card(colors=CardDefaults.cardColors(containerColor=panel),shape=RoundedCornerShape(24.dp),modifier=Modifier.fillMaxWidth()){
                        Column(Modifier.fillMaxWidth().padding(24.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(8.dp)){
                            Text(if(activeSession!=null)"●" else if(ready)"●" else "○",color=if(ready)mint else gold,style=MaterialTheme.typography.headlineLarge)
                            Text(when{activeSession!=null->"Görüşme aktif";KolBrowserBus.summarySessionId!=null->"Sipariş özeti hazırlanıyor";stopped->"Sistem durduruldu";ready->"Aramaya hazır";else->"Hazırlanıyor"},style=MaterialTheme.typography.headlineSmall,fontWeight=FontWeight.SemiBold)
                            Text(selectedSim?.let{"SIM "+(it.slot+1)+" · "+(it.carrier?:"")}?: "SIM seçimi gerekli",color=muted)
                            Text(if(gatewayReady)"Gateway aktif" else h.readinessDetail,style=MaterialTheme.typography.bodySmall,color=muted)
                        }
                    }
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp)){
                        Card(modifier=Modifier.weight(1f),colors=CardDefaults.cardColors(containerColor=panel)){
                            Column(Modifier.padding(16.dp)){
                                Text("Son bağlantı",color=muted,style=MaterialTheme.typography.bodySmall)
                                Text(if(lastMs>0)"%.2f sn".format(java.util.Locale.US,lastMs/1000.0) else "—",style=MaterialTheme.typography.headlineSmall,color=gold)
                            }
                        }
                        Card(modifier=Modifier.weight(1f),colors=CardDefaults.cardColors(containerColor=panel)){
                            Column(Modifier.padding(16.dp)){
                                Text("Otomatik cevap",color=muted,style=MaterialTheme.typography.bodySmall)
                                Text(if(gatewayReady)"Aktif" else "Bekliyor",style=MaterialTheme.typography.titleLarge,color=if(gatewayReady)mint else gold)
                            }
                        }
                    }
                    Card(colors=CardDefaults.cardColors(containerColor=panel),modifier=Modifier.fillMaxWidth()){
                        Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
                            val checks=listOf("Shizuku" to connected,"Telefon izinleri" to h.holdsDialer,"Bilgilendirme" to announcementReady,"Gateway" to gatewayReady)
                            checks.forEach{(name,ok)->Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){Text(name);Text(if(ok)"Hazır" else "Bekliyor",color=if(ok)mint else gold)}}
                            HorizontalDivider(color=muted.copy(alpha=0.2f))
                            Text(warmStatus,style=MaterialTheme.typography.bodySmall,color=muted)
                            Text(lastGreeting,style=MaterialTheme.typography.bodySmall,color=muted)
                        }
                    }
                    if(!ready&&!stopped)Button(onClick={showSettings=true},modifier=Modifier.fillMaxWidth()){Text("Eksik kurulumu kontrol et")}
                    if(KolBrowserBus.summarySessionId!=null||KolBrowserBus.pendingDraft.isNotBlank()||KolBrowserBus.summaryStatus!="Sipariş özeti bekleniyor"){
                        Text(KolBrowserBus.summaryStatus,color=muted)
                        OutlinedButton(enabled=KolBrowserBus.summarySessionId==null&&KolBrowserBus.pendingDraft.isNotBlank(),onClick={ctx.startActivity(android.content.Intent(ctx,KolOrderReviewActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))},modifier=Modifier.fillMaxWidth()){Text("Sipariş özetini aç / yazdır")}
                    }
                    if(activeSession!=null){
                        Text(activeSession.browserDetail,color=muted)
                        Button(onClick={openBrowser()},enabled=answered,modifier=Modifier.fillMaxWidth()){Text("Görüşmeyi aç")}
                        OutlinedButton(onClick={KolBrowserBus.finish(activeSession);tick++},modifier=Modifier.fillMaxWidth()){Text("Aramayı kapat")}
                    }else if(stopped){
                        Button(enabled=!recording&&!previewing&&announcementReady,onClick={stopped=false},modifier=Modifier.fillMaxWidth()){Text("Otomatik sistemi başlat")}
                    }else{
                        OutlinedButton(onClick={stopSystem()},modifier=Modifier.fillMaxWidth()){Text("Sistemi durdur",color=Color(0xFFFFB0AC))}
                    }
                }else{
                    Text("Kurulum",style=MaterialTheme.typography.titleLarge,color=gold)
                    Text("Shizuku: "+if(connected)"Bağlı" else h.shizuku.name)
                    if(!connected)OutlinedButton(onClick={runCatching{rt.shizuku.start();rt.shizuku.requestPermission()}.onFailure{notice="Shizuku: "+it.message}}){Text("Shizuku bağlantısını başlat")}
                    Text("Telefon: "+if(h.holdsDialer)"Hazır" else "İzin gerekli")
                    if(!h.holdsDialer){
                        OutlinedButton(onClick=requestDialer,enabled=editable){Text("Telefon izni")}
                        OutlinedButton(onClick=chooseDialer,enabled=editable){Text("Varsayılan telefon uygulaması")}
                    }
                    Text("Mikrofon: "+if(micGranted)"İzin hazır" else "İzin gerekli")
                    HorizontalDivider()
                    Text("SIM seçimi",style=MaterialTheme.typography.titleMedium,color=gold)
                    h.sims.forEach{sim->Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween){
                        Text("SIM "+(sim.slot+1)+" · "+(sim.carrier?:""))
                        RadioButton(selected=selectedSlots.singleOrNull()==sim.slot,enabled=editable&&!previewing,onClick={selectOnly(sim.slot)})
                    }}
                    Text("Bilgilendirme kaydı: "+if(announcementReady)"%.2f sn".format(java.util.Locale.US,announcementDuration) else "Kayıt gerekli")
                    if(!announcementReady||stopped)OutlinedButton(enabled=editable&&!recording&&!previewing,onClick={
                        if(ctx.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED)recordAnnouncement()
                        else requestMic.launch(android.Manifest.permission.RECORD_AUDIO)
                    }){Text(if(recording)"Kaydediliyor..." else "Bilgilendirme kaydet")}
                    if(!announcementReady||stopped)Text("Du snakker med KI. Lyd sendes til ChatGPT.",color=muted,style=MaterialTheme.typography.bodySmall)
                    OutlinedButton(enabled=stopped&&editable&&announcementReady&&!recording&&!previewing&&activeSession==null,onClick={
                        previewing=true
                        KolConsentAudio.preview(ctx){ok->previewing=false;notice=if(ok)"Kayıt dinleme tamamlandı. Hışırtı duyuldu mu?" else "Yerel ses testi tamamlanamadı"}
                    }){Text(if(previewing)"Dinletiliyor..." else "Bilgilendirme kaydını dinle")}
                    Text("Dinleme testi için önce sistemi durdur. Arama sesiyle karşılaştır.",color=muted,style=MaterialTheme.typography.bodySmall)
                    if(stopped)Button(enabled=!recording&&!previewing&&announcementReady,onClick={stopped=false}){Text("Otomatik sistemi başlat")}
                    else OutlinedButton(onClick={stopSystem()}){Text("Sistemi durdur")}
                    HorizontalDivider()
                    Text("Bağlantı ve tanılama",style=MaterialTheme.typography.titleMedium,color=gold)
                    Text(status)
                    Text(warmStatus)
                    Text(remember(tick){KolBrowserBus.lastTimings},style=MaterialTheme.typography.bodySmall)
                    Text(lastGreeting,style=MaterialTheme.typography.bodySmall)
                    Button(onClick={openBrowser()},enabled=(activeSession==null||answered)&&!previewing&&KolBrowserBus.summarySessionId==null){Text(if(answered)"Görüşmeyi aç" else "ChatGPT aç")}
                    HorizontalDivider()
                    OutlinedButton(enabled=activeSession==null,onClick={ctx.startActivity(android.content.Intent(ctx,KolOrderReviewActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))}){Text("Yerel siparişler / STT modeli")}
                    Text("Web ve ses ayarları",style=MaterialTheme.typography.titleMedium,color=gold)
                    Text(extensionStatus,style=MaterialTheme.typography.bodySmall)
                    Text("Yüklü ayarlar: r"+remember(tick){KolExtensionConfig.get(ctx).revision},style=MaterialTheme.typography.bodySmall)
                    Text(remember(tick){KolExtensionConfig.status},style=MaterialTheme.typography.bodySmall)
                    OutlinedButton(enabled=activeSession==null,onClick={KolExtensionHost.test(ctx){extensionStatus=it}}){Text("Yerel JS motorunu test et")}
                    OutlinedButton(enabled=KolExtensionConfig.idle(),onClick={KolExtensionConfig.refresh(ctx){extensionStatus=it}}){Text("JavaScript ayarlarını güncelle")}
                    OutlinedButton(enabled=KolExtensionConfig.idle(),onClick={extensionStatus=runCatching{KolExtensionConfig.rollback(ctx)}.getOrDefault("Geri dönüş başarısız")}){Text("Önceki JS ayarlarına dön")}
                    val proposal=remember(tick){KolExtensionConfig.get(ctx).assistantSelector}
                    val approved=remember(tick){KolExtensionConfig.get(ctx).approvedAssistantSelector}
                    Text("Web metin seçicisi: "+(if(proposal.isBlank())"Henüz öneri yok" else proposal),style=MaterialTheme.typography.bodySmall)
                    if(proposal.isNotBlank()&&proposal!=approved)OutlinedButton(enabled=KolExtensionConfig.idle(),onClick={
                        android.app.AlertDialog.Builder(ctx).setTitle("Asistan metin alanını doğrula").setMessage("Yalnızca gerçek deneme aramasında asistan metni olduğu doğrulanan seçiciyi onayla. Yanlış seçici aramayı erken kapatabilir.\n"+proposal)
                            .setPositiveButton("Onayla"){_,_->extensionStatus=runCatching{KolExtensionConfig.approveSelector(ctx,proposal)}.getOrDefault("Onay başarısız")}
                            .setNegativeButton("İptal",null).show()
                    }){Text("Asistan seçicisini onayla")}
                    if(approved.isNotBlank())OutlinedButton(enabled=KolExtensionConfig.idle(),onClick={extensionStatus=runCatching{KolExtensionConfig.revokeSelector(ctx)}.getOrDefault("İşlem başarısız")}){Text("Seçici onayını kaldır")}
                    Text("Karşılama: "+remember(tick){KolExtensionConfig.get(ctx).greeting},style=MaterialTheme.typography.bodySmall)
                    if(notice.isNotBlank())Text(notice,color=gold)
                }
            }
        }
    }
}
