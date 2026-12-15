package ru.trenday.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Keystore-encrypted token and token-bound offline snapshot. */
internal class NativeTokenStore(context:Context) {
    private val prefs=context.getSharedPreferences("native_session_v1",Context.MODE_PRIVATE)
    private val alias="trenday_native_session_v1"
    private fun keyStore()=KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    private fun key(create:Boolean):SecretKey {
        val existing=keyStore().getKey(alias,null) as? SecretKey
        if(existing!=null)return existing
        check(create)
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true).setKeySize(256).build())
        }.generateKey()
    }
    @Synchronized fun save(token:String){
        require(NativeApi.validToken(token))
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE,key(true))
        val encrypted=cipher.doFinal(token.toByteArray(Charsets.UTF_8))
        val iv=Base64.encodeToString(cipher.iv,Base64.NO_WRAP)
        val data=Base64.encodeToString(encrypted,Base64.NO_WRAP)
        check(prefs.edit().remove("offline").putString("sealed",iv+":"+data).commit())
    }
    @Synchronized fun load():String?{
        val value=prefs.getString("sealed",null)?:return null
        val parts=value.split(':')
        check(parts.size==2)
        val iv=Base64.decode(parts[0],Base64.NO_WRAP)
        val encrypted=Base64.decode(parts[1],Base64.NO_WRAP)
        check(iv.size==12&&encrypted.size==59)
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,key(false),GCMParameterSpec(128,iv))
        return String(cipher.doFinal(encrypted),Charsets.UTF_8).also{check(NativeApi.validToken(it))}
    }
    @Synchronized fun saveOffline(token:String,json:String){
        if(load()!=token)return
        val plain=json.toByteArray(Charsets.UTF_8);require(plain.size<=2*1024*1024)
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE,key(true))
        cipher.updateAAD(("offline-v1:"+token).toByteArray(Charsets.UTF_8))
        val data=Base64.encodeToString(cipher.doFinal(plain),Base64.NO_WRAP)
        check(prefs.edit().putString("offline",Base64.encodeToString(cipher.iv,Base64.NO_WRAP)+":"+data).commit())
    }
    @Synchronized fun loadOffline(token:String):String?{
        if(load()!=token)return null
        val value=prefs.getString("offline",null)?:return null
        require(value.length<=3*1024*1024)
        val parts=value.split(':');require(parts.size==2)
        val iv=Base64.decode(parts[0],Base64.NO_WRAP);require(iv.size==12)
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,key(false),GCMParameterSpec(128,iv))
        cipher.updateAAD(("offline-v1:"+token).toByteArray(Charsets.UTF_8))
        return String(cipher.doFinal(Base64.decode(parts[1],Base64.NO_WRAP)),Charsets.UTF_8)
    }
    @Synchronized fun clearOffline(token:String){if(load()==token)check(prefs.edit().remove("offline").commit())}
    @Synchronized fun clear(){check(prefs.edit().remove("sealed").remove("offline").commit())}
}
