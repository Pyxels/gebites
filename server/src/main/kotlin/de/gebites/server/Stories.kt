package de.gebites.server

import de.gebites.core.GebitesJson
import de.gebites.core.TrackPoint
import de.gebites.core.api.AskJoinDto
import de.gebites.core.api.BadgeDto
import de.gebites.core.api.ClaimFactsDto
import de.gebites.core.api.ClosedByHandDto
import de.gebites.core.api.GraphLineDto
import de.gebites.core.api.HistoryDto
import de.gebites.core.api.HistoryMarkDto
import de.gebites.core.api.JoinRequestDto
import de.gebites.core.api.JoinStatus
import de.gebites.core.api.LandDto
import de.gebites.core.api.LandStoryDto
import de.gebites.core.api.LandmarkHolderDto
import de.gebites.core.api.PlayerEntryDto
import de.gebites.core.api.PlayerEntryKind
import de.gebites.core.api.RecentRunDto
import de.gebites.core.api.RunNewsDto
import de.gebites.core.api.SeasonGraphDto
import de.gebites.core.api.SeasonMarkDto
import de.gebites.core.api.StandingDto
import de.gebites.core.api.StoryHolderDto
import de.gebites.core.geo.Areas
import de.gebites.core.geo.Geo
import de.gebites.core.loop.ClosingLine
import de.gebites.core.loop.LoopClosing
import de.gebites.core.notify.ImportNotices
import de.gebites.core.notify.JoinNotices
import de.gebites.core.notify.RunNews
import de.gebites.core.pathLengthM
import de.gebites.core.score.MS_PER_MINUTE
import de.gebites.core.score.Season
import de.gebites.core.score.SeasonGraph
import de.gebites.core.segmentGapsMs
import de.gebites.core.story.ClaimState
import de.gebites.core.story.LandStory
import de.gebites.core.story.PlayerEntry
import de.gebites.core.story.PlayerLoss
import de.gebites.core.story.PlayerRun
import de.gebites.core.story.RunStory
import de.gebites.core.story.historyMarksOf
import de.gebites.core.story.recentRunsOf
import de.gebites.core.story.runStoryOf
import de.gebites.core.story.toDto
import de.gebites.core.territory.Territory
import de.gebites.core.territory.agingKeyOf
import de.gebites.core.territory.mapLandsOf
import kotlinx.serialization.builtins.ListSerializer
import org.locationtech.jts.geom.MultiPolygon

/*
 * The stories of the web app (see `StoryDto.kt` in core): what core's `story` package tells from the log, turned into
 * plain answers. Pure; [GameService] calls these outside its lock.
 */

/** Pace is shown from this distance on; below it the number would mean nothing (as on the phone). */
private const val PACE_MIN_M = 100.0

private const val M_PER_KM = 1_000.0

/**
 * The land of [territory] as the map draws it at [atMs] (Look > Land, see [mapLandsOf]): one entry per owner set and
 * aging step, in the order of their newest claims.
 */
internal fun landsOf(
    territory: Territory,
    atMs: Long,
): List<LandDto> =
    mapLandsOf(territory, atMs).map {
        LandDto(
            owners = it.owners.ids,
            polygons = polygonsOf(it.land),
            areaM2 = it.areaM2,
            lastGainSeq = it.lastGainSeq,
            agingPercent = it.agingPercent,
        )
    }

/** What the land of [territory] earns at [atMs], one percent per piece: it changes the map's lands. */
internal fun agingOf(
    territory: Territory,
    atMs: Long,
): Int = agingKeyOf(territory, atMs)

/** The badges of [territory] ([Territory.badgePoints]). */
internal fun badgesOf(territory: Territory): List<BadgeDto> =
    territory.badgePoints().map { BadgeDto(it.owners.ids, round6(it.lon), round6(it.lat), it.areaM2) }

/** [story] as the web app gets it. */
internal fun landStoryDto(story: LandStory): LandStoryDto =
    LandStoryDto(
        owners = story.owners.ids,
        sinceMs = story.sinceMs,
        claimer = story.claimer,
        runId = story.claim?.runId,
        claimSeq = story.claim?.seq,
        claimM2 = story.claimM2,
        closedByHand = story.closedByHand,
        previous = story.previous.map { StoryHolderDto(it.owners.ids, it.fromMs, it.untilMs) },
        moreEarlier = story.moreEarlier,
        outline = polygonsOf(story.selection),
        agingPercent = story.aging?.percent,
        agingSinceMs = story.aging?.sinceMs,
        nextAgingPercent = story.aging?.nextPercent,
        nextAgingAtMs = story.aging?.nextAtMs,
        groupBonusPercent = story.groupBonusPercent,
        runners = story.runners,
        stealPoints = story.stealPoints,
        stealFrom = story.stealFrom,
    )

