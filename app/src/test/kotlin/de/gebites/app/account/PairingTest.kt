package de.gebites.app.account

import de.gebites.core.api.DeviceLimits
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PairingTest {
    @Test
    fun labelIsTheModelWithItsMakerOnce() {
        assertEquals("Pixel 8", deviceLabel("Google", "Pixel 8"))
        assertEquals("Samsung SM-S911B", deviceLabel("samsung", "SM-S911B"))
        assertEquals("OnePlus 9", deviceLabel("OnePlus", "OnePlus 9"))
        assertEquals("Fairphone FP5", deviceLabel("Fairphone", "FP5"))
        assertEquals("Xiaomi 2201117TG", deviceLabel("  Xiaomi ", "2201117TG  "))
        assertEquals("Motorola moto g54 5G", deviceLabel("motorola", "moto  g54 5G"))
        // An emulator or a ROM without a model
        assertEquals("Google sdk_gphone64_x86_64", deviceLabel("Google", "sdk_gphone64_x86_64"))
        assertEquals("Samsung", deviceLabel("samsung", ""))
        assertEquals("FP5", deviceLabel(null, "FP5"))
        assertEquals(DeviceLimits.DEFAULT_LABEL, deviceLabel(null, null))
        assertEquals(DeviceLimits.DEFAULT_LABEL, deviceLabel(" ", " "))
    }

    @Test
    fun labelIsCutToTheLimit() {
        val label = deviceLabel("Maker", "M".repeat(60))
        assertEquals(DeviceLimits.MAX_LABEL, label.length)
        assertEquals("Maker MMM", label.take(9))
        // No space left at the end of a cut
        assertEquals("Maker " + "A".repeat(33), deviceLabel("Maker", "A".repeat(33) + " B"))
    }

    @Test
    fun codesIgnoreCaseSpacesAndDashes() {
        assertEquals("abcd2345", normalizePairingCode("ABCD 2345"))
        assertEquals("abcd2345", normalizePairingCode(" abcd-2345 "))
        assertEquals("abcd2345", normalizePairingCode("abcd2345xyz"))
        assertEquals("", normalizePairingCode(" - "))
        assertEquals("abcd 2345", groupPairingCode("abcd2345"))
        assertEquals("abcd 2", groupPairingCode("abcd2"))
        assertEquals("abc", groupPairingCode("abc"))
    }

    @Test
    fun aPastedLinkGivesServerAndCode() {
        assertEquals(
            PairLink("https://run.example.org", "abcd2345"),
            parsePairLink("https://run.example.org/#pair=ABCD2345"),
        )
        assertEquals(PairLink("run.example.org", "abcd2345"), parsePairLink(" run.example.org#pair=abcd-2345\n"))
        assertEquals(
            PairLink("https://example.org/run", "abcd2345"),
            parsePairLink("https://example.org/run/#PAIR=abcd2345&x=1"),
        )
        // Pasted after text already in the field
        assertEquals(
            PairLink("https://run.example.org", "abcd2345"),
            parsePairLink("abcdhttps://run.example.org/#pair=abcd2345"),
        )
        assertEquals(
            "https://run.example.org/#pair=abcd2345",
            pairLink("https://run.example.org", "abcd2345"),
        )
        assertEquals(
            PairLink("https://run.example.org", "abcd2345"),
            parsePairLink(pairLink("https://run.example.org", "abcd2345")),
        )
    }

    @Test
    fun anythingElseIsNoLink() {
        assertNull(parsePairLink("abcd2345"))
        assertNull(parsePairLink("https://run.example.org/"))
        assertNull(parsePairLink("#pair=abcd2345"))
        assertNull(parsePairLink("https://run.example.org/#pair="))
    }
}
