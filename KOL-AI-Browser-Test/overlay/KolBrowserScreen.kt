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
    val prefs=remember{ctx.getSharedPreferences("kol_single_panel",Context.MODE_PRIVATE)}
    var stopped by remember{mutableStateOf(!prefs.getBoolean("auto_answer",false))}
    var greetingEnabled by remember{mutableStateOf(prefs.getBoolean("greeting",true))}
    var preloadEnabled by remember{mutableStateOf(prefs.getBoolean("preload",true))}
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
    LaunchedEffect(stopped,announcementReady,preloadEnabled){
        while(!stopped){
            if(preloadEnabled&&KolBrowserBus.session==null&&announcementReady&&power.isInteractive&&ctx.getSystemService(android.app.KeyguardManager::class.java)?.isKeyguardLocked!=true)KolWarmBrowser.ensure(ctx)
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
        stopped=true;prefs.edit().putBoolean("auto_answer",false).apply();KolWarmBrowser.clear();KolBrowserBus.disarm();setTakeover(false);tick++
    }
    MaterialTheme(colorScheme=darkColorScheme(primary=gold,onPrimary=dark,background=dark,onBackground=Color.White,surface=panel,onSurface=Color.White,surfaceVariant=panel,onSurfaceVariant=muted)){
        Surface(modifier.fillMaxSize(),color=dark){
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),verticalArrangement=Arrangement.spacedBy(14.dp)){
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween){
                    Column {
                        Text("KØL AI",color=gold,style=MaterialTheme.typography.headlineMedium,fontWeight=FontWeight.Bold)
                        Text("Telefon asistanı · v0.9.8",color=muted,style=MaterialTheme.typography.bodySmall)
                    }
                    Text(if(ready)"● Hazır" else if(stopped)"○ Kapalı" else "○ Bekliyor",color=if(ready)mint else gold)
                }
                Card(colors=CardDefaults.cardColors(containerColor=panel),modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(18.dp)){
                    Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                            Column(Modifier.weight(1f)){Text("Otomatik cevaplama",fontWeight=FontWeight.SemiBold);Text(if(gatewayReady)"Aktif" else if(stopped)"Kapalı" else "Kurulum bekleniyor",color=muted,style=MaterialTheme.typography.bodySmall)}
                            Switch(checked=!stopped,enabled=activeSession==null&&!recording&&!previewing,onCheckedChange={on->
                                if(on){stopped=false;prefs.edit().putBoolean("auto_answer",true).apply()}else stopSystem()
                            })
                        }
                        HorizontalDivider(color=muted.copy(alpha=0.2f))
                        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                            Column(Modifier.weight(1f)){Text("Otomatik karşılama");Text("Kısa açılış promptu",color=muted,style=MaterialTheme.typography.bodySmall)}
                            Switch(checked=greetingEnabled,enabled=activeSession==null,onCheckedChange={greetingEnabled=it;prefs.edit().putBoolean("greeting",it).apply()})
                        }
                        HorizontalDivider(color=muted.copy(alpha=0.2f))
                        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                            Column(Modifier.weight(1f)){Text("Ön yükleme");Text("ChatGPT projesini hazır tut",color=muted,style=MaterialTheme.typography.bodySmall)}
                            Switch(checked=preloadEnabled,enabled=activeSession==null,onCheckedChange={preloadEnabled=it;prefs.edit().putBoolean("preload",it).apply();if(!it)KolWarmBrowser.clear()})
                        }
                    }
                }
                Card(colors=CardDefaults.cardColors(containerColor=panel),modifier=Modifier.fillMaxWidth()){
                    Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
                        Text("KØL AI projesi",color=gold,fontWeight=FontWeight.SemiBold)
                        Text(selectedSim?.let{"SIM "+(it.slot+1)+" · "+(it.carrier?:"")} ?: "SIM seçimi gerekli",color=muted)
                        Text(if(lastMs>0)"Son bağlantı: %.2f sn".format(java.util.Locale.US,lastMs/1000.0) else "Henüz bağlantı ölçülmedi",style=MaterialTheme.typography.bodySmall,color=muted)
                        Text(warmStatus,style=MaterialTheme.typography.bodySmall,color=muted)
                        Button(onClick={openBrowser()},enabled=(activeSession==null||answered)&&!previewing,modifier=Modifier.fillMaxWidth()){Text(if(answered)"Görüşmeyi aç" else "KØL AI projesini aç")}
                        if(activeSession!=null)OutlinedButton(onClick={KolBrowserBus.finish(activeSession);tick++},modifier=Modifier.fillMaxWidth()){Text("Aramayı kapat")}
                    }
                }
                Text("Bağlantı ve izinler",color=gold,style=MaterialTheme.typography.titleMedium)
                Card(colors=CardDefaults.cardColors(containerColor=panel),modifier=Modifier.fillMaxWidth()){
                    Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
                        val checks=listOf("Shizuku" to connected,"Telefon izni" to h.holdsDialer,"Mikrofon izni" to micGranted,"Arayan bilgilendirmesi" to announcementReady,"Gateway" to gatewayReady)
                        checks.forEach{(name,ok)->Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){Text(name);Text(if(ok)"Hazır" else "Bekliyor",color=if(ok)mint else gold)}}
                        if(!connected)OutlinedButton(onClick={runCatching{rt.shizuku.start();rt.shizuku.requestPermission()}.onFailure{notice="Shizuku: "+it.message}},modifier=Modifier.fillMaxWidth()){Text("Shizuku bağla")}
                        if(!h.holdsDialer){
                            OutlinedButton(onClick=requestDialer,enabled=editable,modifier=Modifier.fillMaxWidth()){Text("Telefon izni")}
                            OutlinedButton(onClick=chooseDialer,enabled=editable,modifier=Modifier.fillMaxWidth()){Text("Varsayılan telefon uygulaması")}
                        }
                        if(h.sims.isNotEmpty()){
                            HorizontalDivider(color=muted.copy(alpha=0.2f))
                            Text("SIM seçimi",color=gold)
                            h.sims.forEach{sim->Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween){
                                Text("SIM "+(sim.slot+1)+" · "+(sim.carrier?:""))
                                RadioButton(selected=selectedSlots.singleOrNull()==sim.slot,enabled=editable&&!previewing,onClick={selectOnly(sim.slot)})
                            }}
                        }
                        HorizontalDivider(color=muted.copy(alpha=0.2f))
                        Text("Bilgilendirme: "+if(announcementReady)"%.2f sn".format(java.util.Locale.US,announcementDuration) else "Kayıt gerekli")
                        if(!announcementReady||stopped)OutlinedButton(enabled=editable&&!recording&&!previewing,onClick={
                            if(ctx.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED)recordAnnouncement()
                            else requestMic.launch(android.Manifest.permission.RECORD_AUDIO)
                        },modifier=Modifier.fillMaxWidth()){Text(if(recording)"Kaydediliyor..." else "Bilgilendirme kaydet")}
                        Text("Du snakker med KI. Lyd sendes til ChatGPT.",color=muted,style=MaterialTheme.typography.bodySmall)
                        OutlinedButton(enabled=stopped&&editable&&announcementReady&&!recording&&!previewing&&activeSession==null,onClick={
                            previewing=true
                            KolConsentAudio.preview(ctx){ok->previewing=false;notice=if(ok)"Kayıt dinleme tamamlandı" else "Yerel ses testi tamamlanamadı"}
                        },modifier=Modifier.fillMaxWidth()){Text(if(previewing)"Dinletiliyor..." else "Bilgilendirmeyi dinle")}
                    }
                }
                Text("Karşılama: "+remember(tick){KolExtensionConfig.get(ctx).greeting},color=muted,style=MaterialTheme.typography.bodySmall)
                OutlinedButton(enabled=activeSession==null,onClick={KolExtensionConfig.refresh(ctx){extensionStatus=it}},modifier=Modifier.fillMaxWidth()){Text("Açılış promptunu güncelle")}
                Text(extensionStatus,color=muted,style=MaterialTheme.typography.bodySmall)
                Text(status,color=muted,style=MaterialTheme.typography.bodySmall)
                Text(lastGreeting,color=muted,style=MaterialTheme.typography.bodySmall)
                if(notice.isNotBlank())Text(notice,color=gold)
            }
        }
    }
}
