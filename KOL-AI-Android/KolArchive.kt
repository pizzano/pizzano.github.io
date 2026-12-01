package io.github.sparkcyf.voicesipagent.app

import android.content.Context
import android.util.Base64
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.json.JSONArray
import java.security.SecureRandom
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

internal object KolArchive {
    private const val db = "https://kol-grill-pizza-default-rtdb.firebaseio.com"
    private val random = SecureRandom()
    private val io = Executors.newSingleThreadScheduledExecutor()
    private val http = OkHttpClient.Builder().callTimeout(10, TimeUnit.SECONDS)
        .followRedirects(false).followSslRedirects(false).build()
    private lateinit var app: Context
    private var initialized = false
    private var id = ""
    private var key = ""
    val enabled = MutableStateFlow(false)
    val pending = MutableStateFlow(0)
    val status = MutableStateFlow("Arşiv kapalı")
    private fun hex(a: ByteArray) = a.joinToString("") { "%02x".format(it.toInt() and 255) }
    private fun bytes(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private fun prefs() = app.getSharedPreferences("kol_archive_v1", Context.MODE_PRIVATE)
    @Synchronized fun init(context: Context) {
        if (initialized) return
        app = context.applicationContext
        val p = prefs()
        id = p.getString("id",null) ?: hex(ByteArray(16).also(random::nextBytes))
        key = p.getString("key",null) ?: hex(ByteArray(32).also(random::nextBytes))
        check(p.edit().putString("id",id).putString("key",key).commit())
        enabled.value = p.getBoolean("enabled",false)
        status.value = if(enabled.value) "Şifreli arşiv açık" else "Arşiv kapalı"
        pending.value = queue().length()
        initialized = true
        io.scheduleWithFixedDelay({ runCatching { flush() } }, 1, 20, TimeUnit.SECONDS)
    }
    fun pairingCode(): String = "$id:$key"
    fun setEnabled(on: Boolean) {
        if (!initialized) return
        prefs().edit().putBoolean("enabled",on).apply()
        enabled.value = on
        status.value = if(on) "Şifreli arşiv açık" else "Arşiv kapalı"
    }
    private fun queue() = runCatching { JSONArray(prefs().getString("queue","[]")) }.getOrDefault(JSONArray())
    @Synchronized fun save(callId: String, record: JSONObject): Boolean {
        if (!initialized || !enabled.value || !callId.matches(Regex("[a-fA-F0-9-]{36}"))) return false
        return runCatching {
            val iv = ByteArray(12).also(random::nextBytes)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(bytes(key),"AES"),GCMParameterSpec(128,iv))
            cipher.updateAAD(("kol-call-v1|"+id+"|"+callId).toByteArray(Charsets.UTF_8))
            val data = cipher.doFinal(record.toString().toByteArray(Charsets.UTF_8))
            val encrypted = JSONObject().put("v",1).put("iv",Base64.encodeToString(iv,Base64.NO_WRAP))
                .put("data",Base64.encodeToString(data,Base64.NO_WRAP))
            val q = queue()
            if(q.length() >= 200) { status.value="Aktarım kuyruğu dolu"; return false }
            q.put(JSONObject().put("id",callId).put("record",encrypted))
            check(prefs().edit().putString("queue",q.toString()).commit())
            pending.value=q.length()
            io.execute { runCatching { flush() } }
            true
        }.getOrDefault(false)
    }
    @Synchronized private fun first(): JSONObject? = queue().optJSONObject(0)
    @Synchronized private fun removeFirst(callId: String) {
        val q = queue()
        if(q.optJSONObject(0)?.optString("id") != callId) return
        q.remove(0)
        if(prefs().edit().putString("queue",q.toString()).commit()) pending.value=q.length()
    }
    private fun flush() {
        if (!enabled.value) return
        repeat(10) {
            val row = first() ?: return
            val callId = row.getString("id")
            val body = row.getJSONObject("record").toString()
            try {
                val req=Request.Builder().url(db+"/archives/"+id+"/calls/"+callId+".json")
                    .put(body.toRequestBody("application/json".toMediaType())).build()
                http.newCall(req).execute().use { r ->
                    require(r.isSuccessful)
                    val got=JSONObject(requireNotNull(r.body).string())
                    require(got.optString("data")==row.getJSONObject("record").getString("data"))
                }
                removeFirst(callId)
                status.value="Şifreli kayıt Firebase'e aktarıldı"
            } catch (_: Exception) { status.value="Aktarım bekliyor; tekrar denenecek"; return }
        }
    }
}
