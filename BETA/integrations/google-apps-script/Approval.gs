/** BETA SMS only. No timers or email. */
const BETA_CHANNEL='sms',BETA_PROVIDER='Traccar',BETA_SMS_URL='https://www.traccar.org/sms/';
const BETA_DB='https://kol-grill-pizza-1-default-rtdb.firebaseio.com';
const BETA_ORDER_ID=/^ord_[0-9]{13}_[a-f0-9]{12}$/;
const BETA_EVENT_ID=/^[a-f0-9]{8}-[a-f0-9]{4}-4[a-f0-9]{3}-[89ab][a-f0-9]{3}-[a-f0-9]{12}$/i;
const BETA_EVENT_AGE=24*60*60*1000;
function betaProps_(){return PropertiesService.getScriptProperties()}
function betaToken_(props){
 const cached=CacheService.getScriptCache(),key='BETA_AUTH_'+props.getProperty('BETA_SERVICE_UID');
 const saved=cached.get(key);if(saved)return saved;
 const apiKey=props.getProperty('BETA_API_KEY'),email=props.getProperty('BETA_SERVICE_EMAIL'),password=props.getProperty('BETA_SERVICE_PASSWORD'),uid=props.getProperty('BETA_SERVICE_UID');
 if(!apiKey||!email||!password||!uid)throw Error('Service authentication not configured');
 const resp=UrlFetchApp.fetch('https://identitytoolkit.googleapis.com/v1/accounts:signInWithPassword?key='+encodeURIComponent(apiKey),{
  method:'post',contentType:'application/json',payload:JSON.stringify({email,password,returnSecureToken:true}),muteHttpExceptions:true});
 if(resp.getResponseCode()!==200)throw Error('Service authentication failed');
 const data=JSON.parse(resp.getContentText());
 if(data.localId!==uid||!data.idToken)throw Error('Unexpected service account');
 cached.put(key,data.idToken,Math.max(60,Math.min(3000,Number(data.expiresIn)-120||3000)));return data.idToken;
}
// Firebase rejects silent output on conditional (if-match) writes with HTTP 400.
function betaDb_(token,path,method,value,headers){
 const options={method,headers:headers||{},muteHttpExceptions:true};
 if(method==='put'){options.contentType='application/json';options.payload=JSON.stringify(value);}
 return UrlFetchApp.fetch(BETA_DB+'/'+path+'.json?auth='+encodeURIComponent(token),options);
}
// Each message kind has its own order status, timestamp and receipt.
function betaKind_(kind){
 if(kind==='rejected')return {field:'rejectedAt',statuses:['avvist'],receipt:BETA_CHANNEL};
 if(kind==='ready')return {field:'readyAt',statuses:['klar'],receipt:'readySms'};
 return {field:'acceptedAt',statuses:['godkjent','klar'],receipt:BETA_CHANNEL};
}
function betaAllowed_(order,req,props,now){
 const mode=props.getProperty('BETA_MODE'),since=Number(props.getProperty('BETA_ACTIVE_SINCE'));
 const kind=betaKind_(req.kind),at=order?.[kind.field];
 return ['TEST','LIVE'].includes(mode)&&since>0&&order&&order.id===req.orderId&&kind.statuses.includes(order.status)&&
  order.integrations?.eventId===req.eventId&&order.integrations[kind.field]===at&&
  Number.isFinite(at)&&at>=since&&at<=now+10000&&now-at<=BETA_EVENT_AGE&&
  (req.kind==='rejected'||req.kind==='ready'||Number.isFinite(order.expectedReadyAt)&&order.expectedReadyAt>0);
}
function betaPhone_(raw){const number=String(raw||'').replace(/[\s().+-]/g,'').replace(/^0047(?=\d{8}$)/,'').replace(/^47(?=\d{8}$)/,'');return /^[49]\d{7}$/.test(number)?'+47'+number:'';}
// The minutes staff chose. Orders for a later time have none.
function betaMinutes_(order){const n=Number(order.prepMinutes);return Number.isInteger(n)&&n>0&&n<100?' (om ca. '+n+' min)':'';}
// Only the time for today, so the message fits in one SMS.
function betaTime_(order){
 const format=(date,pattern)=>Utilities.formatDate(date,'Europe/Oslo',pattern),at=new Date(order.expectedReadyAt);
 const day=format(at,'dd.MM.');
 return (day===format(new Date(Date.now()),'dd.MM.')?'':day+' kl. ')+format(at,'HH:mm')+betaMinutes_(order);
}
// The order ID in a shorter form. The page shows only the public status, no personal data.
function betaLink_(order){const id=order.id.split('_');return 'https://bestill.online/BETA/?o='+Number(id[1]).toString(36)+id[2];}
// The page never supplies text. The reason is the one the restaurant stored on the order.
function betaRejection_(order){
 const reason=String(order.rejectReason||'').replace(/\s+/g,' ').trim().slice(0,180);
 if(reason==='Ikke bekreftet innen 5 minutter')return 'Beklager, restauranten rakk ikke å bekrefte bestillingen din. Den er kansellert. Ring oss gjerne.';
 return 'Beklager, restauranten kan dessverre ikke ta imot bestillingen din. Den er kansellert.'+(reason?' Årsak: '+reason.replace(/[.!?]+$/,'')+'.':'')+' Ring oss gjerne.';
}
function betaSMS_(order,kind){
 if(kind==='ready')return 'Hei '+String(order.name||'kunde').trim().split(/\s+/)[0].slice(0,30)+'! Bestillingen din er klar til henting. Ordre #'+order.id.slice(-6).toUpperCase()+'. KØL Grill & Pizza';
 if(order.status==='avvist')return betaRejection_(order)+' Ordre #'+order.id.slice(-6).toUpperCase()+'. KØL Grill & Pizza';
 const text='! Bestillingen din er bekreftet. Hentetid: '+betaTime_(order)+'. Følg den: '+betaLink_(order)+' KØL Grill & Pizza';
 // 160 characters is one SMS, so a long first name is shortened.
 return 'Hei '+String(order.name||'kunde').trim().split(/\s+/)[0].slice(0,Math.max(1,Math.min(30,156-text.length)))+text;
}
// The orders page stores the finished text with the pending receipt in Firebase, where
// only the admin account can write it. The request itself can never supply text.
// Without a stored text the standard texts above are used.
function betaText_(value,limit){return typeof value==='string'?value.trim().slice(0,limit):'';}
function betaProvider_(order,props,kind,text){
 const mode=props.getProperty('BETA_MODE');
  const to=betaPhone_(order.phone),token=props.getProperty('TRACCAR_TOKEN');
  if(!to||!token||mode==='TEST'&&to!==betaPhone_(props.getProperty('TEST_PHONE')))return 'failed';
  const response=UrlFetchApp.fetch(BETA_SMS_URL,{method:'post',contentType:'application/json',headers:{Authorization:token},payload:JSON.stringify({to,message:betaText_(text,1000)||betaSMS_(order,kind)}),muteHttpExceptions:true});
  let result={};try{result=JSON.parse(response.getContentText())||{}}catch{}
  if(response.getResponseCode()>=200&&response.getResponseCode()<300&&Number(result.successCount)>=1&&!Number(result.failureCount||0))return 'accepted';
  if(Number(result.failureCount)>0&&Number(result.successCount)===0)return 'failed';
  return 'uncertain';
}
// Claim each channel by ETag before contacting the provider. If a process
// crashes after the claim, it remains attempted. Never resend automatically.
function betaProcessChannel_(token,order,props,kind){
 const channel=betaKind_(kind).receipt;
 if(order.integrations[channel]?.state!=='queued')return 'ignored';
 const path='ORDERS/'+order.id+'/integrations/'+channel;
 const read=betaDb_(token,path,'get',null,{'X-Firebase-ETag':'true'});
 if(read.getResponseCode()!==200)return 'read_failed';
 const headers=read.getAllHeaders(),etag=Object.keys(headers).find(key=>key.toLowerCase()==='etag');
 const receipt=JSON.parse(read.getContentText()||'null');
 if(!etag||receipt?.state!=='queued')return 'already_processed';
 const provider=BETA_PROVIDER;
 const claimed=betaDb_(token,path,'put',{state:'attempted',at:Date.now(),provider},{'if-match':headers[etag]});
 if(![200,204].includes(claimed.getResponseCode())){
  console.log('CLAIM HTTP: '+claimed.getResponseCode());
  console.log('CLAIM RESPONSE: '+claimed.getContentText());
  return 'claim_failed';
 }
 let state='uncertain';
 try{state=betaProvider_(order,props,kind,receipt.text)}catch(error){/* No retry: provider may have accepted. */}
 try{
  const result=betaDb_(token,path,'put',{state,at:Date.now(),provider});
  if(![200,204].includes(result.getResponseCode()))return 'receipt_not_saved';
 }catch(error){return 'receipt_not_saved'}
 return state;
}

