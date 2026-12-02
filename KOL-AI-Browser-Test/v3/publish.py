import json
from pathlib import Path
p=Path(__file__).resolve().parent
names=["index.html","style.css","settings.js","audio.js","call.js","orders.js","printer.js","sms.js","app.js"]
f=p/'manifest.json'
b={'api':1,'revision':json.loads(f.read_text())['revision']+1,'files':{n:(p/n).read_text() for n in names}}
s=json.dumps(b,ensure_ascii=False,indent=2)
assert len(s.encode())<=262144
f.write_text(s)
