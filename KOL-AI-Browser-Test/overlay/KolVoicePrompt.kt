package io.github.sparkcyf.voicesipagent.app

import android.content.Context
import android.net.Uri
import android.webkit.WebView
import org.json.JSONObject

// Optional text prompt on an already-connected Voice screen.
// This helper cannot change the media session, start/stop Voice, or navigate.
internal class KolVoicePrompt(ctx:Context, private val session:KolBrowserBus.Session, private val web:WebView){
    private val prompt=runCatching{KolPrompt.load(ctx).substringBefore("\n\nDette er oppsett før telefonsamtalen.").replace("Svar på dette oppsettet kun med KLAR. Når talesamtalen starter, hils kunden muntlig.","")+"\nDu er nå i en aktiv talesamtale. Hils kunden muntlig hvis du ikke allerede har gjort det. Ikke svar KLAR."}.getOrNull()
    private var started=false
    private var busy=false
    private var finished=false
    private var attempts=0
    var status="Prompt: bağlantı bekleniyor"
        private set
    private fun trusted():Boolean=runCatching{
        val u=Uri.parse(web.url.orEmpty())
        u.scheme=="https"&&u.host=="chatgpt.com"&&(u.port==-1||u.port==443)
    }.getOrDefault(false)
    fun tick(){
        if(finished||busy||KolBrowserBus.session!==session||!session.voiceReady||!trusted())return
        val p=prompt
        if(p.isNullOrBlank()){finished=true;status="Prompt: kayıt bulunamadı";return}
        if(!started){
            started=true;busy=true;status="Prompt: sesli ekranda deneniyor"
            val js="""
                (() => {
                  if(location.origin!=='https://chatgpt.com'||!window.__kolDigitalMic?.status()?.ready)return 'skipped';
                  if(window.__kolVoicePromptResult)return window.__kolVoicePromptResult;
                  const text=${JSONObject.quote(p)};
                  const shown=e=>{
                    if(!e||!e.getClientRects().length||getComputedStyle(e).visibility!=='visible')return false;
                    const r=e.getBoundingClientRect(), x=r.left+r.width/2,y=r.top+r.height/2;
                    const top=document.elementFromPoint(x,y);
                    return !!top&&(top===e||e.contains(top));
                  };
                  const boxes=[...document.querySelectorAll('textarea[placeholder="Skriv"],textarea[placeholder="Type"],textarea[placeholder="Yaz"],#prompt-textarea')].filter(shown);
                  const box=boxes.find(e=>e instanceof HTMLTextAreaElement||e.isContentEditable);
                  if(!box)return 'skipped';
                  const norm=s=>String(s||'').replace(/\s+/g,' ').trim();
                  const value=()=>norm(box instanceof HTMLTextAreaElement?box.value:box.innerText||box.textContent);
                  if(value())return 'skipped';
                  const write=t=>{
                    if(box instanceof HTMLTextAreaElement){
                      Object.getOwnPropertyDescriptor(HTMLTextAreaElement.prototype,'value').set.call(box,t);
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
                    const buttons=[...document.querySelectorAll('button[data-testid="send-button"],button[aria-label="Send melding"],button[aria-label="Send message"],button[aria-label="Mesaj gönder"]')].filter(e=>shown(e)&&!e.disabled&&e.getAttribute('aria-disabled')!=='true');
                    const form=box.closest('form');
                    if(form){const local=buttons.filter(b=>form.contains(b));return local.length===1?local[0]:null;}
                    let parent=box.parentElement;
                    for(let i=0;i<5&&parent&&parent!==document.body;i++,parent=parent.parentElement){
                      const local=buttons.filter(b=>parent.contains(b));
                      if(local.length===1)return local[0];
                    }
                    return null;
                  };
                  const result=r=>window.__kolVoicePromptResult=r;
                  const clearOwn=()=>{if(box.isConnected&&value()===norm(text))write('');};
                  result('pending');
                  // Only write into an empty composer on the active Voice page.
                  // Never press a generic button or the Voice control.
                  if(box instanceof HTMLTextAreaElement)write(text);
                  else{
                    box.focus();
                    document.execCommand('insertText',false,text);
                  }
                  if(value()!==norm(text)){clearOwn();return result('skipped');}
                  let checks=0;
                  const attempt=()=>{
                    if(location.origin!=='https://chatgpt.com'||!window.__kolDigitalMic?.status()?.ready||!box.isConnected||value()!==norm(text)){clearOwn();return result('skipped');}
                    const b=send();
                    if(b){
                      result('submitted');
                      b.click();
                      return;
                    }
                    if(++checks>=4){clearOwn();return result('skipped');}
                    setTimeout(attempt,100);
                  };
                  setTimeout(attempt,50);
                  return 'pending';
                })()
            """.trimIndent()
            runCatching{web.evaluateJavascript(js){raw->
                busy=false
                if(KolBrowserBus.session!==session)return@evaluateJavascript
                read(raw)
            }}.onFailure{busy=false;finished=true;status="Prompt atlandı • Voice bağımsız"}
        }else{
            if(++attempts>15){finished=true;status="Prompt sonucu doğrulanamadı";return}
            busy=true
            runCatching{web.evaluateJavascript("window.__kolVoicePromptResult||'skipped'"){raw->
                busy=false
                if(KolBrowserBus.session===session)read(raw)
            }}.onFailure{busy=false;finished=true;status="Prompt atlandı • Voice bağımsız"}
        }
    }
    private fun read(raw:String?){
        when(raw){
            "\"pending\""->status="Prompt: gönderme deneniyor"
            "\"submitted\""->{finished=true;status="Prompt: gönderme düğmesine basıldı"}
            else->{finished=true;status="Prompt atlandı • Voice bağımsız"}
        }
    }
}
