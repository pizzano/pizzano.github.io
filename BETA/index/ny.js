/* ny.html only: the neutral look on top of the shared customer code.
 * It rearranges the existing markup and adds no Firebase reads of its own.
 * ny.html is generated from index.html by tools/build-assets.mjs. */
'use strict';
(()=>{
const nyIcon=(body,width=2.2)=>'<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="'+width+'" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">'+body+'</svg>';
const NY_BACK=nyIcon('<path d="m15 4-7 8 7 8"/>',2.8);
const nyNode=(tag,id,html='')=>{const node=document.createElement(tag);if(id)node.id=id;node.innerHTML=html;return node};

// ---- Header: opening hours under the name, search beside the categories ----
const info=nyNode('button','nyInfo',nyIcon('<circle cx="12" cy="12" r="10"/><path d="M12 11v6M12 7v.1"/>'));
info.type='button';info.className='icon-button';info.setAttribute('aria-label','Restaurantinformasjon');
info.onclick=()=>{fatih1ProfileOpen();fatih1ProfileShowTab('restaurant')};
$('cartOpen').before(info);
document.querySelector('.category-wrap').append($('searchArea'));
// The hits start at the top, also when the search was opened further down.
$('search').addEventListener('input',()=>{$('appViewport').scrollTop=0;window.scrollTo(0,0)});
const hours=nyNode('small','nyHours');
$('brandName').after(hours);
// Open: one quiet line in the header. Closed or preorder: the coloured bar says what the customer must know.
const nyStatus=()=>{
 const open=$('statusBanner').classList.contains('is-open');
 hours.hidden=!open;
 if(open)hours.textContent='Åpent · '+$('statusSubtitle').textContent.replace(/^Åpningstid i dag:\s*/,'');
};
new MutationObserver(nyStatus).observe($('statusBanner'),{attributes:true,childList:true,characterData:true,subtree:true});
// Seldom changed choices live in the profile.
const nyRow=(icon,title,note)=>'<span class="fatih1-profile-menu-icon">'+nyIcon(icon,1.8)+'</span><span class="fatih1-profile-menu-copy"><strong>'+title+'</strong><small>'+note+'</small></span>';
const allergens=document.querySelector('.allergen-switch');
allergens.className='fatih1-profile-menu-row';
allergens.querySelector('span').remove();allergens.querySelector('i').remove();
allergens.insertAdjacentHTML('afterbegin',nyRow('<path d="M12 21V9M12 9c0-3 1.500-5 4-6 0 3-1.500 5-4 6Zm0 0c0-3-1.500-5-4-6 0 3 1.500 5 4 6Zm0 6c0-2.500 2-4 5-4 0 2.500-2 4-5 4Zm0 0c0-2.500-2-4-5-4 0 2.500 2 4 5 4Z"/>','Vis allergener i menyen','Allergenene står under hver rett.'));
const night=nyNode('button','nyNight',nyRow('<path d="M20 14.500A8.500 8.500 0 0 1 9.500 4 8.500 8.500 0 1 0 20 14.500Z"/>','Mørk modus','Mørk bakgrunn på hele siden.')+'<span class="fatih1-switch" aria-hidden="true"></span>');
night.type='button';night.className='fatih1-profile-menu-row';night.setAttribute('role','switch');
night.onclick=()=>$('fatih1ThemeToggle').click();
$('fatih1SmsToggle').after(allergens,night);
const baseTheme=fatih1ApplyTheme;
fatih1ApplyTheme=function(...args){baseTheme(...args);night.setAttribute('aria-checked',String(document.documentElement.dataset.fatih1Theme==='dark'))};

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
 // "Bestselger" shares the line with the name, so it does not make the row taller.
 for(const tag of $('menu').querySelectorAll('.product-info>.product-tag')){
  const title=tag.parentNode.querySelector('h3');
  title.append(tag);
  title.style.paddingRight=tag.closest('.product-card').querySelector('.product-price').offsetWidth+6+'px';
 }
 const blocks=new Map(menuBlocks().map(block=>[block.id,block]));
 for(const section of $('menu').querySelectorAll('.menu-section')){
  const id=section.id.slice('category-'.length),title=section.querySelector('.section-title');
  title.setAttribute('role','button');title.tabIndex=0;title.dataset.nyFold=id;
  section.dataset.nyPhoto=blocks.get(id)?.items.find(item=>item.imageUrl)?.imageUrl||'';
  if(section.dataset.nyPhoto&&!searching)section.querySelector('.menu-box').before(nyNode('div','',''));
  section.querySelector('.menu-box').previousElementSibling.matches('div')&&(section.querySelector('.menu-box').previousElementSibling.className='ny-photo');
  nyFold(section,searching||!nyClosed.has(id));
 }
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
// Product cards like the cart of the earlier demo page: one row per pizza, then the extras, then the sum.
const nyGift=nyIcon('<rect x="3" y="9" width="18" height="12" rx="1.5"/><path d="M2 9h20M12 9v12M12 9H7.7C4.3 9 4 4 7.4 4c2.6 0 4.6 5 4.6 5ZM12 9h4.3C19.7 9 20 4 16.6 4 14 4 12 9 12 9Z"/>',1.9);
const nyEdit=nyIcon('<path d="M12 5H5a2 2 0 0 0-2 2v12a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2v-7"/><path d="m16 4 4 4-9.4 9.4-4.1 1.1 1.1-4.1L17 5a2.1 2.1 0 0 1 3 3"/>',1.8);
cartLineMarkup=function(line,discount=0,actions='',warning=''){
 const qty=Math.max(1,Number(line.qty)||1),total=qty*(Number(line.unitPrice)||0);
 const index=/data-edit="(\d+)"/.exec(actions)?.[1];
 const row=(text,price,cls='')=>'<span class="ny-row '+cls+'"><span>'+text+'</span>'+(price?'<b>'+price+'</b>':'')+'</span>';
 const comment=String(line.comment||'').split(/\r?\n/).map(note=>note.trim()).filter(Boolean).join(' · ');
 let extras=0,rows='';
 for(const group of line.choices||[]){
  const options=list(group.options);
  if(!options.length)continue;
  const each=options.reduce((sum,option)=>sum+Math.max(1,Number(option.count)||1)*(Number(option.price)||0),0);
  extras+=each;
  const one=options.length===1,yes=one&&/^ja(?![a-zæøå])/i.test(String(options[0].label||'').trim());
  const count=one&&each?qty*Math.max(1,Number(options[0].count)||1):1;
  const names=options.map(option=>(!one&&Number(option.count)>1?option.count+' × ':'')+choiceText(group,option)).join(', ');
  const title=String(group.group||'').replace(/^velg\s+/i,'').replace(/\s*\([^)]*\)/g,'').replace(/[\s?:;]+$/,'');
  const named=title&&each&&!yes&&!/^(tilvalg|ekstra|annet|tilbehør)$/i.test(title)&&title.toLocaleLowerCase('no')!==names.toLocaleLowerCase('no');
  rows+=row((count>1?'<i>'+count+'x</i>':'')+(named?'<strong>'+esc(title[0].toLocaleUpperCase('no')+title.slice(1))+':</strong> '+esc(names):'<strong>'+esc(names)+'</strong>'),
   each?money(each*qty):'<small>• inkludert</small>');
 }
 if(line.removedIngredients?.length)rows+=row('<strong>Uten:</strong> '+esc(line.removedIngredients.join(', ')),'','is-note');
 if(comment)rows+=row('<strong>Kommentar:</strong> '+esc(comment),'','is-note');
 const base=money((Number(line.unitPrice)||0)-extras),size=line.size?.label&&line.size.label!=='Standard'?'<strong>Størrelse:</strong> '+esc(line.size.label):'<strong>Pris</strong>';
 let units='';
 const shown=Math.min(qty,10);
 for(let n=0;n<shown;n++)units+=discount&&!n?row(size+' <small>(gratis pizza)</small>','<del>'+base+'</del>'):row(size,base);
 if(qty>shown)units+=row('+ '+(qty-shown)+' stk',base+' / stk');
 const details=units+(rows?'<span class="ny-divider"></span>'+rows:'');
 return (discount?'<div class="ny-gift">'+nyGift+'<strong>Gratis pizza aktivert</strong><strong>Du sparer '+money(discount)+'</strong></div>':'')+
  '<div class="ny-heading"><strong>'+esc(line.name)+'</strong>'+
  (index===undefined?'<span class="ny-qty">'+qty+'×</span>':'<button type="button" class="ny-edit" data-edit="'+index+'" aria-label="Endre '+esc(line.name)+'">'+nyEdit+'</button>'+actions.slice(0,actions.indexOf('<button type="button" class="basket-edit"')))+'</div>'+
  (index===undefined?'<div class="ny-details">'+details+'</div>':'<button type="button" class="ny-details" data-edit="'+index+'" aria-label="Endre detaljer for '+esc(line.name)+'">'+details+'</button>')+
  '<div class="ny-sum"><span>Sum</span><strong>'+(warning?'Må kontrolleres':money(total-discount))+'</strong></div>'+warning;
};
const baseCart=renderCartContents;
renderCartContents=function(){
 baseCart();
 totals.hidden=!cart.length||!!cartMenuIssues.length;
 totals.innerHTML='<span>Totalt</span><strong>'+money(calculateCartTotal(cart)-cartBonusPlan().discount)+'</strong>';
};

// ---- Contact and pickup time: the three steps and the time buttons of the earlier demo page ----
const nyLabels={
 draftFullName:['Hele navn','<circle cx="12" cy="8" r="4"/><path d="M4 21v-2a8 8 0 0 1 16 0v2Z"/>'],
 draftPhone:['Mobilnummer','<path d="M22 16.9v3a2 2 0 0 1-2.200 2A19.800 19.800 0 0 1 2.100 4.200 2 2 0 0 1 4.100 2h3a2 2 0 0 1 2 1.700l.6 2.600a2 2 0 0 1-.4 2.100L8 9.900a16 16 0 0 0 6.100 6.100l1.500-1.300a2 2 0 0 1 2.100-.4l2.600.6a2 2 0 0 1 1.700 2Z"/>'],
 draftEmail:['E-postadresse','<rect x="2.500" y="5" width="19" height="14" rx="1.500"/><path d="m3 6 9 7 9-7"/>']
};
for(const [id,[label,icon]] of Object.entries(nyLabels)){
 const node=nyNode('div','',nyIcon(icon,2)+'<span>'+label+' <small>(påkrevd)</small></span>');
 node.className='ny-label';$(id).closest('.checkout-field').before(node);
}
const nyTimes=nyNode('div','nyTimes');
$('draftPickupTimeBox').after(nyTimes);
let allTimes=false;
const basePickupChoices=renderDraftPickupChoices;
renderDraftPickupChoices=function(){
 basePickupChoices();
 nyTimes.hidden=pickupMode()!=='scheduled';
 if(nyTimes.hidden)return;
 const slots=draftPickupSlots(),chosen=slots.findIndex(slot=>slot.value===pickupSelection.time),all=allTimes||chosen>11;
 nyTimes.innerHTML=slots.length?(all?slots:slots.slice(0,12)).map(slot=>
  '<button type="button" value="'+slot.value+'" aria-pressed="'+(slot.value===pickupSelection.time)+'">'+slot.value.slice(-5)+'</button>').join('')+
  (slots.length>12?'<button type="button" class="ny-more">'+(all?'Vis færre tider':'Vis flere tider ('+(slots.length-12)+')')+'</button>':''):
  '<p>Ingen ledige hentetider i dag</p>';
 nyTimes.querySelector('.ny-more')?.toggleAttribute('hidden',chosen>11);
};
nyTimes.addEventListener('click',event=>{
 const button=event.target.closest('button');
 if(!button)return;
 if(button.value){
  const slot=draftPickupSlots().find(entry=>entry.value===button.value);
  if(slot){pickupSelection.time=slot.value;pickupSelection.label=slot.label;showCheckoutError('')}
 }else allTimes=!allTimes;
 renderDraftPickupChoices();
});
const baseSummary=pickupSummary;
pickupSummary=function(){
 baseSummary();
 const total=money(calculateCartTotal(cart)-cartBonusPlan().discount);
 $('cartFooterAmount').textContent=total;
 const row=(label,value)=>value?'<div><span>'+label+'</span><strong>'+esc(value)+'</strong></div>':'';
 $('draftPickupOrderItems').insertAdjacentHTML('beforeend','<section class="ny-info"><h3>Din informasjon</h3>'+row('Navn',customerContact.name)+
  row('Telefon',customerContact.phone&&'+47 '+customerContact.phone)+row('E-post',customerContact.email)+row('Å betale ved henting',total)+'</section>');
};
const baseNavigate=checkoutNavigate;
checkoutNavigate=function(step){
 if(step!==checkoutStep)allTimes=false;
 baseNavigate(step);
 $('cartRestaurantName').textContent={cart:'Handlekurv',contact:'Kontakt',pickup:'Hentetid'}[step];
 $('cartFooterTotal').hidden=false;
 // The arrow at the top already goes one step back.
 $('continue').hidden=true;
};
updateCartRestaurantBrand=function(){};
$('cartRestaurantName').textContent='Handlekurv';

// ---- Profile ----
const baseBrand=updateRestaurantBrand;
// The orange bar names the open profile page, so the page itself needs no second title.
const profileTitle=()=>{$('fatih1ProfileRestaurantName').textContent=$('fatih1ProfileDetail').hidden?'Min profil':$('fatih1ProfileDetailTitle').textContent};
updateRestaurantBrand=function(){baseBrand();profileTitle()};
const baseProfileTab=fatih1ProfileShowTab;
fatih1ProfileShowTab=function(tab){baseProfileTab(tab);profileTitle()};
document.addEventListener('DOMContentLoaded',()=>{
 $('cartClose').onclick=checkoutBack;
});
})();
