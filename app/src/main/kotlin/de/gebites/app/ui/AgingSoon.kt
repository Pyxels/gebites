package de.gebites.app.ui

import android.content.SharedPreferences
import androidx.compose.runtime.Immutable
import androidx.core.content.edit
import de.gebites.app.account.Identity
import de.gebites.app.guarded
import de.gebites.app.world.LandMap
import de.gebites.app.world.ServerWorld
import de.gebites.core.api.ScoresDto
import de.gebites.core.geo.LandGeometry
import de.gebites.core.score.Aging
import de.gebites.core.score.MS_PER_MINUTE
import de.gebites.core.story.AGING_SOON_MS
import de.gebites.core.story.AgingStep
import de.gebites.core.story.boundsOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import org.locationtech.jts.geom.MultiPolygon

/** Land of mine that ages within three days: its [step], its [land] on the map, and whether I let it age ([quiet]). */
@Immutable
data class AgingLandUi(
    val step: AgingStep,
    val land: MultiPolygon,
    val quiet: Boolean = false,
) {
    /** What it earns until then, in percent. */
    val percentNow: Int
        get() =
            Aging.STEP_PERCENTS.getOrNull(Aging.STEP_PERCENTS.indexOf(step.percent) - 1)
                ?: Aging.STEP_PERCENTS.last()
}

/**
 * My land about to age (concept, Screens > Map): the line under the map's header, the land's dashed edge and the card
 * behind the line. All of it is off without the reminders ([on]).
 */
@Immutable
data class AgingSoonUi(
    val on: Boolean = true,
    /** The soonest first, land I let age included; empty without the reminders. */
    val lands: List<AgingLandUi> = emptyList(),
    /** The owner set keys of my land, which stays bright under the card. */
    val myKeys: List<String> = emptyList(),
    /** The card is open. */
    val open: Boolean = false,
    /** Where the camera goes while the card is open. */
    val frame: MapFrame? = null,
) {
    /** The land the map tells of. */
    val told: List<AgingLandUi> get() = lands.filterNot { it.quiet }
}

/**
 * The "Aging reminders" switch (on by default) and the land its player lets age, by the minute it ages from: land
 * claimed again has a new one, so it is told of again. In [prefs]; null remembers nothing (tests).
 */
class AgingReminders(
    private val prefs: SharedPreferences? = null,
) {
    private val mutableOn = MutableStateFlow(prefs?.getBoolean(ON, true) ?: true)
    private val mutableQuiet =
        MutableStateFlow(
            prefs
                ?.getStringSet(QUIET, null)
                .orEmpty()
                .mapNotNull { it.toLongOrNull() }
                .toSet(),
        )

    val on: StateFlow<Boolean> = mutableOn.asStateFlow()
    val quiet: StateFlow<Set<Long>> = mutableQuiet.asStateFlow()

    fun toggle() {
        val next = !mutableOn.value
        mutableOn.value = next
        prefs?.edit { putBoolean(ON, next) }
    }

    /** The land of [step] is let age, or told of again; land without a step left is forgotten. */
    fun setQuiet(
        step: AgingStep,
        quiet: Boolean,
        nowMs: Long,
    ) {
        val next = withQuiet(mutableQuiet.value, step, quiet, nowMs)
        mutableQuiet.value = next
        prefs?.edit { putStringSet(QUIET, next.map { it.toString() }.toSet()) }
    }

    private companion object {
        const val ON = "on"
        const val QUIET = "quiet"
    }
}

/** Minutes after its claim land reaches its last step: nothing is told of it from then on. */
private val LAST_STEP_MINUTES = Aging.STEP_PERCENTS.size * Aging.STEP_MINUTES

/** [quiet] with the land of [step] in it or out of it ([on]), without land that has no step left at [nowMs]. */
internal fun withQuiet(
    quiet: Set<Long>,
    step: AgingStep,
    on: Boolean,
    nowMs: Long,
): Set<Long> {
    val rest = (quiet - step.fromMinutes).filter { nowMs / MS_PER_MINUTE - it <= LAST_STEP_MINUTES }.toSet()
    return if (on) rest + step.fromMinutes else rest
}

