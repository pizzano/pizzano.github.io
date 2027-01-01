/* FATIH1 basket feature: cart storage, item handling, suggestions and presentation.
 * Loaded before app.js; shared functions use the page's existing global state.
 */
'use strict';
const CART_KEY='kol-beta-cart-v1';
// The order rules accept at most 500 characters per product line.
const MAX_COMMENT_LENGTH=500;
let cart=loadCart(),editingCartIndex=null;
const calculateCartTotal=items=>items.reduce((sum,line)=>sum+(Number(line.qty)||0)*(Number(line.unitPrice)||0),0);
function cartBonusPlan(){
 const plan=bonusPlan(cart,menu?.sections);
 const phone=fatih1BonusPhone(),cache=fatih1BonusCached(phone);
 return fatih1BonusConsentEnabled()&&cache?.verified&&bonusCanRedeem(bonusBalance(cache.count,cache.lastOrderAt),plan.count)?plan:{...plan,index:-1,discount:0};
}
// The bonus is shown once: inside the free pizza, with its amount in the price column.
function cartBonusNote(discount){
 return '<div class="basket-bonus">'+pickIcon('check')+'<strong>1 gratis stor pizza brukt</strong><b>− '+money(discount)+'</b><small>Du sparer '+money(discount)+'</small></div>';
}
async function refreshCartBonus(){
 const phone=fatih1BonusPhone();
 if(phone&&fatih1BonusConsentEnabled()&&bonusPlan(cart,menu?.sections).count)await fatih1BonusGetOnce(phone);
 if(!$('cartSheet').hidden){if(checkoutStep==='pickup')pickupSummary();else if(checkoutStep==='cart')renderCartContents();}
}
function loadCart(){try{const c=JSON.parse(localStorage.getItem(CART_KEY));return Array.isArray(c)?c:[]}catch{return []}}
function saveCart(){try{if(cart.length)localStorage.setItem(CART_KEY,JSON.stringify(cart));else localStorage.removeItem(CART_KEY)}catch{}renderCartIndicators();updateCartBadges()}

function addToCart(){
 if(!current||$('productSheet').classList.contains('is-sheet-closing'))return;
 if(!productById(current.id)){
  showFatih1Toast('Produktet er ikke lenger tilgjengelig','error');
  closeProductSheet();
  return;
 }
 const availability=getOrderingState();
 const error=optionValidation();
 if(error){
  renderOptions();
  const notice=$('sheetOrderNotice');notice.hidden=false;notice.textContent=error;showFatih1Toast(error,'error');return;
 }
 const size=chosenSize();
 const choices=groupsFor(current,size).map(group=>{
  const ids=selectedIds(group);
  const options=list(group.options).filter(opt=>ids.some(id=>String(id)===String(opt.id))).map(opt=>({
   id:opt.id,label:opt.label||opt.name,price:Number(opt.price)||0,
   count:ids.filter(id=>String(id)===String(opt.id)).length
  }));
  return {groupId:group.id,group:group.title||'',options};
 }).filter(group=>group.options.length);
 const notes=[...selectedKitchenNotes];
 const own=$('comment').value.trim();
 const removed=[...removedIngredients];
 const comment=[...notes,own].filter(Boolean).join('\n');
 if(comment.length>MAX_COMMENT_LENGTH){
  const message='Kommentaren til kjøkkenet er for lang. Maks '+MAX_COMMENT_LENGTH+' tegn, også med valgte merknader.';
  const notice=$('sheetOrderNotice');notice.hidden=false;notice.textContent=message;showFatih1Toast(message,'error');return;
 }
 const entry={id:current.id,name:current.name,size:size?{id:size.id,label:size.label||size.name}:null,
  choices,removedIngredients:removed,quickNotes:notes,comment,qty,unitPrice:currentPrice()};
 const key=line=>JSON.stringify([line.id,line.size?.id,line.choices,line.removedIngredients||[],line.comment]);
 const existing=cart.find(line=>key(line)===key(entry));
 if(editingCartIndex!==null&&cart[editingCartIndex])cart[editingCartIndex]=entry;
 else if(existing)existing.qty=Math.min(99,existing.qty+qty);else cart.push(entry);
 const edited=editingCartIndex!==null;editingCartIndex=null;
 saveCart();
 // Keep the sheet visible until the same 260 ms downward close finishes.
 // Editing returns to the basket; regular adds return to menu, or basket if closed.
 closeProductSheet(()=>{
  if(edited&&fatih1HistoryState()?.view==='product')fatih1HistoryBack();
  else if(!availability.orderable){
   fatih1HistoryWrite({view:'cart',step:'cart'},true);
   hideAll();showCart();
  }else fatih1HistoryToMenu();
 });
 showFatih1Toast(entry.name+(edited?' oppdatert i handlekurven':' lagt i handlekurven'));
}
function renderCartIndicators(){const n=cart.reduce((sum,x)=>sum+(Number(x.qty)||0),0);$('cartCount').hidden=!n;$('cartCount').textContent=n}
// Cart-specific menu data and screen integration live in sepet.js.
function normalizeCartSuggestionRules(value){
 return list(value).map(x=>typeof x==='object'?(x.id??x.value):x).filter(Boolean);
}
function cleanupRetiredCartStorage(){
 try{
  if(!cart.length)localStorage.removeItem(CART_KEY);
  for(const key of ['kol-beta-cart-suggestions-once-v1','kol-beta-cart-dismissed-v1','kol-beta-demo-pickup-v1']){
   if(localStorage.getItem(key)!==null)localStorage.removeItem(key);
  }
 }catch{}
}
function cartBadgeMarkup(amount){
 return amount?'<span class="in-cart">'+amount+' i kurven</span>':'';
}
function refreshCartRecommendationsIfOpen(){
 if(!$('cartSheet').hidden)renderCartRecommendations();
}
function refreshCartAfterMenuRender(){
 renderCartIndicators();
 const review=reconcileCartWithMenu();
 if(!$('cartSheet').hidden){
  renderCartContents();
  if(checkoutStep==='pickup')pickupSummary();
  if(review.repriced)showFatih1Toast('Prisene i handlekurven er oppdatert','info');
 }
}
function updateCartRestaurantBrand(name){
 const node=$('cartRestaurantName');
 if(node)node.textContent=name;
}
function resetCartEditState(){editingCartIndex=null}
function restoreCartEditFromIndex(index){
 if(index!==null&&cart[index])restoreCartLineForEdit(cart[index],index);
}
function cartProductHistoryEditIndex(){return editingCartIndex}
function cartHistoryView(id){
 return id==='cartSheet'?{view:'cart',step:'cart'}:null;
}
function restoreCartHistoryState(state){
 showCart();
 if(state.step&&state.step!=='cart')checkoutNavigate(state.step);
}
function hideCartSheet(){$('cartSheet').hidden=true}
function shouldCartGoBackOnEscape(){
 return !$('cartSheet').hidden&&checkoutStep!=='cart';
}
// Show all eligible products selected by the administrator (maximum ten).
// Preserve the admin's configured order and omit unavailable/already-added items.
function suggestedCartItems(){
 if(!menu||!cart.length)return [];
 const included=new Set(cart.map(line=>String(line.id)));
 const products=new Map(list(menu.sections).filter(section=>section.hidden!==true)
  .flatMap(section=>list(section.items).map(item=>[String(item.id),item])));
 const ids=normalizeCartSuggestionRules(menu.cartSuggestionRules);
 const selected=[],seen=new Set();
 for(const rawId of ids){
  const id=String(rawId);
  if(seen.has(id))continue;
  seen.add(id);
  const item=products.get(id);
  if(!item||included.has(id)||item.hidden||item.soldOut)continue;
  selected.push({item});
  if(selected.length>=10)break;
 }
 return selected;
}
// Suggestions use the current cached catalogue and its normal live updates.
function renderCartRecommendations(){
 const host=$('cartRecommendations'),items=$('cartRecommendationsItems');
 const disclosure=$('cartSuggestionsDisclosure');
 const suggestions=suggestedCartItems();
 host.hidden=!suggestions.length;
 if(!suggestions.length){
  disclosure.open=false;
  items.replaceChildren();
  return;
 }
 // Closed by default: one slim row. The plain list is built when it is opened.
 items.innerHTML=disclosure.open?suggestions.map(({item})=>'<div class="basket-extra"><span>'+esc(item.name)+' <small>'+money(basePrice(item))+'</small></span>'+
  '<button type="button" class="pick-button" data-suggest-add="'+esc(item.id)+'" aria-label="Legg til '+esc(item.name)+'">'+pickIcon('plus')+'Legg til</button></div>').join(''):'';
}
const cartTrashIcon='<svg viewBox="0 0 24 24" aria-hidden="true" fill="none" stroke="currentColor" stroke-width="1.8"><path d="M4 7h16M9 7V4h6v3M6 7l1 13h10l1-13M10 10v7M14 10v7"/></svg>';
const cartEditIcon='<svg viewBox="0 0 24 24" aria-hidden="true" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M4 20h4L19 9l-4-4L4 16z"/></svg>';
// A question keeps its question mark; other titles get a colon.
function choiceTitle(title){const label=String(title||'').replace(/[\s:;]+$/,'')||'Valg';return label+(/[?!]$/.test(label)?'':':')}
// "Ja, takk!" says nothing in the cart, so a yes shows the question itself.
function choiceText(group,option){
 const label=String(option.label||'');
 if(/^ja(?![a-zæøå])/i.test(label.trim()))return String(group.group||'').replace(/\s*\([^)]*\)/g,'').replace(/[\s?!:;]+$/,'')||label;
 return label;
}
// One product in the basket and in the pickup review. Text stands left and all prices stand
// in one column on the right, so they add up downwards. Only the price to pay is bold: the
// sum when something paid was added, otherwise the product's own price.
function cartLineMarkup(line,discount=0,actions='',warning=''){
 const qty=Math.max(1,Number(line.qty)||1),total=qty*(Number(line.unitPrice)||0);
 const sizes=list(productById(line.id)?.sizes),size=line.size?.label;
 const about=[size&&(sizes.length>1||(!sizes.length&&size!=='Standard'))?size:'',!actions&&qty>1?qty+' stk':''].filter(Boolean).join(', ');
 let extras=0,rows='';
 const row=(text,price='',cls='')=>{rows+='<div class="basket-row'+(cls?' '+cls:'')+'"><span>'+esc(text)+'</span>'+(price?'<span>'+price+'</span>':'')+'</div>'};
 for(const group of line.choices||[])for(const option of group.options||[]){
  const count=qty*Math.max(1,Number(option.count)||1),price=count*(Number(option.price)||0);
  extras+=price;
  row((price&&count>1?count+' × ':'')+choiceText(group,option),price?money(price):'');
 }
 for(const name of line.removedIngredients||[])row('Uten '+String(name).toLocaleLowerCase('no'),'','is-removed');
 const comment=String(line.comment||'').split(/\r?\n/).map(note=>note.trim()).filter(Boolean).join(' · ');
 if(comment)row('Kommentar: '+comment);
 if(discount)rows+=cartBonusNote(discount);
 const sum=(extras||discount)&&!warning?'<span class="basket-sum"><small>Sum</small>'+money(total-discount)+'</span>':'';
 return '<div class="basket-title"><strong>'+esc(line.name)+(about?' <span>'+esc(about)+'</span>':'')+'</strong>'+
  '<span class="basket-price'+(sum?'':' is-total')+'">'+(warning?'Må kontrolleres':money(total-extras))+'</span></div>'+rows+
  (actions||sum?'<div class="basket-foot">'+actions+sum+'</div>':'')+warning;
}
// FATIH1: recalculate local cart prices from the current menu. Never discard
// existing selections: removed products/options must be corrected by the guest.
let cartMenuIssues=[],cartPricesChanged=false;
function reconcileCartWithMenu(){
 if(!menu||!Array.isArray(menu.sections))return {issues:[],repriced:false};
 let changed=false,repriced=false;
 const issues=[];
 const write=(obj,key,value)=>{if(obj[key]!==value){obj[key]=value;changed=true}};
 for(let index=0;index<cart.length;index++){
  const line=cart[index];
  const issue=reason=>issues.push({index,reason});
  if(!line||typeof line!=='object'){issue('Ugyldig vare i handlekurven');continue}
  const item=productById(line.id);
  if(!item||item.hidden||item.soldOut){issue('Produktet er ikke lenger tilgjengelig');continue}
  const sizes=list(item.sizes),size=sizes.find(x=>String(x.id)===String(line.size?.id));
  if(sizes.length&&!size){issue('Størrelsen er endret eller fjernet');continue}
  let price=Number(size?.price??item.price),invalid='';
  if(!Number.isFinite(price)||price<0){issue('Produktprisen må kontrolleres');continue}
  const groups=groupsFor(item,size),allowed=new Map(groups.map(g=>[String(g.id),g]));
  const chosen=Array.isArray(line.choices)?line.choices:[];
  const seen=new Set(),updates=[];
  for(const cg of chosen){
   const group=allowed.get(String(cg.groupId));
   if(!group||seen.has(String(group.id))){invalid='Et tidligere tilvalg finnes ikke lenger';break}
   seen.add(String(group.id));
   let countTotal=0;
   const optionUpdates=[];
   for(const co of (Array.isArray(cg.options)?cg.options:[])){
    const option=list(group.options).find(o=>String(o.id)===String(co.id));
    const n=Number(co.count??1),p=Number(option?.price??0);
    if(!option||option.soldOut||!Number.isInteger(n)||n<1||(!group.allowQuantity&&n>1)){
     invalid='Et valgt tillegg er endret eller utsolgt';break;
    }
    if(!Number.isFinite(p)){invalid='Tilleggsprisen må kontrolleres';break}
    price+=p*n;countTotal+=n;
    optionUpdates.push({target:co,label:option.label||option.name||'',price:p});
   }
   if(invalid)break;
   if(countTotal>Math.max(1,Number(group.maxSelections)||1)||
      (group.selectionMode!=='multiple'&&countTotal>1)){
    invalid='Antall tilvalg er ikke lenger gyldig';break;
   }
   updates.push({target:cg,label:group.title||'',options:optionUpdates});
  }
  if(!invalid)for(const group of groups){
   if(!group.required)continue;
   const cg=chosen.find(x=>String(x.groupId)===String(group.id));
   const n=(cg?.options||[]).reduce((sum,x)=>sum+(Number(x.count)||1),0);
   if(n<Math.max(1,Number(group.minSelections)||1)){invalid='Et påkrevd tilvalg mangler';break}
  }
  if(!invalid&&(!Number.isFinite(price)||price<0))invalid='Prisen må kontrolleres';
  if(invalid){issue(invalid);continue}
  if(Number(line.unitPrice)!==price){repriced=true;write(line,'unitPrice',price)}
  write(line,'name',item.name);
  if(size&&line.size)write(line.size,'label',size.label||size.name||'');
  for(const group of updates){
   write(group.target,'group',group.label);
   for(const option of group.options){
    write(option.target,'label',option.label);write(option.target,'price',option.price);
   }
  }
 }
 cartMenuIssues=issues;
 if(repriced)cartPricesChanged=true;
 if(changed)saveCart();
 return {issues,repriced};
}
// The menu's real category order determines display order; the saved cart
// remains untouched so edit, plus/minus and remove still use original indices.
// submitDraftOrder() sends the items in this same order.
function sortedCartEntries(){
 const categoryRank=new Map();
 const sections=Array.isArray(menu?.sections)?menu.sections:[];
 sections.forEach((section,rank)=>{
  for(const item of list(section?.items)){
   const id=String(item?.id);
   if(!categoryRank.has(id))categoryRank.set(id,rank);
  }
 });
 const afterCategories=sections.length;
 return cart.map((line,index)=>({line,index,rank:categoryRank.get(String(line?.id))??afterCategories}))
  .sort((a,b)=>a.rank-b.rank||a.index-b.index);
}
function renderCartContents(){
 const review=reconcileCartWithMenu();
 const bonus=cartBonusPlan(),total=calculateCartTotal(cart)-bonus.discount;
 $('cartFooterAmount').textContent=review.issues.length?'Kontroller':money(total);
 const warning=$('cartPriceNotice');
 warning.hidden=!review.issues.length&&!cartPricesChanged;
 warning.textContent=review.issues.length?'Varer er endret eller ikke tilgjengelige. Rediger eller fjern dem før du fortsetter.':
  cartPricesChanged?'Prisene er oppdatert etter endringer i menyen.':'';
 $('cartNext').disabled=!cart.length||!!review.issues.length;
 const cartTopQuantity=cart.reduce((sum,x)=>sum+(Number(x.qty)||0),0);
 $('cartTopCount').textContent=cartTopQuantity;
 $('cartTopCount').hidden=cartTopQuantity===0;
 $('cartClear').hidden=!cart.length;
 // One frame per menu category, in the menu's own order.
 let html='',category=null;
 for(const {line,index,rank} of sortedCartEntries()){
  const issue=cartMenuIssues.find(entry=>entry.index===index);
  const several=Number(line.qty)>1;
  if(rank!==category){
   html+=(category===null?'':'</section>')+'<section class="basket-group"><h3>'+esc(menu?.sections?.[rank]?.title||'Andre varer')+'</h3>';
   category=rank;
  }
  html+='<article class="basket-line" data-cart-line="'+index+'">'+cartLineMarkup(line,!review.issues.length&&bonus.index===index?bonus.discount:0,
   '<span class="pick-quantity"><button type="button" data-cart-minus="'+index+'" aria-label="'+(several?'Reduser antall':'Fjern produkt')+'">'+(several?pickIcon('minus'):cartTrashIcon)+'</button><b>'+line.qty+'</b>'+
   '<button type="button" data-cart-plus="'+index+'" aria-label="Øk antall">'+pickIcon('plus')+'</button></span>'+
   '<button type="button" class="basket-edit" data-edit="'+index+'" aria-label="Endre '+esc(line.name)+'">'+cartEditIcon+'Endre</button>',
   issue?'<p class="cart-line-warning" role="alert">'+esc(issue.reason)+' · Endre eller fjern varen.</p>':'')+'</article>';
 }
 $('cartItems').innerHTML=html?html+'</section>':'<div class="cart-empty"><span>🛒</span><strong>Handlekurven er tom</strong><p>Velg noe godt fra menyen.</p></div>';
 renderCartRecommendations();
 syncCheckoutAvailability();
}

