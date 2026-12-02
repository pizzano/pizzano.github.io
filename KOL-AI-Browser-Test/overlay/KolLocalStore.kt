package io.github.sparkcyf.voicesipagent.app
import android.content.Context
import android.database.sqlite.SQLiteOpenHelper
import android.database.sqlite.SQLiteDatabase
import android.content.ContentValues
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import android.util.Base64
internal class KolLocalStore(ctx:Context):SQLiteOpenHelper(ctx.applicationContext,"kol-local-test.db",null,1){
    private val alias="kol_browser_local_v1"
    override fun onCreate(db:SQLiteDatabase){db.execSQL("CREATE TABLE data (id TEXT PRIMARY KEY, value TEXT NOT NULL)")}
    override fun onUpgrade(db:SQLiteDatabase,oldVersion:Int,newVersion:Int){error("Unsupported schema")}
    private fun key():SecretKey{
        val ks=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
        return (ks.getKey(alias,null) as? SecretKey)?:KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").run{
            init(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());generateKey()
        }
    }
    @Synchronized fun save(id:String,value:String){
        require(value.length<=100000)
        val cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.ENCRYPT_MODE,key());cipher.updateAAD(id.toByteArray())
        val bytes=cipher.iv+cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        val row=ContentValues().apply{put("id",id);put("value",Base64.encodeToString(bytes,Base64.NO_WRAP))}
        check(writableDatabase.insertWithOnConflict("data",null,row,SQLiteDatabase.CONFLICT_REPLACE)!=-1L)
    }
    @Synchronized fun get(id:String):String?=readableDatabase.query("data",arrayOf("value"),"id=?",arrayOf(id),null,null,null).use{c->
        if(!c.moveToFirst())null else {
            val bytes=Base64.decode(c.getString(0),Base64.NO_WRAP);require(bytes.size>=28)
            val cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,bytes.copyOfRange(0,12)));cipher.updateAAD(id.toByteArray());String(cipher.doFinal(bytes.copyOfRange(12,bytes.size)),Charsets.UTF_8)
        }
    }
    fun delete(id:String){writableDatabase.delete("data","id=?",arrayOf(id))}
}