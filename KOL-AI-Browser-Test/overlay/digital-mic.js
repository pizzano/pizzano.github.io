// Experimental, origin-scoped WebRTC media bridge. No Android Java interface.
(() => {
 'use strict';
 if(window!==window.top || location.origin!=='https://chatgpt.com')return;
 if(!navigator.mediaDevices||!window.AudioContext||!window.RTCPeerConnection)return;
 const md=navigator.mediaDevices, NativePC=window.RTCPeerConnection;
 const cfg=typeof kolConfig==='object'?kolConfig:{autoEnd:true,endPhrases:['Takk for bestillingen. Ha en fin dag!'],endQuietMs:2200,endStableMs:3500,micLeadMs:120};
 const normalize=t=>String(t||'').toLowerCase().replace(/[^\p{L}\p{N}]+/gu,' ').trim();
 const endings=cfg.endPhrases.map(normalize);
 // No-order farewell is deliberately separate from a confirmed order.
 if((cfg.completionPhrases||[]).map(normalize).includes('takk for samtalen'))endings.push('takk for samtalen ha det bra');
 const roleAttrs=cfg.roleAttributes||['data-message-author-role'];
 const labelsOf=a=>new Set((a||[]).map(x=>x.trim().toLowerCase()));
 const shown=b=>!b.disabled&&b.getAttribute('aria-disabled')!=='true'&&b.getClientRects().length>0&&!b.closest('[aria-hidden="true"],[hidden],[inert]')&&getComputedStyle(b).visibility!=='hidden';
 const control=(ls,ids=[])=>{const labels=labelsOf(ls);const matches=[...document.querySelectorAll('button')].filter(b=>shown(b)&&(labels.has((b.getAttribute('aria-label')||'').trim().toLowerCase())||ids.includes(b.getAttribute('data-testid'))));return matches.length===1?matches[0]:null;};
 let endStatus='Kapanış bekleniyor';
 let context=null,destination=null,tracks=[],next=0,packets=0,requested=0,peak=0;
 let prepared=false,resumePending=false;
 let standby=false,active=false,remoteTrack=null,remoteSource=null,processor=null,silent=null,remoteFrames=0,remotePeak=0;
 let remoteQueueDrops=0,workletLoading=false,bridgeError='',captureMode='waiting',workletFailed=false,inputDrops=0,micResyncs=0,micRate=1,micPending=null,micPendingAt=0,micTimer=null;
 let queue=[],frame=new Int16Array(480),pos=0,phase=0,lastClick=0,clicks=0,lastUnmute=0,unmuteAttempts=0;
 let lastRemoteSpeech=0,lastCallerSpeech=0,lastEndProbe=0,endCandidate='',endSeen=0,endCall=false;
 let lastRemoteFrame=0,lastCallerFrame=0,lastCaption='',lastThanksAt=0,seenCallerSpeech=0;
 let splitThanksAt=0,splitThanksSource='',splitThanksCallerAt=0;
 const captionIds=cfg.captionTestIds||['voice-commentary-message'];
 const thanks=(cfg.completionPhrases||['Takk for bestillingen']).map(normalize);
 const goodbyes=[...new Set([...["Ha det","Ha det bra","Ha en fin dag","Ha en god dag","Ha en fin kveld","Ha en god kveld","Ha en hyggelig kveld","Ha en fin helg","God helg","Vi snakkes","Vi ses","Takk for samtalen","Takk for bestillingen"],...(cfg.farewellPhrases||[])].map(normalize))];
 const suffix=(t,v)=>t===v||t.endsWith(' '+v);
 const compactFarewells=new Set(goodbyes.map(v=>v.replace(/\s/g,'')));
 function terminalFarewell(t){
   const words=t.split(/\s+/).filter(Boolean);let tail='';
   for(let i=words.length-1;i>=0&&i>=words.length-8;i--){tail=words[i]+tail;if(compactFarewells.has(tail))return true;if(tail.length>80)break;}
   return false;
 }
 // Observe actual DOM updates rather than relying on the 200 ms closing poll.
 // Only recognized assistant channels can arm a close; unknown text is diagnostic-only.
 const captionSelector=captionIds.map(id=>'[data-testid="'+id+'"]').join(',');
 const roleSelector=roleAttrs.flatMap(k=>['['+k+'="assistant"]','['+k+'="user"]']).join(',');
 const elementRole=n=>roleAttrs.map(k=>n?.getAttribute(k)).find(v=>v==='assistant'||v==='user')||'';
 const visibleText=n=>n?(n.textContent||n.innerText||'').trim().slice(0,4000):'';
 let captionTimer=null,textObserver=null,observedKey='',observedNode=null,lastRead=null,readerEvents=[],readerHistory=[],callerRead='',readerChanges=0,readerStartedAt=0;
 // Unknown speaker paragraphs are observed locally, never eligible for hangup.
 let paragraphHistory=[],paragraphKeys=new WeakMap(),paragraphScope='Yok',paragraphProbeAt=-1000;
 let orderDraft='',draftAt=0,voiceBaseline=new WeakMap(),voiceBaselineText=new Set();
 function pathOf(n){
   const a=[];for(let i=0;n&&i<10;i++,n=n.parentElement){
     const id=n.getAttribute('data-testid'),r=elementRole(n);
     const classes=[...n.classList].filter(x=>x.length<=60).slice(0,6);
     a.push(n.tagName.toLowerCase()+(id&&/^[a-zA-Z0-9_-]{1,70}$/.test(id)?'[data-testid="'+id+'"]':'')+(r?'[role='+r+']':'')+(classes.length?'.'+classes.join('.'):''));
   }return a.join(' < ').slice(0,700);
 }
 function voiceRoot(){
   const orbs=[...document.querySelectorAll('[data-testid="avatar-overlay-voice-orb"]')].filter(n=>n.getClientRects().length>0);
   const b=control(cfg.endLabels||['Avslutt tale','End Voice']);
   if(orbs.length!==1||!b)return null;
   let n=orbs[0];while(n&&n!==document.body&&n!==document.documentElement){if(n.contains(b))return n;n=n.parentElement;}return null;
 }
 function sampleParagraphs(initial=false){
   if(!active)return;
   const now=performance.now();if(!initial&&now-paragraphProbeAt<(cfg.paragraphProbeMs||500))return;paragraphProbeAt=now;
   const root=voiceRoot()||((control(cfg.endLabels||['Avslutt tale'])&&[...document.querySelectorAll('[data-testid="avatar-overlay-voice-orb"]')].some(n=>n.getClientRects().length>0))?document.body:null);paragraphScope=root?(root===document.body?'Voice • side DOM':'Voice overlay'):'Yok';if(!root)return;
   const selectors=(cfg.readerSelectors||['p > span']).slice(0,8);
   const nodes=[...new Set(selectors.flatMap(sel=>{try{return [...root.querySelectorAll(sel)].slice(-30);}catch(e){return [];}}))].slice(-60);
   for(const n of nodes){
     if(!n.getClientRects().length||n.closest('[aria-hidden="true"],[hidden],button,[contenteditable="true"]')||n.closest('textarea,input,form'))continue;
     const text=visibleText(n).slice(0,500);if(!text||paragraphKeys.get(n)===text)continue;
     paragraphKeys.set(n,text);if(initial)continue;
     paragraphHistory.push({text,role:elementRole(n.closest(roleSelector))||'unknown',path:pathOf(n),ms:Math.round(now-readerStartedAt),remoteAgoMs:lastRemoteSpeech?Math.round(now-lastRemoteSpeech):null,callerAgoMs:lastCallerSpeech?Math.round(now-lastCallerSpeech):null});
     if(paragraphHistory.length>8)paragraphHistory.shift();
   }
 }
 // Observed Voice transcript class from the operator's test. Unknown sender remains
 // diagnostic unless it is in the distinct left-aligned assistant message wrapper.
 function voiceTranscript(){
   const orb=[...document.querySelectorAll('[data-testid="avatar-overlay-voice-orb"]')].filter(n=>n.getClientRects().length>0);
   if(orb.length!==1||!control(cfg.endLabels||['Avslutt tale']))return null;
   const selectors=(cfg.readerSelectors||[]).filter(s=>s.includes('p')||s.includes('span'));
   const nodes=[...new Set(selectors.flatMap(sel=>{try{return [...document.querySelectorAll(sel)].slice(-40)}catch(e){return []}}))].filter(n=>n.getClientRects().length>0&&visibleText(n)&&!n.closest('[hidden],[aria-hidden="true"],form,button,input,textarea,[contenteditable="true"]'));
   nodes.sort((a,b)=>a===b?0:(a.compareDocumentPosition(b)&Node.DOCUMENT_POSITION_FOLLOWING?-1:1));
   const last=nodes[nodes.length-1];if(!last)return null;
   if(voiceBaseline.get(last)===visibleText(last)||voiceBaselineText.has(visibleText(last)))return null;
   const role=elementRole(last.closest(roleSelector));if(role==='user')return null;
   const rect=last.getBoundingClientRect();
   const wrapper=last.closest(cfg.transcriptWrapper||'div.rZKhxa00');
   // Require observed wrapper, left-aligned text and an active Voice screen.
   // This is a testable heuristic, not a documented ChatGPT role marker.
   if(role!=='assistant'&&(!wrapper||rect.left>Math.max(48,window.innerWidth*.20)||getComputedStyle(last).textAlign==='right'))return null;
   const message=wrapper||last;const text=visibleText(message);
   if(!text||voiceBaselineText.has(text))return null;
   return {text,source:role==='assistant'?'Voice role':'Voice transcript',node:message};
 }
 function approvedCaption(){
   const selector=cfg.assistantSelector;
   if(!selector)return null;
   const root=voiceRoot();if(!root)return null;
   let nodes;try{nodes=[...root.querySelectorAll(selector)].filter(n=>n.getClientRects().length>0&&visibleText(n)&&!n.closest('[aria-hidden="true"],[hidden],button,form,textarea,input,[contenteditable="true"]')&&elementRole(n.closest(roleSelector))!=='user');}catch(e){return null;}
   return nodes.length===1?{text:visibleText(nodes[0]),source:'Onaylı seçici',node:nodes[0]}:null;
 }
 function readAssistantCaption(){
   const candidates=[...document.querySelectorAll(captionSelector)].filter(n=>n.getClientRects().length>0&&n.getAttribute('aria-hidden')!=='true'&&!n.closest('[contenteditable="true"],textarea,input'));
   const live=candidates.filter(n=>visibleText(n));
   // Never guess which of two populated caption regions is the assistant.
   if(live.length===1&&elementRole(live[0].closest(roleSelector))!=='user')return {text:visibleText(live[0]),source:'Voice',node:live[0]};
   if(live.length>1)return {text:'',source:'Belirsiz',node:null};
   const approved=approvedCaption();if(approved)return approved;
   const transcript=voiceTranscript();if(transcript)return transcript;
   const messages=[...document.querySelectorAll(roleSelector)].filter(n=>n.getClientRects().length>0&&!n.parentElement?.closest(roleSelector));
   const last=messages[messages.length-1];
   if(elementRole(last)==='user')callerRead=visibleText(last);
   if(elementRole(last)==='assistant'&&visibleText(last))return {text:visibleText(last),source:'Sohbet',node:last};
   return {text:'',source:candidates.length?'Voice':'Yok',node:null};
 }
 function sampleCaption(initial=false){
   if(!active)return;
   const r=readAssistantCaption(),t=normalize(r.text);
   if(!t)return; // blank does not destroy the previous sample
   const key=r.source+'|'+t;
   if(key===observedKey&&r.node===observedNode)return;
   observedKey=key;observedNode=r.node;
   if(initial)return; // never arm from a message already on screen when this call begins
   const at=performance.now();
   // Streaming Voice may split a single farewell around a short caller response.
   // Capture the prefix from the observed assistant wrapper, not caller text.
   // A prefix is never a closing command. Require a recent order readback and actual assistant audio.
   if(((orderDraft&&draftAt>0&&at-draftAt<30000)||endings.includes('takk for samtalen ha det bra'))&&suffix(t,'takk')&&lastRemoteSpeech>0&&at-lastRemoteSpeech<3000){
     splitThanksAt=at;splitThanksSource=r.source;splitThanksCallerAt=lastCallerSpeech;
   }
   lastRead={text:r.text,source:r.source,at};
   readerChanges++;
   readerHistory.push(lastRead);if(readerHistory.length>12)readerHistory.shift();
   readerEvents.push({t,raw:r.text,at,source:r.source,callerAt:lastCallerSpeech});if(readerEvents.length>24)readerEvents.shift();
 }
 function startReader(){
   if(textObserver)textObserver.disconnect();
   observedKey='';observedNode=null;lastRead=null;readerEvents=[];readerHistory=[];callerRead='';readerChanges=0;readerStartedAt=performance.now();
   paragraphHistory=[];paragraphKeys=new WeakMap();paragraphProbeAt=-1000;paragraphScope='Yok';orderDraft='';draftAt=0;splitThanksAt=0;splitThanksSource='';splitThanksCallerAt=0;
   voiceBaseline=new WeakMap();voiceBaselineText=new Set();
   for(const sel of (cfg.readerSelectors||[])){try{for(const n of [...document.querySelectorAll(sel)].slice(-80)){const t=visibleText(n);if(t){voiceBaseline.set(n,t);voiceBaselineText.add(t);const wrap=n.closest(cfg.transcriptWrapper||'div.rZKhxa00');if(wrap)voiceBaselineText.add(visibleText(wrap));}}}catch(e){}}
   sampleCaption(true);if(cfg.readerDiagnostics===true)sampleParagraphs(true);
   if(document.body&&typeof MutationObserver!=='undefined'){
     textObserver=new MutationObserver(records=>{
       for(const m of records){const n=m.target.nodeType===1?m.target:m.target.parentElement;if(n?.closest(captionSelector+','+roleSelector)){if(captionTimer===null)captionTimer=setTimeout(()=>{captionTimer=null;if(active)sampleCaption();},120);break;}}
     });
     textObserver.observe(document.body,{subtree:true,childList:true,characterData:true});
   }
 }
 function readerDiagnostic(){
   // Only invoked by a local explicit test action, never in the PCM polling response.
   const root=voiceRoot();const safePath=pathOf;
   const unknown=[...document.querySelectorAll('div,p,span')].filter(n=>n.childElementCount===0&&n.getClientRects().length>0&&!n.closest('[contenteditable="true"],textarea,input')&&goodbyes.some(v=>suffix(normalize(visibleText(n)),v))).slice(0,8).map(n=>({path:safePath(n),text:visibleText(n).slice(0,500),paragraph:visibleText(n.closest('p')).slice(0,500),inVoiceOverlay:!!root&&root.contains(n),role:elementRole(n.closest(roleSelector))||'unknown',length:visibleText(n).length,ending:goodbyes.find(v=>suffix(normalize(visibleText(n)),v))})).slice(0,3);
   return {version:'2.0.3',source:lastRead?.source||'Yok',changes:readerChanges,lastAssistant:lastRead?.text||'',lastCaller:callerRead,ageMs:lastRead?Math.round(performance.now()-lastRead.at):null,samples:readerHistory.map(r=>({source:r.source,text:r.text.slice(0,500),ms:Math.round(r.at-readerStartedAt)})),orderDraft:orderDraft.slice(0,1000),splitPrefixAgeMs:splitThanksAt?Math.round(performance.now()-splitThanksAt):null,readerSelectors:cfg.readerSelectors||[],approvedAssistantSelector:cfg.assistantSelector||'',paragraphScope,paragraphSamples:paragraphHistory,unknownFarewell:unknown,closing:endStatus};
 }
 function resetEnd(){endCandidate='';endSeen=0;endCall=false;}
 function farewellArmed(){return active&&cfg.autoEnd&&!!endCandidate&&lastRemoteSpeech>0&&performance.now()-endSeen<=30000&&lastCallerSpeech<endSeen;}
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
   if(now-lastEndProbe<(cfg.domProbeMs||200))return endCall;
   lastEndProbe=now;
   sampleCaption();if(cfg.readerDiagnostics===true)sampleParagraphs();
   const caption={source:document.querySelector(captionSelector)?'Voice':'Yok'};
   for(const event of readerEvents.splice(0)){
     const t=event.t;
     if(now-event.at>12000||event.at<lastCallerSpeech-350)continue;
     const farewell=terminalFarewell(t)||endings.some(v=>suffix(t,v));
     if(/stemmer det[?!.\s]*$/i.test(event.raw)&&event.raw.length>18&&event.raw.length<=1000){orderDraft=event.raw.replace(/stemmer det[?!.\s]*$/i,'').trim();draftAt=now;}
     if(farewell){
       // Transcript may precede or follow audio by seconds. Latch immediately; audio quiet is checked below.
       endCandidate=t;endSeen=event.at;endCall=false;
     }else if(endCandidate&&event.at>=endSeen){
       resetEnd();
     }
     lastCaption=t;
   }
   if(!endCandidate){
     endStatus=lastRead?('Metin: '+lastRead.source+' • '+readerChanges+' değişim • '+lastRead.text.length+' karakter • veda bekleniyor'):(paragraphHistory.length?'Paragraf metni bulundu • konuşmacı doğrulanmadı':caption.source==='Voice'?'Metin alanı var • henüz içerik yakalanmadı':'Kapanış: metin yakalanmadı');
     return false;
   }
   // A blank/removed caption is normal after the assistant stops speaking; keep the candidate.
   // Never close if media frames are no longer arriving: silence is not a broken stream.
   if(now-lastRemoteFrame>1000||now-lastCallerFrame>1000){endCall=false;endStatus='Kapanış: ses akışı bekleniyor';return false;}
   if(now-endSeen>30000){resetEnd();endStatus='Kapanış: süre aşıldı';return false;}
   const quiet=Math.max(0,now-Math.max(lastRemoteSpeech,lastCallerSpeech));
   const stable=Math.max(0,now-endSeen);
   endCall=lastRemoteSpeech>0&&stable>=Math.min(cfg.endStableMs||3000,3000)&&quiet>=3000;
   endStatus=endCall?'Kapanış doğrulandı':'Veda algılandı • sessizlik '+Math.min(3000,Math.floor(quiet))+'/3000'+' ms • metin '+Math.floor(stable)+' ms • ses '+(lastRemoteSpeech>0?'var':'yok');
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
 function emitBinary(b){
   if(standby||!active||!(b instanceof ArrayBuffer)||![960,1920].includes(b.byteLength))return;
   const samples=new Int16Array(b);remotePeak=0;
   for(const v of samples)remotePeak=Math.max(remotePeak,Math.abs(v)/32768);
   if(remotePeak>(cfg.remoteSpeechThreshold||18)/1000){lastRemoteSpeech=performance.now();endCall=false;}
   remoteFrames+=b.byteLength/960;lastRemoteFrame=performance.now();
   try{window.KolPcmV4.postMessage(b);bridgeBatches++;}catch(e){remoteQueueDrops+=b.byteLength/960;bridgeError='Binary TX: '+String(e.name||e);}
 }
 function captureFallback(c,t){
   if(!active||context!==c||remoteTrack!==t||processor)return;
   try{
     remoteSource=c.createMediaStreamSource(new MediaStream([t]));
     processor=c.createScriptProcessor(1024,1,1);
     let f=new Int16Array(480),p=0,ph=0;
     processor.onaudioprocess=e=>{
       if(!active)return;
       const now=performance.now();if(lastDelivery)deliveryGap=Math.max(deliveryGap,now-lastDelivery);lastDelivery=now;
       const a=e.inputBuffer.getChannelData(0),hz=e.inputBuffer.sampleRate||c.sampleRate;
       for(let i=0;i<a.length;i++){ph+=24000;while(ph>=hz){ph-=hz;const v=Math.max(-1,Math.min(1,a[i]));f[p++]=Math.round(v*(v<0?32768:32767));if(p===480){emitBinary(f.buffer);f=new Int16Array(480);p=0;}}}
       e.outputBuffer.getChannelData(0).fill(0);
     };
     silent=c.createGain();silent.gain.value=0;remoteSource.connect(processor);processor.connect(silent);silent.connect(c.destination);
     captureMode='binary-compat';muteRemoteElements();
   }catch(e){disconnectRemote();bridgeError='Compatibility capture: '+String(e.name||e);}
 }
 let workletSkipped=0,staleFrames=0,longTasks=0,longTaskMax=0,longTaskTotal=0,longObserver=null,bridgeBatches=0;
 let workletContext=null,workletPromise=null,workletLoadError='',workletLoadMs=0,renderClockGap=0,renderSeq=0,renderClock=-1,deliveryGap=0,lastDelivery=0,renderDelayMax=0,renderOffset=null;
 function loadWorklet(c){
   if(workletContext===c&&workletPromise)return workletPromise;
   workletContext=c;const started=performance.now();
   workletPromise=(async()=>{
     if(!c.audioWorklet||!window.AudioWorkletNode)throw new Error('AudioWorklet unavailable');
     await c.audioWorklet.addModule('https://chatgpt.com/__kol_local_pcm_v405__/capture.js');
     workletLoadMs=Math.round(performance.now()-started);return true;
   })().catch(e=>{workletLoadMs=Math.round(performance.now()-started);workletLoadError=String(e.name||'Error')+': '+String(e.message||e).slice(0,200);return false;});
   return workletPromise;
 }
 function captureRemote(){
   if(standby||!active||!remoteTrack||remoteTrack.readyState!=='live'||processor||workletLoading)return;
   init();const c=context,t=remoteTrack;if(workletFailed){captureFallback(c,t);return;}workletLoading=true;
   // Limit startup waiting. If the packaged module is blocked or slow, preserve working compatibility mode.
   let timeout;Promise.race([loadWorklet(c),new Promise(resolve=>{timeout=setTimeout(()=>resolve(false),1500);})]).then(ok=>{
     clearTimeout(timeout);
     if(!active||context!==c||remoteTrack!==t||processor)return;
     if(!ok){workletFailed=true;bridgeError='AudioWorklet: '+(workletLoadError||'load timeout')+'; binary compatibility';captureFallback(c,t);return;}
     try{
       remoteSource=c.createMediaStreamSource(new MediaStream([t]));
       let shared=null,indices=null,pcm=null;
       try{
         if(window.crossOriginIsolated===true&&typeof SharedArrayBuffer==='function'){
           shared=new SharedArrayBuffer(16+2*5761);indices=new Int32Array(shared,0,4);pcm=new Int16Array(shared,16);
         }
         processor=new AudioWorkletNode(c,'kol-capture-v405',{processorOptions:{shared}});
       }catch(e){shared=indices=pcm=null;processor=new AudioWorkletNode(c,'kol-capture-v405');}
       renderSeq=0;renderClock=-1;renderOffset=null;
       processor.port.onmessage=e=>{
         const d=e.data;if(!d)return;
         let packet=d.pcm;
         if(d.shared===true&&indices&&pcm){
           let r=Atomics.load(indices,0),w=Atomics.load(indices,1);
           if((w-r+pcm.length)%pcm.length<960)return;
           const out=new Int16Array(960);for(let i=0;i<960;i++){out[i]=pcm[r];r=(r+1)%pcm.length;}Atomics.store(indices,0,r);packet=out.buffer;
         }
         if(!(packet instanceof ArrayBuffer))return;
         const now=performance.now();
         processor.port.postMessage({ack:d.serial});workletSkipped=Math.max(workletSkipped,d.skipped||0);
         if(renderClock>=0&&d.seq-renderSeq===2)renderClockGap=Math.max(renderClockGap,(d.clock-renderClock)*1000/2);
         if(lastDelivery)deliveryGap=Math.max(deliveryGap,now-lastDelivery);
         const offset=now-d.clock*1000;renderOffset=renderOffset===null?offset:Math.min(renderOffset,offset);
         renderDelayMax=Math.max(renderDelayMax,offset-renderOffset);
         lastDelivery=now;renderClock=d.clock;renderSeq=d.seq;
         if((c.currentTime-d.clock)*1000>320){staleFrames+=packet.byteLength/960;return;}
         emitBinary(packet);
       };
       processor.onprocessorerror=()=>{if(!active||context!==c||remoteTrack!==t)return;workletLoadError='processorerror';disconnectRemote();workletFailed=true;captureFallback(c,t);};
       captureMode=shared?'worklet-shared-capture':'worklet-packaged';bridgeError='';
       silent=c.createGain();silent.gain.value=0;remoteSource.connect(processor);processor.connect(silent);silent.connect(c.destination);muteRemoteElements();
     }catch(e){workletLoadError=String(e.name||'Error')+': '+String(e.message||e).slice(0,200);disconnectRemote();workletFailed=true;captureFallback(c,t);}
   }).finally(()=>{workletLoading=false;});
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
     if(context.state==='running'){loadWorklet(context);prepareMicRing();}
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
 function voiceComposerReady(){return !!control([...(cfg.endLabels||[]),'End voice mode','Exit voice mode','Close voice mode','Avslutt stemmemodus','Avslutt samtale','Lukk talemodus','Lukk','Sesli modu kapat'])||!!document.querySelector('[data-testid="avatar-overlay-voice-orb"]')&&[...document.querySelectorAll('textarea,[contenteditable="true"],input')].some(e=>e.getClientRects().length&&/^(skriv|type|yaz)/i.test(e.getAttribute('placeholder')||e.getAttribute('data-placeholder')||e.getAttribute('aria-label')||''));}
 function fastReady(){return active&&!!context&&context.state==="running"&&live()&&!!processor&&!!remoteTrack&&remoteTrack.readyState==="live"&&remoteFrames>0;}
 function status(){
   if(active&&remoteTrack&&!processor&&!workletLoading)captureRemote();
   const micReady=active&&!!context&&context.state==='running'&&live();
   const returnReady=active&&!!processor&&!!remoteTrack&&remoteTrack.readyState==='live'&&remoteFrames>0;
   return {installed:true,prepared:prepared&&context?.state==='running',activated:!!context&&context.state==='running',micReady,returnReady,ready:micReady&&returnReady,requested,packets,peak,remoteFrames,remotePeak,remoteQueueDrops,bridgeError,captureMode,inputDrops,micResyncs,micRate,workletLoadError,workletLoadMs,renderClockGap,renderSeq,deliveryGap,renderDelayMax,workletSkipped,staleFrames,longTasks,longTaskMax,longTaskTotal,bridgeBatches,micMode,micRingDrops,micRingUnder,clicks,endCall:checkEnd(),farewellArmed:farewellArmed(),endStatus,orderDraft};
 }
 let micNode=null,micNodeLoading=false,micNodeFailed=false,micShared=null,micIndices=null,micSharedPcm=null,micSent=0,micAck=0,micRingDrops=0,micRingUnder=0,micMode='buffer-source';
 function prepareMicRing(){
   if(!context||!destination||micNode||micNodeLoading||micNodeFailed)return;
   const c=context;micNodeLoading=true;
   loadWorklet(c).then(ok=>{
     if(context!==c)return;
     if(!ok){micNodeFailed=true;return;}
     try{
       if(window.crossOriginIsolated===true&&typeof SharedArrayBuffer==='function'){micShared=new SharedArrayBuffer(16+2*5761);micIndices=new Int32Array(micShared,0,4);micSharedPcm=new Int16Array(micShared,16);}
       let node;const opts={numberOfInputs:0,numberOfOutputs:1,outputChannelCount:[1],processorOptions:{shared:micShared}};
       try{node=new AudioWorkletNode(c,'kol-mic-ring-v42',opts);}catch(e){if(!micShared)throw e;micShared=micIndices=micSharedPcm=null;node=new AudioWorkletNode(c,'kol-mic-ring-v42',{...opts,processorOptions:{shared:null}});}
       node.port.onmessage=e=>{if(micNode!==node)return;const m=e.data||{};if(Number.isInteger(m.ack))micAck=Math.max(micAck,m.ack);micRingDrops=m.drops||0;micRingUnder=m.under||0;micRate=m.rate||1;};
       node.onprocessorerror=()=>{if(micNode!==node)return;node.disconnect();micNode=null;micNodeFailed=true;micMode='buffer-source-fallback';};
       node.connect(destination);micNode=node;micMode=micShared?'worklet-shared-ring':'worklet-message-ring';
     }catch(e){micNodeFailed=true;micMode='buffer-source-fallback';}
   }).finally(()=>{if(context===c)micNodeLoading=false;});
 }
 function scheduleMic(data){
   if(!active||!context||context.state!=='running'||!live())return;
   if(micNode){
     if(micShared){let write=Atomics.load(micIndices,1),read=Atomics.load(micIndices,0);const free=(read-write-1+micSharedPcm.length)%micSharedPcm.length;if(free<data.length){inputDrops+=data.length/480;return;}for(let i=0;i<data.length;i++){micSharedPcm[write]=data[i];write=(write+1)%micSharedPcm.length;}Atomics.store(micIndices,1,write);}
     else{if(micSent-micAck>=6){inputDrops+=data.length/480;return;}const pcm=data.slice().buffer;micNode.port.postMessage({pcm,serial:++micSent},[pcm]);}
     packets+=data.length/480;return;
   }
   if(!micNodeFailed){prepareMicRing();inputDrops+=data.length/480;return;}
   const now=context.currentTime,lead=Math.max(.14,Math.min(.24,(cfg.micLeadMs||120)/1000));
   if(next<now+.008){next=now+lead;micResyncs++;}
   if(next>now+.75){inputDrops+=data.length/480;return;}
   const buf=context.createBuffer(1,data.length,24000),out=buf.getChannelData(0);
   for(let i=0;i<data.length;i++)out[i]=data[i]/32768;
   const node=context.createBufferSource();node.buffer=buf;node.connect(destination);node.onended=()=>node.disconnect();
   // A constant rate per 40ms block, slow clock tracking, no sharp frame-wise pitch change.
   const desired=Math.max(.997,Math.min(1.003,1+(next-now-lead)*.015));micRate+=(desired-micRate)*.015;
   node.playbackRate.value=micRate;node.start(next);next+=data.length/24000/micRate;packets+=data.length/480;
 }
 function flushMic(){
   if(micTimer!==null){clearTimeout(micTimer);micTimer=null;}
   const data=micPending;micPending=null;if(data)scheduleMic(data);
 }
 function pushBinary(raw){
   if(standby||!active||!context||context.state!=='running'||!live()||!(raw instanceof ArrayBuffer)||![960,1920].includes(raw.byteLength))return;
   if(raw.byteLength===1920){flushMic();const data=new Int16Array(raw);peak=0;for(const v of data)peak=Math.max(peak,Math.abs(v)/32768);lastCallerFrame=performance.now();if(peak>(cfg.callerSpeechThreshold||45)/1000){lastCallerSpeech=lastCallerFrame;endCall=false;}scheduleMic(data);return;}
   const data=new Int16Array(raw);peak=0;
   for(const v of data)peak=Math.max(peak,Math.abs(v)/32768);
   lastCallerFrame=performance.now();if(peak>(cfg.callerSpeechThreshold||45)/1000){lastCallerSpeech=lastCallerFrame;endCall=false;}
   if(micPending){const both=new Int16Array(960);both.set(micPending);both.set(data,480);micPending=null;if(micTimer!==null){clearTimeout(micTimer);micTimer=null;}scheduleMic(both);}
   else{micPending=data;micPendingAt=performance.now();micTimer=setTimeout(flushMic,28);}
 }
 window.KolPcmV4.onmessage=e=>{try{pushBinary(e.data);}catch(err){inputDrops++;bridgeError='Binary RX: '+String(err.name||err);}};
 window.KolPcmV4.postMessage('ready');
 function tryVoice(){
   if(!active||!prepared)return false;
   if(voiceComposerReady()||live()){
     const mute=control([...(cfg.unmuteLabels||[]),'Unmute microphone','Unmute mic','Turn microphone on','Slå på mikrofon','Slå på mikrofonen','Opphev demping','Opphev demping av mikrofon','Aktiver mikrofonen','Mikrofonu aç','Sesi aç'],['voice-unmute-button','unmute-microphone-button']);
     if(mute&&unmuteAttempts<3&&Date.now()-lastUnmute>1200){lastUnmute=Date.now();unmuteAttempts++;mute.click();}
     return false;
   }
   if(clicks>=4||Date.now()-lastClick<1500)return false;
   const b=control([...(cfg.startLabels||[]),'Start voice conversation','Start samtale','Start stemmesamtale','Start voice','Ses modunu başlat'],[...(cfg.voiceStartTestIds||[]),'voice-mode-button','composer-voice-button']);
   if(!b)return false;
   lastClick=Date.now();clicks++;b.click();return true;
 }
 function warmVoice(){
   if(!prepareMic())return false;
   if(!active){standby=true;active=true;clicks=0;lastClick=0;}
   if(!standby)return false;
   return prepared;
 }
 function claimVoice(){
   if(standby){standby=false;active=false;}
   return begin();
 }
 function begin(){
   if(active)return true;
   if(!prepareMic())return false;
   active=true;micPending=null;if(micTimer!==null){clearTimeout(micTimer);micTimer=null;}remoteQueueDrops=0;packets=0;queue=[];
   lastRemoteSpeech=0;lastCallerSpeech=0;lastEndProbe=0;endCandidate='';endSeen=0;endCall=false;lastRemoteFrame=0;lastCallerFrame=0;lastCaption='';lastThanksAt=0;seenCallerSpeech=0;
   startReader();
   try{if(typeof PerformanceObserver!=='undefined'){longObserver=new PerformanceObserver(list=>{for(const x of list.getEntries()){longTasks++;longTaskTotal+=x.duration;longTaskMax=Math.max(longTaskMax,x.duration);}});longObserver.observe({entryTypes:['longtask']});}}catch(e){longObserver=null;}
   captureRemote();
   return true;
 }
  function endVoice(){
   if(!active||!endCall)return false;
   const b=control(cfg.endLabels);if(!b)return false;b.click();return true;
 }

 function stop(){
   if(longObserver){longObserver.disconnect();longObserver=null;}
   if(captionTimer!==null){clearTimeout(captionTimer);captionTimer=null;}
   if(textObserver){textObserver.disconnect();textObserver=null;}
   readerHistory=[];readerEvents=[];lastRead=null;callerRead='';paragraphHistory=[];paragraphKeys=new WeakMap();
   prepared=false;resumePending=false;standby=false;active=false;tracks.forEach(t=>t.stop());tracks=[];
   disconnectRemote();remoteTrack=null;
   if(context&&context.state!=='closed')context.close().catch(()=>{});
   if(micNode)try{micNode.disconnect()}catch(e){};micNode=null;micNodeLoading=false;micNodeFailed=false;micShared=null;micIndices=null;micSharedPcm=null;micSent=micAck=0;context=null;destination=null;next=0;peak=0;
 }
 Object.defineProperty(window,'__kolDigitalMic',{value:Object.freeze({status,prepareMic,fastReady,voiceComposerReady,warmVoice,claimVoice,tryVoice,announceBridge:()=>window.KolPcmV4.postMessage('ready'),begin,stop,endVoice,readerDiagnostic}),configurable:false,writable:false});
 // Browser activation remains a real user interaction. Never simulate system permission consent.
 document.addEventListener('pointerdown',e=>{if(!e.isTrusted)return;try{init();if(context.state==='suspended')context.resume().then(prepareMic).catch(()=>{});else prepareMic();}catch(e){}},{capture:true,passive:true});
})();