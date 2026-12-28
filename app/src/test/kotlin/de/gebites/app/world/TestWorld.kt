package de.gebites.app.world

import de.gebites.core.api.AgedDto
import de.gebites.core.api.AgedLandDto
import de.gebites.core.api.AgingStepDto
import de.gebites.core.api.AskJoinDto
import de.gebites.core.api.BadgeDto
import de.gebites.core.api.BreakdownDto
import de.gebites.core.api.ClaimDto
import de.gebites.core.api.ClaimFactsDto
import de.gebites.core.api.FreshDto
import de.gebites.core.api.FreshLandDto
import de.gebites.core.api.GraphLineDto
import de.gebites.core.api.HistoryFrameDto
import de.gebites.core.api.JoinCandidateDto
import de.gebites.core.api.JoinRequestDto
import de.gebites.core.api.JoinStatus
import de.gebites.core.api.LandDto
import de.gebites.core.api.LandStoryDto
import de.gebites.core.api.LandmarkDto
import de.gebites.core.api.LandmarkHolderDto
import de.gebites.core.api.LinkEventDto
import de.gebites.core.api.LostDto
import de.gebites.core.api.MapViewDto
import de.gebites.core.api.PlayerDto
import de.gebites.core.api.PlayerViewDto
import de.gebites.core.api.RunDetailDto
import de.gebites.core.api.RunNewsDto
import de.gebites.core.api.ScoresDto
import de.gebites.core.api.SeasonGraphDto
import de.gebites.core.api.StandingDto
import de.gebites.core.api.StandingsDto
import de.gebites.core.api.StandingsGraphDto
import de.gebites.core.api.StoryHolderDto
import de.gebites.core.api.SyncPartDto
import de.gebites.core.api.TakenDto
import de.gebites.core.geo.LandGeometry
import de.gebites.core.joint.JoinCandidates
import de.gebites.core.landmark.Landmarks
import de.gebites.core.notify.ImportNotices
import de.gebites.core.notify.TakenNotices
import de.gebites.core.score.GraphKind
import de.gebites.core.score.MS_PER_MINUTE
import de.gebites.core.score.Scoring
import de.gebites.core.score.Season
import de.gebites.core.score.SeasonGraph
import de.gebites.core.score.Standing
import de.gebites.core.score.seasonGraph
import de.gebites.core.story.AgingStep
import de.gebites.core.story.ClaimFacts
import de.gebites.core.story.ClaimState
import de.gebites.core.story.agingLand
import de.gebites.core.story.boundsOf
import de.gebites.core.story.disputedPartners
import de.gebites.core.story.historyStandings
import de.gebites.core.story.landStoryOf
import de.gebites.core.story.nextAgingStep
import de.gebites.core.story.AGING_TOLD_MS
import de.gebites.core.story.agingStepsSoon
import de.gebites.core.score.MS_PER_MINUTE
import de.gebites.core.story.playerStoryOf
import de.gebites.core.story.runLandOf
import de.gebites.core.story.runStoryOf
import de.gebites.core.story.takenLandOf
import de.gebites.core.story.toDto
import de.gebites.core.sync.SyncParts
import de.gebites.core.territory.CheckpointPolicy
import de.gebites.core.territory.LandmarkHolder
import de.gebites.core.territory.OwnerSet
import de.gebites.core.territory.Territory
import de.gebites.core.territory.TimelineEntry
import de.gebites.core.territory.World
import de.gebites.core.territory.agedLandOf
import de.gebites.core.territory.freshBefore
import de.gebites.core.territory.freshLandOf
import de.gebites.core.territory.mapLandsOf
import org.locationtech.jts.geom.Envelope
import org.locationtech.jts.geom.LinearRing
import org.locationtech.jts.geom.MultiPolygon
import org.locationtech.jts.geom.Polygon

/** The world of a log as the server replays it. */
fun replayed(
    claims: List<ClaimDto>,
    links: List<LinkEventDto> = emptyList(),
    landmarks: List<LandmarkDto> = emptyList(),
): ClaimState {
    val scored = Landmarks.scored(landmarks)
    val world = World.replay(claims, links, CheckpointPolicy(), scored)
    return ClaimState.of(world, claims, links, scored.mapTo(HashSet()) { it.id }, 1)
}

