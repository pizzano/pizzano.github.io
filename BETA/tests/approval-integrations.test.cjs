const test=require('node:test'),assert=require('node:assert/strict'),fs=require('node:fs'),path=require('node:path'),vm=require('node:vm');
const integration=require('../admin/approval-integrations.js'),epson=require('../admin/epson.js');
const endpoint='https://script.google.com/macros/s/test_sms/exec',emailEndpoint='https://script.google.com/macros/s/test_email/exec',eventId='01234567-89ab-4def-8abc-0123456789ab';
const order={id:'ord_1798110000000_aabbccddeeff',status:'godkjent',acceptedAt:1798110000000,expectedReadyAt:1798111200000,
 name:'Testkunde',phone:'+4740000000',email:'test@example.invalid',pickup:{mode:'asap'},prepMinutes:20,total:458,
 pizzaBonus:{index:0,discount:250},items:[{name:'Pizza',qty:2,unitPrice:354,size:{label:'Stor'},choices:[{group:'Saus',options:[{label:'Hvitløkssaus',count:2,price:30}]}],removedIngredients:['Løk'],quickNotes:['Uten salt'],comment:'Ekstra sprø'}]};
const shared={smsEnabled:true,emailEnabled:true,smsWebAppUrl:endpoint,emailWebAppUrl:emailEndpoint};
const config={...integration.normalizeConfig({host:'192.168.1.25',scheme:'https',deviceId:'local_printer',print:true}),...integration.sharedConfig(shared)};
test('approval job includes independent channels; no email is skipped; disabled channels stay disabled',()=>{
 assert.deepEqual(Object.keys(integration.prepare(order,config,eventId,order.acceptedAt)).sort(),['acceptedAt','email','eventId','print','sms']);
 const event=integration.prepare(order,config,eventId,order.acceptedAt);
 assert.equal(event.print.state,'attempted');assert.equal(event.sms.state,'queued');assert.equal(event.email.state,'queued');
 assert.equal(integration.prepare({...order,email:''},config,eventId,order.acceptedAt).email.state,'skipped');
 assert.equal(integration.prepare(order,{...config,print:false,sms:false},eventId,order.acceptedAt).print.state,'disabled');
 assert.throws(()=>integration.prepare({...order,status:'mottatt'},config,eventId,order.acceptedAt));
});
test('only private LAN printer and known Apps Script HTTPS endpoints accepted',()=>{
 assert.throws(()=>integration.normalizeConfig({...config,host:'8.8.8.8'}));
 assert.throws(()=>integration.normalizeShared({...shared,smsWebAppUrl:'https://example.com/exec'}));
 assert.throws(()=>integration.normalizeShared({...shared,emailWebAppUrl:'https://script.google.com/macros/s/test/exec?x=1'}));
});
test('webhook sends only ID and approval nonce after approval, never personal data or print job',async()=>{
 const events=integration.prepare(order,config,eventId,order.acceptedAt),calls=[];
 const fetcher=async(url,options)=>{calls.push({url,options});return {type:'opaque'}};
 assert.equal(await integration.dispatch({...order,integrations:events},config,fetcher),true);
 assert.deepEqual(JSON.parse(calls[0].options.body),{orderId:order.id,eventId,kind:'accepted',channel:'sms'});
 assert.deepEqual(JSON.parse(calls[1].options.body),{orderId:order.id,eventId,kind:'accepted',channel:'email'});
 assert.deepEqual(calls.map(x=>x.url),[endpoint,emailEndpoint]);
 assert.equal(await integration.dispatch({...order,status:'mottatt',integrations:events},config,fetcher),false);
 assert.equal(await integration.dispatch({...order,integrations:{...events,sms:{state:'accepted'},email:{state:'attempted'}}},config,fetcher),false);
 assert.equal(calls.length,2);
});
test('Epson adapter preserves BETA order qty, extras, removal, notes, real total and bonus; rejects unapproved',()=>{
 const ticket=epson.adaptBetaOrder(order);assert.equal(ticket.lines[0].quantity,2);assert.equal(ticket.lines[0].price,708);
 assert.equal(ticket.lines[0].optionDetails[0].label,'2 × Hvitløkssaus');assert.equal(ticket.lines[0].removedIngredients[0],'Løk');
 assert.match(ticket.lines[0].comment,/Uten salt.*Ekstra sprø/);assert.equal(ticket.total,458);assert.equal(ticket.discount,250);assert.equal(ticket.lines[0].loyaltyFree,true);
 assert.throws(()=>epson.adaptBetaOrder({...order,status:'mottatt'}));
});
const gas=Object.fromEntries([['sms','Approval.gs'],['email','email/Code.gs']].map(([ch,file])=>[ch,fs.readFileSync(path.join(__dirname,'../integrations/google-apps-script',file),'utf8')]));
function gateway(source=order){
 const order=source,kind=order.readyAt?'ready':order.status==='avvist'?'rejected':'accepted',at=order.readyAt||order.acceptedAt||order.rejectedAt;
 const events=kind==='ready'?{...order.integrations,...integration.prepareReady(order,config,eventId,at)}:integration.prepare(order,config,eventId,at),record=JSON.parse(JSON.stringify({...order,integrations:events}));
 const values={BETA_MODE:'TEST',BETA_ACTIVE_SINCE:String(at-1),TEST_PHONE:order.phone,TEST_EMAIL:order.email,TRACCAR_TOKEN:'fake'};
 const calls=[],texts=[],htmls=[];let version=0,failSMS=false,loseReceipt=false;
 const response=(code,body,headers={})=>({getResponseCode:()=>code,getContentText:()=>JSON.stringify(body),getAllHeaders:()=>headers});
 const context={console,Date:class extends Date{static now(){return at+1000}},PropertiesService:{getScriptProperties:()=>({getProperty:key=>values[key]||''})},
 CacheService:{getScriptCache:()=>({get:()=> 'dummy-token'})},Utilities:{formatDate:(date,zone,pattern)=>{
  const part=Object.fromEntries(new Intl.DateTimeFormat('en-GB',{timeZone:zone,day:'2-digit',month:'2-digit',year:'numeric',hour:'2-digit',minute:'2-digit',hourCycle:'h23'}).formatToParts(new Date(+date)).map(p=>[p.type,p.value]));
  return pattern.replace('dd',part.day).replace('MM',part.month).replace('yyyy',part.year).replace('HH',part.hour).replace('mm',part.minute)}},
 ContentService:{MimeType:{JSON:'json'},createTextOutput:text=>({setMimeType:()=>JSON.parse(text)})},
 MailApp:{getRemainingDailyQuota:()=>10,sendEmail:mail=>{calls.push('email');htmls.push(mail.htmlBody);texts.push(mail.subject+'\n'+mail.body)}},
 UrlFetchApp:{fetch:(url,options)=>{
  if(url==='https://www.traccar.org/sms/'){calls.push('sms');texts.push(JSON.parse(options.payload).message);if(failSMS)throw Error('timeout after submit');return response(200,{successCount:1,failureCount:0})}
  const match=url.match(/ORDERS\/[^/]+\/integrations\/(sms|email|readySms|readyEmail)\.json/);
  if(!match)return response(200,record);
  const channel=match[1];
  if(options.method==='get')return response(200,record.integrations[channel],{ETag:'"'+version+'"'});
  // Firebase rejects print=silent combined with a conditional (if-match) write.
  if(options.headers['if-match']&&/[?&]print=silent/.test(url))return response(400,{error:'print=silent with if-match'});
  const value=JSON.parse(options.payload);
  if(value.state==='attempted'&&(options.headers['if-match']!=='"'+version+'"'||record.integrations[channel].state!=='queued'))return response(412,null);
  if(loseReceipt&&value.state!=='attempted')return response(500,null);
  record.integrations[channel]=value;version++;return response(204,null);
 }}};
 const api=Object.fromEntries(['sms','email'].map(ch=>[ch,vm.runInNewContext(gas[ch]+';({doPost})',{...context})]));
 const send=(channel,nonce=eventId,declaredChannel=channel)=>api[channel].doPost({postData:{contents:JSON.stringify({orderId:order.id,eventId:nonce,kind,channel:declaredChannel})}});
 const fire=(nonce=eventId)=>{const a=send('sms',nonce),b=send('email',nonce);return {state:a.state,sms:a,email:b}};
 return {send,fire,record,calls,texts,htmls,fail:()=>{failSMS=true},lose:()=>{loseReceipt=true},values,api};
}
test('Apps Script verifies capability and accepts each channel once even on duplicate webhook',()=>{
 const g=gateway();assert.equal(g.fire('11234567-89ab-4def-8abc-0123456789ab').state,'not_eligible');
 assert.equal(g.calls.length,0);g.fire();g.fire();assert.deepEqual(g.calls,['sms','email']);assert.equal(g.record.integrations.email.state,'accepted');
});
test('SMS failure does not block e-mail, uncertain SMS is not automatically resent',()=>{
 const g=gateway();g.fail();g.fire();g.fire();assert.deepEqual(g.calls,['sms','email']);assert.equal(g.record.integrations.sms.state,'uncertain');assert.equal(g.record.integrations.email.state,'accepted');
});
test('lost provider receipt leaves attempted; repeated webhook never sends duplicate',()=>{
 const g=gateway();g.lose();g.fire();g.fire();assert.deepEqual(g.calls,['sms','email']);assert.equal(g.record.integrations.sms.state,'attempted');
});
test('TEST mode restricts recipient and LIVE must be explicitly enabled',()=>{
 const g=gateway();g.values.TEST_PHONE='+4741111111';g.fire();assert.deepEqual(g.calls,['email']);assert.equal(g.record.integrations.sms.state,'failed');
 const off=gateway();off.values.BETA_MODE='OFF';assert.equal(off.fire().state,'off');assert.equal(off.calls.length,0);
});
test('separate SMS and email endpoints reject wrong channel; no timers or opposite provider',()=>{
 const g=gateway();assert.equal(g.send('sms',eventId,'email').state,'invalid');assert.equal(g.send('email',eventId,'sms').state,'invalid');
 assert.equal(g.calls.length,0);
 assert.doesNotMatch(gas.sms,/MailApp|ScriptApp|pollOrders/);
 assert.doesNotMatch(gas.email,/Traccar|TRACCAR|ScriptApp|pollOrders/);
 g.send('email');assert.deepEqual(g.calls,['email']);g.send('sms');assert.deepEqual(g.calls,['email','sms']);
});
test('transport failure on SMS does not block email endpoint',async()=>{
 const calls=[],events=integration.prepare(order,config,eventId,order.acceptedAt);
 await assert.rejects(integration.dispatch({...order,integrations:events},config,async url=>{calls.push(url);if(url===endpoint)throw Error('offline');}));
 assert.deepEqual(calls,[endpoint,emailEndpoint]);
 assert.throws(()=>integration.normalizeShared({...shared,emailWebAppUrl:endpoint}));
});
test('Firebase rule reference restricts integration service and disallows anonymous preseed',()=>{
 const r=JSON.parse(fs.readFileSync(path.join(__dirname,'../database.rules.json'),'utf8')).rules;
 const o=r.ORDERS.$orderId;
 assert.equal(o.integrations['.validate'],'data.parent().exists()');
 assert.ok(o.integrations.$channel['.write'].includes('$channel.matches(/^(sms|email|readySms|readyEmail)$/)'));
 assert.match(o['.read'],/integrationServices/);assert.equal(r.ORDERS['.read'],undefined);
});
test('Epson copy uses one ePOS SOAP request, 576-dot image and copy label; no webhook/DB writes',async()=>{
 const restore={document:global.document,window:global.window,fetch:global.fetch,DOMParser:global.DOMParser,localStorage:global.localStorage};
 const texts=[],requests=[];
 const canvas=()=>{const c={width:0,height:0};
  const ctx={canvas:c,fillRect(){},strokeRect(){},save(){},restore(){},setLineDash(){},beginPath(){},moveTo(){},lineTo(){},stroke(){},arc(){},drawImage(){},
   measureText(text){return {width:String(text).length*12}},fillText(text){texts.push(text)},getImageData(x,y,w,h){return {data:new Uint8ClampedArray(w*h*4)}}};
  c.getContext=()=>ctx;return c;
 };
 global.document={fonts:{ready:Promise.resolve()},createElement:canvas};
 global.window={setTimeout,clearTimeout};global.localStorage={getItem:()=>null};
 global.DOMParser=class{parseFromString(){return {querySelector:()=>null,getElementsByTagNameNS:()=>[{getAttribute:key=>key==='success'?'true':''}]}}};
 global.fetch=async(url,options)=>{requests.push({url,options});return {ok:true,text:async()=>'<response success="true"/>'}};
 try{await epson.print(order,{reprint:true});
  assert.equal(requests.length,1);assert.match(requests[0].url,/192\.168\.1\.25\/cgi-bin\/epos\/service\.cgi/);
  assert.match(requests[0].options.body,/<image width="576"/);
  assert.match(requests[0].options.body,/<cut type="feed"\/>/);
  assert.ok(texts.includes('KOPI / NY UTSKRIFT'));
 }finally{for(const [k,v] of Object.entries(restore)){if(v===undefined)delete global[k];else global[k]=v;}}
});

