package de.gebites.server

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SecretVaultTest {
    private val secret = "a host secret of at least 32 characters"
    private val vault = SecretVault(secret, "salt one", "info one")

    @Test
    fun aSealedTextOpensForItsAadAndItsUseOnly() {
        val sealed = vault.seal("p1", "access-token-0123")
        assertTrue(sealed.startsWith("v1."))
        assertFalse("access-token" in sealed)
        assertEquals("access-token-0123", vault.open("p1", sealed))
        assertEquals("access-token-0123", SecretVault("$secret\n", "salt one", "info one").open("p1", sealed))
        assertNull(vault.open("p2", sealed))
        // The same secret for another use (another salt or info) does not open it
        assertNull(SecretVault(secret, "salt two", "info one").open("p1", sealed))
        assertNull(SecretVault(secret, "salt one", "info two").open("p1", sealed))
        assertNull(vault.open("p1", sealed.dropLast(2)))
        assertNull(vault.open("p1", "v1."))
    }

    @Test
    fun theSecretNeverShows() {
        assertFalse("secret" in vault.toString())
    }
}
