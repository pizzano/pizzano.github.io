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
    ('versionCode = 8', 'versionCode = 13'),
    ('versionName = "0.4.3"', 'versionName = "0.3.1-review"'),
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
    ('        Section("Health") {', '        Section("Yönetim paneli") { KolRemotePanel(rt) }\n        Section("Firebase / Yerel kayıt") { KolHybridPanel(cur.takeover) }\n        Section("Health") {'),
    ('Text("Voice SIP Agent", style = MaterialTheme.typography.headlineSmall)', 'Text("KØL AI · Telefon sipariş asistanı", style = MaterialTheme.typography.headlineSmall)'),
    ('val cur by rt.settingsFlow.collectAsState()\n        Section("Takeover") {', '''val cur by rt.settingsFlow.collectAsState()
        val hybrid by KolHybrid.state.collectAsState()
        val firebaseReady by KolHybrid.ready.collectAsState()
        val archiveReady by KolArchive.enabled.collectAsState()
        var keyDraft by remember { mutableStateOf("") }
        var keyReady by remember { mutableStateOf(KolAiConfig.key.isNotBlank()) }
        Section("OpenAI bağlantısı") {
            Text("Görüşme sesi OpenAI tarafından işlenir. Siparişler personel kontrolü gerektirir; SMS ve yazdırma henüz bağlı değil.")
            Text("Model: " + hybrid.model.ifBlank { "Firebase senkronizasyonu gerekli" })
            Text(if (keyReady) "API anahtarı girildi (yalnızca bellekte)." else "API anahtarını gir.")
            OutlinedTextField(value = keyDraft, onValueChange = { keyDraft = it },
                label = { Text("API anahtarı") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(), enabled = !cur.takeover,
                modifier = Modifier.fillMaxWidth())
            Button(onClick = { KolAiConfig.key = keyDraft.trim(); keyDraft = ""; keyReady = KolAiConfig.key.isNotBlank() },
                enabled = !cur.takeover && keyDraft.trim().startsWith("sk-")) { Text("Anahtarı kullan") }
            if (keyReady) OutlinedButton(onClick = { KolAiConfig.key = ""; keyReady = false }, enabled = !cur.takeover) { Text("Anahtarı kaldır") }
            Text("SIM kartını seç ve şifreli görüşme arşivini aç. Her görüşme en fazla 3 dakika. Siparişler personel kontrolü gerektirir.")
        }
        Section("Takeover") {'''),
    ('Toggle("Take over calls", cur.takeover, setTakeover) {', 'Toggle("Take over calls", cur.takeover, setTakeover, enabled = cur.takeover || (keyReady && firebaseReady && archiveReady)) {'),
    ('cur.takeover -> if (h.cellularReady && !h.loopbackTest) "Ready to bridge calls to the PBX" else h.readinessDetail', 'cur.takeover -> if (h.cellularReady) "KØL AI ready for test calls" else h.readinessDetail'),
    ('''            Check("SIP registration", h.sip.ready,
                if (h.takeover) h.sip.detail else "Stopped while takeover is off")''', '''            Text("Realtime connects only when a test call arrives.")'''),
    ('''                OutlinedButton(onClick = { rt.restartSip() },
                    enabled = actionsEnabled && cur.sipConfigured) { Text("Reconnect SIP") }''', ''),
    ('''            Toggle("Echo incoming calls (test)", h.loopbackTest, { rt.setLoopbackTest(it) }) {
                "While the gateway is on, answers incoming cellular calls and echoes the caller's audio instead of connecting the PBX. Changes apply after the current call ends."
            }
            if (h.loopbackTest) {
                Text("Echo test enabled", style = MaterialTheme.typography.titleSmall)
                Button(onClick = { rt.setLoopbackTest(false) }) { Text("Disable echo test") }
            }''', '            Text("KI-test: aktiv samtale vises her.")'),
    ('        SettingsSection(rt, editor)\n        ConfigFileSection(rt)\n', ''),
    ('            DefaultSimChoice(cur.defaultSimSlot, h) { rt.setDefaultSimSlot(it) }\n', ''),
])
(app / "KolAiEndpoint.kt").write_text((here / "KolAiEndpoint.kt").read_text())
(app / "KolHybrid.kt").write_text((here / "KolHybrid.kt").read_text())
(app / "KolArchive.kt").write_text((here / "KolArchive.kt").read_text())
(app / "KolRemote.kt").write_text((here / "KolRemote.kt").read_text())
assets = root / "app/src/main/assets/kol"
assets.mkdir(parents=True, exist_ok=True)
for name in ("index.html", "style.css", "app.js"):
    shutil.copyfile(here.parent / "KOL-AI" / name, assets / name)
print("KØL AI overlay applied; original project is retained under GPL.")

# Translate native controls after applying the upstream overlay.
edit(app / "MainActivity.kt", [
    ("Section(\"Takeover\")", "Section(\"Otomatik cevaplama\")"),
    ("Toggle(\"Take over calls\",", "Toggle(\"Aramaları yapay zekâ cevaplasın\","),
    ("Toggle(\"Mute call audio on this phone\",", "Toggle(\"Telefon hoparlör sesini kapat\","),
    ("Section(\"Health\")", "Section(\"Bağlantı durumu\")"),
    ("Section(\"Call\")", "Section(\"Aktif görüşme\")"),
    ("Text(\"Grant Shizuku\")", "Text(\"Shizuku izni ver\")"),
    ("Text(\"Re-run setup\")", "Text(\"Bağlantıyı yenile\")"),
    ("Text(\"Restore previous dialer\")", "Text(\"Önceki telefon uygulamasına dön\")"),
    ("Text(\"Enable takeover\")", "Text(\"Otomatik cevaplamayı aç\")"),
    ("Text(\"Cancel dialer change\")", "Text(\"Telefon uygulaması değişikliğini iptal et\")"),
    ("Check(\"Call audio access\",", "Check(\"Arama sesi erişimi\","),
    ("Text(\"KI-test: aktiv samtale vises her.\")", "Text(\"Aktif görüşme burada gösterilir.\")"),
])

# This label occurs in two native screens.
p = app / "MainActivity.kt"
p.write_text(p.read_text().replace('Text("Choose dialer in Settings")', 'Text("Varsayılan telefon uygulamasını seç")'))