test('SMS and e-post settings are never read from or saved to localStorage; Epson values survive',()=>{
 const before=global.localStorage,store={'bestillonline-beta-integration-v1':JSON.stringify({host:'10.0.0.7',scheme:'http',deviceId:'kitchen',print:true,sms:true,email:true,smsWebhook:endpoint,emailWebhook:emailEndpoint})};
 global.localStorage={getItem:key=>store[key]??null,setItem:(key,value)=>{store[key]=value}};
 try{
  const epsonOnly={host:'10.0.0.7',scheme:'http',deviceId:'kitchen',print:true};
  assert.deepEqual(integration.settings(),epsonOnly);
  assert.equal(integration.dropLegacySettings(),true);assert.equal(integration.dropLegacySettings(),false);
  assert.deepEqual(JSON.parse(Object.values(store)[0]),epsonOnly);
  integration.saveSettings({...epsonOnly,host:'10.0.0.8',sms:true,smsWebhook:endpoint});
  assert.deepEqual(JSON.parse(Object.values(store)[0]),{...epsonOnly,host:'10.0.0.8'});
 }finally{if(before===undefined)delete global.localStorage;else global.localStorage=before}
});
test('shared settings follow SSE put and patch, write only changes, and never look off while unknown',()=>{
 let value=integration.applySharedEvent(null,{path:'/',data:shared});assert.deepEqual(value,shared);
 value=integration.applySharedEvent(value,{path:'/smsEnabled',data:false});assert.equal(value.smsEnabled,false);assert.equal(value.smsWebAppUrl,endpoint);
 value=integration.applySharedEvent(value,{path:'/',data:{smsEnabled:true,emailEnabled:false}},true);assert.equal(value.smsEnabled,true);assert.equal(value.emailWebAppUrl,emailEndpoint);
 assert.deepEqual(integration.sharedChanges(value,{...shared,emailEnabled:true}),{emailEnabled:true});
 assert.deepEqual(integration.sharedChanges(shared,shared),{});
 assert.equal(integration.applySharedEvent(value,{path:'/',data:null}),null);
 const off={print:false,...integration.sharedConfig(null)};
 assert.equal(integration.prepare(order,off,eventId,1).sms.state,'disabled');
 const unknown=integration.prepare(order,{...off,sharedUnknown:true},eventId,1);
 assert.equal(unknown.sms.state,'queued');assert.equal(unknown.email.state,'queued');
 assert.throws(()=>integration.normalizeShared({smsEnabled:true}));
});

