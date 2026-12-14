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
        const val GOLDEN = "1f1de4851e7c30f39abcb922eae8f4c17de5e0b91d87b7b71d674aa3c5332a7d"
    }
}
