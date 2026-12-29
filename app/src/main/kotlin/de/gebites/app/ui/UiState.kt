package de.gebites.app.ui

import androidx.compose.runtime.Immutable
import de.gebites.app.account.Identity
import de.gebites.app.imports.ImportSource
import de.gebites.app.run.RecordingState
import de.gebites.app.run.RunMeta
import de.gebites.app.sync.SyncStatus
import de.gebites.app.ui.map.EMPTY_COLLECTION
import de.gebites.app.ui.map.LandmarkRender
import de.gebites.app.ui.map.RunsRender
import de.gebites.app.ui.map.TerritoryRender
import de.gebites.app.whatsnew.WhatsNewEntry
import de.gebites.core.api.LandmarkRefusals
import de.gebites.core.api.PlayerDto
import de.gebites.core.geo.Geo
import de.gebites.core.score.Season
import de.gebites.core.story.AgingStep
import de.gebites.core.version.Verdict
import org.locationtech.jts.geom.MultiPolygon

/** A one-shot notice: on the Map, History and Run screens in their column of notices, on the others in their layout. */
sealed interface UiMessage {
    data object TooShort : UiMessage

    /** A loop closed while recording: it added [m2] (0 inside earlier loops); the run's [count]th. */
    data class LoopClosed(
        val m2: Double,
        val count: Int,
    ) : UiMessage

    data object SaveFailed : UiMessage

    data object StartFailed : UiMessage

    /** A season recap this phone does not hold yet could not be fetched (offline). */
    data object RecapFailed : UiMessage

    /** Something only the server knows (the land's story, the past) was asked for and it did not answer. */
    data object Offline : UiMessage

    /** The server did not take the new colour (offline). */
    data object ColorChangeFailed : UiMessage

    /**
     * Land was taken while the app was open: [takers] players (or groups of a joint run) took [m2] in all; with one
     * taker, [names] are theirs (empty when the player list does not know them yet).
     */
    data class LandTaken(
        val names: List<String>,
        val m2: Double,
        val takers: Int,
    ) : UiMessage

    /** The bell of the player called [name] is on (null: not known): their runs that claim land are told. */
    data class Following(
        val name: String?,
    ) : UiMessage

    /** I follow all other players now. */
    data object FollowingEveryone : UiMessage

    /** The server did not take a change of whom I follow (offline, say). */
    data object FollowFailed : UiMessage

    /** "We didn't run together" went through: both runs count as run alone. */
    data object Disputed : UiMessage

    /** Too late to dispute (24 hours after the link, or its season is final). */
    data object DisputeClosed : UiMessage

    /** The dispute did not go through (offline, not allowed). */
    data object DisputeFailed : UiMessage

    /** "We ran together" was sent. */
    data object JoinSent : UiMessage

    /** A join request was accepted: the runs are shared now. */
    data object JoinAccepted : UiMessage

    data object JoinDeclined : UiMessage

    /** The request was answered or expired meanwhile. */
    data object JoinClosed : UiMessage

    /** Asked already, or the runs cannot be joined (any more). */
    data object JoinNotPossible : UiMessage

    /** Offline, or not allowed (too many open requests). */
    data object JoinFailed : UiMessage

    /** The run is deleted; its land went back. */
    data object RunDeleted : UiMessage

    /** Too late to delete (7 days, or its season is final). */
    data object DeleteClosed : UiMessage

    /** Deleting needs the server: offline, nothing was deleted. */
    data object DeleteOffline : UiMessage

    /** A landmark photo picked could not be read (or no longer may be). */
    data object PhotoUnreadable : UiMessage

    /**
     * A landmark photo change was refused for [code] (a `LandmarkRefusals` code: I no longer hold the landmark, too many
     * today, a picture the server cannot use, one gone meanwhile); [name] is the landmark's (null: not known).
     */
    data class PhotoRefused(
        val name: String?,
        val code: String = LandmarkRefusals.NOT_HOLDER,
    ) : UiMessage

    /** The photo I reacted to was removed meanwhile (rule 47). */
    data object ReactionPhotoGone : UiMessage

    /** The server did not take my reaction to a photo. */
    data object ReactionFailed : UiMessage

    data object DeleteFailed : UiMessage

    /** A run's loop was closed by hand (rule 21): it added [m2]. */
    data class LoopClosedByHand(
        val m2: Double,
    ) : UiMessage

    /** The server found that the line back adds no land (under 0.1 ha). */
    data object CloseNothing : UiMessage

    /** Too late to close (7 days, or its season is final). */
    data object CloseClosed : UiMessage

    /** The run was deleted meanwhile (on another phone): it cannot be closed. */
    data object CloseRunDeleted : UiMessage

