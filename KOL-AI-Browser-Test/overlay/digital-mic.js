// Document-start, top-level HTTPS origin only. No privileged native object exposed.
(() => {
 'use strict';
 if(window!==window.top || location.origin!=='https://chatgpt.com')return;
 if(!navigator.mediaDevices || !window.AudioContext)return;
 const md=navigator.mediaDevices;
 let context=null,destination=null,tracks=[],next=0,packets=0,requested=0,peak=0;
 const live=()=>tracks.some(t=>t.readyState==='live');
 function init(){
   if(!context||context.state==='closed'){
     context=new AudioContext();
     destination=context.createMediaStreamDestination();
     next=0;
   }
 }
 // Only this WebView uses a virtual source. No fallback to hardware microphone.
 async function getVirtualMedia(constraints){
   if(!constraints||!constraints.audio||constraints.video)throw new DOMException('Only digital audio is available','NotSupportedError');
   init();
   requested++;
   if(context.state!=='running')await context.resume();
   if(context.state!=='running')throw new DOMException('Tap Voice to activate the digital source','NotAllowedError');
   const track=destination.stream.getAudioTracks()[0].clone();
   tracks=tracks.filter(t=>t.readyState==='live');tracks.push(track);
   return new MediaStream([track]);
 }
 try{Object.defineProperty(md,'getUserMedia',{value:getVirtualMedia,writable:false,configurable:false});}
 catch(e){return;}
 // Input is transient signed 16-bit little-endian mono, 24 kHz / 20 ms.
 const status=()=>({ready:!!context&&context.state==='running'&&live(),requested,packets,peak});
 function push(encoded){
   if(!status().ready||!Array.isArray(encoded)||encoded.length>6)return false;
   let now=context.currentTime;
   if(next<now+0.015||next>now+0.22)next=now+0.035;
   for(const frame of encoded){
     const raw=atob(frame);if(raw.length!==960)return false;
     const b=new Uint8Array(960);for(let i=0;i<960;i++)b[i]=raw.charCodeAt(i);
     const view=new DataView(b.buffer),buf=context.createBuffer(1,480,24000),out=buf.getChannelData(0);
     peak=0;for(let i=0;i<480;i++){out[i]=view.getInt16(i*2,true)/32768;peak=Math.max(peak,Math.abs(out[i]));}
     const node=context.createBufferSource();node.buffer=buf;node.connect(destination);node.onended=()=>node.disconnect();node.start(next);next+=0.02;packets++;
   }
   return true;
 }
 function stop(){
   tracks.forEach(t=>t.stop());tracks=[];
   if(context&&context.state!=='closed')context.close().catch(()=>{});
   context=null;destination=null;next=0;peak=0;
 }
 // Called by the hosting WebView only. Does not expose any Android methods.
 Object.defineProperty(window,'__kolDigitalMic',{value:Object.freeze({status,push,stop}),configurable:false,writable:false});
 // Browser activation is normally required by Web Audio.
 document.addEventListener('pointerdown',()=>{if(context&&context.state==='suspended')context.resume().catch(()=>{});},{capture:true,passive:true});
})();