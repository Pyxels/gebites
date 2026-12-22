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
        const val GOLDEN = "d6293e2b039dff48986c085340b61b21cd0feb3a76b6bc47d8d321c56d81f202"
    }
}
