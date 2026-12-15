package de.gebites.app.ui

import de.gebites.app.run.ClaimState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.locationtech.jts.geom.MultiPolygon

/**
 * Whether the map shows the first card ("Run a closed loop..."): only once the runs and the land are loaded and a sync
 * went through this session ([synced], so the claim log is the server's and the card never flashes for a player who
 * has land there, a new phone after a handover included), while the log has never had a claim of mine ([everClaimed]:
 * a player whose land was all taken knows the game), I hold no land (shared land included) and no run waits to upload
 * with land. A run without a loop leaves it: I still have no land.
 */
fun showsWelcome(
    homeReady: Boolean,
    synced: Boolean,
    everClaimed: Boolean,
    myAreaM2: Double,
    pendingLand: List<MultiPolygon>,
): Boolean = homeReady && synced && !everClaimed && myAreaM2 <= 0.0 && pendingLand.all { it.isEmpty }

/** [showsWelcome] for the state the map shows. */
val UiState.showsWelcome: Boolean
    get() = showsWelcome(homeReady, synced, everClaimed, territory.myAreaM2, pendingLand)

/**
 * Whether the map's Import button wears the primary look: I hold no land (shared land included) and no run waits to
 * upload with land, once the runs and the land are loaded and a sync went through this session ([synced]), so it does
 * not flash for a player whose land is on its way. Unlike [showsWelcome] also for a player who lost all their land.
 */
fun importInvites(
    homeReady: Boolean,
    synced: Boolean,
    myAreaM2: Double,
    pendingLand: List<MultiPolygon>,
): Boolean = homeReady && synced && myAreaM2 <= 0.0 && pendingLand.all { it.isEmpty }

/** [importInvites] for the state the map shows. */
val UiState.importInvites: Boolean
    get() = importInvites(homeReady, synced, territory.myAreaM2, pendingLand)

/** Whether the claim log holds a claim of [meId] that was not deleted (a deleted run counts as never run). */
fun everClaimed(
    claims: ClaimState,
    meId: String?,
): Boolean = meId != null && claims.claims.any { it.playerId == meId && it.seq !in claims.retracted }

/**
 * Whether Run asks for notifications first (with a word on why, then Android's question): on the first run, unless
 * the system does not need asking ([needed] false) or it was [decided] before (at a run or after a first import).
 */
fun notificationAskBeforeRun(
    needed: Boolean,
    decided: Boolean,
): Boolean = needed && !decided

/**
 * Whether to ask for notifications now when no run asked before ([notificationAskBeforeRun]), for a player whose
 * first land came from an import: on the map (back from the summary, or opening the app), after a sync went through
 * ([synced]), once land of mine shows there, uploaded or waiting to upload. Not while [busy] (a dialog or notice of
 * its own is open), not when the system does not need asking ([needed] false: allowed already, or an Android without
 * the permission), and never again once [decided] (asked before, whatever the answer).
 */
fun notificationAskDue(
    screen: Screen,
    synced: Boolean,
    myAreaM2: Double,
    pendingLand: List<MultiPolygon>,
    busy: Boolean,
    needed: Boolean,
    decided: Boolean,
): Boolean =
    needed && !decided && !busy && synced && screen == Screen.Map &&
        (myAreaM2 > 0.0 || pendingLand.any { !it.isEmpty })

/** [notificationAskDue] for the state on screen; a join question, a dispute or a land story makes it wait. */
fun UiState.notificationAskDue(
    needed: Boolean,
    decided: Boolean,
    otherDialog: Boolean,
): Boolean =
    notificationAskDue(
        screen,
        synced,
        territory.myAreaM2,
        pendingLand,
        busy = otherDialog || joinPrompt != null || disputeConfirm != null || landStory != null,
        needed = needed,
        decided = decided,
    )

/** Where the notification question before a run is. */
enum class RunAskStep {
    /** Nothing asked: Run goes on. */
    Idle,

    /** Our dialog is open. */
    Asking,

    /** Android's own question is open; its answer starts the run. */
    WaitingForAndroid,
}

/** What the activity does next. */
enum class RunAskAction {
    Nothing,

    /** Go on to the location question and the run. */
    Run,
}

/**
 * The notification question before the first run, as steps: Run opens our dialog when due; Not now decides and runs;
 * Back or a tap outside closes it undecided and does not run; Allow decides and opens Android's question, whose answer
 * runs (when it cannot open, the run goes on at once). Calls out of step (a second tap on Run or Allow, an answer to a
 * question asked elsewhere) do nothing. Kept by the view model, so the step outlives the activity being recreated
 * while Android's question is open. Main thread only.
 */
class RunNotificationAsk(
    private val decided: () -> Boolean,
    private val decide: () -> Unit,
) {
    private val mutableStep = MutableStateFlow(RunAskStep.Idle)
    val step: StateFlow<RunAskStep> = mutableStep.asStateFlow()

    /** Run tapped (past the battery notice); [needed]: Android needs asking. */
    fun run(needed: Boolean): RunAskAction {
        if (mutableStep.value != RunAskStep.Idle) return RunAskAction.Nothing
        if (!notificationAskBeforeRun(needed, decided())) return RunAskAction.Run
        mutableStep.value = RunAskStep.Asking
        return RunAskAction.Nothing
    }

    fun notNow(): RunAskAction {
        if (mutableStep.value != RunAskStep.Asking) return RunAskAction.Nothing
        decide()
        mutableStep.value = RunAskStep.Idle
        return RunAskAction.Run
    }

    /** Back or a tap outside: no answer, no run. */
    fun dismiss() {
        if (mutableStep.value == RunAskStep.Asking) mutableStep.value = RunAskStep.Idle
    }

    /** Allow: [launch] opens Android's question and says whether it could (false: no such screen, or no need). */
    fun allow(launch: () -> Boolean): RunAskAction {
        if (mutableStep.value != RunAskStep.Asking) return RunAskAction.Nothing
        decide()
        // The answer comes back later on the main thread, never inside launch, so waiting is set after it
        if (launch()) {
            mutableStep.value = RunAskStep.WaitingForAndroid
            return RunAskAction.Nothing
        }
        mutableStep.value = RunAskStep.Idle
        return RunAskAction.Run
    }

    /** Android's answer came back (whatever it is): the run goes on if this asked. */
    fun answered(): RunAskAction {
        if (mutableStep.value != RunAskStep.WaitingForAndroid) return RunAskAction.Nothing
        mutableStep.value = RunAskStep.Idle
        return RunAskAction.Run
    }
}
