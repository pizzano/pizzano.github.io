import assert from 'node:assert/strict';import fs from 'node:fs';
const source=fs.readFileSync(new URL('../overlay/kol-capture-worklet.js',import.meta.url),'utf8');
for(const rate of [44100,48000]){
 let C,frames=[],clock=0;
 class Base{constructor(){this.port={postMessage(d){frames.push(d)}}}}
 const run=new Function('AudioWorkletProcessor','registerProcessor','sampleRate','clock',source.replaceAll('currentTime','clock()'));
 run(Base,(_,c)=>C=c,rate,()=>clock);
 const node=new C();
 for(let i=0;i<rate;i+=128){const n=Math.min(128,rate-i);clock=i/rate;node.process([[new Float32Array(n).fill(.25)]],[[new Float32Array(n)]]);}
 assert.equal(frames.length,50);assert.equal(frames[49].seq,50);
 for(const f of frames){assert.equal(f.pcm.byteLength,960);assert.equal(new Int16Array(f.pcm)[0],8192)}
}
console.log('Worklet 44.1/48 kHz -> 50 PCM frames/sec: PASS');
