const test=require('node:test'),assert=require('node:assert/strict'),fs=require('node:fs'),path=require('node:path');
const read=file=>fs.readFileSync(path.join(__dirname,'..',file),'utf8');
const {orderPriceIssue}=new Function(read('shared/bonus.js')+';return {orderPriceIssue}')();
const orders=read('admin/orders.js');
const projection=new Function(orders.slice(orders.indexOf(' function bonusMenuProjection('),orders.indexOf(' function readBonusMenuCache('))+';return bonusMenuProjection')();
const menu=projection({sizeLabels:['Medium','Stor'],
 sections:{a:{type:'pizza',items:{x:{id:'p',price:0,optionGroupIds:['ost'],sizes:[{id:'m',price:169},{id:'s',price:259,optionGroupIds:['saus']}]}}},b:{items:[{id:'d',price:39}]}},
 optionGroups:{0:{id:'ost',options:[{id:'o',price:25}]},1:{id:'saus',options:{0:{id:'h',price:30}}}}});
const pizza=(extra={})=>({id:'p',name:'Pepperoni',qty:1,size:{id:'s'},unitPrice:344,
 choices:[{groupId:'ost',options:[{id:'o',count:1}]},{groupId:'saus',options:[{id:'h',count:2}]}],...extra});
test('correct prices pass, including extras and quantity',()=>{
 assert.equal(orderPriceIssue([pizza(),{id:'d',qty:3,unitPrice:39}],menu),'');
});
test('manipulated price is rejected even when the order total is consistent',()=>{
 assert.match(orderPriceIssue([pizza({unitPrice:1})],menu),/feil pris: 1 kr i bestillingen, 344 kr/);
 for(const unitPrice of [null,undefined,NaN,'x',-5])assert.notEqual(orderPriceIssue([pizza({unitPrice})],menu),'');
});
test('unknown product, size, option, group for another size and bad quantity are rejected',()=>{
 for(const line of [pizza({id:'zzz'}),pizza({size:{id:'zzz'}}),pizza({size:null}),pizza({qty:0}),pizza({qty:1.5}),
  pizza({choices:[{groupId:'ost',options:[{id:'zzz',count:1}]}]}),pizza({choices:[{groupId:'ost',options:[{id:'o',count:-3}]}]}),
  pizza({size:{id:'m'}}),pizza({choices:[{groupId:'ost',options:[]},{groupId:'ost',options:[]}]})])
  assert.notEqual(orderPriceIssue([line],menu),'');
 assert.notEqual(orderPriceIssue([],menu),'');assert.notEqual(orderPriceIssue(null,menu),'');
});
test('approval checks the price before writing, and time alone never marks an order ready',()=>{
 const change=orders.slice(orders.indexOf(' async function changeStatus('));
 assert.ok(change.indexOf('orderPriceIssue(current.items,menu)')>0);
 assert.ok(change.indexOf('orderPriceIssue(current.items,menu)')<change.indexOf("fetch(writeURL+'&print=silent'"));
 assert.doesNotMatch(orders,/changeStatus\([^)]*'klar',\{\},true\)/);
 assert.doesNotMatch(read('index/sepet.js'),/estimatedReady|sannsynligvis klar/);
});
test('default alarm sound is part of BETA',()=>{
 assert.match(orders,/DEFAULT_ALARM_URL='\.\/admin\/alarm\.mp3'/);
 assert.ok(fs.statSync(path.join(__dirname,'../admin/alarm.mp3')).size>1000);
});
