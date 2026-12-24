const test=require('node:test'),assert=require('node:assert/strict'),fs=require('node:fs'),path=require('node:path');
const source=fs.readFileSync(path.join(__dirname,'../admin/orders.js'),'utf8');
const pure=source.slice(source.indexOf(' function pendingAlarmCount('),source.indexOf(' let alarmEnabled='));
const {pendingAlarmCount,createAlarmGate}=new Function('approvalDeadline',pure+';return {pendingAlarmCount,createAlarmGate}')(
 order=>order.acceptDeadlineAt||0);
const flush=async()=>{for(let i=0;i<30;i++)await Promise.resolve()};
test('only unconfirmed orders before their deadline ring, including preorders',()=>{
 const now=1000;
 assert.equal(pendingAlarmCount([
  {status:'mottatt',acceptDeadlineAt:1001},{status:'mottatt',acceptDeadlineAt:1000},
  {status:'mottatt'},{status:'godkjent'},{status:'klar'},{status:'avvist'}
 ],now),2);
});
function lockManager(){
 let active=false;const queue=[];
 function run(){
  if(active||!queue.length)return;
  const entry=queue.shift();if(entry.signal.aborted){entry.reject(new DOMException('Aborted','AbortError'));run();return;}
  active=true;Promise.resolve().then(entry.fn).then(entry.resolve,entry.reject).finally(()=>{active=false;run()});
 }
 return {request(scope,{signal},fn){return new Promise((resolve,reject)=>{
  queue.push({signal,fn,resolve,reject});run();
 })}};
}
function fixture(locks,fail=false){
 let playing=false,starts=0,stops=0,errors=0;
 const gate=createAlarmGate({locks,scope:'alarm',canFallback:()=>true,
  play:async()=>{starts++;if(fail)throw Error('Autoplay');playing=true;},
  stop:()=>{stops++;playing=false;},onError:()=>errors++});
 return {gate,stats:()=>({playing,starts,stops,errors})};
}
test('repeated SSE snapshots do not restart the alarm; terminal state stops it',async()=>{
 const a=fixture(lockManager());a.gate.update(true);await flush();a.gate.update(true);await flush();
 assert.equal(a.stats().starts,1);assert.equal(a.stats().playing,true);
 a.gate.update(false);await flush();assert.equal(a.stats().playing,false);
 a.gate.update(true);await flush();assert.equal(a.stats().starts,2);a.gate.reset();
});
test('multiple tabs share one audible alarm with takeover on close',async()=>{
 const locks=lockManager(),a=fixture(locks),b=fixture(locks);
 a.gate.update(true);b.gate.update(true);await flush();
 assert.equal(a.stats().playing,true);assert.equal(b.stats().starts,0);
 a.gate.reset();await flush();assert.equal(b.stats().playing,true);
 b.gate.reset();await flush();assert.equal(b.stats().playing,false);
});
test('a cancelled queued tab never starts a stale alarm',async()=>{
 const locks=lockManager(),a=fixture(locks),b=fixture(locks);
 a.gate.update(true);b.gate.update(true);await flush();b.gate.update(false);a.gate.reset();await flush();
 assert.equal(b.stats().starts,0);
});
test('autoplay rejection releases the lock and another tab can play',async()=>{
 const locks=lockManager(),a=fixture(locks,true),b=fixture(locks);
 a.gate.update(true);b.gate.update(true);await flush();
 assert.equal(a.stats().errors,1);assert.equal(b.stats().playing,true);b.gate.reset();
});
test('fallback works without Web Locks and stops on mute',async()=>{
 const a=fixture(null);a.gate.update(true);await flush();assert.equal(a.stats().playing,true);
 a.gate.update(false);assert.equal(a.stats().playing,false);
});