// One shared source of details for the basket and final pickup review.
function pickupSummary(){
 const bonus=cartBonusPlan();
 // Same cart product card and detail renderer as the basket, read-only here.
 const count=cart.reduce((sum,line)=>sum+(Number(line.qty)||0),0);
 $('draftPickupItemCount').textContent=count+' '+(count===1?'vare':'varer');
 $('draftPickupOrderItems').innerHTML=sortedCartEntries().map(({line,index})=>'<article class="basket-line">'+cartLineMarkup(line,bonus.index===index?bonus.discount:0)+'</article>').join('')+
 '<div class="draft-pickup-line is-total"><strong>Totalt</strong><strong>'+money(calculateCartTotal(cart)-bonus.discount)+'</strong></div>';
}
function showCart(){$('cartSuggestionsDisclosure').open=false;renderCartContents();show('cartSheet');checkoutNavigate('cart');updateOrderingControls();void refreshCartBonus()}

function updateCartBadges(){
 if(!menu)return;
 const totals=new Map();
 for(const line of cart)totals.set(String(line.id),(totals.get(String(line.id))||0)+Number(line.qty||0));
 for(const card of $('menu').querySelectorAll('[data-product-card]')){
  const count=totals.get(String(card.dataset.productCard))||0;
  card.classList.toggle('is-in-cart',count>0);
  card.querySelector('.in-cart')?.remove();
  card.querySelector('.product-info')?.insertAdjacentHTML('beforeend',cartBadgeMarkup(count));
 }
}
function restoreCartLineForEdit(line,index){
 if(String(line.id)!==String(current?.id))return;
 editingCartIndex=index;
 qty=Math.max(1,Math.min(99,Number(line.qty)||1));
 $('quantity').textContent=qty;
 if(line.size?.id!==undefined)selection.size=line.size.id;
 for(const group of groupsFor(current,chosenSize())){
  const found=(line.choices||[]).find(x=>String(x.groupId)===String(group.id));
  if(found){
   selection['group:'+group.id]=found.options.flatMap(opt=>Array.from(
    {length:Math.max(1,Number(opt.count)||1)},()=>String(opt.id)));
  }
 }
 removedIngredients=new Set(line.removedIngredients||[]);
 const allowed=kitchenNotesFor(current);
 selectedKitchenNotes=new Set((line.quickNotes||[]).filter(n=>allowed.includes(n)));
 const raw=String(line.comment||'');
 $('comment').value=raw.split('\n').filter(x=>!selectedKitchenNotes.has(x)).join('\n');
 renderOptions();
 $('addLabel').textContent='Oppdater kurven';
}

function closeProductSheet(onClosed=null){
 editingCartIndex=null;
 const sheet=$('productSheet');
 if(!sheet||sheet.hidden||sheet.classList.contains('is-sheet-closing'))return;
 const finishNavigation=()=>{if(typeof onClosed==='function')onClosed();else fatih1HistoryBack()};
 if(window.matchMedia('(prefers-reduced-motion: reduce)').matches){
  sheet.classList.remove('is-sheet-opening','is-dragging','is-drag-settling');
  sheet.style.removeProperty('--product-drag-y');
  finishNavigation();
  return;
 }
 sheet.classList.remove('is-sheet-opening','is-dragging','is-drag-settling');
 sheet.classList.add('is-sheet-closing');
 let finished=false;
 const finish=()=>{
  if(finished)return;
  finished=true;
  sheet.removeEventListener('animationend',onEnd);
  // Only navigate if this is still the closing sheet, not a later screen.
  if(!sheet.hidden&&sheet.classList.contains('is-sheet-closing'))finishNavigation();
 };
 const onEnd=event=>{
  if(event.target===sheet&&event.animationName==='fatih1SheetFall')finish();
 };
 sheet.addEventListener('animationend',onEnd);
 // Animation events can be dropped when a browser suspends or backgrounds a tab.
 window.setTimeout(finish,370);
}
function cartQuantityForProduct(id){
 return cart.reduce((sum,line)=>sum+(String(line.id)===String(id)?Number(line.qty||0):0),0);
}
function initCartEvents(){
$('plus').onclick=()=>{if(qty>=99){showFatih1Toast('Maks 99 av samme vare','info');return}qty++;$('quantity').textContent=qty;updatePrice();showFatih1Toast('Antall økt til '+qty)};$('minus').onclick=()=>{if(qty<=1)return;qty--;$('quantity').textContent=qty;updatePrice();showFatih1Toast('Antall redusert til '+qty)};
$('add').onclick=addToCart;$('cartOpen').onclick=showCart;$('cartItems').addEventListener('click',e=>{
 const edit=e.target.closest('[data-edit]');
 if(edit){
  const index=Number(edit.dataset.edit);
  if(Number.isInteger(index)&&cart[index]){
   const id=cart[index].id;hideAll();showSheet(id,index);
  }
  return;
 }
 const minus=e.target.closest('[data-cart-minus]'),plus=e.target.closest('[data-cart-plus]');
 if(!minus&&!plus)return;
 const index=Number(minus?minus.dataset.cartMinus:plus.dataset.cartPlus);
 if(!Number.isInteger(index)||index<0||index>=cart.length)return;
 const line=cart[index],name=line.name,previous=Number(line.qty)||0;
 let message='';
 if(plus){
  line.qty=Math.min(99,previous+1);
  if(line.qty===previous)return;
  message=name+': '+line.qty+' i handlekurven';
 }else{
  line.qty=previous-1;
  if(line.qty<=0){cart.splice(index,1);message=name+' fjernet fra handlekurven'}
  else message=name+': '+line.qty+' i handlekurven';
 }
 saveCart();renderCartContents();
 showFatih1Toast(message);
});
$('cartSuggestionsDisclosure').addEventListener('toggle',()=>{
 renderCartRecommendations();
 const panel=$('cartSuggestionsDisclosure');
 if(!panel.open)return;
 // Scroll the cart's own viewport after the expanded choices have been laid out.
 // Keep the preview heading visible at the top so the guest sees the new options.
 requestAnimationFrame(()=>{
  if(!panel.open||$('cartSheet').hidden)return;
  const viewport=$('cartScroll');
  const offset=panel.getBoundingClientRect().top-viewport.getBoundingClientRect().top;
  const target=Math.max(0,Math.min(
   viewport.scrollHeight-viewport.clientHeight,
   viewport.scrollTop+offset-12
  ));
  viewport.scrollTo({
   top:target,
   behavior:window.matchMedia('(prefers-reduced-motion: reduce)').matches?'auto':'smooth'
  });
 });
});
$('cartRecommendationsItems').addEventListener('click',event=>{
 const add=event.target.closest('[data-suggest-add]');
 if(!add)return;
 const item=productById(add.dataset.suggestAdd);if(!item||item.soldOut)return;
 // Use the configured default size and default selections, without opening the product sheet.
 // Optional sauces/extras stay unselected; mandatory groups require valid defaults.
 const sizes=list(item.sizes);
 const size=sizes[Math.min(Math.max(Number(item.defaultSizeIndex)||0,0),Math.max(0,sizes.length-1))];
 const groups=groupsFor(item,size);
 const choices=[];
 let price=Number(size?.price??item.price)||0;
 for(const group of groups){
  const available=list(group.options).filter(opt=>!opt.soldOut);
  const allowed=new Set(available.map(opt=>String(opt.id)));
  const max=Math.max(1,Number(group.maxSelections)||1);
  const min=group.required?Math.max(1,Number(group.minSelections)||1):0;
  const defaults=list(group.defaultOptionIds).map(String).filter(id=>allowed.has(id));
  const selected=group.selectionMode==='multiple'?defaults.slice(0,max):defaults.slice(0,1);
  if(selected.length<min){
   // No valid required default: product detail is necessary before adding.
   hideAll();showSheet(item.id);return;
  }
  const options=available.filter(opt=>selected.includes(String(opt.id))).map(opt=>{
   const count=selected.filter(id=>id===String(opt.id)).length;
   const unit=Number(opt.price)||0;
   price+=unit*count;
   return {id:opt.id,label:opt.label||opt.name,price:unit,count};
  });
  if(options.length)choices.push({groupId:group.id,group:group.title||'',options});
 }
 const line={id:item.id,name:item.name,size:size?{id:size.id,label:size.label||size.name}:null,choices,removedIngredients:[],quickNotes:[],comment:'',qty:1,unitPrice:price};
 const signature=entry=>JSON.stringify([String(entry.id),String(entry.size?.id),entry.choices||[],entry.removedIngredients||[],entry.comment||'']);
 const existing=cart.find(x=>signature(x)===signature(line));
 if(existing)existing.qty=Math.min(99,existing.qty+1);else cart.push(line);
 // The new line appears above the list: keep the list still under the finger.
 const row=$('cartRecommendations'),top=row.getBoundingClientRect().top;
 saveCart();renderCartContents();
 $('cartScroll').scrollTop+=row.getBoundingClientRect().top-top;
 showFatih1Toast(item.name+' lagt i handlekurven');
});
$('cartClear').addEventListener('click',()=>{
 if(!cart.length)return;
 cart=[];saveCart();renderCartContents();
 showFatih1Toast('Handlekurven er tømt');
});

$('cartBrandHome').addEventListener('click',returnToMenu);
$('cartClose').onclick=fatih1HistoryToMenu;
$('sheetClose').onclick=closeProductSheet;
 initCheckoutEvents();
}

