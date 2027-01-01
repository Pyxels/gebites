package de.gebites.core.api

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable

/*
 * What the server works out from the log for its clients, the phone and the web app, which replay nothing. Coordinates are [lon, lat] pairs as in
 * GeoJSON, rounded to 6 decimals (about 0.1 m); a polygon is its rings (the outer ring first, then its holes), each
 * closed (the last pair equal to the first).
 */

/**
 * One piece of land as the map draws it: the polygons held by [owners] (player ids, sorted; one id for solo land)
 * whose claims are in the same aging step, [agingPercent] (Look > Land: land of the same owners is one piece, split
 * only where its claims are in different steps). Pieces under 0.1 ha draw as part of the same owners' land they touch.
 * An older server sent one entry per owner set.
 */
@Serializable
data class LandDto(
    val owners: List<String>,
    /** Polygons, each a list of rings, each a list of [lon, lat]. */
    val polygons: List<List<List<List<Double>>>>,
    val areaM2: Double,
    /** The seq of the newest claim in this piece; the higher draws on top where lands meet. */
    val lastGainSeq: Long,
    /**
     * What its claims earn (on the map now; in history as of the minute its frame's claim shows from), in percent:
     * 100, 75, 50, 25 or 10 (rule 30). Aged land draws slightly lighter at each step.
     */
    val agingPercent: Int = 100,
)

/** Where a badge of [owners] goes, inside a land component of [areaM2]. */
@Serializable
data class BadgeDto(
    val owners: List<String>,
    val lon: Double,
    val lat: Double,
    val areaM2: Double,
)

/**
 * Who holds an approved landmark ([LandmarkDto.id]) and since when; absent from the map while nobody does. [photo] is
 * the picture id their holding shows (rule 38), set by [photoBy]; null without one.
 */
@Serializable
data class LandmarkHolderDto(
    val landmarkId: String,
    val owners: List<String>,
    val sinceMs: Long,
    val photo: String? = null,
    val photoBy: String? = null,
)

/**
 * `GET /api/v1/view/map`: the world as the phone would draw it after a sync. [players] and [landmarks] (the answer of
 * `GET /api/v1/landmarks?rejected=1` for this player, its own rejected proposals included) come along so one poll is
 * enough for the map. [tracks] are the player's own uploaded runs as lines (simplified, [lon, lat] pairs per
 * segment), by run id. The answer carries an `ETag`; a request with a matching `If-None-Match` gets `304` without a
 * body.
 */
@Serializable
data class MapViewDto(
    /** The seq of the last claim applied, 0 with none. */
    val lastSeq: Long,
    val lands: List<LandDto>,
    val badges: List<BadgeDto>,
    val holders: List<LandmarkHolderDto>,
    val players: List<PlayerDto>,
    val landmarks: List<LandmarkDto>,
    val tracks: Map<String, List<List<List<Double>>>>,
    /** When the land's aging (rule 30) was worked out ([lands] show it as of then); 0 from older servers. */
    val atMs: Long = 0,
)

/** One of my runs that claimed land, as the summary and "My runs" show it. */
@Serializable
data class MyRunDto(
    val runId: String,
    val seq: Long,
    val startedAtMs: Long,
    val endedAtMs: Long,
    val acceptedAtMs: Long,
    val imported: Boolean,
    /** The run's own claim ([gainedM2], [takenFrom] and the sharing too); its closing by hand is [closedM2]. */
    val claimM2: Double,
    val gainedM2: Double,
    val takenFrom: Map<String, Double>,
    val sharedWith: List<String>,
    val sharedM2: Double,
    /** The land a loop closed by hand added, 0 when the run was not closed. */
    val closedM2: Double = 0.0,
    /** The steal bonus the run paid (rule 32), its closing by hand included: points for the land it took. */
    val stealPoints: Double = 0.0,
    /** Where an import the server fetched came from (`garmin`, `polar`); absent for an upload or an older server. */
    val source: String? = null,
)

/**
 * One of my runs on the server that claimed no land (no loop, not closed by hand): the web app keeps nothing, so its
 * "My runs" lists these too, to open, close by hand (rule 21) or delete. The phone keeps its own.
 */
@Serializable
data class MyUnclaimedRunDto(
    val runId: String,
    val startedAtMs: Long,
    val endedAtMs: Long,
    val uploadedAtMs: Long,
    val imported: Boolean,
    /** Where an import the server fetched came from (`garmin`, `polar`); absent for an upload. */
    val source: String? = null,
)

/**
 * `GET /api/v1/view/me`: my runs that claimed land, newest first (deleted ones left out); [unclaimed] my other runs on
 * the server, newest first (absent from an older server). Carries an `ETag`.
 */
