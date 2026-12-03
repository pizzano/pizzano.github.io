import assert from 'node:assert/strict';import fs from 'node:fs';
const source=fs.readFileSync(new URL('../overlay/kol-capture-worklet.js',import.meta.url),'utf8');
for(const rate of [44100,48000]){
 let C,frames=[],clock=0,autoAck=true;
 class Base{constructor(){const port={postMessage(d){frames.push(d);if(autoAck)port.onmessage({data:{ack:d.serial}});}};this.port=port;}}
 const run=new Function('AudioWorkletProcessor','registerProcessor','sampleRate','clock',source.replaceAll('currentTime','clock()'));
 run(Base,(name,c)=>{if(name==='kol-capture-v405')C=c},rate,()=>clock);
 const node=new C();
 for(let i=0;i<rate;i+=128){const n=Math.min(128,rate-i);clock=i/rate;node.process([[new Float32Array(n).fill(.25)]],[[new Float32Array(n)]]);}
 assert.equal(frames.length,25);assert.equal(frames[24].seq,50);
 for(const f of frames){assert.equal(f.pcm.byteLength,1920);assert.equal(new Int16Array(f.pcm)[0],8192)}
  autoAck=false;frames=[];const blocked=new C();for(let i=0;i<rate;i+=128){const n=Math.min(128,rate-i);clock=i/rate;blocked.process([[new Float32Array(n)]],[[new Float32Array(n)]]);}assert.equal(frames.length,6);assert.equal(blocked.skipped,38);
  blocked.port.onmessage({data:{ack:6}});for(let i=0;i<rate/10;i+=128){const n=Math.min(128,rate/10-i);clock=1+i/rate;blocked.process([[new Float32Array(n)]],[[new Float32Array(n)]]);}assert.equal(frames.length,8);assert.equal(frames[6].seq,52);
}
console.log('Worklet batching and bounded credit recovery: PASS');

for(const rate of [44100,48000]){
 let Mic;class Base{constructor(){this.port={postMessage(){}}}}
 new Function('AudioWorkletProcessor','registerProcessor','sampleRate','currentTime',source)(Base,(name,c)=>{if(name==='kol-mic-ring-v42')Mic=c},rate,0);
 const m=new Mic();for(let i=0;i<3;i++)m.port.onmessage({data:{pcm:new Int16Array(960).fill(8192).buffer,serial:i+1}});
 const out=new Float32Array(128);m.process([],[[out]]);assert.equal(out[0],.25);
 for(let i=0;i<20;i++)m.enqueue(new Int16Array(960));assert.equal(m.count,5760);assert.ok(m.drops>0);
 for(let i=0;i<100;i++)m.process([],[[out]]);assert.equal(m.count,0);assert.equal(out[127],0);
 if(typeof SharedArrayBuffer==='function'){const shared=new SharedArrayBuffer(16+2*5761),idx=new Int32Array(shared,0,4),pcm=new Int16Array(shared,16);pcm.fill(8192,0,2880);Atomics.store(idx,1,2880);
 const s=new Mic({processorOptions:{shared}});s.process([],[[out]]);assert.equal(out[0],.25);assert.equal(Atomics.load(idx,0),2880);}
}
console.log('Microphone ring: bounded queue, interpolation, underrun and optional shared transport PASS');

// Experimental return shared ring: sample order, wraparound, bounded backlog.
for(const rate of [44100,48000]){
 let Capture,frames=[];class Base{constructor(){this.port={postMessage(d){frames.push(d);}};}}
 new Function('AudioWorkletProcessor','registerProcessor','sampleRate','currentTime',source)(Base,(n,c)=>{if(n==='kol-capture-v405')Capture=c},rate,0);
 const shared=new SharedArrayBuffer(16+2*5761),idx=new Int32Array(shared,0,4),pcm=new Int16Array(shared,16);const n=new Capture({processorOptions:{shared}});
 Atomics.store(idx,0,5500);Atomics.store(idx,1,5500);
 for(let i=0;i<rate*.04;i+=128){let len=Math.min(128,Math.round(rate*.04)-i);n.process([[new Float32Array(len).fill(.25)]],[[new Float32Array(len)]]);}
 assert.equal(frames.length,1);assert.equal(frames[0].shared,true);assert.equal(Atomics.load(idx,1),(5500+960)%5761);for(let i=0;i<960;i++)assert.equal(pcm[(5500+i)%5761],8192);
}
console.log('Shared return ring wraparound: PASS');
