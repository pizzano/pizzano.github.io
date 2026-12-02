// Offline pure policy prototype. No network, file access, caller identifiers or native actions.
// The trusted host must validate events, timestamps, order contents and permissions.
(function(root){
 "use strict";
 const norm=s=>String(s||"").toLowerCase().replace(/[^\p{L}\p{N}]+/gu," ").trim();
 const defaults=Object.freeze({quietMs:2000,minConfidence:0.80,endings:["takk for bestillingen ha det","takk for bestillingen ha det bra","takk for bestillingen ha en fin dag","takk for bestillingen ha en god dag"]});
 function create(opts={}){
  const c={...defaults,...opts}; if(!Number.isInteger(c.quietMs)||c.quietMs<2000||c.quietMs>10000||!Number.isFinite(c.minConfidence)||c.minConfidence<0.8||c.minConfidence>1)throw Error("Invalid policy");
  let candidate=null,lastSpeech=0,now=0,order=null,ended=false,approval=false,revision=0;
  function step(event){
   if(!event||!Number.isFinite(event.at)||event.at<now)throw Error("Non-monotonic event");
   now=event.at;
   const actions=[];
   if(ended)return actions;
   switch(event.type){
    case "speech":
     if(!["assistant","caller"].includes(event.role))throw Error("Invalid role");
     lastSpeech=now;
     if(event.role==="caller"){candidate=null;}
     break;
    case "summary":
     // The host supplies a structured draft, not a fabricated order from raw transcript.
     order=event.order;approval=false;candidate=null;revision++;
     break;
    case "customerConfirmed":
     if(order&&event.revision===revision&&event.confidence>=c.minConfidence)approval=true;
     break;
    case "transcript":
     if(!["assistant","caller"].includes(event.role))throw Error("Invalid role");
     if(event.role==="caller"){candidate=null;lastSpeech=now;break;}
     if(event.final===true&&event.confidence>=c.minConfidence&&c.endings.some(s=>norm(event.text).endsWith(norm(s)))){
      candidate={at:now};lastSpeech=Math.max(lastSpeech,now);
     }
     break;
    case "tick":
     if(candidate&&now-Math.max(candidate.at,lastSpeech)>=c.quietMs){
      ended=true;actions.push({type:"endCall",reason:"assistant-farewell-and-silence"});
      if(order&&approval)actions.push({type:"saveLocalDraft",order,revision,customerConfirmed:true,staffReviewRequired:true});
      else if(order)actions.push({type:"saveLocalDraft",order,revision,customerConfirmed:false,staffReviewRequired:true});
     }
     break;
   }
   return actions;
  }
  return Object.freeze({step,revision:()=>revision});
 }
 root.KolLocalOrderPolicy=Object.freeze({create,defaults});
})(typeof globalThis!=="undefined"?globalThis:this);
