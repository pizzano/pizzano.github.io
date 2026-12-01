package io.github.sparkcyf.voicesipagent.app

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.InputType
import android.widget.EditText
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val bg=Color(0xFFF2F2F7)
private val surface=Color.White
private val ink=Color(0xFF1C1C1E)
private val secondary=Color(0xFF6C6C70)
private val green=Color(0xFF34C759)
private val blue=Color(0xFF007AFF)
private val red=Color(0xFFFF3B30)

@Composable private fun Group(caption:String,content:@Composable ColumnScope.()->Unit){
    Text(caption.uppercase(),color=secondary,fontSize=12.sp,modifier=Modifier.padding(start=16.dp,bottom=6.dp))
    Column(Modifier.fillMaxWidth().background(surface,RoundedCornerShape(13.dp)),content=content)
}
@Composable private fun Line(){HorizontalDivider(Modifier.padding(start=16.dp),color=Color(0xFFE5E5EA),thickness=0.5.dp)}
@Composable private fun ToggleRow(label:String,on:Boolean,enabled:Boolean=true,detail:String="",change:(Boolean)->Unit){
    Row(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=5.dp).heightIn(min=44.dp),verticalAlignment=Alignment.CenterVertically){
        Column(Modifier.weight(1f).padding(end=8.dp)){
            Text(label,color=if(enabled)ink else secondary,fontSize=16.sp)
            if(detail.isNotBlank())Text(detail,color=secondary,fontSize=12.sp)
        }
        Switch(checked=on,onCheckedChange=change,enabled=enabled,colors=SwitchDefaults.colors(
            checkedThumbColor=Color.White,checkedTrackColor=green,checkedBorderColor=Color.Transparent,
            uncheckedThumbColor=Color.White,uncheckedTrackColor=Color(0xFFE9E9EB),uncheckedBorderColor=Color.Transparent))
    }
}
@Composable private fun StatusRow(label:String,value:String,ok:Boolean?=null,action:(()->Unit)?=null){
    Row(Modifier.fillMaxWidth().then(if(action!=null)Modifier.clickable(onClick=action) else Modifier)
        .padding(horizontal=16.dp,vertical=12.dp).heightIn(min=23.dp),verticalAlignment=Alignment.CenterVertically){
        Text(label,fontSize=16.sp,color=ink,modifier=Modifier.weight(1f))
        Text(value,fontSize=14.sp,color=when(ok){true->Color(0xFF248A3D);false->red;null->secondary},textAlign=TextAlign.End)
        if(action!=null)Text("  ›",color=secondary,fontSize=22.sp)
    }
}
@Composable private fun LinkRow(label:String,action:()->Unit){
    Row(Modifier.fillMaxWidth().clickable(onClick=action).padding(horizontal=16.dp,vertical=13.dp),verticalAlignment=Alignment.CenterVertically){
        Text(label,fontSize=16.sp,color=blue,modifier=Modifier.weight(1f));Text("›",color=secondary,fontSize=22.sp)
    }
}
private fun tell(ctx:Context,text:String){AlertDialog.Builder(ctx).setMessage(text).setPositiveButton("Tamam",null).show()}
private fun editKey(ctx:Context,rt:GatewayRuntime){
    if(rt.settingsFlow.value.takeover){tell(ctx,"Önce otomatik cevaplamayı kapat.");return}
    val input=EditText(ctx).apply{isSingleLine=true;inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD;hint="sk-…"}
    AlertDialog.Builder(ctx).setTitle("OpenAI API anahtarı").setMessage("Anahtar yalnızca telefonda şifreli saklanır.")
        .setView(input).setPositiveButton("Kaydet"){_,_->if(!rt.settingsFlow.value.takeover&&!KolAiConfig.save(input.text.toString().trim()))tell(ctx,"Anahtar kaydedilemedi.");input.text.clear()}
        .setNeutralButton("Kaldır"){_,_->if(!rt.settingsFlow.value.takeover&&!KolAiConfig.clear())tell(ctx,"Anahtar silinemedi.")}
        .setNegativeButton("Vazgeç",null).create().apply{setOnDismissListener{input.text.clear()};show()}
}

