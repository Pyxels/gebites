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
        const val GOLDEN = "1f1de4851e7c30f39abcb922eae8f4c17de5e0b91d87b7b71d674aa3c5332a7d"
    }
}
