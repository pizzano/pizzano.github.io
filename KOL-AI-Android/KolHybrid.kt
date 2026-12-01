package io.github.sparkcyf.voicesipagent.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.json.JSONArray
import java.io.ByteArrayInputStream
import java.util.concurrent.TimeUnit

internal data class HybridSettings(
    val version: String = "",
    val model: String = "",
    val voice: String = "",
    val greeting: String = "",
    val instructions: String = "",
    val pickupMinutes: Int = 15,
    val silenceMs: Int = 700,
    val menu: String = "",
    val html: String = ""
)
internal object KolHybrid {
    private const val base = "https://raw.githubusercontent.com/pizzano/pizzano.github.io/kol-ai-hybrid/KOL-AI/"
    private const val menuUrl = "https://kol-grill-pizza-1-default-rtdb.firebaseio.com/menu.json"
    private const val testDb = "https://kol-grill-pizza-default-rtdb.firebaseio.com"
    private const val testSettingsUrl = "$testDb/settings.json"
    private val client = OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS).callTimeout(18, TimeUnit.SECONDS)
        .followRedirects(false).followSslRedirects(false).build()
    val state = MutableStateFlow(HybridSettings())
    val history = MutableStateFlow("[]")
    val ready = MutableStateFlow(false)
    val syncing = MutableStateFlow(false)
    val syncMessage = MutableStateFlow("Firebase må synkroniseres")
    private lateinit var app: Context
    private var initialized = false
    @Synchronized fun init(context: Context) {
        if (initialized) return
        app = context.applicationContext
        val prefs = app.getSharedPreferences("kol_hybrid", Context.MODE_PRIVATE)
        val bundled = runCatching {
            val a = app.assets
            HybridSettings(html = assemble(a.open("kol/index.html").bufferedReader().use { it.readText() },
                a.open("kol/style.css").bufferedReader().use { it.readText() },
                a.open("kol/app.js").bufferedReader().use { it.readText() }))
        }.getOrDefault(HybridSettings())
        state.value = runCatching {
            val cached = JSONObject(prefs.getString("firebase_snapshot", "") ?: "")
            parse(cached.getJSONObject("config"), cached.getString("menu"), cached.getString("html"))
        }.getOrDefault(bundled)
        history.value = runCatching { JSONArray(prefs.getString("test_history", "[]")).toString() }.getOrDefault("[]")
        initialized = true
    }
    private fun get(url: String, max: Int): String {
        val request = Request.Builder().url(url).header("Cache-Control", "no-cache").build()
        return client.newCall(request).execute().use { r ->
            require(r.isSuccessful) { "HTTP " + r.code }
            val body = requireNotNull(r.body)
            require(body.contentLength() <= max)
            val source = body.source()
            source.request(max.toLong() + 1)
            require(source.buffer.size <= max) { "For stor fil" }
            source.readUtf8()
        }
    }
    private fun assemble(html: String, css: String, js: String): String {
        require(html.contains("/*__KOL_CSS__*/") && html.contains("/*__KOL_JS__*/"))
        require(css.length < 100000 && js.length < 150000 && html.length < 100000)
        require(!css.contains("</style", true) && !js.contains("</script", true))
        return html.replace("/*__KOL_CSS__*/", css).replace("/*__KOL_JS__*/", js)
    }
    private fun parse(j: JSONObject, menu: String, html: String): HybridSettings {
        require(j.getInt("schema") == 1)
        val model = j.getString("model")
        val voice = j.getString("voice")
        val greeting = j.getString("greeting")
        val instructions = j.getString("instructions")
        val pickup = j.getInt("pickupMinutes")
        val silence = j.getInt("silenceMs")
        val version = j.getString("version")
        require(model in setOf("gpt-realtime-2.1-mini", "gpt-realtime-2.1", "gpt-realtime-2", "gpt-realtime-mini"))
        require(voice in setOf("marin", "cedar", "alloy", "coral", "ash", "ballad", "echo", "sage", "shimmer", "verse"))
        require(greeting.length in 1..300 && instructions.length in 1..18000)
        require(pickup in 5..120 && silence in 400..1800 && version.length in 1..50)
        require(menu.length <= 50000 && html.length <= 350000)
        return HybridSettings(version, model, voice, greeting, instructions, pickup, silence, menu, html)
    }
    private fun objects(a: JSONArray?): List<JSONObject> = if (a == null) emptyList() else
        (0 until a.length()).mapNotNull { a.optJSONObject(it) }
    private fun strings(a: JSONArray?): List<String> = if (a == null) emptyList() else
        (0 until a.length()).mapNotNull { a.optString(it).takeIf { s -> s.isNotBlank() && s != "null" } }
    private fun menuText(m: JSONObject): String {
        val labels = m.getJSONArray("sizeLabels")
        val groups = objects(m.getJSONArray("optionGroups"))
        val allergenSets = m.optJSONArray("allergenSets")
        val allergens = objects(m.optJSONArray("allergenCatalog")).associate { it.getString("id") to it.getString("label") }
        val visible = objects(m.getJSONArray("sections")).filterNot { it.optBoolean("hidden") }
        val used = linkedSetOf<String>()
        val b = StringBuilder("MENY (NOK per stk; kun disse varene). Gruppe-ID viser hvilke valg som gjelder varen/størrelsen.\n")
        var count = 0
        for (section in visible) {
            b.append("\n").append(section.optString("title")).append("\n")
            for (item in objects(section.optJSONArray("items")).filterNot { it.optBoolean("hidden") }) {
                val sizes = objects(item.getJSONArray("sizes"))
                if (sizes.isEmpty()) continue
                count++
                val common = strings(item.optJSONArray("optionGroupIds"))
                used.addAll(common)
                b.append(item.getString("name")).append(": ")
                b.append(sizes.joinToString(" / ") { size ->
                    val label = labels.getString(size.getInt("labelId"))
                    val opts = strings(size.optJSONArray("optionGroupIds"))
                    used.addAll(opts)
                    label + " " + size.getInt("price") + if (opts.isEmpty()) "" else " [" + opts.joinToString(",") + "]"
                })
                val description = item.optString("description")
                if (description.isNotBlank()) b.append("; ").append(description)
                if (common.isNotEmpty()) b.append("; valg ").append(common.joinToString(","))
                val index = item.optInt("allergenSet", -1)
                if (index >= 0) {
                    val values = strings(allergenSets?.optJSONArray(index)).map { allergens[it] ?: it }
                    if (values.isNotEmpty()) b.append("; oppgitte allergener: ").append(values.joinToString(", "))
                }
                b.append("\n")
            }
        }
        require(count > 0) { "Tom meny" }
        b.append("\nVALG OG TILLEGG (bare der gruppen gjelder):\n")
        for (g in groups.filter { it.getString("id") in used }) {
            b.append(g.getString("id")).append(" ").append(g.getString("title"))
            if (g.optBoolean("required")) b.append(" [obligatorisk]")
            b.append(": ").append(objects(g.optJSONArray("options")).joinToString(", ") { opt ->
                opt.getString("label") + " +" + opt.optInt("price", 0) + " kr"
            }).append("\n")
        }
        require(b.length <= 50000)
        return b.toString()
    }
    suspend fun refresh(): String = withContext(Dispatchers.IO) {
        if (!syncing.compareAndSet(false, true)) return@withContext "Synkronisering pågår"
        ready.value = false
        try {
            // Settings and menu must be valid; the optional GitHub view must never block them.
            val rawConfig = get(testSettingsUrl, 80000).trim()
            require(rawConfig != "null") { "Firebase mangler innstillinger" }
            val config = JSONObject(rawConfig)
            val menu = menuText(JSONObject(get(menuUrl, 2000000)))
            val next = parse(config, menu, state.value.html)
            val cached = JSONObject().put("config",config).put("menu",menu).put("html",html)
            check(app.getSharedPreferences("kol_hybrid", Context.MODE_PRIVATE).edit().putString("firebase_snapshot", cached.toString()).commit())
            state.value = next
            ready.value = true
            syncMessage.value = "Oppdatert: " + next.version + " · Firebase · meny lastet"
            syncMessage.value
        } catch (_: Exception) {
            syncMessage.value = "Synkronisering mislyktes. Oppdater før nye testanrop."
            syncMessage.value
        } finally { syncing.value = false }
    }
    suspend fun refreshWeb(): String = withContext(Dispatchers.IO) {
        try {
            val html = assemble(get(base + "index.html", 100000), get(base + "style.css", 100000), get(base + "app.js", 150000))
            state.value = state.value.copy(html = html)
            "GitHub-visning oppdatert"
        } catch (_: Exception) { "Beholder lokal visning. Firebase-innstillinger er uendret." }
    }
    @Synchronized fun saveSummary(id: String, summary: String): Boolean {
        if (!initialized || summary.isBlank() || summary.length > 1500) return false
        val old = JSONArray(history.value)
        for (i in 0 until old.length()) if (old.optJSONObject(i)?.optString("id") == id) return true
        val next = JSONArray().put(JSONObject().put("id",id).put("at",System.currentTimeMillis()).put("summary",summary))
        for (i in 0 until minOf(old.length(),49)) next.put(old.getJSONObject(i))
        if (!app.getSharedPreferences("kol_hybrid", Context.MODE_PRIVATE).edit().putString("test_history",next.toString()).commit()) return false
        history.value = next.toString()
        return true
    }
    // Only a locally reviewed, explicitly approved synthetic test summary may leave the phone.
    // No transcript, caller number, API key or actual production order is uploaded.
    suspend fun uploadReviewedTestOrder(id: String, at: Long, summary: String): String = withContext(Dispatchers.IO) {
        try {
            require(id.matches(Regex("[a-fA-F0-9-]{36}")) && at > 0 && summary.length in 1..1500)
            require(!summary.contains("@") && !Regex("(?:\\d[ .()-]*){8}").containsMatchIn(summary)) {
                "Mulig personlig informasjon"
            }
            val body = JSONObject().put("at", at).put("summary", summary).put("testOnly", true)
                .put("verified", false).toString()
            val request = Request.Builder().url("$testDb/testOrders/$at-$id.json")
                .put(body.toRequestBody("application/json".toMediaType())).build()
            client.newCall(request).execute().use { response ->
                require(response.isSuccessful) { "HTTP " + response.code }
                val returned = JSONObject(requireNotNull(response.body).string())
                require(returned.optBoolean("testOnly") && returned.optString("summary") == summary && returned.optLong("at") == at)
            }
            "Testbestilling lagret i Firebase"
        } catch (_: Exception) {
            "Kunne ikke bekrefte lagring. Beholder lokal testhistorikk."
        }
    }
    @Synchronized fun clearHistory() {
        if (app.getSharedPreferences("kol_hybrid", Context.MODE_PRIVATE).edit().remove("test_history").commit()) history.value = "[]"
    }
}
@Composable
internal fun KolHybridPanel(takeover: Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by KolHybrid.state.collectAsState()
    val history by KolHybrid.history.collectAsState()
    val ready by KolHybrid.ready.collectAsState()
    val syncing by KolHybrid.syncing.collectAsState()
    val syncMessage by KolHybrid.syncMessage.collectAsState()
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("GitHub / Firebase") }
    var clearConfirm by remember { mutableStateOf(false) }
    var exportOpen by remember { mutableStateOf(false) }
    var selectedExport by remember { mutableStateOf<JSONObject?>(null) }
    var exportBusy by remember { mutableStateOf(false) }
    fun refresh() {
        if (takeover || busy) return
        busy = true
        scope.launch {
            try { status = KolHybrid.refresh() } finally { busy = false }
        }
    }
    LaunchedEffect(Unit) { if (!takeover) refresh() }
    Text(if (ready) "Firebase: " + settings.version + " · " + settings.model + " · " + settings.voice else syncMessage)
    Text(status)
    OutlinedButton(onClick = { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://pizzano.github.io/KOL-AI/index.html"))) } }) { Text("Åpne kontrollpanel") }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { refresh() }, enabled = !takeover && !busy && !syncing) { Text(if (busy || syncing) "Henter…" else "Synkroniser Firebase") }
        OutlinedButton(onClick = { clearConfirm = true }, enabled = !takeover && !busy) { Text("Slett testhistorikk") }
    }
    if (clearConfirm) AlertDialog(onDismissRequest = { clearConfirm = false },
        title = { Text("Slette testhistorikk?") },
        confirmButton = { TextButton(onClick = { KolHybrid.clearHistory(); clearConfirm = false }) { Text("Slett") } },
        dismissButton = { TextButton(onClick = { clearConfirm = false }) { Text("Avbryt") } })
    val localOrders = remember(history) { JSONArray(history).let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } } }
    OutlinedButton(onClick = { exportOpen = !exportOpen }, enabled = !takeover && !exportBusy && localOrders.isNotEmpty()) {
        Text("Eksporter testbestillinger til Firebase")
    }
    if (exportOpen) {
        Text("Åpen testdatabase: bare egne testbestillinger uten personopplysninger.")
        for (order in localOrders) {
            Text(order.optString("summary").take(1500))
            OutlinedButton(onClick = { selectedExport = order }, enabled = !takeover && !exportBusy) { Text("Kontroller og lagre i Firebase") }
        }
    }
    selectedExport?.let { order ->
        AlertDialog(onDismissRequest = { selectedExport = null },
            title = { Text("Kun testdata uten personopplysninger") },
            text = { Text("Bekreft at dette er din egen testbestilling uten navn, nummer eller andre personopplysninger.\n\n" + order.optString("summary")) },
            confirmButton = { TextButton(onClick = {
                selectedExport = null
                if (!takeover && !exportBusy) {
                    exportBusy = true
                    scope.launch {
                        try { status = KolHybrid.uploadReviewedTestOrder(order.optString("id"), order.optLong("at"), order.optString("summary")) }
                        finally { exportBusy = false }
                    }
                }
            }) { Text("Lagre testdata") } },
            dismissButton = { TextButton(onClick = { selectedExport = null }) { Text("Avbryt") } })
    }
    var showLocal by remember { mutableStateOf(false) }
    OutlinedButton(onClick = { showLocal = !showLocal }) { Text(if (showLocal) "Skjul lokal historikk" else "Vis lokal testhistorikk") }
    if (showLocal) {
    OutlinedButton(onClick = { busy = true; scope.launch { try { status = KolHybrid.refreshWeb() } finally { busy = false } } }, enabled = !takeover && !busy && !syncing) { Text("Oppdater GitHub-visning") }
    val payload = JSONObject().put("version",settings.version).put("menuReady",settings.menu.isNotBlank())
        .put("model",settings.model).put("voice",settings.voice).put("pickupMinutes",settings.pickupMinutes)
        .put("greeting",settings.greeting).put("orders",JSONArray(history)).toString()
    val latestPayload = rememberUpdatedState(payload)
    val dashboardHtml = settings.html
    if (dashboardHtml.isNotBlank()) {
        key(dashboardHtml) {
            AndroidView(modifier = Modifier.fillMaxWidth().height(440.dp), factory = {
                WebView(context).apply {
                    this.settings.javaScriptEnabled = true
                    this.settings.allowFileAccess = false
                    this.settings.allowContentAccess = false
                    this.settings.blockNetworkLoads = true
                    this.settings.domStorageEnabled = false
                    this.settings.javaScriptCanOpenWindowsAutomatically = false
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
                        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse =
                            WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                        override fun onPageFinished(view: WebView, url: String?) {
                            view.evaluateJavascript("window.renderKol && window.renderKol(" + latestPayload.value + ")", null)
                        }
                    }
                    loadDataWithBaseURL("https://kol-ai.invalid/", dashboardHtml, "text/html", "UTF-8", null)
                }
            }, update = { w ->
                w.evaluateJavascript("window.renderKol && window.renderKol(" + payload + ")", null)
            }, onReset = null, onRelease = { w -> w.destroy() })
        }
    } else Text("Webvisning ikke tilgjengelig. Android-kontrollene fungerer fortsatt.")
    }
    if (!ready) Text("Synkroniser Firebase før en test.")
}
