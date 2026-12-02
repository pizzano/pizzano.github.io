// Experimental, origin-scoped WebRTC media bridge. No Android Java interface.
(() => {
 'use strict';
 if(window!==window.top || location.origin!=='https://chatgpt.com')return;
 if(!navigator.mediaDevices||!window.AudioContext||!window.RTCPeerConnection)return;
 const md=navigator.mediaDevices, NativePC=window.RTCPeerConnection;
 const cfg=typeof kolConfig==='object'?kolConfig:{autoEnd:true,endPhrases:['Takk for bestillingen. Ha en fin dag!'],endQuietMs:2200,endStableMs:3500,micLeadMs:120};
 const normalize=t=>String(t||'').toLowerCase().replace(/[^\p{L}\p{N}]+/gu,' ').trim();
 const endings=cfg.endPhrases.map(normalize);
 const roleAttrs=cfg.roleAttributes||['data-message-author-role'];
 const labelsOf=a=>new Set((a||[]).map(x=>x.trim().toLowerCase()));
 const shown=b=>!b.disabled&&b.getAttribute('aria-disabled')!=='true'&&b.getClientRects().length>0;
 const control=(ls,ids=[])=>{const labels=labelsOf(ls);const matches=[...document.querySelectorAll('button')].filter(b=>shown(b)&&(labels.has((b.getAttribute('aria-label')||'').trim().toLowerCase())||ids.includes(b.getAttribute('data-testid'))));return matches.length===1?matches[0]:null;};
 let endStatus='Kapanış bekleniyor';
 let context=null,destination=null,tracks=[],next=0,packets=0,requested=0,peak=0;
 let prepared=false,resumePending=false;
 let active=false,remoteTrack=null,remoteSource=null,processor=null,silent=null,remoteFrames=0,remotePeak=0;
 let queue=[],frame=new Int16Array(480),pos=0,phase=0,lastClick=0,clicks=0,lastUnmute=0,unmuteAttempts=0;
 let lastRemoteSpeech=0,lastCallerSpeech=0,lastEndProbe=0,endCandidate='',endSeen=0,endCall=false;
 let lastRemoteFrame=0,lastCallerFrame=0,lastCaption='',lastThanksAt=0,seenCallerSpeech=0;
 const captionIds=cfg.captionTestIds||['voice-commentary-message'];
 const thanks=(cfg.completionPhrases||['Takk for bestillingen']).map(normalize);
 const goodbyes=(cfg.farewellPhrases||['Ha det','Ha det bra','Ha en fin dag','Ha en god dag','Ha en fin kveld','Vi ses']).map(normalize);
 const suffix=(t,v)=>t===v||t.endsWith(' '+v);
 function readAssistantCaption(){
   const visible=[...document.querySelectorAll(captionIds.map(id=>'[data-testid="'+id+'"]').join(','))].filter(n=>n.getClientRects().length>0&&n.getAttribute('aria-hidden')!=='true');
   const bodyText=n=>(n.innerText||n.textContent||'').trim();
   const live=visible.length===1?bodyText(visible[0]):'';
   if(live)return {text:live,source:'Voice'};
   // The live region can remain mounted but empty once its caption is committed.
   const messages=[...document.querySelectorAll(roleAttrs.flatMap(k=>['['+k+'="assistant"]','['+k+'="user"]']).join(','))].filter(n=>n.getClientRects().length>0);
   const role=n=>roleAttrs.map(k=>n?.getAttribute(k)).find(x=>x==='assistant'||x==='user');
   const last=messages[messages.length-1];
   const latest=role(last)==='assistant'?bodyText(last):'';
   if(latest)return {text:latest,source:'Sohbet'};
   return {text:'',source:visible.length===1?'Voice':visible.length>1?'Belirsiz':'Yok'};
 }
 function resetEnd(){endCandidate='';endSeen=0;endCall=false;}
 function checkEnd(){
   const now=performance.now();
   if(!cfg.autoEnd){resetEnd();endStatus='Otomatik kapatma kapalı';return false;}
   if(!active||!remoteFrames)return false;
   // Caller speech invalidates an armed farewell immediately, including between DOM probes.
   if(lastCallerSpeech>seenCallerSpeech){
     seenCallerSpeech=lastCallerSpeech;
     if(endCandidate&&lastCallerSpeech>=endSeen){lastThanksAt=0;resetEnd();}
     if(lastCallerSpeech>lastThanksAt)lastThanksAt=0;
   }
   if(now-lastEndProbe<200)return endCall;
   lastEndProbe=now;
   const caption=readAssistantCaption(), t=normalize(caption.text);
   if(t&&t!==lastCaption){
     lastCaption=t;
     const freshSpeech=lastRemoteSpeech>0&&now-lastRemoteSpeech<5000;
     const complete=thanks.some(v=>(' '+t+' ').includes(' '+v+' '));
     const full=endings.some(v=>suffix(t,v));
     const short=goodbyes.some(v=>suffix(t,v));
     // A live Voice sentence may be split into 'Takk' and 'for bestillingen. Ha det bra!'.
     // Accept only the explicit completion fragment immediately followed by a configured farewell.
     const split=goodbyes.some(v=>suffix(t,'for bestillingen '+v));
     const priorThanks=lastThanksAt>0&&now-lastThanksAt<=12000&&lastCallerSpeech<=lastThanksAt;
     if(freshSpeech&&complete)lastThanksAt=now;
     if(freshSpeech&&(full||split||(short&&(complete||priorThanks)))&&lastRemoteSpeech>=lastCallerSpeech){
       endCandidate=t;endSeen=now;endCall=false;
     }else{
       resetEnd();
     }
   }
   if(!endCandidate){
     endStatus=caption.source==='Voice'?(t?'Canlı metin bulundu • veda bekleniyor':'Canlı metin alanı hazır'):(t?'Sohbet metni bulundu • veda bekleniyor':'Kapanış: canlı metin yok');
     return false;
   }
   // A blank/removed caption is normal after the assistant stops speaking; keep the candidate.
   // Never close if media frames are no longer arriving: silence is not a broken stream.
   if(now-lastRemoteFrame>1000||now-lastCallerFrame>1000){endCall=false;endStatus='Kapanış: ses akışı bekleniyor';return false;}
   if(now-endSeen>15000){resetEnd();endStatus='Kapanış: süre aşıldı';return false;}
   const quiet=Math.max(0,now-Math.max(lastRemoteSpeech,lastCallerSpeech));
   endCall=now-endSeen>=cfg.endStableMs&&quiet>=cfg.endQuietMs;
   endStatus=endCall?'Kapanış doğrulandı':'Veda algılandı • '+Math.min(cfg.endQuietMs,Math.floor(quiet))+'/'+cfg.endQuietMs+' ms';
   return endCall;
 }
 const muted=new Map();
 const live=()=>tracks.some(t=>t.readyState==='live');
 function init(){
   if(!context||context.state==='closed'){
     context=new AudioContext();
     destination=context.createMediaStreamDestination();next=0;
   }
 }
 function muteRemoteElements(){
   if(!active||!remoteTrack)return;
   for(const el of document.querySelectorAll('audio,video')){
     const stream=el.srcObject;
     if(stream&&typeof stream.getAudioTracks==='function'&&stream.getAudioTracks().includes(remoteTrack)){
       if(!muted.has(el))muted.set(el,el.muted);
       el.muted=true;
     }
   }
 }
 function disconnectRemote(){
   if(processor){processor.onaudioprocess=null;try{processor.disconnect()}catch(e){}}
   if(remoteSource)try{remoteSource.disconnect()}catch(e){}
   if(silent)try{silent.disconnect()}catch(e){}
   processor=remoteSource=silent=null;
   for(const [el,value] of muted)el.muted=value;
   muted.clear();
   queue=[];pos=0;phase=0;remoteFrames=0;remotePeak=0;
 }
 function captureRemote(){
   if(!active||!remoteTrack||remoteTrack.readyState!=='live'||processor)return;
   try{
     init();
     remoteSource=context.createMediaStreamSource(new MediaStream([remoteTrack]));
     processor=context.createScriptProcessor(2048,1,1);
     silent=context.createGain();silent.gain.value=0;
     processor.onaudioprocess=e=>{
       if(!active)return;
       const input=e.inputBuffer.getChannelData(0);
       const hz=e.inputBuffer.sampleRate||context.sampleRate;
       for(let i=0;i<input.length;i++){
         phase+=24000;
         while(phase>=hz){
           phase-=hz;
           const v=Math.max(-1,Math.min(1,input[i]));
           frame[pos++]=Math.round(v*(v<0?32768:32767));
           if(pos===480){
             const bytes=new Uint8Array(960),view=new DataView(bytes.buffer);
             remotePeak=0;
             for(let j=0;j<480;j++){view.setInt16(j*2,frame[j],true);remotePeak=Math.max(remotePeak,Math.abs(frame[j])/32768);}
             if(remotePeak>(cfg.remoteSpeechThreshold||18)/1000){lastRemoteSpeech=performance.now();endCall=false;}
             if(queue.length>=24)queue.shift();
             queue.push(btoa(String.fromCharCode(...bytes)));
             remoteFrames++;lastRemoteFrame=performance.now();pos=0;
           }
         }
       }
       e.outputBuffer.getChannelData(0).fill(0);
     };
     remoteSource.connect(processor);processor.connect(silent);silent.connect(context.destination);
     muteRemoteElements();
   }catch(e){disconnectRemote();}
 }
 try{
   const Wrapped=new Proxy(NativePC,{construct(target,args,newTarget){
     const pc=Reflect.construct(target,args,newTarget);
     pc.addEventListener('track',e=>{
       if(e.track.kind!=='audio')return;
       if(remoteTrack&&remoteTrack.readyState==='live'&&remoteTrack!==e.track)return;
       remoteTrack=e.track;
       remoteTrack.addEventListener('ended',()=>{if(remoteTrack===e.track){disconnectRemote();remoteTrack=null;}},{once:true});
       captureRemote();
     });
     return pc;
   }});
   window.RTCPeerConnection=Wrapped;
 }catch(e){return;}
 function prepareMic(){
   try{
     init();
     if(context.state==='suspended'&&!resumePending){
       resumePending=true;
       context.resume().catch(()=>{}).finally(()=>{resumePending=false;});
     }
     prepared=context.state==='running'&&destination.stream.getAudioTracks().some(t=>t.readyState==='live');
   }catch(e){prepared=false;}
   return prepared;
 }
 async function getVirtualMedia(constraints){
   if(!prepared||!active||!constraints||!constraints.audio||constraints.video)throw new DOMException('Digital audio must be armed first','NotAllowedError');
   init();requested++;
   if(context.state!=='running')await context.resume();
   if(context.state!=='running')throw new DOMException('Tap the page to activate audio','NotAllowedError');
   const track=destination.stream.getAudioTracks()[0].clone();
   tracks=tracks.filter(t=>t.readyState==='live');tracks.push(track);
   return new MediaStream([track]);
 }
 try{Object.defineProperty(md,'getUserMedia',{value:getVirtualMedia,writable:false,configurable:false});}
 catch(e){return;}
 function status(){
   const micReady=active&&!!context&&context.state==='running'&&live();
   const returnReady=active&&!!processor&&!!remoteTrack&&remoteTrack.readyState==='live'&&remoteFrames>0;
   return {installed:true,prepared:prepared&&context?.state==='running',activated:!!context&&context.state==='running',micReady,returnReady,ready:micReady&&returnReady,requested,packets,peak,remoteFrames,remotePeak,clicks,endCall:checkEnd(),endStatus};
 }
 function push(encoded){
   if(!status().micReady||!Array.isArray(encoded)||encoded.length>6)return false;
   const now=context.currentTime;
   if(next<now+0.015)next=now+cfg.micLeadMs/1000;
   if(next>now+0.60)return false;
   for(const packet of encoded){
     const raw=atob(packet);if(raw.length!==960)return false;
     const bytes=new Uint8Array(960);for(let i=0;i<960;i++)bytes[i]=raw.charCodeAt(i);
     const view=new DataView(bytes.buffer),buf=context.createBuffer(1,480,24000),out=buf.getChannelData(0);
     peak=0;for(let i=0;i<480;i++){out[i]=view.getInt16(i*2,true)/32768;peak=Math.max(peak,Math.abs(out[i]));}
     lastCallerFrame=performance.now();
     if(peak>(cfg.callerSpeechThreshold||45)/1000){lastCallerSpeech=lastCallerFrame;endCall=false;}
     const node=context.createBufferSource();node.buffer=buf;node.connect(destination);node.onended=()=>node.disconnect();node.start(next);next+=0.02;packets++;
   }
   return true;
 }
 function begin(){
   if(active)return true;
   if(!prepareMic())return false;
   active=true;clicks=0;lastClick=0;lastUnmute=0;unmuteAttempts=0;packets=0;requested=0;queue=[];
   lastRemoteSpeech=0;lastCallerSpeech=0;lastEndProbe=0;endCandidate='';endSeen=0;endCall=false;lastRemoteFrame=0;lastCallerFrame=0;lastCaption='';lastThanksAt=0;seenCallerSpeech=0;
   captureRemote();
   return true;
 }
 function tryVoice(){
   if(!prepared||!prepareMic()||!active)return false;
   if(live()){
     if(cfg.autoUnmute&&unmuteAttempts<3&&Date.now()-lastUnmute>2500){
       const b=control(cfg.unmuteLabels);if(b&&control(cfg.endLabels)){lastUnmute=Date.now();unmuteAttempts++;b.click();}
     }
     return false;
   }
   if(clicks>=3||Date.now()-lastClick<2500)return false;
   const b=control(cfg.startLabels,cfg.voiceStartTestIds||[]);if(!b)return false;
   lastClick=Date.now();clicks++;b.click();return true;
 }
 function endVoice(){
   if(!active||!endCall)return false;
   const b=control(cfg.endLabels);if(!b)return false;b.click();return true;
 }
 function take(){muteRemoteElements();return active?queue.splice(0,6):[];}
 function stop(){
   prepared=false;resumePending=false;active=false;tracks.forEach(t=>t.stop());tracks=[];
   disconnectRemote();remoteTrack=null;
   if(context&&context.state!=='closed')context.close().catch(()=>{});
   context=null;destination=null;next=0;peak=0;
 }
 Object.defineProperty(window,'__kolDigitalMic',{value:Object.freeze({status,prepareMic,begin,tryVoice,push,take,stop,endVoice}),configurable:false,writable:false});
 // Browser activation remains a real user interaction. Never simulate system permission consent.
 document.addEventListener('pointerdown',e=>{if(!e.isTrusted)return;try{init();if(context.state==='suspended')context.resume().then(prepareMic).catch(()=>{});else prepareMic();}catch(e){}},{capture:true,passive:true});
})();