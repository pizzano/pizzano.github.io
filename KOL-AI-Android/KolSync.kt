package io.github.sparkcyf.voicesipagent.app

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/** Event-driven configuration invalidation. No recurring full-menu poll. */
internal object KolSync {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val dirty = Channel<Unit>(Channel.CONFLATED)
    private val http = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS).callTimeout(0, TimeUnit.SECONDS)
        .followRedirects(false).followSslRedirects(false).build()
    private const val db = "https://kol-grill-pizza-default-rtdb.firebaseio.com"
    private var started = false

    @Synchronized fun start() {
        if(started) return
        started = true
        scope.launch {
            for (signal in dirty) {
                delay(1200)
                while(dirty.tryReceive().isSuccess) { }
                while(KolHybrid.syncing.value) delay(250)
                // KolAiEndpoint takes an immutable settings snapshot per conversation.
                KolHybrid.refresh()
            }
        }
        for (path in listOf("/settings.json", "/catalog.json")) scope.launch {
            var backoff = 2000L
            while(isActive) {
                try {
                    val req = Request.Builder().url(db + path)
                        .header("Accept", "text/event-stream").header("Cache-Control","no-cache").build()
                    http.newCall(req).execute().use { r ->
                        require(r.isSuccessful)
                        require(r.header("Content-Type","")?.startsWith("text/event-stream") == true)
                        val source = requireNotNull(r.body).source()
                        var event = ""
                        var hasData = false
                        while(isActive && !source.exhausted()) {
                            val line = source.readUtf8LineStrict(2100000L)
                            when {
                                line.startsWith("event:") -> event = line.substringAfter(':').trim()
                                line.startsWith("data:") -> hasData = true
                                line.isEmpty() -> {
                                    if(event in setOf("cancel","auth_revoked")) error("stream rejected")
                                    if(hasData && event in setOf("put","patch")) {
                                        dirty.trySend(Unit)
                                        backoff = 2000L
                                    }
                                    event = ""
                                    hasData = false
                                }
                            }
                        }
                    }
                } catch (_: Exception) { }
                delay(backoff)
                backoff = (backoff * 2).coerceAtMost(60000L)
            }
        }
        dirty.trySend(Unit)
    }
}
