package io.github.sparkcyf.voicesipagent.app
import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal object KolLocalOrders {
    private const val alias="kol.local.order.v1"
    private fun key():SecretKey{
        val ks=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
        return ks.getKey(alias,null) as? SecretKey ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").apply{
            init(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
    private fun dir(ctx:Context)=File(ctx.noBackupFilesDir,"kol-orders").apply{mkdirs()}
    @Synchronized fun save(ctx:Context,text:String){saveInternal(ctx,text,null,true)}
    @Synchronized fun saveForCall(ctx:Context,id:String,text:String,replace:Boolean){
        require(id.matches(Regex("[a-f0-9-]{36}")));saveInternal(ctx,text,id,replace)
    }
    private fun saveInternal(ctx:Context,text:String,id:String?,replace:Boolean){
        require(text.isNotBlank()&&text.length<=6000)
        val cipher=Cipher.getInstance("AES/GCM/NoPadding").apply{init(Cipher.ENCRYPT_MODE,key())}
        val data=cipher.doFinal(text.toByteArray(Charsets.UTF_8))
        val d=dir(ctx);val target=File(d,if(id!=null)"call-"+id+".enc" else System.currentTimeMillis().toString()+"-"+java.util.UUID.randomUUID()+".enc")
        if(!replace&&target.exists())return
        val tmp=File(d,target.name+".tmp");tmp.writeBytes(byteArrayOf(cipher.iv.size.toByte())+cipher.iv+data);java.nio.file.Files.move(tmp.toPath(),target.toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        d.listFiles()?.filter{it.extension=="enc"}?.sortedByDescending{it.lastModified()}?.drop(100)?.forEach{it.delete()}
    }
    @Synchronized fun last(ctx:Context):String{
        return history(ctx).firstOrNull().orEmpty()
    }
    @Synchronized fun history(ctx:Context):List<String> = dir(ctx).listFiles()?.filter{it.extension=="enc"}?.sortedByDescending{it.lastModified()}?.take(100)?.mapNotNull{runCatching{read(it)}.getOrNull()}?:emptyList()
    private fun read(f:File):String{
        val b=f.readBytes();val n=b[0].toInt();require(n==12&&b.size>n+1)
        val cipher=Cipher.getInstance("AES/GCM/NoPadding").apply{init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,b.copyOfRange(1,n+1)))}
        return cipher.doFinal(b.copyOfRange(n+1,b.size)).toString(Charsets.UTF_8)
    }
    @Synchronized fun clear(ctx:Context){dir(ctx).listFiles()?.forEach{it.delete()}}
}
