class KolCapture extends AudioWorkletProcessor {
 constructor(){super();this.phase=0;this.pos=0;this.sum=0;this.count=0;this.pcm=new Int16Array(960);this.seq=0;this.sent=0;this.ack=0;this.skipped=0;this.port.onmessage=e=>{const n=e.data?.ack;if(Number.isInteger(n)&&n>=this.ack&&n<=this.sent)this.ack=n;};}
 process(inputs,outputs){
  const a=inputs[0]?.[0];
  if(a)for(let i=0;i<a.length;i++){
   this.sum+=a[i];this.count++;this.phase+=24000;
   if(this.phase>=sampleRate){
    this.phase-=sampleRate;const v=Math.max(-1,Math.min(1,this.sum/this.count));this.sum=0;this.count=0;
    this.pcm[this.pos++]=Math.round(v*(v<0?32768:32767));
    if(this.pos===960){this.seq+=2;if(this.sent-this.ack<6){const b=this.pcm.buffer;this.port.postMessage({pcm:b,seq:this.seq,clock:currentTime,serial:++this.sent,skipped:this.skipped},[b]);this.pcm=new Int16Array(960);}else this.skipped+=2;this.pos=0;}
   }
  }
  for(const o of outputs[0]||[])o.fill(0);
  return true;
 }
}
registerProcessor('kol-capture-v405',KolCapture);
