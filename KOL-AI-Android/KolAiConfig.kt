package io.github.sparkcyf.voicesipagent.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal object KolAiConfig {
    private const val alias="kol_openai_key_v1"
    private lateinit var app:Context
    @Volatile var key:String=""
        private set
    @Volatile var status="Henüz canlı görüşme doğrulanmadı"
        private set
    fun connected(){status="Son Realtime oturumu başarılı"}
    fun failure(http:Int=0,code:String=""){
        val hard=http in setOf(401,402,403)||code in setOf("insufficient_quota","billing_hard_limit_reached","invalid_api_key")
        status=if(hard)"OpenAI anahtar/kredi hatası; otomatik cevap kapatıldı" else "Son Realtime bağlantısı başarısız"
        if(hard)runCatching{GatewayRuntime.get(app).setTakeover(false)}
    }
    private fun prefs()=app.getSharedPreferences("kol_ai_key_v1",Context.MODE_PRIVATE)
    private fun encryptionKey():SecretKey {
        val ks=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
        return (ks.getKey(alias,null) as? SecretKey)?:KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            generateKey()
        }
    }
    private fun valid(s:String)=s.startsWith("sk-")&&s.length in 20..512&&s.none{it.isWhitespace()||it.isISOControl()}
    @Synchronized fun init(context:Context) {
        app=context.applicationContext
        key=runCatching {
            val raw=prefs().getString("encrypted",null)?:return@runCatching ""
            val j=JSONObject(raw)
            val c=Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE,encryptionKey(),GCMParameterSpec(128,Base64.decode(j.getString("iv"),Base64.NO_WRAP)))
            c.updateAAD("kol-openai-key-v1".toByteArray())
            String(c.doFinal(Base64.decode(j.getString("data"),Base64.NO_WRAP)),Charsets.UTF_8).also{require(valid(it))}
        }.getOrDefault("")
    }
    @Synchronized fun save(value:String):Boolean {
        if(!valid(value))return false
        return runCatching {
            val c=Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.ENCRYPT_MODE,encryptionKey())
            c.updateAAD("kol-openai-key-v1".toByteArray())
            val j=JSONObject().put("iv",Base64.encodeToString(c.iv,Base64.NO_WRAP))
                .put("data",Base64.encodeToString(c.doFinal(value.toByteArray(Charsets.UTF_8)),Base64.NO_WRAP))
            check(prefs().edit().putString("encrypted",j.toString()).commit())
            key=value
            status="Yeni anahtar kaydedildi; canlı test bekliyor"
            true
        }.getOrDefault(false)
    }
    @Synchronized fun clear():Boolean {
        key=""
        return runCatching {check(prefs().edit().remove("encrypted").commit());true}.getOrDefault(false)
    }
}
