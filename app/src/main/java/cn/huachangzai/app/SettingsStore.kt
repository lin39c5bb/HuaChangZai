package cn.huachangzai.app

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

internal class SettingsStore(context: Context) {
    private val preferences = context.getSharedPreferences("service_settings", Context.MODE_PRIVATE)

    fun read(): Map<String, String>? {
        val stored = preferences.getString("settings", null) ?: return null
        val encoded = Base64.decode(stored, Base64.NO_WRAP)
        require(encoded.size > IV_SIZE)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, encoded.copyOf(IV_SIZE)))
        val values = JSONObject(String(cipher.doFinal(encoded.copyOfRange(IV_SIZE, encoded.size)), Charsets.UTF_8))
        return values.keys().asSequence().associateWith(values::getString)
    }

    fun write(values: Map<String, String>) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        check(cipher.iv.size == IV_SIZE)
        val serialized = JSONObject(values).toString().toByteArray(Charsets.UTF_8)
        val stored = Base64.encodeToString(cipher.iv + cipher.doFinal(serialized), Base64.NO_WRAP)
        check(preferences.edit().putString("settings", stored).commit())
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_NAME, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(
                KeyGenParameterSpec.Builder(KEY_NAME, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build()
            )
        }.generateKey()
    }

    private companion object {
        const val KEY_NAME = "huachangzai_service_settings"
        const val IV_SIZE = 12
    }
}