/** A row of a player's story as the web app gets it; the run is that of the row's claim in [state]. */
internal fun playerEntryDto(
    entry: PlayerEntry,
    state: ClaimState,
): PlayerEntryDto {
    val runId = state.claimsBySeq[entry.seq]?.runId.orEmpty()
    return when (entry) {
        is PlayerRun -> {
            PlayerEntryDto(
                kind = PlayerEntryKind.RUN,
                seq = entry.seq,
                atMs = entry.atMs,
                runId = runId,
                m2 = entry.claimM2,
                takenFrom = entry.takenFrom,
                sharedWith = entry.sharedWith,
                closedByHand = entry.closedByHand,
            )
        }

        is PlayerLoss -> {
            PlayerEntryDto(
                kind = PlayerEntryKind.LOSS,
                seq = entry.seq,
                atMs = entry.atMs,
                runId = runId,
                m2 = entry.takenM2,
                takers = entry.takers,
                claimSeqs = entry.claimSeqs,
            )
        }
    }
}

/**
 * What a stored run and its track tell, worked out once per run (neither ever changes): its times as uploaded, the
 * loops it closed itself, its [distanceM] (without the jumps between its parts), [pausedMs] (the gaps between them)
 * and [movingMs]; its closing by hand ([LoopClosing], rule 21): the [line] back (null when it ends at its start, or
 * the replay failed), whether that goes to the run's start ([toRunStart]), what it adds to the loop count ([closingLoops])
 * and how much land it adds beyond the run's own claim ([addedM2]).
 */
internal class RunFacts(
    val startedAtMs: Long,
    val endedAtMs: Long,
    val uploadedAtMs: Long,
    val imported: Boolean,
    /** Where the server fetched it from, null for an upload. */
    val source: String?,
    /** The count of the loops the run closed itself, as stored with it. */
    val loops: Int,
    val distanceM: Double,
    val movingMs: Long,
    val pausedMs: Long,
    val line: ClosingLine?,
    val toRunStart: Boolean,
    val closingLoops: Int,
    val addedM2: Double,
) {
    /** Moving time per kilometre; null below 100 m. */
    val paceMsPerKm: Long? get() = if (distanceM < PACE_MIN_M) null else (movingMs / (distanceM / M_PER_KM)).toLong()

    /** The line back as two [lon, lat] points, rounded; empty without one. */
    val lineCoords: List<List<Double>>
        get() = line?.let { listOf(it.from, it.to).map { p -> listOf(round6(p.lon), round6(p.lat)) } }.orEmpty()
}

/**
 * The [RunFacts] of the stored [run] (its track decoded as [points]), whose own claim is [own] ([Geo.EMPTY] without
 * one). A replay that throws leaves no line (nothing to close), as on the phone.
 */
internal fun runFactsOf(
    run: RunRow,
    points: List<TrackPoint>,
    own: MultiPolygon,
): RunFacts {
    val segmentStarts = run.segmentStarts
    val closing = runCatching { LoopClosing.of(points, segmentStarts) }.getOrNull()
    val line = closing?.line
    val added =
        if (closing == null || line == null) {
            0.0
        } else {
            runCatching { Areas.m2(LoopClosing.addedLand(closing, own)) }.getOrDefault(0.0)
        }
    val pausedMs = segmentGapsMs(points, segmentStarts)
    return RunFacts(
        startedAtMs = run.startedAtMs,
        endedAtMs = run.endedAtMs,
        uploadedAtMs = run.uploadedAtMs,
        imported = run.imported,
        source = run.source,
        loops = run.loops,
        distanceM = pathLengthM(points, segmentStarts),
        movingMs = (run.endedAtMs - run.startedAtMs - pausedMs).coerceAtLeast(0),
        pausedMs = pausedMs,
        line = line,
        toRunStart = line?.let { LoopClosing.toRunStart(points, segmentStarts, it) } ?: true,
        closingLoops = closing?.closingLoopCount ?: 0,
        addedM2 = added,
    )
}

/** A run's closing by hand as the web app gets it: its closing claim [seq] added [addedM2]; the line from [facts]. */
internal fun closedDto(
    seq: Long,
    addedM2: Double,
    facts: RunFacts,
): ClosedByHandDto =
    ClosedByHandDto(
        seq = seq,
        addedM2 = addedM2,
        lineM = facts.line?.lengthM,
        line = facts.lineCoords,
        loops = facts.closingLoops,
    )

/** The part of [land] [playerId] holds in [territory], alone or shared (the owner sets never overlap, so parts add). */
internal fun heldM2(
    land: MultiPolygon,
    territory: Territory,
    playerId: String,
): Double {
    if (land.isEmpty) return 0.0
    val envelope = land.envelopeInternal
    return territory.byOwner.entries
        .filter { (owners, held) -> playerId in owners && held.envelopeInternal.intersects(envelope) }
        .sumOf { (_, held) -> runCatching { Areas.m2(Geo.intersection(land, held)) }.getOrDefault(0.0) }
}

/**
 * The history slider of [state] for [meId] at [nowMs]: from the start of the first claim's season to now (at least to
 * the minute the last claim shows from), with the season marks through the current one and every claim as a mark.
 */
