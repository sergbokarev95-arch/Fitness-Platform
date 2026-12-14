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

/** Only an encrypted opaque token is persisted. Passwords and account data are not stored. */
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
        check(prefs.edit().putString("sealed",iv+":"+data).commit())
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
    @Synchronized fun clear(){check(prefs.edit().remove("sealed").commit())}
}
