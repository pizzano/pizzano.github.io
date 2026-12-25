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
 const texts=Object.fromEntries(Object.keys(TEXTS).filter(key=>key in input).map(key=>[key,normalizeText(key,input[key])]));
 return {smsEnabled:input.smsEnabled===true,emailEnabled:input.emailEnabled===true,smsWebAppUrl,emailWebAppUrl,...texts};
}
// Only changed fields are written, so an unrelated change from another device survives.
function sharedChanges(saved,next){
 return Object.fromEntries(Object.entries(next).filter(([key,value])=>value===null?saved?.[key]!=null:saved?.[key]!==value));
}
function sharedConfig(saved){
 const value=saved&&typeof saved==='object'?saved:{};
 return {sms:value.smsEnabled===true,email:value.emailEnabled===true,smsWebhook:webhookURL(value.smsWebAppUrl),emailWebhook:webhookURL(value.emailWebAppUrl),
  texts:Object.fromEntries(Object.keys(TEXTS).filter(key=>typeof value[key]==='string'&&value[key].trim()).map(key=>[key,value[key]]))};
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
// Message texts. Written here and stored on the order with the pending receipt, so
// a new wording never needs a change in the Apps Script projects. The request to the
// scripts carries no text: only the admin account can write it, in Firebase.
const TEXTS={
 textAccepted:'Hei {navn}! Bestillingen din er bekreftet. Hentetid: {tid}. Følg den: {lenke} KØL Grill & Pizza',
 textReady:'Hei {navn}! Bestillingen din er klar til henting. Ordre {ordre}. KØL Grill & Pizza',
 textTimeout:'Beklager, restauranten rakk ikke å bekrefte bestillingen din. Den er kansellert. Ring oss gjerne. Ordre {ordre}. KØL Grill & Pizza',
 textRejected:'Beklager, vi kan dessverre ikke ta imot bestillingen din. Den er kansellert. Årsak: {grunn}. Ring oss gjerne. Ordre {ordre}. KØL Grill & Pizza'
};
const SUBJECTS={textAccepted:'Bestillingen er bekreftet',textReady:'Bestillingen er klar til henting',textTimeout:'Bestillingen er kansellert',textRejected:'Bestillingen er kansellert'};
const PLACEHOLDERS=['navn','tid','lenke','ordre','grunn'];
const TEXT_LIMIT=400;
// Empty or equal to the standard text is stored as nothing, so later improvements apply.
function normalizeText(key,raw){
 const value=String(raw??'').replace(/\s+/g,' ').trim();
 if(!value||value===TEXTS[key])return null;
 if(value.length>TEXT_LIMIT)throw Error('Meldingen er for lang. Bruk høyst '+TEXT_LIMIT+' tegn.');
 const unknown=[...value.matchAll(/\{([^{}]*)\}/g)].map(match=>match[1]).find(name=>!PLACEHOLDERS.includes(name));
 if(unknown!==undefined)throw Error('Ukjent felt i meldingen: {'+unknown+'}. Bruk bare {'+PLACEHOLDERS.join('}, {')+'}.');
 return value;
}
function oslo(time,options){return new Intl.DateTimeFormat('nb-NO',{timeZone:'Europe/Oslo',...options}).format(new Date(time))}
// Only the time for today, plus the minutes staff chose. Orders for later have none.
function pickupText(order,now){
 const at=Number(order.expectedReadyAt);if(!(at>0))return '';
 const day=time=>oslo(time,{day:'2-digit',month:'2-digit'}).replace(/\.?$/,'.');
 const minutes=Number(order.prepMinutes);
 return (day(at)===day(now)?'':day(at)+' kl. ')+oslo(at,{hour:'2-digit',minute:'2-digit'})+(Number.isInteger(minutes)&&minutes>0?' (om ca. '+minutes+' min)':'');
}
// The order ID in a shorter form; opens the public status on the customer page.
function statusLink(id){const part=String(id).split('_');return 'https://bestill.online/BETA/?o='+Number(part[1]).toString(36)+part[2]}
// Characters outside the SMS alphabet cut each part from 160 to 70 characters.
const SMS_ALPHABET=/^[A-Za-z0-9 \n@£$¥èéùìòÇØøÅåΔ_ΦΓΛΩΠΨΣΘΞÆæßÉ!"#¤%&'()*+,\-./:;<=>?¡ÄÖÑÜ§¿äöñüà]*$/;
function smsParts(text){
 const [one,more]=SMS_ALPHABET.test(text)?[160,153]:[70,67];
 return text.length<=one?1:Math.ceil(text.length/more);
}
function messageText(key,order,config,at,nameLimit=60){
 const template=config.texts?.[key]||TEXTS[key];
 const values={navn:(String(order.name||'').trim().split(/\s+/)[0]||'kunde').slice(0,nameLimit),tid:pickupText(order,at),lenke:statusLink(order.id),
  ordre:'#'+String(order.id).slice(-6).toUpperCase(),grunn:String(order.rejectReason||'').replace(/\s+/g,' ').trim().replace(/[.!?]+$/,'')};
 return template.replace(/\{(\w+)\}/g,(all,name)=>Object.hasOwn(values,name)?values[name]:all);
}
// A long first name is shortened when that keeps the message in one SMS.
function smsText(key,order,config,at){
 const text=messageText(key,order,config,at),over=text.length-160;
 const name=String(order.name||'').trim().split(/\s+/)[0]||'kunde';
 return over>0&&over<name.length-2?messageText(key,order,config,at,name.length-over):text;
}
function orderLines(order){
 return (Array.isArray(order.items)?order.items:[]).map((item,index)=>{
  const qty=Number(item.qty)||0,price=Number(item.unitPrice)||0;
  const choices=(Array.isArray(item.choices)?item.choices:[]).flatMap(group=>(Array.isArray(group.options)?group.options:[]).map(option=>
   String(group.group||'Valg')+': '+(Number(option.count)>1?option.count+' × ':'')+String(option.label||'')));
  const notes=[...(Array.isArray(item.quickNotes)?item.quickNotes:[]),item.comment].filter(Boolean);
  return [qty+' × '+String(item.name||'Produkt')+(item.size?.label?' ('+item.size.label+')':'')+' – '+qty*price+' kr',...choices,
   ...(item.removedIngredients?.length?['Uten: '+item.removedIngredients.join(', ')]:[]),
   ...(notes.length?['Kommentar: '+notes.join(' · ')]:[]),
   ...(order.pizzaBonus?.index===index?['Pizzabonus: -'+Number(order.pizzaBonus.discount||0)+' kr']:[])].join('\n  ');
 }).join('\n\n');
}
function emailText(key,order,config,at){
 const text=messageText(key,order,config,at),number='Ordre #'+String(order.id).slice(-6).toUpperCase();
 return text+(text.includes(number)?'':'\n\n'+number)+
  (key==='textAccepted'?'\n\n'+orderLines(order):'')+
  (key==='textAccepted'||key==='textReady'?'\n\nTotalt: '+Number(order.total||0)+' kr':'');
}
// The script removes the text again when it has taken the job.
function withTexts(event,key,order,config,at,smsKey='sms',emailKey='email'){
 if(event[smsKey].state==='queued')event[smsKey].text=smsText(key,order,config,at);
 if(event[emailKey].state==='queued')Object.assign(event[emailKey],{subject:SUBJECTS[key]+' – KØL Grill & Pizza',text:emailText(key,order,config,at)});
 return event;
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
  return withTexts({eventId,rejectedAt:at,sms:receipt(late?'skipped':waiting('sms')),
   email:receipt(late||!order.email?'skipped':waiting('email'))},order.rejectReason===TIMEOUT_REASON?'textTimeout':'textRejected',order,config,at);
 }
 return withTexts({eventId,acceptedAt:at,print:receipt(config.print?'attempted':'disabled'),
  sms:receipt(waiting('sms')),
  email:receipt(!order.email?'skipped':waiting('email'))},'textAccepted',order,config,at);
}
// The ready message has its own receipts, so the approval receipts stay visible.
const READY_KEYS={sms:'readySms',email:'readyEmail'};
function prepareReady(order,config,eventId,at){
 if(order.status!=='klar'||!at||!eventId)throw Error('Bestillingen må være klar.');
 const waiting=channel=>({state:config.sharedUnknown||config[channel]&&config[channel+'Webhook']?'queued':'disabled',at});
 return withTexts({eventId:order.integrations?.eventId||eventId,readyAt:at,readySms:waiting('sms'),
  readyEmail:order.email?waiting('email'):{state:'skipped',at}},'textReady',order,config,at,'readySms','readyEmail');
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

const api={TEXTS,smsText,emailText,smsParts,statusLink,settings,saveSettings,dropLegacySettings,normalizeConfig,normalizeShared,sharedChanges,sharedConfig,applySharedEvent,webhookURL,prepare,prepareReady,queued,eligible,notifiable,dispatch};
if(typeof module!=='undefined'&&module.exports)module.exports=api;else root.BOApprovalIntegrations=api;
})(typeof globalThis!=='undefined'?globalThis:this);
