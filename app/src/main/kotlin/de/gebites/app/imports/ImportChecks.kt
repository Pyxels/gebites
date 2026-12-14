package de.gebites.app.imports

import de.gebites.core.RecordedRun
import de.gebites.core.RunInfo
import de.gebites.core.imports.RunChecks

/** Something an import asks about before it saves the run; the player may import anyway. */
sealed interface ImportWarning {
    /** Faster than running: maybe a ride. [kmh] is the median moving speed, rounded. */
    data class Fast(
        val kmh: Int,
    ) : ImportWarning

    /** A run of mine on this phone, started at [startedAtMs], covers the same time: maybe the same run twice. */
    data class Duplicate(
        val startedAtMs: Long,
    ) : ImportWarning

    /** The player deleted the run of this file, session or activity: imported again, it is a new run. */
    data object DeletedBefore : ImportWarning
}

/** The checks before an import is saved (all pure; the rules themselves are [RunChecks], shared with the server). */
object ImportChecks {
    /**
     * The questions an import made by hand (a GPX file, a Health Connect session) asks before [run] is saved, given
     * the runs on this phone ([mine]): fast first, then duplicate. The duplicate rule is the wide one
     * ([RunChecks.overlappingRun]): asking once too often costs a tap.
     */
    fun warnings(
        run: RecordedRun,
        mine: List<RunInfo>,
    ): List<ImportWarning> =
        listOfNotNull(
            RunChecks.fastKmh(run)?.let { ImportWarning.Fast(it) },
            RunChecks.overlappingRun(run, mine)?.let { ImportWarning.Duplicate(it.startedAtMs) },
        )

    /**
     * The reasons the automatic import (the Garmin check) does not save [run] by itself, given the runs on this phone
     * ([mine]): fast first, then duplicate. Nobody is there to answer a question, so the duplicate rule is the narrow
     * one ([RunChecks.coveringRun]): a skip can lose the run's land, the same run twice in My runs loses nothing.
     */
    fun skipReasons(
        run: RecordedRun,
        mine: List<RunInfo>,
    ): List<ImportWarning> =
        listOfNotNull(
            RunChecks.fastKmh(run)?.let { ImportWarning.Fast(it) },
            RunChecks.coveringRun(run, mine)?.let { ImportWarning.Duplicate(it.startedAtMs) },
        )
}
