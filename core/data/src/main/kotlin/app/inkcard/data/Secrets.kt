package app.inkcard.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** Encrypts small secrets. Output layout is implementation-defined; [decrypt] must accept what [encrypt] wrote. */
interface SecretCipher {
    fun encrypt(plain: ByteArray): ByteArray
    fun decrypt(blob: ByteArray): ByteArray
}

/**
 * AES-256-GCM with a non-exportable key in the Android Keystore (design §8). Blob = 12-byte IV + ciphertext+tag.
 * The key is created on first use; if it is lost (e.g. after a restore to a new device), [decrypt] throws and the
 * caller treats the secret as absent.
 */
class KeystoreCipher(private val alias: String = "inkcard_secrets") : SecretCipher {

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (ks.getEntry(alias, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        gen.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    override fun encrypt(plain: ByteArray): ByteArray {
        val c = Cipher.getInstance(TRANSFORMATION)
        c.init(Cipher.ENCRYPT_MODE, key())
        return c.iv + c.doFinal(plain)
    }

    override fun decrypt(blob: ByteArray): ByteArray {
        require(blob.size > IV_BYTES) { "blob too short" }
        val c = Cipher.getInstance(TRANSFORMATION)
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, blob, 0, IV_BYTES))
        return c.doFinal(blob, IV_BYTES, blob.size - IV_BYTES)
    }

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
    }
}

enum class SecretName(val key: String) { IMAGE_API_KEY("image_api_key"), CHAT_API_KEY("chat_api_key") }

/**
 * API keys, encrypted with [cipher] and stored in their own DataStore file, which `data_extraction_rules.xml`
 * excludes from backup and device transfer. Values are never logged.
 */
class SecretStore(private val store: DataStore<Preferences>, private val cipher: SecretCipher) {

    private fun pref(key: String) = stringPreferencesKey(key)

    fun isSet(name: SecretName): Flow<Boolean> = isSet(name.key)

    fun isSet(key: String): Flow<Boolean> = store.data.map { it[pref(key)] != null }

    /** Null when unset or when the blob can no longer be decrypted. */
    suspend fun get(name: SecretName): String? = get(name.key)

    /** Null when unset or when the blob can no longer be decrypted. */
    suspend fun get(key: String): String? {
        val blob = store.data.first()[pref(key)] ?: return null
        return runCatching { cipher.decrypt(Base64.getDecoder().decode(blob)).decodeToString() }.getOrNull()
    }

    /** Null or blank clears the secret. */
    suspend fun set(name: SecretName, value: String?) = set(name.key, value)

    /** Null or blank clears the secret. */
    suspend fun set(key: String, value: String?) {
        val v = value?.trim()
        if (v.isNullOrEmpty()) {
            store.edit { it.remove(pref(key)) }
        } else {
            val blob = Base64.getEncoder().encodeToString(cipher.encrypt(v.encodeToByteArray()))
            store.edit { it[pref(key)] = blob }
        }
    }

    companion object {
        /** File name under `files/datastore/`; referenced by the backup exclusion rules. */
        const val FILE = "secrets"

        /** Storage key for an endpoint profile; preserves legacy keys for [DEFAULT_PROFILE_ID]. */
        fun profileKey(chat: Boolean, profileId: String): String = when {
            profileId == DEFAULT_PROFILE_ID && chat -> SecretName.CHAT_API_KEY.key
            profileId == DEFAULT_PROFILE_ID && !chat -> SecretName.IMAGE_API_KEY.key
            chat -> "chat_api_key_$profileId"
            else -> "image_api_key_$profileId"
        }
    }
}
