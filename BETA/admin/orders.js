/* BestillOnline · two active-order streams + on-demand 10-order history; no polling. */
'use strict';
(()=>{
 const DB='https://kol-grill-pizza-1-default-rtdb.firebaseio.com';
 const ADMIN_UID='CkvfzzzQ9MaPD8lZWKx10RB6iX22';
 // Firebase web keys identify an application; authentication still requires the admin account.
 const FIREBASE_WEB_API_KEY='AIzaSyDanHMWBBN260CS9S9IVpFPnb2BfnWXF-0';
 const $=id=>document.getElementById(id);
 const safe=value=>String(value??'').replace(/[&<>"']/g,c=>({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
 const money=value=>Math.round(Number(value)||0).toLocaleString('nb-NO')+' kr';
 const fmtTime=value=>value?new Intl.DateTimeFormat('nb-NO',{hour:'2-digit',minute:'2-digit',timeZone:'Europe/Oslo'}).format(new Date(Number(value))):'—';
 const statusNames={mottatt:'Ny bestilling',godkjent:'✓ Godkjent og under tilberedning',klar:'✓ Klar til henting',avvist:'✕ Avvist'};
 const TIMEOUT_REASON='Ikke bekreftet innen 5 minutter';
 // One shared deadline for UI and state changes.
 // Existing SNAREST orders were only allowed while the restaurant was open,
 // so they safely use their creation time when the new field is absent.
 // SENERE preorders without an explicit deadline are deliberately excluded.
 const approvalDeadline=order=>{
  const explicit=Number(order?.acceptDeadlineAt);
  if(Number.isFinite(explicit)&&explicit>0)return explicit;
  const created=Number(order?.createdAt);
  return order?.pickup?.mode==='asap'&&Number.isFinite(created)&&created>0?created+5*60000:0;
 };
 const visibleApprovalDeadline=approvalDeadline;
 const labelForOrder=order=>order?.status==='avvist'&&order.rejectReason===TIMEOUT_REASON?'✕ Ikke bekreftet i tide':statusNames[order?.status]||order?.status;

 // Pickup slots arrive as Norwegian local wall time, e.g. 2026-11-18T12:15.
 // Convert with Europe/Oslo explicitly; Date.parse(localTime) uses the viewer's timezone.
 function scheduledPickupTimestamp(pickup){
  if(pickup?.mode!=='scheduled'||typeof pickup.time!=='string')return null;
  const match=/^(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2})$/.exec(pickup.time);
  if(!match)return null;
  const [year,month,day,hour,minute]=match.slice(1).map(Number);
  const wall=Date.UTC(year,month-1,day,hour,minute);
  const valid=new Date(wall);
  if(valid.getUTCFullYear()!==year||valid.getUTCMonth()!==month-1||valid.getUTCDate()!==day||valid.getUTCHours()!==hour||valid.getUTCMinutes()!==minute)return null;
  const fmt=new Intl.DateTimeFormat('en-GB',{timeZone:'Europe/Oslo',year:'numeric',month:'2-digit',day:'2-digit',hour:'2-digit',minute:'2-digit',hourCycle:'h23'});
  const desired=pickup.time.replace('T',' ');
  // Both CET and CEST candidates are checked, including the DST transition.
  for(const hours of [2,1]){
   const timestamp=wall-hours*3600000;
   const parts=fmt.formatToParts(new Date(timestamp));
   const field=type=>parts.find(part=>part.type===type)?.value||'';
   const result=field('year')+'-'+field('month')+'-'+field('day')+' '+field('hour')+':'+field('minute');
   if(result===desired)return timestamp;
  }
  return null;
 }

 // Today's opening time as a timestamp while the restaurant has not opened yet, otherwise 0.
 // Same rule as the customer page: the hours after midnight belong to yesterday.
 function openingAhead(week,now=Date.now()){
  if(!Array.isArray(week)||week.length!==7)return 0;
  const parts=new Intl.DateTimeFormat('en-GB',{timeZone:'Europe/Oslo',weekday:'short',year:'numeric',month:'2-digit',day:'2-digit',hour:'2-digit',minute:'2-digit',hourCycle:'h23'}).formatToParts(new Date(now));
  const field=type=>parts.find(part=>part.type===type)?.value||'';
  const day=['Mon','Tue','Wed','Thu','Fri','Sat','Sun'].indexOf(field('weekday')),clock=field('hour')+':'+field('minute');
  const today=week[day],yesterday=week[(day+6)%7],valid=time=>/^([01]\d|2[0-3]):[0-5]\d$/.test(time);
  if(!today||today.enabled===false||!valid(today.open)||clock>=today.open)return 0;
  if(yesterday&&yesterday.enabled!==false&&valid(yesterday.open)&&valid(yesterday.close)&&yesterday.close<=yesterday.open&&clock<yesterday.close)return 0;
  return scheduledPickupTimestamp({mode:'scheduled',time:field('year')+'-'+field('month')+'-'+field('day')+'T'+today.open})||0;
 }
 // Read when an order is answered, so a changed opening time counts at once.
 let openingWeek=null;
 async function readOpeningWeek(){
  try{
   const response=await fetch(DB+'/settings/weeklyHours.json',{cache:'no-store',signal:AbortSignal.timeout(6500)});
   if(!response.ok)throw Error('HTTP '+response.status);
   openingWeek=await response.json()||[];
  }catch(error){
   if(!openingWeek)throw Error('Åpningstidene kunne ikke hentes. Prøv igjen.');
   console.warn('BestillOnline opening hours:',error);
  }
  return openingWeek;
 }

 let auth=null,orders=new Map(),activeId=null,pendingAction=false,pruning=false,pruneWanted=false;
 let initialLoaded=false;
 let pickupFilter='ALLE',visibleLimit=10,loadingHistory=false,keysReady=false,indexedMode=null;
 const PAGE_SIZE=10,EARLIER_PAGE=25,sourceStreams=new Map(),sourceSnapshots=new Map(),readySources=new Set();
 let streamEpoch=0,keysRequest=null,keysWanted=false,observedKeys=null,knownKeys=new Set();
 const rechecking=new Set();

 let bonusRulesEnabled=false,bonusRulesProbe=null;
 let statusPatchEnabled=false,statusPatchProbe=null,localStatusWriteId=null;
 let historySyncPending=false,historySyncGeneration=0;
 let countdownTicker=null,automaticReadyBusy=false;
 let authStreamRenewing=false;
 const autoReadyAttempts=new Map();
 // When the time is up the button blinks. If nobody presses it, the order leaves
 // the work list by itself after this long, without a message to the customer.
 const AUTO_READY_AFTER=15*60000;
 const autoTimeoutAttempts=new Map();
 function remainingCountdown(time,now=Date.now()){
  const left=Math.max(0,Math.ceil((Number(time)-now)/1000));
  const minutes=Math.floor(left/60),seconds=left%60;
  return String(minutes)+':'+String(seconds).padStart(2,'0');
 }
 // The real time left in the list: 12:44, 1:05:09 from an hour, days for later orders.
 function remainingClock(target,now=Date.now()){
  const left=Math.max(0,Math.ceil((Number(target)-now)/1000)),hours=Math.floor(left/3600);
  if(hours>=24)return Math.floor(hours/24)+' d '+hours%24+' t';
  const time=String(Math.floor(left/60)%60).padStart(2,'0')+':'+String(left%60).padStart(2,'0');
  return hours?hours+':'+time:time;
 }
 function formattedPickupRemaining(target,now){
  const minutes=Math.ceil((Number(target)-now)/60000);
  if(minutes<=0)return 'nå';
  return minutes>=60?'om '+Math.floor(minutes/60)+' t '+String(minutes%60)+' min':'om '+minutes+' min';
 }
 // New: the share of the answer time that is left. Approved: the ring fills up during the
 // last hour, half full at 30 minutes and full when the time is up. The scale is the same
 // for every order, so orders due together look the same. More than an hour left is a short arc.
 function progressShare(order,now){
  if(order.status==='mottatt'){
   const end=visibleApprovalDeadline(order),start=Number(order.createdAt)||0;
   return end>start?Math.min(1,Math.max(0,(end-now)/(end-start))):0;
  }
  const left=(Number(order.expectedReadyAt)||0)-now;
  return Math.min(1,Math.max(.08,1-left/3600000));
 }
 function updateCountdowns(){
  const now=Date.now();
  for(const node of document.querySelectorAll('[data-countdown-id]')){
   const order=orders.get(node.dataset.countdownId);
   if(!order){node.textContent='';continue}
   const pending=order.status==='mottatt',target=pending?visibleApprovalDeadline(order):Number(order.expectedReadyAt);
   if((!pending&&order.status!=='godkjent')||!Number.isFinite(target)||target<=0){node.textContent='';continue}
   node.textContent=pending?remainingCountdown(target,now):formattedPickupRemaining(target,now);
   node.title=pending?(target>now?'Tid igjen til bekreftelse':'Bekreftelsesfristen er utløpt'):(target>now?'Tid igjen til henting':'Forventet hentetid er nådd');
   node.classList.toggle('is-soon',!pending&&target-now<=10*60000);
  }
  for(const node of document.querySelectorAll('[data-progress-id]')){
   const order=orders.get(node.dataset.progressId);
   if(!order)continue;
   node.style.strokeDasharray=progressShare(order,now)*100+' 100';
  }
  // How long ago the food should have been ready, until someone presses Klar.
  for(const node of document.querySelectorAll('[data-over-id]')){
   const target=Number(orders.get(node.dataset.overId)?.expectedReadyAt),over=target>0&&now-target>=1000;
   node.hidden=!over;
   if(over)node.textContent='+'+remainingClock(Math.floor((now-target)/1000)*1000,0);
  }
  // The time the food should be finished: red until then, green afterwards.
  for(const row of document.querySelectorAll('[data-ready-at]'))row.classList.toggle('is-finished',Number(row.dataset.readyAt)<=now);
  for(const button of document.querySelectorAll('[data-order-ready],#ordersActionBar [data-action=ready]')){
   const order=orders.get(button.dataset.orderReady||activeId),target=Number(order?.expectedReadyAt);
   button.classList.toggle('is-due',order?.status==='godkjent'&&target>0&&target<=now);
   // The list shows the time left until the time is up, and Klar in its place afterwards,
   // against a tap by mistake. The order window has Klar at all times.
   if(button.dataset.orderReady){
    const waiting=target>now,clock=button.previousElementSibling;
    button.disabled=waiting||localStatusWriteId===order?.id;
    button.hidden=waiting;clock.hidden=!waiting;
    if(waiting)clock.firstElementChild.textContent=remainingClock(target,now);
   }
  }
  updateMinuteChoice(now);
 }
 function stopCountdowns(){
  if(countdownTicker!==null){clearInterval(countdownTicker);countdownTicker=null}
 }
 function startCountdowns(){
  stopCountdowns();
  if(!authReady())return;
  updateCountdowns();
  countdownTicker=setInterval(()=>{
   if((document.hidden&&!adminLeader)||!authReady()||!initialLoaded)return;
   // Midnight, or an hour after a late order was finished.
   if([...document.querySelectorAll('[data-order-row]')].some(row=>{const order=orders.get(row.dataset.orderRow);return order&&!showEarlier&&!belongsToday(order)})||dayStart!==todayStart())render();
   updateCountdowns();
   syncOrderAlarm();
   openArrivedOrder();
   void finalizeDueOrder();
   void finalizeOverduePending();
  },1000);
 }
 async function finalizeOverduePending(){
  if(!ownsAdminStreams()||automaticReadyBusy||pendingAction||!authReady()||!initialLoaded)return;
  const now=Date.now();
  const due=[...orders.values()].filter(o=>!rechecking.has(o.id)&&o.status==='mottatt'&&approvalDeadline(o)>0&&now>=approvalDeadline(o))
   .sort((a,b)=>approvalDeadline(a)-approvalDeadline(b));
  const order=due.find(o=>now-(autoTimeoutAttempts.get(o.id)||0)>60000);
  if(!order)return;
  autoTimeoutAttempts.set(order.id,now);
  automaticReadyBusy=true;
  try{await changeStatus(order.id,'avvist',{rejectReason:TIMEOUT_REASON},true)}
  catch(error){console.warn('BestillOnline: kunne ikke merke ordre som ubekreftet',error)}
  finally{automaticReadyBusy=false}
 }
 async function finalizeDueOrder(){
  if(!ownsAdminStreams()||automaticReadyBusy||pendingAction||!authReady()||!initialLoaded)return;
  const now=Date.now();
  const due=[...orders.values()].filter(o=>!rechecking.has(o.id)&&o.status==='godkjent'&&Number.isFinite(Number(o.expectedReadyAt))&&Number(o.expectedReadyAt)>0&&Number(o.expectedReadyAt)+AUTO_READY_AFTER<=now)
   .sort((a,b)=>Number(a.expectedReadyAt)-Number(b.expectedReadyAt));
  const order=due.find(o=>now-(autoReadyAttempts.get(o.id)||0)>60000);
  if(!order)return;
  autoReadyAttempts.set(order.id,now);
  automaticReadyBusy=true;
  try{await changeStatus(order.id,'klar',{},true)}
  catch(error){console.warn('BestillOnline: automatisk klar feilet',error);feedback('Automatisk klar kunne ikke lagres. Prøv Klar manuelt.',true)}
  finally{automaticReadyBusy=false}
 }
 const keyQuery='orderBy='+encodeURIComponent(JSON.stringify('$key'));
 const statusQuery=status=>'orderBy='+encodeURIComponent(JSON.stringify('status'))+'&equalTo='+encodeURIComponent(JSON.stringify(status));
 const activeStatus=order=>order?.status==='mottatt'||order?.status==='godkjent';
 const orderVersion=order=>Math.max(Number(order?.updatedAt)||0,Number(order?.statusPublic?.updatedAt)||0,Number(order?.createdAt)||0);
 const statusRank=status=>status==='mottatt'?0:status==='godkjent'?1:2;
 // Only terminal orders are persisted. Active orders remain authoritative in SSE.
 const HISTORY_DB='bestillonline-admin-history-v1:'+encodeURIComponent(DB)+':'+ADMIN_UID;
 const HISTORY_STORE='terminal';
 // Left the work list by itself (AUTO_READY_AFTER): the customer was never told that the
 // food is ready, so the order window keeps the button until someone has pressed it.
 const canStillNotify=o=>o?.status==='klar'&&Number(o.acceptedAt)>0&&!o.integrations?.readyAt;
 // Klar stays in the list, inactive: with a tick when it was pressed and sent, without one
 // when nobody pressed it in time.
 const pressedReady=o=>o?.status==='klar'&&Boolean(o.integrations?.readyAt);
 const terminalOrder=o=>o?.status==='klar'||o?.status==='avvist';
 let historyDBTask=null,historyCacheDisabled=false,historyForceRefresh=false;
 function openHistoryDB(){
  if(historyCacheDisabled||typeof indexedDB==='undefined')return Promise.resolve(null);
  if(historyDBTask)return historyDBTask;
  historyDBTask=new Promise(resolve=>{
   const req=indexedDB.open(HISTORY_DB,1);
   req.onupgradeneeded=()=>{if(!req.result.objectStoreNames.contains(HISTORY_STORE))req.result.createObjectStore(HISTORY_STORE,{keyPath:'id'});};
   req.onsuccess=()=>{const db=req.result;db.onversionchange=()=>{db.close();historyDBTask=null};resolve(db)};
   req.onerror=req.onblocked=()=>{historyCacheDisabled=true;resolve(null)};
  }).catch(()=>{historyCacheDisabled=true;return null});
  return historyDBTask;
 }
 async function historyTransaction(mode,run,requireAuth=true){
  if(requireAuth&&!authReady())return null;
  try{
   const db=await openHistoryDB();
   if(!db||(requireAuth&&!authReady()))return null;
   return await new Promise((resolve,reject)=>{
    const tx=db.transaction(HISTORY_STORE,mode),store=tx.objectStore(HISTORY_STORE);
    let value=null;
    tx.oncomplete=()=>resolve(value);
    tx.onerror=tx.onabort=()=>reject(tx.error||Error('IndexedDB transaction failed'));
    run(store,result=>{value=result});
   });
  }catch(error){console.warn('BestillOnline history cache:',error);return null;}
 }
 function persistTerminalOrder(order){
  if(!terminalOrder(order)||!authReady())return;
  void historyTransaction('readwrite',store=>{
   const request=store.get(order.id);
   request.onsuccess=()=>{
    if(!authReady())return;
    const old=request.result;
    if(!old||orderVersion(order)>=orderVersion(old))store.put(order);
    const all=store.getAllKeys();
    all.onsuccess=()=>{for(const id of all.result.sort().reverse().slice(100))store.delete(id)};
   };
  });
 }
 function removeHistoryRecord(id){
  void historyTransaction('readwrite',store=>store.delete(id));
 }
 async function clearHistoryCache(){
  await historyTransaction('readwrite',store=>store.clear(),false);
 }
 async function restoreHistoryCache(epoch){
  if(!authReady()||!keysReady||epoch!==streamEpoch)return;
  const rows=await historyTransaction('readwrite',(store,done)=>{
   const req=store.getAll();
   req.onsuccess=()=>{
    const valid=[];
    if(epoch!==streamEpoch||!authReady()||!keysReady){done(valid);return;}
    for(const record of req.result){
     if(!knownKeys.has(record.id)||!isOrder(record,record.id)||!terminalOrder(record)||activeStreamContains(record.id)){
      store.delete(record.id);continue;
     }
     valid.push(record);
    }
    done(valid);
   };
  });
  if(epoch!==streamEpoch||!authReady()||!rows)return;
  // A manual refresh verifies history against Firebase, not the disk cache.
  if(historyForceRefresh)return;
  const wanted=new Set(newestKnownKeys().slice(0,visibleLimit));
  for(const record of rows)if(wanted.has(record.id)&&knownKeys.has(record.id)&&!orders.has(record.id)&&!activeStreamContains(record.id))mergeOrder(record,false);
 }
 function mergeOrder(order,persist=true){
  if(!isOrder(order,order?.id))return;
  const old=orders.get(order.id);
  if(!old||orderVersion(order)>orderVersion(old)||
    (orderVersion(order)===orderVersion(old)&&statusRank(order.status)>=statusRank(old.status))){
   orders.set(order.id,order);
   if(persist&&terminalOrder(order))persistTerminalOrder(order);
   else if(persist&&activeStatus(order))removeHistoryRecord(order.id);
  }
  if(observedKeys)observedKeys.add(order.id);
  knownKeys.add(order.id);
 }
 function knownCount(){return Math.max(knownKeys.size,orders.size)}
 function newestKnownKeys(){return [...knownKeys].sort().reverse()}
 const show=(id,visible)=>{$(id).hidden=!visible};
 const text=(id,value)=>{$(id).textContent=value};
 function feedback(message,error=false){
  const node=$('ordersFeedback');node.hidden=!message;
  node.textContent=message;node.className='orders-feedback'+(error?' error':'');
 }
 function updateNetworkLight(){
  // navigator.onLine indicates browser network availability, not actual Wi-Fi
  // association or verified Internet connectivity.
  const available=navigator.onLine!==false;
  const node=$('ordersConnection');
  const label=available?'Nettverk: tilgjengelig (ikke verifisert)':'Nettverk: frakoblet';
  node.className='orders-light orders-light-net '+(available?'is-active':'is-error');
  node.setAttribute('aria-label',label);
  node.title=label;
  $('ordersNetTooltip').textContent=label;
 }
 function connection(label,online=false,offline=false){
  const node=$('ordersFirebaseStatus');
  const status=online?'is-active':offline?'is-error':'is-pending';
  const message='Firebase: '+label;
  node.className='orders-light orders-light-firebase '+status;
  node.setAttribute('aria-label',message);
  node.title=message;
  $('ordersFirebaseTooltip').textContent=message;
  updateNetworkLight();
  syncOrderAlarm();
 }
 function authReady(){return auth?.currentUser?.uid===ADMIN_UID}
 async function authorizedURL(path){
  if(!authReady())throw Error('Administratortilgang kreves.');
  const token=await auth.currentUser.getIdToken();
  return DB+'/'+path+'.json?auth='+encodeURIComponent(token);
 }
 const BONUS_MENU_CACHE_KEY='bestillonline-order-bonus-menu-v1:'+encodeURIComponent(DB)+':'+ADMIN_UID;
 const ADMIN_MENU_CACHE_KEY='bestillonline-admin-menu-v1:'+encodeURIComponent(DB)+':'+ADMIN_UID;
 let bonusMenuCache=null;
 function bonusMenuProjection(menu){
  const arr=v=>Array.isArray(v)?v:Object.values(v||{});
  if(!menu||!menu.sections||typeof menu.sections!=='object')throw Error('Ugyldig meny for pizzabonus.');
  return {sections:arr(menu.sections).map(section=>({
   type:section.type,title:section.title,name:section.name,
   items:arr(section.items).map(product=>({id:product.id,price:product.price,
    sizes:arr(product.sizes).map(size=>({id:size.id,labelId:size.labelId,label:size.label,name:size.name,price:size.price}))}))
  })),sizeLabels:menu.sizeLabels||[]};
 }
 function readBonusMenuCache(key){
  try{
   const saved=JSON.parse(localStorage.getItem(key)||'null');
   if(saved?.format!==1||typeof saved.etag!=='string'||!saved.etag)return null;
   return {etag:saved.etag,menu:bonusMenuProjection(saved.menu)};
  }catch{return null}
 }
 async function getBonusMenu(){
  const url=await authorizedURL('menu');
  const candidates=[bonusMenuCache,readBonusMenuCache(BONUS_MENU_CACHE_KEY),readBonusMenuCache(ADMIN_MENU_CACHE_KEY)].filter(Boolean);
  if(candidates.length){
   // Firebase rejects HEAD (405). A silent GET returns the same ETag and no body.
   try{
    const check=await fetch(url+'&print=silent',{headers:{'X-Firebase-ETag':'true'},cache:'no-store'});
    const etag=check.ok?check.headers.get('ETag'):null;
    const cached=etag&&candidates.find(x=>x.etag===etag);
    if(cached){bonusMenuCache=cached;return cached.menu;}
   }catch(error){console.warn('BestillOnline menu ETag check unavailable:',error)}
  }
  // One atomic snapshot of sections, labels and ETag, never two independent versions.
  const response=await fetch(url,{headers:{'X-Firebase-ETag':'true'},cache:'no-store'});
  if(!response.ok)throw Error('Kunne ikke kontrollere menyen for pizzabonus.');
  const menu=bonusMenuProjection(await response.json());
  const etag=response.headers.get('ETag');
  bonusMenuCache=etag?{etag,menu}:null;
  if(etag)try{localStorage.setItem(BONUS_MENU_CACHE_KEY,JSON.stringify({format:1,etag,menu}))}catch{}
  return menu;
 }
 async function configure(){
  if(auth)return;
  if(!window.firebase?.auth)throw Error('Firebase Authentication ble ikke lastet.');
  const app=window.firebase.apps.length?window.firebase.app():window.firebase.initializeApp({
   apiKey:FIREBASE_WEB_API_KEY,authDomain:'kol-grill-pizza-1.firebaseapp.com',projectId:'kol-grill-pizza-1'
  });
  auth=app.auth();
  await auth.setPersistence(firebase.auth.Auth.Persistence.LOCAL);
 }
 function logoutView(message=''){
  alarmSuspended=true;alarmGate.reset();stopAlarmAudio();++alarmLoadGeneration;
  closeSettings();clearPopups();resetSharedSettings();
  closeOverlay($('ordersSoundPanel'));
  stopCountdowns();
  closeAdminSharing();orders.clear();knownNew=null;knownKeys.clear();keysReady=false;visibleLimit=PAGE_SIZE;loadingHistory=false;indexedMode=null;activeId=null;
  show('ordersApp',false);show('ordersLogin',true);show('ordersSignOut',false);show('ordersPickupFilters',false);show('ordersLoading',false);
  pickupFilter='ALLE';
  closeSheet();
  connection('Logg inn',false,true);
  updateAlarmUI();updateIntegrationLights();
  $('ordersLoginError').hidden=!message;
  $('ordersLoginError').textContent=message;
 }
 async function login(event){
  event.preventDefault();
  const pass=$('ordersPassword').value;
  if(!pass)return;
  $('ordersLoginSubmit').disabled=true;
  try{
   await configure();
   const email='fatihsemb@gmail.com';
   const result=await auth.signInWithEmailAndPassword(email,pass);
   if(result.user.uid!==ADMIN_UID){await auth.signOut();throw Error('Ikke en administrator.')}
   $('ordersPassword').value='';
   await enterOrders();
  }catch(error){logoutView(error.code?.startsWith('auth/')?'Feil passord eller konto.':error.message)}
  finally{$('ordersLoginSubmit').disabled=false}
 }
 async function boot(){
  try{
   await configure();
   const user=await new Promise(resolve=>{
    const stop=auth.onAuthStateChanged(value=>{stop();resolve(value)},()=>resolve(null));
   });
   if(user?.uid===ADMIN_UID)await enterOrders();
   else logoutView();
   auth.onAuthStateChanged(value=>{if(value?.uid!==ADMIN_UID){logoutView();void clearHistoryCache();}});
   // Firebase Auth refreshes tokens automatically. Do not restart the order
   // streams on each refresh; reconnect only when required.
   // If the existing stream is actually revoked, reconnect just once below.
  }catch(error){logoutView(error.message)}
 }
 async function enterOrders(){
  alarmSuspended=false;void loadAlarmFile();
  show('ordersLogin',false);show('ordersApp',true);show('ordersSignOut',true);show('ordersPickupFilters',true);show('ordersLoading',false);
  connection('Kobler til…');
  try{historyForceRefresh=sessionStorage.getItem(HISTORY_DB+':refresh')==='1';sessionStorage.removeItem(HISTORY_DB+':refresh')}catch{}
  if(historyForceRefresh)await clearHistoryCache();
  render();
  // Brand is part of the static HTML: no extra /settings read.
  await startAdminSharing();
  startCountdowns();
 }
 // BEGIN APPROVAL INTEGRATIONS
 const integrationPrinting=new Set(),integrationDispatching=new Set(),integrationDispatchAgain=new Set();
 let integrationPrinterProbe='',integrationPrintResult='';
 const INTEGRATION_STATES={accepted:'Bekreftet av tjenesten',failed:'Mislyktes',uncertain:'Ikke bekreftet – kontroller før ny utskrift',attempted:'Forsøkt – venter på bekreftelse',queued:'Venter på bekreftelse',disabled:'Av',skipped:'Ikke aktuelt'};
 const INTEGRATION_LABELS={print:'Epson',sms:'SMS',email:'E-post'};
 const receiptMark=state=>state==='accepted'?'✓':state==='failed'?'✕':state==='disabled'?'–':'…';
 // One label per channel. Messages: a tick for the approval (or rejection) and a second one for ready.
 const RECEIPT_KEYS={print:['print'],sms:['sms','readySms'],email:['email','readyEmail']};
 function integrationReceipts(order,card=false){
  if(!order?.integrations)return '';
  const receipts=Object.entries(RECEIPT_KEYS).map(([channel,keys])=>{
   const found=keys.map(key=>[key,order.integrations[key]?.state])
    .filter(([,state])=>Object.hasOwn(INTEGRATION_STATES,state)&&state!=='skipped'&&!(card&&state==='disabled'));
   if(!found.length&&channel==='sms'&&order.noSms===true)return '<span class="order-integration-receipt" title="Kunden har slått av SMS">Uten SMS</span>';
   // On the cards the printer is only mentioned when something is wrong.
   if(!found.length||card&&channel==='print'&&!['failed','uncertain'].includes(found[0][1]))return '';
   const states=found.map(([,state])=>state);
   const overall=states.includes('failed')?'failed':states.find(state=>state!=='accepted')||'accepted';
   const label=safe(INTEGRATION_LABELS[channel]+': '+found.map(([key,state])=>
    (channel==='print'?'':key!==channel?'Klar til henting – ':order.status==='avvist'?'Avvist – ':'Godkjent – ')+INTEGRATION_STATES[state]).join(', '));
   return '<span class="order-integration-receipt" role="img" data-state="'+safe(overall)+'" title="'+label+'" aria-label="'+label+'">'+safe(INTEGRATION_LABELS[channel])+' '+states.map(receiptMark).join('')+'</span>';
  }).join('');
  return receipts&&'<div class="order-integration-receipts">'+receipts+'</div>';
 }
 function integrationDetail(order){
  if(!BOApprovalIntegrations.notifiable(order)||order.status==='avvist'&&!order.integrations)return '';
  const busy=integrationPrinting.has(order.id),dispatching=integrationDispatching.has(order.id);
  return '<section class="orders-integration-detail" aria-label="Utskrift og varslinger">'+
   integrationReceipts(order)+
   (BOApprovalIntegrations.eligible(order)?'<button type="button" data-integration-copy'+(busy?' disabled':'')+'>'+(busy?'Skriver ut…':'Skriv ut kopi (Epson)')+'</button>':'')+
   (BOApprovalIntegrations.queued(order).length?'<button type="button" data-integration-retry'+(dispatching?' disabled':'')+'>Send ventende varsler på nytt</button>':'')+
   (order.integrations?'<button type="button" data-integration-check>Kontroller varslingsstatus</button>':'')+
   '</section>';
 }
 // Shared SMS/e-post settings: one SSE stream in the tab that owns the order
 // streams; other tabs receive them on the existing encrypted channel. Held in
 // memory only, never in localStorage. A single read replaces a dead stream.
 const SHARED_SETTINGS_PATH='notificationSettings';
 let sharedSettings=null,sharedKnown=false,sharedLive=false,sharedError='',sharedSource=null,sharedRequest=null;
 let sharedFormReady=false,sharedFormDirty=false,sharedFormBase=null,sharedSaving=false;
 function setSharedSettings(value,live){
  sharedSettings=value;sharedKnown=true;sharedLive=live;sharedError='';
  updateIntegrationLights();fillSharedForm();
 }
 function setSharedOffline(message=''){
  sharedLive=false;if(!sharedKnown)sharedError=message;
  updateIntegrationLights();
 }
 function resetSharedSettings(){
  sharedSettings=null;sharedKnown=false;sharedLive=false;sharedError='';sharedRequest=null;
  sharedFormReady=false;sharedFormDirty=false;sharedFormBase=null;
 }
 function closeSharedStream(){sharedSource?.close();sharedSource=null;sharedLive=false}
 async function connectSharedSettings(){
  if(!authReady()||!ownsAdminStreams())return;
  closeSharedStream();const epoch=streamEpoch;
  try{
   const url=await authorizedURL(SHARED_SETTINGS_PATH);
   if(epoch!==streamEpoch||sharedSource)return;
   const source=new EventSource(url);sharedSource=source;
   const current=()=>epoch===streamEpoch&&sharedSource===source;
   const receive=patch=>event=>{
    if(!current())return;
    try{setSharedSettings(BOApprovalIntegrations.applySharedEvent(sharedSettings,JSON.parse(event.data),patch),true);broadcastAdminState()}
    catch(error){console.warn('BestillOnline: ugyldige fellesinnstillinger',error)}
   };
   source.addEventListener('put',receive(false));source.addEventListener('patch',receive(true));
   source.addEventListener('cancel',()=>{if(!current())return;source.close();setSharedOffline('Ingen tilgang til felles innstillinger');broadcastAdminState()});
   // Token expiry is renewed together with the order streams (auth_revoked).
   source.onerror=()=>{if(!current())return;setSharedOffline(source.readyState===EventSource.CLOSED?'Felles innstillinger ikke tilgjengelig':'');broadcastAdminState()};
  }catch(error){if(epoch===streamEpoch)setSharedOffline('Felles innstillinger ikke tilgjengelig')}
 }
 // Never rejects. No request while the stream is live.
 async function ensureSharedSettings(){
  if(sharedLive||!authReady())return sharedKnown;
  if(!sharedRequest){
   const task=(async()=>{
    try{
     const response=await fetch(await authorizedURL(SHARED_SETTINGS_PATH),{cache:'no-store',signal:AbortSignal.timeout(5000)});
     if(!response.ok)throw Error([401,403].includes(response.status)?'Ingen tilgang til felles innstillinger':'Felles innstillinger ikke tilgjengelig');
     const value=await response.json();
     if(sharedRequest===task&&!sharedLive&&authReady())setSharedSettings(value,false);
    }catch(error){if(sharedRequest===task&&!sharedLive)setSharedOffline(/^(Ingen|Felles)/.test(error.message)?error.message:'Felles innstillinger ikke tilgjengelig')}
    finally{if(sharedRequest===task)sharedRequest=null}
   })();
   sharedRequest=task;
  }
  await sharedRequest;return sharedKnown;
 }
 function integrationConfig(){
  return {...BOApprovalIntegrations.settings(),...BOApprovalIntegrations.sharedConfig(sharedSettings),sharedUnknown:!sharedKnown};
 }
 function fillSharedForm(force=false){
  if($('ordersIntegrationPanel').hidden||sharedSaving||sharedFormDirty&&!force)return;
  sharedFormReady=sharedKnown;
  for(const id of ['integrationSharedFields','integrationTextFields','integrationEmailFields'])$(id).disabled=!sharedKnown;
  if(!sharedKnown)return;
  const value=sharedSettings||{};sharedFormBase=sharedSettings;sharedFormDirty=false;
  $('integrationSms').checked=value.smsEnabled===true;$('integrationEmail').checked=value.emailEnabled===true;
  $('integrationSmsWebhook').value=String(value.smsWebAppUrl||'');$('integrationEmailWebhook').value=String(value.emailWebAppUrl||'');
  for(const field of messageFields())field.value=String(value[field.id]||BOApprovalIntegrations.STANDARD[field.id]);
  updateMessagePreviews();
 }
 const messageFields=()=>[...document.querySelectorAll('[data-message-text]')];
 // Shown on an example order, because the link and the time are filled in later.
 function updateMessagePreviews(){
  const now=Date.now(),sample={id:'ord_'+now+'_0123456789ab',name:'Kristian',prepMinutes:15,expectedReadyAt:now+15*60000,rejectReason:'Utsolgt for en vare',total:324,items:[{name:'Classico',qty:1,unitPrice:229,size:{label:'Stor'}},{name:'Kebabtallerken',qty:1,unitPrice:95}]};
  const texts=Object.fromEntries(messageFields().map(field=>[field.id,field.value.trim()]));
  const part=document.querySelector('#settingsEmail [role=tab][aria-selected=true]').id.replace('emailTab','email');
  $('emailPreview').srcdoc=BOApprovalIntegrations.emailHtml(part==='emailCommon'?'emailAccepted':part,sample,{texts},now).replace('</head>','<style>html{zoom:.85}a{pointer-events:none}</style></head>');
  for(const node of document.querySelectorAll('[data-message-length]')){
   const text=BOApprovalIntegrations.smsText(node.dataset.messageLength,sample,{texts},now),parts=BOApprovalIntegrations.smsParts(text);
   node.textContent='Ca. '+text.length+' tegn, '+parts+' SMS per kunde';
  }
 }
 async function saveSharedSettings(button=$('integrationSharedSave')){
  if(!authReady()||!sharedFormReady||sharedSaving)return;
  let next;
  try{next=BOApprovalIntegrations.normalizeShared({smsEnabled:$('integrationSms').checked,emailEnabled:$('integrationEmail').checked,
   smsWebAppUrl:$('integrationSmsWebhook').value.trim(),emailWebAppUrl:$('integrationEmailWebhook').value.trim(),
   ...Object.fromEntries(messageFields().map(field=>[field.id,field.value]))});}
  catch(error){popup('error','Kunne ikke lagre',error.message,true);return;}
  const changes=BOApprovalIntegrations.sharedChanges(sharedFormBase,next),label=button.textContent;
  sharedSaving=true;button.disabled=true;button.textContent='Lagrer…';
  try{
   if(Object.keys(changes).length){
    const response=await fetch(await authorizedURL(SHARED_SETTINGS_PATH)+'&print=silent',{method:'PATCH',headers:{'Content-Type':'application/json'},body:JSON.stringify(changes),cache:'no-store',signal:AbortSignal.timeout(8000)});
    if([401,403].includes(response.status))throw Error('Firebase avviste lagringen. Kontoen mangler tilgang til felles innstillinger.');
    if(!response.ok)throw Error('Firebase svarte med feil (HTTP '+response.status+'). Prøv igjen.');
   }
   sharedSaving=false;sharedFormDirty=false;
   if(authReady())setSharedSettings({...(sharedSettings||{}),...changes},sharedLive);
   popup('success','Innstillinger lagret','Endringene er lagret og gjelder for alle enheter.',true);
  }catch(error){
   popup('error','Kunne ikke lagre',/^(Firebase|Administratortilgang)/.test(error.message)?error.message:'Ingen bekreftelse fra Firebase. Kontroller nettverket og prøv igjen.',true);
  }finally{sharedSaving=false;button.disabled=false;button.textContent=label}
 }
 // Centered notice outside the page flow. Success closes after two seconds;
 // an error stays until it is closed. Notices are shown one at a time.
 const popupQueue=[];let popupCurrent=null,popupTimer=null,popupReturnFocus=null;
 function popup(kind,title,message,focus=false,epson=null){
  const notice={kind,title,message,focus,epson};
  if([popupCurrent,...popupQueue].some(x=>x&&x.kind===kind&&x.title===title&&x.message===message))return;
  if(kind==='error'&&popupCurrent?.kind==='success'){popupQueue.unshift(notice);closePopup();return;}
  popupQueue.push(notice);
  if(!popupCurrent)showNextPopup();
 }
 function showNextPopup(){
  popupCurrent=popupQueue.shift()||null;
  const node=$('ordersPopup');node.hidden=!popupCurrent;
  if(!popupCurrent)return;
  const failed=popupCurrent.kind==='error';
  node.dataset.kind=popupCurrent.kind;
  const epson=popupCurrent.epson;
  node.toggleAttribute('data-epson',Boolean(epson));
  $('ordersPopupOpenEpson').hidden=$('ordersPopupRetry').hidden=!epson;
  if(epson)$('ordersPopupOpenEpson').href=epson.address;else $('ordersPopupOpenEpson').removeAttribute('href');
  text('ordersPopupDetail',epson?.detail||'');$('ordersPopupDetail').hidden=!epson?.detail;
  text('ordersPopupOk',epson?'Lukk':'OK');
  node.setAttribute('role',failed?'alertdialog':'status');
  text('ordersPopupTitle',popupCurrent.title);text('ordersPopupMessage',popupCurrent.message);
  if(popupCurrent.focus){popupReturnFocus=document.activeElement;$('ordersPopupOk').focus({preventScroll:true});}
  if(!failed)popupTimer=setTimeout(closePopup,2000);
 }
 function closePopup(){
  clearTimeout(popupTimer);popupTimer=null;popupCurrent=null;
  const back=popupReturnFocus;popupReturnFocus=null;
  if(back?.isConnected&&$('ordersPopup').contains(document.activeElement))back.focus({preventScroll:true});
  showNextPopup();
 }
 // Shown only after a failed print or a check the user started. Never opens the
 // printer page by itself, never prints and never repeats an earlier order.
 const EPSON_FAILED='Tilkobling til Epson mislyktes';
 let epsonProbe=null;
 function epsonAddress(){let saved;try{saved=BOBetaEpson.printerSettings()}catch{saved=BOApprovalIntegrations.settings()}const {scheme,host}=saved;return scheme+'://'+host}
 async function epsonFailurePopup(detail,focus=false){
  // The browser's own permission is only read here, never requested or bypassed.
  let denied=false;
  try{denied=(await navigator.permissions.query({name:'local-network'})).state==='denied'}catch{}
  if(!authReady())return;
  if(denied)detail+=' Nettleseren blokkerer lokalt nettverk for denne siden. Tillat «Lokalt nettverk» i nettstedinnstillingene.';
  const epson={address:epsonAddress(),detail};
  if(popupCurrent?.epson){popupCurrent.epson=epson;text('ordersPopupDetail',detail);$('ordersPopupDetail').hidden=false;$('ordersPopupOpenEpson').href=epson.address;return;}
  popup('error',EPSON_FAILED,'Kontroller at du er koblet til restaurantens nettverk, og åpne skriverens administrasjonsside for å godkjenne tilkoblingen.',focus,epson);
 }
 function probeEpson(retry=null){
  if(epsonProbe||!authReady())return epsonProbe;
  const buttons=[$('integrationProbe'),$('ordersPopupRetry')],labels=buttons.map(b=>b.textContent);
  for(const b of buttons){b.disabled=true;b.textContent='Kontrollerer…'}
  epsonProbe=(async()=>{
   let failure='';
   try{await BOBetaEpson.checkEpsonConnection()}
   catch(error){failure=error.name==='AbortError'?'Epson svarte ikke i tide.':error instanceof TypeError?'Ingen kontakt med '+epsonAddress()+'.':String(error.message||'Skriveren svarte ikke.').slice(0,160)}
   finally{epsonProbe=null;buttons.forEach((b,i)=>{b.disabled=false;b.textContent=labels[i]})}
   if(!authReady())return;
   integrationPrinterProbe=failure?'Tilkobling ikke bekreftet':'Tilkobling bekreftet';integrationPrintResult='';updateIntegrationLights();
   const open=popupCurrent===retry;
   if(failure){if(!retry||open)await epsonFailurePopup(failure,true);return;}
   if(retry&&open)closePopup();
   popup('success','Epson tilkoblet','Skriveren svarte. Ingen kvittering ble skrevet ut.',true);
  })();
  return epsonProbe;
 }
 function clearPopups(){popupQueue.length=0;if(popupCurrent)closePopup()}
 // Dialogs cover the page; nothing behind them moves or takes focus.
 let overlayReturnFocus=null;
 function openOverlay(panel){
  overlayReturnFocus=document.activeElement;panel.hidden=false;
  for(const part of document.querySelectorAll('.orders-head,.orders-main,.orders-sheet'))part.inert=true;
  panel.querySelector('.orders-settings-heading button,.answer-heading button').focus({preventScroll:true});
 }
 function closeOverlay(panel){
  if(panel.hidden)return;
  panel.hidden=true;
  for(const part of document.querySelectorAll('.orders-head,.orders-main,.orders-sheet'))part.inert=false;
  if(overlayReturnFocus?.isConnected)overlayReturnFocus.focus({preventScroll:true});
  overlayReturnFocus=null;
 }
 let settingsEpsonDirty=false;
 // Only the chosen category is shown. Arrow keys move between the categories.
 function selectTab(tab,focus=false){
  for(const other of tab.parentElement.children){
   const on=other===tab;
   other.setAttribute('aria-selected',on);other.tabIndex=on?0:-1;$(other.getAttribute('aria-controls')).hidden=!on;
  }
  if(focus)tab.focus();
 }
 function setupTabs(list,changed=()=>{}){
  list.addEventListener('click',event=>{const tab=event.target.closest('[role=tab]');if(tab){selectTab(tab);changed()}});
  list.addEventListener('keydown',event=>{
   const step={ArrowRight:1,ArrowLeft:-1}[event.key],tabs=[...list.children];
   if(!step)return;
   event.preventDefault();selectTab(tabs[(tabs.indexOf(event.target)+step+tabs.length)%tabs.length],true);changed();
  });
 }
 function closeSettings(){
  sharedFormDirty=settingsEpsonDirty=false;closeOverlay($('ordersIntegrationPanel'));
 }
 function updateIntegrationLights(){
  const signed=authReady(),config=integrationConfig();
  $('btnOrdersSettings').disabled=!signed;
  const receipts=[...orders.values()].map(o=>o.integrations).filter(Boolean);
  const latestState=keys=>receipts.flatMap(r=>keys.map(key=>r[key])).filter(r=>r&&r.state!=='skipped').sort((a,b)=>Number(b.at)-Number(a.at))[0]?.state;
  for(const [channel,id] of [['print','ordersPrinterStatus'],['sms','ordersSmsStatus'],['email','ordersEmailStatus']]){
   const node=$(id);if(!node)continue;
   const state=latestState(channel==='print'?['print']:channel==='sms'?['sms','readySms']:['email','readyEmail']);
   const hasConfig=config[channel]&&(channel==='print'||config[channel+'Webhook']);
   const unknown=channel!=='print'&&config.sharedUnknown;
   let status=!signed?'Logg inn':unknown?sharedError||'Henter felles innstillinger…':!hasConfig?'Av / ikke konfigurert':state?INTEGRATION_STATES[state]||'Klar':'Klar – ikke testet';
   if(signed&&channel==='print'&&integrationPrintResult)status=integrationPrintResult;
   else if(signed&&channel==='print'&&integrationPrinterProbe)status=integrationPrinterProbe;
   const color=signed&&unknown&&sharedError?'is-error':!signed||!hasConfig&&!(channel==='print'&&(integrationPrintResult||integrationPrinterProbe))?'is-pending':channel==='print'&&integrationPrintResult?(/bekreftet av Epson/.test(status)?'is-active':status.startsWith('Sender')?'is-pending':'is-error'):channel==='print'&&integrationPrinterProbe?(/Tilkobling bekreftet/.test(status)?'is-active':'is-error'):state==='accepted'?'is-active':state==='failed'?'is-error':'is-pending';
   const label=INTEGRATION_LABELS[channel]+': '+status;
   node.disabled=!signed;node.className='orders-light '+color;node.title=label;node.setAttribute('aria-label',label);node.querySelector('.orders-light-tooltip').textContent=label;
  }
 }
 async function sendApprovalWebhook(order){
  if(!authReady()||!BOApprovalIntegrations.notifiable(order)||!BOApprovalIntegrations.queued(order).length)return;
  // Marked ready while the approval message is still being sent: send right after it.
  if(integrationDispatching.has(order.id)){if(order.status==='klar')integrationDispatchAgain.add(order.id);return;}
  integrationDispatching.add(order.id);render();
  try{
   if(!await ensureSharedSettings())throw Error('Felles innstillinger ikke tilgjengelig.');
   if(!await BOApprovalIntegrations.dispatch(order,integrationConfig()))throw Error('BETA Apps Script URL mangler.');
   // A rejected or ready order has left the live streams, so read its small receipt once.
   if(order.status!=='godkjent')await checkIntegrationStatus(order.id,true);
  }catch(error){
   // The receipt may already have arrived on the order stream despite a slow reply.
   const latest=orders.get(order.id);
   if(!latest||BOApprovalIntegrations.queued(latest).length)popup('error','Varsling ikke bekreftet',(sharedKnown?'':'Felles innstillinger kunne ikke hentes. ')+'Åpne bestillingen og velg «Send ventende varsler på nytt» ved behov.');
  }
  finally{
   integrationDispatching.delete(order.id);render();
   if(integrationDispatchAgain.delete(order.id)&&orders.has(order.id))void sendApprovalWebhook(orders.get(order.id));
  }
 }
 async function printApprovedOrder(order,reprint=false){
  if(!authReady()||!BOApprovalIntegrations.eligible(order)||integrationPrinting.has(order.id))return;
  if(!reprint&&order.integrations?.print?.state!=='attempted')return;
  integrationPrinting.add(order.id);integrationPrintResult='Sender til Epson…';render();
  let state='uncertain';
  try{
   await BOBetaEpson.print(order,{reprint});
   state='accepted';integrationPrintResult='Siste utskrift bekreftet av Epson';
   if(reprint)popup('success','Epson-utskrift','Kopi sendt til Epson.');
  }catch(error){
   // Even after network timeout Epson may already have printed. Never auto retry.
   state='uncertain';integrationPrintResult='Utskrift ikke bekreftet – kontroller skriveren';
   const reason=String(error.message||'').slice(0,120);
   if(/^(Ingen kontakt|Tidsavbrudd|HTTP 40[13])/.test(reason))void epsonFailurePopup('Utskriften er ikke bekreftet. Kontroller papiret før du skriver ut kopi.');
   else popup('error','Utskrift ikke bekreftet','Kontroller papiret før du skriver ut kopi. '+reason);
  }finally{
   if(!reprint&&authReady()){
    try{
     const url=await authorizedURL('ORDERS/'+encodeURIComponent(order.id)+'/integrations/print');
     const receipt={state,at:Date.now()};
     const response=await fetch(url+'&print=silent',{method:'PUT',headers:{'Content-Type':'application/json'},body:JSON.stringify(receipt),cache:'no-store',signal:AbortSignal.timeout(6500)});
     if(!response.ok)throw Error('HTTP '+response.status);
     const latest=orders.get(order.id);
     if(latest?.integrations?.eventId===order.integrations.eventId){
      mergeOrder({...latest,integrations:{...latest.integrations,print:receipt}});
      if(adminSharing&&!adminLeader)void adminBroadcast({type:'saved',order:orders.get(order.id)});else broadcastAdminState();
     }
    }catch(error){popup('error','Epson-resultat ikke lagret','Resultatet kunne ikke lagres i Firebase. Kontroller skriveren før ny utskrift.');}
   }
   integrationPrinting.delete(order.id);render();
  }
 }
 function runApprovalIntegrations(order){
  // Only the admin who succeeded with the atomic approval invokes these.
  // Independent asynchronous operations: printer failure cannot block SMS or e-post.
  if(order.integrations?.print?.state==='attempted')void printApprovedOrder(order,false);
  if(BOApprovalIntegrations.queued(order).length)void sendApprovalWebhook(order);
 }
 async function checkIntegrationStatus(id,quiet=false){
  if(!authReady())return;
  try{
   const url=await authorizedURL('ORDERS/'+encodeURIComponent(id)+'/integrations');
   const response=await fetch(url,{cache:'no-store',signal:AbortSignal.timeout(6500)});
   if(!response.ok)throw Error('HTTP '+response.status);
   const result=await response.json(),order=orders.get(id);
   if(order?.integrations?.eventId!==result?.eventId)throw Error('Ukjent hendelse.');
   mergeOrder({...order,integrations:result});render();if(!quiet)popup('success','Varslingsstatus oppdatert','Siste status er hentet fra Firebase.');
  }catch(error){if(!quiet)popup('error','Varslingsstatus','Kunne ikke kontrollere varslingsstatus. Prøv igjen.');}
 }
 function integrationEvents(){
  const panel=$('ordersIntegrationPanel');
  const current=()=>({host:$('integrationHost').value.trim(),scheme:$('integrationScheme').value,deviceId:$('integrationDevice').value.trim(),print:$('integrationPrint').checked});
  BOApprovalIntegrations.dropLegacySettings();
  async function showSettings(){
   if(!authReady())return;
   const c=BOApprovalIntegrations.settings();
   $('integrationHost').value=c.host;$('integrationScheme').value=c.scheme;$('integrationDevice').value=c.deviceId;$('integrationPrint').checked=c.print;
   selectTab($('settingsTabMain'));selectTab($('emailTabAccepted'));
   settingsEpsonDirty=false;openOverlay(panel);fillSharedForm(true);
   if(!await ensureSharedSettings()&&!panel.hidden)popup('error','Felles innstillinger','SMS- og e-postinnstillingene kunne ikke hentes fra Firebase. '+(sharedError||'')+'.',true);
  }
  // SMS and e-post icons show status only. The Epson icon opens the settings.
  for(const id of ['btnOrdersSettings','ordersPrinterStatus'])$(id).onclick=()=>void showSettings();
  $('ordersIntegrationClose').onclick=closeSettings;
  // A click beside the dialog closes it, unless something is unsaved.
  panel.addEventListener('pointerdown',event=>{if(event.target===panel&&!sharedFormDirty&&!settingsEpsonDirty)closeSettings()});
  for(const id of ['integrationPrint','integrationHost','integrationScheme','integrationDevice'])$(id).addEventListener('input',()=>{settingsEpsonDirty=true});
  $('integrationSharedFields').addEventListener('input',()=>{sharedFormDirty=true});
  for(const id of ['integrationTextFields','integrationEmailFields'])$(id).addEventListener('input',()=>{sharedFormDirty=true;updateMessagePreviews()});
  for(const id of ['integrationTextSave','integrationEmailSave'])$(id).onclick=()=>void saveSharedSettings($(id));
  setupTabs($('settingsTabMain').parentElement);setupTabs($('emailTabAccepted').parentElement,updateMessagePreviews);
  $('integrationSharedSave').onclick=()=>void saveSharedSettings();
  $('ordersPopupOk').onclick=closePopup;
  $('integrationSave').onclick=()=>{
   if(!authReady())return;
   try{BOApprovalIntegrations.saveSettings(current());settingsEpsonDirty=false;integrationPrinterProbe='';integrationPrintResult='';updateIntegrationLights();popup('success','Innstillinger lagret','Innstillingene er lagret på denne enheten.',true);}
   catch(error){popup('error','Kunne ikke lagre',/^(Skriveren|Ugyldige)/.test(error.message)?error.message:'Nettleseren kunne ikke lagre innstillingene på denne enheten.',true)}
  };
  $('integrationProbe').onclick=()=>void probeEpson();
  $('ordersPopupRetry').onclick=()=>void probeEpson(popupCurrent);
  updateIntegrationLights();
 }
 // END APPROVAL INTEGRATIONS
 // BEGIN ORDER ALARM
 // Use the existing DEMO alarm asset; custom sound files stay in this browser.
 const DEFAULT_ALARM_URL='../demo/soundreality-police-operation-siren-144229.mp3';
 const ALARM_LOCK='bestillonline-order-alarm-v1:'+ADMIN_UID;
 function pendingAlarmCount(records,now=Date.now()){
  return [...records].filter(order=>order?.status==='mottatt'&&(!approvalDeadline(order)||approvalDeadline(order)>now)).length;
 }
 // Local gate: hold exactly one audio lock while the alarm is playing.
 // Cancellation releases both an acquired lock and a queued lock request.
 function createAlarmGate({locks,scope,play,stop,onError,canFallback}){
  let wanted=false,controller=null,release=null,generation=0;
  function reset(){
   wanted=false;++generation;
   controller?.abort();controller=null;
   release?.();release=null;stop();
  }
  function update(next){
   if(!next){if(wanted)reset();return;}
   if(wanted)return;
   wanted=true;const run=++generation;
   const current=()=>wanted&&run===generation;
   const begin=async()=>{
    if(!current())return;
    let resolveHold;
    const hold=new Promise(resolve=>{resolveHold=resolve;release=resolve});
    try{await play();if(current())await hold;}
    catch(error){if(current()){reset();onError(error)}}
    finally{resolveHold();if(current())reset();}
   };
   if(locks?.request){
    controller=new AbortController();
    try{void locks.request(scope,{mode:'exclusive',signal:controller.signal},begin).catch(error=>{
     if(current()&&error?.name!=='AbortError'){reset();onError(error)}
    });}catch(error){if(current()){reset();onError(error)}}
   }else if(canFallback())void begin();
   else reset();
  }
  return {update,reset};
 }
 let alarmEnabled=true,alarmBlocked=false,alarmPlaying=false,alarmPreview=false,alarmPreviewTimer=null,alarmSuspended=false;
 let alarmAudio=null,alarmObjectURL=null,alarmSoundName='Standardlyd',alarmLoadGeneration=0;
 try{alarmEnabled=sessionStorage.getItem(ALARM_LOCK+':enabled')!=='off'}catch{}
 function getAlarmAudio(){
  if(!alarmAudio){
   alarmAudio=new Audio(DEFAULT_ALARM_URL);alarmAudio.preload='none';alarmAudio.volume=.65;
   alarmAudio.addEventListener('error',()=>{if(alarmPlaying||alarmPreview){alarmGate.reset();alarmBlocked=true;alarmMessage('Lydfilen kunne ikke spilles av. Velg en annen lyd.');updateAlarmUI();}});
  }
  return alarmAudio;
 }
 function stopAlarmAudio(){
  if(alarmPreviewTimer!==null){clearTimeout(alarmPreviewTimer);alarmPreviewTimer=null}
  alarmPreview=false;alarmPlaying=false;
  if(alarmAudio){alarmAudio.pause();try{alarmAudio.currentTime=0}catch{}}
 }
 const alarmGate=createAlarmGate({
  locks:navigator.locks,scope:ALARM_LOCK,
  canFallback:()=>ownsAdminStreams(),
  play:async()=>{const audio=getAlarmAudio();audio.loop=true;await audio.play();alarmPlaying=!audio.paused&&audio.loop;updateAlarmUI()},
  stop:()=>{stopAlarmAudio();updateAlarmUI()},
  onError:()=>{alarmBlocked=true;updateAlarmUI()}
 });
 function currentPendingAlarmCount(){
  if(alarmSuspended||!authReady()||!initialLoaded)return 0;
  // Use authoritative stream membership; do not ring for old paged history
  // or a stale order while a departure is being rechecked.
  const snapshot=sourceSnapshots.get(indexedMode===false?'fallback':'mottatt');
  if(!snapshot)return 0;
  return pendingAlarmCount([...snapshot.values()].map(order=>orders.get(order.id)||order));
 }
 function updateAlarmUI(){
  const button=$('btnOrderSound'),alert=$('ordersSoundAlert');
  if(!button||!alert)return;
  const logged=authReady(),count=currentPendingAlarmCount();
  button.disabled=!logged;
  const label=!logged?'Bestillingslyd: logg inn':!alarmEnabled?'Bestillingslyd: av':alarmBlocked?'Bestillingslyd: trykk Test lyd':alarmPlaying?'Bestillingslyd: ny bestilling':'Bestillingslyd: på';
  button.className='orders-light '+(!logged?'is-pending':count?'is-ringing':alarmEnabled&&!alarmBlocked?'is-active':'is-pending');
  button.title=label;button.setAttribute('aria-label',label);$('ordersSoundTooltip').textContent=label;
  $('ordersSoundEnabled').checked=alarmEnabled;
  // The new order itself is on screen; the line is for sound problems and hidden orders.
  alert.hidden=!count||(alarmEnabled&&!alarmBlocked&&pickupFilter==='ALLE');
  const message=count?(count===1?'1 ubekreftet bestilling':count+' ubekreftede bestillinger')+(alarmBlocked?' · Trykk på lydikonet og Test lyd.':!alarmEnabled?' · Lyd er av.':''):'';
  if(alert.textContent!==message)alert.textContent=message;
 }
 function syncOrderAlarm(){
  alarmGate.update(Boolean(currentPendingAlarmCount()&&alarmEnabled&&!alarmBlocked&&!alarmPreview));
  updateAlarmUI();
 }
 function openAlarmDB(){
  return new Promise((resolve,reject)=>{
   if(typeof indexedDB==='undefined'){reject(Error('Lokal lagring er ikke tilgjengelig'));return}
   const request=indexedDB.open('bestillonline-order-alarm-local-v1',1);
   request.onupgradeneeded=()=>request.result.createObjectStore('settings');
   request.onsuccess=()=>resolve(request.result);
   request.onerror=()=>reject(request.error);request.onblocked=()=>reject(Error('Lokal lagring er blokkert'));
  });
 }
 async function alarmFileStorage(mode,record){
  const db=await openAlarmDB();
  try{return await new Promise((resolve,reject)=>{
   const tx=db.transaction('settings',mode==='read'?'readonly':'readwrite');
   const store=tx.objectStore('settings');
   const req=mode==='read'?store.get('sound'):mode==='delete'?store.delete('sound'):store.put(record,'sound');
   tx.oncomplete=()=>resolve(req.result);tx.onerror=()=>reject(tx.error);tx.onabort=()=>reject(tx.error||Error('Lagring avbrutt'));
  });}finally{db.close()}
 }
 function applyAlarmFile(record){
  alarmGate.reset();stopAlarmAudio();
  if(alarmObjectURL)URL.revokeObjectURL(alarmObjectURL);
  alarmObjectURL=record?.blob?URL.createObjectURL(record.blob):null;
  alarmSoundName=record?.name||'Standardlyd';
  const audio=getAlarmAudio();audio.src=alarmObjectURL||DEFAULT_ALARM_URL;
  $('ordersSoundName').textContent=alarmSoundName;alarmBlocked=false;syncOrderAlarm();
 }
 async function loadAlarmFile(){
  const version=++alarmLoadGeneration;
  try{const record=await alarmFileStorage('read');if(version===alarmLoadGeneration&&record?.blob&&authReady())applyAlarmFile(record)}catch{}
 }
 function alarmMessage(message){$('ordersSoundMessage').textContent=message}
 function previewAlarm(){
  if(!authReady())return;
  alarmGate.reset();stopAlarmAudio();alarmPreview=true;
  const audio=getAlarmAudio();audio.loop=false;
  const done=()=>{stopAlarmAudio();syncOrderAlarm()};
  // play() is called directly from the user's click, satisfying autoplay policy.
  try{Promise.resolve(audio.play()).then(()=>{
   if(!alarmPreview)return;
   alarmBlocked=false;alarmMessage('Lyd virker.');updateAlarmUI();
   alarmPreviewTimer=setTimeout(done,2500);
  }).catch(()=>{stopAlarmAudio();alarmBlocked=true;alarmMessage('Kunne ikke spille av lyd. Sjekk lydfilen og nettleserens lydinnstillinger.');updateAlarmUI()});}
  catch{stopAlarmAudio();alarmBlocked=true;alarmMessage('Kunne ikke spille av lyd.');updateAlarmUI()}
 }
 function alarmEvents(){
  $('btnOrderSound').onclick=()=>{
   if(!authReady())return;
   openOverlay($('ordersSoundPanel'));
  };
  $('ordersSoundClose').onclick=()=>closeOverlay($('ordersSoundPanel'));
  $('ordersSoundPanel').addEventListener('pointerdown',event=>{if(event.target===event.currentTarget)closeOverlay(event.currentTarget)});
  $('ordersSoundEnabled').onchange=event=>{
   alarmEnabled=event.target.checked;alarmBlocked=false;
   try{sessionStorage.setItem(ALARM_LOCK+':enabled',alarmEnabled?'on':'off')}catch{}
   if(!alarmEnabled){alarmGate.reset();stopAlarmAudio();alarmMessage('Bestillingslyd er slått av.')}
   else alarmMessage('Lyd er på. Trykk Test lyd ved behov.');
   syncOrderAlarm();
  };
  $('ordersSoundPreview').onclick=previewAlarm;
  $('ordersSoundFile').onchange=async event=>{
   const file=event.target.files?.[0];event.target.value='';
   if(!file||!authReady())return;
   if(file.size<1||file.size>5*1024*1024||!(/^(audio\/)/i.test(file.type)||/\.(mp3|wav|ogg|m4a)$/i.test(file.name))){
    alarmMessage('Velg en lydfil på maks 5 MB.');return;
   }
   const version=++alarmLoadGeneration,record={blob:file,name:file.name};
   try{await alarmFileStorage('write',record);if(version!==alarmLoadGeneration||!authReady())return;applyAlarmFile(record);alarmMessage('Lyd lagret på denne enheten. Trykk Test lyd.')}
   catch{if(version===alarmLoadGeneration&&authReady()){applyAlarmFile(record);alarmMessage('Lyd valgt, men kunne ikke lagres. Den gjelder til siden lukkes.');}}
  };
  $('ordersSoundReset').onclick=async()=>{
   const version=++alarmLoadGeneration;
   try{await alarmFileStorage('delete');if(version===alarmLoadGeneration&&authReady()){applyAlarmFile(null);alarmMessage('Standardlyd valgt.')}}
   catch{if(version===alarmLoadGeneration&&authReady()){applyAlarmFile(null);alarmMessage('Standardlyd valgt for økten. Lokal lagring kunne ikke slettes.');}}
  };
  updateAlarmUI();
 }
 // END ORDER ALARM
 const ADMIN_STREAM_LOCK='bestillonline-admin-orders-v1:'+ADMIN_UID;
 let adminChannel=null,adminChannelKey=null,adminLockController=null,adminLockRelease=null;
 let adminLeader=false,adminSharing=false,adminShareGeneration=0,adminMessageQueue=Promise.resolve(),adminSendQueue=Promise.resolve();
 const ownsAdminStreams=()=>!adminSharing||adminLeader;
 function closeAdminSharing(){
  ++adminShareGeneration;
  if(adminLockController)adminLockController.abort();
  adminLockController=null;
  if(adminLockRelease)adminLockRelease();
  adminLockRelease=null;
  adminLeader=false;adminSharing=false;adminChannelKey=null;
  if(adminChannel)adminChannel.close();
  adminChannel=null;
  closeStream();
 }
 function adminBroadcast(message){
  const generation=adminShareGeneration;
  const task=adminSendQueue.then(()=>{if(generation===adminShareGeneration)return sendAdminMessage(message)});
  adminSendQueue=task.catch(()=>{});return task;
 }
 async function sendAdminMessage(message){
  const channel=adminChannel,key=adminChannelKey,generation=adminShareGeneration;
  if(!channel||!key||!authReady())return;
  try{
   const iv=crypto.getRandomValues(new Uint8Array(12));
   const ciphertext=await crypto.subtle.encrypt({name:'AES-GCM',iv},key,new TextEncoder().encode(JSON.stringify(message)));
   if(generation===adminShareGeneration&&channel===adminChannel&&authReady())channel.postMessage({iv,ciphertext});
  }catch(error){console.warn('BestillOnline admin channel:',error)}
 }
 function broadcastAdminState(){
  if(!adminLeader||!authReady())return;
  void adminBroadcast({type:'state',ready:initialLoaded,indexedMode,keysReady,keys:[...knownKeys],
   records:[...orders.values()],snapshots:[...sourceSnapshots].map(([label,map])=>[label,[...map.values()]]),
   shared:{known:sharedKnown,live:sharedLive,value:sharedSettings,error:sharedError}});
 }
 async function receiveAdminMessage(event,generation){
  if(generation!==adminShareGeneration||!authReady()||!adminChannelKey)return;
  try{
   const {iv,ciphertext}=event.data||{};
   if(!iv||!ciphertext)return;
   const decoded=await crypto.subtle.decrypt({name:'AES-GCM',iv},adminChannelKey,ciphertext);
   if(generation!==adminShareGeneration||!authReady())return;
   const message=JSON.parse(new TextDecoder().decode(decoded));
   if(message.type==='request'){if(adminLeader)broadcastAdminState();return;}
   if(message.type==='saved'){
    if(adminLeader&&isOrder(message.order,message.order?.id)){
     // Only authenticated tabs share successful server writes. Existing
     // Firebase status guards remain the authority for every mutation.
     mergeOrder(message.order);render();broadcastAdminState();
    }
    return;
   }
   if(message.type!=='state'||adminLeader||!Array.isArray(message.records)||!Array.isArray(message.keys))return;
   if(message.shared?.known)setSharedSettings(message.shared.value??null,message.shared.live===true);
   else if(message.shared)setSharedOffline(String(message.shared.error||''));
   indexedMode=message.indexedMode;
   initialLoaded=message.ready===true;
   if(message.keysReady===true){
    knownKeys=new Set(message.keys);keysReady=true;
    for(const id of orders.keys())if(!knownKeys.has(id)){orders.delete(id);removeHistoryRecord(id);}
   }
   sourceSnapshots.clear();
   for(const [label,records] of message.snapshots||[])sourceSnapshots.set(label,new Map(records.filter(o=>isOrder(o,o?.id)).map(o=>[o.id,o])));
   for(const order of message.records)mergeOrder(order,false);
   connection(initialLoaded?'Tilkoblet · delt fane':'Kobler til…',initialLoaded);
   render();
   if(initialLoaded&&historyForceRefresh&&!historySyncPending){historyForceRefresh=false;void hydrateRecentHistory();}
   if(!initialLoaded) return;
   if(countdownTicker===null)startCountdowns();
  }catch(error){/* Ignore malformed or unauthenticated channel messages. */}
 }
 async function startAdminSharing(){
  if(!authReady()||adminChannel||adminLockController)return;
  if(typeof BroadcastChannel==='undefined'||!navigator.locks?.request||!crypto.subtle){await connectOrders();return;}
  const generation=++adminShareGeneration;
  try{
   // Firebase Auth shares its persisted login across tabs. A refresh token
   // is never sent over the channel, stored separately, or put in a URL.
   const secret=auth.currentUser.refreshToken;
   if(!secret)throw Error('No shared authenticated session');
   const digest=await crypto.subtle.digest('SHA-256',new TextEncoder().encode('BestillOnline admin SSE v1:'+secret));
   const key=await crypto.subtle.importKey('raw',digest,{name:'AES-GCM'},false,['encrypt','decrypt']);
   if(generation!==adminShareGeneration||!authReady())return;
   const scope=ADMIN_STREAM_LOCK+':'+Array.from(new Uint8Array(digest),n=>n.toString(16).padStart(2,'0')).join('');
   adminChannelKey=key;adminChannel=new BroadcastChannel(scope);
   adminSharing=true;
   adminChannel.onmessage=event=>{
    adminMessageQueue=adminMessageQueue.then(()=>receiveAdminMessage(event,generation)).catch(()=>{});
   };
   const controller=new AbortController();adminLockController=controller;
   void adminBroadcast({type:'request'});
   void navigator.locks.request(scope,{mode:'exclusive',signal:controller.signal},async()=>{
    if(controller.signal.aborted||generation!==adminShareGeneration||!authReady())return;
    adminLeader=true;startCountdowns();
    const held=new Promise(resolve=>{adminLockRelease=resolve});
    try{await connectOrders();await held}
    finally{if(generation===adminShareGeneration){closeStream();adminLeader=false;adminLockRelease=null}}
   }).catch(error=>{
    if(generation!==adminShareGeneration||controller.signal.aborted)return;
    closeAdminSharing();if(authReady())void connectOrders();
   });
  }catch(error){
   if(generation!==adminShareGeneration)return;
   closeAdminSharing();if(authReady())await connectOrders();
  }
 }
 function closeStream(){
  ++streamEpoch;
  for(const source of sourceStreams.values())source.close();
  closeSharedStream();
  sourceStreams.clear();sourceSnapshots.clear();readySources.clear();rechecking.clear();
  initialLoaded=false;syncOrderAlarm();keysRequest=null;keysWanted=false;observedKeys=null;loadingHistory=false;
  historySyncPending=false;++historySyncGeneration;
 }
 function isOrder(value,id){
  return typeof id==='string'&&!!value&&typeof value==='object'&&value.id===id&&
    ['mottatt','godkjent','klar','avvist'].includes(value.status);
 }
 // Each filtered stream has its own snapshot. A removal from one query is
 // not a deletion: a new order may leave the 10-order window, or change status.
 function applyStreamPayload(previous,path,value,isPatch){
  let map=new Map(previous);
  function apply(bits,data,patch){
   if(patch&&data&&typeof data==='object'&&!Array.isArray(data)){
    for(const [key,part] of Object.entries(data))apply(bits.concat(key.split('/').filter(Boolean)),part,false);
    return;
   }
   if(!bits.length){
    map=new Map(Object.entries(data&&typeof data==='object'?data:{}).filter(([id,record])=>isOrder(record,id)));
    return;
   }
   const [id,...fields]=bits;
   if(!fields.length){
    if(data===null)map.delete(id);
    else if(isOrder(data,id))map.set(id,data);
    return;
   }
   const old=map.get(id);
   if(!old)return;
   const copy=JSON.parse(JSON.stringify(old));
   let node=copy;
   for(const field of fields.slice(0,-1)){
    if(!node[field]||typeof node[field]!=='object')node[field]={};
    node=node[field];
   }
   const key=fields[fields.length-1];
   if(data===null)delete node[key];else node[key]=data;
   if(isOrder(copy,id))map.set(id,copy);else map.delete(id);
  }
  apply(String(path||'/').split('/').filter(Boolean),value,isPatch);
  return map;
 }
 function activeStreamContains(id){
  return ['mottatt','godkjent'].some(key=>activeStatus(sourceSnapshots.get(key)?.get(id)));
 }
 async function recheckDepartedActive(id,epoch=streamEpoch){
  if(!ownsAdminStreams()||!initialLoaded||localStatusWriteId===id||rechecking.has(id)||activeStreamContains(id)||!activeStatus(orders.get(id)))return;
  rechecking.add(id);
  try{
   const url=await authorizedURL('ORDERS/'+encodeURIComponent(id));
   const response=await fetch(url,{cache:'no-store'});
   if(!response.ok)throw Error('Firebase HTTP '+response.status);
   const current=await response.json();
   if(epoch!==streamEpoch||!authReady())return;
   if(current===null){
    if(!activeStreamContains(id)){orders.delete(id);knownKeys.delete(id);removeHistoryRecord(id);}
   }else mergeOrder(current);
   render();broadcastAdminState();
   // Changed on another device, which is still sending the messages: read the result once.
   if(terminalOrder(current)&&BOApprovalIntegrations.queued(current).length)
    window.setTimeout(()=>{if(epoch===streamEpoch&&orders.has(id))void checkIntegrationStatus(id,true)},15000);
  }catch(error){
   if(epoch===streamEpoch)feedback('Kunne ikke kontrollere endret bestilling: '+error.message,true);
  }finally{if(epoch===streamEpoch)rechecking.delete(id)}
 }
 function updateLiveState(){
  const expected=indexedMode===false?['fallback']:['mottatt','godkjent'];
  const loaded=expected.every(key=>readySources.has(key));
  const becameReady=loaded&&!initialLoaded;
  initialLoaded=loaded;
  if(!loaded)return;
  connection('Tilkoblet',true);
  if(becameReady&&indexedMode!==false){
   for(const order of orders.values()){
    if(activeStatus(order)&&!activeStreamContains(order.id))void recheckDepartedActive(order.id);
   }
  }
  if(becameReady){
   if(indexedMode===false)void syncKnownKeys();
   else void hydrateRecentHistory();
   void finalizeDueOrder();
   void finalizeOverduePending();
  }
 }
 function onStreamEvent(label,event,patch=false){
  try{
   const payload=JSON.parse(event.data);
   const previous=sourceSnapshots.get(label)||new Map();
   const next=applyStreamPayload(previous,payload.path,payload.data,patch);
   sourceSnapshots.set(label,next);
   let membershipChanged=previous.size!==next.size,newOrderSeen=false;
   for(const [id,record] of next){
    if(!knownKeys.has(id))newOrderSeen=true;
    if(!previous.has(id))membershipChanged=true;
    if(previous.get(id)!==record)mergeOrder(record);
   }
   if(label==='fallback'){
    for(const id of previous.keys())if(!next.has(id)){orders.delete(id);removeHistoryRecord(id);membershipChanged=true;}
    if(!patch&&payload.path==='/'){
     for(const id of orders.keys())if(!next.has(id)){orders.delete(id);removeHistoryRecord(id);}
    }
   }else if(label==='mottatt'||label==='godkjent'){
    for(const id of previous.keys())if(!next.has(id)){
     membershipChanged=true;
     if(initialLoaded)void recheckDepartedActive(id);
    }
   }
   if(!patch&&payload.path==='/')readySources.add(label);
   updateLiveState();
   render();
   if(label==='fallback'&&membershipChanged&&initialLoaded)void syncKnownKeys();
   // New active orders already supply their IDs. No extra key-list download per order.
   if(indexedMode!==false&&newOrderSeen&&initialLoaded&&keysReady&&knownKeys.size>100)void requestPrune();
   if(initialLoaded){void finalizeDueOrder();void finalizeOverduePending();}
   if(activeId&&!orders.has(activeId)&&!rechecking.has(activeId))closeSheet();
   broadcastAdminState();
  }catch(error){console.warn('BestillOnline: ugyldig ordreoppdatering',error)}
 }
 // Only IDs, not order contents, are needed for the total and page boundaries.
 // Run on startup/reconnect or changes to membership, never on a timer.
 function syncKnownKeys(){
  if(!authReady())return Promise.resolve(false);
  if(keysRequest){keysWanted=true;return keysRequest;}
  const epoch=streamEpoch;
  keysRequest=(async()=>{
   let ok=false;
   try{
    do{
     keysWanted=false;observedKeys=new Set();
     const url=await authorizedURL('ORDERS');
     const response=await fetch(url+'&shallow=true',{cache:'no-store'});
     if(!response.ok)throw Error('Firebase HTTP '+response.status);
     const raw=await response.json();
     if(epoch!==streamEpoch||!authReady())return false;
     const current=new Set(Object.keys(raw||{}));
     for(const id of observedKeys)current.add(id);
     // A source may be slightly ahead of a key snapshot during a new order.
     for(const snapshot of sourceSnapshots.values())for(const id of snapshot.keys())current.add(id);
     knownKeys=current;keysReady=true;observedKeys=null;
     for(const id of orders.keys())if(!knownKeys.has(id)){orders.delete(id);removeHistoryRecord(id);}
     ok=true;render();broadcastAdminState();
    }while(keysWanted&&epoch===streamEpoch);
    if(initialLoaded&&knownKeys.size>100)void requestPrune();
    return ok;
   }catch(error){
    if(epoch===streamEpoch)feedback('Kunne ikke hente antall bestillinger: '+error.message,true);
    return false;
   }finally{if(epoch===streamEpoch){keysRequest=null;observedKeys=null;}}
  })();
  return keysRequest;
 }
 async function detectStatusIndex(url){
  const response=await fetch(url+'&'+statusQuery('__bestill_index_probe__')+'&limitToFirst=1',{cache:'no-store'});
  if(response.ok)return true;
  const message=await response.text();
  if(response.status===400&&/index/i.test(message))return false;
  throw Error('Kunne ikke kontrollere ordreindeks (Firebase HTTP '+response.status+').');
 }
 async function detectStatusPatch(){
  if(statusPatchProbe)return statusPatchProbe;
  statusPatchProbe=(async()=>{try{
   const response=await BOFirebaseIO.get(DB+'/statusPatchV1.json',{cache:'no-store',credentials:'omit'});
   statusPatchEnabled=response.ok;
  }catch{statusPatchEnabled=false}})();
  return statusPatchProbe;
 }
 let bonusV2Enabled=false,bonusV2Task=null;
 async function detectBonusV2(){
  if(bonusV2Enabled)return true;
  if(!bonusV2Task)bonusV2Task=BOFirebaseIO.get(DB+'/pizzaBonusV2.json',{cache:'no-store',credentials:'omit',signal:AbortSignal.timeout(6500)}).then(r=>bonusV2Enabled=r.ok).catch(()=>false).finally(()=>{bonusV2Task=null});
  return bonusV2Task;
 }
 async function detectBonusRules(){
  if(bonusRulesEnabled)return true;
  if(!bonusRulesProbe)bonusRulesProbe=BOFirebaseIO.get(DB+'/pizzaBonusV1.json',{cache:'no-store',credentials:'omit',signal:AbortSignal.timeout(6500)}).then(r=>bonusRulesEnabled=r.ok).catch(()=>false).finally(()=>{bonusRulesProbe=null});
  return bonusRulesProbe;
 }
 async function readApprovalBonus(phone,v2){
  // Fresh, unshared reads: the original balance is a compare-and-set guard.
  const read=async field=>{
   const response=await fetch(await authorizedURL('customers/'+phone+'/'+field),{cache:'no-store',signal:AbortSignal.timeout(6500)});
   if(!response.ok)throw Error('Kunne ikke kontrollere pizzabonus (HTTP '+response.status+').');
   return response.json();
  };
  const validCount=value=>Number.isInteger(value)&&value>=0&&value<=11;
  const validLast=value=>Number.isSafeInteger(value)&&value>=0;
  if(v2){
   const value=await read('bonus');
   if(value!==null){
    if(!value||!validCount(value.count)||!validLast(value.last))throw Error('Ugyldig pizzabonus.');
    // A zero date may represent a missing legacy field; preserve exact null
    // values for the existing atomic Rules comparison instead of guessing.
    if(value.last>0)return {bonusCount:value.count,lastOrderAt:value.last};
   }
  }
  const [bonusCount,lastOrderAt]=await Promise.all([read('bonusCount'),read('lastOrderAt')]);
  if((bonusCount!==null&&!validCount(bonusCount))||(lastOrderAt!==null&&!validLast(lastOrderAt)))throw Error('Ugyldig eldre pizzabonus.');
  return {bonusCount,lastOrderAt};
 }
 async function connectOrders(){
  if(!authReady()||!ownsAdminStreams())return;
  closeStream();const epoch=streamEpoch;
  connection('Kobler til…');
  void detectStatusPatch();void detectBonusRules();void detectBonusV2();void connectSharedSettings();
  try{
   const url=await authorizedURL('ORDERS');
   if(epoch!==streamEpoch)return;
   if(indexedMode===null){
    const available=await detectStatusIndex(url);
    if(epoch!==streamEpoch)return;
    indexedMode=available;
   }
   const queries=indexedMode?[
    ['mottatt',statusQuery('mottatt')],
    ['godkjent',statusQuery('godkjent')]
   ]:[['fallback',keyQuery+'&limitToLast=101']];
   if(!indexedMode)feedback('Statusindeks mangler i Firebase. Sikker reservemodus laster opptil 101 bestillinger. Publiser .indexOn: status for 10 om gangen.',true);
   for(const [label,query] of queries){
    const source=new EventSource(url+'&'+query);
    sourceStreams.set(label,source);
    const current=()=>epoch===streamEpoch&&sourceStreams.get(label)===source;
    source.addEventListener('put',e=>{if(current())onStreamEvent(label,e,false)});
    source.addEventListener('patch',e=>{if(current())onStreamEvent(label,e,true)});
    source.addEventListener('cancel',()=>{
     if(!current())return;
     readySources.delete(label);initialLoaded=false;source.close();broadcastAdminState();
     connection('Ingen tilgang',false,true);
     feedback('Firebase avviste en ordretilkobling. Kontroller ORDERS-regler og statusindeks.',true);
    });
    source.addEventListener('auth_revoked',()=>{
     if(!current()||authStreamRenewing)return;
     closeStream();broadcastAdminState();connection('Fornyer tilkobling…',false,true);
     authStreamRenewing=true;
     void(async()=>{
      try{if(authReady()){await auth.currentUser.getIdToken(true);await connectOrders();}}
      catch(error){connection('Innlogging utløpt',false,true);feedback('Klarte ikke å fornye ordretilkoblingen.',true);}
      finally{authStreamRenewing=false;}
     })();
    });
    source.onerror=()=>{
     if(!current())return;
     readySources.delete(label);initialLoaded=false;broadcastAdminState();
     if(!document.hidden)connection('Kobler til igjen…');
    };
   }
  }catch(error){
   if(epoch===streamEpoch){connection('Ikke tilkoblet',false,true);feedback(error.message,true);}
  }
 }
 // Read only missing order records from the requested page of known keys.
 // Active records already delivered by SSE are not downloaded a second time.
 async function fetchMissingHistory(keys,epoch){
  const url=await authorizedURL('ORDERS');
  if(epoch!==streamEpoch||!authReady())return false;
  for(let i=0;i<keys.length;){
   if(orders.has(keys[i])){i++;continue;}
   const group=[];
   while(i<keys.length&&group.length<PAGE_SIZE&&!orders.has(keys[i]))group.push(keys[i++]);
   const startAt=encodeURIComponent(JSON.stringify(group[group.length-1]));
   const endAt=encodeURIComponent(JSON.stringify(group[0]));
   const response=await fetch(url+'&'+keyQuery+'&startAt='+startAt+'&endAt='+endAt+'&limitToLast='+PAGE_SIZE,{cache:'no-store'});
   if(!response.ok)throw Error('Firebase HTTP '+response.status);
   const data=await response.json()||{};
   if(epoch!==streamEpoch||!authReady())return false;
   for(const [id,order] of Object.entries(data))if(isOrder(order,id))mergeOrder(order);
   for(const id of group)if(!Object.prototype.hasOwnProperty.call(data,id)&&!orders.has(id))knownKeys.delete(id);
  }
  return true;
 }
 // The two active streams establish readiness before the history read.
 // Reconnect checks the shallow key list, then restores only terminal records.
 // No recent-order SSE, polling, or timer-driven history reads.
 async function hydrateRecentHistory(){
  if(historySyncPending||!authReady()||!initialLoaded)return;
  historySyncPending=true;
  const epoch=streamEpoch,generation=++historySyncGeneration;
  try{
   if(!(await syncKnownKeys())||epoch!==streamEpoch||generation!==historySyncGeneration)return;
   await restoreHistoryCache(epoch);
   if(epoch!==streamEpoch||generation!==historySyncGeneration)return;
   if(!(await fetchMissingHistory(newestKnownKeys().slice(0,visibleLimit),epoch)))return;
   if(epoch!==streamEpoch||generation!==historySyncGeneration)return;
  }catch(error){if(epoch===streamEpoch&&generation===historySyncGeneration)feedback('Kunne ikke hente bestillingshistorikk: '+error.message,true);}
  finally{if(epoch===streamEpoch&&generation===historySyncGeneration){historySyncPending=false;render();broadcastAdminState();}}
 }
 // Fetch at most ten records per query. The shallow key list supplies exact
 // bounds, so already loaded active/history orders can be skipped.
 async function loadOlderOrders(limit=visibleLimit+PAGE_SIZE){
  if(loadingHistory||historySyncPending||pickupFilter!=='ALLE'||!initialLoaded||!authReady())return;
  const epoch=streamEpoch;
  loadingHistory=true;
  const previousLimit=visibleLimit;
  try{
   if(!keysReady&&!(await syncKnownKeys()))return;
   if(epoch!==streamEpoch)return;
   const target=Math.min(knownCount(),limit);
   if(target<=visibleLimit)return;
   const keys=newestKnownKeys().slice(0,target);
   // Restore the requested page before downloading only missing records.
   visibleLimit=target;
   await restoreHistoryCache(epoch);
   if(epoch!==streamEpoch)return;
   if(!(await fetchMissingHistory(keys,epoch))){visibleLimit=previousLimit;return;}
   visibleLimit=target;
  }catch(error){
   if(epoch===streamEpoch){visibleLimit=previousLimit;feedback('Kunne ikke hente eldre bestillinger: '+error.message,true);}
  }finally{if(epoch===streamEpoch){loadingHistory=false;render();broadcastAdminState();}}
 }
 // The list starts clean every day at 00:00 (Europe/Oslo). Unfinished orders always stay, and
 // one that is finished around midnight stays for an hour. Earlier orders open with a button.
 let showEarlier=false,dayStart=0;
 function todayStart(now=Date.now()){
  if(dayStart&&now>=dayStart&&now<dayStart+23*3600000)return dayStart;
  const date=new Intl.DateTimeFormat('en-CA',{timeZone:'Europe/Oslo',year:'numeric',month:'2-digit',day:'2-digit'}).format(new Date(now));
  const start=scheduledPickupTimestamp({mode:'scheduled',time:date+'T00:00'})||0;
  if(dayStart&&start!==dayStart){showEarlier=false;visibleLimit=PAGE_SIZE;}
  return dayStart=start;
 }
 function belongsToday(order,now=Date.now()){
  const start=todayStart(now);
  return !terminalOrder(order)||Math.max(Number(order.createdAt)||0,Number(order.expectedReadyAt)||0)>=start||
   (Number(order.readyAt)||Number(order.rejectedAt)||0)>now-3600000;
 }
 // Counted from the order IDs, which hold the time, also before the order is downloaded.
 function todayCount(){
  const start=todayStart();let count=0;
  for(const id of new Set([...knownKeys,...orders.keys()])){
   const order=orders.get(id);
   if(order?belongsToday(order):Number(/^ord_(\d{13})_/.exec(id)?.[1])>=start)count++;
  }
  return count;
 }
 const listedCount=()=>showEarlier?knownCount():todayCount();
 function newest(){
  return [...orders.values()].filter(order=>isOrder(order,order.id))
   .sort((a,b)=>(Number(b.createdAt)||0)-(Number(a.createdAt)||0)||String(b.id).localeCompare(String(a.id)));
 }
 const orderName=order=>String(order.name||order.customer?.fullName||'Kunde');
 const orderNumber=order=>'#'+String(order.id).slice(-6).toUpperCase();
 const orderItems=order=>Array.isArray(order.items)?order.items:[];
 const lineQuantity=line=>Math.max(1,Number(line.qty)||1);
 const osloDay=value=>new Intl.DateTimeFormat('sv-SE',{timeZone:'Europe/Oslo',year:'numeric',month:'2-digit',day:'2-digit'}).format(new Date(value));
 // Empty for today, so a plain time always means today.
 function dayLabel(value){
  const day=osloDay(value);
  if(day===osloDay(Date.now()))return '';
  if(day===osloDay(Date.now()+86400000))return 'i morgen';
  return new Intl.DateTimeFormat('nb-NO',{timeZone:'Europe/Oslo',day:'numeric',month:'short'}).format(new Date(value));
 }
 function pickupText(order){
  if(pickupKind(order)!=='SENERE')return 'Snarest';
  const time=Number(order.expectedReadyAt)||scheduledPickupTimestamp(order.pickup);
  const day=time?dayLabel(time):'';
  if(order.status==='godkjent')return 'Senere'+(day?', '+day:'');
  return 'Senere, '+(time?(day||'i dag')+' kl. '+fmtTime(time):String(order.pickup?.label||'velg tid'));
 }
 const {choiceLabel,choiceLines,lineNotes}=BOApprovalIntegrations;
 const removedIngredients=line=>Array.isArray(line.removedIngredients)?line.removedIngredients:[];
 function lineSummary(line){
  const parts=[];
  if(line.size?.label)parts.push(String(line.size.label));
  parts.push(...choiceLines(line));
  if(removedIngredients(line).length)parts.push('Uten '+removedIngredients(line).join(', '));
  return parts.concat(lineNotes(line)).filter(Boolean).join(', ');
 }
 // The first two products; "Vis mer.." opens the same window as the card itself.
 function cardProducts(order,detailed){
  const items=orderItems(order);
  return '<div class="order-products"><div class="order-products-lines">'+items.slice(0,2).map(line=>
   '<div class="order-line"><b>'+lineQuantity(line)+' ×</b> <span class="order-line-name">'+safe(line.name||'Produkt')+'</span>'+
   (detailed?' <span>'+safe(lineSummary(line))+'</span>':'')+'</div>').join('')+'</div>'+
   (items.length>2?'<button type="button" class="order-more" aria-label="Vis mer av bestillingen til '+safe(orderName(order))+'">Vis mer..</button>':'')+'</div>';
 }
 const openButton=order=>'<button type="button" class="order-open" data-order-open="'+safe(order.id)+'" aria-label="'+safe('Åpne '+orderNumber(order)+', '+orderName(order)+', '+labelForOrder(order)+', '+money(order.total))+'">'+safe(orderName(order))+'</button>';
 const icon=(paths,width=2)=>'<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="'+width+'" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">'+paths+'</svg>';
 const ICONS={
  bag:'<path d="M5 8h14l1 13H4L5 8Z"/><path d="M8.5 10.5V7a3.5 3.5 0 0 1 7 0v3.5"/>',
  clock:'<circle cx="12" cy="12" r="8.5"/><path d="M12 7v5l3.5 2"/>',
  wait:'<path d="M6 3h12M6 21h12M7.5 3v3.5L12 12l4.5-5.5V3M7.5 21v-3.5L12 12l4.5 5.5V21"/>',
  check:'<path d="m5 12.5 4.5 4.5L19 7.5"/>',
  checks:'<path d="m2 12.5 4.5 4.5L16 7.5M11.5 16.5l.5.5L21.5 7.5"/>',
  cross:'<path d="M6 6l12 12M18 6 6 18"/>',
  phone:'<path d="M6 3h3.5l1.5 5-2 1.5a12 12 0 0 0 5.5 5.5l1.5-2 5 1.5V18a3 3 0 0 1-3 3A15 15 0 0 1 3 6a3 3 0 0 1 3-3Z"/>',
  mail:'<rect x="3" y="5" width="18" height="14" rx="2"/><path d="m4 7 8 6 8-6"/>'
 };
 const stateIcon=order=>icon(ICONS[order.status==='mottatt'?'wait':order.status==='avvist'?'cross':order.status==='klar'?'checks':'check'],2.4);
 // The round icon carries the time: a ring that moves with the countdown, and a pill below it.
 function rowIcon(order,pill){
  const active=activeStatus(order);
  return '<span class="row-icon">'+(active?'<svg class="row-ring" viewBox="0 0 64 64" aria-hidden="true"><circle cx="32" cy="32" r="29"/><circle cx="32" cy="32" r="29" pathLength="100" data-progress-id="'+safe(order.id)+'"/></svg>':'')+
   icon(ICONS[pickupKind(order)==='SENERE'?'clock':'bag'],1.8)+(pill?'<b class="row-pill">'+pill+'</b>':'')+'</span>';
 }
 function orderRow(order,pill,status,body,action=''){
  const readyAt=order.status==='godkjent'||order.status==='klar'?Number(order.expectedReadyAt)||0:0;
  return '<article class="order-row" data-order-row="'+safe(order.id)+'" data-status="'+safe(order.status)+'"'+(readyAt?' data-ready-at="'+readyAt+'"':'')+'>'+rowIcon(order,pill)+
   '<div class="row-main"><div class="row-top">'+openButton(order)+'<span class="row-total">'+money(order.total)+(order.status==='godkjent'?'<small class="row-over" data-over-id="'+safe(order.id)+'" title="Tid siden bestillingen skulle være klar" hidden></small>':'')+'</span></div>'+
   '<div class="row-status">'+stateIcon(order)+'<span>'+status+'</span></div>'+body+action+'</div></article>';
 }
 function newOrderCard(order){
  const timed=visibleApprovalDeadline(order)>0;
  return orderRow(order,timed?'<span data-countdown-id="'+safe(order.id)+'"></span>':'','Venter på svar · '+safe(pickupText(order)),cardProducts(order,false),'<div class="row-action"><button type="button" class="order-answer" tabindex="-1" aria-hidden="true">Åpne</button></div>');
 }
 function workOrderCard(order){
  const waiting=Number(order.expectedReadyAt)>Date.now();
  return orderRow(order,fmtTime(order.expectedReadyAt),'Klar <span data-countdown-id="'+safe(order.id)+'"></span> · '+safe(pickupText(order)),cardProducts(order,false),
   '<div class="row-action">'+(integrationReceipts(order,true)||'<span></span>')+
   '<div class="row-finish"><span class="order-clock"'+(waiting?'':' hidden')+'><b>'+(waiting?remainingClock(order.expectedReadyAt):'')+'</b> <small>igjen</small></span>'+
   '<button class="order-ready" type="button" data-order-ready="'+safe(order.id)+'"'+(waiting?' disabled hidden':'')+' aria-label="Klar til henting: '+safe(orderName(order))+'">Klar</button></div></div>');
 }
 function finishedStatus(order){
  return order.status==='klar'?'Klar':order.rejectReason===TIMEOUT_REASON?'Tidsavbrutt':'Avvist';
 }
 function finishedOrderRow(order){
  // A rejected order was never given a finish time, so it shows when it was placed.
  const time=order.status==='klar'&&Number(order.expectedReadyAt)||Number(order.createdAt)||0;
  const when=time?safe(Math.abs(Date.now()-time)<18*3600000?fmtTime(time):dayLabel(time)||fmtTime(time)):'—';
  return orderRow(order,when,finishedStatus(order),
   '<div class="row-items">'+safe(orderItems(order).map(line=>lineQuantity(line)+' × '+String(line.name||'Produkt')).join(', '))+'</div>',
   pressedReady(order)||canStillNotify(order)?'<div class="row-action">'+(integrationReceipts(order,true)||'<span></span>')+
    '<div class="row-finish"><button class="order-ready" type="button" disabled>'+(pressedReady(order)?icon(ICONS.check,3):'')+'Klar</button></div></div>':integrationReceipts(order,true));
 }
 // Tablets hide their scrollbars, so say in words that there is more below.
 const SCROLL_HINTS=[['ordersMoreList',()=>$('ordersScroll')],['ordersMoreSheet',()=>$('ordersSheetBody')]];
 function updateScrollHints(){
  for(const [id,area] of SCROLL_HINTS){
   const node=area();
   // The bar takes room itself, so leave a margin before it is shown or hidden.
   $(id).hidden=!node.clientHeight||node.scrollHeight-node.clientHeight-node.scrollTop<=24;
  }
 }
 function scrollDown(node){
  node.scrollBy({top:node.clientHeight*.75,behavior:matchMedia('(prefers-reduced-motion: reduce)').matches?'auto':'smooth'});
 }
 function render(){
  syncOrderAlarm();updateIntegrationLights();
  todayStart();
  const all=newest().filter(order=>showEarlier||belongsToday(order)),listed=listedCount();
  const matchesFilter=(order,filter)=>{
   if(filter==='ALLE')return true;
   const active=order.status==='mottatt'||order.status==='godkjent';
   return active&&pickupKind(order)===filter;
  };
  const counts={ALLE:listed,SNAREST:all.filter(order=>matchesFilter(order,'SNAREST')).length,SENERE:all.filter(order=>matchesFilter(order,'SENERE')).length};
  for(const button of $('ordersPickupFilters').querySelectorAll('[data-pickup-filter]')){
   const key=button.dataset.pickupFilter;
   button.setAttribute('aria-pressed',String(key===pickupFilter));
   button.querySelector('[data-filter-count]').textContent=counts[key];
  }
  const matching=all.filter(order=>matchesFilter(order,pickupFilter));
  const deadline=order=>visibleApprovalDeadline(order)||Infinity;
  const fresh=matching.filter(order=>order.status==='mottatt').sort((a,b)=>deadline(a)-deadline(b)||(Number(a.createdAt)||0)-(Number(b.createdAt)||0));
  const working=matching.filter(order=>order.status==='godkjent').sort((a,b)=>(Number(a.expectedReadyAt)||0)-(Number(b.expectedReadyAt)||0));
  // Active orders are always shown; only the finished ones are paged.
  const recent=new Set(all.slice(0,visibleLimit));
  const finished=matching.filter(order=>terminalOrder(order)&&recent.has(order));
  const total=fresh.length+working.length+finished.length;
  const more=$('ordersLoadMore');
  const paged=listed>visibleLimit,earlier=knownCount()>listed;
  if(more){more.hidden=pickupFilter!=='ALLE'||!initialLoaded||(keysReady&&!paged&&!earlier);more.disabled=loadingHistory||historySyncPending;more.textContent=loadingHistory||historySyncPending?'Henter…':keysReady&&!paged?'Vis tidligere bestillinger':'Hent '+Math.min(showEarlier?EARLIER_PAGE:PAGE_SIZE,Math.max(1,listed-visibleLimit))+' til';}
  $('ordersEmpty').hidden=total>0;
  $('ordersEmpty').querySelector('strong').textContent=pickupFilter==='ALLE'?earlier?'Ingen bestillinger i dag':'Ingen bestillinger':pickupFilter==='SNAREST'?'Ingen aktive bestillinger for snarest henting':'Ingen aktive bestillinger til senere';
  const section=(title,body)=>'<section class="orders-group"><h2>'+title+'</h2>'+body+'</section>';
  $('ordersList').innerHTML=
   (fresh.length?section(fresh.length===1?'Ny bestilling':fresh.length+' nye bestillinger',fresh.map(newOrderCard).join('')):'')+
   (working.length?section('Under tilberedning',working.map(workOrderCard).join('')):'')+
   (finished.length?section('Ferdig',finished.map(finishedOrderRow).join('')):'');
  if(activeId&&orders.has(activeId))renderDetails();
  setTimeout(openArrivedOrder);
  updateCountdowns();
  updateScrollHints();
 }
 function pickupKind(order){
  return order?.pickup?.mode==='scheduled'?'SENERE':'SNAREST';
 }
 function orderProductDetails(line){
  const details=[];
  if(line.size?.label)details.push('<div>'+safe(line.size.label)+'</div>');
  for(const group of Array.isArray(line.choices)?line.choices:[]){
   const name=choiceLabel(group.group);
   for(const option of Array.isArray(group.options)?group.options:[]){
    const count=Math.max(1,Number(option.count)||1),price=Number(option.price)||0;
    details.push('<div>'+'<small>'+safe(name)+'</small>'+safe((count>1?count+' × ':'')+String(option.label||''))+
     (price?' <small>'+(price>0?'+ ':'')+money(price)+'</small>':'')+'</div>');
   }
  }
  if(removedIngredients(line).length)details.push('<div class="is-alert">Uten '+safe(removedIngredients(line).join(', '))+'</div>');
  if(lineNotes(line).length)details.push('<div class="is-alert">'+safe(lineNotes(line).join(' · '))+'</div>');
  return details.join('');
 }
 let sheetMode='view',completedId=null;
 // The next order moves up after a save; a double tap must not mark it too.
 let ignoreReadyUntil=0;
 function renderDetails(){
  const o=orders.get(activeId);
  if(!o)return;
  const phone=String(o.phone||o.customer?.phone||'').replace(/[^+\d]/g,''),mail=String(o.email||o.customer?.email||'');
  const pending=o.status==='mottatt',working=o.status==='godkjent',later=pickupKind(o)==='SENERE';
  text('detailTitle',orderName(o));$('detailTitle').title=orderName(o);
  $('detailSub').innerHTML='<b>Henting</b><span>'+(later?'Senere':'Snarest')+'</span>'+(o.pizzaBonus?'<span>Pizzabonus</span>':'')+(o.noSms===true?'<span title="Kunden har slått av SMS">Uten SMS</span>':'');
  const state=$('ordersState'),deadline=pending&&visibleApprovalDeadline(o)>0;
  state.dataset.status=o.status;
  state.innerHTML=stateIcon(o)+'<span>'+(pending?'Venter på svar':working?'Godkjent':finishedStatus(o)+(o.rejectReason&&o.rejectReason!==TIMEOUT_REASON?': '+safe(o.rejectReason):''))+'</span>';
  $('ordersDetail').innerHTML=orderItems(o).map((line,index)=>{
   const quantity=lineQuantity(line),unitPrice=Number(line.unitPrice)||0,bonus=o.pizzaBonus?.index===index;
   return '<article class="sheet-line"><b>'+quantity+' ×</b><div><h3>'+safe(line.name||'Produkt')+'</h3>'+orderProductDetails(line)+
    (bonus?'<div class="is-bonus">Pizzabonus: 1 stor pizza gratis</div>':'')+'</div>'+
    '<div class="sheet-line-price"><strong>'+money(quantity*unitPrice-(bonus?Number(o.pizzaBonus.discount)||0:0))+'</strong>'+
    (quantity>1?'<small>'+quantity+' × '+money(unitPrice)+'</small>':'')+'</div></article>';
  }).join('');
  text('ordersTotal',money(o.total));text('ordersSum',money(o.total));
  $('ordersCustomer').innerHTML=
   (phone?'<a href="tel:'+safe(phone)+'">'+icon(ICONS.phone,1.8)+safe(phone)+'</a>':'')+
   (mail?'<span title="'+safe(mail)+'">'+icon(ICONS.mail,1.8)+'<bdi>'+safe(mail)+'</bdi></span>':'');
  const fact=(label,value,kind='')=>'<div><dt>'+label+'</dt><dd'+kind+'>'+value+'</dd></div>';
  const at=value=>safe((dayLabel(value)+' ').trimStart()+fmtTime(value));
  const wished=later?scheduledPickupTimestamp(o.pickup):null;
  $('ordersFacts').innerHTML=
   fact('Ordre',safe(orderNumber(o)))+
   fact('Bestilt',o.createdAt?at(o.createdAt):'—')+
   (o.acceptedAt?fact('Godkjent',at(o.acceptedAt)):'')+
   fact('Hentetid',o.expectedReadyAt?at(o.expectedReadyAt):later?wished?at(wished):safe(o.pickup?.label||'—'):'Snarest',' class="is-time"');
  $('ordersNotify').innerHTML=pending?'':integrationDetail(o);
  // The question closes by itself when the order is answered or has timed out.
  if(!pending&&sheetMode!=='view'){sheetMode='view';closeOverlay($('ordersAnswer'));}
  $('ordersAnswerBar').hidden=!pending;
  for(const node of document.querySelectorAll('.answer-time'))node.dataset.countdownId=deadline?o.id:'';
  text('ordersAnswerTitle',orderName(o)+', '+money(o.total));
  $('ordersAcceptForm').hidden=!pending||sheetMode!=='accept';
  $('ordersRejectForm').hidden=!pending||sheetMode!=='reject';
  $('ordersAcceptPrepBlock').hidden=later;$('ordersAcceptScheduled').hidden=!later;
  if(later){
   const wish=scheduledPickupTimestamp(o.pickup);
   text('ordersAcceptScheduledTime',wish?'kl. '+fmtTime(wish):String(o.pickup?.label||'—'));
   text('ordersAcceptScheduledDay',wish?dayLabel(wish)||'i dag':'');
  }
  $('ordersActionBar').hidden=pending;
  $('ordersActionBar').innerHTML=pending?'':working||canStillNotify(o)?
   '<div class="sheet-ready">'+icon('<circle cx="12" cy="14" r="7.5"/><path d="M12 14v-4M9.5 2.5h5M12 2.5v4"/>')+'<strong>'+fmtTime(o.expectedReadyAt)+'</strong><b data-countdown-id="'+safe(o.id)+'"></b></div>'+
   // Locked right after approval: a double tap on Godta must not also mark it ready.
   '<button class="orders-primary" type="button" data-action="ready"'+(completedId===o.id?' disabled':'')+'>Klar til henting</button>':
   '<button class="orders-secondary" type="button" data-action="close">Lukk</button>';
  updateAcceptButton();
 }
 // Minutes are chosen by hand for every order; nothing is preselected.
 function updateMinuteChoice(now=Date.now()){
  const minutes=Number($('ordersPrep').value)||0;
  const opening=openingAhead(openingWeek,now);
  text('ordersPrepLabel',opening?'Klar hvor mange minutter etter åpning?':'Klar om hvor mange minutter?');
  text('ordersPrepClock',(opening?'Vi åpner kl. '+fmtTime(opening)+'. ':'')+(minutes?'Klar ca. '+fmtTime((opening||now)+minutes*60000):'Kunden får beskjed om tiden.'));
 }
 function updateAcceptButton(){
  const ready=pickupKind(orders.get(activeId))==='SENERE'||Number($('ordersPrep').value)>0;
  $('ordersConfirmAccept').disabled=localStatusWriteId===activeId||!ready;
  $('ordersConfirmReject').disabled=localStatusWriteId===activeId||!$('ordersRejectReason').value.trim();
 }
 function setMinutes(value){
  $('ordersPrep').value=value?String(Math.min(99,Math.max(1,value))):'';markMinutes();
 }
 function markMinutes(){
  for(const button of $('ordersPrepChoices').children)button.setAttribute('aria-pressed',String(button.value===$('ordersPrep').value));
  updateMinuteChoice();updateAcceptButton();
 }
 function setRejectReason(value){
  $('ordersRejectReason').value=value;markRejectReason();
 }
 function markRejectReason(){
  for(const button of $('ordersRejectChoices').children)button.setAttribute('aria-pressed',String(button.textContent===$('ordersRejectReason').value));
  updateAcceptButton();
 }
 function setSheetMode(mode){
  if(mode===sheetMode)return;
  sheetMode=mode;
  if(activeId)renderDetails();
  if(mode==='view')closeOverlay($('ordersAnswer'));else openOverlay($('ordersAnswer'));
  if(mode==='accept'&&pickupKind(orders.get(activeId))!=='SENERE')void readOpeningWeek().then(()=>updateMinuteChoice(),()=>{});
  updateCountdowns();updateScrollHints();
 }
 function openSheet(id){
  if(!orders.has(id))return;
  knownNew?.add(id);
  activeId=id;sheetMode='view';completedId=null;
  setMinutes(0);setRejectReason('');
  show('ordersSheetOverlay',true);show('ordersSheet',true);
  renderDetails();
  $('ordersSheetBody').scrollTop=0;
  updateCountdowns();updateScrollHints();
  $('ordersSheet').focus({preventScroll:true});
 }
 // A new order opens by itself and closes what is in the way. It waits while another
 // order is being answered and while a setting is typed but not saved.
 // Orders that were already waiting when the page was opened stay in the list.
 let knownNew=null;
 function openArrivedOrder(){
  if(!authReady()||!initialLoaded)return;
  const waiting=[...orders.values()].filter(order=>order.status==='mottatt');
  if(!knownNew)knownNew=new Set(waiting.map(order=>order.id));
  const next=waiting.filter(order=>!knownNew.has(order.id)).sort((a,b)=>(Number(a.createdAt)||0)-(Number(b.createdAt)||0))[0];
  if(!next||pendingAction||sharedSaving||sharedFormDirty||settingsEpsonDirty||
   activeId&&(completedId===activeId||orders.get(activeId)?.status==='mottatt'))return;
  closeSettings();closeOverlay($('ordersSoundPanel'));
  document.querySelector('.orders-menu').open=false;
  openSheet(next.id);
 }
 function closeSheet(){
  const id=activeId;
  if(sheetMode!=='view'){sheetMode='view';closeOverlay($('ordersAnswer'));}
  activeId=null;completedId=null;show('ordersSheetOverlay',false);show('ordersSheet',false);
  if(id)[...document.querySelectorAll('[data-order-open]')].find(node=>node.dataset.orderOpen===id)?.focus({preventScroll:true});
  updateScrollHints();
  setTimeout(openArrivedOrder);
 }
 // Conditional, per-order write. No full /ORDERS download/overwrite for state changes.
 let pendingActionDone=Promise.resolve();
 async function changeStatus(id,status,extra={},automatic=false){
  // An automatic write must not swallow the button press; wait for it to finish.
  while(pendingAction&&automaticReadyBusy&&!automatic)await pendingActionDone;
  if(pendingAction){
   if(automatic||localStatusWriteId===id)return;
   throw Error('En annen bestilling lagres. Prøv igjen.');
  }
  const old=orders.get(id);
  if(!old)throw Error('Bestillingen finnes ikke lenger.');
  if(status==='godkjent'&&old.status!=='mottatt')throw Error('Bestillingen er allerede behandlet.');
  if(status==='godkjent'&&approvalDeadline(old)>0&&Date.now()>=approvalDeadline(old))throw Error('Bekreftelsesfristen er utløpt.');
  const late=status==='klar'&&!automatic&&canStillNotify(old);
  if(status==='klar'&&old.status!=='godkjent'&&!late)throw Error('Bare godkjente bestillinger kan markeres klare.');
  if(status==='avvist'&&old.status!=='mottatt')throw Error('Bare nye bestillinger kan avvises.');
  let finished;pendingActionDone=new Promise(resolve=>{finished=resolve});
  pendingAction=true;localStatusWriteId=id;feedback('');
  try{
   const url=await authorizedURL('ORDERS/'+encodeURIComponent(id));
   if(status==='godkjent')await Promise.all([detectBonusRules(),ensureSharedSettings(),old.pickup?.mode==='scheduled'?null:readOpeningWeek()]);
   else if(status==='avvist'||status==='klar'&&!automatic)await ensureSharedSettings();
   const bonusMode=status==='godkjent'&&bonusRulesEnabled;
   if(status==='godkjent'&&!bonusMode)throw Error('Pizzabonus kunne ikke aktiveres. Kontroller at nye Firebase-regler er publisert (pizzaBonusV1), og prøv igjen. Bestillingen er ikke godkjent.');
   // The status rules only cover a change of status. A late button press keeps it, so it is
   // written under the ETag of the whole order instead.
   const patchMode=!late&&(statusPatchEnabled||bonusMode)&&Number.isFinite(old.statusPublic?.updatedAt)&&typeof crypto.randomUUID==='function';
   if(bonusMode&&!patchMode)throw Error('Ordren mangler gyldig statusversjon. Oppdater siden.');
   let current=old,etag=null;
   if(!patchMode||(adminSharing&&!adminLeader)){
    const response=await fetch(url,{headers:{'X-Firebase-ETag':'true'},cache:'no-store'});
    if(!response.ok)throw Error('Kunne ikke kontrollere bestillingen ('+response.status+').');
    etag=response.headers.get('ETag');
    if(!etag)throw Error('Firebase returnerte ikke ETag. Bestillingen ble ikke endret.');
    current=await response.json();
   }
   if(late&&current?.integrations?.readyAt){mergeOrder(current);render();throw Error('Kunden har allerede fått beskjed.');}
   if(!current||current.status!==old.status)throw Error('Bestillingen ble endret av en annen administrator. Oppdater siden.');
   if(automatic){
    const ready=status==='klar'&&current.status==='godkjent'&&Number(current.expectedReadyAt)>0&&Number(current.expectedReadyAt)+AUTO_READY_AFTER<=Date.now();
    const timedOut=status==='avvist'&&current.status==='mottatt'&&approvalDeadline(current)>0&&Date.now()>=approvalDeadline(current)&&extra.rejectReason===TIMEOUT_REASON;
    if(!ready&&!timedOut)return;
   }
   const changedAt=Math.max(Date.now(),(Number(current.statusPublic?.updatedAt)||0)+1);
   if(status==='godkjent'&&approvalDeadline(current)>0&&changedAt>=approvalDeadline(current))throw Error('Bekreftelsesfristen er utløpt.');
   const next={...current,...extra,status,updatedAt:changedAt};
   if(status==='godkjent'){
    next.acceptedAt=changedAt;
    if(current.pickup?.mode==='scheduled'){
     const selected=scheduledPickupTimestamp(current.pickup);
     if(!selected||selected<=changedAt)throw Error('Valgt hentetid er passert eller ugyldig. Kontakt kunden før du godtar.');
     delete next.prepMinutes;
     next.expectedReadyAt=selected;
     next.pickupTimeAdjusted=false;
    }else{
     const minutes=Number(extra.prepMinutes);
     if(!Number.isInteger(minutes)||minutes<1||minutes>99)throw Error('Skriv inn gyldig tilberedningstid.');
     // Accepted before opening: the kitchen starts at opening time. The minutes are then
     // not the time from now, so they are left out of the messages, as for later orders.
     const opening=openingAhead(openingWeek,changedAt);
     next.expectedReadyAt=(opening||changedAt)+minutes*60000;
     if(opening)delete next.prepMinutes;
     next.pickupTimeAdjusted=false;
    }
   }
   let ready=null;
   if(status==='klar'){
    next.readyAt=changedAt;
    // Only the button tells the customer; the automatic change after AUTO_READY_AFTER does not.
    if(!automatic){
     ready=BOApprovalIntegrations.prepareReady(next,integrationConfig(),crypto.randomUUID(),changedAt);
     next.integrations={...current.integrations,...ready};
    }
   }
   if(status==='avvist'){
    next.rejectedAt=changedAt;
    next.integrations=BOApprovalIntegrations.prepare(next,integrationConfig(),crypto.randomUUID(),changedAt);
   }
   // Update the customer's non-personal status at the same time and under
   // the same ETag as the private order; no additional Firebase write.
   next.statusPublic={status,updatedAt:changedAt,
    ...(status==='godkjent'?{expectedReadyAt:next.expectedReadyAt,...(next.pickupTimeAdjusted?{pickupTimeAdjusted:true}:{})}:{}),
    ...(status==='klar'&&Number(current.statusPublic?.expectedReadyAt)>0?{
     expectedReadyAt:Number(current.statusPublic.expectedReadyAt),
     ...(current.statusPublic.pickupTimeAdjusted?{pickupTimeAdjusted:true}:{})
    }:{}),
    ...(status==='avvist'?{rejectReason:String(extra.rejectReason||'').slice(0,180)}:{})
   };
   let options,writeURL=url;
   if(patchMode){
    // Server-side validation compares the old status and status version atomically.
    // Only mutable status fields are written; items/customer data remain untouched.
    next._statusGuard={nonce:crypto.randomUUID(),from:current.status,version:current.statusPublic.updatedAt};
    if(status==='godkjent')next.integrations=BOApprovalIntegrations.prepare(next,integrationConfig(),next._statusGuard.nonce,changedAt);
    const changes={};
    for(const key of ['status','updatedAt','statusPublic','acceptedAt','prepMinutes','expectedReadyAt','pickupTimeAdjusted','readyAt','rejectedAt','rejectReason','_statusGuard','integrations']){
     if(ready&&key==='integrations')continue;
     if(JSON.stringify(next[key])!==JSON.stringify(current[key]))changes[key]=next[key]??null;
    }
    // Field by field: an approval receipt arriving right now must not be overwritten.
    if(ready)for(const [key,value] of Object.entries(ready))changes['integrations/'+key]=value;
    if(bonusMode){
     const phone=String(current.phone||'').replace(/\D/g,'').replace(/^47(?=\d{8}$)/,'');
     if(!/^[49]\d{7}$/.test(phone))throw Error('Ugyldig mobilnummer for pizzabonus.');
     const [v2,menu]=await Promise.all([detectBonusV2(),getBonusMenu()]);
     const customer=await readApprovalBonus(phone,v2),{sections,sizeLabels}=menu;
     const balance=bonusBalance(customer.bonusCount,customer.lastOrderAt,changedAt),plan=bonusPlan(current.items||[],sections,sizeLabels);
     const reward=current.pizzaBonus;
     if(reward&&(!bonusCanRedeem(balance,plan.count)||plan.index!==reward.index||plan.discount!==reward.discount))throw Error('Pizzabonus er endret eller ugyldig. Be kunden sende en ny bestilling.');
     const gross=(current.items||[]).reduce((sum,x)=>sum+Number(x.qty)*Number(x.unitPrice),0);
     if(!Number.isFinite(gross)||Math.abs(gross-(reward?plan.discount:0)-Number(current.total))>0.01)throw Error('Ugyldig ordretotal.');
     const count=bonusAfterApproval(balance,plan.count,Boolean(reward));
     next._bonusApplied={phone,previousCount:customer.bonusCount??null,previousLastOrderAt:customer.lastOrderAt??null,count,at:changedAt};
     changes._bonusApplied=next._bonusApplied;
     const multi={};for(const [key,value] of Object.entries(changes))multi['ORDERS/'+id+'/'+key]=value;
     multi['customers/'+phone+'/bonusCount']=count;
     multi['customers/'+phone+'/lastOrderAt']=changedAt;
     // The V2 mirror is written only if its public read rules are installed.
     // Legacy installations retain the old atomic approval path.
     if(v2)multi['customers/'+phone+'/bonus']={count,last:changedAt};
     // Customer rule checks original balance/date and new order receipt atomically.
     multi['customers/'+phone+'/_bonusOrder']=id;
     writeURL=await authorizedURL('');
     options={method:'PATCH',headers:{'Content-Type':'application/json'},body:JSON.stringify(multi),cache:'no-store'};
    }else options={method:'PATCH',headers:{'Content-Type':'application/json'},body:JSON.stringify(changes),cache:'no-store'};
   }else options={method:'PUT',headers:{'Content-Type':'application/json','if-match':etag},body:JSON.stringify(next),cache:'no-store'};
   // Firebase rejects print=silent together with if-match (HTTP 400).
   let saved=await fetch(options.headers['if-match']?writeURL:writeURL+'&print=silent',options);
   if(saved.status===400&&!options.headers['if-match'])saved=await fetch(writeURL,options);
   if(bonusMode&&(saved.status===400||saved.status===401||saved.status===403||saved.status===412))throw Error('Pizzabonus kunne ikke lagres (Firebase HTTP '+saved.status+'). Bestillingen er ikke godkjent. Kontroller Firebase-regler og oppdater siden.');
   if(saved.status===412||(patchMode&&(saved.status===401||saved.status===403)))throw Error('Bestillingen ble endret samtidig eller statusreglene avviste endringen. Oppdater siden.');
   if(!saved.ok)throw Error('Kunne ikke lagre status ('+saved.status+').');
   mergeOrder(next);
   if(!automatic&&activeId===id)completedId=id;
   render();
   if(adminSharing&&!adminLeader)void adminBroadcast({type:'saved',order:next});else broadcastAdminState();
   // Successful changes are already reflected in the row; show no success banner.
   // Errors still use feedback() from the calling handlers.
   if(status==='godkjent'){runApprovalIntegrations(next);void finalizeDueOrder();}
   if((status==='avvist'||ready)&&BOApprovalIntegrations.queued(next).length)void sendApprovalWebhook(next);
   // Leave the successful result visible briefly, then return to the order inbox.
   if(!automatic&&activeId===id&&!$('ordersSheet').hidden){
    window.setTimeout(()=>{
     if(completedId===id&&activeId===id){
      closeSheet();
      ignoreReadyUntil=Date.now()+700;
      render();
     }
    },1000);
   }
  }finally{
   pendingAction=false;localStatusWriteId=null;finished();
   if(activeId)updateAcceptButton();
   if(initialLoaded&&!activeStreamContains(id)&&activeStatus(orders.get(id)))void recheckDepartedActive(id);
  }
 }
 // No Cloud Functions: prune while the order receiver is open.
 // Any overflow created while closed is cleaned the next time it opens.
 async function requestPrune(){
  if(!ownsAdminStreams())return;
  if(pruning){pruneWanted=true;return;}
  if(!authReady()||!initialLoaded||!keysReady||knownKeys.size<=100)return;
  pruning=true;const epoch=streamEpoch;
  try{
   // Never remove an active order to enforce the history cap.
   const candidates=[...knownKeys].sort();
   for(const id of candidates){
    if(knownKeys.size<=100||epoch!==streamEpoch||!authReady())break;
    if(activeStreamContains(id)||activeStatus(orders.get(id)))continue;
    const url=await authorizedURL('ORDERS/'+encodeURIComponent(id));
    const response=await fetch(url,{headers:{'X-Firebase-ETag':'true'},cache:'no-store'});
    if(!response.ok)throw Error('Firebase HTTP '+response.status);
    const current=await response.json(),etag=response.headers.get('ETag');
    if(epoch!==streamEpoch||!authReady())return;
    if(current===null){knownKeys.delete(id);orders.delete(id);removeHistoryRecord(id);continue;}
    if(!isOrder(current,id)||activeStatus(current)||!etag){if(isOrder(current,id))mergeOrder(current);continue;}
    // No print=silent: Firebase rejects it on conditional requests.
    const deleted=await fetch(url,{method:'DELETE',headers:{'if-match':etag},cache:'no-store'});
    if(deleted.status===412)continue;
    if(!deleted.ok)throw Error('Firebase HTTP '+deleted.status);
    if(epoch!==streamEpoch)return;
    knownKeys.delete(id);orders.delete(id);removeHistoryRecord(id);
    for(const snapshot of sourceSnapshots.values())snapshot.delete(id);
   }
   render();broadcastAdminState();
  }catch(error){if(epoch===streamEpoch)feedback('Opprydding av gamle bestillinger feilet: '+error.message,true);}
  finally{
   pruning=false;
   const again=pruneWanted;pruneWanted=false;
   if(again&&epoch===streamEpoch&&knownKeys.size>100)void requestPrune();
  }
 }
 // The page's own message line is hidden behind the order sheet and its dialogs.
 function statusError(error){feedback(error.message,true);popup('error','Bestillingen ble ikke endret',error.message,true)}
 function events(){
  alarmEvents();integrationEvents();
  updateNetworkLight();
  window.addEventListener('online',updateNetworkLight);
  window.addEventListener('offline',updateNetworkLight);
  $('btnRefreshOrders').addEventListener('click',()=>{
   // Explicit user-initiated reload: reconnect the Firebase SSE once,
   // with no recurring database or network probes.
   try{sessionStorage.setItem(HISTORY_DB+':refresh','1')}catch{}
   window.location.reload();
  });
  $('ordersPickupFilters').addEventListener('click',event=>{
   const button=event.target.closest('[data-pickup-filter]');
   if(!button||button.dataset.pickupFilter===pickupFilter)return;
   pickupFilter=button.dataset.pickupFilter;
   render();
  });
  const more=$('ordersLoadMore');
  if(more)more.addEventListener('click',()=>{
   const listed=listedCount();
   if(!keysReady||listed>visibleLimit){void loadOlderOrders(visibleLimit+(showEarlier?EARLIER_PAGE:PAGE_SIZE));return;}
   if(loadingHistory||historySyncPending)return;
   showEarlier=true;visibleLimit=listed;
   void loadOlderOrders(listed+EARLIER_PAGE);
  });
  const list=$('ordersScroll');
  let previousScroll=list.scrollTop;
  list.addEventListener('scroll',()=>{
   const down=list.scrollTop>previousScroll;
   previousScroll=list.scrollTop;
   if(down&&pickupFilter==='ALLE'&&!showEarlier&&listedCount()>visibleLimit&&list.scrollHeight-list.scrollTop-list.clientHeight<=32)void loadOlderOrders();
  },{passive:true});
  $('ordersLoginForm').addEventListener('submit',login);
  $('ordersSignOut').onclick=async()=>{closeAdminSharing();await clearHistoryCache();await auth.signOut();logoutView()};
  $('ordersList').addEventListener('click',async event=>{
   const ready=event.target.closest('[data-order-ready]');
   if(ready){
    if(Date.now()<ignoreReadyUntil)return;
    ignoreReadyUntil=Date.now()+700;ready.disabled=true;
    try{await changeStatus(ready.dataset.orderReady,'klar')}catch(error){statusError(error)}
    finally{ignoreReadyUntil=Date.now()+700;updateCountdowns()}
    return;
   }
   const row=event.target.closest('[data-order-row]');
   // The second tap of a double tap on Klar lands on the row.
   if(row&&Date.now()>=ignoreReadyUntil)openSheet(row.dataset.orderRow);
  });
  $('ordersClose').onclick=closeSheet;$('ordersSheetOverlay').onclick=closeSheet;
  for(const [id,area] of SCROLL_HINTS)$(id).onclick=()=>scrollDown(area());
  for(const area of [list,$('ordersSheetBody')])area.addEventListener('scroll',updateScrollHints,{passive:true});
  window.addEventListener('resize',updateScrollHints);
  $('ordersNotify').addEventListener('click',event=>{
   const order=orders.get(activeId);
   if(event.target.closest('[data-integration-copy]')){if(order)void printApprovedOrder(order,true);return;}
   if(event.target.closest('[data-integration-check]')){if(order)void checkIntegrationStatus(activeId);return;}
   if(event.target.closest('[data-integration-retry]')){if(order)void sendApprovalWebhook(order);}
  });
  $('ordersActionBar').addEventListener('click',async event=>{
   const button=event.target.closest('[data-action]');if(!button)return;
   if(button.dataset.action==='close')closeSheet();
   else if(button.dataset.action==='ready'){
    if(Date.now()<ignoreReadyUntil)return;
    try{await changeStatus(activeId,'klar')}catch(error){statusError(error)}
   }
  });
  $('ordersToReject').onclick=()=>setSheetMode('reject');
  $('ordersToAccept').onclick=()=>setSheetMode('accept');
  $('ordersCancelAnswer').onclick=()=>setSheetMode('view');
  $('ordersAnswer').addEventListener('pointerdown',event=>{if(event.target===$('ordersAnswer'))setSheetMode('view')});
  $('ordersPrepChoices').addEventListener('click',event=>{if(event.target.value)setMinutes(Number(event.target.value))});
  $('ordersPrep').addEventListener('input',()=>{$('ordersPrep').value=$('ordersPrep').value.replace(/\D/g,'').replace(/^0+/,'');markMinutes()});
  // Enter only puts the number keypad away; the order is accepted with the button.
  $('ordersPrep').addEventListener('keydown',event=>{if(event.key==='Enter'){event.preventDefault();event.target.blur()}});
  $('ordersPrepMinus').onclick=()=>setMinutes((Number($('ordersPrep').value)||21)-1);
  $('ordersPrepPlus').onclick=()=>setMinutes((Number($('ordersPrep').value)||19)+1);
  $('ordersRejectChoices').addEventListener('click',event=>{if(event.target.closest('button'))setRejectReason(event.target.textContent)});
  $('ordersRejectReason').addEventListener('input',markRejectReason);
  $('ordersAcceptForm').addEventListener('submit',async event=>{
   event.preventDefault();
   const later=orders.get(activeId)?.pickup?.mode==='scheduled',value=Number($('ordersPrep').value);
   if(!later&&(!Number.isInteger(value)||value<1||value>99))return;
   $('ordersConfirmAccept').disabled=true;
   try{await changeStatus(activeId,'godkjent',later?{}:{prepMinutes:value})}
   catch(error){statusError(error)}
   finally{updateAcceptButton()}
  });
  $('ordersRejectForm').addEventListener('submit',async event=>{
   event.preventDefault();const reason=$('ordersRejectReason').value.trim();
   if(!reason)return;
   $('ordersConfirmReject').disabled=true;
   try{await changeStatus(activeId,'avvist',{rejectReason:reason.slice(0,180)})}
   catch(error){statusError(error)}
   finally{updateAcceptButton()}
  });
  document.addEventListener('visibilitychange',()=>{
   if(document.hidden){
    // A hidden leader retains the lock and maintains automatic deadlines.
    if(!adminLeader)stopCountdowns();
   }else{
    startCountdowns();
    syncOrderAlarm();
    if(authReady()){
     const connections=[...sourceStreams.values()];
     if(adminSharing&&!adminLeader)void adminBroadcast({type:'request'});
     else if(!connections.length||connections.some(source=>source.readyState===EventSource.CLOSED))void connectOrders();
     else if(!initialLoaded||connections.some(source=>source.readyState===EventSource.CONNECTING))connection('Kobler til igjen…');
     else connection('Tilkoblet',true);
     if(ownsAdminStreams()&&sharedSource?.readyState===EventSource.CLOSED)void connectSharedSettings();
    }
    void finalizeDueOrder();
    void finalizeOverduePending();
   }
  });
  document.addEventListener('keydown',event=>{if(event.key!=='Escape')return;
   if(popupCurrent)closePopup();
   else if(!$('ordersIntegrationPanel').hidden)closeSettings();
   else if(!$('ordersSoundPanel').hidden)closeOverlay($('ordersSoundPanel'));
   else if(!$('ordersAnswer').hidden)setSheetMode('view');
   else if(!$('ordersSheet').hidden)closeSheet();
  });
 }
 window.addEventListener('pagehide',()=>{alarmSuspended=true;alarmGate.reset();stopAlarmAudio();closeAdminSharing()});
 window.addEventListener('pageshow',event=>{if(event.persisted&&authReady()){alarmSuspended=false;void startAdminSharing();startCountdowns();}});
 events();
 void boot();
})();