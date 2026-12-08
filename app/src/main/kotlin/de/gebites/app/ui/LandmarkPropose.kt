package de.gebites.app.ui

import androidx.compose.runtime.Immutable
import de.gebites.app.ui.map.EMPTY_COLLECTION
import de.gebites.app.ui.map.LandmarkRender
import de.gebites.app.ui.map.pickCirclesJson
import de.gebites.core.api.LandmarkDto
import de.gebites.core.api.LandmarkRefusals
import de.gebites.core.api.LandmarkState
import de.gebites.core.landmark.Landmarks

/** Why the spot under the picking pin cannot hold a new landmark (see [spotRefusal]). */
sealed interface SpotRefusal {
    /**
     * Within [Landmarks.MIN_DISTANCE_M] of the landmark or pending proposal [name], or of my own proposal [name] that
     * expired lately ([expired]).
     */
    data class TooClose(
        val name: String,
        val expired: Boolean,
    ) : SpotRefusal

    /** I have [Landmarks.MAX_PENDING] pending proposals already. */
    data object TooMany : SpotRefusal

    /** Not a position the game can use. */
    data object BadPosition : SpotRefusal
}

/**
 * Why [me] cannot propose a landmark at ([lon], [lat]) at [nowMs], given the [landmarks] of the last sync: the core's
 * rule the server applies ([Landmarks.placeRefusal]), with the name of the landmark in the way. Null when the spot is
 * allowed.
 */
fun spotRefusal(
    lon: Double,
    lat: Double,
    me: String,
    landmarks: List<LandmarkDto>,
    nowMs: Long,
): SpotRefusal? =
    when (Landmarks.placeRefusal(lon, lat, me, landmarks, nowMs)) {
        null -> {
            null
        }

        LandmarkRefusals.TOO_MANY_PENDING -> {
            SpotRefusal.TooMany
        }

        LandmarkRefusals.TOO_CLOSE -> {
            val blocker = Landmarks.blocker(lon, lat, me, landmarks, nowMs)
            SpotRefusal.TooClose(
                blocker?.name.orEmpty(),
                blocker != null && Landmarks.stateAt(blocker, nowMs) == LandmarkState.EXPIRED,
            )
        }

        else -> {
            SpotRefusal.BadPosition
        }
    }

/** A camera move picking mode asks the map for: centred on ([lon], [lat]); each request has its own [key]. */
@Immutable
data class PickTarget(
    val key: Long,
    val lon: Double,
    val lat: Double,
)

/**
 * What the map draws in picking mode: the [landmarks] (the approved ones as at home, the pending proposals as hollow
 * markers) and a faint circle of [Landmarks.MIN_DISTANCE_M] around each marker ([circlesJson]).
 */
@Immutable
data class PickRender(
    val landmarks: LandmarkRender,
    val circlesJson: String,
) {
    companion object {
        val EMPTY = PickRender(LandmarkRender.EMPTY, EMPTY_COLLECTION)

        /**
         * The render of the [approved] landmarks as the map shows them and the pending proposals of [landmarks] at
         * [nowMs]. The circles go only around a marker drawn: a landmark approved since the claim log's last replay
         * has no marker yet, so no circle either (the pin still names it when it is in the way).
         */
        fun of(
            approved: List<LandmarkUi>,
            landmarks: List<LandmarkDto>,
            nowMs: Long,
        ): PickRender {
            val pending = landmarks.filter { Landmarks.stateAt(it, nowMs) == LandmarkState.PENDING }
            val shown = approved.mapTo(HashSet()) { it.id }
            val circled =
                landmarks.filter {
                    when (Landmarks.stateAt(it, nowMs)) {
                        LandmarkState.PENDING -> true
                        LandmarkState.APPROVED -> it.id in shown
                        else -> false
                    }
                }
            return PickRender(
                LandmarkRender.of(approved, pending),
                pickCirclesJson(circled.map { it.lon to it.lat }, Landmarks.MIN_DISTANCE_M),
            )
        }
    }
}

/**
 * Picking mode: a fixed pin at the centre of the map, which moves under it. The pin stands on ([lon], [lat]), null
 * until the map tells its centre; [refusal] says why the spot is not allowed (null: it is), and [settled] whether the
 * map came to rest there (a screen reader hears the reason only then). [target] is where the camera goes (the spot
 * long pressed, my location) until the map applied it, [render] what the map draws; a new [read] asks the map for its
 * centre again (after the sheet closed).
 */
@Immutable
data class PickingUi(
    val lon: Double?,
    val lat: Double?,
    val refusal: SpotRefusal?,
    val target: PickTarget?,
    val render: PickRender,
    val settled: Boolean = false,
    val read: Int = 0,
) {
    /** "Place here" is possible: the spot is known and allowed. */
    val allowed: Boolean get() = lon != null && lat != null && refusal == null
}

/** Why a proposal sent from the sheet did not go through. */
sealed interface ProposeError {
    /** The server refused it: [code] is one of [LandmarkRefusals]. */
    data class Refused(
        val code: String,
    ) : ProposeError

    /** No answer: nothing was sent, try again. */
    data object Offline : ProposeError

    data object Failed : ProposeError
}

/**
 * The sheet of a new landmark at ([lon], [lat]): its [name] as typed and its [icon] (one of `LandmarkIcons`, null
 * until chosen). [id] is the proposal's UUID, made once when the sheet opens, so sending again after no answer is the
 * same proposal to the server. [sending] while the call is out; [error] after one failed. [locked] after a try without
 * answer: it may have arrived, so the name and icon stay as sent and only Retry or Cancel remain.
 */
@Immutable
data class ProposeSheetUi(
    val id: String,
    val lon: Double,
    val lat: Double,
    val name: String = "",
    val icon: String? = null,
    val sending: Boolean = false,
    val error: ProposeError? = null,
    val locked: Boolean = false,
) {
    /** The name as it would be stored (cleaned like the server does), null when it is not a valid name. */
    val cleanName: String? get() = Landmarks.normalizeName(name)

    /** Something typed that is not a valid name (an empty field is just not done yet). */
    val nameInvalid: Boolean get() = name.isNotBlank() && cleanName == null

    val canPropose: Boolean get() = !sending && cleanName != null && icon != null
}

/** Picking mode and the sheet after it; both null while neither is open. */
@Immutable
data class ProposeUi(
    val picking: PickingUi? = null,
    val sheet: ProposeSheetUi? = null,
)

/** The most characters the name field takes: room to type over the limit and see it, but no endless paste. */
const val NAME_FIELD_MAX_CHARS = 4 * Landmarks.MAX_NAME_CHARS
