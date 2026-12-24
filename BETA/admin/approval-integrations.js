/* Local settings, approval job preparation and safe webhook dispatch. No polling. */
(function(root){
'use strict';
const KEY='bestillonline-beta-integration-v1';
const defaults={host:'192.168.1.25',scheme:'https',deviceId:'local_printer',print:false,sms:false,email:false,smsWebhook:'',emailWebhook:''};
function webhookURL(raw){
 if(!raw)return '';
 try{const u=new URL(String(raw));return u.protocol==='https:'&&u.hostname==='script.google.com'&&!u.username&&!u.password&&!u.port&&!u.search&&!u.hash&&/^\/macros\/s\/[a-zA-Z0-9_-]+\/exec$/.test(u.pathname)?u.href:''}catch{return ''}
}
function normalizeConfig(input={}){
 const host=String(input.host||defaults.host),ip=host.split('.').map(Number);
 if(!/^\d{1,3}(?:\.\d{1,3}){3}$/.test(host)||ip.some(n=>n>255)||!(ip[0]===10||ip[0]===192&&ip[1]===168||ip[0]===172&&ip[1]>=16&&ip[1]<=31))throw Error('Skriveren må ha en privat LAN-IP.');
 const scheme=String(input.scheme||defaults.scheme),deviceId=String(input.deviceId||defaults.deviceId);
 if(!['https','http'].includes(scheme)||!/^\w[\w-]{0,47}$/.test(deviceId))throw Error('Ugyldige skriverinnstillinger.');
 const smsWebhook=webhookURL(input.smsWebhook),emailWebhook=webhookURL(input.emailWebhook);
 if((input.smsWebhook||input.sms)&&!smsWebhook)throw Error('Legg inn gyldig BETA SMS Web App URL.');
 if((input.emailWebhook||input.email)&&!emailWebhook)throw Error('Legg inn gyldig BETA e-post Web App URL.');
 if(smsWebhook&&smsWebhook===emailWebhook)throw Error('SMS og e-post må bruke separate Web App URL-er.');
 return {host,scheme,deviceId,smsWebhook,emailWebhook,print:input.print===true,sms:input.sms===true,email:input.email===true};
}
function settings(){try{const c=JSON.parse(localStorage.getItem(KEY)||'{}');if(c.webhook&&!c.smsWebhook&&!c.emailWebhook){c.sms=false;c.email=false}return normalizeConfig(c)}catch{return {...defaults}}}
function saveSettings(config){const normalized=normalizeConfig(config);localStorage.setItem(KEY,JSON.stringify(normalized));return normalized;}
function prepare(order,config,eventId,at){
 if(order.status!=='godkjent'||!at||!eventId)throw Error('Godkjenning kreves.');
 const receipt=state=>({state,at});
 return {eventId,acceptedAt:at,print:receipt(config.print?'attempted':'disabled'),
  sms:receipt(config.sms&&config.smsWebhook?'queued':'disabled'),
  email:receipt(!order.email?'skipped':config.email&&config.emailWebhook?'queued':'disabled')};
}
function queued(order){return ['sms','email'].filter(channel=>order.integrations?.[channel]?.state==='queued')}
function eligible(order){return ['godkjent','klar'].includes(order?.status)&&Number(order.acceptedAt)>0}
async function dispatch(order,config,fetcher=root.fetch){
 if(!eligible(order)||!order.integrations?.eventId)return false;
 const channels=queued(order);
 if(!channels.length)return false;
 // Independent endpoints; a transport failure on one cannot prevent the other.
 const results=await Promise.allSettled(channels.map(async channel=>{
  const endpoint=webhookURL(config[channel+'Webhook']);
  if(!endpoint)throw Error('URL mangler: '+channel);
  await fetcher(endpoint,{method:'POST',mode:'no-cors',keepalive:true,headers:{'Content-Type':'text/plain;charset=UTF-8'},
   body:JSON.stringify({orderId:order.id,eventId:order.integrations.eventId,kind:'accepted',channel}),signal:typeof AbortSignal.timeout==='function'?AbortSignal.timeout(12000):undefined});
 }));
 if(results.some(r=>r.status==='rejected'))throw Error('En eller flere varslingsforespørsler ble ikke bekreftet.');
 return true;
}

const api={settings,saveSettings,normalizeConfig,webhookURL,prepare,queued,eligible,dispatch};
if(typeof module!=='undefined'&&module.exports)module.exports=api;else root.BOApprovalIntegrations=api;
})(typeof globalThis!=='undefined'?globalThis:this);