    /** Closing needs the server: offline, nothing was closed (nothing is queued). */
    data object CloseOffline : UiMessage

    /** Closing did not go through for another reason. */
    data object CloseFailed : UiMessage

    /** Notifications were refused for good earlier: they are turned on in Android's settings. */
    data object NotificationsOff : UiMessage

    /** The landmark proposal [name] (as the server stored it) went through: it waits for other players' approval. */
    data class LandmarkProposed(
        val name: String,
    ) : UiMessage

    /** Picking a landmark did not open: I have the most pending proposals already. */
    data object LandmarkLimit : UiMessage

    /** My vote was the deciding yes: the landmark is approved and counts from now on. */
    data object LandmarkApproved : UiMessage

    /** My vote was the deciding no: the proposal is rejected. */
    data object LandmarkRejected : UiMessage

    /** The server refused my vote: [code] is `not_pending`, `own_proposal` or `no_landmark`. */
    data class LandmarkVoteRefused(
        val code: String,
    ) : UiMessage

    /** My vote got no answer: it was not sent (nothing is queued). */
    data object LandmarkVoteOffline : UiMessage

    /** My vote did not go through for another reason. */
    data object LandmarkVoteFailed : UiMessage

    /** The land of aging [step] shows on the map: "115 ha → 75 % on Jan 7", so it is clear what is outlined. */
    data class AgingShown(
        val step: AgingStep,
    ) : UiMessage

    /** The Garmin check imported [count] runs, the last [distanceM] long; they upload with the next sync. */
    data class GarminImported(
        val count: Int,
        val distanceM: Double,
    ) : UiMessage

    /** Back from Polar's page: the account is connected. */
    data object PolarConnected : UiMessage

    /** The server imported an activity of [source] asked for by hand, [distanceM] long when known. */
    data class FetchImported(
        val source: ImportSource,
        val distanceM: Double?,
    ) : UiMessage
}

/** Location permission is missing or only approximate; [openSettings] when asking again will not help. */
data class PermissionProblem(
    val openSettings: Boolean,
)

/** The screen on top of the map. */
sealed interface Screen {
    data object Map : Screen

    data object Run : Screen

    data object FirstStart : Screen

    data object Leaderboard : Screen

    /** The map at a past time: a time slider, the land, badges and standings then, and "Back to now". */
    data object History : Screen

    data object Import : Screen

    data object MyRuns : Screen

    /** One run of "My runs" over the map: its track and land, its numbers, and Delete. */
    data class RunDetail(
        val detail: RunDetailUi,
    ) : Screen

    /** Another player's run over the map (opened from a land story): its track and land, and its numbers. */
    data class OtherRunDetail(
        val run: OtherRunUi,
    ) : Screen

    /** My name and colour, this device and help, from my badge. */
    data object You : Screen

    /** The version, licences and map data (from the You screen). */
    data object About : Screen

    /** Garmin and Polar: connecting them and how their checks went (from the Run menu or the Import screen). */
    data object ImportSettings : Screen

    /** My devices (from the You screen): Sign out on another one, and "Add a device". */
    data object Devices : Screen

    /** Whom I follow (from the You screen): everyone, whoever joins, each player. */
    data object Followed : Screen

    /** "How it works": the rules in short and a legend of the map. */
    data object HowItWorks : Screen

    /** What changed for the player: the new entries (from the map's card) or all (from the You screen). */
    data object WhatsNew : Screen

    /** The proposals to vote on, the approved landmarks, my proposals, and how to propose one. */
    data object Landmarks : Screen

    /**
     * A pending proposal on the map, opened from the Landmarks screen: its spot framed under its hollow marker, and a
     * card with its facts and the vote. Close and Back return to the list.
     */
    data object Proposal : Screen

    /**
     * Picking a spot for a new landmark over the map: a pin at the centre, the landmarks with their circles, Cancel and
     * "Place here" (then the sheet with name and icon).
     */
    data object PickLandmark : Screen

    /** The server no longer serves this app: nothing but Download until it is updated. */
    data object UpdateRequired : Screen

    /** The recap of a final season ([UiState.recap]) over the map or the leaderboard. */
    data object Recap : Screen

    data class Summary(
        val summary: RunSummary,
    ) : Screen
}

