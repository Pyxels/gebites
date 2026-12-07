package de.gebites.app.imports.garmin

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.core.content.edit
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Seals and opens small secrets. [open] throws [GeneralSecurityException] when its key is gone or the data is bad;
 * [seal] throws [IllegalStateException] when it cannot seal.
 */
interface SecretBox {
    fun seal(plain: ByteArray): String

    @Throws(GeneralSecurityException::class)
    fun open(sealed: String): ByteArray

    /** Deletes the sealing key: nothing sealed before opens again. */
    fun destroy()
}

/** Plain strings by name: SharedPreferences in the app, a map in tests. */
interface StringStore {
    fun get(name: String): String?

    /** Writes [values] at once (null removes) and returns once they are on disk. */
    fun put(values: Map<String, String?>)
}

/** [StringStore] in the SharedPreferences [name], written with `commit()`. */
class PrefsStringStore(
    context: Context,
    name: String,
) : StringStore {
    private val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)

    override fun get(name: String): String? = prefs.getString(name, null)

    override fun put(values: Map<String, String?>) {
        prefs.edit(commit = true) {
            for ((k, v) in values) if (v == null) remove(k) else putString(k, v)
        }
    }
}

/**
 * AES-256-GCM with a key in the AndroidKeyStore under [alias]: not exportable, no user authentication. The sealed
 * form is base64 of the 12-byte IV followed by the ciphertext and tag.
 */
class KeystoreSecretBox(
    private val alias: String = ALIAS,
) : SecretBox {
    private fun keyStore(): KeyStore = KeyStore.getInstance(PROVIDER).apply { load(null) }

    private fun key(create: Boolean): SecretKey? {
        (keyStore().getKey(alias, null) as? SecretKey)?.let { return it }
        if (!create) return null
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER)
        generator.init(
            KeyGenParameterSpec
                .Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(KEY_BITS)
                .build(),
        )
        return generator.generateKey()
    }

    override fun seal(plain: ByteArray): String =
        try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key(create = true))
            Base64.getEncoder().encodeToString(cipher.iv + cipher.doFinal(plain))
        } catch (_: GeneralSecurityException) {
            throw IllegalStateException("Keystore cannot seal")
        } catch (_: java.io.IOException) {
            throw IllegalStateException("Keystore cannot load")
        }

    override fun open(sealed: String): ByteArray {
        try {
            return openOrThrow(sealed)
        } catch (_: java.io.IOException) {
            throw GeneralSecurityException("Keystore cannot load")
        }
    }

    private fun openOrThrow(sealed: String): ByteArray {
        val bytes =
            try {
                Base64.getDecoder().decode(sealed)
            } catch (_: IllegalArgumentException) {
                throw GeneralSecurityException("not base64")
            }
        if (bytes.size <= IV_BYTES) throw GeneralSecurityException("too short")
        val key = key(create = false) ?: throw GeneralSecurityException("no key")
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, bytes, 0, IV_BYTES))
        return cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES)
    }

    override fun destroy() {
        try {
            keyStore().deleteEntry(alias)
        } catch (_: GeneralSecurityException) {
            // Gone already
        } catch (_: java.io.IOException) {
            // The keystore could not be loaded: nothing to delete then
        }
    }

    private companion object {
        const val ALIAS = "gebites-garmin"
        const val PROVIDER = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val KEY_BITS = 256
        const val TAG_BITS = 128
        const val IV_BYTES = 12
    }
}

/** What [GarminSecrets.key] found. */
sealed interface StoredKey {
    data object None : StoredKey

    /** There was a key, but it no longer opens (the Keystore key is gone, a restore): everything was cleared. */
    data object Lost : StoredKey

    data class Present(
        val key: GarminKey,
    ) : StoredKey
}

/**
 * The player's Garmin key and the cached token, sealed by [box] in [store] (SharedPreferences "garmin", kept from
 * backups and device transfer). Neither is ever logged. Blocking; call it off the main thread.
 */
class GarminSecrets(
    private val store: StringStore,
    private val box: SecretBox,
) {
    /** Whether a key is stored, without opening it. */
    @Synchronized
    fun hasKey(): Boolean = store.get(KEY) != null

    @Synchronized
    fun key(): StoredKey {
        val sealed = store.get(KEY) ?: return StoredKey.None
        return try {
            StoredKey.Present(GarminKey(box.open(sealed).decodeToString()))
        } catch (_: GeneralSecurityException) {
            clear()
            StoredKey.Lost
        } catch (_: RuntimeException) {
            // Keystore providers throw unchecked too (ProviderException)
            clear()
            StoredKey.Lost
        }
    }

    /** Stores [key]; any token of an earlier key goes. Throws [IllegalStateException] when it cannot be sealed. */
    @Synchronized
    fun setKey(key: GarminKey) {
        store.put(mapOf(KEY to box.seal(key.value.toByteArray()), TOKEN to null, TOKEN_UNTIL to null))
    }

    /** The cached token, null when none or it no longer opens. */
    @Synchronized
    fun token(): GarminToken? {
        val sealed = store.get(TOKEN) ?: return null
        val until = store.get(TOKEN_UNTIL)?.toLongOrNull() ?: return null
        return try {
            GarminToken(box.open(sealed).decodeToString(), until)
        } catch (_: GeneralSecurityException) {
            clearToken()
            null
        } catch (_: RuntimeException) {
            clearToken()
            null
        }
    }

    /** Caches [token]; best effort (when it cannot be sealed, the next check exchanges the key again). */
    @Synchronized
    fun setToken(token: GarminToken) {
        try {
            store.put(mapOf(TOKEN to box.seal(token.value.toByteArray()), TOKEN_UNTIL to token.validUntilMs.toString()))
        } catch (_: IllegalStateException) {
            clearToken()
        }
    }

    @Synchronized
    fun clearToken() {
        store.put(mapOf(TOKEN to null, TOKEN_UNTIL to null))
    }

    /** Removes the key, the token and the sealing key. */
    @Synchronized
    fun clear() {
        store.put(mapOf(KEY to null, TOKEN to null, TOKEN_UNTIL to null))
        box.destroy()
    }

    override fun toString(): String = "GarminSecrets(redacted)"

    companion object {
        const val PREFS = "garmin"
        private const val KEY = "key"
        private const val TOKEN = "token"
        private const val TOKEN_UNTIL = "token_until"
    }
}
