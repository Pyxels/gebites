package de.gebites.core.api

import kotlinx.serialization.Serializable

/*
 * The stories the phone tells from its replay of the log (land story, player view, run detail, history, the
 * leaderboard graph), worked out by the server for a client that does not replay it (the web app), with the same
 * code (core's `story` package). Coordinates as in `ViewDto.kt`: [lon, lat] pairs rounded to 6 decimals, a polygon
 * its rings (the outer ring first), each closed. Players are their ids; `GET /api/v1/players` names them. Every answer
 * carries an `ETag`; a request with a matching `If-None-Match` gets `304` without a body.
 */

/** An earlier holder of tapped land: [owners] (player ids, sorted) from [fromMs] until [untilMs]. */
@Serializable
data class StoryHolderDto(
    val owners: List<String>,
    val fromMs: Long,
    val untilMs: Long,
)

/**
 * `GET /api/v1/view/land-story?lon=&lat=` (and `&seq=` for the history: the story up to that claim): what tapping
 * land shows; `204` without a body when nobody holds the point. Its [owners] (player ids, sorted) hold it since
 * [sinceMs]; the run that took it is [runId] of [claimer] (claim [claimSeq], null with [runId] when the log lacks it),
 * [claimM2] its land ("Open run" opens `GET /api/v1/view/runs/{runId}`), [closedByHand] when that land came from
 * closing a run's loop by hand (rule 21: "Loop closed by hand"). [previous] are the earlier holders, newest first, at
 * most five, and [moreEarlier] how many more there were; holdings of under 10 minutes that only became a joint
 * holding are left out (folded into the next). [outline] is the part of that run's land the holders still hold,
 * around the point.
 *
 * What the land earns (absent from an older server): it ages from the claim of the piece the point lies in (rule 30),
 * earning [agingPercent] since [agingSinceMs] and [nextAgingPercent] from [nextAgingAtMs] ("Aging: 75 % since Jan 6 ·
 * 50 % from Feb 5"; the next pair null at the floor of 10 %), now or, in history, as of the minute that claim shows
 * from. [groupBonusPercent] is its group bonus with [runners] co-owners (rule 31; 0 and 1 for solo land), and the
 * claim that took it paid [stealPoints] (rule 32) for land taken from [stealFrom] (player ids, most first).
 */
@Serializable
data class LandStoryDto(
    val owners: List<String>,
    val sinceMs: Long,
    val claimer: String,
    val runId: String? = null,
    val claimSeq: Long? = null,
    /** Null when the claim's effect is not known (the amount is then not shown). */
    val claimM2: Double? = null,
    val closedByHand: Boolean = false,
    val previous: List<StoryHolderDto>,
    val moreEarlier: Int = 0,
    val outline: List<List<List<List<Double>>>>,
    val agingPercent: Int? = null,
    val agingSinceMs: Long? = null,
    val nextAgingPercent: Int? = null,
    val nextAgingAtMs: Long? = null,
    val groupBonusPercent: Int = 0,
    val runners: Int = 1,
    val stealPoints: Double = 0.0,
    val stealFrom: List<String> = emptyList(),
)

/** The kinds of a [PlayerEntryDto]. */
object PlayerEntryKind {
    /** A run of the player that claimed land (or the land its loop closed by hand added). */
    const val RUN = "run"

    /** A run of others that took land from the player. */
    const val LOSS = "loss"
}

/**
 * A row of the player view, by claim [seq] (the row's key), accepted at [atMs], of [kind] ([PlayerEntryKind]).
 *
 * A run ([PlayerEntryKind.RUN]): the player's run [runId] claimed [m2], took land from [takenFrom] (player ids, most
 * first; "from you"), and shares it with [sharedWith] (player ids, sorted) when run together; [closedByHand] for the
 * row of the land its loop closed by hand added (its own row, with its own time and land).
 *
 * A loss ([PlayerEntryKind.LOSS]): the run [runId] of [takers] (player ids, sorted; a run run together counts once, at
 * its first claim) took [m2] from the player ("−0.80 ha") with its claims [claimSeqs]; never under 100 m², never a run
 * the player is part of.
 */
