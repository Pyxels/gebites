package de.gebites.core.sync

import de.gebites.core.GebitesJson
import de.gebites.core.api.ClaimFactsDto
import de.gebites.core.api.LandDto
import de.gebites.core.api.LostDto
import de.gebites.core.api.MapViewDto
import de.gebites.core.api.PhotoReactionsDto
import de.gebites.core.api.ScoresDto
import de.gebites.core.api.SyncDto
import de.gebites.core.api.SyncPartDto
import de.gebites.core.api.SyncRequest
import java.security.MessageDigest

/**
 * The world as the phone shows it, put together again from its parts. [reactions] is null from a server older than
 * them.
 */
data class SyncedWorld(
    val map: MapViewDto,
    val facts: ClaimFactsDto,
    val scores: ScoresDto,
    val lost: LostDto?,
    val reactions: List<PhotoReactionsDto>? = null,
)

/**
 * The world cut into the parts of a sync, and put together again. A new claim changes the land of the owners it is
 * about and the last claims, so only those are sent again, however long the log is.
 */
object SyncParts {
    const val MAP = "map"
    const val PEOPLE = "people"
    const val MINE = "mine"
    const val SCORES = "scores"
    const val PAST = "past"
    const val AGING = "aging"
    const val LOST = "lost"
    const val REACTIONS = "reactions"

    /** How many seqs the claims of one part span. */
    const val CLAIMS_PER_PART = 64L

    private const val TAG_BYTES = 8
    private val NAME = Regex("[a-z0-9-]{1,40}")

    /** Whether [name] can be one of a part; the phone names its files so. */
    fun isName(name: String): Boolean = NAME.matches(name)

    /** [part] with the tag of what it holds. */
    fun tagged(part: SyncPartDto): SyncPartDto =
        part.copy(tag = hash(GebitesJson.encodeToString(SyncPartDto.serializer(), part.copy(tag = ""))))

    private fun hash(text: String): String =
        MessageDigest
            .getInstance("SHA-256")
            .digest(text.toByteArray())
            .take(TAG_BYTES)
            .joinToString("") { "%02x".format(it) }

    /** The land, one part per owner set. */
    fun ofLands(lands: List<LandDto>): Map<String, SyncPartDto> =
        lands.groupBy { it.owners }.entries.associate { (owners, theirs) ->
            "land-${hash(owners.joinToString(","))}" to tagged(SyncPartDto(lands = theirs))
        }

    /** What the claims did, by their seq: everything of [facts] that is the same for every player. */
    fun ofClaims(facts: ClaimFactsDto): Map<String, SyncPartDto> {
        fun part(seq: Long) = Math.floorDiv(seq, CLAIMS_PER_PART)

        fun <V> Map<Long, V>.cut() = entries.groupBy({ part(it.key) }, { it.key to it.value })

        val claims = facts.claims.groupBy { part(it.seq) }
        val effects = facts.effects.groupBy { part(it.seq) }
        val links = facts.links.groupBy { part(it.claimSeq) }
        val groups = facts.groups.cut()
        val linkedAt = facts.linkedAt.cut()
        val rootSharedM2 = facts.rootSharedM2.cut()
        val groupM2 = facts.groupM2.cut()
        val all =
            listOf(
                claims,
                effects,
                links,
                groups,
                linkedAt,
                rootSharedM2,
                groupM2,
            ).flatMapTo(sortedSetOf()) { it.keys }
        return all.associate { n ->
            val some =
                ClaimFactsDto(
                    claims = claims[n].orEmpty(),
                    effects = effects[n].orEmpty(),
                    links = links[n].orEmpty(),
                    groups = groups[n].orEmpty().toMap(),
                    linkedAt = linkedAt[n].orEmpty().toMap(),
                    rootSharedM2 = rootSharedM2[n].orEmpty().toMap(),
                    groupM2 = groupM2[n].orEmpty().toMap(),
                )
            "claims-$n" to tagged(SyncPartDto(facts = some))
        }
    }

    /** What [facts] tell only the player asking. */
    fun ofMine(facts: ClaimFactsDto): SyncPartDto =
        tagged(
            SyncPartDto(
                facts =
                    ClaimFactsDto(
                        joinRequests = facts.joinRequests,
                        overlapsM2 = facts.overlapsM2,
                        askJoin = facts.askJoin,
                        news = facts.news,
                    ),
            ),
        )

