#!/usr/bin/env python3
"""Prepare a NEW, isolated build directory from the pinned Anrop/Voice SIP Agent source."""
from pathlib import Path
import sys, shutil, subprocess
HERE=Path(__file__).resolve().parent
PIN='ac3f6a8700197f4f0eac3b6baaddda31fe997591'
root=Path(sys.argv[1]).resolve() if len(sys.argv)>1 else HERE/'build-source'
if root.exists():
    sys.exit(f'Existing directory will not be changed: {root}. Use a new empty path.')
try:
    subprocess.run(['git','init',str(root)],check=True)
    subprocess.run(['git','-C',str(root),'fetch','--depth=1','https://github.com/sparkcyf/android-voice-sip-agent.git',PIN],check=True)
    subprocess.run(['git','-C',str(root),'checkout','--detach','FETCH_HEAD'],check=True)
    assert subprocess.check_output(['git','-C',str(root),'rev-parse','HEAD'],text=True).strip()==PIN
except Exception as e:
    sys.exit(f'Upstream source download failed: {e}')
app=root/'app/src/main/kotlin/io/github/sparkcyf/voicesipagent/app'
def edit(path,changes):
    data=path.read_text(encoding='utf-8')
    for old,new in changes:
        if data.count(old)!=1:raise RuntimeError(f'Unexpected source {path.name}: {old[:80]}')
        data=data.replace(old,new,1)
    path.write_text(data,encoding='utf-8')
edit(root/'gradle/libs.versions.toml',[
    ('coreKtx = "1.19.1"','coreKtx = "1.17.0"'),('activityCompose = "1.13.0"','activityCompose = "1.11.0"'),('composeBom = "2026.09.00"','composeBom = "2025.10.01"')])
for module in ('app','telephony','privileged','sip-pjsua2'):
    edit(root/module/'build.gradle.kts',[('version = release(37)','version = release(36)')])
edit(root/'app/build.gradle.kts',[
    ('android {','android {\n    externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt"); version = "3.22.1" } }'),
    ('dependencies {','dependencies {\n    implementation("androidx.webkit:webkit:1.12.1")'),
    ('applicationId = "io.github.sparkcyf.voicesipagent"','applicationId = "no.kolgrill.ai.enginev4"'),('versionCode = 8','versionCode = 44'),('versionName = "0.4.3"','versionName = "4.0.0-native-experimental"')])
edit(root/'app/src/main/res/values/strings.xml',[('>Voice SIP Agent<','>KØL AI v4<')])
edit(root/'app/src/main/AndroidManifest.xml',[
    ('        android:name=".GatewayApp"','        android:name=".GatewayApp"\n        android:networkSecurityConfig="@xml/kol_network_security"'),
    ('    <uses-permission android:name="android.permission.INTERNET" />','    <uses-permission android:name="android.permission.INTERNET" />\n    <uses-permission android:name="android.permission.RECORD_AUDIO" />\n    <uses-permission android:name="android.permission.MODIFY_AUDIO_SETTINGS" />'),
    ('        <activity\n            android:name=".MainActivity"','        <activity android:name=".KolOrderReviewActivity" android:exported="false" />\n        <activity android:name=".KolBrowserActivity" android:exported="false" />\n        <activity android:name=".KolCallBrowserActivity" android:exported="false" android:launchMode="singleTop" android:configChanges="orientation|screenSize|keyboardHidden" />\n\n        <activity\n            android:name=".MainActivity"')])
