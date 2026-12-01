package io.github.sparkcyf.voicesipagent.app

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** Consume complete signed snapshots directly from SSE; fetch only on partial events. */
internal object KolSync {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val http = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS).callTimeout(0, TimeUnit.SECONDS)
        .followRedirects(false).followSslRedirects(false).build()
    private var started = false

    @Synchronized fun start() {
        if(started) return
        started = true
        for (kind in listOf("settings","catalog")) scope.launch {
            var backoff = 2000L
            while(isActive) {
                try {
                    val req = Request.Builder().url(KolHybrid.configUrl(kind))
                        .header("Accept","text/event-stream").header("Cache-Control","no-cache").build()
                    http.newCall(req).execute().use { r ->
                        require(r.isSuccessful)
                        require(r.header("Content-Type","")?.startsWith("text/event-stream")==true)
                        val source=requireNotNull(r.body).source()
                        var event=""
                        val data=StringBuilder()
                        val limit=if(kind=="settings")200000 else 4300000
                        while(isActive&&!source.exhausted()) {
                            val line=source.readUtf8LineStrict(limit.toLong())
                            when {
                                line.startsWith("event:")->event=line.substringAfter(':').trim()
                                line.startsWith("data:")->{
                                    require(data.length+line.length<=limit)
                                    if(data.isNotEmpty())data.append('\n')
                                    data.append(line.substringAfter(':').trimStart())
                                }
                                line.isEmpty()->{
                                    when(event) {
                                        "cancel","auth_revoked"->{KolHybrid.reject(kind);error("stream rejected")}
                                        "keep-alive"->KolHybrid.touch(kind)
                                        "put","patch"->{
                                            val packet=JSONObject(data.toString())
                                            if(event=="put"&&packet.optString("path")=="/"){
                                                val envelope=packet.optJSONObject("data")
                                                if(envelope==null)KolHybrid.reject(kind)
                                                else KolHybrid.accept(kind,envelope.toString())
                                            }else KolHybrid.refreshKind(kind)
                                            backoff=2000L
                                        }
                                    }
                                    event="";data.setLength(0)
                                }
                            }
                        }
                    }
                }catch(_:Exception){}
                delay(backoff)
                backoff=(backoff*2).coerceAtMost(60000L)
            }
        }
    }
}
