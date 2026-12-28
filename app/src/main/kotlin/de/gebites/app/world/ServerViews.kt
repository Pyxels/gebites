package de.gebites.app.world

import de.gebites.app.account.Identity
import de.gebites.app.logWarn
import de.gebites.app.net.ApiError
import de.gebites.app.net.GebitesApi
import de.gebites.core.api.AgedDto
import de.gebites.core.api.ClaimDto
import de.gebites.core.api.FreshDto
import de.gebites.core.api.HistoryFrameDto
import de.gebites.core.api.LandStoryDto
import de.gebites.core.api.PlayerViewDto
import de.gebites.core.api.RunDetailDto
import de.gebites.core.api.StandingDto
import de.gebites.core.api.StandingsGraphDto
import de.gebites.core.api.TakenDto
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.StateFlow

/** What the server said when asked for something: the answer, or [Failed] (offline, an error, no account). */
sealed interface Fetched<out T> {
    data class Ok<T>(
        val value: T,
    ) : Fetched<T>

    data object Failed : Fetched<Nothing>
}

/** The answer, null when there is none. */
fun <T> Fetched<T>.orNull(): T? = (this as? Fetched.Ok)?.value

/**
 * What the phone asks the server for when it is looked at, as it needs the past or the land of a claim: none of it
 * is kept, so it needs a connection. The defaults answer nothing, so fakes only give what a test is about.
 */
interface ServerViews {
    /** The story of the land at ([lon], [lat]), up to claim [seq] when given; null when nobody holds it. */
    suspend fun landStory(
        lon: Double,
        lat: Double,
        seq: Long? = null,
    ): Fetched<LandStoryDto?> = Fetched.Failed

    /** The detail of run [runId], with the land it claimed. */
    suspend fun run(runId: String): Fetched<RunDetailDto> = Fetched.Failed

    /** The player view of [playerId] with the row of claim [selected]. */
    suspend fun player(
        playerId: String,
        selected: Long,
    ): Fetched<PlayerViewDto> = Fetched.Failed

    /** The world right after claim [seq] (0: before the first), with the standings at [atMs] (null: at that claim). */
    suspend fun historyAt(
        seq: Long,
        atMs: Long? = null,
    ): Fetched<HistoryFrameDto> = Fetched.Failed

    /** The standings [atMs], right after claim [seq] or later. */
    suspend fun standingsAt(
        seq: Long,
        atMs: Long,
    ): Fetched<List<StandingDto>> = Fetched.Failed

    /** The land of the claims after [since] as it survives. */
    suspend fun fresh(since: Long): Fetched<FreshDto> = Fetched.Failed

    /** Claim [seq] with the land its loops enclose; null when it does not count any more. */
    suspend fun claim(seq: Long): Fetched<ClaimDto?> = Fetched.Failed

    /** The land in [bbox] (west, south, east, north) that reached another aging step between [since] and [atMs]. */
    suspend fun aged(
        since: Long,
        atMs: Long,
        bbox: List<Double>,
    ): Fetched<AgedDto> = Fetched.Failed

    /** The land others took from me after claim [since]. */
    suspend fun taken(since: Long): Fetched<TakenDto> = Fetched.Failed

    /** The current season over time. */
    suspend fun standingsGraph(): Fetched<StandingsGraphDto> = Fetched.Failed

    companion object {
        /** A server that never answers. */
        val NONE = object : ServerViews {}
    }
}

/**
 * [ServerViews] of the server of the account of [identity]; a 401 is left to the next sync to find. The calls run in
 * [scope], so a caller that gives up (another tap, a time limit) goes on at once and the call ends by itself.
 */
class ApiViews(
    private val scope: CoroutineScope,
    private val identity: StateFlow<Identity?>,
    private val apiFor: (String, String?) -> GebitesApi,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    /** The claim or run asked about is gone (deleted): the phone's world is behind the server's. */
    private val onGone: () -> Unit = {},
) : ServerViews {
    override suspend fun landStory(
        lon: Double,
        lat: Double,
        seq: Long?,
    ) = ask("Land story") { it.landStory(lon, lat, seq) }

    override suspend fun run(runId: String) = ask("Run $runId") { it.runView(runId) }

    override suspend fun player(
        playerId: String,
        selected: Long,
    ) = ask("Player view") { it.playerView(playerId, selected) }

    override suspend fun historyAt(
        seq: Long,
        atMs: Long?,
    ) = ask("History") { it.historyAt(seq, atMs) }

    override suspend fun standingsAt(
        seq: Long,
        atMs: Long,
    ) = ask("Standings then") { it.historyAt(seq, atMs, land = false).standings }

    override suspend fun fresh(since: Long) = ask("Fresh land") { it.freshView(since) }

    override suspend fun claim(seq: Long) =
        ask("Claim $seq") { api -> api.claims(seq - 1, 1).firstOrNull { it.seq == seq && !it.retracted } }

    override suspend fun aged(
        since: Long,
        atMs: Long,
        bbox: List<Double>,
    ) = ask("Aged land") { it.agedView(since, atMs, bbox) }

    override suspend fun taken(since: Long) = ask("Land taken") { it.takenView(since) }

    override suspend fun standingsGraph() = ask("Standings graph") { it.standingsGraph() }

    private suspend fun <T> ask(
        what: String,
        call: (GebitesApi) -> T,
    ): Fetched<T> {
        val me = identity.value ?: return Fetched.Failed
        return scope
            .async(io) {
                try {
                    val answer = call(apiFor(me.serverUrl, me.token))
                    // Another account by now
                    if (identity.value?.playerId == me.playerId) Fetched.Ok(answer) else Fetched.Failed
                } catch (e: ApiError) {
                    logWarn("ServerViews", "$what not fetched", e)
                    if (e is ApiError.Http && e.code in GONE) onGone()
                    Fetched.Failed
                }
            }.await()
    }

    private companion object {
        val GONE = setOf("no_claim", "no_run")
    }
}
