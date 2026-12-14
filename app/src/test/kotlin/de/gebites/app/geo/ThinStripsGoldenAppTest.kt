package de.gebites.app.geo

import de.gebites.core.geo.ThinStripsGolden
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Core's `ThinStripsGoldenTest` again, in the app's build: the thin strips (rule 33) of a fixed shape come out to the
 * bit as on the server. `ThinStripsGoldenDeviceTest` checks the same on a device. Keep the digest the same as there.
 */
class ThinStripsGoldenAppTest {
    @Test
    fun thinStripsOfAFixedShapeAreWhatTheyAreInCore() {
        assertEquals(GOLDEN, ThinStripsGolden.digest())
    }

    private companion object {
        const val GOLDEN = "8de8ac88d489ebe9c70f1ea3d180da30c08754d9cf3d9d095f089be2c7bc99bf"
    }
}
