package io.github.sparkcyf.voicesipagent.app

import android.content.Context
import android.net.Uri
import android.webkit.WebView
import org.json.JSONObject

// Optional text prompt on an already-connected Voice screen.
// This helper cannot change the media session, start/stop Voice, or navigate.
internal class KolVoiceGreeting(ctx:Context, private val session:KolBrowserBus.Session, private val web:WebView){
    private val config=session.remoteConfig
    private val prompt=if(config.enabled)config.openingPrompt else null
    private var started=false
    private var busy=false
    private var finished=false
    private var probes=0
    var status="Karşılama: bağlantı bekleniyor"
        private set
    private fun trusted():Boolean=runCatching{
        val u=Uri.parse(web.url.orEmpty())
        u.scheme=="https"&&u.host=="chatgpt.com"&&(u.port==-1||u.port==443)
    }.getOrDefault(false)
    fun tick(){
        if(session.greetingSubmitted||finished||busy||KolBrowserBus.session!==session||!session.answered||!session.disclosurePlayed||!trusted())return
        val p=prompt
        if(p.isNullOrBlank()){finished=true;status="Karşılama kapalı";return}
        if(!started){
            started=true;busy=true;status="Karşılama: sesli ekranda deneniyor"
            val js="""
                (() => {
                  if(location.origin!=='https://chatgpt.com'||!window.__kolDigitalMic?.voiceComposerReady())return 'retry';
                  if(window.__kolVoiceGreetingResult&&window.__kolVoiceGreetingResult!=='retry')return window.__kolVoiceGreetingResult;
                  const text=${JSONObject.quote(p)};
                  // The preloaded prompt remains in page memory, never sent before this active call.
                  
                  const composerLabels=${org.json.JSONArray(config.composerLabels).toString()}.map(x=>x.toLowerCase());
                  const sendLabels=${org.json.JSONArray(config.sendLabels).toString()}.map(x=>x.toLowerCase());
                  const sendIds=[...${org.json.JSONArray(config.sendTestIds).toString()},'composer-send-button','voice-composer-send-button'];
                  sendLabels.push('send prompt','send inn melding','send beskjed','send tekstmelding');
                  const shown=e=>{
                    if(!e||!e.getClientRects().length||getComputedStyle(e).visibility!=='visible')return false;
                    const r=e.getBoundingClientRect(), x=r.left+r.width/2,y=r.top+r.height/2;
                    return r.width>0&&r.height>0&&!e.closest('[hidden],[aria-hidden="true"],[inert]');
                  };
                  const legacy=[...document.querySelectorAll('input[placeholder="Skriv"],input[placeholder="Type"],textarea[placeholder="Skriv"],textarea[placeholder="Type"],textarea[placeholder="Yaz"],textarea[placeholder="Skriv en melding"],[contenteditable="true"][data-placeholder="Skriv"],#prompt-textarea')].filter(shown);
                  const textEntry=e=>e instanceof HTMLTextAreaElement||(e instanceof HTMLInputElement&&e.type==='text')||e.isContentEditable;
                  const named=e=>/^(skriv|type|yaz|message|melding|mesaj)(\b|$)/i.test([e.getAttribute('placeholder'),e.getAttribute('data-placeholder'),e.getAttribute('aria-label')].filter(Boolean).join(' ').trim());
                  const candidates=[...new Set([...legacy,...document.querySelectorAll('input,textarea,[contenteditable="true"],[role="textbox"]')])].filter(e=>shown(e)&&textEntry(e)&&!e.disabled&&!e.readOnly);
                  const matched=candidates.filter(e=>named(e)||legacy.includes(e)||['placeholder','data-placeholder','aria-label'].some(k=>composerLabels.includes((e.getAttribute(k)||'').trim().toLowerCase())));
                  const focused=matched.filter(e=>e===document.activeElement||e.contains(document.activeElement));
                  const box=matched.length===1?matched[0]:focused.length===1?focused[0]:null;
                  if(!box){
                    const toggles=[...document.querySelectorAll('button')].filter(e=>shown(e)&&/^(type|type a message|show keyboard|switch to text|skriv|skriv en melding|vis tastatur|yaz|klavyeyi göster)$/i.test((e.getAttribute('aria-label')||'').trim()));
                    if(toggles.length===1&&Date.now()-(window.__kolTextToggleAt||0)>1200){window.__kolTextToggleAt=Date.now();toggles[0].click();}
                    return 'retry';
                  }
                  const norm=s=>String(s||'').replace(/\s+/g,' ').trim();
                  const value=()=>norm((box instanceof HTMLTextAreaElement||box instanceof HTMLInputElement)?box.value:box.innerText||box.textContent);
                  if(value()&&value()!==norm(text))return 'existing-draft';
                  const write=t=>{
                    if(box instanceof HTMLTextAreaElement||box instanceof HTMLInputElement){
                      Object.getOwnPropertyDescriptor(box instanceof HTMLInputElement?HTMLInputElement.prototype:HTMLTextAreaElement.prototype,'value').set.call(box,t);
                      box.dispatchEvent(new Event('input',{bubbles:true}));
                    }else{
                      box.focus();
                      const selection=window.getSelection(), range=document.createRange();
                      range.selectNodeContents(box);selection.removeAllRanges();selection.addRange(range);
                      if(t)document.execCommand('insertText',false,t);
                      else document.execCommand('delete',false,null);
                    }
                  };
                  const send=()=>{
                    const buttons=[...document.querySelectorAll('button')].filter(e=>shown(e)&&!e.disabled&&e.getAttribute('aria-disabled')!=='true'&&(sendLabels.includes((e.getAttribute('aria-label')||'').toLowerCase())||sendIds.includes(e.getAttribute('data-testid'))));
                    const form=box.closest('form');
                    if(form){const local=buttons.filter(b=>form.contains(b));if(local.length===1)return local[0];if(local.length>1)return null;}
                    let parent=box.parentElement;
                    for(let i=0;i<5&&parent&&parent!==document.body;i++,parent=parent.parentElement){
                      const local=buttons.filter(b=>parent.contains(b));
                      if(local.length===1)return local[0];
                    }
                    return null;
                  };
                  const result=r=>window.__kolVoiceGreetingResult=r;
                  const clearOwn=()=>{if(box.isConnected&&value()===norm(text))write('');};
                  result('pending');
                  // Only write into an empty composer on the active Voice page.
                  // Never press a generic button or the Voice control.
                  if(value()===norm(text)){}
                  else if(box instanceof HTMLTextAreaElement||box instanceof HTMLInputElement)write(text);
                  else{
                    box.focus();
                    document.execCommand('insertText',false,text);
                  }
                  if(value()!==norm(text)){if(box.isConnected&&norm(text).startsWith(value()))write('');return result('retry');}
                  let checks=0;
                  const attempt=()=>{
                    if(location.origin!=='https://chatgpt.com'||!window.__kolDigitalMic?.voiceComposerReady()||!box.isConnected||value()!==norm(text)){clearOwn();return result('skipped');}
                    const b=send();
                    if(b){
                      result('clicked');
                      b.click();
                      let verify=0;
                      const confirm=()=>{
                        if(!box.isConnected||value()!==norm(text)){result('submitted');return;}
                        if(++verify>=20){result('unconfirmed');return;}
                        setTimeout(confirm,100);
                      };setTimeout(confirm,100);
                      return;
                    }
                    if(++checks>=10){
                      if(box instanceof HTMLInputElement||box instanceof HTMLTextAreaElement||box.isContentEditable){
                        box.focus();box.dispatchEvent(new KeyboardEvent('keydown',{key:'Enter',code:'Enter',bubbles:true,cancelable:true}));
                        result('clicked');let verify=0;
                        const confirm=()=>{if(!box.isConnected||value()!==norm(text)){result('submitted');return;}if(++verify>=20){result('unconfirmed');return;}setTimeout(confirm,100);};setTimeout(confirm,100);return;
                      }
                      return result('retry');
                    }
                    setTimeout(attempt,100);
                  };
                  attempt();
                  return window.__kolVoiceGreetingResult||'pending';
                })()
            """.trimIndent()
            runCatching{web.evaluateJavascript(js){raw->
                busy=false
                if(KolBrowserBus.session!==session)return@evaluateJavascript
                read(raw)
            }}.onFailure{busy=false;finished=true;status="Karşılama atlandı • Voice bağımsız"}
        }else{
            
            busy=true
            runCatching{web.evaluateJavascript("window.__kolVoiceGreetingResult||'skipped'"){raw->
                busy=false
                if(KolBrowserBus.session===session)read(raw)
            }}.onFailure{busy=false;finished=true;status="Karşılama atlandı • Voice bağımsız"}
        }
    }
    private fun read(raw:String?){
        when(raw){
            "\"pending\"","\"clicked\""->status="Karşılama: gönderme deneniyor"
            "\"submitted\""->{session.greetingSubmitted=true;session.greetingInMs=session.elapsed();finished=true;status="Karşılama: gönderme düğmesine basıldı"}
            "\"unconfirmed\""->{finished=true;status="Karşılama: gönderim doğrulanamadı"}
            "\"retry\""->{if(++probes<200){started=false;status="Karşılama: mesaj alanı bekleniyor"}else{finished=true;status="Karşılama: mesaj alanı bulunamadı"}}
            "\"ambiguous\""->{finished=true;status="Karşılama: birden fazla mesaj alanı"}
            "\"no-send\""->{finished=true;status="Karşılama: gönder düğmesi bulunamadı"}
            "\"existing-draft\""->{finished=true;status="Karşılama: mevcut metin korunuyor"}
            "\"write-failed\""->{finished=true;status="Karşılama: mesaj yazılamadı"}
            else->{finished=true;status="Karşılama atlandı • Voice bağımsız"}
        }
    }
}