@Serializable
data class MyViewDto(
    val runs: List<MyRunDto>,
    val unclaimed: List<MyUnclaimedRunDto> = emptyList(),
)

/**
 * `POST /api/v1/import/gpx` (the GPX file as the body, `application/gpx+xml` or any type): the file read as the phone
 * reads it, not saved. [run] is null when the file cannot be imported, with [refusal] saying why (one of
 * [GpxRefusals]); otherwise [run] is ready for `POST /api/v1/runs`, its id the same for the same file, so importing a
 * file twice cannot claim twice. [rideKmh] is set when the run looks like a ride (its median moving speed, rounded),
 * [overlapsRunId] when another of my runs on the server covers at least half of the shorter of the two: both ask
 * "Import anyway?".
 *
 * [sameRunId]: another of my imported runs on the server is the same activity, imported another way (from Garmin,
 * say); open that run instead of uploading [run] (absent from an older server).
 *
 * [alreadyImported]: my run with this id is on the server (not deleted); [run] is still set, and uploading it again
 * only answers what it did. [deletedBefore]: I deleted the run of this file (rule 15); [run] is then null, without a
 * [refusal], unless the request asked again (`?again=true`, after "It was deleted before. Import it again?"): then
 * [run] has a new id (as the phone derives it), a new run that claims as of its upload.
 */
@Serializable
data class GpxPreviewDto(
    val run: RunUpload? = null,
    val refusal: String? = null,
    val distanceM: Double = 0.0,
    val durationMs: Long = 0,
    val rideKmh: Int? = null,
    val overlapsRunId: String? = null,
    val alreadyImported: Boolean = false,
    val deletedBefore: Boolean = false,
    val sameRunId: String? = null,
)

/** Why a GPX file cannot be imported. */
object GpxRefusals {
    /** Not a GPX file the reader understands. */
    const val UNREADABLE = "unreadable"

    /** No track point at all (routes and waypoints do not count). */
    const val NO_TRACK = "no_track"
    const val NO_TIMES = "no_times"

    /** It ended 7 days ago or earlier (rule 8). */
    const val TOO_OLD = "too_old"
    const val FROM_FUTURE = "from_future"
    const val TOO_FEW_POINTS = "too_few_points"
    const val TOO_MANY_POINTS = "too_many_points"
    const val TOO_MANY_SEGMENTS = "too_many_segments"
    const val OUT_OF_RANGE = "out_of_range"
    const val TOO_LONG = "too_long"
}

/**
 * Land that steps down soon (rule 30): [m2] of it earns [percent] from [atMs] on. [polygons] are that land as it is now
 * (as in [LandDto.polygons]) and [bounds] their box (west, south, east, north), so the map can show it; an older
 * server sends neither. [fromMs] is the minute that land ages from: it stays the same from step to step and only a new
 * claim changes it, so the web app can keep land its player lets age quiet.
 */
@Serializable
data class AgingStepDto(
    val m2: Double,
    val percent: Int,
    val atMs: Long,
    val polygons: List<List<List<List<Double>>>> = emptyList(),
    val bounds: List<Double>? = null,
    val fromMs: Long? = null,
)

/**
 * One award of a season (`Award` in core, rules 42 to 44): its [kind] (`AwardKind.key`: bite, thief, explorer,
 * gardener, landmarks, circle, team; the apps leave out one they do not know), its [value] in m², in whole days for
 * landmarks or in percent with one decimal for circle, and the [winners] (player ids; two each for team, several on a tie). [atMs] is when the biggest bite was
 * claimed, [from] whom the thief took most from. For the recap's story (`AwardRanking` in core): how many [reached] it,
 * its first three places ([top]), my best place ([mine]), and the [rival] I am [gap] behind (ahead of when I won); the
 * [sketch] is the land of the biggest bite, or for circle the winner's run that counts most, in its circle. [circles]
 * (circle only) is what my runs of the month claimed next to circles of their distances, absent when I did not run.
 */
@Serializable
data class AwardDto(
    val kind: String,
    val value: Double,
    val winners: List<List<String>>,
    val atMs: Long? = null,
    val from: String? = null,
    val reached: Int = 0,
    val top: List<AwardStandDto> = emptyList(),
    val mine: AwardStandDto? = null,
    val rival: AwardStandDto? = null,
    val gap: Double? = null,
    val sketch: SketchDto? = null,
    val circles: CircleLandDto? = null,
)

/** What my runs of a month claimed in all, and what circles of their distances hold (`CircleLand` in core). */
@Serializable
data class CircleLandDto(
    val claimedM2: Double,
    val circleM2: Double,
)