/**
 * What the server tells [meId] at [now] of the replayed log [state], answer by answer as `GameService` makes them (its
 * own tests check those): the phone's tests see the world the replay gives, through the same DTOs.
 */
class TestServer(
    val state: ClaimState,
    private val meId: String = "p1",
    private val landmarks: List<LandmarkDto> = emptyList(),
    private val requests: List<JoinRequestDto> = emptyList(),
    private val players: List<PlayerDto> = emptyList(),
    private val now: Long = state.claims.lastOrNull()?.acceptedAtMs ?: 0,
) : ServerViews {
    /** What was asked for, in order: `"history 3"`, `"run r1"`. */
    val asked = ArrayList<String>()

    /** No answers at all. */
    @Volatile
    var offline = false

    private fun <T> answer(
        what: String,
        make: () -> T,
    ): Fetched<T> {
        synchronized(asked) { asked += what }
        return if (offline) Fetched.Failed else Fetched.Ok(make())
    }

    val map: MapViewDto by lazy {
        MapViewDto(
            lastSeq = state.claims.lastOrNull()?.seq ?: 0,
            lands = landsOf(state.territory, now),
            badges = badgesOf(state.territory),
            holders = state.landmarkHolders.map { (id, h) -> LandmarkHolderDto(id, h.owners.ids, h.sinceMs) },
            players = players,
            landmarks = landmarks,
            tracks = emptyMap(),
            atMs = now,
        )
    }

    /** The parts of a sync with this world. */
    fun parts(lost: Boolean): Map<String, SyncPartDto> =
        SyncParts.ofClaims(facts) + SyncParts.ofLands(map.lands) + SyncParts.ofScores(scores) +
            mapOf(SyncParts.MAP to SyncParts.ofMap(map), SyncParts.MINE to SyncParts.ofMine(facts)) +
            if (lost) mapOf(SyncParts.LOST to SyncParts.tagged(SyncPartDto(lost = this.lost))) else emptyMap()

    val facts: ClaimFactsDto by lazy {
        val mine = state.claims.filter { it.playerId == meId && state.counts(it) }
        val groups = state.groups.filterValues { it.isNotEmpty() }
        ClaimFactsDto(
            claims = state.claims.map { it.copy(coordinates = emptyList(), retracted = !state.counts(it)) },
            effects = state.effects.values.map { it.toDto() },
            links = state.links,
            groups = groups,
            linkedAt = state.linkedAt,
            rootSharedM2 = groups.keys.associateWith(state::sharedOfRoot),
            groupM2 = groups.keys.mapNotNull { root -> state.areaOfGroup(root)?.let { root to it } }.toMap(),
            joinRequests = requests,
            overlapsM2 = requests.filter { it.status == JoinStatus.OPEN }.associate { it.id to state.overlapOf(it) },
            askJoin = mine.filter { !it.closing }.mapNotNull { askJoinOf(it) },
            news =
                mine
                    .mapNotNull { c ->
                        ImportNotices.news(state, c.seq, meId, now)?.let {
                            c.seq to RunNewsDto(it.rank, it.landmarkIds, it.taken?.playerId, it.taken?.m2 ?: 0.0)
                        }
                    }.toMap(),
        )
    }

    private fun askJoinOf(claim: ClaimDto): AskJoinDto? {
        val story = runStoryOf(claim.runId, state, meId, now) { it }
        if (story?.group != null || claim.seq !in state.effects ||
            !Season.isOpenFor(claim.acceptedAtMs, now)
        ) {
            return null
        }
        val disputed = disputedPartners(state, claim.seq, meId)
        return JoinCandidates
            .of(state.claims, state::rootOf, claim.seq, now, state.retracted)
            .filter { it.playerId !in disputed }
            .map { JoinCandidateDto(it.seq, it.playerId, it.acceptedAtMs, it.overlapM2) }
            .takeIf { it.isNotEmpty() }
            ?.let { AskJoinDto(claim.seq, it) }
    }

    val scores: ScoresDto by lazy { scoresAt(now) }

    fun scoresAt(atMs: Long): ScoresDto {
        val ids = players.map { it.id }
        return scoresOf(
            state.timeline,
            atMs,
            ids,
            nextAgingStep(state.timeline, meId, atMs)?.let(::agingDto),
            agingStepsSoon(state.timeline, meId, atMs, AGING_TOLD_MS).map(::agingDto),
        )
    }

    private fun agingDto(step: AgingStep): AgingStepDto {
        val land = agingLand(state.territory, meId, step)
        return AgingStepDto(
            step.m2,
            step.percent,
            step.atMs,
            polygonsOf(land),
            boundsOf(listOf(land)),
            step.fromMinutes.min() * MS_PER_MINUTE,
        )
    }

    val lost: LostDto by lazy {
        LostDto(polygonsOf(state.history.lostLand(meId, now - LOST_MS, state.territory)))
    }

    /** The world as the phone holds it after a sync. */
    val world: ServerWorld by lazy {
        ServerWorld(
            ClaimFacts.of(facts),
            LandMap.of(map.lands, map.badges, map.atMs),
            map.holders.associate { it.landmarkId to LandmarkHolder(OwnerSet.of(it.owners), it.sinceMs) },
            landmarks,
            players,
            LandGeometry.of(lost.polygons),
            requests,
        )
    }

    override suspend fun landStory(
        lon: Double,
        lat: Double,
        seq: Long?,
    ) = answer("story ${seq ?: ""}".trim()) { storyAt(lon, lat, seq) }

    fun storyAt(
        lon: Double,
        lat: Double,
        seq: Long? = null,
        atMs: Long? = now,
    ): LandStoryDto? {
        val h = state.history
        val upTo = seq?.let { h.indexOf(it) + 1 } ?: h.size
        val shown = if (seq == null) state.territory else h.territoryAt(upTo)
        val at = if (seq == null) atMs else h.shownFrom(upTo - 1)
        return landStoryOf(h.pointHistory(lon, lat, upTo), state, shown, lon, lat, at)?.let { s ->
            LandStoryDto(
                owners = s.owners.ids,
                sinceMs = s.sinceMs,
                claimer = s.claimer,
                runId = s.claim?.runId,
                claimSeq = s.claim?.seq,
                claimM2 = s.claimM2,
                closedByHand = s.closedByHand,
                previous = s.previous.map { StoryHolderDto(it.owners.ids, it.fromMs, it.untilMs) },
                moreEarlier = s.moreEarlier,
                outline = polygonsOf(s.selection),
                agingPercent = s.aging?.percent,
                agingSinceMs = s.aging?.sinceMs,
                nextAgingPercent = s.aging?.nextPercent,
                nextAgingAtMs = s.aging?.nextAtMs,
                groupBonusPercent = s.groupBonusPercent,
                runners = s.runners,
                stealPoints = s.stealPoints,
                stealFrom = s.stealFrom,
            )
        }
    }

    override suspend fun run(runId: String): Fetched<RunDetailDto> {
        val story = runStoryOf(runId, state, meId, now) { it }
        val claim = state.claims.firstOrNull { it.runId == runId }
        if (story == null || claim == null) return Fetched.Failed
        return answer("run $runId") {
            RunDetailDto(
                runId,
                claim.playerId,
                claim.playerId == meId,
                0,
                0,
                0,
                land = polygonsOf(runLandOf(story.claims, state.history)),
            )
        }
    }

    override suspend fun player(
        playerId: String,
        selected: Long,
    ) = answer("player $playerId $selected") { playerAt(playerId, selected) }

    fun playerAt(
        playerId: String,
        selected: Long?,
    ): PlayerViewDto {
        val s = playerStoryOf(playerId, state, selected)
        return PlayerViewDto(
            playerId = playerId,
            name = "",
            colorIndex = 0,
            heldM2 = s.heldM2,
            land = s.land.map { it.ids },
            entries = emptyList(),
            selectedSeq = s.selected?.seq,
            selection = polygonsOf(s.selection),
            focus = polygonsOf(s.focus),
            frame = s.frame,
        )
    }

    override suspend fun historyAt(
        seq: Long,
        atMs: Long?,
    ) = answer("history $seq${atMs?.let { " at $it" }.orEmpty()}") { frameAt(seq, atMs) }

    override suspend fun standingsAt(
        seq: Long,
        atMs: Long,
    ) = answer("standings $seq at $atMs") { frameAt(seq, atMs).standings }

    fun frameAt(
        seq: Long,
        atMs: Long? = null,
    ): HistoryFrameDto {
        val h = state.history
        val index = if (seq == 0L) 0 else h.indexOf(seq) + 1
        val at = atMs ?: if (index > 0) h.shownFrom(index - 1) else Season.of(h.timeAt(0)).startMs
        val land = h.territoryAt(index)
        return HistoryFrameDto(
            seq = seq,
            atMs = at,
            lands = landsOf(land, if (index > 0) h.shownFrom(index - 1) else 0),
            badges = badgesOf(land),
            holders =
                landmarks
                    .mapNotNull { l -> l.approvedAtMs?.let { l.id to it } }
                    .filter { (id, ms) ->
                        id in h.landmarkIds && Math.floorDiv(ms, MS_PER_MINUTE) * MS_PER_MINUTE <= at
                    }.mapNotNull { (id, ms) ->
                        LandmarkHolder
                            .at(h.landmarkHoldings(id), if (index > 0) h.seqAt(index - 1) else null, ms)
                            ?.let { LandmarkHolderDto(id, it.owners.ids, it.sinceMs) }
                    },
            standings =
                historyStandings(state.timeline, at, meId, players.mapTo(HashSet()) { it.id }).map(::standingOf),
        )
    }

    override suspend fun claim(seq: Long) =
        answer<ClaimDto?>("claim $seq") { state.claimsBySeq[seq]?.takeIf(state::counts) }

    override suspend fun fresh(since: Long) =
        answer("fresh $since") {
            val before = freshBefore(state.history, state.territory, since)
            FreshDto(
                state.claims.lastOrNull()?.seq ?: 0,
                freshLandOf(state.territory, since, now, before = before).map {
                    FreshLandDto(
                        it.seq,
                        it.owners.ids,
                        polygonsOf(it.land),
                        it.agingPercent,
                        boundsOf(listOf(it.land)).orEmpty(),
                        it.from?.ids.orEmpty(),
                        it.fromAgingPercent,
                        it.fromBadges.map { b -> listOf(b.lon, b.lat, b.areaM2) },
                    )
                },
            )
        }

    override suspend fun aged(
        since: Long,
        atMs: Long,
        bbox: List<Double>,
    ) = answer("aged $since $atMs") {
        val box = Envelope(bbox[0], bbox[2], bbox[1], bbox[3])
        AgedDto(
            atMs,
            agedLandOf(state.territory, since, atMs, box).map { a ->
                AgedLandDto(
                    owners = a.owners.ids,
                    polygons = polygonsOf(a.land),
                    edge =
                        (0 until a.edge.numGeometries).map { n ->
                            a.edge
                                .getGeometryN(n)
                                .coordinates
                                .map { listOf(it.x, it.y) }
                        },
                    fromPercent = a.fromPercent,
                    toPercent = a.toPercent,
                    bounds = boundsOf(listOf(a.land)).orEmpty(),
                )
            },
        )
    }

    override suspend fun taken(since: Long) =
        answer("taken $since") {
            val seqs = TakenNotices.claimSeqs(state.effects.values, meId, since)
            TakenDto(
                state.claims.lastOrNull()?.seq ?: 0,
                polygons = if (seqs.isEmpty()) emptyList() else polygonsOf(takenLandOf(meId, seqs, state)),
            )
        }

    override suspend fun standingsGraph() = answer("graph") { graphsAt(now) }

    fun graphsAt(atMs: Long): StandingsGraphDto = graphsOf(state.timeline, atMs, players.map { it.id }, meId)

    private companion object {
        const val LOST_MS = 7 * 24 * 60 * 60_000L
    }
}