@Serializable
data class PlayerEntryDto(
    val kind: String,
    val seq: Long,
    val atMs: Long,
    val runId: String,
    val m2: Double,
    val takenFrom: List<String> = emptyList(),
    val sharedWith: List<String> = emptyList(),
    val closedByHand: Boolean = false,
    val takers: List<String> = emptyList(),
    val claimSeqs: List<Long> = emptyList(),
)

/**
 * The run whose track the player view draws for the selected row (the run itself, or for a loss the taking run): run
 * [runId] of [playerId], [closed] when its loop was closed by hand (the line back dashed). Its track is
 * `GET /api/v1/runs/{runId}/track`.
 */
@Serializable
data class StoryTrackDto(
    val runId: String,
    val playerId: String,
    val closed: Boolean,
)

/**
 * `GET /api/v1/view/player/{id}` (and `?selected=<seq>` for a row tapped): the player view. The badge's [playerId]
 * with [name] and [colorIndex]; this season's [rank] (null without a row), points ([points], and [shownTenths] as
 * shown) and land ([heldM2], shared land included; [bonusM2] the landmark bonus). [land] are the owner sets (player
 * ids, sorted) of their land now, which stays bright while other land dims. [entries] are their runs that claimed land
 * and the runs of others that took land from them, newest first (deleted runs left out).
 *
 * [selectedSeq] is the row selected (null when `selected` names none): for a run [focus] is all the land it claimed
 * (with its closing by hand, even where others took it since: drawn in pastel while all other land dims), for a loss
 * [selection] the land it took from the player (outlined, their land staying bright). [frame] is what the camera
 * frames, as [west, south, east, north]: the selected row's land, else all the player's land; null for none.
 * [track] names the run whose track shows for the selected row. 404 `no_player` for an unknown player.
 */
@Serializable
data class PlayerViewDto(
    val playerId: String,
    val name: String,
    val colorIndex: Int,
    val rank: Int? = null,
    val points: Long = 0,
    val shownTenths: Long = 0,
    val heldM2: Double,
    val bonusM2: Double = 0.0,
    val land: List<List<String>>,
    val entries: List<PlayerEntryDto>,
    val selectedSeq: Long? = null,
    val selection: List<List<List<List<Double>>>> = emptyList(),
    val focus: List<List<List<List<Double>>>> = emptyList(),
    val frame: List<Double>? = null,
    val track: StoryTrackDto? = null,
)

/** Land of [playerId]: [m2] of it, as a run's "from whom" lists it (most first). */
@Serializable
data class PlayerAreaDto(
    val playerId: String,
    val m2: Double,
)

/**
 * "We didn't run together": `POST /api/v1/links/void` with [seq] voids that link; it leaves [partners] (player ids)
 * and, when that is one runner, [keeper] keeps the land the runs have in common then. Possible while [disputable],
 * until [untilMs].
 */
@Serializable
data class DisputeDto(
    val seq: Long,
    val partners: List<String>,
    val keeper: String? = null,
    val disputable: Boolean,
    val untilMs: Long? = null,
)

/**
 * A run whose loop was closed by hand (rule 21): the line back [line] (two [lon, lat] points, from the run's last
 * point back to its start, drawn dashed), [lineM] long (null when the track is not there), added [addedM2] (its
 * closing claim [seq]) and [loops] to the run's loop count (0 when it only closed small ones beside others).
 */
@Serializable
data class ClosedByHandDto(
    val seq: Long,
    val addedM2: Double,
    val lineM: Double? = null,
    val line: List<List<Double>> = emptyList(),
    val loops: Int = 0,
)

/**
 * "Close the loop" on my run (rule 21), as the phone works it out: [possible] when `POST /api/v1/runs/{id}/close`
 * would add land now, else [refusal] says why not ([CloseRefusals.CLOSE_CLOSED]: its window is over;
 * [CloseRefusals.NOTHING_TO_CLOSE]: it ends at its start, or the line back adds under 0.1 ha). The straight [line]
 * back ([lon, lat] from its last point to where the line goes) is [lineM] long and adds [addedM2]; [toRunStart] is
 * false when it goes to where its last part began (after a pause that resumed away, rule 2). [untilMs]: the end of
 * its window.
 */