/* FATIH1 basket steps: contact, pickup and local order review.
 * Contact details may sync to Firebase; orders are still local-only.
 */
const FATIH1_CONTACT_STORAGE_KEY='kol-beta-demo-contact-v1';
const ORDER_STORAGE_KEY='bestillonline-local-orders-v2';
const LEGACY_ACTIVE_ORDER_KEY='bestillonline-last-sent-order-v1';
const LEGACY_OVERVIEW_HISTORY_KEY='kol-beta-local-order-overviews-v1';
function readLocalData(key,fallback){
 try{const saved=JSON.parse(localStorage.getItem(key)||'null');return saved&&typeof saved==='object'?saved:fallback}
 catch{return fallback}
}
function writeLocalData(key,value){
 try{
  const encoded=JSON.stringify(value);
  // Avoid unnecessary localStorage writes when checkout data is unchanged.
  if(localStorage.getItem(key)!==encoded)localStorage.setItem(key,encoded);
  return true;
 }catch{return false}
}
let customerContact=readLocalData(FATIH1_CONTACT_STORAGE_KEY,{name:'',phone:'',email:''});
// Nothing is chosen for the customer: every order starts without a pickup choice, so it is not stored.
const NO_PICKUP_CHOICE={mode:'',time:'',label:'',day:''};
let pickupSelection={...NO_PICKUP_CHOICE};
let localOrder=null;
let checkoutStep='cart',localOrderExpiryTimer=null;
// Keep order receipts only for their original Oslo calendar day.
const OSLO_ORDER_DATE_FORMAT=new Intl.DateTimeFormat('en-GB',{
 timeZone:'Europe/Oslo',year:'numeric',month:'2-digit',day:'2-digit'
});
function osloOrderDateKey(timestamp){
 const date=new Date(Number(timestamp));
 if(!Number.isFinite(date.getTime()))return '';
 const parts=OSLO_ORDER_DATE_FORMAT.formatToParts(date);
 const part=type=>parts.find(p=>p.type===type)?.value||'';
 return part('year')+'-'+part('month')+'-'+part('day');
}

const OVERVIEW_HISTORY_LIMIT=10;
let overviewCarouselIndex=0,overviewRenderedIDs='',overviewShowHidden=false;
let orderStore={version:2,activeId:null,orders:[]},orderStoreRaw=null,orderStoreDirty=false;
function orderRecordVersion(order){return Number(order?.statusPublic?.updatedAt)||Number(order?.createdAt)||0}
function compactOrderRecord(order,old){
 if(!order||typeof order.id!=='string'||!order.id)return null;
 const createdAt=Number(order.createdAt)||0;
 if(!createdAt||!Number.isFinite(createdAt))return null;
 const statusPublic=order.statusPublic&&typeof order.statusPublic==='object'?order.statusPublic:{status:order.status||'mottatt'};
 const record={
  id:order.id,createdAt,status:order.status||statusPublic.status||'mottatt',statusPublic,
  pickup:order.pickup||{},items:Array.isArray(order.items)?order.items:[],
  total:Number(order.total)||0,
  ...(order.pizzaBonus?{pizzaBonus:order.pizzaBonus}:{}),
  collapsed:Boolean(old?.collapsed??order.collapsed),
  hidden:Boolean(old?.hidden??order.hidden),
  readyAt:Number(order.readyAt)||Number(old?.readyAt)||0
 };
 // Opened from the link in a message: this browser only knows the public status.
 const linkedAt=Number(order.linkedAt)||Number(old?.linkedAt)||0;
 if(linkedAt>0)record.linkedAt=linkedAt;
 const deadline=Number(order.acceptDeadlineAt)||Number(old?.acceptDeadlineAt)||0;
 if(deadline>0)record.acceptDeadlineAt=deadline;
 if(Number(order.expiresAt)>0)record.expiresAt=Number(order.expiresAt);
 if(statusPublic.status==='klar'&&!record.readyAt)record.readyAt=Number(statusPublic.updatedAt)||Date.now();
 return record;
}
function cleanOrderStore(data){
 const activeId=typeof data?.activeId==='string'?data.activeId:null;
 const seen=new Set(),orders=[];
 const list=Array.isArray(data?.orders)?data.orders:[];
 // Retain the active record even if an older cache put it beyond the limit.
 const prioritized=[...list.filter(o=>o?.id===activeId),...list.filter(o=>o?.id!==activeId)];
 for(const order of prioritized){
  if(!order||typeof order.id!=='string'||seen.has(order.id)||!Number.isFinite(Number(order.createdAt))||overviewCardExpired(order)||order.status==='expired')continue;
  seen.add(order.id);orders.push(order);
  if(orders.length===OVERVIEW_HISTORY_LIMIT)break;
 }
 return {version:2,activeId:orders.some(o=>o.id===activeId)?activeId:null,orders};
}
function persistOrderStore(data){
 orderStore=cleanOrderStore(data);
 const encoded=JSON.stringify(orderStore);
 try{
  if(!orderStore.orders.length){
   if(localStorage.getItem(ORDER_STORAGE_KEY)!==null)localStorage.removeItem(ORDER_STORAGE_KEY);
   orderStoreRaw=null;
  }else{
   if(localStorage.getItem(ORDER_STORAGE_KEY)!==encoded)localStorage.setItem(ORDER_STORAGE_KEY,encoded);
   orderStoreRaw=encoded;
  }
  orderStoreDirty=false;
  return true;
 }catch{orderStoreDirty=true;return false}
}
function readOrderStore(){
 try{
  const raw=localStorage.getItem(ORDER_STORAGE_KEY);
  if(raw!==orderStoreRaw&&!orderStoreDirty){
   orderStoreRaw=raw;
   let data=null;try{data=JSON.parse(raw||'null')}catch{}
   orderStore=cleanOrderStore(data);
  }
 }catch{}
 const cleaned=cleanOrderStore(orderStore);
 if(orderStoreDirty||cleaned.activeId!==orderStore.activeId||cleaned.orders.length!==orderStore.orders.length)persistOrderStore(cleaned);
 return orderStore;
}
function initializeOrderStore(){
 const current=readOrderStore();
 const legacyActive=readLocalData(LEGACY_ACTIVE_ORDER_KEY,null);
 const legacyHistory=readLocalData(LEGACY_OVERVIEW_HISTORY_KEY,[]);
 const byId=new Map();
 for(const order of [...current.orders,...(Array.isArray(legacyHistory)?legacyHistory:[]),...(legacyActive?[legacyActive]:[])]){
  if(!order?.id)continue;
  const old=byId.get(order.id);
  const newer=!old||orderRecordVersion(order)>=orderRecordVersion(old)?order:old;
  const other=newer===order?old:order;
  const merged=compactOrderRecord({...other,...newer},old);
  if(merged&&!overviewCardExpired(merged))byId.set(merged.id,merged);
 }
 const activeId=current.activeId||legacyActive?.id||null;
 const orders=[...byId.values()].sort((a,b)=>b.createdAt-a.createdAt);
 const saved=persistOrderStore({activeId,orders});
 // Remove the old copies only after the unified store was successfully saved.
 if(saved){try{localStorage.removeItem(LEGACY_ACTIVE_ORDER_KEY);localStorage.removeItem(LEGACY_OVERVIEW_HISTORY_KEY)}catch{}}
 localOrder=orderStore.orders.find(o=>o.id===orderStore.activeId)||null;
}
function orderOverviewHistory(){return readOrderStore().orders}
function orderOverviewRemember(order){
 if(!order?.id)return;
 const store=readOrderStore();
 const old=store.orders.find(o=>o.id===order.id);
 const fresh=compactOrderRecord(order,old);
 if(!fresh)return;
 const activeId=localOrder?.id||store.activeId;
 persistOrderStore({activeId,orders:old?store.orders.map(o=>o===old?fresh:o):[fresh,...store.orders]});
 if(localOrder?.id===fresh.id)localOrder=orderStore.orders.find(o=>o.id===fresh.id)||localOrder;
 renderOrderOverviewCarousel();
}
function overviewCardExpired(order){
 if(order.hidden)return true; // Legacy permanently dismissed orders.
 const hideAt=orderAutoHideAt(order);
 return !hideAt||Date.now()>=hideAt;
}
// Hide this card in the menu, but keep its local receipt until Oslo midnight.
function hideOrderOverview(id){
 const history=orderOverviewHistory();
 if(!history.some(order=>order.id===id))return;
 persistOrderStore({activeId:readOrderStore().activeId,orders:history.map(order=>
  order.id===id?{...order,collapsed:true}:order
 )});
 overviewShowHidden=false;
 overviewCarouselIndex=0;
 renderOrderOverviewCarousel();
}

/* One shared card layout used by the menu, order popup and local history.
 * Unfinished orders each have one small SSE listener; rendering cards reads localStorage. */
