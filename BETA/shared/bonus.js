'use strict';
/* Shared pure pizza bonus calculations. No network or browser dependencies. */
function bonusPlan(items,sections,sizeLabels=[]){
 const arr=v=>Array.isArray(v)?v:Object.values(v||{});
 const products=new Map();
 for(const section of arr(sections))for(const product of arr(section.items))products.set(String(product.id),{section,product});
 let count=0,index=-1,discount=0;
 items.forEach((line,i)=>{
  const match=products.get(String(line.id));if(!match)return;
  const {section,product}=match;
  const size=arr(product.sizes).find(x=>String(x.id)===String(line.size?.id));
  if(!size||!(section.type==='pizza'||/pizza/i.test(section.title||section.name||''))||!/^(stor|store|large|big|büyük)\b/i.test(String(sizeLabels[size.labelId]||size.label||size.name||'')))return;
  const qty=Number(line.qty),price=Number(size.price??product.price);
  if(!Number.isInteger(qty)||qty<1||qty>99||!Number.isFinite(price)||price<=0)return;
  count+=qty;
  if(index<0||price<discount){index=i;discount=price;}
 });
 return {count,index,discount};
}
function bonusBalance(count,last,now=Date.now()){
 return Number(last)>0&&now-Number(last)>=365*86400000?0:Math.min(11,Math.max(0,Math.floor(Number(count)||0)));
}
function bonusCanRedeem(balance,count){return count>0&&balance+count>=11;}
function bonusAfterApproval(balance,count,redeemed){return Math.min(11,balance+count-(redeemed?11:0));}

/* Compare every ordered line with the current menu. Returns '' when prices match. */
function orderPriceIssue(items,menu){
 const arr=v=>Array.isArray(v)?v:Object.values(v||{});
 const products=new Map();
 for(const section of arr(menu?.sections))for(const product of arr(section?.items))products.set(String(product.id),product);
 const groups=new Map(arr(menu?.optionGroups).map(group=>[String(group.id),group]));
 const lines=arr(items);
 if(!lines.length)return 'Bestillingen har ingen varer.';
 for(const line of lines){
  const name='«'+String(line?.name||'Ukjent vare').slice(0,80)+'»';
  const product=products.get(String(line?.id)),qty=Number(line?.qty);
  if(!product)return name+' finnes ikke i menyen.';
  if(!Number.isInteger(qty)||qty<1||qty>99)return name+' har ugyldig antall.';
  const sizes=arr(product.sizes),size=sizes.find(x=>String(x.id)===String(line.size?.id));
  if(sizes.length&&!size)return name+' har en størrelse som ikke finnes i menyen.';
  let price=Number(size?.price??product.price);
  const allowed=new Set([...arr(product.optionGroupIds),...arr(size?.optionGroupIds)].map(String));
  const seen=new Set();
  for(const choice of arr(line.choices)){
   const id=String(choice?.groupId),group=groups.get(id);
   if(!group||!allowed.has(id)||seen.has(id))return name+' har et tilvalg som ikke finnes i menyen.';
   seen.add(id);
   for(const picked of arr(choice.options)){
    const option=arr(group.options).find(x=>String(x.id)===String(picked?.id)),count=Number(picked?.count??1);
    if(!option||!Number.isInteger(count)||count<1||count>30)return name+' har et tilvalg som ikke finnes i menyen.';
    price+=(Number(option.price)||0)*count;
   }
  }
  if(!Number.isFinite(price)||price<0)return name+' mangler gyldig pris i menyen.';
  if(Math.abs(price-Number(line.unitPrice))>0.01||!Number.isFinite(Number(line.unitPrice)))
   return name+' har feil pris: '+Number(line.unitPrice)+' kr i bestillingen, '+price+' kr i menyen.';
 }
 return '';
}
