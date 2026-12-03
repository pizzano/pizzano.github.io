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
edit(root/'gradle/wrapper/gradle-wrapper.properties',[
    ('gradle-9.6.0-bin.zip','gradle-9.1.0-bin.zip'),
    ('bbaeb2fef8710818cf0e261201dab964c572f92b942812df0c3620d62a529a01','a17ddd85a26b6a7f5ddb71ff8b05fc5104c0202c6e64782429790c933686c806')])
edit(root/'gradle/libs.versions.toml',[
    ('agp = "9.4.1"','agp = "9.0.0"'),('kotlin = "2.4.21"','kotlin = "2.3.21"'),('coroutines = "1.11.0"','coroutines = "1.10.2"'),('mockito = "5.24.0"','mockito = "5.20.0"'),
    ('coreKtx = "1.19.1"','coreKtx = "1.17.0"'),('activityCompose = "1.13.0"','activityCompose = "1.11.0"'),('composeBom = "2026.09.00"','composeBom = "2025.10.01"')])
for module in ('app','telephony','privileged'):
    edit(root/module/'build.gradle.kts',[('version = release(37)','version = release(36)')])
edit(root/'app/build.gradle.kts',[
    ('optimization {\n                enable = true\n            }','isMinifyEnabled = true'),
    ('android {','android {\n    defaultConfig { ndk { abiFilters.clear(); abiFilters.add("arm64-v8a") } }\n    externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt"); version = "3.22.1" } }'),
    ('dependencies {','dependencies {\n    implementation("androidx.webkit:webkit:1.12.1")'),
    ('applicationId = "io.github.sparkcyf.voicesipagent"','applicationId = "no.kolgrill.ai.enginev42"'),('versionCode = 8','versionCode = 59'),('versionName = "0.4.3"','versionName = "4.3.0-ultra-lite"')])
edit(root/'app/src/main/res/values/strings.xml',[('>Voice SIP Agent<','>KØL AI ULTRA LITE<')])
edit(root/'app/src/main/AndroidManifest.xml',[
    ('        android:name=".GatewayApp"','        android:name=".GatewayApp"\n        android:networkSecurityConfig="@xml/kol_network_security"'),
    ('    <uses-permission android:name="android.permission.INTERNET" />','    <uses-permission android:name="android.permission.INTERNET" />\n    <uses-permission android:name="android.permission.RECORD_AUDIO" />\n    <uses-permission android:name="android.permission.MODIFY_AUDIO_SETTINGS" />'),
    ('        <activity\n            android:name=".MainActivity"','        <activity android:name=".KolCallBrowserActivity" android:exported="false" android:launchMode="singleTop" android:configChanges="orientation|screenSize|keyboardHidden" />\n\n        <activity\n            android:name=".MainActivity"')])
