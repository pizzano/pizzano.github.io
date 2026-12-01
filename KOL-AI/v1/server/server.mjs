import http from 'node:http';
import {createHash,timingSafeEqual} from 'node:crypto';
import {WebSocket,WebSocketServer} from 'ws';
import {makeRegistry,providerUrl} from './profiles.mjs';
import {liveAdapter} from './live-adapter.mjs';

const env=process.env, token=env.KOL_PHONE_TOKEN||'', apiKey=env.OPENAI_API_KEY||'';
if(!/^[A-Za-z0-9_-]{32,128}$/.test(token)||!apiKey.startsWith('sk-')) throw Error('Set KOL_PHONE_TOKEN and OPENAI_API_KEY on server');
const models=makeRegistry(env), digest=s=>createHash('sha256').update(s).digest();
const expected=digest('Bearer '+token), safetyId=digest('kol-phone:'+token).toString('hex');
const maxCalls=Number(env.KOL_MAX_CALLS||1), maxDuration=Number(env.KOL_MAX_CALL_SECONDS||600);
if(!Number.isInteger(maxCalls)||maxCalls<1||maxCalls>5||!Number.isInteger(maxDuration)||maxDuration<30||maxDuration>600)throw Error('Invalid limits');
let active=0;
const server=http.createServer((req,res)=>{
  res.setHeader('Cache-Control','no-store');
  res.setHeader('Content-Type','application/json');
  if(req.method==='GET'&&req.url==='/health')return res.end(JSON.stringify({ok:true,protocol:1}));
  res.statusCode=404;res.end('{"error":"not_found"}');
});
const wss=new WebSocketServer({noServer:true,maxPayload:256*1024,perMessageDeflate:false});
function deny(socket,status){socket.end('HTTP/1.1 '+status+'\r\nConnection: close\r\nContent-Length: 0\r\n\r\n');}
server.on('upgrade',(req,socket,head)=>{
  let url;try{url=new URL(req.url,'http://local');}catch{return deny(socket,'400 Bad Request');}
  if(url.pathname!=='/v1/phone')return deny(socket,'404 Not Found');
  if(!timingSafeEqual(expected,digest(String(req.headers.authorization||''))))return deny(socket,'401 Unauthorized');
  const model=models.get(url.searchParams.get('model'));
  if(!model)return deny(socket,'400 Bad Request');
  if(active>=maxCalls)return deny(socket,'429 Too Many Requests');
  active++;try{wss.handleUpgrade(req,socket,head,phone=>connect(phone,model));}catch{active--;socket.destroy();}
});
const ALLOWED=new Set(['session.update','response.create','input_audio_buffer.append','conversation.item.create']);
function connect(phone,profile){
  const provider=new WebSocket(providerUrl(profile),{headers:{Authorization:'Bearer '+apiKey,'OpenAI-Safety-Identifier':safetyId},handshakeTimeout:10000,maxPayload:2*1024*1024,perMessageDeflate:false,followRedirects:false});
  let done=false,ready=false,configured=false,queued=null,adapter;
  const send=(socket,e)=>{if(socket.readyState!==WebSocket.OPEN||socket.bufferedAmount>512*1024)throw Error('Backpressure');socket.send(JSON.stringify(e));};
  const toPhone=e=>send(phone,e),toProvider=e=>send(provider,e);
  const deadline=setTimeout(()=>close(),maxDuration*1000);
  const startup=setTimeout(()=>fail('upstream_timeout'),12000);
  function close(){
    if(done)return;done=true;active--;clearTimeout(deadline);clearTimeout(startup);adapter?.close();
    if(profile.adapter==='live'&&provider.readyState===WebSocket.OPEN){
      try{toProvider({type:'session.close'});}catch{}
      const finalizer=setTimeout(()=>provider.terminate(),3000);provider.once('close',()=>clearTimeout(finalizer));
    }else provider.terminate();
    if(phone.readyState===WebSocket.OPEN)phone.close(1000);else phone.terminate();
  }
  function fail(code){
    if(done)return;
    try{toPhone({type:'error',error:{code:String(code).slice(0,100)}});}catch{}
    close();
  }
  if(profile.adapter==='live')adapter=liveAdapter({profile,toPhone,toProvider,fail});
  function deliver(e){if(adapter)adapter.fromPhone(e);else toProvider(e);}
  provider.on('open',()=>{ready=true;if(queued){try{deliver(queued);queued=null;}catch{fail('invalid_session');}}});
  phone.on('message',(data,binary)=>{
    if(done)return;
    try{
      if(binary)throw Error('binary');
      const e=JSON.parse(data.toString());
      if(!e||!ALLOWED.has(e.type))throw Error('event');
      if(e.type==='session.update'){if(configured||!e.session||typeof e.session.instructions!=='string'||e.session.instructions.length>80000)throw Error('config');configured=true;}
      else if(!configured)throw Error('session_required');
      if(e.type==='input_audio_buffer.append'&&(typeof e.audio!=='string'||e.audio.length>8192))throw Error('audio');
      if(!ready){if(queued||e.type!=='session.update')throw Error('not_ready');queued=e;return;}
      deliver(e);
    }catch{fail('invalid_phone_event');}
  });
  provider.on('message',(data,binary)=>{
    if(done){if(profile.adapter==='live')try{if(JSON.parse(data.toString()).type==='session.closed')provider.close();}catch{}return;}
    try{
      if(binary)throw Error('binary');
      const e=JSON.parse(data.toString());
      if(e.type==='session.updated'||e.type==='session.started')clearTimeout(startup);
      if(adapter)adapter.fromProvider(e);else toPhone(e);
    }catch{fail('upstream_protocol_error');}
  });
  provider.on('unexpected-response',(_request,response)=>{response.resume();fail('upstream_http_'+response.statusCode);});
  provider.on('error',()=>fail('upstream_connection_failed'));
  provider.on('close',()=>close());
  phone.on('error',()=>close());phone.on('close',()=>close());
}
server.listen(Number(env.PORT||8080),'0.0.0.0',()=>console.log('KOL web engine ready; no audio or transcript logging'));