internal fun historyDto(
    state: ClaimState,
    meId: String,
    nowMs: Long,
): HistoryDto {
    val h = state.history
    if (h.size == 0) return HistoryDto(0, 0, emptyList(), emptyList())
    val startMs = Season.of(h.timeAt(0)).startMs
    val lastMs = h.shownFrom(h.size - 1)
    val seasons = ArrayList<SeasonMarkDto>()
    var s = Season.of(startMs)
    val last = Season.of(maxOf(lastMs, Math.floorDiv(nowMs, MS_PER_MINUTE) * MS_PER_MINUTE))
    while (s <= last) {
        seasons += SeasonMarkDto(s.key, s.startMs)
        s = s.next()
    }
    val marks = historyMarksOf(state, meId).map { HistoryMarkDto(it.seq, it.ms, it.playerId, it.takenFromMe) }
    val runs =
        recentRunsOf(state, meId).map {
            RecentRunDto(it.seq, it.ms, it.runners, it.claimM2, it.takenFrom, it.takenFromMe, it.closedByHand)
        }
    return HistoryDto(startMs, lastMs, seasons, marks, runs)
}

/** [graph] as the web app gets it; null stays null. */
internal fun graphDto(graph: SeasonGraph?): SeasonGraphDto? =
    graph?.let { g ->
        SeasonGraphDto(g.timesMs, g.lines.map { GraphLineDto(it.playerId, it.values) }, g.dayStartsMs, g.yTicks)
    }

private val landsSerializer = ListSerializer(LandDto.serializer())
private val badgesSerializer = ListSerializer(BadgeDto.serializer())
private val holdersSerializer = ListSerializer(LandmarkHolderDto.serializer())
private val standingsSerializer = ListSerializer(StandingDto.serializer())

/**
 * The part of a [de.gebites.core.api.HistoryFrameDto] that is the same whatever the time shown: its lands (aged as of
 * [agedAtMs], the minute the frame's claim shows from) and badges after the first claims of [territory], as JSON
 * members (`"lands":[…],"badges":[…]`), so a frame is kept as text, far smaller than its objects.
 */
internal fun frameLandJson(
    territory: Territory,
    agedAtMs: Long,
): String =
    "\"lands\":" + GebitesJson.encodeToString(landsSerializer, landsOf(territory, agedAtMs)) +
        ",\"badges\":" + GebitesJson.encodeToString(badgesSerializer, badgesOf(territory))

/** A whole [de.gebites.core.api.HistoryFrameDto] as JSON, from its [landJson] (see [frameLandJson]) and the rest. */
internal fun frameJson(
    seq: Long,
    atMs: Long,
    landJson: String,
    holders: List<LandmarkHolderDto>,
    standings: List<StandingDto>,
): String =
    "{\"seq\":$seq,\"atMs\":$atMs,$landJson" +
        ",\"holders\":" + GebitesJson.encodeToString(holdersSerializer, holders) +
        ",\"standings\":" + GebitesJson.encodeToString(standingsSerializer, standings) + "}"

/** What my claims changed ([ClaimFactsDto.news]) is worked out for this long after they were accepted. */
internal const val NEWS_MS = 24 * 60 * 60_000L

/** Land lost longer ago than this no longer shows as lost. */
internal const val LOST_MS = 7 * 24 * 60 * 60_000L

/** The facts of [state] for [meId] at [now] with their join [requests] ([GameService.factsView]). */
internal fun factsDto(
    state: ClaimState,
    requests: List<JoinRequestDto>,
    meId: String,
    now: Long,
    askJoinOf: (RunStory, ClaimState, String, Long) -> AskJoinDto?,
): ClaimFactsDto {
    val mine = state.claims.filter { it.playerId == meId && state.counts(it) }
    return ClaimFactsDto(
        claims = state.claims.map { it.copy(coordinates = emptyList(), retracted = !state.counts(it)) },
        effects = state.effects.values.map { it.toDto() },
        links = state.links,
        groups = state.groups.filterValues { it.isNotEmpty() },
        linkedAt = state.linkedAt,
        rootSharedM2 =
            state.groups
                .filterValues { it.isNotEmpty() }
                .keys
                .associateWith(state::sharedOfRoot),
        groupM2 =
            state.groups
                .filterValues { it.isNotEmpty() }
                .keys
                .mapNotNull { root -> state.areaOfGroup(root)?.let { root to it } }
                .toMap(),
        joinRequests = requests,
        overlapsM2 =
            requests
                .filter { it.status == JoinStatus.OPEN }
                .associate { it.id to JoinNotices.overlapM2(state, it) },
        askJoin =
            mine
                .filter { !it.closing && Season.isOpenFor(it.acceptedAtMs, now) }
                .mapNotNull { c ->
                    runStoryOf(c.runId, state, meId, now) { it }?.let { askJoinOf(it, state, meId, now) }
                }.filter { it.candidates.isNotEmpty() },
        news =
            mine
                .filter { now - it.acceptedAtMs <= NEWS_MS }
                .mapNotNull { c -> ImportNotices.news(state, c.seq, meId, now)?.let { c.seq to it.toDto() } }
                .toMap(),
    )
}

private fun RunNews.toDto() = RunNewsDto(rank, landmarkIds, taken?.playerId, taken?.m2 ?: 0.0)
