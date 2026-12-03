package io.github.sparkcyf.voicesipagent.app

import android.webkit.WebView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import androidx.webkit.WebMessageCompat
import androidx.webkit.JavaScriptReplyProxy
import java.util.WeakHashMap

internal object KolWarmRelay {
    class Slot { var receive:((WebMessageCompat,JavaScriptReplyProxy)->Unit)?=null }
    private val slots=WeakHashMap<WebView,Slot>()
    fun install(w:WebView):Slot {
        slots[w]?.let{return it}
        require(WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)&&WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_ARRAY_BUFFER))
        val slot=Slot()
        WebViewCompat.addWebMessageListener(w,"KolPcmV4",setOf("https://chatgpt.com")){view,msg,source,main,reply->
            if(main&&source.scheme=="https"&&source.host=="chatgpt.com"&&(source.port==-1||source.port==443)&&KolWarmBrowser.trusted(view.url))slot.receive?.invoke(msg,reply)
        }
        slots[w]=slot
        return slot
    }
    fun remove(w:WebView){
        slots.remove(w)?.receive=null
        runCatching{WebViewCompat.removeWebMessageListener(w,"KolPcmV4")}
    }
}
