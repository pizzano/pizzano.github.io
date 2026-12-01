package io.github.sparkcyf.voicesipagent.app

import android.content.Context
import android.util.Base64
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import java.util.concurrent.TimeUnit
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import org.xmlpull.v1.XmlPullParser
import android.util.Xml
import java.io.StringReader

internal object KolDispatch {
    private lateinit var app:Context
    private val random=SecureRandom()
    private val http=OkHttpClient.Builder().connectTimeout(8,TimeUnit.SECONDS).readTimeout(15,TimeUnit.SECONDS)
        .callTimeout(25,TimeUnit.SECONDS).retryOnConnectionFailure(false)
        .followRedirects(false).followSslRedirects(false).build()
    private val jsonType="application/json; charset=utf-8".toMediaType()
    private val xmlType="text/xml; charset=utf-8".toMediaType()
    private const val keyAlias="kol_dispatch_v1"
    private const val eposNs="http://www.epson-pos.com/schemas/2011/03/epos-print"
    data class Config(val host:String="192.168.1.25",val device:String="local_printer",val url:String="",val secret:String="",
        val printVerified:Boolean=false,val smsTestVerified:Boolean=false,val liveVerified:Boolean=false,val armed:Boolean=false)
    @Volatile private var cfg=Config()
    private fun prefs()=app.getSharedPreferences("kol_dispatch_v1",Context.MODE_PRIVATE)
    private fun key():SecretKey {
        val ks=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
        return (ks.getKey(keyAlias,null) as? SecretKey)?:KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(keyAlias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            generateKey()
        }
    }
    @Synchronized fun init(context:Context){
        app=context.applicationContext
        cfg=runCatching {
            val s=JSONObject(prefs().getString("config","")!!)
            val c=Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,Base64.decode(s.getString("iv"),Base64.NO_WRAP)))
            val j=JSONObject(String(c.doFinal(Base64.decode(s.getString("data"),Base64.NO_WRAP)),Charsets.UTF_8))
            Config(j.getString("host"),j.getString("device"),j.getString("url"),j.getString("secret"),
                j.optBoolean("printVerified"),j.optBoolean("smsTestVerified"),false,false)
        }.getOrDefault(Config())
    }
    private fun validHost(host:String):Boolean {
        val p=host.split(".")
        if(p.size!=4||p.any{!it.matches(Regex("[0-9]{1,3}"))||it.toInt() !in 0..255})return false
        val n=p.map{it.toInt()}
        return n[0]==10||(n[0]==192&&n[1]==168)||(n[0]==172&&n[1] in 16..31)
    }
    private fun validUrl(url:String)=url.matches(Regex("https://script\\.google\\.com/macros/s/[a-zA-Z0-9_-]{20,200}/exec"))
    @Synchronized private fun persist(c:Config):Boolean=runCatching {
        val j=JSONObject().put("host",c.host).put("device",c.device).put("url",c.url).put("secret",c.secret)
            .put("printVerified",c.printVerified).put("smsTestVerified",c.smsTestVerified)
        val cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.ENCRYPT_MODE,key())
        val s=JSONObject().put("iv",Base64.encodeToString(cipher.iv,Base64.NO_WRAP))
            .put("data",Base64.encodeToString(cipher.doFinal(j.toString().toByteArray(Charsets.UTF_8)),Base64.NO_WRAP))
        check(prefs().edit().putString("config",s.toString()).commit())
        cfg=c;true
    }.getOrDefault(false)
    fun current()=cfg
    // Release gate: Firebase Auth migration and real device verification are not complete.
    // Test printing and the gateway TEST_PHONE are still available.
    private const val productionEnabled=false
    fun ready()=productionEnabled&&cfg.armed&&cfg.printVerified&&cfg.smsTestVerified&&cfg.liveVerified&&KolHybrid.usable()
    fun smsNumber(raw:String):String? {
        val s=raw.replace(Regex("[\\s().-]"),"")
        val n=when{ s.startsWith("+47")->s.drop(3);s.startsWith("0047")->s.drop(4);s.length==10&&s.startsWith("47")->s.drop(2);else->s }
        return if(n.matches(Regex("[49][0-9]{7}"))) "+47"+n else null
    }
    @Synchronized fun configure(host:String,device:String,url:String,secret:String):Boolean {
        val old=cfg
        val nextSecret=secret.ifBlank{old.secret}
        if(!validHost(host)||!device.matches(Regex("[a-zA-Z0-9_-]{1,48}"))||!validUrl(url)||!nextSecret.matches(Regex("[a-f0-9]{64}")))return false
        return persist(Config(host,device,url,nextSecret))
    }
    fun publicStatus():JSONObject {
        val c=cfg
        return JSONObject().put("printerHost",c.host).put("printerDevice",c.device)
            .put("smsConfigured",validUrl(c.url)&&c.secret.isNotBlank())
            .put("printVerified",c.printVerified).put("smsTestVerified",c.smsTestVerified)
            .put("liveVerified",c.liveVerified).put("productionEnabled",productionEnabled).put("ready",ready())
    }
    @Synchronized fun disarm(){cfg=cfg.copy(armed=false)}
    @Synchronized fun arm():Boolean {
        val c=cfg
        if(!productionEnabled||!c.printVerified||!c.smsTestVerified||!c.liveVerified||!KolHybrid.usable())return false
        cfg=c.copy(armed=true);return true
    }
    private fun xml(s:String)=s.filter{it=='\n'||it=='\t'||it.code>=32}.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;").replace("\"","&quot;").replace("'","&apos;")
    private fun clock(at:Long)=DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.of("Europe/Oslo")).format(Instant.ofEpochMilli(at))
    private fun receipt(r:JSONObject):String {
        val minutes=r.getInt("minutes")
        return "<text align=\"center\" em=\"true\" width=\"2\" height=\"2\">KØL Grill &amp; Pizza&#10;</text>"+
            "<text align=\"center\" em=\"true\" width=\"1\" height=\"1\">TELEFONBESTILLING&#10;"+
            "Forventet hentetid: "+clock(r.getLong("readyAt"))+" ("+minutes+" min)&#10;</text>"+
            "<text align=\"left\" em=\"false\">--------------------------------&#10;"+
            xml(r.optString("summary"))+"&#10;--------------------------------&#10;"+
            "Ordre: "+xml(r.getString("id").takeLast(8))+"&#10;</text><feed line=\"3\"/><cut type=\"feed\"/>"
    }
    private fun sendPrint(c:Config,content:String):String {
        if(!validHost(c.host)||!c.device.matches(Regex("[a-zA-Z0-9_-]{1,48}")))return "not_configured"
        // Standard HTTPS certificate validation. Never bypass certificate errors.
        val url="https://"+c.host+"/cgi-bin/epos/service.cgi?devid="+c.device+"&timeout=10000"
        val body="<?xml version=\"1.0\" encoding=\"UTF-8\"?><s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\"><s:Body><epos-print xmlns=\""+eposNs+"\">"+content+"</epos-print></s:Body></s:Envelope>"
        return runCatching {
            val req=Request.Builder().url(url).header("SOAPAction","\"\"").post(body.toRequestBody(xmlType)).build()
            http.newCall(req).execute().use { r ->
                if(!r.isSuccessful)return@use "uncertain"
                val source=requireNotNull(r.body).source()
                source.request(65537L);require(source.buffer.size<=65536)
                val text=source.readUtf8()
                require(!text.contains("<!DOCTYPE",true)&&!text.contains("<!ENTITY",true))
                val parser=Xml.newPullParser()
                parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES,true)
                parser.setInput(StringReader(text))
                var found=false;var ok=false
                while(parser.eventType!=XmlPullParser.END_DOCUMENT){
                    if(parser.eventType==XmlPullParser.START_TAG&&parser.name=="response"&&(parser.namespace==eposNs||parser.namespace.isNullOrEmpty())){
                        if(found)return@use "uncertain"
                        found=true;ok=parser.getAttributeValue(null,"success") in setOf("true","1")
                    }
                    parser.next()
                }
                if(found&&ok)"accepted" else "uncertain"
            }
        }.getOrDefault("uncertain")
    }
    fun print(c:Config,record:JSONObject)=sendPrint(c,receipt(record))
    private fun signed(c:Config,q:JSONObject):JSONObject? {
        if(!validUrl(c.url)||!c.secret.matches(Regex("[a-f0-9]{64}")))return null
        q.put("v",1).put("at",System.currentTimeMillis()).put("nonce",ByteArray(16).also(random::nextBytes).joinToString(""){"%02x".format(it.toInt() and 255)})
        val body=q.toString()
        val mac=Mac.getInstance("HmacSHA256");mac.init(SecretKeySpec(c.secret.toByteArray(Charsets.UTF_8),"HmacSHA256"))
        val sig=mac.doFinal(body.toByteArray(Charsets.UTF_8)).joinToString(""){"%02x".format(it.toInt() and 255)}
        val req=Request.Builder().url(c.url).post(JSONObject().put("body",body).put("sig",sig).toString().toRequestBody(jsonType)).build()
        return runCatching {
            fun read(r:okhttp3.Response):JSONObject {
                require(r.isSuccessful)
                val source=requireNotNull(r.body).source();source.request(8193L);require(source.buffer.size<=8192)
                return JSONObject(source.readUtf8())
            }
            http.newCall(req).execute().use{r->
                if(r.code in setOf(302,303)){
                    val redirect=r.request.url.resolve(r.header("Location") ?: error("redirect")) ?: error("redirect")
                    require(redirect.isHttps&&redirect.host=="script.googleusercontent.com"&&redirect.port==443)
                    // ContentService redirect is GET; never resend signed POST or secret.
                    http.newCall(Request.Builder().url(redirect).get().build()).execute().use{read(it)}
                }else read(r)
            }
        }.getOrNull()
    }
    fun sms(c:Config,r:JSONObject):String {
        val to=smsNumber(r.optString("caller"))?:return "invalid_number"
        val minutes=r.getInt("minutes")
        val message="Hei! Bestillingen din er bekreftet. Forventet hentetid: kl. "+clock(r.getLong("readyAt"))+
            " (ca. "+minutes+" min fra bekreftelse). Mvh KØL Grill & Pizza"
        val res=signed(c,JSONObject().put("action","send").put("id",r.getString("id")).put("to",to).put("minutes",minutes).put("message",message))
        return if(res?.optString("state")=="accepted")"accepted" else if(res?.optString("state") in setOf("rejected","not_configured"))"rejected" else "uncertain"
    }
    fun testPrinter():String {
        val c=cfg
        val result=sendPrint(c,"<text align=\"center\">KØL AI TEST&#10;Ingen bestilling&#10;</text><feed line=\"3\"/><cut type=\"feed\"/>")
        // User must verify the physical receipt separately.
        return result
    }
    fun testSms():String {
        val c=cfg
        val result=signed(c,JSONObject().put("action","test").put("id",java.util.UUID.randomUUID().toString()).put("minutes",20)
            .put("message","KØL AI test. Ingen bestilling."))
        return if(result?.optString("state")=="accepted")"accepted" else "uncertain"
    }
    fun health():String = signed(cfg,JSONObject().put("action","health"))?.let{if(it.optString("state")=="configured")it.optString("mode") else ""}.orEmpty()
    @Synchronized fun confirmTests(printer:Boolean,sms:Boolean):Boolean = persist(cfg.copy(printVerified=printer,smsTestVerified=sms,liveVerified=false,armed=false))
    @Synchronized fun verifyLive(expected:Config,mode:String):Boolean {
        if(cfg!=expected||mode!="LIVE")return false
        cfg=cfg.copy(liveVerified=true,armed=false);return true
    }
}