network=root/'app/src/main/res/xml'
network.mkdir(parents=True,exist_ok=True)
(network/'kol_network_security.xml').write_text('''<?xml version="1.0" encoding="utf-8"?>
<network-security-config>
    <base-config cleartextTrafficPermitted="false"/>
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
# The local-only call gateway does not link either SIP implementation.
edit(root/'settings.gradle.kts', [('include(":sip")',''),('include(":sip-pjsua2")','')])
edit(root/'app/build.gradle.kts', [('    implementation(project(":sip"))',''),('    implementation(project(":sip-pjsua2"))','')])
p=app/'GatewayRuntime.kt'; data=p.read_text(encoding='utf-8')
import re
data=re.sub(r'(?m)^import io\.github\.sparkcyf\.voicesipagent\.(?:sip|pjsua2)\..*\n','',data)
data=data.replace('private fun audioFormat() = if (settings.sipStack == SipStack.PJSUA2)\n        PcmFormat.WIDEBAND else PcmFormat.NARROWBAND','private fun audioFormat() = PcmFormat.WIDEBAND')
data=data.replace('    private var pjsuaTls: TlsPolicy? = null\n','')
a=data.index('    private val sipLog = object : SipLog'); z=data.index('    fun start() = worker.execute',a);data=data[:a]+data[z:]
a=data.index('    private fun startSip()');z=data.index('    // ------------------------------------------------------------ bridge',a)
data=data[:a]+'''    private fun startSip() {
        _health.update { it.copy(sip = EndpointStatus(false, "local-only")) }
    }
    private fun stopSip(releaseLibrary: Boolean = false) { sip = null }
    private fun watchNetwork() {} // ChatGPT WebView manages its own network connection.

'''+data[z:]
data=re.sub(r'(?m)^.*PjsipEndpoint\.setVerboseLogging\(.*\)\n','',data)
data=data.replace('TlsCertificates.certificates(pem).size','0').replace('TlsCertificates.label(settings.tlsCa)','"disabled"')
data=data.replace('        updateSipHold(c.problem)\n','')
p.write_text(data,encoding='utf-8')
p=app/'SettingsStore.kt';data=p.read_text(encoding='utf-8')
data=re.sub(r'(?m)^import .*\.pjsua2\..*\n','',data).replace('TlsCertificates.label(tlsCa)','"disabled"')
p.write_text(data,encoding='utf-8')
# Old SIP settings form is not used by the single-screen local application.
p=app/'SipSettingsDraft.kt';data=p.read_text(encoding='utf-8')
a=data.index('/** Gateway preferences do not count as edits');data='package io.github.sparkcyf.voicesipagent.app\n\n'+data[a:]
p.write_text(data,encoding='utf-8')
p=app/'MainActivity.kt'
p.write_text('''package io.github.sparkcyf.voicesipagent.app
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.ui.Modifier
class MainActivity : DialerRoleActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val runtime = GatewayRuntime.get(this)
        GatewayService.start(this)
        setContent {
            Scaffold { pad -> KolBrowserScreen(runtime, Modifier.padding(pad), ::requestDialer,
                ::chooseDialerInSettings, ::setTakeoverFromUi) }
        }
    }
}
''',encoding='utf-8')
# No SIP provisioning or ADB control channel in the local-only APK.
for name in ('AdbControlReceiver.kt','ConfigFile.kt'):
    (app/name).unlink()
manifest=root/'app/src/main/AndroidManifest.xml'
xml=manifest.read_text(encoding='utf-8')
xml,n=re.subn(r'(?m)^    <!-- adb-only control channel:[^\n]*\n        <receiver\s+android:name="\.AdbControlReceiver"\s+android:exported="true"\s+android:permission="android.permission.DUMP"\s*/>\n', '',xml)
if n!=1:
    xml,n=re.subn(r'<receiver\s+android:name="\.AdbControlReceiver"\s+android:exported="true"\s+android:permission="android.permission.DUMP"\s*/>','',xml)
if n!=1: raise RuntimeError('ADB manifest receiver not found')
manifest.write_text(xml,encoding='utf-8')
# Remove abandoned SIP sources from the prepared tree (not the user's repository).
for module in ('sip','sip-pjsua2'):
    shutil.rmtree(root/module)
# Compile only the live phone/browser stack, not the historical SMS/print/summary/STT screens.
lite = {'KolAudioPolicy','KolNativeAudio','KolExtensionConfig','KolVoiceGreeting','KolBrowserEndpoint','KolBrowserScreen','KolInlineCall','KolDigitalMicHarness','KolWarmBrowser','KolWarmRelay','KolWorkletAsset','KolPcm','KolAudioDiagnostic','KolCallBrowserActivity'}
for source in (HERE/'overlay').glob('*.kt'):
    code=source.read_text(encoding='utf-8')
    if source.stem in lite:
        shutil.copy2(source,app/source.name)
    elif 'object KolConsentAudio' in code:
        # Preserve the existing disclosure recorder even when it shares a legacy source file.
        import re
        match=re.search(r'(?m)^(?:internal\s+|public\s+)?object KolConsentAudio\b',code)
        if not match: raise RuntimeError('Disclosure recorder declaration missing')
        following=re.search(r'(?m)^(?:internal\s+|public\s+|private\s+)?(?:object|class|data class|enum class|interface)\s+\w+',code[match.end():])
        end=match.end()+following.start() if following else len(code)
        imports='\n'.join(line for line in code[:match.start()].splitlines() if line.startswith('package ') or line.startswith('import '))
        (app/'KolConsentAudio.kt').write_text(imports+'\n\n'+code[match.start():end],encoding='utf-8')
if not (app/'KolConsentAudio.kt').exists(): raise RuntimeError('Required consent recorder missing')
for source in app.glob('*.kt'):
    if re.search(r'(?m)^import .*\\.(?:sip|pjsua2)\\.',source.read_text(encoding='utf-8')):
        raise RuntimeError('Unexpected legacy SIP dependency: '+source.name)
assets=root/'app/src/main/assets';assets.mkdir(exist_ok=True);shutil.copy2(HERE/'overlay/digital-mic.js',assets/'kol-digital-mic.js');shutil.copy2(HERE/'v4/engine-settings.js',assets/'kol-v2-default-settings.js');shutil.copy2(HERE/'v4/manifest.json',assets/'kol-web-bundle.json')
shutil.copy2(HERE/'overlay/kol-capture-worklet.js',assets/'kol-capture-worklet.js')
native=root/'app/src/main/cpp';native.mkdir(parents=True,exist_ok=True)
for f in (HERE/'native').glob('*'):
    if f.name in ('CMakeLists.txt','kolpcm.cpp') and f.is_file():shutil.copy2(f,native/f.name)
print(f'Prepared: {root}\nNo existing KOL AI installation or GitHub branch was modified.')
