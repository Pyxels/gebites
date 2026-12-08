package de.gebites.app.ui

import de.gebites.app.account.Identity
import de.gebites.app.sync.ProposeOutcome
import de.gebites.app.sync.SyncData
import de.gebites.core.api.LandmarkProposal
import de.gebites.core.api.LandmarkRefusals
import de.gebites.core.landmark.Landmarks
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

/** Sending a landmark proposal (the sync engine's). */
fun interface LandmarkServer {
    suspend fun propose(p: LandmarkProposal): ProposeOutcome
}

/**
 * Proposing a landmark: picking mode ([ProposeUi.picking]), a pin fixed at the centre of the map that moves under it,
 * then the sheet with the name and the icon ([ProposeUi.sheet]). A long press on the Map screen with no card open
 * starts it there ([longPress]), "Propose a landmark" on a landmark's card where the map is ([openHere]); with
 * [Landmarks.MAX_PENDING] pending proposals already a message says so instead. The pin tells whether the spot is
 * allowed by the rule the server applies ([spotRefusal]). Picking closes the land story, the player view and the
 * landmark card; Back closes the sheet, then picking. The map tells the pin's spot on camera idle and at most every
 * 150 ms while it moves; the refusal and the map's render are worked out off the main thread, the render only while
 * picking (anew each minute, so an expired proposal loses its circle). Main thread only.
 */
