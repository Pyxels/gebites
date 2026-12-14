package de.gebites.server

import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Seals secrets of players for the database (concept rules 29 and 37): AES-256-GCM with a key derived from the host's
 * [secret] (HKDF-SHA256 with [salt] and [info], one pair per use), a random nonce per sealing, and associated data
 * (usually the player's id), so a sealed text opens only for what it was sealed for. The database (and every backup of
 * it) holds only sealed texts; without the secret they are of no use, and with another secret they no longer open
 * ([open] answers null). Its [toString] never shows the secret.
 */
class SecretVault(
    secret: String,
    salt: String,
    info: String,
) {
    private val key =
        SecretKeySpec(
            hkdf(
                secret.trim().toByteArray(Charsets.UTF_8),
                salt.toByteArray(Charsets.UTF_8),
                info.toByteArray(Charsets.UTF_8),
            ),
            "AES",
        )
    private val random = SecureRandom()

    /** [text] sealed for [aad]: `v1.` and the nonce and ciphertext in base64url. */
    fun seal(
        aad: String,
        text: String,
    ): String {
        val nonce = ByteArray(NONCE_BYTES).also(random::nextBytes)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, nonce))
        cipher.updateAAD(aad.toByteArray(Charsets.UTF_8))
        val sealed = nonce + cipher.doFinal(text.toByteArray(Charsets.UTF_8))
        return PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(sealed)
    }

    /** The text [sealed] for [aad]; null when it does not open (another secret, another [aad], broken). */
    fun open(
        aad: String,
        sealed: String,
    ): String? {
        if (!sealed.startsWith(PREFIX)) return null
        return try {
            val bytes = Base64.getUrlDecoder().decode(sealed.substring(PREFIX.length))
            if (bytes.size <= NONCE_BYTES) return null
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, bytes, 0, NONCE_BYTES))
            cipher.updateAAD(aad.toByteArray(Charsets.UTF_8))
            cipher.doFinal(bytes, NONCE_BYTES, bytes.size - NONCE_BYTES).decodeToString()
        } catch (_: GeneralSecurityException) {
            // AEADBadTagException included: another secret, or not sealed for this aad
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    override fun toString(): String = "SecretVault(redacted)"

    private companion object {
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val NONCE_BYTES = 12
        const val TAG_BITS = 128
        const val PREFIX = "v1."

        /** HKDF-SHA256 (RFC 5869) of [secret]: 32 bytes, one block of the expansion. */
        fun hkdf(
            secret: ByteArray,
            salt: ByteArray,
            info: ByteArray,
        ): ByteArray {
            val extract = Mac.getInstance("HmacSHA256")
            extract.init(SecretKeySpec(salt, "HmacSHA256"))
            val prk = extract.doFinal(secret)
            val expand = Mac.getInstance("HmacSHA256")
            expand.init(SecretKeySpec(prk, "HmacSHA256"))
            expand.update(info)
            expand.update(1.toByte())
            return expand.doFinal()
        }
    }
}