const rejectedOrder={...order,status:'avvist',acceptedAt:undefined,expectedReadyAt:undefined,createdAt:1798110000000,rejectedAt:1798110300000,rejectReason:'Ikke bekreftet innen 5 minutter'};
test('rejection notifies once by SMS and e-mail, without printing, and separates timeout from staff reasons',async()=>{
 const g=gateway(rejectedOrder);g.fire();g.fire();assert.deepEqual(g.calls,['sms','email']);
 assert.equal(g.record.integrations.print,undefined);assert.equal(g.record.integrations.sms.state,'accepted');
 for(const text of g.texts)assert.match(text,/rakk ikke å bekrefte bestillingen din\. Den er kansellert\. Ring oss gjerne\./);
 assert.match(g.texts[1],/^Bestillingen er kansellert/);
 const staff=gateway({...rejectedOrder,rejectReason:'Utsolgt for\nkebab.'});staff.fire();
 for(const text of staff.texts){assert.match(text,/Årsak: Utsolgt for kebab\. Ring oss gjerne\./);assert.doesNotMatch(text,/rakk ikke/)}
 const calls=[];await integration.dispatch({...rejectedOrder,integrations:integration.prepare(rejectedOrder,config,eventId,rejectedOrder.rejectedAt)},config,async(url,o)=>{calls.push(JSON.parse(o.body))});
 assert.deepEqual(calls.map(c=>Object.keys(c).sort().join()+':'+c.kind),Array(2).fill('channel,eventId,kind,orderId:rejected'));
 assert.equal(integration.eligible(rejectedOrder),false);
});
test('a wrong kind is refused, and a long overdue timeout sends nothing',()=>{
 const g=gateway();const body=channel=>({postData:{contents:JSON.stringify({orderId:order.id,eventId,kind:'rejected',channel})}});
 assert.equal(g.api.sms.doPost(body('sms')).state,'not_eligible');assert.equal(g.calls.length,0);
 const late=integration.prepare({...rejectedOrder,createdAt:rejectedOrder.rejectedAt-13*3600000},config,eventId,rejectedOrder.rejectedAt);
 assert.equal(late.sms.state,'skipped');assert.equal(late.email.state,'skipped');
 const staff=integration.prepare({...rejectedOrder,rejectReason:'Utsolgt',createdAt:rejectedOrder.rejectedAt-13*3600000},config,eventId,rejectedOrder.rejectedAt);
 assert.equal(staff.sms.state,'queued');
});

