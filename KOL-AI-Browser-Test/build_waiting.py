#!/usr/bin/env python3
"""Generate a local Norwegian waiting prompt. No service or caller data used."""
from pathlib import Path
import math
import struct
import subprocess
import sys
import tempfile
import wave

target = Path(sys.argv[1])
message = ("Hei. Du har kommet til KØL. Vent litt. "
           "Er det greit at vi kobler deg til en KI-assistent fra ChatGPT? "
           "Svar ja eller nei.")
with tempfile.TemporaryDirectory() as directory:
    wav = Path(directory) / "waiting.wav"
    for voice in ("nb", "no"):
        result = subprocess.run(["espeak-ng", "-v", voice, "-s", "145", "-w", str(wav), message])
        if result.returncode == 0 and wav.exists():
            break
    else:
        raise RuntimeError("Norwegian speech generation failed")
    with wave.open(str(wav), "rb") as source:
        assert source.getnchannels() == 1 and source.getsampwidth() == 2
        rate = source.getframerate()
        count = source.getnframes()
        assert rate > 0 and count > rate and count < rate * 30
        samples = struct.unpack("<" + str(count) + "h", source.readframes(count))
n = math.ceil(count * 24000 / rate)
output = []
for i in range(n):
    position = i * rate / 24000
    left = min(int(position), count - 1)
    right = min(left + 1, count - 1)
    sample = round(samples[left] + (samples[right] - samples[left]) * (position-left))
    output.append(max(-32768, min(32767, sample)))
output.extend([0] * ((-len(output)) % 480))
target.parent.mkdir(parents=True, exist_ok=True)
target.write_bytes(struct.pack("<" + str(len(output)) + "h", *output))
assert target.stat().st_size > 48000 and target.stat().st_size % 960 == 0
print(f"Local waiting announcement: {len(output)/24000:.1f}s, 24kHz mono PCM")