/** [bounds] (west, south, east, north) with half their size around them, so the map shows where they lie. */
internal fun roomAround(bounds: List<Double>): List<Double> {
    val (west, south, east, north) = bounds
    val x = (east - west) / 2
    val y = (north - south) / 2
    return listOf(west - x, south - y, east + x, north + y)
}

/** My land about to age as of [nowMs] from what the server told ([scores]), none without a player. */
internal fun agingSoonOf(
    scores: ScoresDto?,
    lands: LandMap,
    meId: String?,
    quiet: Set<Long>,
    nowMs: Long,
): AgingSoonUi {
    if (meId == null || scores == null) return AgingSoonUi()
    val told = scores.agingSoon.filter { it.atMs - nowMs in 1..AGING_SOON_MS }
    if (told.isEmpty()) return AgingSoonUi()
    return AgingSoonUi(
        lands =
            told.mapNotNull { dto ->
                val step = agingStepOf(dto) ?: return@mapNotNull null
                AgingLandUi(
                    step,
                    LandGeometry.of(dto.polygons),
                    quiet = step.fromMinutes.isNotEmpty() && quiet.containsAll(step.fromMinutes),
                )
            },
        myKeys = lands.owners.filter { meId in it }.map { it.key },
    )
}

/** What the map tells of my land about to age ([ui]), and the card behind it. */
class AgingSoonController(
    scores: Flow<ScoresDto?>,
    world: Flow<ServerWorld>,
    identity: StateFlow<Identity?>,
    minutes: Flow<Long>,
    private val reminders: AgingReminders,
    private val clock: () -> Long,
) {
    /** The open card and what it frames: the land tapped, else (null) the first the map tells of. */
    private data class Card(
        val at: AgingStep?,
        val frames: Int,
    )

    private val card = MutableStateFlow<Card?>(null)
    private var frames = 0

    private val lands: Flow<AgingSoonUi> =
        combine(
            combine(scores, world.map { it.lands }.distinctUntilChanged { a, b -> a === b }, ::Pair),
            identity,
            minutes,
            reminders.on,
            reminders.quiet,
        ) { (scores, lands), me, now, on, quiet ->
            if (!on) {
                AgingSoonUi(on = false)
            } else {
                guarded("Aging soon", AgingSoonUi()) { agingSoonOf(scores, lands, me?.playerId, quiet, now) }
            }
        }.distinctUntilChanged()
            .flowOn(Dispatchers.Default)

    val ui: Flow<AgingSoonUi> =
        combine(lands, card) { soon, shown ->
            // Aged by now, claimed again, or the reminders switched off: the card is gone for good
            if (shown != null && soon.lands.isEmpty()) card.compareAndSet(shown, null)
            if (shown == null || soon.lands.isEmpty()) {
                soon
            } else {
                soon.copy(open = true, frame = shown.frameIn(soon))
            }
        }.distinctUntilChanged()

    private fun Card.frameIn(soon: AgingSoonUi): MapFrame? {
        val land =
            soon.lands.firstOrNull { it.step.fromMinutes == at?.fromMinutes } ?: soon.told.firstOrNull()
                ?: soon.lands[0]
        return boundsOf(listOf(land.land))?.let { MapFrame("aging-soon:$frames", roomAround(it)) }
    }

    /** The line tapped: the card, and the map at the first land it tells of. */
    fun open() {
        card.value = Card(null, ++frames)
    }

    /** Land on the card tapped: the map goes there. */
    fun show(land: AgingLandUi) {
        card.update { it?.let { Card(land.step, ++frames) } }
    }

    val isOpen: Boolean get() = card.value != null

    fun close() {
        card.value = null
    }

    fun letAge(
        land: AgingLandUi,
        quiet: Boolean,
    ) = reminders.setQuiet(land.step, quiet, clock())

    fun toggleReminders() = reminders.toggle()
}
