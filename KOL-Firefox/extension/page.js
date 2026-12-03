'use strict';
(()=>{
 if(window!==top||location.origin!=='https://chatgpt.com'||!navigator.mediaDevices||!window.RTCPeerConnection)return;
 const emit=(type,extra={})=>window.postMessage({kol:'page-to-native',type,...extra},location.origin);
 const md=navigator.mediaDevices,original=md.getUserMedia.bind(md),PC=window.RTCPeerConnection;
 let paired=false,worklet='',ctx=null,dest=null,input=null,output=null,source=null,silent=null,remote=null,virtual=null,loading=null,call='',timer=null,promptTimer=null,submitted='',lastReady=false,muted=new Map();
 const visible=e=>e&&e.getClientRects().length&&!e.disabled&&e.getAttribute('aria-disabled')!=='true';
 const voice=()=>[...document.querySelectorAll('button')].some(e=>visible(e)&&/^(end voice|end voice chat|avslutt tale|avslutt talemodus|avslutt talesamtale|sesli sohbeti bitir)$/i.test(e.getAttribute('aria-label')||''));
 function mute(){if(!remote||!call)return;for(const e of document.querySelectorAll('audio,video'))if(e.srcObject?.getAudioTracks?.().includes(remote)){if(!muted.has(e))muted.set(e,e.muted);e.muted=true;}}
 function restore(){for(const [e,v] of muted)e.muted=v;muted.clear();}
 async function prepare(){
   if(!paired||!worklet)throw Error('Eşleştirme gerekli');
   if(input&&ctx?.state==='running')return;
   if(loading)return loading;
   loading=(async()=>{if(!ctx||ctx.state==='closed'){ctx=new AudioContext();dest=ctx.createMediaStreamDestination();}await ctx.resume();if(ctx.state!=='running')throw Error('Voice için ekrana dokun');if(!input){await ctx.audioWorklet.addModule(worklet);input=new AudioWorkletNode(ctx,'kol-input',{numberOfInputs:0,numberOfOutputs:1,outputChannelCount:[1]});input.connect(dest);}})();
   try{await loading;}finally{loading=null;}
 }
 function attach(track){
   if(!paired||!ctx||!input||track.readyState!=='live'||remote===track)return;
   source?.disconnect();output?.disconnect();silent?.disconnect();remote=track;
   source=ctx.createMediaStreamSource(new MediaStream([track]));output=new AudioWorkletNode(ctx,'kol-output');
   output.port.onmessage=e=>{const d=e.data;output?.port.postMessage(d.serial);if(call&&d.pcm instanceof ArrayBuffer)emit('pcm',{data:d.pcm});};
   silent=ctx.createGain();silent.gain.value=0;source.connect(output);output.connect(silent);silent.connect(ctx.destination);output.port.postMessage(!!call);
   track.addEventListener('ended',()=>{if(remote===track){remote=null;report();}},{once:true});report();
 }
 md.getUserMedia=async function(c){
   if(!paired||!c?.audio||c.video)return original(c);
   await prepare();virtual?.stop();virtual=dest.stream.getAudioTracks()[0].clone();return new MediaStream([virtual]);
 };
 window.RTCPeerConnection=new Proxy(PC,{construct(target,args,newTarget){const pc=Reflect.construct(target,args,newTarget);pc.addEventListener('track',e=>{if(e.track.kind==='audio'&&paired)try{attach(e.track);}catch(err){emit('error',{detail:String(err)});}});return pc;}});
 function report(){const ok=!!(paired&&voice()&&virtual?.readyState==='live'&&remote?.readyState==='live'&&output&&ctx?.state==='running');emit('ready',{ready:ok});if(lastReady&&!ok&&call)emit('voice-ended',{id:call});lastReady=ok;if(call)mute();}
 const norm=x=>String(x||'').replace(/\s+/g,' ').trim();
 function sendPrompt(id,text){
   clearTimeout(promptTimer);let retries=0;
   function attempt(){
     if(call!==id||submitted===id||!paired)return;
     if(++retries>40){emit('error',{detail:'Prompt alanı bulunamadı'});return;}
     if(!voice()){promptTimer=setTimeout(attempt,250);return;}
     const boxes=[...document.querySelectorAll('#prompt-textarea,textarea,[contenteditable="true"][role="textbox"],[contenteditable="true"][data-placeholder]')].filter(visible);
     const box=boxes.length===1?boxes[0]:boxes.find(e=>e===document.activeElement);
     if(!box){promptTimer=setTimeout(attempt,250);return;}
     const get=()=>norm(box.value??box.innerText);
     if(get()&&get()!==norm(text)){emit('error',{detail:'Mevcut taslak korundu'});return;}
     if(!get()){if(box instanceof HTMLTextAreaElement){Object.getOwnPropertyDescriptor(HTMLTextAreaElement.prototype,'value').set.call(box,text);box.dispatchEvent(new Event('input',{bubbles:true}));}else{box.focus();document.execCommand('insertText',false,text);}}
     const buttons=[...document.querySelectorAll('button')].filter(e=>visible(e)&&(/^(send|send text|send message|send tekst|send melding|mesaj gönder)$/i.test(e.getAttribute('aria-label')||'')||['send-button','voice-send-button'].includes(e.dataset.testid)));
     const form=box.closest('form');const candidates=form?buttons.filter(b=>form.contains(b)):buttons;
     if(get()===norm(text)&&candidates.length===1){submitted=id;candidates[0].click();emit('prompt',{id,detail:'clicked'});return;}
     promptTimer=setTimeout(attempt,250);
   }attempt();
 }
 function finish(){const had=!!call;call='';clearTimeout(promptTimer);output?.port.postMessage(false);input?.port.postMessage('clear');restore();if(had){const b=[...document.querySelectorAll('button')].find(e=>visible(e)&&/^(end voice|end voice chat|avslutt tale|avslutt talemodus|avslutt talesamtale)$/i.test(e.getAttribute('aria-label')||''));b?.click();}report();}
 window.addEventListener('message',e=>{if(e.source!==window||e.origin!==location.origin||e.data?.kol!=='native-to-page')return;const m=e.data;
   if(m.type==='paired'){paired=true;worklet=m.worklet;clearInterval(timer);timer=setInterval(report,1000);report();}
   else if(m.type==='disconnect'){paired=false;finish();clearInterval(timer);}
   else if(m.type==='start'&&paired&&!call){call=m.id;submitted='';input?.port.postMessage('clear');output?.port.postMessage(true);mute();sendPrompt(call,m.prompt);}
   else if(m.type==='pcm'&&call&&m.data instanceof ArrayBuffer&&m.data.byteLength===960)input?.port.postMessage(m.data,[m.data]);
   else if(m.type==='stop'&&call===m.id)finish();
 });
 document.addEventListener('pointerdown',e=>{if(e.isTrusted&&paired)prepare().catch(err=>emit('error',{detail:String(err)}));},{capture:true,passive:true});
})();