function orderStatusIcon(name){
 const paths={
  check:'<path d="m5 12 4 4L19 6"/>',
  clock:'<circle cx="12" cy="12" r="9"/><path d="M12 6v6l4 3"/>',
  bag:'<path d="M5 9h14l-1 12H6L5 9Z"/><path d="M9 10V7a3 3 0 0 1 6 0v3"/>',
  cross:'<path d="M5 5 19 19M19 5 5 19"/>',
  parcel:'<path d="m3 7 9-4 9 4v10l-9 4-9-4V7Z"/><path d="m3 7 9 5 9-5M12 12v9"/>',
  calendar:'<rect x="3" y="5" width="18" height="16" rx="2"/><path d="M7 3v4M17 3v4M3 10h18"/>',
  coins:'<ellipse cx="12" cy="6" rx="8" ry="3"/><path d="M4 6v6c0 4 16 4 16 0V6M4 12v6c0 4 16 4 16 0v-6"/>'
 };
 return '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">'+(paths[name]||paths.check)+'</svg>';
}
function orderOverviewMarkup(order){
 const state=order.statusPublic||{status:order.status||'mottatt'};
 const status=state.status||order.status||'mottatt';
 const deadline=customerAcceptanceDeadline(order);
 const locallyOverdue=status==='mottatt'&&deadline>0&&Date.now()>=deadline;
 const pending=status==='mottatt'&&!locallyOverdue,approved=status==='godkjent',ready=status==='klar',rejected=status==='avvist';
 const timeout=rejected&&state.rejectReason==='Ikke bekreftet innen 5 minutter';
 const theme=ready?'ready':rejected?'rejected':locallyOverdue?'rejected':approved?'approved':'pending';
 const title=ready?'Bestillingen er klar':rejected?'Bestillingen er avvist':locallyOverdue?'Bekreftelsesfristen er utløpt':approved?'Bestillingen er godkjent':'Ny bestilling';
 const badge=ready?'✓ Klar':rejected?'× Avvist':locallyOverdue?'× Tidsavbrutt':approved?'✓ Bekreftet':'● Venter';
 const glyph=orderStatusIcon(ready?'bag':rejected||locallyOverdue?'cross':approved?'check':'clock');
 const pickup=visiblePickupAt(order);
 const pickupText=pickup?new Intl.DateTimeFormat('nb-NO',{day:'numeric',month:'short',hour:'2-digit',minute:'2-digit',timeZone:'Europe/Oslo'}).format(new Date(pickup)):(order.pickup?.label||(order.linkedAt?'–':'Snarest'));
 const rejectReason=timeout?'Ikke bekreftet innen 5 minutter.':String(state.rejectReason||'').trim();
 const approvedMessage=approved?approvedPickupMessage(order):null;
 const description=rejected?(rejectReason?'Årsak: '+rejectReason:'Restauranten har ikke oppgitt en grunn.'):
  ready?'Maten din er klar. Kom og hent den!':
  approved?approvedMessage.description:'Restauranten har mottatt bestillingen din.';
 const remaining=pending&&deadline>Date.now()?'Tid til bekreftelse: '+shortRemaining(deadline):'';
 const note=ready?'Klar for henting':rejected?('Årsak: '+(rejectReason||'Ingen grunn oppgitt')):
  locallyOverdue?'Ingen bekreftelse innen 5 minutter':approved?approvedMessage.note:remaining||'Venter på bekreftelse';
 const id=esc(String(order.id||'').slice(-6).toUpperCase());
 const items=Array.isArray(order.items)?order.items:[],linked=Boolean(order.linkedAt);
 const quantity=items.reduce((sum,item)=>sum+Math.max(0,Number(item.qty)||0),0);
 const details=items.map((item,index)=>{
  const discount=order.pizzaBonus?.index===index?Number(order.pizzaBonus.discount)||0:0;
  const count=Math.max(1,Number(item.qty)||1);
  const choices=(Array.isArray(item.choices)?item.choices:[]).filter(group=>group.options?.length).map(group=>'<small>'+esc(choiceTitle(group.group)+' '+
   group.options.map(opt=>(Number(opt.count)>1?opt.count+' × ':'')+String(opt.label||opt.name||'')).join(', '))+'</small>').join('');
  const notes=String(item.comment||'').split(/\r?\n/).map(note=>note.trim()).filter(Boolean).join(' · ');
  return '<div class="draft-status-product"><span><strong>'+count+' × '+esc(item.name||'Produkt')+'</strong>'+
   (item.size?.label?'<small>Størrelse: '+esc(item.size.label)+'</small>':'')+
   choices+(item.removedIngredients?.length?'<small>Uten: '+esc(item.removedIngredients.join(', '))+'</small>':'')+
   (notes?'<small>Kommentar: '+esc(notes)+'</small>':'')+
   (discount?'<small>1 gratis stor pizza brukt: − '+money(discount)+'</small>':'')+
   '</span><b>'+money(count*(Number(item.unitPrice)||0)-discount)+'</b></div>';
 }).join('');
 // Green "Klar" is only visual when the estimated pickup time has passed.
 // Firebase status remains "godkjent" until the restaurant confirms "klar".
 const estimatedReady=approved&&pickup>0&&pickup<=Date.now();
 const visualReady=ready||estimatedReady;
 const part=(n,stepLabel)=>'<div class="draft-status-step '+(n===0||n===1&&(approved||ready)||n===2&&visualReady?'is-complete':'')+
  (n===2&&approved&&!estimatedReady?' is-current':'')+(n===1&&(rejected||locallyOverdue)?' is-failed':'')+'"><i aria-hidden="true">'+
  (n===0||n===1&&(approved||ready)||n===2&&visualReady?'✓':n===1&&(rejected||locallyOverdue)?'×':'')+
  '</i><span>'+stepLabel+'</span></div>';
 return '<div class="draft-status-ui" data-visual-status="'+theme+'"'+(locallyOverdue?' data-local-timeout="true"':'')+'>'+
 '<div class="draft-status-head"><span class="draft-status-head-icon" aria-hidden="true">'+glyph+'</span>'+
 '<strong>'+title+'</strong>'+
 '<span class="draft-status-badge">'+badge+'</span></div>'+
 '<div class="draft-status-progress">'+part(0,'Mottatt')+
 '<span class="draft-status-line '+(approved||ready?'is-complete':(rejected||locallyOverdue)?'is-failed':'')+'"></span>'+
 part(1,'Bekreftet')+'<span class="draft-status-line '+(visualReady?'is-complete':'')+'"></span>'+part(2,'Klar')+'</div>'+
 '<div class="draft-status-facts'+(linked?' is-linked':'')+'">'+
 '<div><span class="draft-status-fact-icon">'+orderStatusIcon('parcel')+'</span><span><small>Ordrenummer</small><strong>#'+id+'</strong></span></div>'+
 '<div><span class="draft-status-fact-icon">'+orderStatusIcon('calendar')+'</span><span><small>Hentetid</small><strong>'+esc(pickupText)+'</strong></span></div>'+
 (linked?'':'<div><span class="draft-status-fact-icon">'+orderStatusIcon('coins')+'</span><span><small>Beløp</small><strong>'+money(order.total)+'</strong></span></div>')+
 '</div>'+
 '<div class="draft-status-message"><span class="draft-status-message-icon" aria-hidden="true">'+orderStatusIcon(ready?'bag':(rejected||locallyOverdue)?'cross':'clock')+'</span>'+
 '<span class="draft-status-message-copy"><strong>'+esc(note)+'</strong>'+
 (locallyOverdue?'<small>Dette er ikke bekreftet av restauranten. Kontakt restauranten ved spørsmål.</small>':!rejected&&!ready&&!pending?'<small>'+esc(description)+'</small>':'')+
 '</span></div>'+
 (linked?'':'<details class="draft-status-details"><summary><strong>Vis bestillingen</strong><span>'+quantity+' '+(quantity===1?'vare':'varer')+'</span><span class="draft-status-chevron" aria-hidden="true">⌄</span></summary>'+
 '<div class="draft-status-products">'+details+
 '<div class="draft-status-product draft-status-product-total"><span>Totalt</span><b>'+money(order.total)+'</b></div></div></details>')+
 '</div>';
}

function localOrderOverviewCard(order){
 return '<article class="draft-active-order draft-carousel-slide draft-history-card" data-overview-id="'+esc(order.id)+'">'+
 orderOverviewMarkup(order)+
 '<div class="draft-overview-footer"><button type="button" class="draft-hide-order" data-hide-overview="'+esc(order.id)+'">Skjul bestillingen</button></div></article>';
}

function renderOrderOverviewCarousel(){
 const root=$('draftOrderCarousel'),track=$('draftOrderCarouselTrack'),active=$('draftActiveOrder');
 if(!root||!track||!active)return;
 const activeValid=!!localOrder&&!overviewCardExpired(localOrder)&&localOrder.status!=='expired';
 const history=orderOverviewHistory();
 const activeRecord=activeValid?history.find(o=>o.id===localOrder.id):null;
 const others=history.filter(o=>o.id!==localOrder?.id);
 const allOrders=(activeValid?[{id:localOrder.id,collapsed:Boolean(activeRecord?.collapsed)}]:[])
  .concat(others.map(o=>({id:o.id,collapsed:Boolean(o.collapsed)})));
 const hiddenCount=allOrders.filter(o=>o.collapsed).length;
 if(!hiddenCount)overviewShowHidden=false;
 const activeShown=activeValid&&(!activeRecord?.collapsed||overviewShowHidden);
 const visibleOthers=others.filter(o=>!o.collapsed||overviewShowHidden);
 const IDs=(activeShown?[localOrder.id]:[]).concat(visibleOthers.map(o=>o.id));
 // Rebuild older cards when their status changes, not only when cards come and go.
 const identity=(activeShown?[localOrder.id]:[]).concat(visibleOthers.map(o=>{
  const overdue=(o.statusPublic?.status||o.status)==='mottatt'&&customerAcceptanceDeadline(o)>0&&Date.now()>=customerAcceptanceDeadline(o);
  return o.id+':'+orderRecordVersion(o)+(overdue?':overdue':'');
 })).join('|');
 if(identity!==overviewRenderedIDs){
  overviewRenderedIDs=identity;
  const expanded=new Set([...track.querySelectorAll('.draft-history-card')].filter(node=>node.querySelector('details')?.open).map(node=>node.dataset.overviewId));
  track.querySelectorAll('.draft-history-card').forEach(node=>node.remove());
  track.insertAdjacentHTML('beforeend',visibleOthers.map(localOrderOverviewCard).join(''));
  for(const node of track.querySelectorAll('.draft-history-card'))if(expanded.has(node.dataset.overviewId)&&node.querySelector('details'))node.querySelector('details').open=true;
  overviewCarouselIndex=Math.min(overviewCarouselIndex,Math.max(IDs.length-1,0));
 }
 active.hidden=!activeShown;
 root.hidden=!allOrders.length;
 track.hidden=!IDs.length;
 const heading=$('draftOverviewToggle');
 heading.disabled=!hiddenCount;
 heading.setAttribute('aria-expanded',String(overviewShowHidden));
 const labelCount=hiddenCount||allOrders.length;
 const orderNoun=labelCount===1?'bestilling':'bestillinger';
 $('draftOverviewHiddenLabel').textContent=(overviewShowHidden?'Skjul ':hiddenCount?'Vis ':'')+(!hiddenCount?(labelCount+' '+orderNoun):orderNoun+' ('+labelCount+')');
 // Update locally cached receipts when pickup time passes; no extra Firebase reads.
 // Preserve open <details> elements by updating the message and progress only.
 const cardsById=new Map([...track.querySelectorAll('.draft-history-card')].map(node=>[node.dataset.overviewId,node]));
 for(const order of visibleOthers){
  if((order.statusPublic?.status||order.status)!=='godkjent')continue;
  const message=approvedPickupMessage(order);
  const card=cardsById.get(order.id);
  const title=card?.querySelector('.draft-status-message-copy strong');
  const subtitle=card?.querySelector('.draft-status-message-copy small');
  if(title)title.textContent=message.note;
  if(subtitle)subtitle.textContent=message.description;
  updateEstimatedPickupProgress(card,order);
 }
 const bottom=$('draftOrderCarouselBottom');
 bottom.hidden=IDs.length<2;
 $('draftOrderCarouselPosition').textContent=IDs.length?(overviewCarouselIndex+1)+' / '+IDs.length:'';
 $('draftOrderPrev').disabled=overviewCarouselIndex===0;
 $('draftOrderNext').disabled=overviewCarouselIndex===IDs.length-1;
 if(identity!==root.dataset.identity){
  root.dataset.identity=identity;
  requestAnimationFrame(()=>moveOrderOverview(overviewCarouselIndex,'instant'));
 }
}
function updateHistoryCountdowns(){
 for(const node of $('draftOrderCarouselTrack')?.querySelectorAll('.draft-history-card')||[]){
  const order=orderStore.orders.find(o=>o.id===node.dataset.overviewId);
  if(!order||(order.statusPublic?.status||order.status)!=='mottatt')continue;
  const deadline=customerAcceptanceDeadline(order),title=node.querySelector('.draft-status-message-copy strong');
  if(title&&deadline>Date.now())title.textContent='Tid til bekreftelse: '+shortRemaining(deadline);
 }
}
function moveOrderOverview(index,behavior='smooth'){
 const track=$('draftOrderCarouselTrack');
 const slides=[...track.querySelectorAll('.draft-carousel-slide:not([hidden])')];
 overviewCarouselIndex=Math.max(0,Math.min(index,slides.length-1));
 const slide=slides[overviewCarouselIndex];
 if(slide)track.scrollTo({left:slide.offsetLeft-track.offsetLeft,behavior});
 $('draftOrderCarouselPosition').textContent=slides.length?(overviewCarouselIndex+1)+' / '+slides.length:'';
 $('draftOrderPrev').disabled=overviewCarouselIndex===0;
 $('draftOrderNext').disabled=overviewCarouselIndex===slides.length-1;
}

