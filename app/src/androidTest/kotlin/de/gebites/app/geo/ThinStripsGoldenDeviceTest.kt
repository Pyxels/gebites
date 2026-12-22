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
        const val GOLDEN = "d6293e2b039dff48986c085340b61b21cd0feb3a76b6bc47d8d321c56d81f202"
    }
}
