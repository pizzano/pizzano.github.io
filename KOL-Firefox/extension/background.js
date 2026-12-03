'use strict';
let owner=null, socket=null, retry=null, enabled=false;
function close(){clearTimeout(retry);retry=null;const w=socket;socket=null;if(w)w.close();try{owner?.postMessage({type:'disconnect'});}catch{}}
async function connect(p){
 if(owner!==p)return;
 const {token}=await browser.storage.local.get('token');
 if(owner!==p||!token)return;
 close();const w=new WebSocket('ws://127.0.0.1:18765/');socket=w;w.binaryType='arraybuffer';
 w.onopen=()=>{if(socket===w)w.send(JSON.stringify({type:'pair',token}));};
 w.onmessage=e=>{if(socket!==w||owner!==p)return;try{p.postMessage(e.data instanceof ArrayBuffer?{type:'pcm',data:e.data}:JSON.parse(e.data));}catch{w.close();}};
 w.onclose=()=>{if(socket!==w)return;socket=null;try{p.postMessage({type:'disconnect'});}catch{}retry=setTimeout(()=>connect(p),1500);};
 w.onerror=()=>w.close();
}
browser.runtime.onConnect.addListener(p=>{
 if(p.name!=='kol-voice'||!p.sender?.url?.startsWith('https://chatgpt.com/')||p.sender.frameId!==0){p.disconnect();return;}
 if(owner){p.disconnect();return;}owner=p;connect(p);
 p.onMessage.addListener(m=>{const w=socket;if(owner!==p||w?.readyState!==WebSocket.OPEN)return;
 if(m.type==='pcm'){if(m.data instanceof ArrayBuffer&&m.data.byteLength===960&&w.bufferedAmount<9600)w.send(m.data);}
 else if(['ready','prompt','voice-ended','error'].includes(m.type))w.send(JSON.stringify({type:m.type,ready:m.ready===true,id:typeof m.id==='string'?m.id.slice(0,64):'',detail:String(m.detail||'').slice(0,150)}));
 });
 p.onDisconnect.addListener(()=>{if(owner===p){close();owner=null;}});
});
browser.storage.onChanged.addListener((changes,area)=>{if(area==='local'&&changes.token){close();if(owner&&changes.token.newValue)connect(owner);}});
