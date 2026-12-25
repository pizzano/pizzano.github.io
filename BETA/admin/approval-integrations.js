/* Epson settings (this device), shared SMS/e-post settings (Firebase), approval job preparation and safe webhook dispatch. No polling. */
(function(root){
'use strict';
const KEY='bestillonline-beta-integration-v1';
const LEGACY_FIELDS=['sms','email','smsWebhook','emailWebhook','webhook'];
const defaults={host:'192.168.1.25',scheme:'https',deviceId:'local_printer',print:false};
function webhookURL(raw){
 if(!raw)return '';
 try{const u=new URL(String(raw));return u.protocol==='https:'&&u.hostname==='script.google.com'&&!u.username&&!u.password&&!u.port&&!u.search&&!u.hash&&/^\/macros\/s\/[a-zA-Z0-9_-]+\/exec$/.test(u.pathname)?u.href:''}catch{return ''}
}
function normalizeConfig(input={}){
 const host=String(input.host||defaults.host),ip=host.split('.').map(Number);
 if(!/^\d{1,3}(?:\.\d{1,3}){3}$/.test(host)||ip.some(n=>n>255)||!(ip[0]===10||ip[0]===192&&ip[1]===168||ip[0]===172&&ip[1]>=16&&ip[1]<=31))throw Error('Skriveren må ha en privat LAN-IP.');
 const scheme=String(input.scheme||defaults.scheme),deviceId=String(input.deviceId||defaults.deviceId);
 if(!['https','http'].includes(scheme)||!/^\w[\w-]{0,47}$/.test(deviceId))throw Error('Ugyldige skriverinnstillinger.');
 return {host,scheme,deviceId,print:input.print===true};
}
// Epson only. SMS and e-post settings are shared through Firebase /notificationSettings.
function settings(){try{return normalizeConfig(JSON.parse(localStorage.getItem(KEY)||'{}'))}catch{return {...defaults}}}
function saveSettings(config){const normalized=normalizeConfig(config);localStorage.setItem(KEY,JSON.stringify(normalized));return normalized;}
// Remove the retired per-device SMS/e-post values without touching the printer values.
function dropLegacySettings(){
 try{
  const saved=JSON.parse(localStorage.getItem(KEY)||'null');
  if(!saved||typeof saved!=='object'||!LEGACY_FIELDS.some(key=>key in saved))return false;
  for(const key of LEGACY_FIELDS)delete saved[key];
  localStorage.setItem(KEY,JSON.stringify(saved));return true;
 }catch{return false}
}
// Shared record as stored in Firebase; validated before saving.
function normalizeShared(input={}){
 const smsWebAppUrl=webhookURL(input.smsWebAppUrl),emailWebAppUrl=webhookURL(input.emailWebAppUrl);
 if((input.smsWebAppUrl||input.smsEnabled)&&!smsWebAppUrl)throw Error('Legg inn en gyldig SMS Web App URL (https://script.google.com/macros/s/…/exec).');
 if((input.emailWebAppUrl||input.emailEnabled)&&!emailWebAppUrl)throw Error('Legg inn en gyldig e-post Web App URL (https://script.google.com/macros/s/…/exec).');
 if(smsWebAppUrl&&smsWebAppUrl===emailWebAppUrl)throw Error('SMS og e-post må bruke separate Web App URL-er.');
 return {smsEnabled:input.smsEnabled===true,emailEnabled:input.emailEnabled===true,smsWebAppUrl,emailWebAppUrl};
}
// Only changed fields are written, so an unrelated change from another device survives.
function sharedChanges(saved,next){
 return Object.fromEntries(Object.entries(next).filter(([key,value])=>saved?.[key]!==value));
}
function sharedConfig(saved){
 const value=saved&&typeof saved==='object'?saved:{};
 return {sms:value.smsEnabled===true,email:value.emailEnabled===true,smsWebhook:webhookURL(value.smsWebAppUrl),emailWebhook:webhookURL(value.emailWebAppUrl)};
}
// Apply one Firebase REST SSE put/patch payload to the shared record.
function applySharedEvent(saved,payload,patch=false){
 const field=String(payload?.path||'/').split('/').filter(Boolean),data=payload?.data??null;
 if(!field.length&&!patch)return data;
 const next={...(saved&&typeof saved==='object'?saved:{})};
 if(field.length>1)return next;
 const changes=field.length?{[field[0]]:data}:data||{};
 for(const [key,value] of Object.entries(changes)){if(value===null)delete next[key];else next[key]=value}
 return Object.keys(next).length?next:null;
}
const TIMEOUT_REASON='Ikke bekreftet innen 5 minutter';
// A page opened the next day must not send cancellations for long forgotten orders.
const TIMEOUT_NOTICE_AGE=12*60*60*1000;
function prepare(order,config,eventId,at){
 const rejected=order.status==='avvist';
 if(order.status!=='godkjent'&&!rejected||!at||!eventId)throw Error('Godkjenning eller avvisning kreves.');
 const receipt=state=>({state,at});
 // Unknown shared settings must not look switched off: keep the job queued so
 // it can be sent with "Send ventende varsler på nytt". Queued is never sent twice.
 const waiting=channel=>config.sharedUnknown||config[channel]&&config[channel+'Webhook']?'queued':'disabled';
 if(rejected){
  const late=order.rejectReason===TIMEOUT_REASON&&at-Number(order.createdAt)>TIMEOUT_NOTICE_AGE;
  return {eventId,rejectedAt:at,sms:receipt(late?'skipped':waiting('sms')),
   email:receipt(late||!order.email?'skipped':waiting('email'))};
 }
 return {eventId,acceptedAt:at,print:receipt(config.print?'attempted':'disabled'),
  sms:receipt(waiting('sms')),
  email:receipt(!order.email?'skipped':waiting('email'))};
}
// The ready message has its own receipts, so the approval receipts stay visible.
const READY_KEYS={sms:'readySms',email:'readyEmail'};
function prepareReady(order,config,eventId,at){
 if(order.status!=='klar'||!at||!eventId)throw Error('Bestillingen må være klar.');
 const waiting=channel=>({state:config.sharedUnknown||config[channel]&&config[channel+'Webhook']?'queued':'disabled',at});
 return {eventId:order.integrations?.eventId||eventId,readyAt:at,readySms:waiting('sms'),
  readyEmail:order.email?waiting('email'):{state:'skipped',at}};
}
// A late "approved" message makes no sense once the ready message exists.
function jobKind(order){return order.status==='avvist'?'rejected':order.status==='klar'&&order.integrations?.readyAt?'ready':'accepted'}
function queued(order){
 const ready=jobKind(order)==='ready';
 return ['sms','email'].filter(channel=>order.integrations?.[ready?READY_KEYS[channel]:channel]?.state==='queued');
}
function eligible(order){return ['godkjent','klar'].includes(order?.status)&&Number(order.acceptedAt)>0}
// Printing needs an approved order; the customer is also told about a rejection.
function notifiable(order){return eligible(order)||order?.status==='avvist'&&Number(order.rejectedAt)>0}
async function dispatch(order,config,fetcher=root.fetch){
 if(!notifiable(order)||!order.integrations?.eventId)return false;
 const channels=queued(order);
 if(!channels.length)return false;
 // Independent endpoints; a transport failure on one cannot prevent the other.
 const results=await Promise.allSettled(channels.map(async channel=>{
  const endpoint=webhookURL(config[channel+'Webhook']);
  if(!endpoint)throw Error('URL mangler: '+channel);
  await fetcher(endpoint,{method:'POST',mode:'no-cors',keepalive:true,headers:{'Content-Type':'text/plain;charset=UTF-8'},
   body:JSON.stringify({orderId:order.id,eventId:order.integrations.eventId,kind:jobKind(order),channel}),signal:typeof AbortSignal.timeout==='function'?AbortSignal.timeout(12000):undefined});
 }));
 if(results.some(r=>r.status==='rejected'))throw Error('En eller flere varslingsforespørsler ble ikke bekreftet.');
 return true;
}

const api={settings,saveSettings,dropLegacySettings,normalizeConfig,normalizeShared,sharedChanges,sharedConfig,applySharedEvent,webhookURL,prepare,prepareReady,queued,eligible,notifiable,dispatch};
if(typeof module!=='undefined'&&module.exports)module.exports=api;else root.BOApprovalIntegrations=api;
})(typeof globalThis!=='undefined'?globalThis:this);
