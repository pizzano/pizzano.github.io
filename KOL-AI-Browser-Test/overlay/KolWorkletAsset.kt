package io.github.sparkcyf.voicesipagent.app

import android.content.Context
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse

internal object KolWorkletAsset {
    const val URL = "https://chatgpt.com/__kol_local_pcm_v405__/capture.js"
    fun response(ctx:Context,request:WebResourceRequest):WebResourceResponse?{
        if(request.method!="GET"||request.isForMainFrame||request.url.toString()!=URL)return null
        return WebResourceResponse("application/javascript","UTF-8",200,"OK",
            mapOf("Cache-Control" to "no-store","X-Content-Type-Options" to "nosniff"),
            ctx.assets.open("kol-capture-worklet.js"))
    }
}
