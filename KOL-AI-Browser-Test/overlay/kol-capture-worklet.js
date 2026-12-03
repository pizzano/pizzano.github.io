class KolCapture extends AudioWorkletProcessor {
 constructor(options){super();this.shared=options?.processorOptions?.shared||null;this.indices=this.shared?new Int32Array(this.shared,0,4):null;this.sharedPcm=this.shared?new Int16Array(this.shared,16):null;this.phase=0;this.pos=0;this.sum=0;this.count=0;this.pcm=new Int16Array(960);this.seq=0;this.sent=0;this.ack=0;this.skipped=0;this.port.onmessage=e=>{const n=e.data?.ack;if(Number.isInteger(n)&&n>=this.ack&&n<=this.sent)this.ack=n;};}
 process(inputs,outputs){
  const a=inputs[0]?.[0];
  if(a)for(let i=0;i<a.length;i++){
   this.sum+=a[i];this.count++;this.phase+=24000;
   if(this.phase>=sampleRate){
    this.phase-=sampleRate;const v=Math.max(-1,Math.min(1,this.sum/this.count));this.sum=0;this.count=0;
    this.pcm[this.pos++]=Math.round(v*(v<0?32768:32767));
    if(this.pos===960){this.seq+=2;if(this.sent-this.ack<6){if(this.indices){let w=Atomics.load(this.indices,1),r=Atomics.load(this.indices,0);const free=(r-w-1+this.sharedPcm.length)%this.sharedPcm.length;if(free>=960){for(const v of this.pcm){this.sharedPcm[w]=v;w=(w+1)%this.sharedPcm.length;}Atomics.store(this.indices,1,w);this.port.postMessage({shared:true,seq:this.seq,clock:currentTime,serial:++this.sent,skipped:this.skipped});}else this.skipped+=2;}else{const b=this.pcm.buffer;this.port.postMessage({pcm:b,seq:this.seq,clock:currentTime,serial:++this.sent,skipped:this.skipped},[b]);this.pcm=new Int16Array(960);}}else this.skipped+=2;this.pos=0;}
   }
  }
  for(const o of outputs[0]||[])o.fill(0);
  return true;
 }
}
registerProcessor('kol-capture-v405',KolCapture);

class KolMicRing extends AudioWorkletProcessor {
 constructor(options){super();this.ring=new Int16Array(5760);this.head=0;this.count=0;this.phase=0;this.started=false;this.rate=1;this.under=0;this.drops=0;this.blocks=0;this.shared=options?.processorOptions?.shared||null;this.indices=this.shared?new Int32Array(this.shared,0,4):null;this.sharedPcm=this.shared?new Int16Array(this.shared,16):null;
 this.port.onmessage=e=>{const d=e.data;if(d?.pcm instanceof ArrayBuffer){this.enqueue(new Int16Array(d.pcm));this.port.postMessage({ack:d.serial,drops:this.drops,under:this.under,rate:this.rate});}};}
 enqueue(data){for(let i=0;i<data.length;i++)this.put(data[i]);}
 put(v){if(this.count===this.ring.length){this.head=(this.head+1)%this.ring.length;this.count--;this.drops++;}this.ring[(this.head+this.count)%this.ring.length]=v;this.count++;}
 pullShared(){if(!this.indices)return;let read=Atomics.load(this.indices,0),write=Atomics.load(this.indices,1);while(read!==write){this.put(this.sharedPcm[read]);read=(read+1)%this.sharedPcm.length;}Atomics.store(this.indices,0,read);}
 process(inputs,outputs){this.pullShared();const out=outputs[0]?.[0];if(!out)return true;
 if(!this.started&&this.count>=2880){this.started=true;this.phase=0;}
 const desired=Math.max(.997,Math.min(1.003,1+(this.count-2880)/960000));this.rate+=(desired-this.rate)*.02;
 for(let i=0;i<out.length;i++){if(!this.started||!this.count){if(this.started){this.under++;this.started=false;}out[i]=0;continue;}const a=this.ring[this.head],b=this.count>1?this.ring[(this.head+1)%this.ring.length]:a;out[i]=(a+(b-a)*this.phase)/32768;this.phase+=24000/sampleRate*this.rate;while(this.phase>=1&&this.count){this.phase--;this.head=(this.head+1)%this.ring.length;this.count--;}}
 if(++this.blocks%128===0)this.port.postMessage({drops:this.drops,under:this.under,rate:this.rate});return true;}
}
registerProcessor('kol-mic-ring-v42',KolMicRing);