/** The world the phone holds of the log [claims] with [links] after a sync, as player [meId]. */
fun servedWorld(
    claims: List<ClaimDto>,
    links: List<LinkEventDto> = emptyList(),
    landmarks: List<LandmarkDto> = emptyList(),
    meId: String = "p1",
): ServerWorld = TestServer(replayed(claims, links, landmarks), meId, landmarks).world

/** The standings the server sends at [atMs] of the area [timeline] with the players [ids]. */
fun scoresOf(
    timeline: List<TimelineEntry>,
    atMs: Long,
    ids: Collection<String> = emptyList(),
    nextAging: AgingStepDto? = null,
    agingSoon: List<AgingStepDto> = emptyList(),
): ScoresDto {
    val season = Season.of(atMs)
    return ScoresDto(
        atMs,
        StandingsDto(season.key, false, Scoring.standings(timeline, season, atMs, ids).rows.map(::standingOf)),
        Scoring.history(timeline, atMs).map { s ->
            StandingsDto(s.season.key, s.final, s.rows.filter { it.shownTenths > 0 }.map(::standingOf), s.ended)
        },
        nextAging,
        agingSoon,
    )
}

/** The graphs the server sends at [atMs] of the area [timeline] with the players [ids], for [meId]. */
fun graphsOf(
    timeline: List<TimelineEntry>,
    atMs: Long,
    ids: Collection<String>,
    meId: String,
): StandingsGraphDto {
    val season = Season.of(atMs)
    val order = Scoring.standings(timeline, season, atMs, ids + meId).rows.map { it.playerId }
    return StandingsGraphDto(
        season.key,
        seasonGraph(timeline, season, atMs, order, meId)?.let(::graphOf),
        seasonGraph(timeline, season, atMs, order, meId, GraphKind.LAND)?.let(::graphOf),
    )
}