function osloScheduledPickupAt(order){
 const raw=order?.pickup?.mode==='scheduled'?order.pickup.time:null;
 if(typeof raw!=='string')return 0;
 const match=/^(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2})$/.exec(raw);
 if(!match)return 0;
 const [year,month,day,hour,minute]=match.slice(1).map(Number);
 const wall=Date.UTC(year,month-1,day,hour,minute);
 const valid=new Date(wall);
 if(valid.getUTCFullYear()!==year||valid.getUTCMonth()!==month-1||valid.getUTCDate()!==day||valid.getUTCHours()!==hour||valid.getUTCMinutes()!==minute)return 0;
 const formatter=new Intl.DateTimeFormat('en-GB',{timeZone:'Europe/Oslo',year:'numeric',month:'2-digit',day:'2-digit',hour:'2-digit',minute:'2-digit',hourCycle:'h23'});
 for(const hours of [2,1]){
  const candidate=wall-hours*3600000;
  const parts=formatter.formatToParts(new Date(candidate));
  const part=type=>parts.find(p=>p.type===type)?.value||'';
  if(part('year')+'-'+part('month')+'-'+part('day')+'T'+part('hour')+':'+part('minute')===raw)return candidate;
 }
 return 0;
}
// Older accepted orders may contain a prep-time estimate earlier than the
// customer's pre-order slot. Keep the promised slot unless a later time was confirmed.
function visiblePickupAt(order){
 const scheduled=osloScheduledPickupAt(order);
 const confirmed=Number(order?.statusPublic?.expectedReadyAt)||0;
 return Math.max(scheduled,confirmed);
}

// The estimated pickup time passing does not confirm the restaurant's "klar" status.
function approvedPickupMessage(order){
 const pickup=visiblePickupAt(order);
 if(pickup>0&&pickup<=Date.now())
  return {note:'Klar for henting',description:'Maten er sannsynligvis klar'};
 if(pickup>0){
  const date=new Intl.DateTimeFormat('nb-NO',{day:'numeric',month:'short',hour:'2-digit',minute:'2-digit',timeZone:'Europe/Oslo'}).format(new Date(pickup));
  return {note:'Klar om '+shortRemaining(pickup),description:'Henting '+date};
 }
 return {note:'Bestillingen er godkjent',description:'Restauranten har bekreftet bestillingen.'};
}
// Sync the third step without rebuilding the card or losing expanded order details.
function updateEstimatedPickupProgress(root,order){
 const progress=root?.querySelector('.draft-status-progress');
 const step=progress?.querySelector('.draft-status-step:last-child');
 const line=progress?.querySelectorAll('.draft-status-line')[1];
 if(!step||!line)return;
 const pickup=visiblePickupAt(order);
 const reached=pickup>0&&pickup<=Date.now();
 step.classList.toggle('is-complete',reached);
 step.classList.toggle('is-current',!reached);
 const indicator=step.querySelector('i');
 if(indicator)indicator.textContent=reached?'✓':'';
 line.classList.toggle('is-complete',reached);
}
function orderAutoHideAt(order){
 // A linked order stays through the day it was opened, or its pickup day if later.
 const day=osloOrderDateKey(order?.linkedAt?Math.max(order.linkedAt,visiblePickupAt(order)):order?.createdAt);
 if(!day)return 0;
 const [year,month,date]=day.split('-').map(Number);
 const nextDay=new Date(Date.UTC(year,month-1,date+1)).toISOString().slice(0,10);
 // Resolve Oslo midnight correctly on both normal and DST change days.
 return osloScheduledPickupAt({pickup:{mode:'scheduled',time:nextDay+'T00:00'}});
}
function localOrderExpiresAt(order){
 return orderAutoHideAt(order);
}
function clearActiveOrder(){
 const removedId=localOrder?.id;
 stopCustomerStatus(removedId||null);
 localOrder=null;
 const store=readOrderStore();
 persistOrderStore({activeId:store.activeId===removedId?null:store.activeId,orders:store.orders.filter(o=>o.id!==removedId)});
 if(localOrderExpiryTimer){clearTimeout(localOrderExpiryTimer);localOrderExpiryTimer=null}
 const card=$('draftActiveOrder');if(card)card.hidden=true;
 renderOrderOverviewCarousel();

}
function scheduleActiveOrderExpiry(){
 if(localOrderExpiryTimer){clearTimeout(localOrderExpiryTimer);localOrderExpiryTimer=null}
 if(!localOrder)return false;
 const expiresAt=localOrderExpiresAt(localOrder);
 if(!expiresAt)return false;
 const remaining=expiresAt-Date.now();
 if(remaining<=0){clearActiveOrder();return true}
 localOrderExpiryTimer=setTimeout(()=>{
  localOrderExpiryTimer=null;
  if(localOrder&&localOrderExpiresAt(localOrder)<=Date.now()){
   clearActiveOrder();
  }else scheduleActiveOrderExpiry();
 },Math.min(remaining,2147483647));
 return false;
}
function shortRemaining(time){
 const seconds=Math.max(0,Math.ceil((Number(time)-Date.now())/1000));
 if(seconds>=3600){
  const minutes=Math.ceil(seconds/60);
  return Math.floor(minutes/60)+' t '+(minutes%60)+' min';
 }
 return String(Math.floor(seconds/60)).padStart(2,'0')+':'+String(seconds%60).padStart(2,'0');
}
// Use the stored deadline for new SNAREST/SENERE orders.
// Legacy SNAREST orders were only accepted while open, so use createdAt
// without any 10-minute visibility limit. Scheduled preorders are excluded.
function customerAcceptanceDeadline(order){
 const explicit=Number(order?.acceptDeadlineAt);
 if(Number.isFinite(explicit)&&explicit>0)return explicit;
 const created=Number(order?.createdAt);
 return order?.pickup?.mode==='asap'&&Number.isFinite(created)&&created>0?created+5*60000:0;
}
function isRepeatableTimedOutOrder(){
 const state=localOrder?.statusPublic;
 return !localOrder?.linkedAt&&state?.status==='avvist'&&String(state.rejectReason||'').trim()==='Ikke bekreftet innen 5 minutter';
}
function updateOrderActionButtons(){
 const repeat=$('draftRepeatOrder'),actions=$('draftOrderActions');
 const visible=isRepeatableTimedOutOrder();
 if(repeat)repeat.hidden=!visible;
 if(actions)actions.hidden=!visible;
}
function repeatExpiredOrder(){
 if(!isRepeatableTimedOutOrder())return;
 if(!menu||!Array.isArray(menu.sections)){
  showFatih1Toast('Menyen er ikke tilgjengelig. Prøv igjen når menyen er lastet.','error');return;
 }
 const previous=localOrder;
 if(!Array.isArray(previous.items)||!previous.items.length){
  showFatih1Toast('Ingen varer å bestille på nytt.','error');return;
 }
 if(cart.length&&!window.confirm('Handlekurven inneholder allerede varer. Erstatt dem med den forrige bestillingen?'))return;
 const copied=previous.items.map(line=>({
  id:String(line.id||''),name:String(line.name||'Produkt'),
  qty:Math.max(1,Math.min(99,Number(line.qty)||1)),
  unitPrice:Number(line.unitPrice)||0,
  size:line.size?JSON.parse(JSON.stringify(line.size)):null,
  choices:Array.isArray(line.choices)?JSON.parse(JSON.stringify(line.choices)):[],
  removedIngredients:Array.isArray(line.removedIngredients)?[...line.removedIngredients]:[],
  quickNotes:Array.isArray(line.quickNotes)?[...line.quickNotes]:[],
  comment:String(line.comment||'')
 }));
 if(copied.length>60){
  showFatih1Toast('For mange produktlinjer.','error');return;
 }
 cart=copied;
 cartPricesChanged=false;
 saveCart();
 const review=reconcileCartWithMenu();
 hideAll();
 showCart();
 if(review.issues.length)showCheckoutError('Noen produkter eller tilvalg er endret. Rediger disse før du bestiller på nytt.');
 else showFatih1Toast(review.repriced?'Prisene er oppdatert. Kontroller handlekurven.':'Kontroller handlekurven og send bestillingen på nytt.','info');
}
function updateCustomerCountdown(){
 if(!localOrder)return;
 const state=localPublicStatus().status;
 const deadline=customerAcceptanceDeadline(localOrder);
 const pending=state==='mottatt'&&deadline>0,approved=state==='godkjent';
 if(pending&&Date.now()>=deadline){
  const statusCard=$('draftActiveContent')?.querySelector('.draft-status-ui');
  if(statusCard&&!statusCard.hasAttribute('data-local-timeout'))displayLiveOrderStatus();
  return;
 }
 const approvedMessage=approved?approvedPickupMessage(localOrder):null;
 const text=pending&&deadline>Date.now()?'Tid til bekreftelse: '+shortRemaining(deadline):'';
 const message=$('draftActiveContent')?.querySelector('.draft-status-message-copy');
 if(message&&(approved||pending)){
  const title=message.querySelector('strong');
  const subtitle=message.querySelector('small');
  if(title)title.textContent=approved?approvedMessage.note:text||'Venter på bekreftelse';
  if(approved&&subtitle)subtitle.textContent=approvedMessage.description;
  if(approved)updateEstimatedPickupProgress(message.closest('.draft-status-ui'),localOrder);
 }

}

const ORDER_STATUS_LABELS={
 mottatt:'Venter på godkjenning',
 godkjent:'Bestillingen er godkjent',
 klar:'Klar til henting',
 avvist:'Bestillingen er avvist'
};
// The customer's own orders: one small EventSource stream (Firebase REST
// onValue equivalent) for each unfinished order, newest first. The server sends
// the first state and subsequent changes. No timer or repeated GET; streams
// close when the tab is hidden, the order is cleared or its status is final.
// The limit leaves room for the menu stream among the browser's connections.
const MAX_STATUS_STREAMS=3;
const customerStatusStreams=new Map();
function stopCustomerStatus(id=null){
 for(const [key,stream] of [...customerStatusStreams]){
  if(id!==null&&key!==id)continue;
  stream.close();customerStatusStreams.delete(key);
 }
}
function pickupClock(timestamp){
 const date=new Date(Number(timestamp));
 if(!Number.isFinite(date.getTime()))return '';
 return new Intl.DateTimeFormat('nb-NO',{hour:'2-digit',minute:'2-digit',timeZone:'Europe/Oslo'}).format(date);
}
function localPublicStatus(){
 const value=localOrder?.statusPublic;
 return value&&Object.hasOwn(ORDER_STATUS_LABELS,value.status)?value:{status:'mottatt'};
}
function displayLiveOrderStatus(){
 if(!localOrder)return;
 const content=$('draftActiveContent');
 updateOrderActionButtons();
 if(!content)return;
 const expanded=Boolean(content.querySelector('.draft-status-details')?.open);
 content.innerHTML=orderOverviewMarkup(localOrder);
 const details=content.querySelector('.draft-status-details');
 if(details)details.open=expanded;
 updateCustomerCountdown();
}

