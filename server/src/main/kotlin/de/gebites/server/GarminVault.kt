package de.gebites.server

import de.gebites.core.garmin.GarminKey

/**
 * Seals players' Garmin keys for the database (concept rule 29): a [SecretVault] of the host's [secret] with the
 * player's id as associated data, so a sealed key opens only for its own player. With another secret the keys no
 * longer open ([open] answers null): the players add them again. Its [toString] never shows the secret.
 */
class GarminVault(
    secret: String,
) {
    private val vault = SecretVault(secret, SALT, INFO)

    /** [garminKey] of player [playerId], sealed: `v1.` and the nonce and ciphertext in base64url. */
    fun seal(
        playerId: String,
        garminKey: GarminKey,
    ): String = vault.seal(playerId, garminKey.value)

    /** The key [sealed] for player [playerId]; null when it does not open (another secret, another player, broken). */
    fun open(
        playerId: String,
        sealed: String,
    ): GarminKey? = vault.open(playerId, sealed)?.let(::GarminKey)

    override fun toString(): String = "GarminVault(redacted)"

    private companion object {
        const val SALT = "gebites garmin vault"
        const val INFO = "garmin-key aes-256-gcm v1"
    }
}