const readyOrder={...order,status:'klar',readyAt:1798110900000,integrations:{eventId,acceptedAt:order.acceptedAt,print:{state:'accepted',at:1},sms:{state:'accepted',at:1},email:{state:'queued',at:1}}};
test('ready order sends its own SMS and e-mail once and keeps the approval receipts',async()=>{
 const g=gateway(readyOrder);g.fire();g.fire();assert.deepEqual(g.calls,['sms','email']);
 const r=g.record.integrations;assert.equal(r.readySms.state,'accepted');assert.equal(r.readyEmail.state,'accepted');
 assert.equal(r.sms.at,1);assert.equal(r.email.state,'queued');
 for(const text of g.texts)assert.match(text,/Bestillingen din er klar til henting\./);
 assert.match(g.texts[1],/^Bestillingen er klar til henting/);
 const job=integration.prepareReady(readyOrder,config,'other',readyOrder.readyAt),calls=[];
 assert.equal(job.eventId,eventId);assert.equal(integration.prepareReady({...readyOrder,email:''},config,'x',1).readyEmail.state,'skipped');
 assert.throws(()=>integration.prepareReady(order,config,eventId,1));
 await integration.dispatch({...readyOrder,integrations:{...readyOrder.integrations,...job}},config,async(url,o)=>{calls.push([url,JSON.parse(o.body)])});
 assert.deepEqual(calls,[[endpoint,{orderId:order.id,eventId,kind:'ready',channel:'sms'}],[emailEndpoint,{orderId:order.id,eventId,kind:'ready',channel:'email'}]]);
});
test('an order that turned ready by itself refuses the ready message',()=>{
 const g=gateway(readyOrder);delete g.record.integrations.readyAt;assert.equal(g.fire().state,'not_eligible');assert.equal(g.calls.length,0);
});

