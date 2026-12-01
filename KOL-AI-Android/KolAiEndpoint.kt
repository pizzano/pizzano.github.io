package io.github.sparkcyf.voicesipagent.app

import android.util.Base64
import io.github.sparkcyf.voicesipagent.voice.*
import okhttp3.*
import org.json.JSONObject
import org.json.JSONArray
import java.util.ArrayDeque
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.nio.ByteBuffer
import java.nio.ByteOrder

// API credentials are stored by KolAiConfig in Android Keystore-backed local storage.
private fun obj(vararg fields: Pair<String, Any?>): JSONObject =
    JSONObject().apply { fields.forEach { (k, v) -> put(k, v ?: JSONObject.NULL) } }

internal class KolAiEndpoint(private val format: PcmFormat, private val key: String) :
    CallEndpoint, AutoCloseable {
    override val name = "kol-ai"
    private val client = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS).pingInterval(20, TimeUnit.SECONDS).build()
    private val timer = Executors.newSingleThreadScheduledExecutor()
    @Volatile private var closed = false
    @Volatile private var active: AiLeg? = null
    override val status get() = EndpointStatus(!closed, if (closed) "stopped" else "AI test")
    override fun setIncomingCallHandler(handler: IncomingCallHandler?) {}
    override fun addStatusListener(listener: EndpointStatusListener) {}
    override fun removeStatusListener(listener: EndpointStatusListener) {}
    @Synchronized override fun dial(target: String, caller: Party, line: Int?): CallLeg {
        val leg = AiLeg(UUID.randomUUID().toString(), target, format, caller.number.orEmpty())
        if (closed || active?.state?.let { it != LegState.ENDED } == true) {
            leg.hangup(HangupCause.UNAVAILABLE); return leg
        }
        active = leg
        leg.open()
        return leg
    }
    @Synchronized override fun close() {
        closed = true
        active?.hangup(HangupCause.NORMAL)
        timer.shutdownNow()
        client.dispatcher.executorService.shutdown()
        client.connectionPool.evictAll()
    }

    private inner class AiLeg(id: String, target: String, private val pcm: PcmFormat, private val callerNumber: String) :
        AbstractCallLeg(id, "kol-ai", LegDirection.OUTBOUND, Party(target), target) {
        private val callSettings = KolHybrid.state.value
        private val advanced = callSettings.advanced
        private val live = callSettings.model == "gpt-live-1.1"
        private val livePending = linkedMapOf<String, JSONArray>()
        private val liveCalls = mutableSetOf<String>()
        @Volatile private var liveBusy = false
        @Volatile private var liveLastInput = 0L
        @Volatile private var liveLastOutput = 0L
        @Volatile private var livePlayed = false
        @Volatile private var liveFarewellAt = 0L
        @Volatile private var liveFarewellText = false
        private var liveLastRole = ""
        private var liveLastEnd = -10000L
        private var liveTurn = 0
        private fun liveTranscript(event: JSONObject, role: String) = synchronized(transcriptLock) {
            val delta = event.optString("delta")
            if (delta.isEmpty() || ended.get()) return@synchronized
            val start = event.optLong("start_ms", liveLastEnd)
            if (role != liveLastRole || start - liveLastEnd > 1200 || liveTurn == 0) {
                if (turns.size >= 160) { transcriptionIncomplete = true; return@synchronized }
                liveTurn++
                liveLastRole = role
                turns["live-" + liveTurn] = obj("role" to role, "text" to "", "at" to (startedAt + start.coerceAtLeast(0L)))
            }
            liveLastEnd = event.optLong("end_ms", start)
            val turn = turns["live-" + liveTurn] ?: return@synchronized
            turn.put("text", (turn.optString("text") + delta).take(4000))
            if (role == "customer") liveLastInput = System.nanoTime()
            else if (closing) liveFarewellText = true
            Unit
        }
        private fun liveBackendEvent(envelope: JSONObject) {
            val e = envelope.optJSONObject("event") ?: return
            val delegation = envelope.optString("delegation_id").ifBlank { "unassociated" }
            when(e.optString("type")) {
                "response.created", "response.in_progress" -> liveBusy = true
                "response.output_item.done" -> {
                    val item = e.optJSONObject("item") ?: return
                    if (item.optString("type") == "function_call") {
                        val callId = item.optString("call_id")
                        if (callId.isNotBlank() && liveCalls.add(callId))
                            livePending.getOrPut(delegation) { JSONArray() }.put(item)
                    }
                }
                "response.completed" -> {
                    val items = livePending.remove(delegation)
                    liveBusy = false
                    if (items != null && items.length() > 0)
                        handleSummary(obj("status" to "completed", "output" to items))
                }
                "response.failed", "response.incomplete", "response.cancelled" -> {
                    livePending.remove(delegation)
                    liveBusy = false
                    if (!closing) synchronized(lock) { beginFarewell("Beklager, kontakt personalet. Ha det bra.") }
                }
            }
        }
        private val orderingOpenAtStart = advanced.isOpen()
        private val archive = KolArchive.enabled.value
        private val startedAt = System.currentTimeMillis()
        private val transcriptLock = Any()
        private val turns = linkedMapOf<String, JSONObject>()
        private var orderSummary = ""
        private var inputTokens = 0L
        private var outputTokens = 0L
        private val measuredResponses = mutableSetOf<String>()
        private var inputTextTokens = 0L
        private var inputAudioTokens = 0L
        private var inputImageTokens = 0L
        private var cachedTokens = 0L
        private var cachedTextTokens = 0L
        private var cachedAudioTokens = 0L
        private var cachedImageTokens = 0L
        private var outputTextTokens = 0L
        private var outputAudioTokens = 0L
        private var usageComplete = true
        private fun recordUsage(response: JSONObject?) = synchronized(transcriptLock) {
            val responseId = response?.optString("id").orEmpty()
            if (responseId.isBlank()) { usageComplete = false; return@synchronized }
            if (!measuredResponses.add(responseId)) return@synchronized
            val usage = response?.optJSONObject("usage")
            if (usage == null) { usageComplete = false; return@synchronized }
            val input = usage.optLong("input_tokens", -1)
            val output = usage.optLong("output_tokens", -1)
            if (input < 0 || output < 0) { usageComplete = false; return@synchronized }
            inputTokens += input
            outputTokens += output
            val i = usage.optJSONObject("input_token_details")
            val o = usage.optJSONObject("output_token_details")
            val c = i?.optJSONObject("cached_tokens_details")
            val it = i?.optLong("text_tokens", -1) ?: -1
            val ia = i?.optLong("audio_tokens", -1) ?: -1
            val ii = i?.optLong("image_tokens", 0) ?: -1
            val ct = i?.optLong("cached_tokens", -1) ?: -1
            val cText = c?.optLong("text_tokens", if(ct == 0L) 0 else -1) ?: if(ct == 0L) 0 else -1
            val cAudio = c?.optLong("audio_tokens", if(ct == 0L) 0 else -1) ?: if(ct == 0L) 0 else -1
            val cImage = c?.optLong("image_tokens", 0) ?: if(ct == 0L) 0 else -1
            val ot = o?.optLong("text_tokens", -1) ?: -1
            val oa = o?.optLong("audio_tokens", -1) ?: -1
            if (listOf(it,ia,ii,ct,cText,cAudio,cImage,ot,oa).any { n -> n < 0L } ||
                it+ia+ii != input || ot+oa != output || cText+cAudio+cImage != ct ||
                cText>it || cAudio>ia || cImage>ii) {
                usageComplete = false
                return@synchronized
            }
            inputTextTokens += it; inputAudioTokens += ia; inputImageTokens += ii
            cachedTokens += ct; cachedTextTokens += cText; cachedAudioTokens += cAudio; cachedImageTokens += cImage
            outputTextTokens += ot; outputAudioTokens += oa
        }
        private var transcriptionIncomplete = false
        @Volatile private var everConnected = false
        private fun markTurn(event: JSONObject, role: String) = synchronized(transcriptLock) {
            if (!archive || ended.get() || turns.size >= 160) return@synchronized
            val itemId = event.optString("item_id")
            if (itemId.isBlank()) return@synchronized
            turns.putIfAbsent(itemId, obj("role" to role, "text" to "", "at" to System.currentTimeMillis()))
        }
        private fun completeTurn(event: JSONObject, role: String) = synchronized(transcriptLock) {
            if (!archive || ended.get()) return@synchronized
            markTurn(event, role)
            turns[event.optString("item_id")]?.put("text",event.optString("transcript").take(4000))
        }
        private val summaryStored = AtomicBoolean(false)
        private val smsAnnouncementIssued = AtomicBoolean(false)
        private val ended = AtomicBoolean(false)
        private val greeted = AtomicBoolean(false)
        @Volatile private var ws: WebSocket? = null
        @Volatile private var connected = false
        private val lock = Any()
        private val playback = ArrayDeque<Short>()
        private var oddByte: Byte? = null
        private var timeout: java.util.concurrent.ScheduledFuture<*>? = null
        private var maxCall: java.util.concurrent.ScheduledFuture<*>? = null
        private var finishAfterAudio = false
        private var responseDone = false
        private var drainedFrames = 0
        private var speaking = false
        private var silentSince = 0L
        @Volatile private var closing = false
        private var closingDeadline: java.util.concurrent.ScheduledFuture<*>? = null
        // Caller silence is measured after the generated audio has drained, not while AI is speaking.
        private fun beginFarewell(message: String) {
            closing = true
            silentSince = 0L
            responseDone = false
            finishAfterAudio = true
            drainedFrames = 0
            val sent = if (live) {
                liveFarewellAt = System.nanoTime()
                liveFarewellText = false
                send(obj("type" to "session.commentary.append", "delegation_id" to JSONObject.NULL,
                    "content" to ("Si bare denne avslutningen: " + message)))
            } else send(obj("type" to "response.create", "response" to obj(
                    "instructions" to ("Si bare følgende på norsk, uten verktøy eller ekstra ord: " + message),
                    "tool_choice" to "none")))
            if (!sent) {
                timer.execute { hangup(HangupCause.UNAVAILABLE) }
            }
            closingDeadline = timer.schedule({ hangup(HangupCause.NORMAL) }, 12, TimeUnit.SECONDS)
        }

        private fun send(event: JSONObject): Boolean {
            val socket = ws ?: return false
            if (ended.get() || socket.queueSize() > 256 * 1024) return false
            return socket.send(event.toString())
        }
        fun open() {
            transition(LegState.RINGING)
            if (!KolHybrid.usable() || callSettings.menu.isBlank() || !archive) { hangup(HangupCause.UNAVAILABLE); return }
            try {
                timeout = timer.schedule({ if (!connected) hangup(HangupCause.UNAVAILABLE) }, 12, TimeUnit.SECONDS)
                val request = Request.Builder()
                    .url(if (live) "wss://api.openai.com/v1/live/sessions" else "wss://api.openai.com/v1/realtime?model=" + callSettings.model)
                    .header("Authorization", "Bearer " + key).build()
                val socket = client.newWebSocket(request, object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        if (ended.get()) { webSocket.cancel(); return }
                        ws = webSocket
                        val formatJson = obj("type" to "audio/pcm", "rate" to 24000)
                        val endTool = obj("type" to "function", "name" to "end_call",
                            "description" to "End the call politely after goodbye, when the caller wants to finish.",
                            "parameters" to obj("type" to "object", "properties" to obj(), "additionalProperties" to false))
                        val summaryTool = obj("type" to "function", "name" to "save_test_order",
                            "description" to "Save one order request summary only after the caller explicitly confirms the complete order. Never include personal data in the summary. The restaurant staff must review before accepting.",
                            "parameters" to obj("type" to "object",
                                "properties" to obj("summary" to obj("type" to "string", "description" to "Short Norwegian list of all items, quantities, sizes, choices and notes; no personal data"),
                                    "confirmed" to obj("type" to "boolean")),
                                "required" to JSONArray().put("summary").put("confirmed"), "additionalProperties" to false))
                        val inputAudio = obj("format" to formatJson,
                            "turn_detection" to (if(orderingOpenAtStart) obj("type" to "server_vad", "create_response" to true,
                                "interrupt_response" to true, "silence_duration_ms" to callSettings.silenceMs) else JSONObject.NULL),
                            "noise_reduction" to (if(advanced.noiseReduction == "off") JSONObject.NULL else obj("type" to advanced.noiseReduction)))
                        if(archive) inputAudio.put("transcription",obj("model" to advanced.transcriptionModel,"language" to "no"))
                        val rules = if(orderingOpenAtStart) callSettings.instructions + "\n\n" + callSettings.menu +
                            "\n" + advanced.hoursText() +
                            "\nVIKTIG: Kun bestillingsønske for personalkontroll. Personalet bestemmer hentetid etter samtalen. Ikke oppgi eller anslå antall minutter, selv om kunden spør. Si kort at personalet fastsetter hentetiden. Ikke lov kjøkkenbehandling, utskrift eller SMS på eget initiativ. Etter lagring håndterer motoren eventuell SMS-beskjed én gang. Gjenta ikke informasjonen uoppfordret. Opplys om KI og transkripsjon. Ikke be om navn eller nummer. save_test_order bare etter tydelig bekreftelse. Si ha det før end_call."
                            else "Restauranten tar ikke imot bestillinger nå. " + advanced.hoursText() +
                                " Opplys at du er KI og at samtalen skrives ned. Ikke ta imot eller bekreft en ordre. Si bare den korte avslutningsmeldingen."
                        if (live) {
                            val greeting = if (orderingOpenAtStart) "Hei, KØL Grill & Pizza. Jeg er KI-assistent, og samtalen skrives ned. Hva ønsker du å bestille?"
                                else "Du snakker med en KI-assistent. Samtalen skrives ned. " + advanced.closedGoodbye
                            val voiceRules = "Snakk kun kort og rolig norsk bokmål. Lytt uten å avbryte. Start med hilsenen og vent. Ikke gjett meny, pris eller hentetid. " +
                                "Deleger menyvalg og hele bestillingen til backend. Spør Noe mer? Les opp bestillingen og spør Stemmer det? Vent på tydelig ja. " +
                                "Deleger lagring først etter bekreftelse. Ikke påstå lagring eller SMS før bekreftet. Ikke snakk om andre temaer. Følg backendens svar."
                            val backendRules = rules + "\nBruk transkripsjonen og hele konteksten. Kall save_test_order bare etter tydelig bekreftelse av hele oppsummeringen. " +
                                "Kall end_call når kunden ønsker å avslutte uten bestilling. Ikke kall begge verktøy i samme svar. Etter verktøyresultat, ikke gjenta lagring eller finn på SMS."
                            val liveSession = obj("model" to callSettings.model, "instructions" to voiceRules,
                                "input" to JSONArray().put(obj("type" to "message", "role" to "developer",
                                    "content" to JSONArray().put(obj("type" to "input_text", "text" to ("Si nøyaktig dette først, og vent: " + greeting))))),
                                "audio" to obj("format" to formatJson, "output" to obj("voice" to callSettings.voice)),
                                "delegation" to obj("type" to "responses", "responses" to obj(
                                    "model" to "gpt-5.6-terra", "instructions" to backendRules,
                                    "tools" to (if (orderingOpenAtStart) JSONArray().put(summaryTool.put("strict", true)).put(endTool.put("strict", true)) else JSONArray()),
                                    "tool_choice" to "auto")))
                            if (!send(obj("type" to "session.start", "session" to liveSession))) hangup(HangupCause.UNAVAILABLE)
                            return
                        }
                        val session = obj("type" to "realtime", "output_modalities" to JSONArray().put("audio"),
                            "instructions" to rules,
                            "audio" to obj("input" to inputAudio, "output" to obj("format" to formatJson,"voice" to callSettings.voice)),
                            "tools" to (if(orderingOpenAtStart) JSONArray().put(endTool).put(summaryTool) else JSONArray()))
                        if(advanced.maxOutputTokens > 0) session.put("max_output_tokens",advanced.maxOutputTokens)
                        if(callSettings.model in setOf("gpt-realtime-2","gpt-realtime-2.1","gpt-realtime-2.1-mini") && advanced.reasoning != "default")
                            session.put("reasoning",obj("effort" to advanced.reasoning))
                        if (!send(obj("type" to "session.update", "session" to session))) hangup(HangupCause.UNAVAILABLE)
                    }
                    override fun onMessage(webSocket: WebSocket, text: String) {
                        if (ended.get()) return
                        try {
                            val event = JSONObject(text)
                            when (event.optString("type")) {
                                "session.updated", "session.started" -> if (!connected) {
                                    connected = true
                                    if (live) {
                                        greeted.set(true)
                                        liveLastOutput = System.nanoTime()
                                        liveLastInput = liveLastOutput
                                    }
                                    everConnected = true
                                    KolAiConfig.connected()
                                    timeout?.cancel(false)
                                    if (transition(LegState.CONNECTED)) {
                                        publishMedia(port)
                                        maxCall = timer.schedule({ hangup(HangupCause.NORMAL) }, advanced.maxCallSeconds.toLong(), TimeUnit.SECONDS)
                                        AppLog.i("KOL AI: realtime session ready (test)")
                                    }
                                }
                                "response.output_audio.delta" -> appendAudio(Base64.decode(event.getString("delta"), Base64.DEFAULT))
                                "session.output_audio.delta" -> if (live) appendAudio(Base64.decode(event.getString("delta"), Base64.DEFAULT))
                                "session.input_transcript.delta" -> if (live) liveTranscript(event, "customer")
                                "session.output_transcript.delta" -> if (live) liveTranscript(event, "assistant")
                                "session.delegation.created" -> if (live) liveBusy = true
                                "response.event" -> if (live) liveBackendEvent(event)
                                "session.closed" -> if (live) hangup(HangupCause.NORMAL)
                                "input_audio_buffer.committed" -> markTurn(event, "customer")
                                "response.output_audio_transcript.delta" -> markTurn(event, "assistant")
                                "conversation.item.input_audio_transcription.completed" -> completeTurn(event, "customer")
                                "response.output_audio_transcript.done" -> completeTurn(event, "assistant")
                                "conversation.item.input_audio_transcription.failed" -> synchronized(transcriptLock) { transcriptionIncomplete = true }
                                "input_audio_buffer.speech_started" -> synchronized(lock) {
                                    if(!closing) {
                                        speaking = true; silentSince = 0L
                                        playback.clear(); oddByte = null; finishAfterAudio = false; responseDone = false
                                    }
                                }
                                "input_audio_buffer.speech_stopped" -> synchronized(lock) {
                                    speaking = false; silentSince = 0L
                                }
                                "response.function_call_arguments.done" -> if (event.optString("name") == "end_call") synchronized(lock) { finishAfterAudio = true }
                                "response.created" -> synchronized(lock) { responseDone = false; drainedFrames = 0; silentSince = 0L }
                                "response.done" -> {
                                    recordUsage(event.optJSONObject("response"))
                                    synchronized(lock) { responseDone = true; silentSince = 0L }
                                    if(!closing) handleSummary(event.optJSONObject("response"))
                                }
                                "error" -> {
                                    // Do not log request bodies, audio, caller data, or credentials.
                                    val errorCode=event.optJSONObject("error")?.optString("code").orEmpty()
                                    KolAiConfig.failure(code=errorCode)
                                    AppLog.i("KOL AI: API error")
                                    hangup(HangupCause.UNAVAILABLE)
                                }
                            }
                        } catch (_: Exception) {
                            AppLog.i("KOL AI: invalid API event")
                            hangup(HangupCause.UNAVAILABLE)
                        }
                    }
                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                        KolAiConfig.failure(http=response?.code ?: 0)
                        AppLog.i("KOL AI: connection failed, HTTP " + (response?.code ?: 0))
                        hangup(HangupCause.UNAVAILABLE)
                    }
                    override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { hangup(HangupCause.NORMAL) }
                })
                ws = socket
            } catch (_: Exception) { hangup(HangupCause.UNAVAILABLE) }
        }
        private fun handleSummary(response: JSONObject?) {
            if (response?.optString("status") != "completed") return
            val output = response.optJSONArray("output") ?: return
            var followUp = false
            var savedNow = false
            var endRequested = false
            for (i in 0 until output.length()) {
                val item = output.optJSONObject(i) ?: continue
                if (item.optString("type") != "function_call") continue
                if (live && item.optString("name") == "end_call") {
                    val endId = item.optString("call_id")
                    if (endId.isNotBlank()) {
                        endRequested = true
                        followUp = send(obj("type" to "response.item.create", "item" to obj(
                            "type" to "function_call_output", "call_id" to endId,
                            "output" to obj("ending" to true).toString()))) || followUp
                    }
                    continue
                }
                if (item.optString("name") != "save_test_order") continue
                val args = runCatching { JSONObject(item.getString("arguments")) }.getOrNull()
                val summary = args?.optString("summary", "")?.trim().orEmpty()
                val ok = orderingOpenAtStart && KolHybrid.usable() && KolHybrid.state.value.advanced.isOpen() && !closing &&
                    args?.optBoolean("confirmed") == true && summary.length in 1..1500 &&
                    (summaryStored.get() || synchronized(transcriptLock) {
                        orderSummary = summary
                        val queued = KolOrders.receive(id, callerNumber, summary)
                        if (queued) {
                            summaryStored.set(true)
                            savedNow = true
                            // Separate order ledger is authoritative; conversation archive is best-effort.
                            KolArchive.save(id, archiveRecord("order_request", false, true))
                        } else orderSummary = ""
                        queued
                    })
                val callId = item.optString("call_id")
                if (callId.isBlank()) continue
                followUp = send(obj("type" to (if (live) "response.item.create" else "conversation.item.create"), "item" to obj(
                    "type" to "function_call_output", "call_id" to callId,
                    "output" to obj("saved" to ok, "review_required" to true, "verified" to false,
                        "ordering_open" to (orderingOpenAtStart && KolHybrid.state.value.advanced.isOpen())).toString()))) || followUp
            }
            if (followUp) {
                if (live) {
                    liveBusy = true
                    if (!send(obj("type" to "response.create"))) { hangup(HangupCause.UNAVAILABLE); return }
                    if (savedNow || endRequested) {
                        val message = if (!savedNow) "Ha det bra."
                            else if (KolDispatch.ready() && KolDispatch.smsNumber(callerNumber) != null && smsAnnouncementIssued.compareAndSet(false, true))
                                "Takk. Personalet bekrefter hentetiden på SMS. Ha en fin dag!"
                            else "Takk. Personalet må bekrefte bestillingen. Ha en fin dag!"
                        synchronized(lock) { if (!closing) beginFarewell(message) }
                    }
                    return
                }
                if (savedNow && KolDispatch.ready() && KolDispatch.smsNumber(callerNumber) != null && smsAnnouncementIssued.compareAndSet(false, true)) {
                    synchronized(lock) { beginFarewell("Du får en SMS fra oss med beskjed om når bestillingen er klar til henting.") }
                } else {
                    synchronized(lock) { finishAfterAudio = false; responseDone = false; drainedFrames = 0 }
                    if (!send(obj("type" to "response.create"))) hangup(HangupCause.UNAVAILABLE)
                }
            }
        }
        private fun appendAudio(bytes: ByteArray): Unit = synchronized(lock) {
            var i = 0
            val old = oddByte
            if (old != null && bytes.isNotEmpty()) {
                playback.addLast(((old.toInt() and 255) or (bytes[0].toInt() shl 8)).toShort())
                oddByte = null; i = 1
            }
            while (i + 1 < bytes.size) {
                playback.addLast(((bytes[i].toInt() and 255) or (bytes[i + 1].toInt() shl 8)).toShort())
                i += 2
            }
            if (i < bytes.size) oddByte = bytes[i]
            // At most 30 seconds buffered; abort rather than accumulate unlimited audio.
            if (playback.size > 720000) timer.execute { hangup(HangupCause.UNAVAILABLE) }
        }
        private val port = object : MediaPort {
            override val format = pcm
            override val isClockSource = false
            override fun setClockListener(listener: FrameClockListener?) {}
            override fun readFrame(): ShortArray {
                if (connected && !ended.get() && greeted.compareAndSet(false, true)) {
                    if(!orderingOpenAtStart) synchronized(lock) {
                        beginFarewell("Du snakker med en KI-assistent. Samtalen skrives ned. " + advanced.closedGoodbye)
                    } else if (!send(obj("type" to "response.create", "response" to obj("instructions" to
                        ("Si kort at du er KI og at samtalen skrives ned. Hils så: " + callSettings.greeting + " Vent deretter på kunden.")))))
                        timer.execute { hangup(HangupCause.UNAVAILABLE) }
                }
                val samples = ShortArray(480)
                synchronized(lock) {
                    for (i in samples.indices) {
                        if (playback.isEmpty()) break
                        samples[i] = playback.removeFirst()
                    }
                    if (live) {
                        val now = System.nanoTime()
                        if (samples.any { kotlin.math.abs(it.toInt()) > 350 }) {
                            liveLastOutput = now
                            livePlayed = true
                        }
                        if (!ended.get() && connected) {
                            if (closing && liveFarewellText && now - liveFarewellAt > 2_000_000_000L &&
                                now - liveLastOutput > 1_200_000_000L) {
                                timer.execute { hangup(HangupCause.NORMAL) }
                            } else if (!closing && !orderingOpenAtStart && livePlayed && now - liveLastOutput > 1_200_000_000L) {
                                timer.execute { hangup(HangupCause.NORMAL) }
                            } else if (!closing && orderingOpenAtStart && livePlayed && !liveBusy &&
                                advanced.idleSeconds > 0 && now - maxOf(liveLastOutput,liveLastInput) >=
                                    TimeUnit.SECONDS.toNanos(advanced.idleSeconds.toLong())) {
                                beginFarewell(advanced.idleGoodbye)
                            }
                        }
                    } else if (finishAfterAudio && responseDone && playback.isEmpty()) {
                        drainedFrames++
                        if (drainedFrames == 25) timer.execute { hangup(HangupCause.NORMAL) }
                    } else {
                        drainedFrames = 0
                        if(connected && !ended.get() && greeted.get() && !closing && !finishAfterAudio &&
                            responseDone && playback.isEmpty() && !speaking && advanced.idleSeconds > 0) {
                            val now = System.nanoTime()
                            if(silentSince == 0L) silentSince = now
                            if(now - silentSince >= TimeUnit.SECONDS.toNanos(advanced.idleSeconds.toLong()) + 500000000L)
                                beginFarewell(advanced.idleGoodbye)
                        } else silentSince = 0L
                    }
                }
                return resample(samples, pcm.frameSamples)
            }
            override fun writeFrame(frame: ShortArray) {
                if (!connected || ended.get() || (!live && (closing || !orderingOpenAtStart))) return
                val samples = if (live && (closing || !orderingOpenAtStart)) ShortArray(480) else resample(frame, 480)
                if (live && !closing && samples.sumOf { kotlin.math.abs(it.toInt()).toLong() } / samples.size > 250L)
                    liveLastInput = System.nanoTime()
                val buf = ByteBuffer.allocate(960).order(ByteOrder.LITTLE_ENDIAN)
                samples.forEach { buf.putShort(it) }
                if (!send(obj("type" to (if (live) "session.input_audio.append" else "input_audio_buffer.append"),
                        "audio" to Base64.encodeToString(buf.array(), Base64.NO_WRAP))))
                    timer.execute { hangup(HangupCause.UNAVAILABLE) }
            }
        }
        override fun ring() {}
        override fun answer() {}
        override fun sendDtmf(digit: Char, durationMs: Int) {}
        private fun archiveRecord(cause: String, final: Boolean, confirmed: Boolean): JSONObject = synchronized(transcriptLock) {
            val rows = JSONArray()
            turns.values.filter { it.optString("text").isNotBlank() }.forEach { rows.put(it) }
            obj("id" to id, "caller" to callerNumber.take(80), "startedAt" to startedAt,
                "endedAt" to System.currentTimeMillis(), "connected" to everConnected,
                "completed" to final, "model" to callSettings.model, "settingsVersion" to callSettings.version,
                "cause" to cause, "orderSummary" to orderSummary, "confirmed" to confirmed,
                "transcript" to rows, "transcriptIncomplete" to (!final || transcriptionIncomplete || turns.values.any { it.optString("text").isBlank() }),
                "inputTokens" to (if (live) JSONObject.NULL else inputTokens), "outputTokens" to (if (live) JSONObject.NULL else outputTokens),
                "usageDetails" to obj("complete" to (!live && final && usageComplete && measuredResponses.isNotEmpty()),
                    "responses" to measuredResponses.size, "inputText" to inputTextTokens, "inputAudio" to inputAudioTokens,
                    "inputImage" to inputImageTokens, "cached" to cachedTokens, "cachedText" to cachedTextTokens,
                    "cachedAudio" to cachedAudioTokens, "cachedImage" to cachedImageTokens,
                    "outputText" to outputTextTokens, "outputAudio" to outputAudioTokens),
                "orderingOpenAtStart" to orderingOpenAtStart, "mode" to "review_required")
        }
        override fun hangup(cause: HangupCause) {
            if (!ended.compareAndSet(false, true)) return
            connected = false
            timeout?.cancel(false); maxCall?.cancel(false); closingDeadline?.cancel(false)
            if (live) {
                ws?.send(obj("type" to "session.close").toString())
                ws?.close(1000, "call ended")
            } else ws?.cancel()
            ws = null
            synchronized(lock) { playback.clear(); oddByte = null }
            transition(LegState.ENDED, cause)
            if (archive && !KolArchive.save(id, archiveRecord(cause.toString(), true, summaryStored.get()))) {
                AppLog.i("KOL AI: encrypted archive could not be queued")
            }
            AppLog.i("KOL AI: call ended")
        }
    }
}
internal fun resample(input: ShortArray, count: Int): ShortArray {
    if (input.isEmpty()) return ShortArray(count)
    return ShortArray(count) { i ->
        val pos = i.toDouble() * input.size / count
        val a = pos.toInt().coerceAtMost(input.lastIndex)
        val b = (a + 1).coerceAtMost(input.lastIndex)
        (input[a] + (input[b] - input[a]) * (pos - a)).toInt().toShort()
    }
}
