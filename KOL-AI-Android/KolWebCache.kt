package io.github.sparkcyf.voicesipagent.app

import android.content.Context
import android.util.AtomicFile
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/** GitHub Pages TLS + exact page path. A page is promoted only after the JS bridge handshake. */
internal class KolWebCache(private val context:Context,private val url:String) {
    data class Page(val html:String,val etag:String?,val source:String)
    private val latest=AtomicFile(File(context.filesDir,"kol_web_good_v1.json"))
    private val previous=AtomicFile(File(context.filesDir,"kol_web_previous_v1.json"))
    private val http=OkHttpClient.Builder().callTimeout(12,TimeUnit.SECONDS)
        .followRedirects(false).followSslRedirects(false).build()
    private fun validate(html:String):String {
        require(html.length in 100..350000&&html.startsWith("<!doctype html>",true))
        require(html.contains("KOL_ENGINE_V1")&&html.contains("panel.ready"))
        return html
    }
    private fun read(file:AtomicFile):Page?=runCatching {
        val j=JSONObject(file.readFully().toString(Charsets.UTF_8))
        Page(validate(j.getString("html")),j.optString("etag").ifBlank{null},"cache")
    }.getOrNull()
    private fun write(file:AtomicFile,page:Page){
        val stream=file.startWrite()
        try {
            stream.write(JSONObject().put("html",page.html).put("etag",page.etag.orEmpty()).toString().toByteArray(Charsets.UTF_8))
            file.finishWrite(stream)
        }catch(e:Exception){file.failWrite(stream);throw e}
    }
    private fun bundled()=Page(validate(context.assets.open("kol-v1/index.html").bufferedReader().use{it.readText()}),null,"bundled")
    @Synchronized fun load(fallback:Boolean):Page {
        val cached=read(latest)
        if(fallback)return cached?:read(previous)?:bundled()
        return runCatching {
            val req=Request.Builder().url(url).header("Cache-Control","no-cache").apply {
                cached?.etag?.let{header("If-None-Match",it)}
            }.build()
            http.newCall(req).execute().use{r->
                if(r.code==304&&cached!=null)return@use cached
                require(r.isSuccessful)
                val b=requireNotNull(r.body)
                val src=b.source();src.request(350001L);require(src.buffer.size<=350000L)
                Page(validate(src.readUtf8()),r.header("ETag")?.take(300),"network")
            }
        }.getOrElse{cached?:read(previous)?:bundled()}
    }
    @Synchronized fun promote(page:Page){
        if(page.source!="network")return
        val old=read(latest)
        if(old!=null&&old.html==page.html&&old.etag==page.etag)return
        if(old!=null)write(previous,old)
        write(latest,page)
    }
    @Synchronized fun rollback():Boolean {
        val old=read(previous)?:return false
        write(latest,old)
        return true
    }
}
