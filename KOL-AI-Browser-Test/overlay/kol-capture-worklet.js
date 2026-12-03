class KolCapture extends AudioWorkletProcessor {
 constructor(){super();this.phase=0;this.pos=0;this.sum=0;this.count=0;this.pcm=new Int16Array(480);this.seq=0;}
 process(inputs,outputs){
  const a=inputs[0]?.[0];
  if(a)for(let i=0;i<a.length;i++){
   this.sum+=a[i];this.count++;this.phase+=24000;
   if(this.phase>=sampleRate){
    this.phase-=sampleRate;const v=Math.max(-1,Math.min(1,this.sum/this.count));this.sum=0;this.count=0;
    this.pcm[this.pos++]=Math.round(v*(v<0?32768:32767));
    if(this.pos===480){const b=this.pcm.buffer;this.port.postMessage({pcm:b,seq:++this.seq,clock:currentTime},[b]);this.pcm=new Int16Array(480);this.pos=0;}
   }
  }
  for(const o of outputs[0]||[])o.fill(0);
  return true;
 }
}
registerProcessor('kol-capture-v405',KolCapture);
