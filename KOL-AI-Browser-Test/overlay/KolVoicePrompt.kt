package io.github.sparkcyf.voicesipagent.app

import android.content.Context
import android.net.Uri
import android.webkit.WebView
import org.json.JSONObject

// Best effort fresh-chat setup BEFORE Voice. No callbacks gate microphone activation.
// No pending timers or retained draft; on failure the untouched Voice path continues.
internal class KolVoicePrompt(ctx:Context,private val session:KolBrowserBus.Session,private val web:WebView){
    private val prompt=runCatching{KolPrompt.load(ctx)}.getOrNull()
    private var busy=false
    private var done=false
    private var attempts=0
    var status="Prompt: sayfa bekleniyor"
        private set
    private fun trusted():Boolean=runCatching{
        val u=Uri.parse(web.url.orEmpty())
        u.scheme=="https"&&u.host=="chatgpt.com"&&(u.port==-1||u.port==443)
    }.getOrDefault(false)
    fun tick(){
        if(done||busy||KolBrowserBus.session!==session||session.transferAllowed||!trusted())return
        val p=prompt
        if(p.isNullOrBlank()){done=true;status="Prompt: kayıt bulunamadı";return}
        if(++attempts>12){done=true;status="Prompt atlandı • Voice bağımsız";return}
        busy=true
        val js="""
          (() => {
            if(location.origin!=='https://chatgpt.com'||location.pathname!=='/'||document.readyState!=='complete')return 'retry';
            if(window.__kolStartupPromptSubmitted)return 'submitted';
            if(window.__kolDigitalMic?.status()?.micReady)return 'skipped';
            if(document.querySelector('[data-message-author-role]'))return 'skipped';
            const text=${JSONObject.quote(p)};
            const box=document.querySelector('#prompt-textarea');
            if(!box||!box.getClientRects().length)return 'retry';
            const norm=s=>String(s||'').replace(/\s+/g,' ').trim();
            const value=()=>norm(box instanceof HTMLTextAreaElement?box.value:box.innerText||box.textContent);
            if(value())return 'skipped';
            const form=box.closest('form');
            if(!form)return 'retry';
            const write=t=>{
              if(box instanceof HTMLTextAreaElement){
                Object.getOwnPropertyDescriptor(HTMLTextAreaElement.prototype,'value').set.call(box,t);
                box.dispatchEvent(new Event('input',{bubbles:true}));
              }else if(box.isContentEditable){
                box.focus();
                const range=document.createRange(),sel=window.getSelection();
                range.selectNodeContents(box);sel.removeAllRanges();sel.addRange(range);
                document.execCommand(t?'insertText':'delete',false,t||null);
              }
            };
            try{
              write(text);
              if(value()!==norm(text)){if(value())write('');return 'retry';}
              const b=form.querySelector('button[data-testid="send-button"]');
              if(!b||!b.getClientRects().length||b.disabled||b.getAttribute('aria-disabled')==='true'){
                write('');return 'retry';
              }
              window.__kolStartupPromptSubmitted=true;
              b.click();
              return 'submitted';
            }catch(e){
              if(!window.__kolStartupPromptSubmitted&&value()===norm(text))write('');
              return window.__kolStartupPromptSubmitted?'submitted':'skipped';
            }
          })()
        """.trimIndent()
        runCatching{web.evaluateJavascript(js){raw->
            busy=false
            if(KolBrowserBus.session!==session)return@evaluateJavascript
            when(raw){
                "\"submitted\""->{done=true;status="Prompt: gönderme düğmesine basıldı"}
                "\"retry\""->status="Prompt: uygun mesaj alanı bekleniyor"
                else->{done=true;status="Prompt atlandı • Voice bağımsız"}
            }
        }}.onFailure{busy=false;done=true;status="Prompt atlandı • Voice bağımsız"}
    }
}