/** Everything the screens show. */
@Immutable
data class UiState(
    val recording: RecordingState = RecordingState.Idle,
    val runs: List<RunMeta> = emptyList(),
    val message: UiMessage? = null,
    val permissionProblem: PermissionProblem? = null,
    /** The lines of the runs the home map draws (see [mapRuns]), ready for the map. */
    val mapRuns: RunsRender = RunsRender.EMPTY,
    /** The run the home camera frames (see [cameraRun]). */
    val cameraRun: RunMeta? = null,
    /** The runs on the phone are loaded (see [homeReady]). */
    val homeLoaded: Boolean = false,
    val summary: RunSummary? = null,
    /** "Run interrupted" asks before the recording run records on (see [RunSessionController.askOrRecordOn]). */
    val interruptedRun: InterruptedRunUi? = null,
    val territory: TerritoryRender = TerritoryRender.EMPTY,
    /** The approved landmarks for the map, with their holders now. */
    val landmarks: LandmarkRender = LandmarkRender.EMPTY,
    val leaderboardOpen: Boolean = false,
    /** The Run menu is open over the map (see [NavState.runMenu]). */
    val runMenuOpen: Boolean = false,
    /** The You screen, opened from my badge. */
    val youOpen: Boolean = false,
    /** The version, licences and map data, opened from the You screen. */
    val aboutOpen: Boolean = false,
    /** "How it works", from the You screen, the map's header or the map's first card. */
    val howItWorksOpen: Boolean = false,
    /** The section "How it works" opens at; null for the top. */
    val howItWorksAt: HelpTopic? = null,
    /** The What's new list, from the map's card or the You screen; null when closed. */
    val whatsNewOpen: WhatsNewList? = null,
    /** "My runs", opened from the Run menu. */
    val myRunsOpen: Boolean = false,
    /** My devices, opened from the You screen. */
    val devicesOpen: Boolean = false,
    /** Whom I follow, opened from the You screen. */
    val followedOpen: Boolean = false,
    /** The import settings, opened at that section from the Run menu or the Import screen; null when closed. */
    val importSettings: SettingsPlace? = null,
    /** The run detail open (from "My runs"), null when none or its run is gone. */
    val runDetail: RunDetailUi? = null,
    /** The detail of another player's run open (see [RunTarget.Other]), null when none or its run is gone. */
    val otherRun: OtherRunUi? = null,
    val importOpen: Boolean = false,
    val identity: Identity? = null,
    val syncStatus: SyncStatus = SyncStatus.Idle,
    /** A new phone pulls its first claims: nothing of them shows until all are in, so the sync chip says so. */
    val loadingMap: Boolean = false,
    /** Saved runs not yet uploaded. */
    val pendingCount: Int = 0,
    /** Their land, as a preview. */
    val pendingLand: List<MultiPolygon> = emptyList(),
    /** The server's players as of the last sync, for the colour picker. */
    val players: List<PlayerDto> = emptyList(),
    /** "We didn't run together" waits for confirmation. */
    val disputeConfirm: DisputeConfirmUi? = null,
    /** "Close the loop" waits for confirmation (see [CloseLoopController]). */
    val closeConfirm: RunCloseUi? = null,
    /** Incoming open join requests, oldest first. */
    val joinRequests: List<JoinRequestUi> = emptyList(),
    /** What the notifications told, for the map's cards (see [mapNewsOf]). */
    val news: List<MapNews> = emptyList(),
    /** The players I follow (rule 45), null while not known. */
    val follows: FollowsUi? = null,
    /** The request a notification opened: accept or decline it. */
    val joinPrompt: JoinRequestUi? = null,
    /** "Ran with someone?" is open. */
    val joinSheet: JoinSheet? = null,
    /** What to say about this app's version: an update card on the map, or the block (Later already applied). */
    val update: Verdict = Verdict.Ok,
    /** The story of the land tapped on the map, null when none is open. */
    val landStory: LandStoryUi? = null,
    /** The player view (a player's land and runs, over the Map screen), null when none is open. */
    val playerView: PlayerViewUi? = null,
    /** The landmark card (a landmark tapped on the Map screen), null when none is open. */
    val landmarkView: LandmarkUi? = null,
    /** Where the camera goes for the landmark card opened from the Landmarks screen; null leaves it. */
    val landmarkFrame: MapFrame? = null,
    /** The Landmarks screen is open (see [NavState.landmarks]). */
    val landmarksOpen: Boolean = false,
    /** The pending proposal shown on the map from the Landmarks screen, null when none is. */
    val proposalView: ProposalViewUi? = null,
    /** How many landmark proposals need my vote: the badge on the Landmarks button. */
    val landmarkVotes: Int = 0,
    /** Picking a spot for a new landmark, and the sheet after it (see [ProposeUi]). */
    val propose: ProposeUi = ProposeUi(),
    /** My land lost in the last [LOST_WINDOW_MS], as GeoJSON for its dashed outline. */
    val lostJson: String = EMPTY_COLLECTION,
    /** The map in history, null when it shows now. */
    val history: HistoryUi? = null,
    /** There is history to look at (the log has a claim). */
    val historyAvailable: Boolean = false,
    /** The past season the leaderboard opened at (see [NavState.standingsSeason]). */
    val standingsSeason: String? = null,
    /** See [NavState.standingsJump]. */
    val standingsJump: Int = 0,
    /** The recap sheet of a final season open (see [NavState.recap]), null when none is. */
    val recap: SeasonRecapUi? = null,
    /** The season whose recap is open but not there yet: it comes from the server; else null. */
    val recapLoading: Season? = null,
    /** The open recap tells its story first (see [NavState.recapStory]). */
    val recapStory: Boolean = false,
    /** Last month's recap opens by itself on the map (see [RecapController.auto]), null when it does not. */
    val autoRecap: Season? = null,
    /** The new month's card on the map while last month is provisional (see [RecapController.monthStart]). */
    val monthStart: MonthStartUi? = null,
    /** My land that ages within three days, and the card about it. */
    val aging: AgingSoonUi = AgingSoonUi(),
    /** A sync went through since the app started, so the world is the server's (see [showsWelcome]). */
    val synced: Boolean = false,
    /** What changed for the player that this phone has not shown yet: a card on the map (see [WhatsNewList.New]). */
    val whatsNew: List<WhatsNewEntry> = emptyList(),
    /** The world holds a claim of mine (see [everClaimed]). */
    val everClaimed: Boolean = false,
) {
    /** Me, as the standings and badges name me ("You"). */
    val me: OwnerUi get() = OwnerUi(identity?.playerId.orEmpty(), null, identity?.colorIndex ?: 0, isMe = true)

    /** The runs and the land are loaded, so the home camera can decide where to look. */
    val homeReady: Boolean get() = homeLoaded && territory.version > 0

    /**
     * Points, ranks and my land are not known yet, so the map and the standings show placeholders instead of zeros:
     * before the world is loaded from the phone; with claims in it ([historyAvailable]) until the territory and
     * [score] are made from them; and with none while a new phone pulls its first claims ([loadingMap]) or before any
     * sync went through ([synced]; an offline new phone). After a sync that found no claims, 0 is the truth.
     */
    fun scoresLoading(score: ScoreUi): Boolean =
        when {
            territory.version <= 0 -> true
            historyAvailable -> !territory.fromClaims || !score.fromClaims
            else -> loadingMap || !synced
        }

    /**
     * Recording shows the Run screen; else First start until registered; else a pending summary; else "Update
     * required" while the server no longer serves this app; else "How it works"; else a season's recap; else the import settings; else the open
     * Import screen; else a run's detail; else "My runs"; else the What's new list (over the map or the
     * You screen); else my devices, whom I follow or About (over the You screen); else the You screen; else the open
     * leaderboard; else the Landmarks screen (a proposal of it shown on the map first); else history; else picking a
     * spot for a landmark; else the Map. Each
     * closes back to the next one open, so Back from "How it works" opened on the You screen returns there, and Back from a
     * run's detail to "My runs" (or to history, when it was opened from a land story there). A run being recorded
     * comes before the block, and so does its summary: it is saved on the phone and uploads after the update.
     */
    val screen: Screen
        get() =
            when {
                recording is RecordingState.Recording -> Screen.Run
                identity == null -> Screen.FirstStart
                summary != null -> Screen.Summary(summary)
                update is Verdict.UpdateRequired -> Screen.UpdateRequired
                howItWorksOpen -> Screen.HowItWorks
                recap != null || recapLoading != null -> Screen.Recap
                importSettings != null -> Screen.ImportSettings
                importOpen -> Screen.Import
                runDetail != null -> Screen.RunDetail(runDetail)
                otherRun != null -> Screen.OtherRunDetail(otherRun)
                myRunsOpen -> Screen.MyRuns
                whatsNewOpen != null -> Screen.WhatsNew
                youOpen && devicesOpen -> Screen.Devices
                youOpen && followedOpen && follows != null -> Screen.Followed
                youOpen && aboutOpen -> Screen.About
                youOpen -> Screen.You
                leaderboardOpen -> Screen.Leaderboard
                landmarksOpen && proposalView != null -> Screen.Proposal
                landmarksOpen -> Screen.Landmarks
                history != null -> Screen.History
                propose.picking != null -> Screen.PickLandmark
                else -> Screen.Map
            }

    /** The union of the loops closed so far in the recording run. */
    val liveLoops: MultiPolygon get() = (recording as? RecordingState.Recording)?.loopUnion ?: Geo.EMPTY
}
