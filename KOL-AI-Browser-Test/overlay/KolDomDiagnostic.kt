package io.github.sparkcyf.voicesipagent.app

import android.content.Context
import android.content.ClipData
import android.content.ClipboardManager
import android.net.Uri
import android.webkit.WebView
import android.widget.Toast
import org.json.JSONTokener

// Explicit local action only. No page text, input values, URLs, IDs, scripts, cookies or network upload.
internal object KolDomDiagnostic {
    fun inspectTree(ctx:Context,web:WebView){
        android.app.AlertDialog.Builder(ctx).setTitle("Web geliştirici • HTML ağacı")
            .setMessage("Sadece kendi deneme aramanda metinleri kopyala. Görünür Voice ağacı ve seçici sonuçları yerel panoya yazılır. Sayfa dışındaki giriş alanları, çerezler ve gizli değerler alınmaz.")
            .setNeutralButton("İptal",null)
            .setNegativeButton("Yalnızca yapı"){_,_->copyTree(ctx,web,false)}
            .setPositiveButton("Test metni + yapı"){_,_->copyTree(ctx,web,true)}.show()
    }
    private fun copyTree(ctx:Context,web:WebView,includeText:Boolean){
        val u=Uri.parse(web.url.orEmpty())
        if(u.scheme!="https"||u.host!="chatgpt.com"||(u.port!=-1&&u.port!=443))return
        val cfg=KolExtensionConfig.get(ctx)
        val args=org.json.JSONObject().put("includeText",includeText).put("endLabels",org.json.JSONArray(cfg.endLabels)).put("selectors",org.json.JSONArray(cfg.readerSelectors))
        val script=runCatching{ctx.assets.open("kol-web-inspector.js").bufferedReader().use{it.readText()}}.getOrElse{return}
        web.evaluateJavascript("(function(){const KOL_INSPECT_OPTIONS="+args.toString()+";return "+script+";})()"){raw->
            val data=runCatching{JSONTokener(raw?:"null").nextValue() as String}.getOrDefault("")
            if(data.isBlank()||data.length>180000){Toast.makeText(ctx,"HTML ağacı çok büyük veya alınamadı",Toast.LENGTH_SHORT).show();return@evaluateJavascript}
            (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("KOL Web ağacı",data))
            Toast.makeText(ctx,"HTML ağacı panoya kopyalandı",Toast.LENGTH_SHORT).show()
        }
    }
    fun copyTextTest(ctx:Context,web:WebView){
        android.app.AlertDialog.Builder(ctx).setTitle("Metin okuyucu testi").setMessage("Yalnızca kişisel bilgi içermeyen deneme aramasında kullan. Son konuşma parçaları panoya kopyalanacak; gerçek müşteri siparişlerini paylaşma.")
            .setNegativeButton("İptal",null).setPositiveButton("Test metnini kopyala"){_,_->
                val u=Uri.parse(web.url.orEmpty());if(u.scheme!="https"||u.host!="chatgpt.com"||(u.port!=-1&&u.port!=443))return@setPositiveButton
                web.evaluateJavascript("JSON.stringify(window.__kolDigitalMic?.readerDiagnostic()||{error:'reader unavailable'})"){raw->
                    val data=runCatching{JSONTokener(raw?:"null").nextValue() as String}.getOrDefault("")
                    if(data.isBlank()||data.length>20000){Toast.makeText(ctx,"Metin testi alınamadı",Toast.LENGTH_SHORT).show();return@evaluateJavascript}
                    (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("KOL test metni",data))
                    Toast.makeText(ctx,"Test metni kopyalandı",Toast.LENGTH_SHORT).show()
                }
            }.show()
    }
    fun copy(ctx:Context,web:WebView){
        val u=Uri.parse(web.url.orEmpty())
        if(u.scheme!="https"||u.host!="chatgpt.com"||(u.port!=-1&&u.port!=443))return
        val js="""
            (() => {
              if(location.origin!=='https://chatgpt.com')return '';
              const safeLabels=/^(start|end|turn on|turn off|mute|unmute|voice settings|type|send|ask chatgpt|new chat|dictate|skriv|avslutt|start tale|slå på|slå av|aktiver|deaktiver)(?:[ a-zA-ZæøåÆØÅ-]{0,40})$/i;
              const fixedIds=new Set(['voice-mode-button','composer-voice-button','send-button','voice-send-button','voice-commentary-message','avatar-overlay-voice-orb','prompt-textarea']);
              const root=document.createElement('div');
              root.setAttribute('data-diagnostic','structure-only');
              for(const e of document.querySelectorAll('button,textarea,input,[contenteditable=true],[role=status],[data-message-author-role],[data-message-role],[data-testid]')){
                const id=e.getAttribute('data-testid'),label=e.getAttribute('aria-label');
                const role=e.getAttribute('data-message-author-role')||e.getAttribute('data-message-role');
                const isField=e.matches('textarea,[contenteditable=true]');
                const safe=label&&safeLabels.test(label)&&/voice|microphone|tale|mikrofon|^type$|^send$|^skriv$|^ask chatgpt$|^new chat$|^dictate$/i.test(label);
                if(!safe&&!fixedIds.has(id)&&!isField&&role!=='assistant'&&role!=='user')continue;
                const item=document.createElement(e.tagName.toLowerCase());
                if(safe)item.setAttribute('aria-label',label);
                if(fixedIds.has(id))item.setAttribute('data-testid',id);
                if(role==='assistant'||role==='user')item.setAttribute('data-message-role',role);
                if(e.hasAttribute('contenteditable'))item.setAttribute('contenteditable','true');
                if(e.getAttribute('role')==='status')item.setAttribute('role','status');
                if(e.getAttribute('aria-live')==='polite')item.setAttribute('aria-live','polite');
                item.setAttribute('data-visible',String(e.getClientRects().length>0));
                if(e.disabled)item.setAttribute('disabled','');
                if(fixedIds.has(id)||role==='assistant'||role==='user'){
                  const t=(e.innerText||e.textContent||'').trim();
                  item.setAttribute('data-text-length',String(Math.min(t.length,10000)));
                  if(id==='voice-commentary-message'||role==='assistant')item.setAttribute('data-farewell-match',String(/(?:ha det(?: bra)?|ha en (?:fin|god) (?:dag|kveld)|vi ses)[.!\\s]*$/i.test(t)));
                }
                root.append(item);if(root.children.length>=100)break;
              }
              const visibleFarewell=[...document.querySelectorAll('div,p,span')].filter(e=>e.childElementCount===0&&e.getClientRects().length>0&&/(?:ha det(?: bra)?|ha en (?:fin|god) (?:dag|kveld)|vi ses)[.!\\s]*$/i.test((e.innerText||'').trim()));
              root.setAttribute('data-visible-farewell-leaves',String(Math.min(visibleFarewell.length,100)));
              return root.outerHTML;
            })()
        """.trimIndent()
        web.evaluateJavascript(js){raw->
            val data=runCatching{JSONTokener(raw?:"null").nextValue() as String}.getOrDefault("")
            if(data.isBlank()||data.length>20000){Toast.makeText(ctx,"Teşhis alınamadı",Toast.LENGTH_SHORT).show();return@evaluateJavascript}
            (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("KOL HTML teşhisi",data))
            Toast.makeText(ctx,"Güvenli HTML yapısı kopyalandı",Toast.LENGTH_SHORT).show()
        }
    }
}
