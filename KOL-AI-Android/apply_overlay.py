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
    ('applicationId = "io.github.sparkcyf.voicesipagent"', 'applicationId = "no.kolgrill.ai.v1dev"'),
    ('versionCode = 8', 'versionCode = 15'),
    ('versionName = "0.4.3"', 'versionName = "1.0.0-dev1"'),
    ('dependencies {', 'dependencies {\n    implementation("com.squareup.okhttp3:okhttp:4.12.0")'),
])
edit(root / "app/src/main/AndroidManifest.xml", [
    ('    <application\n', '    <queries>\n        <intent><action android:name="android.intent.action.TTS_SERVICE" /></intent>\n    </queries>\n\n    <application\n'),
])
edit(root / "app/src/main/res/values/strings.xml", [
    ('>Voice SIP Agent<', '>KØL AI V1 DEV<'),
])
edit(app / "GatewayRuntime.kt", [
    ('MutableStateFlow(settingsStore.load())', 'MutableStateFlow(settingsStore.load().copy(takeover = false, audioMethod = 2, muteEarpiece = false, callAccess = CallAccess.DIALER, inboundExcludedSlots = setOf(0, 1)))'),
    ('private var echo: EchoEndpoint? = null', 'private var echo: AutoCloseable? = null'),
    ('val sideB: CallEndpoint? = if (loopback) EchoEndpoint(format = audioFormat()).also { echo = it } else sip',
     'val sideB: CallEndpoint? = if (loopback && KolAiConfig.key.isNotBlank()) KolAiEndpoint(audioFormat(), KolAiConfig.key).also { echo = it } else null'),
    ('val inboundTarget = s.inboundTarget.ifBlank { s.username }', 'val inboundTarget = "kol-ai"'),
    ('fun setTakeover(on: Boolean) = worker.execute {\n        refreshRoleState()',
     'fun setTakeover(on: Boolean) = worker.execute {\n        if (on && (KolAiConfig.key.isBlank() || !KolHybrid.usable() || !KolArchive.enabled.value)) { AppLog.i("KOL AI: API anahtarı, Firebase ve şifreli arşiv gerekli"); return@execute }\n        if (on) _health.update { it.copy(loopbackTest = true) }\n        refreshRoleState()'),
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
    KolWebScreen(rt, modifier, requestDialer, chooseDialer, setTakeover)
}
''' + '\n' + data[end:]
p.write_text(data)
(app / "KolAiEndpoint.kt").write_text((here / "KolAiEndpoint.kt").read_text())
(app / "KolAiConfig.kt").write_text((here / "KolAiConfig.kt").read_text())
(app / "KolHybrid.kt").write_text((here / "KolHybrid.kt").read_text())
(app / "KolArchive.kt").write_text((here / "KolArchive.kt").read_text())
(app / "KolRemote.kt").write_text((here / "KolRemote.kt").read_text())
(app / "KolWebScreen.kt").write_text((here / "KolWebScreen.kt").read_text())
(app / "KolWebCache.kt").write_text((here / "KolWebCache.kt").read_text())
(app / "KolSync.kt").write_text((here / "KolSync.kt").read_text())
(app / "KolOrders.kt").write_text((here / "KolOrders.kt").read_text())
(app / "KolDispatch.kt").write_text((here / "KolDispatch.kt").read_text())
(app / "KolOrderAlarm.kt").write_text((here / "KolOrderAlarm.kt").read_text())
edit(app / "GatewayApp.kt", [
    ("        GatewayRuntime.get(this).start()", "        KolAiConfig.init(this)\n        KolArchive.init(this)\n        KolHybrid.init(this)\n        KolDispatch.init(this)\n        KolOrders.init(this)\n        KolSync.start()\n        GatewayRuntime.get(this).start()\n        KolOrderAlarm.init(this)"),
])
v1_assets = root / "app/src/main/assets/kol-v1"
v1_assets.mkdir(parents=True, exist_ok=True)
shutil.copyfile(here.parent / "KOL-AI" / "v1" / "index.html", v1_assets / "index.html")
assets = root / "app/src/main/assets/kol"
assets.mkdir(parents=True, exist_ok=True)
for name in ("index.html", "style.css", "app.js"):
    shutil.copyfile(here.parent / "KOL-AI" / name, assets / name)
print("KØL AI overlay applied; original project is retained under GPL.")
