package de.gebites.app.update

import de.gebites.core.version.AppVersion
import de.gebites.core.version.Verdict
import kotlin.test.Test
import kotlin.test.assertEquals

class UpdateNoticeTest {
    private val v040 = AppVersion(0, 4, 0)
    private val available = Verdict.UpdateAvailable(v040)

    @Test
    fun laterHidesThatVersionUntilANewerOne() {
        assertEquals(available, visibleVerdict(available, null))
        assertEquals(Verdict.Ok, visibleVerdict(available, "0.4.0"))
        // Dismissed a newer one before (the server went back): still nothing
        assertEquals(Verdict.Ok, visibleVerdict(available, "0.5.0"))
        assertEquals(available, visibleVerdict(available, "0.3.9"))
        // An unreadable memo forgets the dismissal
        assertEquals(available, visibleVerdict(available, "junk"))
    }

    @Test
    fun aRequiredUpdateAlwaysShows() {
        val required = Verdict.UpdateRequired(v040, v040)
        assertEquals(required, visibleVerdict(required, "0.4.0"))
        assertEquals(Verdict.Ok, visibleVerdict(Verdict.Ok, "0.4.0"))
    }
}