function doPost(e) {
  const result = (state, detail = '') => {
    console.log(JSON.stringify({
      channel: BETA_CHANNEL,
      state,
      detail
    }));

    return ContentService
      .createTextOutput(JSON.stringify({ state }))
      .setMimeType(ContentService.MimeType.JSON);
  };

  let req;

  try {
    req = JSON.parse(String(e?.postData?.contents || '{}'));
  } catch {
    return result('invalid', 'Invalid JSON');
  }

  if (!['accepted', 'rejected', 'ready'].includes(req?.kind))
    return result('invalid', 'Invalid kind');

  if (req.channel !== BETA_CHANNEL)
    return result('invalid', 'Invalid channel');

  if (!BETA_ORDER_ID.test(String(req.orderId || '')))
    return result('invalid', 'Invalid order ID format');

  if (!BETA_EVENT_ID.test(String(req.eventId || '')))
    return result('invalid', 'Invalid event ID format');

  try {
    const props = betaProps_();
    const mode = props.getProperty('BETA_MODE');
    const since = Number(props.getProperty('BETA_ACTIVE_SINCE'));

    if (!['TEST', 'LIVE'].includes(mode) || !since)
      return result('off', 'Service configuration invalid');

    const token = betaToken_(props);

    console.log('Firebase authentication OK');

    const read = betaDb_(
      token,
      'ORDERS/' + req.orderId,
      'get'
    );

    console.log('Firebase HTTP: ' + read.getResponseCode());

    if (read.getResponseCode() !== 200)
      return result('not_eligible', 'Firebase read rejected');

    const order = JSON.parse(read.getContentText() || 'null');

    if (!order)
      return result('not_eligible', 'Order not found');

    console.log(JSON.stringify({
      idMatch: order.id === req.orderId,
      kind: req.kind,
      status: order.status,
      eventMatch: order.integrations?.eventId === req.eventId,
      acceptedAt: order.acceptedAt,
      integrationAcceptedAt: order.integrations?.acceptedAt,
      rejectedAt: order.rejectedAt,
      integrationRejectedAt: order.integrations?.rejectedAt,
      readyAt: order.readyAt,
      integrationReadyAt: order.integrations?.readyAt,
      expectedReadyAt: order.expectedReadyAt,
      activeSince: since,
      channelState: order.integrations?.[betaKind_(req.kind).receipt]?.state
    }));

    if (!betaAllowed_(order, req, props, Date.now()))
      return result('not_eligible', 'Order validation failed');

    return result(betaProcessChannel_(token, order, props, req.kind));

  } catch (error) {
    const message = String(error?.message || '');
    const safeErrors = [
      'Service authentication not configured',
      'Service authentication failed',
      'Unexpected service account'
    ];

    return result(
      'error',
      safeErrors.includes(message) ? message : 'Internal service error'
    );
  }
}
