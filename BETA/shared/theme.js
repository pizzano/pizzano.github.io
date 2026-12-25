// Customer colour themes. Shared by index.html and the admin preview.
// Only settings/customerTheme is stored; every other shade is calculated here.
// The green defaults live in index/style.css and are repeated in TOKENS
// (tests/theme.test.cjs keeps the two lists equal).
const BOTheme=(()=>{
 const CACHE_KEY='kol-beta-customer-theme-v1';
 const TOKENS='brand-36:064b34 brand-39:0e543e brand-42:105c44 brand-45:116649 brand-48:126b4f brand-52:087b57 brand-57:368d6a brand-60:1a9669 brand-63:19a477 brand-66:28aa76 brand-69:41b386 brand-72:64bb8f brand-78:7ccaa1 brand-81:88d1a5 brand-84:8de0b9 head-21:081f1b head-24:04231d head-27:0c2a23 head-30:0f372d head-33:0d3c31 head-39:124e40 tone-21:0c1c19 tone-24:0a241e tone-27:102c24 tone-30:15372e tone-33:173d31 tone-36:1d483a tone-39:234e3e tone-42:295846 tone-45:2c5f4c tone-48:3e6857 tone-51:4b6c5d tone-54:477864 tone-57:55826c tone-60:638779 tone-63:689581 tone-66:739b87 tone-72:92a99f tone-75:94b7a5 tone-78:a8bdb2 tone-81:a9cab9 tone-84:b5d4c4 tone-87:bedbcc tone-90:c6e4d5 tone-900:cae8d8 tone-915:d3e9dc tone-930:dcede3 tone-945:e0f2e7 tone-960:e7f6ed tone-975:eefaf2 tone-990:f3fef7'.split(' ').map(entry=>{
  const [name,hex]=entry.split(':');return {name,family:name.split('-')[0],hex:'#'+hex};
 });
 const PRESETS={
  green:{day:{main:'#087b57',bg:'#f5f5f5',head:'#0f372d'},night:{main:'#087b57',bg:'#102c24',head:'#0c2a23'}},
  red:{day:{main:'#c8281e',bg:'#f7f6f5',head:'#1f1a19'},night:{main:'#d2382b',bg:'#191615',head:'#120f0e'}},
  blue:{day:{main:'#1264c8',bg:'#f5f6f8',head:'#12233d'},night:{main:'#2b72d6',bg:'#151a22',head:'#0f131a'}}
 };
 const clamp=(value,low,high)=>Math.min(high,Math.max(low,value));
 const linear=c=>c<=.04045?c/12.92:((c+.055)/1.055)**2.4;
 const channels=hex=>[1,3,5].map(i=>linear(parseInt(hex.slice(i,i+2),16)/255));
 const luminance=hex=>{const [r,g,b]=channels(hex);return .2126*r+.7152*g+.0722*b};
 function contrast(a,b){const x=luminance(a),y=luminance(b);return (Math.max(x,y)+.05)/(Math.min(x,y)+.05)}
 // OKLCH keeps the perceived lightness equal when only the hue changes.
 function toLch(hex){
  const [r,g,b]=channels(hex);
  const l=Math.cbrt(.4122214708*r+.5363325363*g+.0514459929*b);
  const m=Math.cbrt(.2119034982*r+.6806995451*g+.1073969566*b);
  const s=Math.cbrt(.0883024619*r+.2817188376*g+.6299787005*b);
  const A=1.9779984951*l-2.428592205*m+.4505937099*s,B=.0259040371*l+.7827717662*m-.808675766*s;
  return {l:.2104542553*l+.793617785*m-.0040720468*s,c:Math.hypot(A,B),h:Math.atan2(B,A)};
 }
 function rgbOf(L,C,h){
  const a=C*Math.cos(h),b=C*Math.sin(h);
  const l=(L+.3963377774*a+.2158037573*b)**3,m=(L-.1055613458*a-.0638541728*b)**3,s=(L-.0894841775*a-1.291485548*b)**3;
  return [4.0767416621*l-3.3077115913*m+.2309699292*s,-1.2684380046*l+2.6097574011*m-.3413193965*s,-.0041960863*l-.7034186147*m+1.707614701*s];
 }
 function toHex(L,C,h){
  let rgb=rgbOf(L,C,h);
  // Lower the saturation, not the lightness, when a screen cannot show the colour.
  while(C>.001&&rgb.some(v=>v<-.0005||v>1.0005)){C*=.94;rgb=rgbOf(L,C,h)}
  return '#'+rgb.map(v=>{
   const c=clamp(v,0,1),out=c<=.0031308?c*12.92:1.055*c**(1/2.4)-.055;
   return Math.round(out*255).toString(16).padStart(2,'0');
  }).join('');
 }
 const isHex=value=>typeof value==='string'&&/^#[0-9a-f]{6}$/i.test(value);
 function normalize(value){
  const source=value&&typeof value==='object'?value:{};
  const custom={};
  for(const mode of ['day','night']){
   custom[mode]={};
   for(const key of ['main','bg','head']){
    const color=source.custom?.[mode]?.[key];
    custom[mode][key]=isHex(color)?color.toLowerCase():PRESETS.green[mode][key];
   }
  }
  return {active:['green','red','blue','custom'].includes(source.active)?source.active:'green',custom};
 }
 const colorsOf=theme=>theme.active==='custom'?theme.custom:PRESETS[theme.active];
 // Keeps white button text, page text and header text readable for any choice.
 function safe(colors,night){
  const main=toLch(colors.main),bg=toLch(colors.bg),head=toLch(colors.head);
  main.l=clamp(main.l,.4,.62);
  while(contrast(toHex(main.l,main.c,main.h),'#ffffff')<4.6)main.l-=.005;
  bg.l=night?clamp(bg.l,.17,.3):clamp(bg.l,.94,1);bg.c=Math.min(bg.c,night?.05:.03);
  head.l=clamp(head.l,.14,.4);head.c=Math.min(head.c,.12);
  return {main,bg,head};
 }
 function palette(colors,night){
  const {main,bg,head}=safe(colors,night),result={};
  const tint=clamp(main.c/.11,0,1.5);
  for(const token of TOKENS){
   const base=toLch(token.hex);
   if(token.family==='brand'){
    const shift=(main.l-.52)*clamp((.8-base.l)/.23,0,1);
    result[token.name]=toHex(base.l+shift,main.c*clamp(base.c/.11,.6,1.15),main.h);
   }else if(token.family==='head'){
    result[token.name]=toHex(clamp(base.l+(head.l-(night?.27:.31))*.9,.1,.42),head.c,head.h);
   }else if(night&&base.l<.5){
    // Page, card and field shades follow the chosen night background.
    result[token.name]=toHex(clamp(bg.l+(base.l-.272)*.95,.1,.52),bg.c+Math.max(0,base.l-.3)*.06*tint,bg.c>.012?bg.h:main.h);
   }else{
    const pale=base.l>.85;
    result[token.name]=toHex(base.l,(pale?Math.min(base.c,.03)*.75:base.l>.5?.018:.02)*tint,pale?main.h:night?bg.h:main.h);
   }
  }
  result['fatih1-page-bg']=toHex(bg.l,bg.c,bg.h);
  // Soft glows behind the cart: an existing shade plus transparency.
  Object.assign(result,{
   'glow-head-a':result[night?'brand-36':'head-39']+'a6','glow-head-b':result['head-30']+'80',
   'glow-day-a':result['tone-930']+'ae','glow-day-b':result['tone-930']+'bb','glow-night':result['tone-36']+'aa'
  });
  result.picked=toHex(night?.66:.6,main.c,main.h);
  return result;
 }
 function css(theme){
  if(theme.active==='green')return '';
  const colors=colorsOf(theme),block=(selector,values)=>selector+'{'+Object.entries(values).map(([name,value])=>'--'+name+':'+value).join(';')+'}';
  return block(':root',palette(colors.day,false))+block('html[data-fatih1-theme="dark"]',palette(colors.night,true));
 }
 let current=normalize(null);
 function metaColor(dark){
  if(current.active==='green')return dark?'#091f1b':'#133d32';
  const {head}=safe(colorsOf(current)[dark?'night':'day'],dark);
  return toHex(head.l,head.c,head.h);
 }
 function apply(value,remember=true){
  current=normalize(value);
  let style=document.getElementById('boThemeColors');
  if(!style){style=document.createElement('style');style.id='boThemeColors';document.head.append(style)}
  const text=css(current);
  if(style.textContent!==text)style.textContent=text;
  const meta=document.querySelector('meta[name="theme-color"]');
  if(meta)meta.content=metaColor(document.documentElement.dataset.fatih1Theme==='dark');
  if(remember)try{localStorage.setItem(CACHE_KEY,JSON.stringify(current))}catch{}
 }
 // Runs before the first paint, so a returning customer never sees the old colours.
 function applyCached(){
  try{const saved=localStorage.getItem(CACHE_KEY);if(saved)apply(JSON.parse(saved),false)}catch{}
 }
 return {PRESETS,TOKENS,normalize,colorsOf,palette,contrast,css,metaColor,apply,applyCached};
})();
