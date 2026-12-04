package net.hanggok.dgbus.platform

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Values are encrypted with an AES-256-GCM key that lives in the Android Keystore and never
 * leaves it; the ciphertext (`iv || ciphertext`, Base64) is kept in a private SharedPreferences
 * file. No AndroidX dependency.
 *
 * A value is dropped only when it can never be read again: the GCM tag does not match, the key
 * was permanently invalidated, or the stored text is not a valid value. Any other failure (the
 * Keystore is busy or locked while the device boots) reads as absent and keeps the value.
 * The key is created only while the store holds no ciphertext of other entries, so a key that
 * is briefly not returned never orphans stored values.
 */
actual class SecureStore actual constructor(deps: PlatformDeps) {
    private val prefs: SharedPreferences =
        deps.appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    actual fun get(key: String): String? {
        val stored = prefs.getString(key, null) ?: return null
        val raw = try {
            Base64.decode(stored, Base64.NO_WRAP)
        } catch (_: IllegalArgumentException) {
            null
        }
        if (raw == null || raw.size <= IV_BYTES) {
            drop(key)
            return null
        }
        return try {
            val secretKey = existingKey() ?: return null
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(TAG_BITS, raw, 0, IV_BYTES))
            String(cipher.doFinal(raw, IV_BYTES, raw.size - IV_BYTES), Charsets.UTF_8)
        } catch (_: AEADBadTagException) {
            drop(key)
            null
        } catch (_: KeyPermanentlyInvalidatedException) {
            drop(key)
            null
        } catch (_: Exception) {
            null
        }
    }

    @Throws(Exception::class)
    actual fun put(key: String, value: String) {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, keyForWrite(key))
        val iv = cipher.iv
        val body = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        val written = prefs.edit().putString(key, Base64.encodeToString(iv + body, Base64.NO_WRAP)).commit()
        if (!written) throw IllegalStateException("could not write the secure preferences")
    }

    actual fun remove(key: String) {
        prefs.edit().remove(key).apply()
    }

    private fun drop(key: String) {
        prefs.edit().remove(key).apply()
    }

    /** The key, or null when the Keystore has none under the alias. Other failures throw. */
    private fun existingKey(): SecretKey? {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        return keyStore.getKey(KEY_ALIAS, null) as? SecretKey
    }

    /**
     * The key for a write. A missing key is created only when no other entry holds ciphertext:
     * otherwise the key may merely be unavailable for the moment, and a new one under the same
     * alias would make every stored value unreadable.
     */
    @Synchronized
    private fun keyForWrite(key: String): SecretKey {
        existingKey()?.let { return it }
        if (prefs.all.keys.any { it != key }) {
            throw IllegalStateException("the Keystore key is missing while other values are stored")
        }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "net.hanggok.dgbus.secure"
        const val PREFS_NAME = "net.hanggok.dgbus.secure"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val TAG_BITS = 128
    }
}
