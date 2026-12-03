import assert from "node:assert/strict";import {readFileSync} from "node:fs";
const j=readFileSync(new URL("../overlay/digital-mic.js",import.meta.url),"utf8");
const inject=`window.__test={reset(){active=true;remoteFrames=1;lastRemoteSpeech=1000;lastCallerSpeech=0;lastEndProbe=0;lastRemoteFrame=1000;lastCallerFrame=1000;lastCaption='';lastThanksAt=0;seenCallerSpeech=0;resetEnd();readerEvents=[];orderDraft='';draftAt=0;splitThanksAt=0;splitThanksSource='';splitThanksCallerAt=0;observedKey='';observedNode=null;voiceBaselineText=new Set();voiceBaseline=new WeakMap();},sample:sampleCaption,check:checkEnd,armed:farewellArmed,frames(at){lastRemoteFrame=at;lastCallerFrame=at;},remote(at){lastRemoteSpeech=at;},caller(at){lastCallerSpeech=at;},draft(){return orderDraft;}};\n`;
const script=j.replace(" Object.defineProperty(window,'__kolDigitalMic'",inject+" Object.defineProperty(window,'__kolDigitalMic'");
const cfg={autoEnd:true,endPhrases:["Takk for bestillingen. Ha det bra!"],completionPhrases:["Takk for bestillingen","Takk for samtalen"],farewellPhrases:["Ha det bra"],endQuietMs:3000,endStableMs:3000,readerSelectors:["p.kKnbIo6Y","div.rZKhxa00 p"],transcriptWrapper:"div.rZKhxa00",endLabels:["Avslutt tale"],domProbeMs:200,paragraphProbeMs:600};
let now=1000,mode="assistant";
const n={tagName:"P",innerText:"",textContent:"",getClientRects:()=>[{}],getBoundingClientRect:()=>({left:mode==="right"?200:16}),getAttribute:()=>null,closest:sel=>sel==="div.rZKhxa00"?n:sel.includes("data-message-author-role")&&mode==="user"?{getAttribute:k=>k==="data-message-author-role"?"user":null}:null,compareDocumentPosition:()=>0,querySelectorAll:()=>[],classList:[],parentElement:null};
const orb={getClientRects:()=>[{}],getAttribute:()=>null,parentElement:null,contains:()=>false};
const button={disabled:false,getAttribute:k=>k==="aria-label"?"Avslutt tale":null,getClientRects:()=>[{}],closest:()=>null};
const doc={body:{querySelectorAll:()=>[],childNodes:[]},documentElement:{},querySelectorAll(sel){if(sel==="button")return [button];if(sel.includes("avatar-overlay-voice-orb"))return [orb];if(sel==="p.kKnbIo6Y"||sel==="div.rZKhxa00 p")return [n];return [];},querySelector:()=>null,addEventListener(){}};
const win={KolPcmV4:{postMessage(){}},innerWidth:400,AudioContext:function(){},RTCPeerConnection:function(){}};win.top=win;
new Function("window","location","navigator","document","performance","getComputedStyle","Node","kolConfig",script)(win,{origin:"https://chatgpt.com"},{mediaDevices:{}},doc,{now:()=>now},()=>({textAlign:"left",visibility:"visible"}),{DOCUMENT_POSITION_FOLLOWING:4},cfg);
const api=win.__test;
function reset(){now=1000;mode="assistant";n.innerText=n.textContent="";api.reset();}
function utter(at,text){now=at;n.innerText=n.textContent=text;api.remote(at);api.frames(at);api.sample();return api.check();}
function quiet(at){now=at;api.frames(at);return api.check();}
function prefix(){utter(1000,"Én stor kebab-pizza. Stemmer det");assert.equal(api.draft(),"Én stor kebab-pizza.");utter(3000,"Én stor kebab-pizza. Stemmer det?\n\nTakk");}
reset();prefix();now=3300;api.caller(now);api.frames(now);api.check();utter(3800,"for bestillingen. Ha");utter(4200,"for bestillingen. Ha det b");assert.equal(utter(4600,"for bestillingen. Ha det bra"),false);assert.equal(quiet(7800),true,"reported split sequence closes only after quiet");
reset();utter(1000,"Én stor kebab-pizza. Stemmer det");utter(2000,"for bestillingen. Ha det bra");assert.equal(quiet(5300),true,"terminal farewell without prefix");
reset();prefix();utter(11000,"for bestillingen. Ha det bra");assert.equal(quiet(14200),true,"terminal farewell after expired prefix");
reset();prefix();utter(4000,"Ha det bra");assert.equal(quiet(7300),true,"bare goodbye");
reset();prefix();utter(4000,"for bestillingen. Ha det bra");now=4700;api.caller(now);api.frames(now);api.check();assert.equal(quiet(7100),false,"caller interrupts after farewell");
reset();prefix();mode="user";utter(4000,"for bestillingen. Ha det bra");assert.equal(quiet(6300),false,"user text rejected");
reset();utter(1000,"Takk for bestillingen. Ha det bra!");assert.equal(quiet(4300),true,"complete phrase still works");
reset();utter(1000,"Takk for samtalen. Ha det bra!");assert.equal(quiet(4300),true,"no order farewell");
reset();utter(1000,"Takk");utter(1800,"for samtalen. Ha det bra!");assert.equal(quiet(5000),true,"split no order farewell");
reset();utter(1000,"Takk");utter(1800,"for bestillingen. Ha det bra!");assert.equal(quiet(5000),true,"order readback no longer required for farewell");
reset();utter(1000,"Ha det bra!");assert.equal(quiet(4300),true,"standalone goodbye is terminal");
for(const phrase of ["Ha det","Ha det bra","Ha en fin dag","Ha en god dag","Ha en fin kveld","Ha en god kveld","Ha en hyggelig kveld","Ha en fin helg","God helg","Vi snakkes","Vi ses","Takk for samtalen"]){reset();assert.equal(utter(1000,phrase+"!"),false,"must wait for quiet");assert.equal(quiet(4300),true,phrase);}
reset();mode="user";utter(1000,"Ha det!");assert.equal(quiet(3300),false,"caller farewell cannot arm closure");
reset();utter(1000,"Ha det bra!");now=1800;api.caller(now);api.frames(now);api.check();assert.equal(quiet(4300),false,"caller interruption cancels standalone farewell");
reset();utter(1000,"Ha det bra, men vil du ha noe mer?");assert.equal(quiet(3300),false,"nonterminal farewell rejected");
reset();utter(1000,"Ha det!");now=3300;assert.equal(api.check(),false,"stale media cannot close");
for(const phrase of ["hadetbra","hadet","ha.det.bra","ha. det . bra","Ha, det!","ha detbra","hadet bra","Haenfindag","vi.snakkes","takkforsamtalen","Takk for hjelpen. Ha.det.bra!"]){reset();assert.equal(utter(1000,phrase),false);assert.equal(quiet(4300),true,phrase);}
for(const phrase of ["skadethadetbra","ha.det.bra men vil du ha noe mer","Jeg sa hadetbra i går"]){reset();utter(1000,phrase);assert.equal(quiet(3300),false,phrase);}
reset();now=3000;n.innerText=n.textContent="Takk for bestillingen. Ha det bra!";api.caller(2950);api.frames(now);api.sample();assert.equal(api.check(),false);api.remote(3400);assert.equal(quiet(6600),true,"caption before delayed remote speech");
reset();utter(1000,"Ha det bra");api.remote(1900);assert.equal(quiet(3300),false,"wait until final speech ends");assert.equal(quiet(5200),true);
reset();utter(1000,"Ha det");assert.equal(api.armed(),true,"bare farewell arms native closure");now=3400;assert.equal(api.check(),false,"stale frame browser gate retained");assert.equal(api.armed(),true,"native can finish armed farewell");api.caller(3500);assert.equal(api.armed(),false,"caller speech immediately invalidates armed farewell");
reset();mode="user";utter(1000,"Ha det");assert.equal(api.armed(),false,"customer cannot arm native closure");
reset();utter(1000,"Ha det bra!");assert.equal(quiet(3999),false,"not before three seconds");assert.equal(quiet(4200),true,"three seconds elapsed");
console.log("Closing sequence tests passed: three-second silence gate");
