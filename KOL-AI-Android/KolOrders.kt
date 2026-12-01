package io.github.sparkcyf.voicesipagent.app

import android.content.Context
import android.util.Base64
import org.json.JSONObject
import org.json.JSONArray
import java.security.SecureRandom
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Single-device authoritative order ledger. Cloud is an encrypted read-only mirror.
 * Until the production dispatch and security gates are implemented, acceptance is disabled.
 * No sample/transcript-only record can enter this ledger through the web interface.
 */
internal object KolOrders {
    private const val DB = "https://kol-grill-pizza-default-rtdb.firebaseio.com"
    private val uuid = Regex("[a-fA-F0-9]{8}-[a-fA-F0-9]{4}-[a-fA-F0-9]{4}-[a-fA-F0-9]{4}-[a-fA-F0-9]{12}")
    private val io = Executors.newSingleThreadScheduledExecutor()
    private val dispatch = Executors.newSingleThreadExecutor()
    private val http = OkHttpClient.Builder().callTimeout(12, TimeUnit.SECONDS)
        .followRedirects(false).followSslRedirects(false).build()
    private val random = SecureRandom()
    private lateinit var app: Context
    @Volatile private var initialized = false
    private var deviceId = ""
    private var cachedPending: Int? = null
    private var cachedRevision: Long = 0L
    private lateinit var secret: SecretKeySpec
    private fun prefs() = app.getSharedPreferences("kol_orders_v1", Context.MODE_PRIVATE)
    private fun ledger() = JSONObject(prefs().getString("ledger", "{\"rows\":{},\"dirty\":{}}")!!)
    private fun now() = System.currentTimeMillis()
    @Synchronized fun init(context: Context) {
        if(initialized) return
        app = context.applicationContext
        val parts = KolArchive.pairingCode().split(":")
        require(parts.size == 2 && parts[0].matches(Regex("[a-f0-9]{32}")) && parts[1].matches(Regex("[a-f0-9]{64}")))
        deviceId = parts[0]
        secret = SecretKeySpec(parts[1].chunked(2).map { it.toInt(16).toByte() }.toByteArray(), "AES")
        cachedRevision = ledger().optLong("revision",0L)
        initialized = true
        recoverInterrupted()
        io.scheduleWithFixedDelay({ runCatching { flush() } }, 2, 20, TimeUnit.SECONDS)
    }
    private fun seal(id: String, record: JSONObject): JSONObject {
        val iv = ByteArray(12).also(random::nextBytes)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE,secret,GCMParameterSpec(128,iv))
        c.updateAAD(("kol-order-v1|"+deviceId+"|"+id).toByteArray(Charsets.UTF_8))
        return JSONObject().put("v",1).put("iv",Base64.encodeToString(iv,Base64.NO_WRAP))
            .put("data",Base64.encodeToString(c.doFinal(record.toString().toByteArray(Charsets.UTF_8)),Base64.NO_WRAP))
    }
    private fun open(id: String, envelope: JSONObject): JSONObject {
        require(envelope.getInt("v")==1)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE,secret,GCMParameterSpec(128,Base64.decode(envelope.getString("iv"),Base64.NO_WRAP)))
        c.updateAAD(("kol-order-v1|"+deviceId+"|"+id).toByteArray(Charsets.UTF_8))
        return JSONObject(String(c.doFinal(Base64.decode(envelope.getString("data"),Base64.NO_WRAP)),Charsets.UTF_8))
            .also { require(it.getString("id")==id && it.getInt("schema")==1) }
    }
    private fun commit(l: JSONObject): Boolean = prefs().edit().putString("ledger",l.toString()).commit()
    private fun put(l: JSONObject, id: String, record: JSONObject): Boolean {
        l.getJSONObject("rows").put(id,seal(id,record))
        l.getJSONObject("dirty").put(id,true)
        l.put("revision",l.optLong("revision",0L)+1L)
        if(!commit(l)) return false
        cachedRevision=l.getLong("revision")
        cachedPending=null
        io.execute { runCatching { flush() } }
        return true
    }
    @Synchronized fun receive(id: String, caller: String, summary: String): Boolean {
        if(!initialized || !KolArchive.enabled.value || !KolHybrid.usable() || !uuid.matches(id) || summary.isBlank() || summary.length>1500) return false
        return runCatching {
            val l = ledger()
            val rows = l.getJSONObject("rows")
            if(rows.has(id)) return@runCatching open(id,rows.getJSONObject(id)).optString("summary")==summary
            // No silent deletion. Capacity requires staff attention.
            if(rows.length()>=200) return@runCatching false
            put(l,id,JSONObject().put("schema",1).put("id",id).put("caller",caller.take(80))
                .put("summary",summary).put("receivedAt",now()).put("state","pending")
                .put("print","not_configured").put("sms","not_configured").put("confirmed",true))
        }.getOrDefault(false)
    }
    @Synchronized fun revision(): Long = cachedRevision
    @Synchronized fun pendingCount(): Int {
        if(!initialized) return 0
        cachedPending?.let { return it }
        return runCatching {
            val rows=ledger().getJSONObject("rows")
            rows.keys().asSequence().count { id -> open(id,rows.getJSONObject(id)).optString("state")=="pending" }
                .also { cachedPending=it }
        }.getOrDefault(0)
    }
    @Synchronized fun snapshot(): JSONObject {
        if(!initialized) return JSONObject()
        val l=ledger()
        return JSONObject().put("deviceId",deviceId).put("rows",l.getJSONObject("rows"))
            .put("dispatchReady",KolDispatch.ready()).put("revision",cachedRevision).put("pending",pendingCount()).put("unsynced",l.getJSONObject("dirty").length())
    }
    @Synchronized fun dismiss(id: String): Boolean {
        if(!initialized || !uuid.matches(id)) return false
        return runCatching {
            val l=ledger()
            val record=open(id,l.getJSONObject("rows").getJSONObject(id))
            if(record.optString("state")!="pending") return@runCatching false
            put(l,id,record.put("state","dismissed").put("reviewedAt",now()))
        }.getOrDefault(false)
    }
    @Synchronized fun approvalPreview(id:String,minutes:Int):String? {
        if(!initialized||!uuid.matches(id)||minutes !in 1..99||!KolDispatch.ready()||!KolHybrid.usable())return null
        return runCatching {
            val r=open(id,ledger().getJSONObject("rows").getJSONObject(id))
            require(r.optString("state")=="pending"&&KolDispatch.smsNumber(r.optString("caller"))!=null)
            r.getString("summary")+"\n\nSMS: "+KolDispatch.smsNumber(r.optString("caller"))+"\nHazırlama: "+minutes+" dakika\nEpson + tek SMS gönderilecek."
        }.getOrNull()
    }
    @Synchronized fun approve(id: String, minutes: Int): Boolean {
        if(!initialized || !uuid.matches(id) || minutes !in 1..99 || !KolDispatch.ready() || !KolArchive.enabled.value || !KolHybrid.usable()) return false
        return runCatching {
            val c=KolDispatch.current()
            if(!c.armed)return@runCatching false
            val l=ledger()
            val r=open(id,l.getJSONObject("rows").getJSONObject(id))
            if(r.optString("state")!="pending"||KolDispatch.smsNumber(r.optString("caller"))==null)return@runCatching false
            val at=now()
            if(!put(l,id,r.put("state","approved").put("reviewedAt",at).put("minutes",minutes)
                .put("readyAt",at+minutes*60000L).put("print","queued").put("sms","queued")))return@runCatching false
            dispatch.execute {
                runCatching { runJob(id,"print",c) }
                runCatching { runJob(id,"sms",c) }
            }
            true
        }.getOrDefault(false)
    }
    @Synchronized private fun transition(id:String,kind:String,from:String,to:String):JSONObject? = runCatching {
        val l=ledger()
        val r=open(id,l.getJSONObject("rows").getJSONObject(id))
        if(r.optString("state")!="approved"||r.optString(kind)!=from)return@runCatching null
        if(put(l,id,r.put(kind,to)))r else null
    }.getOrNull()
    private fun runJob(id:String,kind:String,c:KolDispatch.Config) {
        if(!KolDispatch.ready()||KolDispatch.current()!=c){
            transition(id,kind,"queued","not_sent");return
        }
        val r=transition(id,kind,"queued","sending")?:return
        val result=runCatching { if(kind=="print")KolDispatch.print(c,r) else KolDispatch.sms(c,r) }.getOrDefault("uncertain")
        transition(id,kind,"sending",result)
    }
    @Synchronized private fun recoverInterrupted(){
        val l=ledger()
        val rows=l.getJSONObject("rows")
        for(id in rows.keys().asSequence().toList()){
            val r=open(id,rows.getJSONObject(id))
            if(r.optString("state")!="approved")continue
            var changed=false
            for(k in listOf("print","sms")){
                when(r.optString(k)){
                    "sending"->{r.put(k,"uncertain");changed=true}
                    "queued"->{r.put(k,"not_sent");changed=true}
                }
            }
            if(changed)check(put(l,id,r))
        }
    }
    @Synchronized private fun next(): Pair<String,JSONObject>? {
        val l=ledger()
        val id=l.getJSONObject("dirty").keys().asSequence().firstOrNull() ?: return null
        return id to l.getJSONObject("rows").getJSONObject(id)
    }
    @Synchronized private fun uploaded(id: String, data: String) {
        val l=ledger()
        if(l.getJSONObject("rows").optJSONObject(id)?.optString("data")!=data) return
        l.getJSONObject("dirty").remove(id)
        check(commit(l))
    }
    private fun flush() {
        if(!initialized || !KolArchive.enabled.value) return
        repeat(10) {
            val (id,row)=next() ?: return
            val req=Request.Builder().url(DB+"/v1orders/"+deviceId+"/orders/"+id+".json")
                .put(row.toString().toRequestBody("application/json".toMediaType())).build()
            try {
                http.newCall(req).execute().use { r ->
                    require(r.isSuccessful)
                    val got=JSONObject(requireNotNull(r.body).string())
                    require(got.optString("data")==row.getString("data") && got.optString("iv")==row.getString("iv"))
                }
                uploaded(id,row.getString("data"))
            } catch(_:Exception) { return }
        }
    }
}