private fun editRelay(ctx:Context,rt:GatewayRuntime){
    if(rt.settingsFlow.value.takeover){tell(ctx,"Önce otomatik cevaplamayı kapat.");return}
    val fields=android.widget.LinearLayout(ctx).apply{orientation=android.widget.LinearLayout.VERTICAL;setPadding(32,8,32,8)}
    val url=EditText(ctx).apply{isSingleLine=true;hint="wss://sunucu/v1/phone";setText(KolAiConfig.relay?.url.orEmpty())}
    val token=EditText(ctx).apply{isSingleLine=true;inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD;hint="Sunucu erişim kodu"}
    fields.addView(url);fields.addView(token)
    AlertDialog.Builder(ctx).setTitle("5. Web AI motoru")
        .setMessage("Yalnız kendi güvenilir sunucunu bağla. Ses ve sipariş verisi bu sunucu üzerinden geçer. OpenAI anahtarını buraya yazma.")
        .setView(fields).setPositiveButton("Kaydet"){_,_->
            if(rt.settingsFlow.value.takeover||!KolAiConfig.saveRelay(url.text.toString().trim(),token.text.toString().trim()))
                tell(ctx,"Bağlantı bilgileri geçersiz. wss adresini ve ayrı erişim kodunu kontrol et.")
            token.text.clear()
        }.setNeutralButton("Doğrudan moda dön"){_,_->if(!rt.settingsFlow.value.takeover&&!KolAiConfig.clearRelay())tell(ctx,"Bağlantı kaldırılamadı.")}
        .setNegativeButton("Vazgeç",null).create().apply{setOnDismissListener{token.text.clear()};show()}
}