/** A place in an award: [who] (one player id, two for team) on [rank] with [value] in the unit of [AwardDto.value]. */
@Serializable
data class AwardStandDto(
    val rank: Int,
    val who: List<String>,
    val value: Double,
)

/**
 * Land drawn without a map (`Sketch` in core): [shapes] to draw in order in a box of [width] x [height] units, and the
 * [circle] as long as the run whose land it is, for the award circle.
 */
@Serializable
data class SketchDto(
    val width: Int,
    val height: Int,
    val shapes: List<SketchShapeDto>,
    val circle: SketchCircleDto? = null,
)

/** A circle around [x], [y] of radius [r], in the units of its [SketchDto]. */
@Serializable
data class SketchCircleDto(
    val x: Int,
    val y: Int,
    val r: Int,
)

/** Land of [playerId]: closed [rings] of x, y, x, y, … (y down), filled even-odd. */
@Serializable
data class SketchShapeDto(
    val playerId: String,
    val rings: List<List<Int>>,
)

/**
 * How the recap's story opens (`SeasonOpening` in core): the [runs] that claimed land, their [players] and the land
 * claimed in all, the [sketch] of the claims where most of them are and how many runs were [elsewhere].
 */
@Serializable
data class SeasonOpeningDto(
    val runs: Int,
    val players: Int,
    val claimedM2: Double,
    val sketch: SketchDto,
    val elsewhere: Int = 0,
)

/**
 * The award the server's operator gave by hand for a season (concept rule 48): its [title], what it is for ([text]),
 * the [winner]'s player id and the [runnersUp]'s, from second place on.
 */
@Serializable
data class SpecialAwardDto(
    val title: String,
    val text: String,
    val winner: String,
    val runnersUp: List<String> = emptyList(),
)

/** My best place (2 or lower) in the award [kind], [gap] behind its [winners], in the unit of [AwardDto.value]. */
@Serializable
data class AwardPlaceDto(
    val kind: String,
    val rank: Int,
    val gap: Double,
    val winners: List<List<String>>,
)

/**
 * `GET /api/v1/view/recap?season=2026-11` (default: last month): the recap of a final season (`seasonRecap` in core),
 * for the web app and the phone (which keeps it, so it takes [nextAging] from its sync); 404 `not_final` for a season that is not final.
 * [podium] is the first three rows that scored, [mine] my row (absent when I did not score), [runsClaimed] my runs that
 * claimed in it, [awards] its awards in the order they show and [myBestAward] my best place when I won none of them,
 * [nextAging] the next aging step of my land now (absent without one within about 30 days), [scorers] how many players
 * scored in it (0 from an older server), [opening] how its story opens (absent without a claim), [special] the award given by hand
 * (absent without one; older apps leave it out). [existed]: I joined
 * before the season ended, so it opens by itself once. [runsClaimed], [existed] and [scorers] are always encoded (the
 * web app reads them as they are). Carries an `ETag`.
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class RecapDto(
    val season: String,
    val podium: List<StandingDto>,
    val mine: StandingDto? = null,
    @EncodeDefault val runsClaimed: Int = 0,
    val awards: List<AwardDto> = emptyList(),
    val myBestAward: AwardPlaceDto? = null,
    val nextAging: AgingStepDto? = null,
    @EncodeDefault val existed: Boolean = true,
    @EncodeDefault val scorers: Int = 0,
    val opening: SeasonOpeningDto? = null,
    val special: SpecialAwardDto? = null,
)

/**
 * `GET /api/v1/view/month-start`: the new month's card while last month ([season]) is provisional; 404
 * `not_provisional` otherwise. It is final at [finalAtMs]; [mine] is my row in its standings so far (absent when I
 * did not score), [nextAging] the next aging step of my land now. [existed]: I joined before it ended, so the card
 * shows; always encoded. Carries an `ETag`.
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class MonthStartDto(
    val season: String,
    val finalAtMs: Long,
    val mine: StandingDto? = null,
    val nextAging: AgingStepDto? = null,
    @EncodeDefault val existed: Boolean = true,
)

/**
 * `GET /api/v1/view/taken?since=<seq>`: the land other players took from me after claim `since`, as the notification
 * of land taken counts it (TakenNotices): per taker ([takers], most first; a joint run's owners as one), and that land
 * ([polygons] as in [LandDto.polygons], of the newest claims, and their box [bounds]: west, south, east, north) so
 * the map can show it. [lastSeq] is the newest claim it covers. Carries an `ETag`.
 */