const link='https://bestill.online/BETA/?o='+(1798110000000).toString(36)+'aabbccddeeff';
test('approval message gives the chosen minutes and a status link; a pre-order gives day and time',()=>{
 for(const stored of [true,false]){
  // With the text from the page, and with the script's own text for an older open page.
  const prepared=source=>{const g=gateway(source);if(!stored)for(const ch of ['sms','email']){delete g.record.integrations[ch].text;delete g.record.integrations[ch].subject}g.fire();return g.texts};
  const now=prepared(order);
  assert.equal(now[0],'Hei Testkunde! Bestillingen din er bekreftet. Hentetid: 12:20 (om ca. 20 min). Følg den: '+link+' KØL Grill & Pizza');
  assert.match(now[1],/^Bestillingen er bekreftet – KØL Grill & Pizza\n/);assert.match(now[1],/20 min/);assert.ok(now[1].includes(link));
  assert.match(now[1],/2 × Pizza \(Stor\) – 708 kr\n  Saus: 2 × Hvitløkssaus\n  Uten: Løk\n  Kommentar: Uten salt · Ekstra sprø\n  Pizzabonus: -250 kr\n\nTotalt: 458 kr/);
  const later=prepared({...order,name:'Maximilianalexanderson Berg',prepMinutes:undefined,expectedReadyAt:order.acceptedAt+26*3600000,pickup:{mode:'scheduled'}});
  assert.match(later[0],/Hentetid: 25\.12\. kl\. 14:00\. Følg den: https:/);
  for(const text of later)assert.doesNotMatch(text,/ min/);
  for(const text of [now[0],later[0]])assert.ok(text.length<=160,String(text.length));
 }
});
test('staff texts are stored with the job, sent unchanged and removed from the order afterwards',()=>{
 const texts=integration.normalizeShared({...shared,textAccepted:'  Takk {navn}!  Hent {tid} ',textReady:integration.TEXTS.textReady,textTimeout:''});
 assert.deepEqual([texts.textAccepted,texts.textReady,texts.textTimeout],['Takk {navn}! Hent {tid}',null,null]);
 assert.deepEqual(integration.sharedChanges(shared,texts),{textAccepted:'Takk {navn}! Hent {tid}'});
 assert.deepEqual(integration.sharedChanges(texts,{...texts,textAccepted:null}),{textAccepted:null});
 assert.throws(()=>integration.normalizeShared({...shared,textReady:'Hei {name}'}),/Ukjent felt/);
 assert.throws(()=>integration.normalizeShared({...shared,textReady:'x'.repeat(401)}),/for lang/);
 const own={...config,...integration.sharedConfig({...shared,...texts})};
 const event=integration.prepare(order,own,eventId,order.acceptedAt);
 assert.equal(event.sms.text,'Takk Testkunde! Hent 12:20 (om ca. 20 min)');
 const g=gateway();Object.assign(g.record.integrations,JSON.parse(JSON.stringify({sms:event.sms,email:event.email})));g.fire();
 assert.equal(g.texts[0],event.sms.text);assert.ok(g.texts[1].includes(event.email.text));
 assert.deepEqual(Object.keys(g.record.integrations.sms).sort(),['at','provider','state']);
 assert.equal(integration.smsParts('ø'.repeat(160)),1);assert.equal(integration.smsParts('ş'.repeat(71)),2);
 for(const key of Object.keys(integration.TEXTS))assert.equal(integration.smsParts(integration.TEXTS[key].replace(/\{\w+\}/g,'x')),1);
});
test('the customer page reads the same order ID from the link',()=>{
 const source=fs.readFileSync(path.join(__dirname,'../index/sepet.js'),'utf8');
 const linkedOrderId=vm.runInNewContext(source.match(/function linkedOrderId[\s\S]*?\n}/)[0]+';linkedOrderId');
 assert.equal(linkedOrderId((1798110000000).toString(36)+'aabbccddeeff'),order.id);
 for(const bad of ['',null,'x','zzzzzzzzaabbccddeefg','../../menu',order.id])assert.equal(linkedOrderId(bad),'');
});

