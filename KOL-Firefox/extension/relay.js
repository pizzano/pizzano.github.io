'use strict';
const p=browser.runtime.connect({name:'kol-voice'});
const send=m=>window.postMessage({kol:'native-to-page',...m},location.origin);
p.onMessage.addListener(m=>send(m.type==='paired'?{...m,worklet:browser.runtime.getURL('pcm-worklet.js')}:m));
p.onDisconnect.addListener(()=>send({type:'disconnect'}));
window.addEventListener('message',e=>{if(e.source!==window||e.origin!==location.origin||e.data?.kol!=='page-to-native')return;
 const m=e.data;if(['ready','prompt','voice-ended','error'].includes(m.type)||(m.type==='pcm'&&m.data instanceof ArrayBuffer&&m.data.byteLength===960)){try{p.postMessage(m);}catch{}}});