@Serializable
data class TakenDto(
    val lastSeq: Long,
    val takers: List<TakerDto> = emptyList(),
    val polygons: List<List<List<List<Double>>>> = emptyList(),
    val bounds: List<Double>? = null,
)

/**
 * `GET /api/v1/view/news[?at=<ms>&claim=<seq>]`: what the web app's map tells me: the next [aging] step of my land when
 * it comes within three days and is enough to tell (`agingSoon` in core), every such step ([agingSoon], the soonest
 * first), and with a mark (I looked at the map at `at`, knowing the claims up to `claim`) what changed since ([visit]; absent within four hours of it or while I never claimed
 * land). [lastSeq] is the newest claim it covers. Carries an `ETag`.
 */
@Serializable
data class NewsDto(
    val lastSeq: Long,
    val aging: AgingStepDto? = null,
    val agingSoon: List<AgingStepDto> = emptyList(),
    val visit: VisitDto? = null,
)

/**
 * What changed since a look at the map (`VisitChange` in core): my points of this season grew by [pointsTenths], my rank
 * went from [rankFrom] (absent: none then) to [rankTo] (absent: it did not change) and others [claimed] land. The land
 * taken from me is not in it ([TakenDto]).
 */
@Serializable
data class VisitDto(
    val pointsTenths: Long = 0,
    val rankFrom: Int? = null,
    val rankTo: Int? = null,
    val claimed: ClaimedSinceDto? = null,
)

/**
 * Land others claimed, not from me: [m2] in all, by [top] (player ids, who claimed the most) and [others] more players.
 * [lands] is the land of the newest claims with who ran each, and [bounds] their box: west, south, east, north.
 */
@Serializable
data class ClaimedSinceDto(
    val top: List<String>,
    val others: Int,
    val m2: Double,
    val lands: List<ClaimedLandDto> = emptyList(),
    val bounds: List<Double>? = null,
)

/** The land a claim of [playerId] was made of, [polygons] as in [LandDto.polygons]. */
@Serializable
data class ClaimedLandDto(
    val playerId: String,
    val polygons: List<List<List<List<Double>>>>,
)

/**
 * `GET /api/v1/view/fresh?since=<seq>`: the land of the claims after `since` as it survives now, for the map to stamp
 * in or change hands what it has not shown yet (Look > Motion): one entry per claim, owners and previous owners, the
 * oldest first, of at most the newest 50 claims; pieces under 0.1 ha left out. [lastSeq] is the newest claim it
 * covers. Carries an `ETag`.
 */
@Serializable
data class FreshDto(
    val lastSeq: Long,
    val lands: List<FreshLandDto> = emptyList(),
)

/**
 * The land of claim [seq] that [owners] hold, [polygons] as in [LandDto.polygons], earning [agingPercent] (rule 30),
 * and its box [bounds]: west, south, east, north. Land the claim took from others changes hands instead of stamping
 * in: [from] are the owners it had as the map last showed it, earning [fromAgingPercent], with their badges
 * [fromBadges] ([lon, lat, m²]: where, and the area of their land there as in [BadgeDto]) inside it. Empty [from]: land nobody held, it stamps in (also from an older server).
 */
@Serializable
data class FreshLandDto(
    val seq: Long,
    val owners: List<String>,
    val polygons: List<List<List<List<Double>>>>,
    val agingPercent: Int,
    val bounds: List<Double>,
    val from: List<String> = emptyList(),
    val fromAgingPercent: Int = 100,
    val fromBadges: List<List<Double>> = emptyList(),
)

/**
 * `GET /api/v1/view/aged?since=<ms>[&at=<ms>]`: the land that reached another aging step (rule 30) between `since`
 * and [atMs] (`at`, a map view's [MapViewDto.atMs], never later than now; now without it), for the map to fade it to its lighter fill (Look > Motion). Carries an `ETag`.
 */
@Serializable
data class AgedDto(
    val atMs: Long,
    val lands: List<AgedLandDto> = emptyList(),
)

/**
 * Land of [owners] ([polygons] as in [LandDto.polygons]) that went from earning [fromPercent] to [toPercent], with the
 * border between it and fresher land of the same owners [edge] (lines of [lon, lat]) that draws in, and its box
 * [bounds]: west, south, east, north.
 */
@Serializable
data class AgedLandDto(
    val owners: List<String>,
    val polygons: List<List<List<List<Double>>>>,
    val edge: List<List<List<Double>>> = emptyList(),
    val fromPercent: Int,
    val toPercent: Int,
    val bounds: List<Double>,
)

/**
 * `GET /api/v1/view/runs/{id}/playback`: what a run's playback stamps in (Look > Motion), loop by loop in the order
 * the run closed them. 404 `no_run` or `no_track` when there is nothing to play. Carries an `ETag`.
 */