    /** The standings; those of past seasons and the aging change far less often than the points of now. */
    fun ofScores(scores: ScoresDto): Map<String, SyncPartDto> =
        mapOf(
            SCORES to
                tagged(
                    SyncPartDto(scores = scores.copy(past = emptyList(), nextAging = null, agingSoon = emptyList())),
                ),
            PAST to tagged(SyncPartDto(past = scores.past)),
            AGING to tagged(SyncPartDto(aging = scores.nextAging, agingSoon = scores.agingSoon)),
        )

    /** The map without its lands ([ofLands]) and tracks; the players and landmarks apart, as no claim changes them. */
    fun ofMap(map: MapViewDto): Map<String, SyncPartDto> {
        val bare = map.copy(lands = emptyList(), tracks = emptyMap())
        val people = bare.copy(lastSeq = 0, atMs = 0, badges = emptyList(), holders = emptyList())
        return mapOf(
            MAP to tagged(SyncPartDto(map = bare.copy(players = emptyList(), landmarks = emptyList()))),
            PEOPLE to tagged(SyncPartDto(map = people)),
        )
    }

    /** What to answer to [request] when [parts] are all there is. */
    fun answer(
        parts: Map<String, SyncPartDto>,
        request: SyncRequest,
    ): SyncDto =
        SyncDto(parts.mapValues { (name, part) -> if (request.have[name] == part.tag) SyncPartDto(part.tag) else part })

    /**
     * The parts after [answer] for a phone that asked [request] and holds [held]; null when the answer leaves out a
     * part that is not held, or names one or its tag as none is named.
     */
    fun merge(
        held: Map<String, SyncPartDto>,
        request: SyncRequest,
        answer: SyncDto,
    ): Map<String, SyncPartDto>? {
        val next = LinkedHashMap<String, SyncPartDto>()
        for ((name, part) in answer.parts) {
            if (!isName(name) || !isName(part.tag)) return null
            val unchanged = request.have[name] == part.tag
            next[name] = if (unchanged) held[name]?.takeIf { it.tag == part.tag } ?: return null else part
        }
        if (!request.lost) {
            held.filterValues { it.lost != null }.forEach { (name, part) ->
                next.putIfAbsent(name, part)
            }
        }
        return next
    }

    /**
     * The world [parts] hold; null when they hold no map or no standings. Everything that is a list is taken from all
     * parts, whatever they are called, so a later server can cut them finer without another version of the app.
     */
    fun world(parts: Map<String, SyncPartDto>): SyncedWorld? {
        val all = parts.values
        val maps = all.mapNotNull { it.map }.ifEmpty { return null }
        val scores = all.firstNotNullOfOrNull { it.scores } ?: return null
        val lands = all.flatMap { it.lands.orEmpty() }
        return SyncedWorld(
            map =
                MapViewDto(
                    lastSeq = maps.maxOf { it.lastSeq },
                    // The newest on top, as the server gives them
                    lands = lands.sortedWith(compareBy({ it.lastGainSeq }, { it.owners.joinToString() })),
                    badges = maps.flatMap { it.badges },
                    holders = maps.flatMap { it.holders },
                    players = maps.flatMap { it.players },
                    landmarks = maps.flatMap { it.landmarks },
                    tracks = emptyMap(),
                    atMs = maps.maxOf { it.atMs },
                ),
            facts = factsOf(all.mapNotNull { it.facts }),
            scores =
                scores.copy(
                    past = all.flatMap { it.past.orEmpty() },
                    nextAging = all.firstNotNullOfOrNull { it.aging },
                    agingSoon = all.flatMap { it.agingSoon.orEmpty() },
                ),
            lost = all.mapNotNull { it.lost }.ifEmpty { null }?.let { l -> LostDto(l.flatMap { it.polygons }) },
            reactions = all.mapNotNull { it.reactions }.ifEmpty { null }?.flatten(),
        )
    }

    private fun factsOf(some: List<ClaimFactsDto>): ClaimFactsDto {
        fun <K, V> all(of: (ClaimFactsDto) -> Map<K, V>): Map<K, V> =
            some.flatMap { of(it).entries }.associate { it.key to it.value }

        return ClaimFactsDto(
            claims = some.flatMap { it.claims }.sortedBy { it.seq },
            effects = some.flatMap { it.effects }.sortedBy { it.seq },
            links = some.flatMap { it.links }.sortedBy { it.seq },
            groups = all { it.groups },
            linkedAt = all { it.linkedAt },
            rootSharedM2 = all { it.rootSharedM2 },
            groupM2 = all { it.groupM2 },
            joinRequests = some.flatMap { it.joinRequests },
            overlapsM2 = all { it.overlapsM2 },
            askJoin = some.flatMap { it.askJoin },
            news = all { it.news },
        )
    }
}
