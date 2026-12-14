package de.gebites.server

import de.gebites.core.garmin.GarminKey
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Seals players' Garmin keys for the database (concept rule 29): AES-256-GCM with a key derived from the host's
 * [secret] (HKDF-SHA256), a random nonce per sealing, and the player's id as associated data, so a sealed key opens
 * only for its own player. The database (and every backup of it) holds only sealed keys; without the secret they are
 * of no use, and with another secret they no longer open ([open] answers null): the players add their keys again.
 * Its [toString] never shows the secret.
 */
class GarminVault(
    secret: String,
) {
    private val key = SecretKeySpec(hkdf(secret.trim().toByteArray(Charsets.UTF_8)), "AES")
    private val random = SecureRandom()

    /** [garminKey] of player [playerId], sealed: `v1.` and the nonce and ciphertext in base64url. */
    fun seal(
        playerId: String,
        garminKey: GarminKey,
    ): String {
        val nonce = ByteArray(NONCE_BYTES).also(random::nextBytes)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, nonce))
        cipher.updateAAD(playerId.toByteArray(Charsets.UTF_8))
        val sealed = nonce + cipher.doFinal(garminKey.value.toByteArray(Charsets.UTF_8))
        return PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(sealed)
    }

    /** The key [sealed] for player [playerId]; null when it does not open (another secret, another player, broken). */
    fun open(
        playerId: String,
        sealed: String,
    ): GarminKey? {
        if (!sealed.startsWith(PREFIX)) return null
        return try {
            val bytes = Base64.getUrlDecoder().decode(sealed.substring(PREFIX.length))
            if (bytes.size <= NONCE_BYTES) return null
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, bytes, 0, NONCE_BYTES))
            cipher.updateAAD(playerId.toByteArray(Charsets.UTF_8))
            GarminKey(cipher.doFinal(bytes, NONCE_BYTES, bytes.size - NONCE_BYTES).decodeToString())
        } catch (_: GeneralSecurityException) {
            // AEADBadTagException included: another secret, or not sealed for this player
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    override fun toString(): String = "GarminVault(redacted)"

    private companion object {
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val NONCE_BYTES = 12
        const val TAG_BITS = 128
        const val PREFIX = "v1."
        val SALT = "gebites garmin vault".toByteArray(Charsets.UTF_8)
        val INFO = "garmin-key aes-256-gcm v1".toByteArray(Charsets.UTF_8)

        /** HKDF-SHA256 (RFC 5869) of [secret]: 32 bytes, one block of the expansion. */
        fun hkdf(secret: ByteArray): ByteArray {
            val extract = Mac.getInstance("HmacSHA256")
            extract.init(SecretKeySpec(SALT, "HmacSHA256"))
            val prk = extract.doFinal(secret)
            val expand = Mac.getInstance("HmacSHA256")
            expand.init(SecretKeySpec(prk, "HmacSHA256"))
            expand.update(INFO)
            expand.update(1.toByte())
            return expand.doFinal()
        }
    }
}