@Serializable
data class RunPlaybackDto(
    val loops: List<PlaybackLoopDto> = emptyList(),
)

/**
 * One loop of [RunPlaybackDto]: [index] is the track point (as uploaded, see [RunTrackDto.points]) at which the dot
 * closes it, the number of points for the line back of a run closed by hand; [land] the land it adds as one shape,
 * what stamps in, in the runner's look, and what the run's outline grows by (polygons as in [FreshLandDto.polygons]).
 * [lands] is always empty (kept so the format stays as it was).
 */
@Serializable
data class PlaybackLoopDto(
    val index: Int,
    val lands: List<FreshLandDto> = emptyList(),
    val land: List<List<List<List<Double>>>> = emptyList(),
)

/** One taker of [TakenDto]: a player, or the [owners] of a joint run together, who took [m2] from me. */
@Serializable
data class TakerDto(
    val owners: List<String>,
    val m2: Double,
)

/**
 * What claim [seq] did, for a client that replays nothing (`ClaimEffect` in core, which says what each number is).
 * [owners] are absent for a run run alone (its player's), [stolenFrom] when it is [takenFrom].
 */
@Serializable
data class EffectDto(
    val seq: Long,
    val claimM2: Double,
    val gainedM2: Double,
    val takenFrom: Map<String, Double> = emptyMap(),
    val owners: List<String>? = null,
    val sharedM2: Double = 0.0,
    val jointWith: Long? = null,
    val stolenM2: Double = 0.0,
    val stolenFrom: Map<String, Double>? = null,
    val newM2: Double = 0.0,
)

/**
 * What a claim of mine changed (`ImportNotices.news` in core): the [rank] it brought me to, the landmarks it took
 * ([landmarks], ids) and the player most land was taken from ([takenFrom], [takenM2]).
 */
@Serializable
data class RunNewsDto(
    val rank: Int? = null,
    val landmarks: List<String> = emptyList(),
    val takenFrom: String? = null,
    val takenM2: Double = 0.0,
)

/**
 * What every claim did, without any land, so the phone lists runs, players and notices
 * from it, also offline (`ClaimFacts` in core). [claims] is the claim log in seq order with empty coordinates (deleted
 * runs' claims included, marked [ClaimDto.retracted]), [effects] what each claim that counts did, [links] the link
 * events, [groups] the runs run together (root seq to member seqs) and [linkedAt] since when each member is linked.
 *
 * Numbers only the land tells: [rootSharedM2] by group root the land of its claim the others ran around too,
 * [groupM2] by group root the land its runs claimed together, and
 * [overlapsM2] by id the land the two runs of each of my open [joinRequests] have in common (the requests are those of
 * `GET /api/v1/join-requests`). For my own claims: [askJoin] "Ran with someone?" where it has candidates, and [news] by
 * seq what those accepted in the last day changed. Comes in the parts of a sync ([SyncPartDto.facts]).
 */
@Serializable
data class ClaimFactsDto(
    val claims: List<ClaimDto> = emptyList(),
    val effects: List<EffectDto> = emptyList(),
    val links: List<LinkEventDto> = emptyList(),
    val groups: Map<Long, List<Long>> = emptyMap(),
    val linkedAt: Map<Long, Long> = emptyMap(),
    val rootSharedM2: Map<Long, Double> = emptyMap(),
    val groupM2: Map<Long, Double> = emptyMap(),
    val joinRequests: List<JoinRequestDto> = emptyList(),
    val overlapsM2: Map<String, Double> = emptyMap(),
    val askJoin: List<AskJoinDto> = emptyList(),
    val news: Map<Long, RunNewsDto> = emptyMap(),
)

/**
 * The standings at [atMs], those of the [current] season with every player and those of the
 * [past] ones (newest first; only who scored), and the [nextAging] step of my land, absent without one within about
 * 30 days; [agingSoon] are those within a week large enough for the map to tell of (`agingStepsSoon` in core), the
 * soonest first. Comes with a sync ([SyncPartDto.scores]).
 */
@Serializable
data class ScoresDto(
    val atMs: Long,
    val current: StandingsDto,
    val past: List<StandingsDto> = emptyList(),
    val nextAging: AgingStepDto? = null,
    val agingSoon: List<AgingStepDto> = emptyList(),
)

/**
 * The land I held in the last 7 days and hold no longer ([polygons] as in
 * [LandDto.polygons]), without slivers, for the map's dashed outline ([SyncPartDto.lost]).
 */
@Serializable
data class LostDto(
    val polygons: List<List<List<List<Double>>>> = emptyList(),
)