test('e-mail has an HTML version with escaped order text, and plain text without it',()=>{
 const evil={...order,name:'<img src=x onerror=alert(1)>',items:[{...order.items[0],name:'Pizza & "ost"',comment:'<script>x</script>'}]};
 const g=gateway(evil);g.fire();const html=g.htmls[0];
 assert.match(html,/^<!DOCTYPE html>/);assert.ok(!/<img|<script/i.test(html));assert.match(html,/Pizza &#38; &#34;ost&#34;/);
 assert.ok(html.includes('href="https://bestill.online/BETA/?o='));assert.match(html,/458 kr/);
 assert.equal(g.record.integrations.email.html,undefined);
 const plain=gateway();delete plain.record.integrations.email.html;plain.fire();assert.equal(plain.htmls[0],undefined);
 for(const key of ['emailTimeout','emailRejected']){
  const cancelled=integration.emailHtml(key,{...rejectedOrder,rejectReason:'Utsolgt'},config,rejectedOrder.rejectedAt);
  assert.doesNotMatch(cancelled,/Følg bestillingen|Totalt|Hentetid|\{/);
 }
});
test('e-mail texts are separate from the SMS texts and escaped in the HTML version',()=>{
 const saved=integration.normalizeShared({...shared,textAccepted:'SMS {tid}',emailAcceptedTitle:'Takk {navn}',emailAccepted:' Linje 1 <b>\r\n\n\n\nSe {lenke}  nå ',emailButton:'Åpne',emailPhone:'+47 99 88 77 66',emailReady:integration.EMAIL_TEXTS.emailReady});
 assert.equal(saved.emailAccepted,'Linje 1 <b>\n\nSe {lenke} nå');assert.equal(saved.emailReady,null);
 const event=integration.prepare(order,{...config,...integration.sharedConfig(saved)},eventId,order.acceptedAt);
 assert.match(event.sms.text,/^SMS 12:20/);assert.equal(event.email.subject,'Takk Testkunde – KØL Grill & Pizza');
 assert.doesNotMatch(event.email.text+event.email.html,/SMS/);
 assert.ok(event.email.html.includes('Linje 1 &#60;b&#62;<br><br>Se <a href="'+link+'"'));
 assert.match(event.email.html,/>Åpne<\/a>/);assert.match(event.email.html,/href="tel:\+4799887766"/);
 assert.match(event.email.text,/Åpne: https:/);
 assert.throws(()=>integration.normalizeShared({...shared,emailPhone:'ring oss'}),/^Error: E-post/);
 assert.throws(()=>integration.normalizeShared({...shared,emailReady:'{x}'}),/^Error: E-post: Ukjent/);
 for(const key of Object.keys(integration.EMAIL_TEXTS))assert.equal(integration.normalizeShared({...shared,[key]:integration.EMAIL_TEXTS[key]})[key],null);
});
test('the question of a choice, removed ingredients and each note are shown once in e-mail and on the receipt',()=>{
 const line={name:'Kyllingkebab i pita',qty:1,unitPrice:209,choices:[{group:'Litt pommes frites i kebaben?',options:[{label:'Ja, takk!',count:1,price:20}]},{group:'Alternativer;',options:[{label:'Ost',count:2},{label:'Løk'}]}],
  removedIngredients:['Rødløk'],quickNotes:['Godt stekt'],comment:'Godt stekt\nRing på'};
 const source={...order,items:[line],pizzaBonus:undefined};
 const event=integration.prepare(source,config,eventId,order.acceptedAt);
 for(const text of [event.email.text,event.email.html]){
  assert.match(text,/Litt pommes frites i kebaben\? Ja, takk!/);assert.match(text,/Alternativer: 2 × Ost, Løk/);assert.match(text,/Uten:? Rødløk/);
  assert.equal(text.split('Godt stekt').length,2);assert.match(text,/Godt stekt · Ring på/);
 }
 const [printed]=epson.adaptBetaOrder(source).lines;
 assert.deepEqual(printed.optionDetails.map(x=>x.groupTitle),['Litt pommes frites i kebaben?','Alternativer','Alternativer']);
 assert.equal(printed.comment,'Godt stekt · Ring på');assert.deepEqual(printed.removedIngredients,['Rødløk']);
});
test('a customer who turned SMS off gets only e-mail for approval, rejection and ready',()=>{
 for(const settings of [config,{...config,sharedUnknown:true}]){
  const quiet={noSms:true,email:'kunde@example.com'};
  const accepted=integration.prepare({...order,...quiet},settings,eventId,order.acceptedAt);
  const rejected=integration.prepare({...rejectedOrder,...quiet},settings,eventId,rejectedOrder.rejectedAt);
  const ready=integration.prepareReady({...readyOrder,...quiet},settings,eventId,readyOrder.readyAt);
  assert.deepEqual([accepted.sms.state,rejected.sms.state,ready.readySms.state],['skipped','skipped','skipped']);
  assert.deepEqual([accepted.email.state,rejected.email.state,ready.readyEmail.state],['queued','queued','queued']);
  assert.equal(accepted.sms.text,undefined);
  assert.deepEqual(integration.queued({...order,...quiet,integrations:accepted}),['email']);
 }
});
