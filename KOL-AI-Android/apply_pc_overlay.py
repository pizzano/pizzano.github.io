#!/usr/bin/env python3
"""Isolated PC bridge diagnostic APK; does not modify the normal KOL AI overlay."""
from pathlib import Path
import sys, subprocess
root=Path(sys.argv[1]).resolve()
here=Path(__file__).resolve().parent
subprocess.run([sys.executable,str(here/"apply_overlay.py"),str(root)],check=True)
app=root/"app/src/main/kotlin/io/github/sparkcyf/voicesipagent/app"
def edit(path,changes):
    data=path.read_text()
    for old,new in changes:
        if data.count(old)!=1:raise SystemExit(f"Unexpected source: {path.name}: {old[:100]}")
        data=data.replace(old,new,1)
    path.write_text(data)
edit(root/"app/build.gradle.kts",[
    ('applicationId = "no.kolgrill.ai.v1dev"','applicationId = "no.kolgrill.ai.pcbridgetest"'),
    ('versionName = "1.0.0-dev2"','versionName = "1.0.0-pc-test"'),
])
edit(root/"app/src/main/res/values/strings.xml",[('>KØL AI<','>KØL PC Bridge Test<')])
edit(app/"GatewayRuntime.kt",[
    ('muteEarpiece = false, callAccess = CallAccess.DIALER','muteEarpiece = true, callAccess = CallAccess.DIALER'),
    ('if (loopback && KolAiConfig.key.isNotBlank()) KolAiEndpoint(audioFormat(), KolAiConfig.key).also { echo = it } else null',
     'if (loopback && KolPcConfig.ready()) KolPcEndpoint(audioFormat()).also { echo = it } else null'),
    ('if (on && (KolAiConfig.key.isBlank() || !KolHybrid.usable() || !KolArchive.enabled.value)) { AppLog.i("KOL AI: API anahtarı, Firebase ve şifreli arşiv gerekli"); return@execute }',
     'if (on && !KolPcConfig.ready()) { AppLog.i("PC test pairing required"); return@execute }'),
    ('KolAiConfig.key.isBlank() -> "KOL AI: API key missing"','!KolPcConfig.ready() -> "PC pairing required"'),
    ('h.loopbackTest && KolAiConfig.key.isNotBlank()','h.loopbackTest && KolPcConfig.ready()'),
])
edit(app/"MainActivity.kt",[
    ('        KolHybrid.init(this)\n        KolArchive.init(this)\n',''),
    ('KolMotorScreen(rt, modifier, requestDialer, chooseDialer, setTakeover)','KolPcScreen(rt, modifier, requestDialer, chooseDialer, setTakeover)'),
])
edit(app/"GatewayApp.kt",[
    ('        KolAiConfig.init(this)\n        KolArchive.init(this)\n        KolHybrid.init(this)\n        KolDispatch.init(this)\n        KolOrders.init(this)\n        KolSync.start()\n',''),
    ('        KolOrderAlarm.init(this)\n',''),
])
for name in ("KolPcEndpoint.kt","KolPcScreen.kt"):
    (app/name).write_text((here/name).read_text())
print("PC bridge test overlay applied, isolated application ID.")