@Serializable
data class CloseOfferDto(
    val possible: Boolean,
    val refusal: String? = null,
    val lineM: Double = 0.0,
    val addedM2: Double = 0.0,
    val line: List<List<Double>> = emptyList(),
    val toRunStart: Boolean = true,
    val untilMs: Long? = null,
)

/** A run of [playerId] (claim [seq], accepted at [atMs]) that may have been run together with mine: [overlapM2]. */
@Serializable
data class JoinCandidateDto(
    val seq: Long,
    val playerId: String,
    val atMs: Long,
    val overlapM2: Double,
)

/**
 * "Ran with someone?" for my claim [claimSeq] (synced, in no group, its season not final): the [candidates] (the
 * largest overlap first; `POST /api/v1/join-requests` asks their runner), without those I said "we didn't run
 * together" to about it.
 */
@Serializable
data class AskJoinDto(
    val claimSeq: Long,
    val candidates: List<JoinCandidateDto>,
)

/**
 * `GET /api/v1/view/runs/{id}`: a run's detail, my own or another player's (`404 no_run` for an unknown run, a deleted
 * one, and another player's run that claimed nothing). Its [runner] ([mine] when it is mine) ran it from [startedAtMs]
 * to [endedAtMs] (as uploaded); the server took it at [uploadedAtMs], its first claim at [acceptedAtMs] (null without
 * one). [distanceM], [movingMs], [pausedMs] and [paceMsPerKm] (null below 100 m) come from its track (pauses as the
 * gaps between its parts). [loops] it closed, those closed by hand included.
 *
 * Its own claim [claimSeq] (null without one) and its closing by hand: [claimM2] claimed, [gainedM2] new, [takenFrom]
 * (most first; "from you"), [sharedWith] (player ids, by name) and [sharedM2] when run together, [disputedKeeper] who
 * holds the land in common since a dispute left it alone, [closed] when its loop was closed by hand. [land] is all the
 * land it claimed (with its closing by hand), even where others took it since, for drawing in pastel; [heldNowM2] the
 * part of it its runner still holds. [landmarks] are the ids of the landmarks its land holds for its runner now (rule
 * 38, see `LandmarkPhotos.heldThrough`), oldest approved first; their photos are on the landmarks.
 *
 * What I may do now. On my run: Delete until [deleteUntilMs] (null once it can no longer be deleted), "Close the loop"
 * ([close], null once it is closed), the [disputes] of its group, "Ran with someone?" ([askJoin], null when it is
 * shared or its season is final) and my [joinRequests] about its claim (open, declined, expired; accepted ones show
 * as shared). On another player's run only [disputes], when I ran it with them.
 *
 * [stealPoints] is the steal bonus the run paid (rule 32), its closing by hand included; absent from an older server.
 */
@Serializable
data class RunDetailDto(
    val runId: String,
    val runner: String,
    val mine: Boolean,
    val startedAtMs: Long,
    val endedAtMs: Long,
    val uploadedAtMs: Long,
    val acceptedAtMs: Long? = null,
    val imported: Boolean = false,
    val distanceM: Double = 0.0,
    val movingMs: Long = 0,
    val pausedMs: Long = 0,
    val paceMsPerKm: Long? = null,
    val loops: Int = 0,
    val claimSeq: Long? = null,
    val claimM2: Double = 0.0,
    val gainedM2: Double = 0.0,
    val takenFrom: List<PlayerAreaDto> = emptyList(),
    val sharedWith: List<String> = emptyList(),
    val sharedM2: Double = 0.0,
    val disputedKeeper: String? = null,
    val closed: ClosedByHandDto? = null,
    val land: List<List<List<List<Double>>>> = emptyList(),
    val heldNowM2: Double = 0.0,
    val landmarks: List<String> = emptyList(),
    val deleteUntilMs: Long? = null,
    val close: CloseOfferDto? = null,
    val disputes: List<DisputeDto> = emptyList(),
    val askJoin: AskJoinDto? = null,
    val joinRequests: List<JoinRequestDto> = emptyList(),
    val stealPoints: Double = 0.0,
    /** Where an import the server fetched came from (`garmin`, `polar`); absent for an upload or an older server. */
    val source: String? = null,
)

