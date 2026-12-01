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

/** Private, supervised proof of concept. Key intentionally never persisted or logged. */
internal object KolAiConfig {
    @Volatile var key: String = ""
}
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
        private val archive = KolArchive.enabled.value
        private val startedAt = System.currentTimeMillis()
        private val transcriptLock = Any()
        private val turns = linkedMapOf<String, JSONObject>()
        private var orderSummary = ""
        private var inputTokens = 0L
        private var outputTokens = 0L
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

        private fun send(event: JSONObject): Boolean {
            val socket = ws ?: return false
            if (ended.get() || socket.queueSize() > 256 * 1024) return false
            return socket.send(event.toString())
        }
        fun open() {
            transition(LegState.RINGING)
            if (!KolHybrid.ready.value || callSettings.menu.isBlank() || !archive) { hangup(HangupCause.UNAVAILABLE); return }
            try {
                timeout = timer.schedule({ if (!connected) hangup(HangupCause.UNAVAILABLE) }, 12, TimeUnit.SECONDS)
                val request = Request.Builder()
                    .url("wss://api.openai.com/v1/realtime?model=" + callSettings.model)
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
                        val session = obj("type" to "realtime",
                            "output_modalities" to JSONArray().put("audio"),
                            "instructions" to (callSettings.instructions + "\n\n" + callSettings.menu + "\nVeiledende hentetid (ikke bekreftet): " + callSettings.pickupMinutes + " minutter. VIKTIG: Du tar imot et bestillingsønske for personalkontroll, ikke en endelig bekreftet ordre. Ikke lov at kjøkkenet har fått ordren, hentetid, utskrift eller SMS. Opplys at du er KI og at samtalen skrives ned. Ikke be om navn eller telefonnummer. Bruk save_test_order bare etter uttrykkelig bekreftelse. Si at personalet må bekrefte bestillingen. Si ha det før end_call."),
                            "audio" to obj("input" to obj("format" to formatJson, "turn_detection" to obj("type" to "server_vad", "create_response" to true, "interrupt_response" to true, "silence_duration_ms" to callSettings.silenceMs)).apply { if (archive) put("transcription", obj("model" to "gpt-4o-mini-transcribe", "language" to "no")) }, "output" to obj("format" to formatJson, "voice" to callSettings.voice)),
                            "tools" to JSONArray().put(endTool).put(summaryTool))
                        if (!send(obj("type" to "session.update", "session" to session))) hangup(HangupCause.UNAVAILABLE)
                    }
                    override fun onMessage(webSocket: WebSocket, text: String) {
                        if (ended.get()) return
                        try {
                            val event = JSONObject(text)
                            when (event.optString("type")) {
                                "session.updated" -> if (!connected) {
                                    connected = true
                                    everConnected = true
                                    timeout?.cancel(false)
                                    if (transition(LegState.CONNECTED)) {
                                        publishMedia(port)
                                        maxCall = timer.schedule({ hangup(HangupCause.NORMAL) }, 180, TimeUnit.SECONDS)
                                        AppLog.i("KOL AI: realtime session ready (test)")
                                    }
                                }
                                "response.output_audio.delta" -> appendAudio(Base64.decode(event.getString("delta"), Base64.DEFAULT))
                                "input_audio_buffer.committed" -> markTurn(event, "customer")
                                "response.output_audio_transcript.delta" -> markTurn(event, "assistant")
                                "conversation.item.input_audio_transcription.completed" -> completeTurn(event, "customer")
                                "response.output_audio_transcript.done" -> completeTurn(event, "assistant")
                                "conversation.item.input_audio_transcription.failed" -> synchronized(transcriptLock) { transcriptionIncomplete = true }
                                "input_audio_buffer.speech_started" -> synchronized(lock) {
                                    playback.clear(); oddByte = null; finishAfterAudio = false; responseDone = false
                                }
                                "response.function_call_arguments.done" -> if (event.optString("name") == "end_call") synchronized(lock) { finishAfterAudio = true }
                                "response.created" -> synchronized(lock) { responseDone = false; drainedFrames = 0 }
                                "response.done" -> {
                                    synchronized(lock) { responseDone = true }
                                    val usage = event.optJSONObject("response")?.optJSONObject("usage")
                                    if (usage != null) synchronized(transcriptLock) { inputTokens += usage.optLong("input_tokens"); outputTokens += usage.optLong("output_tokens") }
                                    handleSummary(event.optJSONObject("response"))
                                }
                                "error" -> {
                                    // Do not log request bodies, audio, caller data, or credentials.
                                    AppLog.i("KOL AI: API error " + (event.optJSONObject("error")?.optString("code") ?: "unknown"))
                                    hangup(HangupCause.UNAVAILABLE)
                                }
                            }
                        } catch (_: Exception) {
                            AppLog.i("KOL AI: invalid API event")
                            hangup(HangupCause.UNAVAILABLE)
                        }
                    }
                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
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
            for (i in 0 until output.length()) {
                val item = output.optJSONObject(i) ?: continue
                if (item.optString("type") != "function_call" || item.optString("name") != "save_test_order") continue
                val args = runCatching { JSONObject(item.getString("arguments")) }.getOrNull()
                val summary = args?.optString("summary", "")?.trim().orEmpty()
                val ok = args?.optBoolean("confirmed") == true && summary.length in 1..1500 &&
                    (summaryStored.get() || synchronized(transcriptLock) {
                        orderSummary = summary
                        val queued = KolArchive.save(id, archiveRecord("order_request", false, true))
                        if (queued) summaryStored.set(true) else orderSummary = ""
                        queued
                    })
                val callId = item.optString("call_id")
                if (callId.isBlank()) continue
                followUp = send(obj("type" to "conversation.item.create", "item" to obj(
                    "type" to "function_call_output", "call_id" to callId,
                    "output" to obj("saved" to ok, "review_required" to true, "verified" to false).toString()))) || followUp
            }
            if (followUp) {
                synchronized(lock) { finishAfterAudio = false; responseDone = false; drainedFrames = 0 }
                if (!send(obj("type" to "response.create"))) hangup(HangupCause.UNAVAILABLE)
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
                    if (!send(obj("type" to "response.create", "response" to obj("instructions" to ((if (archive) "Si først: Du snakker med en KI-assistent. Samtalen skrives ned. Personalet må bekrefte bestillingen. " else "Si at personalet må bekrefte bestillingen. ") + "Hils så: " + callSettings.greeting)))))
                        timer.execute { hangup(HangupCause.UNAVAILABLE) }
                }
                val samples = ShortArray(480)
                synchronized(lock) {
                    for (i in samples.indices) {
                        if (playback.isEmpty()) break
                        samples[i] = playback.removeFirst()
                    }
                    if (finishAfterAudio && responseDone && playback.isEmpty()) {
                        drainedFrames++
                        if (drainedFrames == 25) timer.execute { hangup(HangupCause.NORMAL) }
                    } else drainedFrames = 0
                }
                return resample(samples, pcm.frameSamples)
            }
            override fun writeFrame(frame: ShortArray) {
                if (!connected || ended.get()) return
                val samples = resample(frame, 480)
                val buf = ByteBuffer.allocate(960).order(ByteOrder.LITTLE_ENDIAN)
                samples.forEach { buf.putShort(it) }
                if (!send(obj("type" to "input_audio_buffer.append",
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
                "inputTokens" to inputTokens, "outputTokens" to outputTokens, "mode" to "review_required")
        }
        override fun hangup(cause: HangupCause) {
            if (!ended.compareAndSet(false, true)) return
            connected = false
            timeout?.cancel(false); maxCall?.cancel(false)
            ws?.cancel(); ws = null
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
