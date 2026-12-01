#!/usr/bin/env python3
"""Apply the KØL AI test overlay to the pinned GPL Voice SIP Agent source."""
from pathlib import Path
import sys
import shutil
root = Path(sys.argv[1]).resolve()
here = Path(__file__).resolve().parent
app = root / "app/src/main/kotlin/io/github/sparkcyf/voicesipagent/app"
def edit(path, changes):
    data = path.read_text()
    for old, new in changes:
        if data.count(old) != 1:
            raise SystemExit(f"Unexpected source in {path}: {old[:100]!r} ({data.count(old)})")
        data = data.replace(old, new, 1)
    path.write_text(data)
# Match stable AndroidX releases that predate the API 37 compile requirement.
edit(root / "gradle/libs.versions.toml", [
    ('coreKtx = "1.19.1"', 'coreKtx = "1.17.0"'),
    ('activityCompose = "1.13.0"', 'activityCompose = "1.11.0"'),
    ('composeBom = "2026.09.00"', 'composeBom = "2025.10.01"'),
])
for module in ("app", "telephony", "privileged", "sip-pjsua2"):
    edit(root / module / "build.gradle.kts", [("version = release(37)", "version = release(36)")])
edit(root / "app/build.gradle.kts", [
    ('applicationId = "io.github.sparkcyf.voicesipagent"', 'applicationId = "no.kolgrill.ai.hybrid"'),
    ('versionCode = 8', 'versionCode = 14'),
    ('versionName = "0.4.3"', 'versionName = "0.3.2-review"'),
    ('dependencies {', 'dependencies {\n    implementation("com.squareup.okhttp3:okhttp:4.12.0")'),
])
edit(root / "app/src/main/res/values/strings.xml", [
    ('>Voice SIP Agent<', '>KØL AI Hybrid<'),
])
edit(app / "GatewayRuntime.kt", [
    ('MutableStateFlow(settingsStore.load())', 'MutableStateFlow(settingsStore.load().copy(takeover = false, audioMethod = 2, muteEarpiece = false, callAccess = CallAccess.DIALER, inboundExcludedSlots = setOf(0, 1)))'),
    ('private var echo: EchoEndpoint? = null', 'private var echo: AutoCloseable? = null'),
    ('val sideB: CallEndpoint? = if (loopback) EchoEndpoint(format = audioFormat()).also { echo = it } else sip',
     'val sideB: CallEndpoint? = if (loopback && KolAiConfig.key.isNotBlank()) KolAiEndpoint(audioFormat(), KolAiConfig.key).also { echo = it } else null'),
    ('val inboundTarget = s.inboundTarget.ifBlank { s.username }', 'val inboundTarget = "kol-ai"'),
    ('fun setTakeover(on: Boolean) = worker.execute {\n        refreshRoleState()',
     'fun setTakeover(on: Boolean) = worker.execute {\n        if (on && (KolAiConfig.key.isBlank() || !KolHybrid.ready.value || !KolArchive.enabled.value)) { AppLog.i("KOL AI: API anahtarı, Firebase ve şifreli arşiv gerekli"); return@execute }\n        if (on) _health.update { it.copy(loopbackTest = true) }\n        refreshRoleState()'),
    ('AppLog.i("bridge idle: SIP not configured")', 'AppLog.i("KOL AI: test disabled or API key missing")'),
    ('!h.loopbackTest && !h.sip.ready -> "SIP unavailable: ' + chr(36) + '{h.sip.detail}"', 'KolAiConfig.key.isBlank() -> "KOL AI: API key missing"'),
    ('val ready = c.problem == null && (h.loopbackTest || h.sip.ready)', 'val ready = c.problem == null && h.loopbackTest && KolAiConfig.key.isNotBlank()'),
])
edit(app / "MainActivity.kt", [
    ('        val runtime = GatewayRuntime.get(this)', '        KolHybrid.init(this)\n        KolArchive.init(this)\n        val runtime = GatewayRuntime.get(this)'),
    ('MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme())', 'MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFFF3D477), onPrimary = Color(0xFF082B22), background = Color(0xFF08231D), onBackground = Color(0xFFE8F2EC), surface = Color(0xFF102E27), onSurface = Color(0xFFE8F2EC), surfaceVariant = Color(0xFF183B31), onSurfaceVariant = Color(0xFFA9C6B9), surfaceContainerHigh = Color(0xFF14362D), outline = Color(0xFF517165)))'),
])
# Replace only the main screen. The native call engine, permissions, and upstream helpers remain.
p = app / "MainActivity.kt"
data = p.read_text()
start = data.index('@Composable\nprivate fun Screen(')
end = data.index('@Composable\nprivate fun SettingsSection(', start)
data = data[:start] + r'''@Composable
private fun Screen(rt: GatewayRuntime, editor: SipSettingsDraft, modifier: Modifier, requestDialer: () -> Unit, switchDialer: () -> Unit,
    chooseDialer: () -> Unit, cancelDialer: () -> Unit, setTakeover: (Boolean) -> Unit, roleMessage: String) {
    val cur by rt.settingsFlow.collectAsState()
    val h by rt.health.collectAsState()
    val callAudio by rt.callAudioStatus.collectAsState()
    val config by KolHybrid.state.collectAsState()
    val ready by KolHybrid.ready.collectAsState()
    val syncing by KolHybrid.syncing.collectAsState()
    val syncMessage by KolHybrid.syncMessage.collectAsState()
    val archive by KolArchive.enabled.collectAsState()
    val scope = rememberCoroutineScope()
    var keyReady by remember { mutableStateOf(KolAiConfig.key.isNotBlank()) }
    var keyDialog by remember { mutableStateOf(false) }
    var keyDraft by remember { mutableStateOf("") }
    var advanced by rememberSaveable { mutableStateOf(false) }
    val log by AppLog.tail.collectAsState()
    val selected = (listOf(0, 1) + h.sims.map { it.slot }).distinct().any { it !in cur.inboundExcludedSlots }
    val canStart = ready && keyReady && archive && selected && !syncing && !h.dialerChangeRunning && !h.takeoverOnPending
    val active = cur.takeover && h.cellularReady
    LaunchedEffect(Unit) { if (!cur.takeover) KolHybrid.refresh() }
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("KØL AI", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.headlineLarge)
                Text("Telefon sipariş asistanı", style = MaterialTheme.typography.bodySmall)
            }
            Text("MOTOR", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(when {
                    h.takeoverOffPending -> "Kapatılıyor"
                    h.takeoverOnPending || h.dialerChangeRunning -> "Bağlanıyor"
                    active -> "Aramalara hazır"
                    cur.takeover -> "Bağlantı kontrolü gerekli"
                    else -> "Otomatik cevap kapalı"
                }, color = if(active) Color(0xFF91E3AF) else MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.titleLarge)
                Text(if (active) "Gelen aramaları yapay zekâ cevaplar."
                     else if(cur.takeover) "Telefon izinlerini ve bağlantıyı kontrol et."
                     else "Aramalar normal telefon uygulamasında kalır.",
                     style = MaterialTheme.typography.bodySmall)
                Button(onClick = { setTakeover(!cur.takeover) },
                    enabled = cur.takeover || canStart, modifier = Modifier.fillMaxWidth()) {
                    Text(if(cur.takeover) "Otomatik cevabı kapat" else "Otomatik cevabı başlat")
                }
                if(!cur.takeover && !canStart) Text(
                    listOfNotNull(
                        "API anahtarı".takeIf { !keyReady },
                        "Firebase".takeIf { !ready },
                        "Şifreli arşiv".takeIf { !archive },
                        "SIM seçimi".takeIf { !selected }
                    ).let { if(it.isEmpty()) "Bağlantı hazırlanıyor." else "Gerekli: " + it.joinToString(" · ") },
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                if(roleMessage.isNotBlank()) Text(roleMessage, style = MaterialTheme.typography.bodySmall)
            }
        }
        Section("Telefon") {
            Toggle("Hoparlörü sustur", cur.muteEarpiece, { rt.setMuteEarpiece(it) }) { "Sonraki aramaya uygulanır." }
            if (callAudio.restorationPending) {
                Text("Sesin geri yüklenmesi doğrulanamadı.", color = MaterialTheme.colorScheme.error)
                if(callAudio.ownsOutputChange && h.shizuku == ShizukuConnector.State.CONNECTED)
                    OutlinedButton(onClick = { rt.retryAudioRestoration() },
                        enabled = !callAudio.active && h.calls.count == 0 && h.session == null) { Text("Sesi geri yükle") }
            }
            for(slot in (listOf(0, 1) + h.sims.map { it.slot }).distinct().sorted()) {
                val carrier = h.sims.firstOrNull { it.slot == slot }?.carrier
                Toggle("SIM " + slot, slot !in cur.inboundExcludedSlots, { rt.setSimInbound(slot, it) }) {
                    (carrier ?: "Operatör henüz doğrulanmadı") + if(slot in cur.inboundExcludedSlots) " · Normal arama" else " · AI cevaplar"
                }
            }
        }
        Section("Bağlantı") {
            Check("Firebase ve menü", ready, if(ready) config.version else if(syncing) "Yükleniyor…" else syncMessage)
            Check("OpenAI anahtarı", keyReady, if(keyReady) config.model.ifBlank { "Model bekleniyor" } else "Anahtar girilmedi")
            Check("Shizuku", h.shizuku == ShizukuConnector.State.CONNECTED)
            Check("Telefon uygulaması izni", h.holdsDialer)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { scope.launch { KolHybrid.refresh() } }, enabled = !cur.takeover && !syncing,
                    modifier = Modifier.weight(1f)) { Text(if(syncing) "Yükleniyor…" else "Yenile") }
                OutlinedButton(onClick = { keyDraft = ""; keyDialog = true }, enabled = !cur.takeover,
                    modifier = Modifier.weight(1f)) { Text("API anahtarı") }
            }
            if(h.shizuku == ShizukuConnector.State.PERMISSION_REQUIRED || h.shizuku == ShizukuConnector.State.PERMISSION_DENIED)
                OutlinedButton(onClick = { rt.shizuku.requestPermission() }, modifier = Modifier.fillMaxWidth()) { Text("Shizuku izni ver") }
            if(!h.holdsDialer && h.dialerRoleAvailable)
                OutlinedButton(onClick = requestDialer, enabled = !h.dialerChangeRunning, modifier = Modifier.fillMaxWidth()) { Text("Varsayılan telefon uygulaması yap") }
            if(h.dialerChangePending)
                OutlinedButton(onClick = cancelDialer) { Text("İzin değişikliğini iptal et") }
            if(h.holdsDialer && !cur.takeover)
                OutlinedButton(onClick = chooseDialer, modifier = Modifier.fillMaxWidth()) { Text("Telefon uygulamasını seç") }
            if(cur.takeover)
                OutlinedButton(onClick = { rt.runSetup() }, enabled = h.shizuku == ShizukuConnector.State.CONNECTED && !h.dialerChangeRunning,
                    modifier = Modifier.fillMaxWidth()) { Text("Telefon bağlantısını yenile") }
        }
        Section("Yönetim") { KolRemotePanel(rt) }
        if(h.calls.owned > 0 || h.session != null) Section("Aktif görüşme") {
            Text(h.calls.summary)
            Text(if(callAudio.active) "Görüşme sesi aktif" else "Ses bağlantısı hazırlanıyor")
        }
        OutlinedButton(onClick = { advanced = !advanced }, modifier = Modifier.fillMaxWidth()) {
            Text(if(advanced) "Teknik bilgileri gizle" else "Teknik bilgiler")
        }
        if(advanced) Section("Teknik bilgiler") {
            Check("Arama sesi", h.audioReady)
            Text("Android " + Build.VERSION.RELEASE + " · API " + Build.VERSION.SDK_INT)
            Toggle("Varsayılan telefon uygulaması olarak kal", cur.keepDefaultDialer, { rt.setKeepDefaultDialer(it) },
                enabled = !h.dialerChangeRunning) { "Otomatik cevap kapalıyken de rolü korur." }
            if(h.holdsDialer && cur.takeover && h.shizuku == ShizukuConnector.State.CONNECTED)
                OutlinedButton(onClick = switchDialer, enabled = !h.dialerChangeRunning) { Text("Önceki telefon uygulamasına dön") }
            Text(h.readinessDetail, style = MaterialTheme.typography.bodySmall)
            Text(log.takeLast(20).reversed().joinToString("\n"), fontFamily = FontFamily.Monospace, fontSize = 11.sp)
        }
        Text("KØL AI · 0.3.2", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
    }
    if(keyDialog) AlertDialog(onDismissRequest = { keyDraft = ""; keyDialog = false },
        title = { Text("OpenAI API anahtarı") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Anahtar yalnızca uygulama belleğinde kalır.")
                OutlinedTextField(value = keyDraft, onValueChange = { keyDraft = it }, label = { Text("API anahtarı") },
                    singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                if(keyReady) TextButton(onClick = { KolAiConfig.key = ""; keyReady = false; keyDraft = ""; keyDialog = false }) { Text("Mevcut anahtarı kaldır") }
            }
        },
        confirmButton = { TextButton(onClick = {
            KolAiConfig.key = keyDraft.trim(); keyReady = KolAiConfig.key.isNotBlank(); keyDraft = ""; keyDialog = false
        }, enabled = !cur.takeover && keyDraft.trim().startsWith("sk-")) { Text("Kaydet") } },
        dismissButton = { TextButton(onClick = { keyDraft = ""; keyDialog = false }) { Text("Vazgeç") } })
}

''' + '\n' + data[end:]
p.write_text(data)
(app / "KolAiEndpoint.kt").write_text((here / "KolAiEndpoint.kt").read_text())
(app / "KolHybrid.kt").write_text((here / "KolHybrid.kt").read_text())
(app / "KolArchive.kt").write_text((here / "KolArchive.kt").read_text())
(app / "KolRemote.kt").write_text((here / "KolRemote.kt").read_text())
assets = root / "app/src/main/assets/kol"
assets.mkdir(parents=True, exist_ok=True)
for name in ("index.html", "style.css", "app.js"):
    shutil.copyfile(here.parent / "KOL-AI" / name, assets / name)
print("KØL AI overlay applied; original project is retained under GPL.")
