/* ny.html only: the neutral look on top of the shared customer code.
 * It rearranges the existing markup and adds no Firebase reads of its own.
 * ny.html is generated from index.html by tools/build-assets.mjs. */
'use strict';
(()=>{
const nyIcon=(body,width=2.2)=>'<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="'+width+'" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">'+body+'</svg>';
const NY_BACK=nyIcon('<path d="m15 4-7 8 7 8"/>',2.8);
const nyNode=(tag,id,html='')=>{const node=document.createElement(tag);if(id)node.id=id;node.innerHTML=html;return node};

// ---- Header, opening hours, search row ----
const info=nyNode('button','nyInfo',nyIcon('<circle cx="12" cy="12" r="10"/><path d="M12 11v6M12 7v.1"/>'));
info.type='button';info.className='icon-button';info.setAttribute('aria-label','Restaurantinformasjon');
info.onclick=()=>{fatih1ProfileOpen();fatih1ProfileShowTab('restaurant')};
$('cartOpen').before(info);
const tools=nyNode('div','nyTools');
$('statusBanner').after(tools);
$('searchArea').hidden=false;$('search').placeholder='Søk etter mat';
tools.append($('searchArea'),document.querySelector('.allergen-switch'),$('fatih1ThemeToggle'));
const bonusCard=nyNode('button','nyBonus','<strong></strong><span></span><em></em>');
bonusCard.type='button';bonusCard.onclick=()=>fatih1ProfileOpen();
$('menu').before(bonusCard);

// ---- Menu: folding categories with a photo ----
// Categories start open; only the ones the customer closed are remembered.
const nyClosed=new Set();
const nyPhoto=(node,url)=>{
 if(!node||!url||node.dataset.photo===url)return;
 node.dataset.photo=url;
 resolveImage(url).then(src=>{if(node.dataset.photo===url)node.style.backgroundImage='url("'+src+'")'}).catch(()=>{});
};
// Category photos load only when they come near the screen.
const nyNear=new IntersectionObserver(entries=>{
 for(const entry of entries)if(entry.isIntersecting){nyNear.unobserve(entry.target);nyPhoto(entry.target,entry.target.closest('.menu-section')?.dataset.nyPhoto)}
},{rootMargin:'400px'});
function nyFold(section,open){
 section.classList.toggle('is-folded',!open);
 section.querySelector('.section-title').setAttribute('aria-expanded',String(open));
 const photo=section.querySelector('.ny-photo');
 if(open&&photo&&!photo.dataset.photo)nyNear.observe(photo);
}
function nyMenu(){
 nyNear.disconnect();
 const searching=!!$('search').value.trim();
 const blocks=new Map(menuBlocks().map(block=>[block.id,block]));
 for(const section of $('menu').querySelectorAll('.menu-section')){
  const id=section.id.slice('category-'.length),title=section.querySelector('.section-title');
  title.setAttribute('role','button');title.tabIndex=0;title.dataset.nyFold=id;
  section.dataset.nyPhoto=blocks.get(id)?.items.find(item=>item.imageUrl)?.imageUrl||'';
  if(section.dataset.nyPhoto&&!searching)section.querySelector('.menu-box').before(nyNode('div','',''));
  section.querySelector('.menu-box').previousElementSibling.matches('div')&&(section.querySelector('.menu-box').previousElementSibling.className='ny-photo');
  nyFold(section,searching||!nyClosed.has(id));
 }
 const popular=(menu.popularItemIds||[]).map(id=>productById(id)?.imageUrl).find(Boolean);
 nyPhoto(bonusCard,popular);
 bonusCard.hidden=searching;
 nyBonus();
}
function nyToggle(title){
 const id=title.dataset.nyFold,section=title.closest('.menu-section'),open=section.classList.contains('is-folded');
 if(open)nyClosed.delete(id);else nyClosed.add(id);
 nyFold(section,open);
}
$('menu').addEventListener('click',event=>{const title=event.target.closest('[data-ny-fold]');if(title)nyToggle(title)});
$('menu').addEventListener('keydown',event=>{
 const title=event.target.closest('[data-ny-fold]');
 if(title&&(event.key==='Enter'||event.key===' ')){event.preventDefault();nyToggle(title)}
});
// A closed category opens before the shared handler scrolls to it.
$('categories').addEventListener('click',event=>{
 const id=event.target.closest('[data-scroll]')?.dataset.scroll;
 if(draggedCategories||!nyClosed.has(id))return;
 nyToggle(document.getElementById('category-'+id).querySelector('.section-title'));
},true);
const baseRender=render;
render=function(){baseRender();if(menu)nyMenu()};
// The card shows the balance this device already knows; the profile page keeps it live.
function nyBonus(){
 const count=Math.min(10,fatih1BonusCached(fatih1BonusPhone())?.count??0),left=10-count;
 bonusCard.querySelector('strong').textContent=count?'Pizzabonus: '+count+' av 10':'Pizzabonus';
 bonusCard.querySelector('span').textContent='Kjøp 10 store pizzaer – få den 11. gratis';
 bonusCard.querySelector('em').textContent=!left?'Du har en gratis pizza!':count?left+(left===1?' stor pizza igjen':' store pizzaer igjen'):'Se din pizzabonus';
}
const baseHideAll=hideAll;
hideAll=function(){baseHideAll();nyBonus()};

// ---- Product page ----
$('sheetClose').innerHTML=NY_BACK;$('sheetClose').setAttribute('aria-label','Tilbake til menyen');
// The title leads to the menu, like the titles of the cart and the profile.
$('sheetTitle').onclick=()=>{if(editingCartIndex===null)closeProductSheet();else fatih1HistoryToMenu()};
const amount=nyNode('section','nyAmount','<div class="pick-head"><strong>Antall</strong></div>');
amount.append(document.querySelector('.sheet-footer .qty'));
$('sheetOrderNotice').before(amount);

// ---- Cart ----
for(const id of ['cartClose','fatih1ProfileClose'])$(id).innerHTML=NY_BACK;
const totals=nyNode('div','nyTotals');
$('cartCartStep').append(totals);
const baseCart=renderCartContents;
renderCartContents=function(){
 baseCart();
 for(const node of $('cartItems').querySelectorAll('[data-cart-line]')){
  const line=cart[Number(node.dataset.cartLine)];
  if(line)node.querySelector('.basket-title').insertAdjacentHTML('afterbegin','<span class="ny-times">'+Number(line.qty)+'x</span>');
 }
 const discount=cartMenuIssues.length?0:cartBonusPlan().discount,sum=calculateCartTotal(cart);
 const row=(label,value,cls='')=>'<div class="'+cls+'"><span>'+label+'</span><span>'+value+'</span></div>';
 totals.hidden=!cart.length||!!cartMenuIssues.length;
 totals.innerHTML=(discount?row('Varer',money(sum))+row('Pizzabonus','− '+money(discount)):'')+row('Totalt',money(sum-discount),'is-total');
};

// ---- Contact and pickup time together on the last page ----
const nyBonusChoice=nyNode('label','nyBonusChoice','<input type="checkbox"><span>Bruk pizzabonus automatisk</span>');
const bonusInput=nyBonusChoice.querySelector('input');
$('cartPickupStep').querySelector('.checkout-order-preview').before(nyBonusChoice);
// The choice is stored per phone number, which may not be typed yet: keep it until there is one.
let bonusWish=null,sendBusy=false;
function applyBonusWish(){
 if(bonusWish===null||!fatih1BonusPhone())return;
 if(bonusWish!==fatih1BonusConsentEnabled())$('fatih1BonusConsent').click();
 bonusWish=null;
}
bonusInput.onchange=()=>{
 bonusWish=bonusInput.checked;applyBonusWish();
 if(bonusWish===null)bonusInput.checked=fatih1BonusConsentEnabled();
 pickupSummary();void refreshCartBonus();
};
$('cartContactStep').querySelector('h2').textContent='Kontakt';
$('cartPickupStep').querySelector('h2').textContent='Hentetid';
function nyTotal(){$('cartFooterAmount').textContent=money(calculateCartTotal(cart)-cartBonusPlan().discount)}
const baseSummary=pickupSummary;
pickupSummary=function(){baseSummary();nyTotal()};
const baseNavigate=checkoutNavigate;
checkoutNavigate=function(step){
 const last=step!=='cart';
 baseNavigate(last?'pickup':'cart');
 $('cartRestaurantName').textContent=last?'Kontakt og hentetid':'Handlekurv';
 $('cartFooterTotal').hidden=false;
 $('cartContactStep').hidden=!last;
 // From the cart, the arrow and the title already lead to the menu.
 $('continue').hidden=!last;
 if(!last){$('cartNext').textContent='Gå til bestilling';return}
 $('continue').textContent='Kurv';$('continue').setAttribute('aria-label','Tilbake til handlekurven');
 for(const [id,key] of [['draftFullName','name'],['draftPhone','phone'],['draftEmail','email']])$(id).value=customerContact[key]||'';
 updateContactValidation();
 bonusWish=null;bonusInput.checked=fatih1BonusConsentEnabled();
};
const baseNext=checkoutNext;
checkoutNext=async function(){
 if(checkoutStep!=='pickup'||!getOrderingState().orderable)return baseNext();
 if(sendBusy||orderSubmissionBusy||$('cartNext').disabled)return;
 if(!validateDraftContact()||!requirePickupChoice())return;
 sendBusy=true;$('cartNext').disabled=true;
 const shown=$('cartFooterAmount').textContent;
 try{
  if(!await syncFatih1Customer()){showCheckoutError('Kunne ikke lagre kontaktinformasjonen. Kontroller nettforbindelsen og prøv igjen.');return}
  applyBonusWish();
  if(fatih1BonusConsentEnabled()&&!fatih1BonusCached(fatih1BonusPhone())?.verified)await refreshCartBonus();
  pickupSummary();
  if($('cartFooterAmount').textContent!==shown){showCheckoutError('Totalbeløpet er oppdatert. Kontroller det og send bestillingen på nytt.');return}
 }finally{sendBusy=false;syncCheckoutAvailability()}
 // The customer may have gone back while the contact details were saved.
 if(checkoutStep==='pickup'&&!$('cartSheet').hidden)await submitDraftOrder();
};
updateCartRestaurantBrand=function(){};
$('cartRestaurantName').textContent='Handlekurv';

// ---- Profile ----
const baseBrand=updateRestaurantBrand;
updateRestaurantBrand=function(){baseBrand();$('fatih1ProfileRestaurantName').textContent='Min profil'};
document.addEventListener('DOMContentLoaded',()=>{
 $('cartClose').onclick=checkoutBack;
 // Runs after the shared listener has stored the number: another number has its own bonus.
 $('draftPhone').addEventListener('input',()=>{if(bonusWish===null)bonusInput.checked=fatih1BonusConsentEnabled();pickupSummary()});
});
})();
