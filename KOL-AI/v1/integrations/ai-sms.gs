/**
 * Standalone Apps Script project, NOT the active DEMO project.
 * Deploy as execute-as-owner Web App. All requests must be HMAC authenticated.
 * Script properties (never in GitHub): AI_SMS_SECRET (64 hex chars),
 * TRACCAR_TOKEN, TEST_PHONE (+47...), AI_SMS_MODE (TEST default or LIVE).
 * Explicitly verify the test recipient and gateway before changing mode to LIVE.
 */
const AI_SMS_URL='https://www.traccar.org/sms/';
function json_(v){return ContentService.createTextOutput(JSON.stringify(v)).setMimeType(ContentService.MimeType.JSON);}
function hex_(a){return a.map(x=>(x&255).toString(16).padStart(2,'0')).join('');}
function equal_(a,b){if(typeof a!=='string'||typeof b!=='string'||a.length!==b.length)return false;let d=0;for(let i=0;i<a.length;i++)d|=a.charCodeAt(i)^b.charCodeAt(i);return d===0;}
function mobile_(s){return typeof s==='string'&&/^\+47[49]\d{7}$/.test(s);}
function doPost(e){
  let lock=null;
  try{
    const p=PropertiesService.getScriptProperties(),secret=p.getProperty('AI_SMS_SECRET')||'',token=p.getProperty('TRACCAR_TOKEN')||'';
    if(!/^[a-f0-9]{64}$/.test(secret)||!token)return json_({state:'not_configured'});
    const raw=e&&e.postData&&e.postData.contents;
    if(typeof raw!=='string'||raw.length>10000)return json_({state:'rejected'});
    const env=JSON.parse(raw);
    if(typeof env.body!=='string'||env.body.length>8000||typeof env.sig!=='string')return json_({state:'rejected'});
    if(!equal_(hex_(Utilities.computeHmacSha256Signature(env.body,secret)),env.sig))return json_({state:'rejected'});
    const q=JSON.parse(env.body);
    if(q.v!==1||!Number.isInteger(q.at)||Math.abs(Date.now()-q.at)>120000||!/^[a-f0-9]{32}$/.test(q.nonce||''))return json_({state:'rejected'});
    const mode=p.getProperty('AI_SMS_MODE')==='LIVE'?'LIVE':'TEST';
    if(q.action==='health')return json_({state:'configured',mode:mode});
    if(!['send','test'].includes(q.action)||!/^[a-f0-9-]{36}$/.test(q.id||''))return json_({state:'rejected'});
    if(q.action==='send'&&mode!=='LIVE')return json_({state:'rejected'});
    const to=q.action==='test'?p.getProperty('TEST_PHONE'):q.to;
    if(!mobile_(to)||!Number.isInteger(q.minutes)||q.minutes<1||q.minutes>99||typeof q.message!=='string'||q.message.length<1||q.message.length>480)return json_({state:'rejected'});
    // The sender holds the lock through reservation and provider call. Do not resend uncertain jobs.
    lock=LockService.getScriptLock();
    if(!lock.tryLock(15000))return json_({state:'busy'});
    const key='AI_SENT_'+q.action+'_'+q.id,previous=p.getProperty(key);
    if(previous)return json_({state:previous==='sending'?'uncertain':previous,duplicate:true});
    const day='AI_DAY_'+Utilities.formatDate(new Date(),'Europe/Oslo','yyyyMMdd');
    const n=Number(p.getProperty(day)||0);
    if(!Number.isInteger(n)||n>=100)return json_({state:'rejected'});
    // Store the reservation durably BEFORE calling Traccar. No plaintext number/message is persisted here.
    p.setProperties({[key]:'sending',[day]:String(n+1)});
    let state='uncertain';
    try{
      const r=UrlFetchApp.fetch(AI_SMS_URL,{method:'post',contentType:'application/json',headers:{Authorization:token},
        payload:JSON.stringify({to:to,message:q.message}),muteHttpExceptions:true,followRedirects:false});
      let v=null;try{v=JSON.parse(r.getContentText());}catch(_){}
      if(r.getResponseCode()>=200&&r.getResponseCode()<300&&v&&Number(v.successCount)>=1&&Number(v.failureCount||0)===0)state='accepted';
      // Non-success is conservatively uncertain; provider could have sent despite an error.
    }catch(_){}
    p.setProperty(key,state);
    return json_({state:state});
  }catch(_){return json_({state:'uncertain'});}
  finally{if(lock&&lock.hasLock())lock.releaseLock();}
}
