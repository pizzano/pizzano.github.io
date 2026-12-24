/** BETA email only. No timers or SMS. */
const BETA_CHANNEL='email',BETA_PROVIDER='MailApp';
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
function betaDb_(token,path,method,value,headers){
 const options={method,headers:headers||{},muteHttpExceptions:true};
 if(method==='put'){options.contentType='application/json';options.payload=JSON.stringify(value);}
 // Conditional (if-match) writes are sent without print=silent: some responses reject that combination.
 return UrlFetchApp.fetch(BETA_DB+'/'+path+'.json?auth='+encodeURIComponent(token)+(method==='put'&&!options.headers['if-match']?'&print=silent':''),options);
}
function betaAllowed_(order,req,props,now){
 const mode=props.getProperty('BETA_MODE'),since=Number(props.getProperty('BETA_ACTIVE_SINCE'));
 return ['TEST','LIVE'].includes(mode)&&since>0&&order&&order.id===req.orderId&&['godkjent','klar'].includes(order.status)&&
  order.integrations?.eventId===req.eventId&&order.integrations.acceptedAt===order.acceptedAt&&
  Number.isFinite(order.acceptedAt)&&order.acceptedAt>=since&&order.acceptedAt<=now+10000&&now-order.acceptedAt<=BETA_EVENT_AGE&&
  Number.isFinite(order.expectedReadyAt)&&order.expectedReadyAt>0;
}
function betaEmail_(raw){const email=String(raw||'').trim();return email.length<=200&&/^[^\s@,;<>]+@[^\s@,;<>]+\.[^\s@,;<>]+$/.test(email)?email:'';}
function betaTime_(order){return Utilities.formatDate(new Date(order.expectedReadyAt),'Europe/Oslo','dd.MM.yyyy HH:mm');}
function betaMail_(order){
 const rows=(Array.isArray(order.items)?order.items:[]).map((item,index)=>{
  const qty=Number(item.qty)||0,price=Number(item.unitPrice)||0;
  const choices=(Array.isArray(item.choices)?item.choices:[]).flatMap(group=>(Array.isArray(group.options)?group.options:[]).map(opt=>String(group.group||'Valg')+': '+(Number(opt.count)>1?opt.count+' × ':'')+String(opt.label||'')));
  const notes=[...(Array.isArray(item.quickNotes)?item.quickNotes:[]),item.comment].filter(Boolean);
  return qty+' × '+String(item.name||'Produkt')+(item.size?.label?' ('+item.size.label+')':'')+' – '+(qty*price)+' kr'+
   (choices.length?'\n  '+choices.join('\n  '):'')+(item.removedIngredients?.length?'\n  Uten: '+item.removedIngredients.join(', '):'')+
   (notes.length?'\n  Kommentar: '+notes.join(' · '):'')+(order.pizzaBonus?.index===index?'\n  Pizzabonus: -'+Number(order.pizzaBonus.discount||0)+' kr':'');
 }).join('\n\n');
 return 'Hei '+String(order.name||'kunde')+'!\n\nBestillingen din er bekreftet.\nForventet hentetid: '+betaTime_(order)+'\nOrdre #'+order.id.slice(-6).toUpperCase()+'\n\n'+rows+'\n\nTotalt: '+Number(order.total||0)+' kr\n\nKØL Grill & Pizza';
}
function betaProvider_(order,props){
 const mode=props.getProperty('BETA_MODE');
 const email=betaEmail_(order.email);
 if(!email||mode==='TEST'&&email.toLowerCase()!==betaEmail_(props.getProperty('TEST_EMAIL')).toLowerCase())return 'failed';
 if(MailApp.getRemainingDailyQuota()<1)return 'failed';
 MailApp.sendEmail({to:email,subject:'Bestillingen er bekreftet – KØL Grill & Pizza',body:betaMail_(order),name:'KØL Grill & Pizza'});
 return 'accepted';
}
// Claim each channel by ETag before contacting the provider. If a process
// crashes after the claim, it remains attempted. Never resend automatically.
function betaProcessChannel_(token,order,props){
 const channel=BETA_CHANNEL;
 if(order.integrations[channel]?.state!=='queued')return 'ignored';
 const path='ORDERS/'+order.id+'/integrations/'+channel;
 const read=betaDb_(token,path,'get',null,{'X-Firebase-ETag':'true'});
 if(read.getResponseCode()!==200)return 'read_failed';
 const headers=read.getAllHeaders(),etag=Object.keys(headers).find(key=>key.toLowerCase()==='etag');
 const receipt=JSON.parse(read.getContentText()||'null');
 if(!etag||receipt?.state!=='queued')return 'already_processed';
 const provider=BETA_PROVIDER;
 const claimed=betaDb_(token,path,'put',{state:'attempted',at:Date.now(),provider},{'if-match':headers[etag]});
 if(![200,204].includes(claimed.getResponseCode()))return 'claim_failed';
 let state='uncertain';
 try{state=betaProvider_(order,props)}catch(error){/* No retry: provider may have accepted. */}
 try{
  const result=betaDb_(token,path,'put',{state,at:Date.now(),provider});
  if(![200,204].includes(result.getResponseCode()))return 'receipt_not_saved';
 }catch(error){return 'receipt_not_saved'}
 return state;
}
function doPost(e){
 const result=state=>ContentService.createTextOutput(JSON.stringify({state})).setMimeType(ContentService.MimeType.JSON);
 let req;
 try{req=JSON.parse(String(e?.postData?.contents||'{}'))}catch{return result('invalid')}
 if(req?.kind!=='accepted'||req.channel!==BETA_CHANNEL||!BETA_ORDER_ID.test(String(req.orderId||''))||!BETA_EVENT_ID.test(String(req.eventId||'')))return result('invalid');
 try{
  const props=betaProps_();
  if(!['TEST','LIVE'].includes(props.getProperty('BETA_MODE'))||!Number(props.getProperty('BETA_ACTIVE_SINCE')))return result('off');
  const token=betaToken_(props);
  const read=betaDb_(token,'ORDERS/'+req.orderId,'get');
  if(read.getResponseCode()!==200)return result('not_eligible');
  const order=JSON.parse(read.getContentText()||'null');
  if(!betaAllowed_(order,req,props,Date.now()))return result('not_eligible');
  return result(betaProcessChannel_(token,order,props));
 }catch(error){return result('error')}
}