function trackedOrder(id){return localOrder?.id===id?localOrder:orderStore.orders.find(o=>o.id===id)||null}
function onCustomerStatusUpdate(id,value){
 const order=trackedOrder(id);
 if(!order||!value||typeof value!=='object'||
    !Object.hasOwn(ORDER_STATUS_LABELS,value.status))return;
 const incoming=Number(value.updatedAt)||0;
 if(incoming<(Number(order.statusPublic?.updatedAt)||0))return;
 const active=order===localOrder;
 const statusPublic={
  status:value.status,updatedAt:incoming,
  ...(Number(value.expectedReadyAt)>0?{expectedReadyAt:Number(value.expectedReadyAt)}:{}),
  ...(value.pickupTimeAdjusted?{pickupTimeAdjusted:true}:{}),
  ...(value.rejectReason?{rejectReason:String(value.rejectReason).slice(0,180)}:{})
 };
 const previousStatus=order.statusPublic?.status||order.status||'mottatt';
 const changed=JSON.stringify(order.statusPublic)!==JSON.stringify(statusPublic);
 const updated={...order,statusPublic,status:statusPublic.status};
 if(changed){
  if(active)localOrder=updated;
  orderOverviewRemember(updated);
 }
 if(active)displayLiveOrderStatus();
 if(changed&&previousStatus!==statusPublic.status&&statusPublic.status!=='mottatt'){
  // Name the order when it is not the one shown first.
  const subject=active?'Bestillingen':'Bestilling #'+id.slice(-6).toUpperCase();
  const message=statusPublic.status==='godkjent'
   ?subject+' er godkjent'+(visiblePickupAt(updated)?' · Henting kl. '+pickupClock(visiblePickupAt(updated)):'')
   :statusPublic.status==='klar'?subject+' er klar til henting'
   :statusPublic.rejectReason==='Ikke bekreftet innen 5 minutter'?(active?'Ikke bekreftet i tide.':subject+' ble ikke bekreftet i tide.')+' Ring restauranten.':subject+' er avvist';
  showFatih1Toast(message,statusPublic.status==='avvist'?'error':'info');
 }
 if(active&&changed&&statusPublic.status!=='mottatt')renderDraftActiveOrder();
 if(changed&&previousStatus==='mottatt'&&['godkjent','klar'].includes(statusPublic.status))fatih1BonusInvalidate();
 if(value.status==='klar'||value.status==='avvist'){
  stopCustomerStatus(id);
  beginCustomerStatus(); // A free slot may go to an older unfinished order.
 }
}
function beginCustomerStatus(){
 if(orderSubmissionBusy||document.hidden)return;
 const open=order=>/^ord_[0-9]{13}_[a-f0-9]{12}$/.test(String(order?.id))&&!['klar','avvist'].includes(order.statusPublic?.status||order.status);
 const wanted=[localOrder,...readOrderStore().orders.filter(o=>o.id!==localOrder?.id).sort((a,b)=>b.createdAt-a.createdAt)]
  .filter(open).slice(0,MAX_STATUS_STREAMS).map(order=>order.id);
 for(const id of [...customerStatusStreams.keys()])if(!wanted.includes(id))stopCustomerStatus(id);
 for(const id of wanted)followCustomerOrder(id);
}
function followCustomerOrder(id){
 if(customerStatusStreams.has(id))return;
 const stream=new EventSource(BASE+'/ORDERS/'+encodeURIComponent(id)+'/statusPublic.json');
 customerStatusStreams.set(id,stream);
 const current=()=>customerStatusStreams.get(id)===stream;
 let snapshot=structuredClone(trackedOrder(id)?.statusPublic||{});
 const update=(event,patch)=>{
  const order=current()?trackedOrder(id):null;
  if(!order)return;
  try{
   const data=JSON.parse(event.data);
   const next=applyPublicFeedPatch(snapshot,String(data.path||'/'),data.data,patch);
   // A reconnect or delayed event must not roll the local status back.
   if(Number(next.updatedAt||0)<Number(order.statusPublic?.updatedAt||0))return;
   snapshot=next;
   onCustomerStatusUpdate(id,snapshot);
  }catch(error){console.warn('BestillOnline: statusoppdatering kunne ikke leses',error)}
 };
 stream.addEventListener('put',event=>update(event,false));
 stream.addEventListener('patch',event=>update(event,true));
 for(const type of ['cancel','auth_revoked'])stream.addEventListener(type,()=>{if(current())stopCustomerStatus(id)});
 // Native EventSource reconnects on temporary connection loss.
}

