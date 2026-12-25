const test=require('node:test'),assert=require('node:assert/strict'),fs=require('node:fs'),path=require('node:path');
const source=fs.readFileSync(path.join(__dirname,'../index/sepet.js'),'utf8');
const {bonusPlan}=new Function(fs.readFileSync(path.join(__dirname,'../shared/bonus.js'),'utf8')+';return {bonusPlan}')();
const cut=(from,to)=>source.slice(source.indexOf(from),source.indexOf(to));
const sorted=(cart,menu)=>new Function('cart','menu','list',cut('function sortedCartEntries(','function renderCartContents(')+';return sortedCartEntries()')(cart,menu,v=>Array.isArray(v)?v:Object.values(v||{}));
const fingerprint=new Function(cut('function orderSendFingerprint(','async function orderBoundedFetch(')+';return orderSendFingerprint')();
const size={id:'s',label:'Stor',price:200};
const menu={sections:[
 {title:'Pizza',items:[{id:'p1',sizes:[size]},{id:'p2',sizes:[size]}]},
 {title:'Kebab',items:[{id:'k'}]},{title:'Drikke',items:[{id:'d'}]}
]};
const line=id=>({id,qty:1,unitPrice:200,size:id[0]==='p'?size:null});
test('items follow category order, then the order they were added',()=>{
 assert.deepEqual(sorted(['d','p2','gone','k','p1'].map(line),menu).map(e=>e.line.id),['p2','p1','k','d','gone']);
});
test('the order is built after sorting, so the bonus index matches what admin recalculates',()=>{
 const submit=cut('async function submitDraftOrder(','state=await verifySentOrder(previous.id)');
 const sort=submit.indexOf('cart=sortedCartEntries()');
 assert.ok(sort>0&&sort<submit.indexOf('cartBonusPlan()')&&sort<submit.indexOf('const items=cart.map'));
 const cart=sorted(['d','p2','p1'].map(line),menu).map(e=>e.line);
 assert.equal(bonusPlan(cart,menu.sections).index,0);
});
test('a retry matches the pending order regardless of line order, but not changed lines',()=>{
 const order=(ids,index)=>({name:'A',phone:'1',pickup:{mode:'asap'},items:ids.map(line),total:1,pizzaBonus:{index,discount:200}});
 assert.equal(fingerprint(order(['d','p1'],1)),fingerprint(order(['p1','d'],0)));
 assert.notEqual(fingerprint(order(['d','p1'],1)),fingerprint(order(['d','p2'],1)));
});
