import assert from 'node:assert/strict';import fs from 'node:fs';
const source=fs.readFileSync(new URL('../overlay/kol-capture-worklet.js',import.meta.url),'utf8');
for(const rate of [44100,48000]){
 let C,frames=[],clock=0,autoAck=true;
 class Base{constructor(){const port={postMessage(d){frames.push(d);if(autoAck)port.onmessage({data:{ack:d.serial}});}};this.port=port;}}
 const run=new Function('AudioWorkletProcessor','registerProcessor','sampleRate','clock',source.replaceAll('currentTime','clock()'));
 run(Base,(_,c)=>C=c,rate,()=>clock);
 const node=new C();
 for(let i=0;i<rate;i+=128){const n=Math.min(128,rate-i);clock=i/rate;node.process([[new Float32Array(n).fill(.25)]],[[new Float32Array(n)]]);}
 assert.equal(frames.length,25);assert.equal(frames[24].seq,50);
 for(const f of frames){assert.equal(f.pcm.byteLength,1920);assert.equal(new Int16Array(f.pcm)[0],8192)}
  autoAck=false;frames=[];const blocked=new C();for(let i=0;i<rate;i+=128){const n=Math.min(128,rate-i);clock=i/rate;blocked.process([[new Float32Array(n)]],[[new Float32Array(n)]]);}assert.equal(frames.length,6);assert.equal(blocked.skipped,38);
  blocked.port.onmessage({data:{ack:6}});for(let i=0;i<rate/10;i+=128){const n=Math.min(128,rate/10-i);clock=1+i/rate;blocked.process([[new Float32Array(n)]],[[new Float32Array(n)]]);}assert.equal(frames.length,8);assert.equal(frames[6].seq,52);
}
console.log('Worklet batching and bounded credit recovery: PASS');