class LandmarkProposeController(
    private val scope: CoroutineScope,
    private val syncData: StateFlow<SyncData>,
    /** The approved landmarks as the map shows them now. */
    approved: StateFlow<List<LandmarkUi>>,
    private val identity: StateFlow<Identity?>,
    private val clock: () -> Long,
    private val server: LandmarkServer,
    private val messages: MessageController,
    /** Picking starts only on the Map screen (never while recording, nor under another screen). */
    private val canPick: () -> Boolean,
    private val land: LandStoryController,
    private val player: PlayerViewController,
    private val landmark: LandmarkViewController,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {
    /**
     * The pin's spot (null until the map tells it), whether the map stood still there ([settled]), the camera move
     * asked for (until the map applied it) and [read], raised when the map should tell its centre again.
     */
    private data class Pick(
        val lon: Double?,
        val lat: Double?,
        val target: PickTarget?,
        val settled: Boolean = false,
        val read: Int = 0,
    )

    private val pick = MutableStateFlow<Pick?>(null)
    private val sheet = MutableStateFlow<ProposeSheetUi?>(null)
    private var targets = 0L

    /** A long press on the map at ([lon], [lat]): picking mode centred there, unless a card is open. */
    fun longPress(
        lon: Double,
        lat: Double,
    ) {
        if (land.isOpen || player.isOpen || landmark.isOpen) return
        start(lon, lat)
    }

    /** "Propose a landmark": picking mode where the map is now (the open card closes). */
    fun openHere() {
        start(null, null)
    }

    /**
     * Propose on the Landmarks screen, which closes to the map when this is true: picking mode where the map is. The
     * screen check of [openHere] does not apply (the screen is still on top); with the most pending proposals already
     * a message says so and this is false.
     */
    fun openFromList(): Boolean = start(null, null, fromList = true)

    /** Picking mode at ([lon], [lat]), or where the map is; true when it started. */
    private fun start(
        lon: Double?,
        lat: Double?,
        fromList: Boolean = false,
    ): Boolean {
        if ((!fromList && !canPick()) || pick.value != null) return false
        val me = identity.value?.playerId ?: return false
        if (Landmarks.pendingOf(me, syncData.value.landmarks, clock()) >= Landmarks.MAX_PENDING) {
            messages.show(UiMessage.LandmarkLimit, LAND_MESSAGE_MS)
            return false
        }
        land.close()
        player.close()
        landmark.close()
        sheet.value = null
        pick.value = Pick(lon, lat, if (lon != null && lat != null) PickTarget(++targets, lon, lat) else null)
        return true
    }

    val isPicking: Boolean get() = pick.value != null

    /**
     * The map's centre moved to ([lon], [lat]): the pin stands there; [settled] when the camera came to rest. Not
     * while the sheet is open (its spot is set).
     */
    fun moved(
        lon: Double,
        lat: Double,
        settled: Boolean = true,
    ) {
        if (sheet.value != null) return
        pick.update { it?.copy(lon = lon, lat = lat, settled = settled) }
    }

    /** "My location": the map moves to ([lon], [lat]). */
    fun centreOn(
        lon: Double,
        lat: Double,
    ) {
        pick.update { it?.copy(target = PickTarget(++targets, lon, lat)) }
    }

    /** The map went to the target [key]: it is done, so a new map view does not go there again. */
    fun targetApplied(key: Long) {
        pick.update { if (it?.target?.key == key) it.copy(target = null) else it }
    }

    /** Cancel, Back and leaving for another screen: picking and its sheet close. */
    fun cancel() {
        pick.value = null
        sheet.value = null
    }

    /** Back: the sheet closes first, then picking. */
    fun back() {
        val s = sheet.value
        if (s == null) cancel() else closeSheet()
    }

    /** The refusal of the pin's spot now; null when it is allowed. */
    private fun refusalAt(p: Pick): SpotRefusal? {
        val lon = p.lon ?: return SpotRefusal.BadPosition
        val lat = p.lat ?: return SpotRefusal.BadPosition
        val me = identity.value?.playerId ?: return SpotRefusal.BadPosition
        return spotRefusal(lon, lat, me, syncData.value.landmarks, clock())
    }

    /** "Place here": the sheet opens for the pin's spot, with a new proposal id; nothing while the spot is refused. */
    fun place() {
        val p = pick.value ?: return
        if (sheet.value != null || refusalAt(p) != null) return
        sheet.value = ProposeSheetUi(newId(), checkNotNull(p.lon), checkNotNull(p.lat))
    }

    /**
     * Cancel on the sheet (or swiped away), also while it is sending: back to picking, and the map tells its centre
     * anew. A proposal in flight goes on: its id is fixed, so a later sync brings it if the server took it.
     */
    fun closeSheet() {
        if (sheet.value == null) return
        sheet.value = null
        pick.update { it?.copy(lon = null, lat = null, settled = false, read = it.read + 1) }
    }

    /** The name typed; not once an unanswered try locked the sheet. */
    fun setName(name: String) {
        sheet.update { s ->
            if (s == null || s.locked) {
                s
            } else {
                s.copy(name = name.take(NAME_FIELD_MAX_CHARS), error = s.error.takeUnless { it.isNameRefusal() })
            }
        }
    }

    /** The icon chosen; not once an unanswered try locked the sheet. */
    fun setIcon(icon: String) {
        sheet.update { if (it == null || it.locked) it else it.copy(icon = icon) }
    }

    /**
     * Propose (Retry after no answer): sends the sheet's proposal with its id (the same on every try, so a retry is
     * the same proposal). Taken: the sheet and picking close and a message names the landmark as the server stored
     * it. Refused or failed: the sheet stays with the reason. No answer: the proposal may have arrived, so the name
     * and the icon lock and only Retry or Cancel remain. Nothing is queued.
     */
    fun propose() {
        val s = sheet.value ?: return
        if (!s.canPropose) return
        val proposal = LandmarkProposal(s.id, checkNotNull(s.cleanName), checkNotNull(s.icon), s.lon, s.lat)
        sheet.value = s.copy(sending = true, error = null)
        scope.launch {
            val outcome = server.propose(proposal)
            if (outcome is ProposeOutcome.Ok) {
                // Cancelled while waiting: picking stays as it is now
                if (sheet.value?.id == s.id) cancel()
                messages.show(UiMessage.LandmarkProposed(outcome.landmark.name), LAND_MESSAGE_MS)
                return@launch
            }
            val error =
                when (outcome) {
                    is ProposeOutcome.Refused -> ProposeError.Refused(outcome.code)
                    ProposeOutcome.Offline -> ProposeError.Offline
                    else -> ProposeError.Failed
                }
            // Another player's proposal has this id (next to impossible): the next try gets a new one
            val conflict = (outcome as? ProposeOutcome.Refused)?.code == LandmarkRefusals.LANDMARK_CONFLICT
            sheet.update {
                when {
                    it?.id != s.id -> it
                    conflict -> it.copy(id = newId(), sending = false, error = error)
                    else -> it.copy(sending = false, error = error, locked = it.locked || error == ProposeError.Offline)
                }
            }
        }
    }

    /**
     * The map's picking render, only while picking: anew with the landmarks, and each minute with the clock (an
     * expired proposal loses its circle); never with each move of the map.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val render: Flow<PickRender?> =
        pick
            .map { it != null }
            .distinctUntilChanged()
            .flatMapLatest { picking ->
                if (!picking) {
                    flowOf(null)
                } else {
                    combine(
                        syncData.map { it.landmarks }.distinctUntilChanged(),
                        approved,
                        minuteTicks(clock),
                    ) { landmarks, shown, now -> PickRender.of(shown, landmarks, now) }
                }
            }.distinctUntilChanged()

    val ui: Flow<ProposeUi> =
        combine(pick, sheet, render, syncData, identity) { p, s, r, _, _ ->
            ProposeUi(
                p?.let {
                    PickingUi(it.lon, it.lat, refusalAt(it), it.target, r ?: PickRender.EMPTY, it.settled, it.read)
                },
                s,
            )
        }.distinctUntilChanged()
            .flowOn(Dispatchers.Default)
}

/** A refusal the name causes: it goes as soon as the name changes. */
private fun ProposeError?.isNameRefusal(): Boolean = (this as? ProposeError.Refused)?.code == LandmarkRefusals.BAD_NAME
