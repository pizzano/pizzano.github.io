const test=require('node:test'),assert=require('node:assert/strict'),fs=require('node:fs'),path=require('node:path');
const read=file=>fs.readFileSync(path.join(__dirname,'..',file),'utf8');
const slice=(source,start,end)=>source.slice(source.indexOf(start),source.indexOf(end));
const recentChangeHistory=new Function('const arr=v=>Array.isArray(v)?v:[];'+slice(read('admin/admin.js'),' function recentChangeHistory(',' // The RTDB REST API')+'return recentChangeHistory')();
const missedLiveChanges=new Function('const list=v=>Array.isArray(v)?v:Object.values(v||{});'+slice(read('index/app.js'),'function missedLiveChanges(','async function receiveLiveAnnouncement(')+'return missedLiveChanges')();
const change=value=>[{path:'menu/sections/0/items/0/price',value}];
function publish(latest,version,changes,requiresRefresh=false){
 const previousVersion=latest?.version||1;
 return {version,previousVersion,changes,requiresRefresh,history:recentChangeHistory(latest,previousVersion)};
}
test('a customer catches up on missed changes in order',()=>{
 let latest;for(let v=2;v<=5;v++)latest=publish(latest,v,change(v));
 assert.deepEqual(missedLiveChanges(latest,1).map(x=>x.value),[2,3,4,5]);
 assert.deepEqual(missedLiveChanges(latest,4).map(x=>x.value),[5]);
 assert.equal(missedLiveChanges(latest,99),null);
});
test('a structural or unknown change still requires the whole menu',()=>{
 const full=publish(publish(undefined,2,change(2)),3,[],true),after=publish(full,4,change(4));
 assert.equal(missedLiveChanges(full,2),null);
 assert.equal(missedLiveChanges(after,2),null);
 assert.deepEqual(missedLiveChanges(after,3).map(x=>x.value),[4]);
 assert.equal(missedLiveChanges({version:3,previousVersion:2,requiresRefresh:false},2),null);
});
test('history stays small',()=>{
 let latest;for(let v=2;v<60;v++)latest=publish(latest,v,change('x'.repeat(v%7*90)));
 assert.ok(latest.history.length<=9&&JSON.stringify(latest.history).length<=1500);
});
test('no conditional Firebase write uses print=silent',()=>{
 for(const file of ['admin/admin.js','admin/orders.js'])for(const row of read(file).split('\n'))
  if(row.includes("'if-match':"))assert.ok(!/print=silent|silentFirebaseURL/.test(row),row);
});
