(() => {
  if(location.origin!=="https://chatgpt.com")return "";
  const options=KOL_INSPECT_OPTIONS;
  const excluded="script,style,link,meta,iframe,object,embed,svg,canvas,img,audio,video,input,textarea,select,form,[contenteditable=true],[hidden],[aria-hidden=true]";
  const visible=n=>n.getClientRects().length>0&&getComputedStyle(n).visibility!=="hidden";
  const orbs=[...document.querySelectorAll('[data-testid="avatar-overlay-voice-orb"]')].filter(visible);
  const buttons=[...document.querySelectorAll("button")].filter(n=>visible(n)&&options.endLabels.some(v=>v.toLowerCase()===(n.getAttribute("aria-label")||"").trim().toLowerCase()));
  let root=orbs.length===1&&buttons.length===1?orbs[0]:null;
  while(root&&!root.contains(buttons[0]))root=root.parentElement;
  if(root===document.body||root===document.documentElement)root=null;
  const scope=root||document.body;
  const copy=document.createElement("div");
  copy.setAttribute("data-diagnostic","v2-visible-tree");
  copy.setAttribute("data-scope",root?"voice-overlay":"page-structure-only");
  let count=0,chars=0,truncated=false;
  function walk(node,parent,depth){
    if(count>=800||chars>=32000||depth>30){truncated=true;return;}
    if(node.nodeType===3){
      if(!options.includeText||!root)return;
      const t=node.nodeValue.trim();if(!t)return;
      const value=t.slice(0,350);chars+=value.length;
      parent.append(document.createTextNode(value));return;
    }
    if(node.nodeType!==1||node.matches(excluded))return;
    if(!visible(node)){for(const ch of node.children){if(count>=800){truncated=true;break;}walk(ch,parent,depth+1);}return;}
    const tag=node.tagName.toLowerCase();
    if(!/^[a-z][a-z0-9-]{0,30}$/.test(tag))return;
    const n=document.createElement(tag.includes("-")?"div":tag);count++;
    const classes=[...node.classList].filter(v=>/^[A-Za-z0-9_:\-\[\]./%]{1,80}$/.test(v)).slice(0,10);
    if(classes.length)n.setAttribute("class",classes.join(" "));
    for(const key of ["data-testid","data-message-author-role","data-message-role","role","aria-live"]){
      const v=node.getAttribute(key);if(v&&/^[A-Za-z0-9_-]{1,80}$/.test(v))n.setAttribute(key,v);
    }
    const label=node.getAttribute("aria-label");if(tag==="button"&&label&&/^(start|end|mute|unmute|avslutt|slå av|slå på|start tale|send|skriv|voice)/i.test(label)&&label.length<80)n.setAttribute("aria-label",label);
    parent.append(n);
    for(const ch of node.childNodes){if(count>=800||chars>=32000){truncated=true;break;}walk(ch,n,depth+1);}
  }
  if(scope)walk(scope,copy,0);
  copy.setAttribute("data-node-count",String(count));copy.setAttribute("data-truncated",String(truncated));
  const queries=options.selectors.map(selector=>{
    try{const matches=[...(scope||document.body).querySelectorAll(selector)].filter(n=>visible(n)&&!n.closest(excluded)).slice(-20);return {selector,count:matches.length,text:options.includeText&&root?matches.map(n=>(n.innerText||n.textContent||"").trim().slice(0,350)):[]};}catch(e){return {selector,error:"invalid"};}
  });
  return JSON.stringify({tree:copy.outerHTML,queries,scope:root?"voice-overlay":"page-structure-only",count,truncated});
})()