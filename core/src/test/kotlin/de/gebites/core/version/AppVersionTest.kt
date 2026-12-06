package de.gebites.core.version

import de.gebites.core.api.VersionDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AppVersionTest {
    private fun v(text: String) = AppVersion.parse(text)!!

    @Test
    fun parsesMajorMinorPatchOnly() {
        assertEquals(AppVersion(0, 1, 0), AppVersion.parse("0.1.0"))
        assertEquals(AppVersion(12, 3, 45), AppVersion.parse(" 12.3.45\n"))
        assertEquals("12.3.45", v("12.3.45").toString())
        listOf("", "1", "1.2", "1.2.3.4", "v1.2.3", "1.2.3-rc1", "01.2.3", "1.-2.3", "a.b.c", "1..3", "9999999999.0.0")
            .forEach { assertNull(AppVersion.parse(it), it) }
    }

    @Test
    fun comparesByNumbersNotText() {
        assertTrue(v("0.10.0") > v("0.9.9"))
        assertTrue(v("1.0.0") > v("0.99.99"))
        assertTrue(v("0.1.2") < v("0.1.10"))
        assertEquals(0, v("2.0.0").compareTo(AppVersion(2, 0, 0)))
    }

    @Test
    fun noAnswerOrAnOlderServerIsOk() {
        val app = v("0.3.0")
        assertEquals(Verdict.Ok, versionVerdict(app, null))
        assertEquals(Verdict.Ok, versionVerdict(app, VersionDto("0.3.0", "0.1.0")))
        assertEquals(Verdict.Ok, versionVerdict(app, VersionDto("0.2.5", "0.1.0")))
        assertEquals(Verdict.Ok, versionVerdict(app, VersionDto("garbage", "also")))
    }

    @Test
    fun aNewerServerOffersTheUpdate() {
        assertEquals(Verdict.UpdateAvailable(v("0.4.1")), versionVerdict(v("0.3.0"), VersionDto("0.4.1", "0.1.0")))
        // The minimum alone, without a usable version, says nothing new
        assertEquals(Verdict.Ok, versionVerdict(v("0.3.0"), VersionDto("x", "0.2.0")))
    }

    @Test
    fun belowTheMinimumTheUpdateIsRequired() {
        assertEquals(
            Verdict.UpdateRequired(v("0.4.0"), v("0.5.0")),
            versionVerdict(v("0.3.0"), VersionDto("0.5.0", "0.4.0")),
        )
        // Exactly the minimum is fine
        assertEquals(Verdict.UpdateAvailable(v("0.5.0")), versionVerdict(v("0.4.0"), VersionDto("0.5.0", "0.4.0")))
        // A minimum above the server's own version (a misconfiguration): latest is at least the minimum
        assertEquals(
            Verdict.UpdateRequired(v("0.6.0"), v("0.6.0")),
            versionVerdict(v("0.3.0"), VersionDto("0.5.0", "0.6.0")),
        )
        assertEquals(
            Verdict.UpdateRequired(v("0.4.0"), v("0.4.0")),
            versionVerdict(v("0.3.0"), VersionDto("bad", "0.4.0")),
        )
    }
}