@Composable internal fun KolMotorScreen(rt:GatewayRuntime,modifier:Modifier,requestDialer:()->Unit,
    chooseDialer:()->Unit,setTakeover:(Boolean)->Unit){
    val ctx=LocalContext.current
    val h by rt.health.collectAsState()
    val cur by rt.settingsFlow.collectAsState()
    val archive by KolArchive.enabled.collectAsState()
    val syncing by KolHybrid.syncing.collectAsState()
    val syncMessage by KolHybrid.syncMessage.collectAsState()
    val scope=rememberCoroutineScope()
    var heartbeat by remember{mutableIntStateOf(0)}
    LaunchedEffect(Unit){while(true){delay(1000);heartbeat++}}
    // Read non-Flow status fields once per local UI tick; no network polling.
    val remote=remember(heartbeat){KolRemote.enabled()}
    val signed=remember(heartbeat,syncMessage){KolHybrid.usable()}
    val key=remember(heartbeat){KolAiConfig.configured}
    val relay=remember(heartbeat){KolAiConfig.relay!=null}
    val ready=cur.takeover&&h.cellularReady&&signed&&key&&archive
    Column(modifier.fillMaxSize().background(bg).verticalScroll(rememberScrollState()).padding(horizontal=16.dp,vertical=14.dp)){
        Text("KØL AI",fontSize=32.sp,fontWeight=FontWeight.Bold,color=ink)
        Text("Telefon motoru",color=secondary,fontSize=14.sp)
        Spacer(Modifier.height(18.dp))
        Group("Motor"){
            ToggleRow("Otomatik cevaplama",cur.takeover,enabled=!h.dialerChangeRunning,detail=if(ready)"Motor hazır" else if(cur.takeover)"Bağlantı kontrol ediliyor" else "Kapalı"){on->
                if(on&&(!signed||!key||!archive||h.sims.none{it.slot !in cur.inboundExcludedSlots}))tell(ctx,"Firebase, API anahtarı, arşiv ve en az bir SIM hazır olmalı.")
                else setTakeover(on)
            }
            Line()
            ToggleRow("Telefon sesini sustur",cur.muteEarpiece,detail="Sonraki aramada uygulanır"){rt.setMuteEarpiece(it)}
        }
        Spacer(Modifier.height(18.dp))
        Group("Bağlantılar"){
            val shizuku=h.shizuku.name=="CONNECTED"
            StatusRow("1. Shizuku",if(shizuku)"Bağlı" else "Kontrol et",shizuku){
                AlertDialog.Builder(ctx).setTitle("Shizuku").setMessage("Shizuku durumunu ve izinlerini kontrol et.")
                    .setPositiveButton("İzin iste"){_,_->runCatching{rt.shizuku.requestPermission()}}
                    .setNeutralButton("Shizuku aç"){_,_->val intent=ctx.packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api");if(intent!=null)ctx.startActivity(intent)else tell(ctx,"Shizuku uygulamasını aç.")}
                    .setNegativeButton("Vazgeç",null).show()
            }
            Line()
            StatusRow("2. Firebase",if(syncing)"Yenileniyor" else if(signed)"Bağlı" else "Ayar gerekli",if(syncing)null else signed){scope.launch{KolHybrid.refresh();tell(ctx,KolHybrid.syncMessage.value)}}
            Line()
            StatusRow("3. Telefon izni",if(h.holdsDialer)"Hazır" else "İzin gerekli",h.holdsDialer){
                AlertDialog.Builder(ctx).setTitle("Telefon uygulaması").setMessage("Android varsayılan telefon uygulaması izni.")
                    .setPositiveButton("İzin ver"){_,_->requestDialer()}.setNeutralButton("Ayarlar"){_,_->chooseDialer()}.setNegativeButton("Vazgeç",null).show()
            }
            Line()
            StatusRow("4. OpenAI",if(relay)"Web sunucusunda" else if(key)"Anahtar kayıtlı" else "Anahtar gerekli",if(relay||key)null else false){editKey(ctx,rt)}
            Line()
            StatusRow("5. Web AI motoru",if(relay)"Kayıtlı · "+KolAiConfig.status else "Doğrudan mod",null){editRelay(ctx,rt)}
        }
        Spacer(Modifier.height(18.dp))
        Group("SIM kartlar"){
            val slots=(h.sims.map{it.slot}+cur.inboundExcludedSlots).distinct().sorted()
            for((i,slot) in slots.withIndex()){
                if(i>0)Line()
                val sim=h.sims.firstOrNull{it.slot==slot}
                ToggleRow("SIM "+(slot+1),slot !in cur.inboundExcludedSlots,enabled=h.calls.owned==0&&sim!=null,
                    detail=sim?.carrier?: "SIM bulunamadı"){rt.setSimInbound(slot,it)}
            }
        }
        Spacer(Modifier.height(18.dp))
        Group("Web bağlantısı"){
            ToggleRow("Şifreli görüşme arşivi",archive,enabled=!cur.takeover,detail="Sipariş kaydı için gerekli"){on->
                if(on)AlertDialog.Builder(ctx).setTitle("Şifreli arşiv").setMessage("Arayan numarası ve görüşme metni şifreli kaydedilir. Müşteri bilgilendirilmelidir.")
                    .setPositiveButton("Aç"){_,_->KolArchive.setEnabled(true)}.setNegativeButton("Vazgeç",null).show()
                else {KolRemote.stop();KolDispatch.disarm();KolArchive.setEnabled(false)}
            }
            Line()
            ToggleRow("Web yönetimi",remote,enabled=archive,detail=if(remote)KolRemote.message else "Eşleştirilmiş panele 8 saat izin ver"){on->
                if(on)AlertDialog.Builder(ctx).setTitle("Web yönetimi").setMessage("Yalnızca kendi eşleştirdiğin panelin imzalı komutlarına 8 saat izin verilir.")
                    .setPositiveButton("Aç"){_,_->KolRemote.start(rt)}.setNegativeButton("Vazgeç",null).show()
                else KolRemote.stop()
            }
            Line()
            LinkRow("Eşleştirme kodunu kopyala"){
                AlertDialog.Builder(ctx).setTitle("Eşleştirme kodu").setMessage("Bu gizli kodu yalnız kendi yönetim paneline yapıştır.")
                    .setPositiveButton("Kopyala"){_,_->(ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("KØL AI",KolArchive.pairingCode()))}
                    .setNegativeButton("Vazgeç",null).show()
            }
            Line()
            LinkRow("Web panelini aç"){runCatching{ctx.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("https://pizzano.github.io/KOL-AI/v1/index.html")))}.onFailure{tell(ctx,"Tarayıcı açılamadı.")}}
        }
        Spacer(Modifier.height(18.dp))
        Text("KØL AI · Motor 1.1.0-web-engine-test",fontSize=12.sp,color=secondary,modifier=Modifier.fillMaxWidth(),textAlign=TextAlign.Center)
        Text("Test sürümü · Gerçek müşteri fiş/SMS gönderimi kapalı",fontSize=11.sp,color=secondary,modifier=Modifier.fillMaxWidth(),textAlign=TextAlign.Center)
        Spacer(Modifier.height(12.dp))
    }
}
