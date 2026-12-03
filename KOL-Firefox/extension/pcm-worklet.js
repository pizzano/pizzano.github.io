class KolInput extends AudioWorkletProcessor {
 constructor(){super();this.q=new Int16Array(4800);this.r=0;this.n=0;this.phase=0;this.play=false;this.port.onmessage=e=>{if(e.data==='clear'){this.r=this.n=this.phase=0;this.play=false;return;}if(!(e.data instanceof ArrayBuffer)||e.data.byteLength!==960)return;for(const v of new Int16Array(e.data)){if(this.n===this.q.length){this.r=(this.r+1)%this.q.length;this.n--;}this.q[(this.r+this.n)%this.q.length]=v;this.n++;}};}
 process(i,o){const a=o[0]?.[0];if(!a)return true;if(!this.play&&this.n>=960)this.play=true;
 for(let j=0;j<a.length;j++){if(!this.play||!this.n){a[j]=0;this.play=false;this.phase=0;continue;}const x=this.q[this.r],y=this.n>1?this.q[(this.r+1)%this.q.length]:x;a[j]=(x+(y-x)*this.phase)/32768;this.phase+=24000/sampleRate;while(this.phase>=1&&this.n){this.phase--;this.r=(this.r+1)%this.q.length;this.n--;}}return true;}
}
class KolOutput extends AudioWorkletProcessor {
 constructor(){super();this.phase=0;this.sum=0;this.count=0;this.pos=0;this.frame=new Int16Array(480);this.active=false;this.sent=0;this.ack=0;this.port.onmessage=e=>{if(typeof e.data==='boolean'){this.active=e.data;this.phase=this.sum=this.count=this.pos=0;}else if(Number.isInteger(e.data))this.ack=Math.max(this.ack,e.data);};}
 process(i,o){for(const a of o[0]||[])a.fill(0);if(!this.active)return true;const a=i[0]?.[0];if(!a)return true;
 for(const x of a){this.sum+=x;this.count++;this.phase+=24000;if(this.phase>=sampleRate){this.phase-=sampleRate;const v=Math.max(-1,Math.min(1,this.sum/this.count));this.sum=this.count=0;this.frame[this.pos++]=Math.round(v*(v<0?32768:32767));if(this.pos===480){if(this.sent-this.ack<8){const pcm=this.frame.buffer;this.port.postMessage({pcm,serial:++this.sent},[pcm]);this.frame=new Int16Array(480);}this.pos=0;}}}return true;}
}
registerProcessor('kol-input',KolInput);registerProcessor('kol-output',KolOutput);