private fun graphOf(g: SeasonGraph) =
    SeasonGraphDto(g.timesMs, g.lines.map { GraphLineDto(it.playerId, it.values) }, g.dayStartsMs, g.yTicks)

/** [row] as the server sends it. */
fun standingOf(row: Standing): StandingDto {
    val b = row.breakdown
    val shown = b.shown(row.shownTenths)
    return StandingDto(
        row.rank,
        row.playerId,
        "",
        0,
        row.points,
        row.areaM2,
        shownTenths = row.shownTenths,
        bonusM2 = row.bonusM2,
        breakdown =
            BreakdownDto(
                b.land,
                b.agingCost,
                b.groupBonus,
                b.stealBonus,
                b.landmarks,
                shown.land,
                shown.agingCost,
                shown.groupBonus,
                shown.stealBonus,
                shown.landmarks,
            ),
    )
}

private fun landsOf(
    territory: Territory,
    atMs: Long,
) = mapLandsOf(territory, atMs).map {
    LandDto(
        owners = it.owners.ids,
        polygons = polygonsOf(it.land),
        areaM2 = it.areaM2,
        lastGainSeq = it.lastGainSeq,
        agingPercent = it.agingPercent,
    )
}

private fun badgesOf(territory: Territory) =
    territory.badgePoints().map { BadgeDto(it.owners.ids, it.lon, it.lat, it.areaM2) }

/** [land] as the server sends it. */
fun polygonsOf(land: MultiPolygon): List<List<List<List<Double>>>> =
    (0 until land.numGeometries).map { n ->
        val p = land.getGeometryN(n) as Polygon
        (listOf(p.exteriorRing) + (0 until p.numInteriorRing).map(p::getInteriorRingN)).map(::ringOf)
    }

private fun ringOf(r: LinearRing) = r.coordinates.map { listOf(round6(it.x), round6(it.y)) }

private fun round6(v: Double) = Math.round(v * 1e6) / 1e6