// ?o=<time in base 36><random part> is the order ID in a shorter form, made by
// the message scripts. The random part is what gives access to the status.
function linkedOrderId(code){
 const match=/^([0-9a-z]{8})([0-9a-f]{12})$/.exec(String(code||'').toLowerCase());
 const time=match?parseInt(match[1],36):0;
 return time>=1e12&&time<1e13?'ord_'+time+'_'+match[2]:'';
}
async function openLinkedOrder(){
 const url=new URL(location.href),code=url.searchParams.get('o');
 if(code===null)return;
 url.searchParams.delete('o');
 history.replaceState(history.state,'',url.href);
 const id=linkedOrderId(code);
 try{
  if(!id)throw Error('Ugyldig lenke');
  const known=trackedOrder(id);
  if(!known){
   const state=await verifySentOrder(id);
   if(!state)throw Error('Bestillingen finnes ikke');
   orderOverviewRemember({id,createdAt:Number(id.slice(4,17)),linkedAt:Date.now(),status:state.status,statusPublic:state});
  }
  const order=trackedOrder(id);
  if(!order)throw Error('Bestillingen er for gammel');
  localOrder={...order,collapsed:false};
  persistOrderStore({activeId:id,orders:readOrderStore().orders.map(o=>o.id===id?localOrder:o)});
  overviewCarouselIndex=0;
  renderDraftActiveOrder();beginCustomerStatus();
  window.scrollTo({top:0,behavior:'instant'});
 }catch(error){
  console.warn('BestillOnline: bestillingslenke',error);
  showFatih1Toast('Vi fant ikke bestillingen. Den kan være for gammel. Ring oss gjerne.','error');
 }
}
function renderDraftActiveOrder(){
 const card=$('draftActiveOrder');
 if(!card)return;
 if(!localOrder){card.hidden=true;renderOrderOverviewCarousel();return}
 if(scheduleActiveOrderExpiry())return;
 card.hidden=false;
 updateOrderActionButtons();
 displayLiveOrderStatus();
 renderOrderOverviewCarousel();
}
function showCheckoutError(message,field){
 const error=$('checkoutError');
 error.textContent=message;
 error.hidden=!message;
 if(field)$(field).focus();
}
const CHECKOUT_CLOSED_MESSAGE='Restauranten er stengt. Du kan ikke bestille nå.';
function syncCheckoutAvailability(){
 if($('cartSheet').hidden)return;
 if(!getOrderingState().orderable){
  $('cartNext').disabled=true;
  showCheckoutError(CHECKOUT_CLOSED_MESSAGE);
  return;
 }
 if($('checkoutError').textContent===CHECKOUT_CLOSED_MESSAGE)showCheckoutError('');
 // The restaurant opened or closed while the customer was choosing a time.
 if(checkoutStep==='pickup'&&$('draftAsapOption').querySelector('input').disabled===getOrderingState().open)renderDraftPickupChoices();
 if(checkoutStep==='cart'){
  const review=reconcileCartWithMenu();
  $('cartNext').disabled=!cart.length||!!review.issues.length;
 }else if(!orderSubmissionBusy&&!customerSavePending)$('cartNext').disabled=false;
}
function updateContactValidation(){
 const fields=[
  ['draftFullName',v=>v.trim().length>=2],
  ['draftPhone',v=>/^[49]\d{7}$/.test(v.replace(/\D/g,''))],
  ['draftEmail',v=>v.trim().length>0&&/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(v.trim())]
 ];
 for(const [id,check] of fields){
  const input=$(id);
  input?.closest('.checkout-field')?.classList.toggle('is-valid',check(input?.value||''));
 }
}
const CONTACT_SYNC_KEY='kol-beta-contact-synced-v1';
// Keep one local contact record and avoid rewriting it on unchanged input.
let fatih1LastContactLocal=JSON.stringify(customerContact);
function persistDraftContactIfChanged(value){
 const snapshot=JSON.stringify(value);
 if(snapshot===fatih1LastContactLocal)return true;
 if(!writeLocalData(FATIH1_CONTACT_STORAGE_KEY,value))return false;
 fatih1LastContactLocal=snapshot;
 return true;
}
function saveDraftContact(){
 const updated={
  name:$('draftFullName').value.trim(),
  phone:$('draftPhone').value.replace(/\D/g,'').slice(0,8),
  email:$('draftEmail').value.trim()
 };
 if(JSON.stringify(customerContact)!==JSON.stringify(updated))customerContact=updated;
 persistDraftContactIfChanged(customerContact);
}
function fatih1ContactSignature(contact){
 return JSON.stringify([
  String(contact?.name||'').trim().replace(/\s+/g,' ').slice(0,120),
  String(contact?.phone||'').replace(/\D/g,'').slice(0,8),
  String(contact?.email||'').trim().toLowerCase().slice(0,200)
 ]);
}
let customerSavedSignature='',customerSavePending=null;
function fatih1ContactIsSynced(contact=customerContact){
 const signature=fatih1ContactSignature(contact);
 if(customerSavedSignature===signature)return true;
 try{return localStorage.getItem(CONTACT_SYNC_KEY)===signature}catch{return false}
}
// 'saved': new Firebase update; 'unchanged': already synchronized; false: failed.
async function syncFatih1Customer(){
 const [name,phone,email]=JSON.parse(fatih1ContactSignature(customerContact));
 if(name.length<2||!/^[49]\d{7}$/.test(phone)||
    (email&&!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email)))return false;
 const normalized={name,phone,email},signature=fatih1ContactSignature(normalized);
 if(fatih1ContactIsSynced(normalized))return 'unchanged';
 if(customerSavePending)await customerSavePending;
 if(fatih1ContactIsSynced(normalized))return 'unchanged';
 customerSavePending=(async()=>{
  try{
   let previous=null;
   try{previous=JSON.parse(localStorage.getItem(CONTACT_SYNC_KEY)||'null')}catch{}
   const changed=Array.isArray(previous)&&previous[1]===phone?
    [['name',name,previous[0]],['email',email,previous[2]]]:
    // First save on this device: an empty field must not erase a saved address.
    [['name',name,null],...(email?[['email',email,null]]:[])];
   for(const [field,value,last] of changed){
    if(last===value)continue;
    const response=await fetch(BASE+'/customers/'+phone+'/'+field+'.json',{
     method:'PUT',headers:{'Content-Type':'application/json'},
     body:JSON.stringify(value),cache:'no-store'
    });
    if(!response.ok)throw new Error('Firebase '+field+' HTTP '+response.status);
   }
   if(!persistDraftContactIfChanged(normalized))throw Error('Local contact storage unavailable');
   customerSavedSignature=signature;
   try{localStorage.setItem(CONTACT_SYNC_KEY,signature)}catch{}
   return 'saved';
  }catch(error){
   console.warn('BestillOnline customer contact sync failed:',error);
   return false;
  }
 })();
 try{return await customerSavePending}finally{customerSavePending=null}
}
function validateDraftContact(){
 saveDraftContact();
 if(customerContact.name.length<2){showCheckoutError('Skriv inn hele navnet ditt.','draftFullName');return false}
 if(!/^[49]\d{7}$/.test(customerContact.phone)){showCheckoutError('Mobilnummer må ha 8 siffer.','draftPhone');return false}
 if(!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(customerContact.email)){
  showCheckoutError(customerContact.email?'Kontroller e-postadressen.':'Skriv inn e-postadressen din.','draftEmail');return false
 }
 showCheckoutError('');
 return true;
}
function osloCalendar(){
 const parts=new Intl.DateTimeFormat('en-GB',{
  timeZone:'Europe/Oslo',year:'numeric',month:'2-digit',day:'2-digit',
  hour:'2-digit',minute:'2-digit',hourCycle:'h23'
 }).formatToParts(new Date());
 const get=k=>Number(parts.find(x=>x.type===k)?.value||0);
 return {year:get('year'),month:get('month'),day:get('day'),minute:get('hour')*60+get('minute')};
}
function draftPickupSlots(){
 // Only offer slots on today's Europe/Oslo calendar date.
 // Never carry a late-night service window into tomorrow or scan future days.
 const now=osloCalendar(),todayIndex=osloTime().day;
 const cfg=openingDays(menu?.settings||{})[todayIndex];
 if(!cfg?.enabled)return [];
 const open=clockMinutes(cfg.open),close=clockMinutes(cfg.close);
 if(open===null||close===null)return [];
 const end=Math.min(1440,close<=open?close+1440:close);
 const date=String(now.year).padStart(4,'0')+'-'+String(now.month).padStart(2,'0')+'-'+String(now.day).padStart(2,'0');
 const slots=[];
 // Preorders start 15 minutes after opening. Orders during the day need half an hour.
 const earliest=now.minute<open?open+15:Math.max(open+15,now.minute+30);
 for(let min=Math.ceil(earliest/15)*15;min<end;min+=15){
  const time=String(Math.floor(min/60)).padStart(2,'0')+':'+String(min%60).padStart(2,'0');
  slots.push({value:date+'T'+time,label:'I dag kl. '+time});
 }
 return slots;
}
// Empty until the customer chooses. "Snarest" does not count while the restaurant is not open.
function pickupMode(){return pickupSelection.mode==='asap'&&!getOrderingState().open?'':pickupSelection.mode}
function renderDraftPickupChoices(){
 // A choice made on an earlier day does not apply today.
 if(pickupSelection.mode&&pickupSelection.day!==osloOrderDateKey(Date.now()))pickupSelection={...NO_PICKUP_CHOICE};
 const mode=pickupMode(),scheduled=mode==='scheduled';
 const asapInput=$('draftAsapOption').querySelector('input');
 asapInput.disabled=!getOrderingState().open;
 $('draftAsapClosed').hidden=!asapInput.disabled;
 for(const [id,value] of [['draftAsapOption','asap'],['draftScheduledOption','scheduled']]){
  $(id).classList.toggle('is-selected',mode===value);
  $(id).classList.remove('needs-choice');
  $(id).querySelector('input').checked=mode===value;
 }
 $('draftPickupTimeBox').hidden=!scheduled;
 const slots=draftPickupSlots();
 if(scheduled){
  const slot=slots.find(x=>x.value===pickupSelection.time)||slots[0];
  pickupSelection.time=slot?.value||'';
  pickupSelection.label=slot?.label||'';
 }
 $('draftPickupTimeValue').textContent=slots.length?pickupSelection.label:'Ingen ledige hentetider i dag';
 $('draftPickupTime').disabled=!slots.length;
 syncPickupButton();
}
// The page's own list, because a browser's select popup decides itself whether a tap outside closes it.
// It has its own history entry, so the phone's Back button closes only the list.
let pickupTimesReturning=false;
function openPickupTimes(){
 if($('draftPickupTimes').open)return;
 $('draftPickupTimesList').replaceChildren(...draftPickupSlots().map(slot=>{
  const row=document.createElement('button');
  row.type='button';row.value=slot.value;row.textContent=slot.label;
  if(slot.value===pickupSelection.time)row.setAttribute('aria-current','true');
  return row;
 }));
 $('draftPickupTimes').showModal();
 fatih1HistoryWrite({view:'cart',step:'pickup',tab:'times'});
 const chosen=$('draftPickupTimesList').querySelector('[aria-current]');
 if(chosen){chosen.focus({preventScroll:true});chosen.scrollIntoView({block:'center'})}
}
function pickupTimesClosed(){
 if($('cartSheet').hidden||fatih1HistoryState()?.tab!=='times')return;
 pickupTimesReturning=true;history.back();
}
// True when going back only closed the list and the pickup step is still on screen.
function pickupTimesHandleBack(state){
 const returning=pickupTimesReturning,open=$('draftPickupTimes').open;
 pickupTimesReturning=false;
 if(open)$('draftPickupTimes').close();
 return (returning||open)&&!$('cartSheet').hidden&&state?.view==='cart'&&state.step==='pickup';
}
// The send button looks inactive until a choice is made, but still answers a tap with the warning.
function syncPickupButton(){
 const waiting=checkoutStep==='pickup'&&!pickupMode();
 $('cartNext').classList.toggle('is-waiting',waiting);
 if(waiting)$('cartNext').setAttribute('aria-disabled','true');else $('cartNext').removeAttribute('aria-disabled');
}
function requirePickupChoice(){
 if(pickupMode())return true;
 const options=[$('draftAsapOption'),$('draftScheduledOption')].filter(option=>!option.querySelector('input').disabled);
 showCheckoutError(options.length>1?'Velg én av de to: Snarest eller Velg tid.':'Trykk på Velg tid og velg når du vil hente.');
 options.forEach(option=>option.classList.remove('needs-choice'));
 void options[0].offsetWidth; // Restart the shake on every tap.
 options.forEach(option=>option.classList.add('needs-choice'));
 options[0].scrollIntoView({block:'nearest'});
 return false;
}
function checkoutNavigate(step){
 const prevStep=checkoutStep;
 checkoutStep=step;
 if(!$('cartSheet').hidden&&step!==prevStep)fatih1HistoryWrite({view:'cart',step});
 $('cartCartStep').hidden=step!=='cart';
 $('cartContactStep').hidden=step!=='contact';
 $('cartPickupStep').hidden=step!=='pickup';
 const rank={cart:0,contact:1,pickup:2};
 document.querySelectorAll('.cart-steps [data-checkout-step]').forEach(el=>{
  const index=rank[el.dataset.checkoutStep];
  el.classList.toggle('is-current',index===rank[step]);
  el.classList.toggle('is-done',index<rank[step]);
 });
 $('cartFooterTotal').hidden=step!=='cart';
 $('continue').textContent=step==='pickup'?'Tilbake: Kontakt':step==='contact'?'Tilbake: Kurv':'Meny';
 if(step==='cart')$('continue').setAttribute('aria-label','Tilbake til menyen');else $('continue').removeAttribute('aria-label');
 $('cartNext').textContent=step==='cart'?'Neste: Kontakt':step==='contact'?'Neste: Hentetid':'Send bestilling';
 if(step==='cart'){
  const review=reconcileCartWithMenu();
  $('cartNext').disabled=!cart.length||!!review.issues.length;
 }
 showCheckoutError('');
 if(step==='contact'){
  $('draftFullName').value=customerContact.name||'';
  $('draftPhone').value=customerContact.phone||'';
  $('draftEmail').value=customerContact.email||'';
  updateContactValidation();
 }
 if(step==='pickup'){
  $('cartPickupStep').querySelector('.checkout-order-preview').open=false;
  renderDraftPickupChoices();
  pickupSummary();void refreshCartBonus();
 }
 syncPickupButton();
 syncCheckoutAvailability();
 $('cartScroll').scrollTo({top:0,behavior:'instant'});
}
let orderSubmissionBusy=false;
const PENDING_SEND_KEY='bestillonline-pending-send-v1';
let pendingSend=null;
try{pendingSend=JSON.parse(sessionStorage.getItem(PENDING_SEND_KEY)||'null')}catch{}
// An unconfirmed order can only be sent again unchanged, so keep the customer's own choice for it.
if(['asap','scheduled'].includes(pendingSend?.order?.pickup?.mode)){
 const {mode,time,label}=pendingSend.order.pickup;
 pickupSelection={mode,time:time||'',label:label||'',day:osloOrderDateKey(pendingSend.order.createdAt)};
}
function rememberPendingSend(value){
 pendingSend=value;
 try{if(value)sessionStorage.setItem(PENDING_SEND_KEY,JSON.stringify(value));else sessionStorage.removeItem(PENDING_SEND_KEY)}catch{}
}
// Line order is ignored: a changed category order must not make a retry look like a new order.
function orderSendFingerprint(order){return JSON.stringify([order.name,order.phone,order.email||'',order.pickup.mode,order.pickup.time||null,order.items.map(line=>JSON.stringify(line)).sort(),order.total,order.pizzaBonus?.discount||0]);}
async function orderBoundedFetch(url,options={},milliseconds=12000){
 const controller=new AbortController();
 const timer=setTimeout(()=>controller.abort(),milliseconds);
 try{return await fetch(url,{...options,signal:controller.signal})}finally{clearTimeout(timer)}
}
async function verifySentOrder(id){
 const response=await orderBoundedFetch(BASE+'/ORDERS/'+encodeURIComponent(id)+'/statusPublic.json',{cache:'no-store'},6000);
 if(!response.ok)throw Error('Kunne ikke kontrollere bestillingen (HTTP '+response.status+').');
 const state=await response.json();
 if(state===null)return null;
 if(!state||!['mottatt','godkjent','klar','avvist'].includes(state.status))throw Error('Ukjent bestillingsstatus.');
 return state;
}
function createFirebaseOrderId(now){
 const random=new Uint8Array(6);window.crypto.getRandomValues(random);
 return 'ord_'+String(now).padStart(13,'0')+'_'+[...random].map(n=>n.toString(16).padStart(2,'0')).join('');
}
async function submitDraftOrder(){
 if(orderSubmissionBusy)return;
 if(!getOrderingState().orderable){syncCheckoutAvailability();return;}
 if(!cart.length){checkoutNavigate('cart');return}
 if(!menu){showCheckoutError('Menyen er ikke lastet. Prøv igjen.');return}
 if(cart.length>60||cart.some(line=>!Number.isInteger(Number(line.qty))||Number(line.qty)<1||Number(line.qty)>99)){
  showCheckoutError('Kontroller antall varer i handlekurven (maks 60 produktlinjer og 99 per linje).');
  checkoutNavigate('cart');return;
 }
 if(!requirePickupChoice())return;
 // The customer must have seen the prices and hours that apply now.
 const shownTotal=calculateCartTotal(cart);
 orderSubmissionBusy=true;$('cartNext').disabled=true;$('cartNext').textContent='Kontrollerer menyen…';
 let freshness='unknown';
 try{freshness=await confirmCurrentMenu()}
 finally{orderSubmissionBusy=false;$('cartNext').textContent='Send bestilling';syncCheckoutAvailability()}
 if(freshness==='outdated'){showCheckoutError('Menyen er endret, men den nye kunne ikke hentes. Prøv igjen.');return}
 if(!getOrderingState().orderable)return;
 const review=reconcileCartWithMenu();
 if(review.issues.length||review.repriced||calculateCartTotal(cart)!==shownTotal){
  checkoutNavigate('cart');renderCartContents();showCheckoutError('Menyen er endret. Kontroller varer og priser.');return;
 }
 if(!validateDraftContact()){checkoutNavigate('contact');return}
 // The restaurant may have closed while the menu was checked.
 if(!requirePickupChoice())return;
 const pickup=pickupMode()==='scheduled'?
  {mode:'scheduled',time:pickupSelection.time,label:pickupSelection.label}:
  {mode:'asap',time:null,label:'Snarest'};
 if(pickup.mode==='scheduled'&&!draftPickupSlots().some(x=>x.value===pickup.time)){
  showCheckoutError('Velg en gyldig hentetid.','draftPickupTime');return;
 }
 if(pickup.mode==='asap'&&!getOrderingState().open){
  showCheckoutError('Restauranten er stengt. Velg hentetid ved forhåndsbestilling.');return;
 }
 if(!window.crypto?.getRandomValues){
  showCheckoutError('Sikker tilkobling kreves for å sende bestillingen.');return;
 }
 // The order screen, receipt, e-mail and customer page all follow order.items.
 // Sort the cart before the bonus is planned so pizzaBonus.index matches the items.
 cart=sortedCartEntries().map(entry=>entry.line);saveCart();
 // Do not submit an old discount while the existing checkout read is still running.
 const beforeBonus=cartBonusPlan();
 const pendingBonus=typeof fatih1BonusGetPending!=='undefined'&&fatih1BonusGetPending?.phone===fatih1BonusPhone()?fatih1BonusGetPending.task:null;
 if(pendingBonus){
  orderSubmissionBusy=true;$('cartNext').disabled=true;
  try{await pendingBonus}finally{orderSubmissionBusy=false;syncCheckoutAvailability()}
  const afterBonus=cartBonusPlan();
  if(beforeBonus.discount!==afterBonus.discount||beforeBonus.index!==afterBonus.index){
   pickupSummary();showCheckoutError('Pizzabonus er oppdatert. Kontroller totalbeløpet og send bestillingen på nytt.');return;
  }
 }
 const bonus=cartBonusPlan();
 const now=Date.now(),id=createFirebaseOrderId(now);
 const items=cart.map(line=>({
  id:String(line.id||'').slice(0,100),name:String(line.name||'Produkt').slice(0,120),
  qty:Math.max(1,Math.min(99,Number(line.qty)||1)),
  unitPrice:Number(line.unitPrice)||0,size:line.size||null,
  choices:Array.isArray(line.choices)?line.choices:[],
  removedIngredients:Array.isArray(line.removedIngredients)?line.removedIngredients:[],
  quickNotes:Array.isArray(line.quickNotes)?line.quickNotes:[],
  comment:String(line.comment||'').slice(0,MAX_COMMENT_LENGTH)
 }));
 let order={
  schema:1,id,source:'BestillOnline',channel:'web',fulfillment:'pickup',
  status:'mottatt',statusPublic:{status:'mottatt',updatedAt:now},createdAt:now,currency:'NOK',
  // No five-minute acceptance deadline for orders placed before opening.
  ...(getOrderingState().open?{acceptDeadlineAt:now+300000}:{}),
  name:customerContact.name.slice(0,120),phone:'+47'+customerContact.phone,
  email:customerContact.email.slice(0,200),
  ...(fatih1SmsOff()?{noSms:true}:{}),
  pickup:{...pickup,timeZone:'Europe/Oslo'},items,total:calculateCartTotal(cart)-bonus.discount,
  ...(bonus.discount?{pizzaBonus:{index:bonus.index,discount:bonus.discount}}:{})
 };
 orderSubmissionBusy=true;$('cartNext').disabled=true;
 $('cartNext').textContent='Sender bestilling…';showCheckoutError('');
 let confirmed=false;
 try{
  stopCustomerStatus();
  if(typeof pausePublicStreamsForOrder==='function')pausePublicStreamsForOrder();
  if(typeof fatih1BonusStop==='function')fatih1BonusStop();
  // Release the browser's occupied SSE sockets before starting the write.
  await new Promise(resolve=>setTimeout(resolve,0));
  let state=null;
  if(pendingSend?.order?.id){
   const previous=pendingSend.order;
   if(!/^ord_[0-9]{13}_[a-f0-9]{12}$/.test(previous.id))throw Error('Ugyldig tidligere bestillingsreferanse. Kontakt restauranten.');
   const same=orderSendFingerprint(previous)===orderSendFingerprint(order);
   state=await verifySentOrder(previous.id);
   if(!same){
    if(state){
     rememberPendingSend(null);
     localOrder=compactOrderRecord({...previous,status:state.status,statusPublic:state});
     if(['godkjent','klar'].includes(state.status))fatih1BonusInvalidate();
     orderOverviewRemember(localOrder);
    }else throw Error('En tidligere bestilling er ikke avklart. Kontakt restauranten før du sender en endret bestilling.');
    throw Error('Den tidligere bestillingen er registrert. Kontroller den før du sender en ny bestilling.');
   }
   // The SMS choice may have changed since the first attempt.
   const {noSms,...unchanged}=previous;
   order=fatih1SmsOff()?{...unchanged,noSms:true}:unchanged;
  }else rememberPendingSend({order});
  if(!state){
   let response=null,writeError=null;
   try{
    response=await orderBoundedFetch(BASE+'/ORDERS/'+encodeURIComponent(order.id)+'.json?print=silent',{
     method:'PUT',headers:{'Content-Type':'application/json'},body:JSON.stringify(order),cache:'no-store'
    });
   }catch(error){writeError=error}
   if(response?.ok)state=order.statusPublic;
   else{
    // An aborted/lost HTTP response is not proof that the write failed.
    // Check the same ID; never automatically create a second order.
    try{state=await verifySentOrder(order.id)}catch(error){throw Error('Kunne ikke bekrefte om bestillingen er mottatt. Prøv samme bestilling igjen eller kontakt restauranten.')}
    if(!state){
     if(response&&(response.status===401||response.status===403)){
      rememberPendingSend(null);
      throw Error('Restauranten kan ikke motta bestillingen akkurat nå. Ring restauranten.');
     }
     throw Error(writeError?'Ingen bekreftelse fra serveren. Prøv samme bestilling igjen.':'Kunne ikke sende bestillingen (HTTP '+response?.status+'). Prøv samme bestilling igjen.');
    }
   }
  }
  confirmed=true;
  localOrder=compactOrderRecord({...order,status:state.status,statusPublic:state});
  if(['godkjent','klar'].includes(state.status))fatih1BonusInvalidate();
  orderOverviewRemember(localOrder);
  overviewCarouselIndex=0;
  cart=[];saveCart();
  pickupSelection={...NO_PICKUP_CHOICE};
  rememberPendingSend(null);
  renderDraftActiveOrder();
  returnToMenu();
  scrollToHeaderAfterOrder();
  showFatih1Toast('Bestillingen er sendt til restauranten');
 }catch(error){
  console.warn('BestillOnline order submission failed:',error);
  showCheckoutError(confirmed?'Bestillingen er mottatt. Ikke send på nytt.':error.message+' Handlekurven er beholdt.');
 }finally{
  orderSubmissionBusy=false;
  $('cartNext').textContent='Send bestilling';syncCheckoutAvailability();
  beginCustomerStatus();
  if(typeof resumePublicStreamsAfterOrder==='function')resumePublicStreamsAfterOrder();
  if(typeof fatih1BonusVisible==='function'&&fatih1BonusVisible()&&typeof fatih1BonusStart==='function')fatih1BonusStart(false);
 }
}