/** A claim on the history slider: claim [seq] of [playerId] shows from the minute [ms]; [takesFromMe] rings it. */
@Serializable
data class HistoryMarkDto(
    val seq: Long,
    val ms: Long,
    val playerId: String,
    val takesFromMe: Boolean = false,
)

/**
 * A row of history's Recent runs: the run of first claim [seq], shown from the minute [ms]; [runners] ran it (its
 * claimer first), it claimed [claimM2] and took land from [takenFrom] (most first); [takesFromMe] marks it as its dot
 * on the slider is ringed, [closedByHand] a loop closed by hand (its own row).
 */
@Serializable
data class RecentRunDto(
    val seq: Long,
    val ms: Long,
    val runners: List<String>,
    val claimM2: Double,
    val takenFrom: List<String> = emptyList(),
    val takesFromMe: Boolean = false,
    val closedByHand: Boolean = false,
)

/** The start of season [season] ("2026-12") on the history slider, at [startMs]. */
@Serializable
data class SeasonMarkDto(
    val season: String,
    val startMs: Long,
)

/**
 * `GET /api/v1/view/history`: the history slider. It runs from [startMs] (the start of the first claim's season) to
 * now, at least to [lastMs] (the minute the last claim shows from, should my clock be behind). [seasons] are the
 * month marks up to the current season, [marks] every claim in order (claims too close to tell apart merge on the
 * client). Empty [marks] (and zero times): no history yet. The world after a claim is
 * `GET /api/v1/view/history/at?seq=`. [runs] are its Recent runs, newest first (absent from an older server).
 */
@Serializable
data class HistoryDto(
    val startMs: Long,
    val lastMs: Long,
    val seasons: List<SeasonMarkDto>,
    val marks: List<HistoryMarkDto>,
    val runs: List<RecentRunDto> = emptyList(),
)

/**
 * `GET /api/v1/view/history/at?seq=` (and `&at=<ms>` for the time shown, default: the minute claim [seq] shows from):
 * the world right after claim [seq] (0: before the first), as the map shows it in history. [lands], [badges] and
 * [holders] as in [MapViewDto]: the landmarks approved by the time shown, with their holder then. [standings] are
 * those of the season of [atMs] at [atMs], players without land or points then left out, except me. 404 `no_claim`
 * for a seq the history does not have (a deleted run's claim included).
 */
@Serializable
data class HistoryFrameDto(
    val seq: Long,
    val atMs: Long,
    val lands: List<LandDto>,
    val badges: List<BadgeDto>,
    val holders: List<LandmarkHolderDto>,
    val standings: List<StandingDto>,
)

/** One player's line of a [SeasonGraphDto]: their value at each of its times. */
@Serializable
data class GraphLineDto(
    val playerId: String,
    val values: List<Double>,
)

/**
 * A season over time: [timesMs] are the season start, each claim or landmark approval minute after it and the last
 * scored minute; points lines are straight in between, land lines (in hectares, each landmark held counting as 20 ha)
 * hold each value until the next time. [lines] follow the standings, mine always among them; [dayStartsMs] are the
 * starts of the days so far (Berlin time, day 1 first) and [yTicks] the gridlines from 0, the last one the top.
 */
@Serializable
data class SeasonGraphDto(
    val timesMs: List<Long>,
    val lines: List<GraphLineDto>,
    val dayStartsMs: List<Long>,
    val yTicks: List<Double>,
)

/**
 * `GET /api/v1/view/standings/graph?season=` (default: the current season): the leaderboard's graph of [season]
 * ("2026-12"), [points] and [land]; each null while it is hidden (nobody has points yet, or the month is minutes old).
 */
@Serializable
data class StandingsGraphDto(
    val season: String,
    val points: SeasonGraphDto? = null,
    val land: SeasonGraphDto? = null,
)
