package de.gebites.app.imports.garmin

import de.gebites.core.garmin.GarminKey
import kotlin.test.Test
import kotlin.test.assertFalse

class GarminSecretsTest {
    @Test
    fun theSecretsNeverShow() {
        val secrets = GarminSecrets(MapStore(), FakeBox())
        secrets.setKey(GarminKey("secret-key-123"))
        assertFalse(secrets.toString().contains("secret"))
    }
}