async function checkoutNext(){
 if(!getOrderingState().orderable){syncCheckoutAvailability();return;}
 if(checkoutStep==='cart'){
  const review=reconcileCartWithMenu();
  if(review.issues.length){
   renderCartContents();showCheckoutError('Kontroller varer som er endret i menyen.');return;
  }
  if(cart.length)checkoutNavigate('contact');
 }else if(checkoutStep==='contact'){
  if(validateDraftContact()){
   $('cartNext').disabled=true;
   try{
    const syncResult=await syncFatih1Customer();
    if(syncResult){checkoutNavigate('pickup');if(syncResult==='saved')showFatih1Toast('Kontaktinformasjonen er lagret')}
    else{showCheckoutError('Kunne ikke lagre kontaktinformasjonen. Kontroller nettforbindelsen og prøv igjen.');showFatih1Toast('Kunne ikke lagre kontaktinformasjonen','error')}
   }finally{syncCheckoutAvailability()}
  }
 }else await submitDraftOrder();
}
function checkoutBack(){
 if(checkoutStep==='cart')fatih1HistoryToMenu();
 else fatih1HistoryBack();
}

// Only after a successfully sent order: undo modal scroll restoration and
// history navigation's previously saved position, then expose the header.
function scrollToHeaderAfterOrder(){
 const scroll=()=>{
  const app=$('appViewport');
  if(app)app.scrollTop=0;
  document.documentElement.scrollTop=0;
  document.body.scrollTop=0;
  window.scrollTo({left:0,top:0,behavior:'instant'});
 };
 scroll();
 requestAnimationFrame(()=>requestAnimationFrame(scroll));
 // history.go() may restore the old page position after the overlay closes.
 window.setTimeout(scroll,120);
}
function returnToMenu(){
 fatih1HistoryToMenu();
 $('appViewport').scrollTo({top:0,behavior:'instant'});
 window.scrollTo({top:0,behavior:'instant'});
}

function initCheckoutEvents(){
$('continue').onclick=checkoutBack;
$('cartNext').onclick=checkoutNext;
['draftFullName','draftPhone','draftEmail'].forEach(id=>$(id).addEventListener('input',()=>{saveDraftContact();updateContactValidation();showCheckoutError('')}));
$('cartContactStep').addEventListener('submit',event=>{event.preventDefault();checkoutNext()});
document.querySelectorAll('input[name="draftPickupMode"]').forEach(input=>input.addEventListener('change',event=>{pickupSelection.mode=event.target.value;pickupSelection.day=osloOrderDateKey(Date.now());showCheckoutError('');renderDraftPickupChoices();showFatih1Toast(pickupSelection.mode==='asap'?'Henting: Snarest':'Henting: Velg tid','info')}));
$('draftPickupTime').onclick=openPickupTimes;
$('draftPickupTimes').addEventListener('close',pickupTimesClosed);
$('draftPickupTimes').addEventListener('keydown',event=>{if(event.key==='Escape')event.stopPropagation()});
$('draftPickupTimes').addEventListener('click',event=>{
 const row=event.target.closest('#draftPickupTimesList button');
 if(row){
  pickupSelection.time=row.value;pickupSelection.label=row.textContent;
  $('draftPickupTimeValue').textContent=row.textContent;showCheckoutError('');
  showFatih1Toast('Hentetid: '+row.textContent,'info');
 }
 // The dialog itself is the target only when the tap is outside the list.
 if(row||event.target===event.currentTarget)event.currentTarget.close();
});
$('draftRepeatOrder').onclick=repeatExpiredOrder;
$('draftOverviewToggle').onclick=()=>{
 if(!orderOverviewHistory().some(order=>order.collapsed))return;
 overviewShowHidden=!overviewShowHidden;
 overviewCarouselIndex=0;
 renderOrderOverviewCarousel();
};
$('draftOrderCarousel').addEventListener('click',event=>{
 const button=event.target.closest('[data-hide-overview]');
 if(!button)return;
 const id=button.dataset.hideOverview||localOrder?.id;
 if(id)hideOrderOverview(id);
});
$('draftOrderPrev').onclick=()=>moveOrderOverview(overviewCarouselIndex-1);
$('draftOrderNext').onclick=()=>moveOrderOverview(overviewCarouselIndex+1);
$('draftOrderCarouselTrack').addEventListener('scroll',()=>{
 const track=$('draftOrderCarouselTrack');
 const slides=[...track.querySelectorAll('.draft-carousel-slide:not([hidden])')];
 if(!slides.length)return;
 let nearest=0,dist=Infinity;
 slides.forEach((node,index)=>{const d=Math.abs(node.offsetLeft-track.offsetLeft-track.scrollLeft);if(d<dist){dist=d;nearest=index}});
 overviewCarouselIndex=nearest;
 $('draftOrderCarouselPosition').textContent=(nearest+1)+' / '+slides.length;
 $('draftOrderPrev').disabled=nearest===0;
 $('draftOrderNext').disabled=nearest===slides.length-1;
},{passive:true});
}

// Cart owns its own initialization and stored draft order display.
document.addEventListener('DOMContentLoaded',()=>{
 // Local clock only: zero Firebase reads for either countdown.
 let historyClockTick=0;
 setInterval(()=>{
  if(document.hidden)return;
  if(localOrder)updateCustomerCountdown();
  updateHistoryCountdowns();
  // Every five seconds remove expired records locally and update the cards.
  // No Firebase request or periodic network polling.
  if(++historyClockTick%5===0)renderOrderOverviewCarousel();
 },1000);
 cleanupRetiredCartStorage();
 initializeOrderStore();
 renderDraftActiveOrder();
 beginCustomerStatus();
 void openLinkedOrder();
 document.addEventListener('visibilitychange',()=>{
  if(document.hidden)stopCustomerStatus();
  else {renderDraftActiveOrder();beginCustomerStatus()}
 });
 window.addEventListener('pagehide',()=>stopCustomerStatus());
 initCartEvents();
});
