package de.gebites.server

import de.gebites.core.garmin.GarminKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GarminVaultTest {
    private val secret = "a host secret of at least 32 characters"
    private val vault = GarminVault(secret)
    private val key = GarminKey("personal-api-key-0123456789")

    @Test
    fun aSealedKeyOpensForItsPlayerOnly() {
        val sealed = vault.seal("p1", key)
        assertTrue(sealed.startsWith("v1."))
        assertFalse(key.value in sealed)
        assertEquals(key, vault.open("p1", sealed))
        // Same secret, read anew (a restart)
        assertEquals(key, GarminVault("$secret\n").open("p1", sealed))
        // Another player's row, another secret, a broken one
        assertNull(vault.open("p2", sealed))
        assertNull(GarminVault("another secret of at least 32 chars").open("p1", sealed))
        assertNull(vault.open("p1", sealed.dropLast(2)))
        assertNull(vault.open("p1", "v1.!!"))
        assertNull(vault.open("p1", "v2." + sealed.substring(3)))
        assertNull(vault.open("p1", "v1."))
    }

    @Test
    fun aKeySealedBeforeTheSharedVaultStillOpens() {
        val sealed = "v1.RTev9rnsONF3sUrXxxeBiUIilrMrv7F-GzhcWhPXLp1K9hb1rfkbtwlHwEcNTID5E4N-SgJVOw"
        assertEquals(key, vault.open("p1", sealed))
    }

    @Test
    fun everySealingDrawsANewNonce() {
        assertNotEquals(vault.seal("p1", key), vault.seal("p1", key))
    }

    @Test
    fun theSecretNeverShows() {
        assertFalse("secret" in vault.toString())
    }
}
