// Packaged origin-scoped post-call summary controller. No network APIs, credentials or generic clicks.
(function(){
 'use strict';
 if(window!==window.top||location.origin!=='https://chatgpt.com')return;
 if(window.__kolSummaryTick)return;
 const norm=x=>String(x||'').replace(/\s+/g,' ').trim();
 const shown=e=>!!e&&e.getClientRects().length>0&&getComputedStyle(e).visibility!=='hidden'&&!e.closest('[hidden],[aria-hidden="true"],[inert]');
 const enabled=e=>shown(e)&&!e.disabled&&e.getAttribute('aria-disabled')!=='true';
 const label=e=>norm(e.getAttribute('aria-label')).toLowerCase();
 const buttons=(labels,ids=[])=>[...document.querySelectorAll('button')].filter(e=>enabled(e)&&(labels.map(s=>s.toLowerCase()).includes(label(e))||ids.includes(e.getAttribute('data-testid'))));
 const route=()=>/^\/c\/[a-zA-Z0-9_-]+\/?$/.test(location.pathname)?location.pathname.replace(/\/$/,''):'';
 const role=e=>e.getAttribute('data-message-author-role')||e.getAttribute('data-message-role');
 const messages=()=>[...document.querySelectorAll('[data-message-author-role],[data-message-role]')].filter(e=>shown(e)&&['assistant','user'].includes(role(e))).filter(e=>!e.parentElement?.closest('[data-message-author-role],[data-message-role]'));
 const text=e=>norm(e?.innerText||e?.textContent);
 let state=null;
 function tick(c){
   if(!c||!/^KOL_[a-f0-9]{32}$/.test(c.marker))return {state:'error'};
   if(!state)state={marker:c.marker,phase:'voice',path:'',endClicks:0,lastClick:0,sent:false,last:'',stableAt:0};
   if(state.marker!==c.marker)return {state:'error'};
   if(state.phase==='voice'){
     const b=buttons(c.endLabels);
     if(b.length===1){if(state.endClicks<2&&Date.now()-state.lastClick>1800){state.lastClick=Date.now();state.endClicks++;b[0].click();}return {state:'voice'};}
     if(b.length>1||[...document.querySelectorAll('[data-testid="avatar-overlay-voice-orb"]')].some(shown))return {state:'voice'};
     if(!route()||messages().filter(m=>role(m)==='user'&&text(m).includes(c.callAnchor)).length!==1)return {state:'transcript'};
     state.path=route();state.phase='compose';
     // Once Voice closes, terminate any remaining virtual tracks; no phone PCM is connected.
     try{window.__kolDigitalMic?.stop()}catch(_){}
   }
   if(route()!==state.path)return {state:'error'};
   if(state.phase==='compose'){
     const labels=c.composerLabels.map(s=>s.toLowerCase());
     const candidates=[...document.querySelectorAll('textarea,[contenteditable="true"]')].filter(e=>enabled(e)&&(e.id==='prompt-textarea'||['aria-label','placeholder','data-placeholder'].some(k=>labels.includes(norm(e.getAttribute(k)).toLowerCase()))));
     if(candidates.length!==1)return {state:'compose'};
     const box=candidates[0],value=()=>norm(box instanceof HTMLTextAreaElement?box.value:box.innerText||box.textContent);
     if(!state.wrote){
       if(value())return {state:'error'};
       if(box instanceof HTMLTextAreaElement){Object.getOwnPropertyDescriptor(HTMLTextAreaElement.prototype,'value').set.call(box,c.prompt);box.dispatchEvent(new Event('input',{bubbles:true}));}
       else{box.focus();document.execCommand('insertText',false,c.prompt);}
       if(value()!==norm(c.prompt))return {state:'error'};
       state.wrote=true;
     }
     if(value()!==norm(c.prompt))return {state:'error'};
     const form=box.closest('form');
     const send=buttons(c.sendLabels,c.sendIds);
     let matched=form?send.filter(b=>form.contains(b)):[];
     if(!form){let parent=box.parentElement;for(let i=0;i<5&&parent;i++,parent=parent.parentElement){matched=send.filter(b=>parent.contains(b));if(matched.length)break;}}
     if(matched.length!==1)return {state:'compose'};
     state.phase='reply';state.sent=true;matched[0].click();return {state:'reply'};
   }
   const ms=messages();let at=-1;
   for(let i=0;i<ms.length;i++)if(role(ms[i])==='user'&&text(ms[i]).includes(c.marker)&&text(ms[i]).includes(c.promptAnchor))at=i;
   if(at<0)return {state:'reply'};
   if(!ms.slice(0,at).some(m=>role(m)==='user'&&text(m).includes(c.callAnchor)))return {state:'error'};
   const after=ms.slice(at+1);
   if(after.some(m=>role(m)==='user'))return {state:'error'};
   const responses=after.filter(m=>role(m)==='assistant');
   if(responses.length!==1)return {state:'reply'};
   const raw=String(responses[0].innerText||responses[0].textContent||'').trim();
   const end=c.marker+'_END',begin=c.marker+'_BEGIN';
   if(raw.length>16000)return {state:'error'};
   if(!raw.startsWith(begin)||!raw.endsWith(end))return {state:'reply'};
   if(buttons(c.stopLabels,c.stopIds).length){state.stableAt=0;return {state:'reply'};}
   if(raw!==state.last){state.last=raw;state.stableAt=Date.now();return {state:'reply'};}
   if(!state.stableAt||Date.now()-state.stableAt<c.stableMs)return {state:'reply'};
   const payload=raw.slice(begin.length,-end.length).trim();
   try{JSON.parse(payload)}catch(_){return {state:'error'};}
   return {state:'done',payload};
 }
 Object.defineProperty(window,'__kolSummaryTick',{value:tick,configurable:false,writable:false});
})();