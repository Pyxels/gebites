package de.gebites.app.geo

import androidx.test.ext.junit.runners.AndroidJUnit4
import de.gebites.core.geo.ThinStripsGolden
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.test.assertEquals

/**
 * Core's `ThinStripsGoldenTest` on a device: Android's own `Math.hypot` and runtime work out the thin strips (rule 33)
 * of the fixed shape to the bit as the server's JVM does. Run by hand on a device or emulator
 * (`gradle :app:connectedDebugAndroidTest`), not by `just check`. Keep the digest the same as in core.
 */
@RunWith(AndroidJUnit4::class)
class ThinStripsGoldenDeviceTest {
    @Test
    fun thinStripsOfAFixedShapeAreWhatTheyAreOnTheServer() {
        assertEquals(GOLDEN, ThinStripsGolden.digest())
    }

    private companion object {
        const val GOLDEN = "8de8ac88d489ebe9c70f1ea3d180da30c08754d9cf3d9d095f089be2c7bc99bf"
    }
}
