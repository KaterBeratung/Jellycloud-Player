package dev.jellycloud.player

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class SessionStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("jellycloud_session", Context.MODE_PRIVATE)

    val deviceId: String
        get() = synchronized(lock) {
            prefs.getString("device", null) ?: UUID.randomUUID().toString().also { id ->
                if (!prefs.edit().putString("device", id).commit()) throw IOException("Gerätekennung konnte nicht gespeichert werden.")
            }
        }

    fun read(): Session? = synchronized(lock) {
        val encrypted = prefs.getString("session", null) ?: return@synchronized null
        val plain = try {
            val key = keyStore().getKey(alias, null) as? SecretKey ?: return@synchronized null
            val data = Base64.decode(encrypted, Base64.NO_WRAP)
            if (data.size < ivSize + 16) return@synchronized null
            val cipher = Cipher.getInstance(transformation)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, data, 0, ivSize))
            cipher.doFinal(data, ivSize, data.size - ivSize)
        } catch (_: GeneralSecurityException) {
            return@synchronized null
        } catch (_: IllegalArgumentException) {
            return@synchronized null
        }
        try {
            val json = JSONObject(plain.toString(Charsets.UTF_8))
            Session(
                json.getString("base"), json.getString("userId"), json.getString("token"),
                json.getString("name"), json.getString("deviceId")
            )
        } catch (_: JSONException) {
            null
        } finally {
            plain.fill(0)
        }
    }

    fun save(s: Session) = synchronized(lock) {
        val key = keyStore().getKey(alias, null) as? SecretKey ?: generateKey()
        val cipher = Cipher.getInstance(transformation)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        check(cipher.iv.size == ivSize)
        val plain = JSONObject().put("base", s.base).put("userId", s.userId).put("token", s.token)
            .put("name", s.name).put("deviceId", s.deviceId).toString().toByteArray(Charsets.UTF_8)
        val bytes = try {
            cipher.iv + cipher.doFinal(plain)
        } finally {
            plain.fill(0)
        }
        if (!prefs.edit().putString("session", Base64.encodeToString(bytes, Base64.NO_WRAP)).commit()) {
            throw IOException("Die Anmeldung konnte nicht gespeichert werden.")
        }
    }

    fun clear() = synchronized(lock) {
        val removed = prefs.edit().remove("session").commit()
        keyStore().deleteEntry(alias)
        if (!removed) throw IOException("Die lokale Sitzung konnte nicht vollständig gelöscht werden.")
    }

    private fun keyStore(): KeyStore = KeyStore.getInstance(provider).apply { load(null) }

    private fun generateKey(): SecretKey {
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setKeySize(256)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, provider).run {
            init(spec)
            generateKey()
        }
    }

    private companion object {
        val lock = Any()
        const val ivSize = 12
        const val alias = "jellycloud.session.aes.v1"
        const val provider = "AndroidKeyStore"
        const val transformation = "AES/GCM/NoPadding"
    }
}
