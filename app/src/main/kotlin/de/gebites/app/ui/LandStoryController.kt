package de.gebites.app.ui

import de.gebites.app.guarded
import de.gebites.app.world.Fetched
import de.gebites.app.world.ServerViews
import de.gebites.app.world.ServerWorld
import de.gebites.app.world.orNull
import de.gebites.core.RunInfo
import de.gebites.core.api.LandStoryDto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.transformLatest
import org.locationtech.jts.geom.MultiPolygon

/** What the land story takes from history and the runs waiting: see [LandStoryController.story]. */
private data class StorySources(
    val runs: List<RunInfo>,
    val pending: List<Pair<RunInfo, MultiPolygon>>,
    val historyShown: Boolean,
    val historyAt: Long,
)

/** A tapped point on the map. */
private data class LngLat(
    val lon: Double,
    val lat: Double,
)

/** What the server is asked: the story of [tap], in history up to claim [seq]. */
private data class StoryQuestion(
    val tap: LngLat,
    val seq: Long?,
)

/** What came of [asked]: the story [told] (null: nobody holds the point), or [failed] without an answer. */
private class StoryAnswer(
    val asked: StoryQuestion,
    val told: LandStoryDto?,
    val failed: Boolean = false,
) {
    /** The missing answer was dealt with: it is no news later on. */
    @Volatile
    var seen = false
}

/**
 * The story of the land tapped on the map ([story]): who held it since when, now or (while history shows) at the time
 * shown. The server tells it ([views]). The tap is kept while a run detail opened from the story shows.
 */
class LandStoryController(
    private val world: StateFlow<ServerWorld>,
    owners: StateFlow<Owners>,
    runs: StateFlow<List<RunInfo>>,
    pendingClaims: Flow<List<Pair<RunInfo, MultiPolygon>>>,
    historyFrame: StateFlow<HistoryFrame?>,
    historyShown: StateFlow<Boolean>,
    private val views: ServerViews,
    /** The time history shows (its land story tells no next aging step before it). */
    historyAt: StateFlow<Long> = MutableStateFlow(0L),
    /** The story could not be asked for: said on the map. */
    private val onOffline: () -> Unit = {},
    /** Taps count only on the Map and History screens (taps can reach the map under other screens). */
    private val canTap: () -> Boolean,
) {
    private val tapped = MutableStateFlow<LngLat?>(null)

    /**
     * A tap on the map at ([lon], [lat]): on the Map screen it opens the story of the land there; when nobody holds
     * it the story resolves to none and closes. Elsewhere it is ignored.
     */
    fun tap(
        lon: Double,
        lat: Double,
    ) {
        if (!canTap()) return
        tapped.value = LngLat(lon, lat)
    }

    /** A tap is kept (its story may still resolve to none and close). */
    val isOpen: Boolean get() = tapped.value != null

    /** Closes the land story; also on the way to any screen but a run detail opened from it. */
    fun close() {
        tapped.value = null
    }

    /** The last [answer], for a new collection too (the app comes back with the story open). */
    @Volatile
    private var last: StoryAnswer? = null

    /**
     * The server's answer for the point tapped, asked for again when the land changes or history shows another claim;
     * the one before stays until then, and when a later question about the point gets no answer. Null at once while
     * the first is on its way: the rest of the screen never waits for the server.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val answer: Flow<StoryAnswer?> =
        combine(
            tapped,
            world.distinctUntilChanged { a, b -> a.lands === b.lands && a.lastSeq == b.lastSeq },
            historyFrame,
            historyShown,
        ) { tap, state, frame, open ->
            // In history the story goes up to the claim shown
            tap?.let { StoryQuestion(it, if (open) frame?.seq else null) to state.takeUnless { open } }
        }.distinctUntilChanged()
            .transformLatest { question ->
                val asked = question?.first
                if (asked == null) {
                    last = null
                    emit(null)
                    return@transformLatest
                }
                emit(last)
                val told = views.landStory(asked.tap.lon, asked.tap.lat, asked.seq)
                val held = last
                if (told is Fetched.Failed && held?.asked == asked && !held.failed) return@transformLatest
                last = StoryAnswer(asked, told.orNull(), told is Fetched.Failed)
                emit(last)
            }

    /**
     * The story of the land tapped, as it stands: null when none is tapped, nobody holds it now or the server did not
     * answer (then a message says so). Then the tap is forgotten too, so the card never shows up later on its own.
     */
    val story: Flow<LandStoryUi?> =
        combine(
            tapped,
            answer,
            world,
            owners,
            combine(runs, pendingClaims, historyShown, historyAt, ::StorySources),
        ) { tap, answer, state, owners, sources ->
            if (tap == null) return@combine null
            val mine = answer?.takeIf { it.asked.tap == tap }
            if (!sources.historyShown) {
                // My run waiting to upload covers the point: what the phone knows shows at once
                guarded("Land story", null) {
                    pendingStory(mine?.told, owners, sources.pending, tap.lon, tap.lat)
                }?.let { story ->
                    mine?.seen = true
                    return@combine story
                }
            }
            if (answer == null) return@combine null
            // The story of the point tapped before stays until the new one's is there
            val at = answer.asked.tap
            val story =
                guarded("Land story", null) {
                    val told = answer.told
                    told
                        ?.let { landStoryUi(it, state, sources.runs, owners) }
                        ?.let { if (sources.historyShown) it.copy(shownMs = sources.historyAt) else it }
                }
            if (story == null && tapped.compareAndSet(at, null) && answer.failed && !answer.seen) onOffline()
            story
        }.distinctUntilChanged()
            .flowOn(Dispatchers.Default)
}
