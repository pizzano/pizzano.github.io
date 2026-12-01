package io.github.sparkcyf.voicesipagent.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

@Composable internal fun KolPcScreen(rt:GatewayRuntime,modifier:Modifier,requestDialer:()->Unit,
    chooseDialer:()->Unit,setTakeover:(Boolean)->Unit){
    val h by rt.health.collectAsState()
    val cur by rt.settingsFlow.collectAsState()
    var code by remember{mutableStateOf("")}
    var number by remember{mutableStateOf("")}
    var notice by remember{mutableStateOf("")}
    var heartbeat by remember{mutableIntStateOf(0)}
    LaunchedEffect(Unit){while(true){delay(500);heartbeat++}}
    val ready=remember(heartbeat){KolPcConfig.ready()}
    val status=remember(heartbeat){KolPcConfig.status}
    val editable=!cur.takeover&&!h.dialerChangeRunning&&!h.takeoverOnPending
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
        verticalArrangement=Arrangement.spacedBy(12.dp)){
        Text("KØL PC Bridge",style=MaterialTheme.typography.headlineMedium)
        Text("SADECE TEST • Gerçek müşteri hattını kullanma. Test sırasında diğer aramalar reddedilebilir.")
        Text("1. Shizuku: "+if(h.shizuku.name=="CONNECTED")"Bağlı" else "Bağlantı gerekli")
        OutlinedButton(onClick={runCatching{rt.shizuku.requestPermission()}}){Text("Shizuku izni")}
        Text("2. Telefon izni: "+if(h.holdsDialer)"Hazır" else "Gerekli")
        OutlinedButton(onClick=requestDialer,enabled=editable){Text("Telefon izni ver")}
        OutlinedButton(onClick=chooseDialer){Text("Varsayılan telefon uygulamasını seç")}
        Text("3. PC eşleştirmesi")
        OutlinedTextField(value=code,onValueChange={code=it},label={Text("PC'deki geçici eşleştirme kodu")},
            singleLine=true,enabled=editable,modifier=Modifier.fillMaxWidth(),visualTransformation=PasswordVisualTransformation())
        OutlinedTextField(value=number,onValueChange={number=it},label={Text("Sadece kendi test arayan numaran")},
            singleLine=true,enabled=editable,modifier=Modifier.fillMaxWidth())
        Button(onClick={
            if(KolPcConfig.configure(code,number)){code="";number="";notice="Kaydedildi (yalnızca bu oturum)."}
            else notice="Kod veya Norveç test numarası geçersiz."
            heartbeat++
        },enabled=editable){Text("Eşleştir")}
        Text(status)
        if(notice.isNotEmpty())Text(notice)
        Text("4. Yalnızca test SIM kartını aç")
        for(sim in h.sims){
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
                Text("SIM "+(sim.slot+1)+" "+(sim.carrier?: ""))
                Switch(checked=sim.slot !in cur.inboundExcludedSlots,enabled=editable,
                    onCheckedChange={rt.setSimInbound(sim.slot,it)})
            }
        }
        Text("5. Otomatik cevaplama — test")
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
            Text(if(cur.takeover)"Açık" else "Kapalı")
            Switch(checked=cur.takeover,enabled=cur.takeover||editable&&ready&&h.sims.count{it.slot !in cur.inboundExcludedSlots}==1,
                onCheckedChange={setTakeover(it)})
        }
        Text(h.readinessDetail)
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
            Text("Telefon yerel sesini sustur (sonraki arama)")
            Switch(checked=cur.muteEarpiece,onCheckedChange={rt.setMuteEarpiece(it)},enabled=editable)
        }
        Text("ECHO testi: arayan kişi kendi sesini PC üzerinden geri duyar. PC'de fiziksel hoparlör/mikrofon kullanılmaz. Test en fazla 175 sn. İş bitince otomatik cevaplamayı kapat ve eski telefon uygulamasına dön.")
        OutlinedButton(enabled=editable,onClick={KolPcConfig.clear();heartbeat++}){Text("Eşleştirmeyi temizle")}
    }
}
