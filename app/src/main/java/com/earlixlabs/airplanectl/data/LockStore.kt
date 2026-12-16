package com.earlixlabs.airplanectl.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

enum class LockType { NONE, PIN, PASSWORD, PATTERN }

/** Unlock secret, encrypted with a key that never leaves the Android Keystore. */
object LockStore {
    private fun sp(c: Context) = c.getSharedPreferences("p", Context.MODE_PRIVATE)

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey("lock", null) as? SecretKey)?.let { return it }
        val spec = KeyGenParameterSpec.Builder("lock", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            .apply { init(spec) }.generateKey()
    }

    fun type(c: Context): LockType {
        migrate(c)
        return LockType.values()[sp(c).getInt("lockType", 0)]
    }

    fun secret(c: Context): String = try {
        migrate(c)
        sp(c).getString("lockData", null)?.let {
            val b = Base64.decode(it, Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, b, 0, 12))
            String(cipher.doFinal(b, 12, b.size - 12))
        } ?: ""
    } catch (_: Exception) { "" }

    fun save(c: Context, type: LockType, secret: String) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val data = Base64.encodeToString(cipher.iv + cipher.doFinal(secret.toByteArray()), Base64.NO_WRAP)
        sp(c).edit().putInt("lockType", type.ordinal).putString("lockData", data).remove("pin").apply()
    }

    /** Moves a PIN saved by an older version into the encrypted store. */
    private fun migrate(c: Context) {
        val old = sp(c).getString("pin", null) ?: return
        if (old.isBlank()) sp(c).edit().remove("pin").apply() else save(c, LockType.PIN, old)
    }
}