network=root/'app/src/main/res/xml'
network.mkdir(parents=True,exist_ok=True)
(network/'kol_network_security.xml').write_text('''<?xml version="1.0" encoding="utf-8"?>
<network-security-config>
    <base-config cleartextTrafficPermitted="false"/>
    <domain-config cleartextTrafficPermitted="true">
        <domain includeSubdomains="false">192.168.1.25</domain>
    </domain-config>
</network-security-config>
''',encoding='utf-8')
edit(app/'GatewayRuntime.kt',[
    ('MutableStateFlow(settingsStore.load())','MutableStateFlow(settingsStore.load().copy(takeover = false, audioMethod = 2, muteEarpiece = false, callAccess = CallAccess.DIALER))'),
    ('private var echo: EchoEndpoint? = null','private var echo: AutoCloseable? = null'),
    ('val sideB: CallEndpoint? = if (loopback) EchoEndpoint(format = audioFormat()).also { echo = it } else sip','val sideB: CallEndpoint? = if (loopback && KolBrowserBus.ready()) KolBrowserEndpoint(audioFormat(),app).also { echo = it } else null'),
    ('val inboundTarget = s.inboundTarget.ifBlank { s.username }','val inboundTarget = "kol-browser-local-test"'),
    ('fun setTakeover(on: Boolean) = worker.execute {\n        refreshRoleState()','fun setTakeover(on: Boolean) = worker.execute {\n        if (on && (!KolBrowserBus.ready() || _health.value.sims.count { it.slot !in settings.inboundExcludedSlots } != 1)) { AppLog.i("Local test pairing and exactly one test SIM required"); return@execute }\n        if (on) _health.update { it.copy(loopbackTest = true) }\n        refreshRoleState()'),
    ('!h.loopbackTest && !h.sip.ready -> "SIP unavailable: ${h.sip.detail}"','!KolBrowserBus.ready() -> "Local test not armed"'),
    ('val ready = c.problem == null && (h.loopbackTest || h.sip.ready)','val ready = c.problem == null && h.loopbackTest && KolBrowserBus.ready()'),
    ('private fun startSip() {','private fun startSip() {\n        if (KolBrowserBus.localOnly) return // no SIP registration in diagnostic build')])
p=app/'MainActivity.kt'; data=p.read_text(encoding='utf-8'); start=data.index('@Composable\nprivate fun Screen('); end=data.index('@Composable\nprivate fun SettingsSection(',start)
data=data[:start]+'''@Composable
private fun Screen(rt: GatewayRuntime, editor: SipSettingsDraft, modifier: Modifier, requestDialer: () -> Unit, switchDialer: () -> Unit,
    chooseDialer: () -> Unit, cancelDialer: () -> Unit, setTakeover: (Boolean) -> Unit, roleMessage: String) {
    KolBrowserScreen(rt, modifier, requestDialer, chooseDialer, setTakeover)
}
\n'''+data[end:];p.write_text(data,encoding='utf-8')
for p in (HERE/'overlay').glob('*.kt'):shutil.copy2(p,app/p.name)
assets=root/'app/src/main/assets';assets.mkdir(exist_ok=True);shutil.copy2(HERE/'overlay/pcm-test.html',assets/'kol-pcm-test.html');shutil.copy2(HERE/'overlay/digital-mic.js',assets/'kol-digital-mic.js');shutil.copy2(HERE/'overlay/kol-extension.js',assets/'kol-extension.js');shutil.copy2(HERE/'overlay/summary.js',assets/'kol-summary.js');shutil.copy2(HERE/'v2/web-inspector.js',assets/'kol-web-inspector.js');shutil.copy2(HERE/'v4/engine-settings.js',assets/'kol-v2-default-settings.js');shutil.copy2(HERE/'v4/manifest.json',assets/'kol-web-bundle.json')
native=root/'app/src/main/cpp';native.mkdir(parents=True,exist_ok=True)
for f in (HERE/'native').glob('*'):
    if f.is_file():shutil.copy2(f,native/f.name)
subprocess.run(['git','init',str(native/'whisper')],check=True)
subprocess.run(['git','-C',str(native/'whisper'),'fetch','--depth=1','https://github.com/ggml-org/whisper.cpp.git','a8d002cfd879315632a579e73f0148d06959de36'],check=True)
subprocess.run(['git','-C',str(native/'whisper'),'checkout','--detach','FETCH_HEAD'],check=True)
assert subprocess.check_output(['git','-C',str(native/'whisper'),'rev-parse','HEAD'],text=True).strip()=='a8d002cfd879315632a579e73f0148d06959de36'
print(f'Prepared: {root}\nNo existing KOL AI installation or GitHub branch was modified.')
