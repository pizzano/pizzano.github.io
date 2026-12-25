const test=require('node:test'),assert=require('node:assert/strict'),fs=require('node:fs'),path=require('node:path');
const read=file=>fs.readFileSync(path.join(__dirname,'..',file),'utf8');
const theme=new Function(read('shared/theme.js')+';return BOTheme')();
test('the green defaults in style.css and theme.js are equal',()=>{
 const css=Object.fromEntries([...read('index/style.css').matchAll(/--((?:brand|head|tone)-\d+):(#[0-9a-f]{6})/g)].map(m=>[m[1],m[2]]));
 assert.deepEqual(Object.fromEntries(theme.TOKENS.map(t=>[t.name,t.hex])),css);
});
test('missing or unsafe values fall back to green',()=>{
 for(const value of [null,undefined,'red',{active:'x'},{active:'green',custom:{day:{main:'red;}body{display:none'}}}]){
  const result=theme.normalize(value);
  assert.equal(result.active,'green');assert.equal(result.custom.day.main,theme.PRESETS.green.day.main);assert.equal(theme.css(result),'');
 }
});
test('text stays readable in every theme, also with extreme own colours',()=>{
 const odd=['#ffffff','#000000','#ffff00','#ff00ff','#00ffff','#808080'].map(c=>({day:{main:c,bg:c,head:c},night:{main:c,bg:c,head:c}}));
 for(const colors of [...Object.values(theme.PRESETS),...odd])for(const mode of ['day','night']){
  const night=mode==='night',p=theme.palette(colors[mode],night),at=(a,b,min)=>assert.ok(theme.contrast(a,b)>=min,JSON.stringify(colors[mode])+' '+mode+' '+a+' on '+b);
  at('#ffffff',p['brand-52'],4.5);at('#ffffff',p['head-33'],7);
  at(night?p['tone-960']:p['tone-33'],p['fatih1-page-bg'],7);
  at(night?p['tone-78']:p['tone-51'],night?p['tone-33']:p['fatih1-page-bg'],4.5);
  if(night)at(p['brand-78'],p['tone-33'],4.5);
 }
});
