package de.gebites.core.api

import de.gebites.core.RecordedRun
import de.gebites.core.TrackPoint
import kotlinx.serialization.Serializable
import java.text.Normalizer
import java.util.Locale

/**
 * A registered player as everybody sees it: no token. [createdAtMs] is when they joined the game, so a past season can
 * tell who was in it without scoring; an older server sends none.
 */
@Serializable
data class PlayerDto(
    val id: String,
    val name: String,
    val colorIndex: Int,
    val createdAtMs: Long? = null,
)

/**
 * `GET /api/v1/colors` (public): how many players use each palette colour, indexed by palette index. No names or
 * ids: First start suggests the least used colour before the player has a token.
 */
@Serializable
data class ColorUsageDto(
    val counts: List<Int>,
)

@Serializable
data class RegisterRequest(
    val name: String,
    val colorIndex: Int,
    val inviteCode: String,
    /**
     * A canonical lower-case UUID chosen by the phone and kept across retries: a repeat with the same id, name and
     * colour within an hour returns the same player (with another token), so a lost response does not burn the name.
     */
    val registrationId: String? = null,
    /** The name of the joining device ("Pixel 8"), for the list of my devices; an older app sends none. */
    val deviceLabel: String? = null,
)

/** `POST /api/v1/me/color`: your new colour, a palette index; colours may repeat. The answer is your [PlayerDto]. */
@Serializable
data class ColorChange(
    val colorIndex: Int,
)

/**
 * The new player and its bearer token; the token is shown once and only its hash is stored. [createdAtMs] is when the
 * player joined (earlier than now for another device of a player); an older server leaves it out.
 */
@Serializable
data class RegisterResponse(
    val player: PlayerDto,
    val token: String,
    val createdAtMs: Long? = null,
)

/**
 * A finished run sent to the server; [id] is a UUID string chosen by the phone (uploads are idempotent on it).
 * [segmentStarts] are the indices into [points] where the run resumed after a pause (see [RecordedRun]); no loop
 * closes across them. An older server ignores the key.
 */
@Serializable
data class RunUpload(
    val id: String,
    val startedAtMs: Long,
    val endedAtMs: Long,
    val points: List<TrackPoint>,
    val imported: Boolean = false,
    val segmentStarts: List<Int> = emptyList(),
)

/**
 * What the server did with a run: its loops (as [de.gebites.core.loop.LoopCount] counts them) and, with at least one
 * loop, the accepted claim and its effect.
 */
@Serializable
data class UploadResult(
    val runId: String,
    val loops: Int,
    val claim: ClaimDto? = null,
    val claimM2: Double = 0.0,
    /** New land, land taken from others included. */
    val gainedM2: Double = 0.0,
    val takenFrom: Map<String, Double> = emptyMap(),
    /** The group's root seq when the run was matched as joint. */
    val jointWith: Long? = null,
    /** The other co-owners of the shared part. */
    val sharedWith: List<String> = emptyList(),
    /** The area of the shared part. */
    val sharedM2: Double = 0.0,
    /** When the server took the run (the claim's acceptance); null from an older server. */
    val acceptedAtMs: Long? = null,
    /** The player deleted this run: it claims nothing and is never taken again (see [DeleteRunResult]). */
    val deleted: Boolean = false,
)

/**
 * `POST /api/v1/runs/{id}/delete`: the run [runId] is deleted (at [deletedAtMs]). Its claim [claimSeq], if it had one,
 * and its closing claim [closingSeq] (rule 21), if it was closed by hand, are retracted by `retract` link events:
 * replay skips them from the start. Pull the link events to see it.
 */
@Serializable
data class DeleteRunResult(
    val runId: String,
    val deletedAtMs: Long,
    val claimSeq: Long? = null,
    val closingSeq: Long? = null,
)

/**
 * `POST /api/v1/runs/{id}/close`: the loop of run [runId] closed by hand (rule 21). Asked again, the same [claim];
 * the other values are worked out anew then.
 * [claim] is the closing claim ([ClaimDto.closing]), [loops] what the line back added to the run's loop count, [lineM] that line's
 * length; the rest is the claim's effect as in [UploadResult].
 */
@Serializable
data class CloseRunResult(
    val runId: String,
    val claim: ClaimDto,
    val loops: Int,
    val lineM: Double,
    val claimM2: Double,
    /** New land, land taken from others included. */
    val gainedM2: Double,
    val takenFrom: Map<String, Double> = emptyMap(),
    val acceptedAtMs: Long,
)

/**
 * `GET /api/v1/runs/{id}/track`: the track of run [runId] of player [playerId] as it was uploaded ([points],
 * [segmentStarts]), for any player: everybody sees everything. [closingLine] is the straight line back of a run
 * closed by hand (rule 21), from its last point to where its last part began; empty for the others. 404 `no_run` for
 * an unknown run and a deleted one (its track is gone); an older server answers 404 `not_found` (no such route).
 */
@Serializable
data class RunTrackDto(
    val runId: String,
    val playerId: String,
    val startedAtMs: Long,
    val endedAtMs: Long,
    val points: List<TrackPoint>,
    val segmentStarts: List<Int> = emptyList(),
    val closingLine: List<TrackPoint> = emptyList(),
)

/** The codes with which the server refuses closing a run (rule 21). */
object CloseRefusals {
    /** 404: an unknown run or another player's. */
    const val NO_RUN = "no_run"

    /** 409: the run was deleted. */
    const val RUN_DELETED = "run_deleted"

    /** 409: more than 7 days after its sync, or its season is final (the window of rule 15). */
    const val CLOSE_CLOSED = "close_closed"

    /** 422: the run ends at its start, or the line back adds under 0.1 ha. */
    const val NOTHING_TO_CLOSE = "nothing_to_close"

    /** 400: the added land is too complex to store. */
    const val BAD_RUN = "bad_run"
}

/**
 * A row of the standings. [shownTenths] is the score as the phone shows it, in tenths (one decimal below 10 points,
 * see `shownTenths`), [bonusM2] the landmark bonus counted as land (20 ha per landmark held); an older server sends
 * neither. The app works both out itself; the web app takes them from here. [breakdown] is where the points come
 * from (the folded open row); an older server sends none.
 */
@Serializable
data class StandingDto(
    val rank: Int,
    val playerId: String,
    val name: String,
    val colorIndex: Int,
    val points: Long,
    val areaM2: Double,
    val shownTenths: Long? = null,
    val bonusM2: Double = 0.0,
    val breakdown: BreakdownDto? = null,
)

/**
 * Where a row's points come from, in exact points: [land] after aging (rule 30), what aging cost it ([agingCost], not
 * part of the sum), the [groupBonus] (rule 31), the [stealBonus] (rule 32) and the [landmarks] (rule 18); land and the
 * bonuses add up to the row's points. The `…Tenths` are the same as shown, in tenths of a point in the unit of the
 * row's [StandingDto.shownTenths] (tenths below 10 points, whole points above), and add up to it (see
 * `PointsBreakdown.shown`).
 */
@Serializable
data class BreakdownDto(
    val land: Double,
    val agingCost: Double,
    val groupBonus: Double,
    val stealBonus: Double,
    val landmarks: Double,
    val landTenths: Long,
    val agingCostTenths: Long,
    val groupBonusTenths: Long,
    val stealBonusTenths: Long,
    val landmarksTenths: Long,
)

/**
 * A season's standings, [season] as "2026-12": [ended] once its points no longer grow, [final] once it can no longer
 * change (48 hours after its end); ended but not final, it is provisional. An older server sends no [ended].
 */
@Serializable
data class StandingsDto(
    val season: String,
    val final: Boolean,
    val rows: List<StandingDto>,
    val ended: Boolean = final,
)

/**
 * `GET /api/v1/version` (public): the server's [version] and the oldest app version it still serves,
 * [minAppVersion], both as "major.minor.patch". An older server has no such route (404). See `versionVerdict`.
 */
@Serializable
data class VersionDto(
    val version: String,
    val minAppVersion: String,
)

/** Every error response: a stable [code] for the app and a [message] for humans. */
@Serializable
data class ErrorDto(
    val code: String,
    val message: String,
)

fun RecordedRun.toUpload(): RunUpload = RunUpload(id, startedAtMs, endedAtMs, points, imported, segmentStarts)

/** The codes with which the server refuses an uploaded run for good; the app gives a reason for each. */
object RunRefusals {
    /** Implausible times or places, a run too wide, or land too complex. */
    const val BAD_RUN = "bad_run"

    /** Another player uploaded a run with the same id. */
    const val RUN_CONFLICT = "run_conflict"

    /** The upload is above the server's size limit. */
    const val TOO_LARGE = "too_large"

    /** An import that ended 7 days ago or earlier. */
    const val STALE_IMPORT = "stale_import"

    /**
     * The server cannot work out the land beside the land there is now (503). Not for good, and not in [ALL]: the run
     * stays with who sent it, to be sent again later.
     */
    const val CLAIM_FAILED = "claim_failed"

    val ALL = setOf(BAD_RUN, RUN_CONFLICT, TOO_LARGE, STALE_IMPORT)
}

/** Limits shared by the server (enforced) and the app. */
object ApiLimits {
    const val MAX_NAME_CHARS = 16
    const val MAX_POINTS = 100_000

    /** The most segments starts (pauses) a run may have. */
    const val MAX_SEGMENTS = 1_000

    /** A run upload body: 100k points at about 60 bytes each, with room. */
    const val MAX_RUN_BYTES = 16 * 1024 * 1024

    /** A GPX file to import (100k points at about 150 bytes each, with room): the app's limit and the server's. */
    const val MAX_GPX_BYTES = 20 * 1024 * 1024

    /** Every other request body. */
    const val MAX_SMALL_BYTES = 4 * 1024

    /** A sync request: about 40 bytes for each part the phone holds. */
    const val MAX_SYNC_BYTES = 256 * 1024

    /** A joint link can be voided ("we didn't run together") this long after it was made (see `DisputeWindow`). */
    const val DISPUTE_WINDOW_MS = 24 * 60 * 60 * 1000L

    /** A run can be deleted this long after the server took it, until its season is final (see `RunDeletion`). */
    const val DELETE_WINDOW_MS = 7 * 24 * 60 * 60 * 1000L

    /** The most a run may span in latitude or in longitude (about 100 km): on foot, no continent-sized claims. */
    const val MAX_RUN_SPAN_DEG = 1.0

    /** Runs must stay within this latitude (the local projections get poor towards the poles). */
    const val MAX_RUN_LAT = 85.0

    /** A run's start and end lie from 2020-01-01 UTC on ... */
    const val EARLIEST_RUN_MS = 1_577_836_800_000L

    /** ... up to a day after the server's now (clocks drift, time zones get mixed up). */
    const val MAX_RUN_AHEAD_MS = 24 * 60 * 60 * 1000L

    /** The longest a run may last, start to end. */
    const val MAX_RUN_DURATION_MS = 7 * 24 * 60 * 60 * 1000L

    /**
     * Point times lie from the GPS epoch (1980-01-06 UTC) up to a year after the server's now. Looser than start and
     * end: recorded points carry the receiver's time, which can be off (week rollover, a future-dated fix).
     */
    const val EARLIEST_POINT_MS = 315_964_800_000L
    const val MAX_POINT_AHEAD_MS = 366 * 24 * 60 * 60 * 1000L

    /** A feedback report's request body, base64 pictures and run included. */
    const val MAX_FEEDBACK_BYTES = 4 * 1024 * 1024

    /** The most code points a feedback report's text may have. */
    const val MAX_FEEDBACK_TEXT_CHARS = 4_000

    /** The most lines of a feedback report's trail (recent screens and actions). */
    const val MAX_FEEDBACK_TRAIL = 50

    /** The most characters of one trail line. */
    const val MAX_FEEDBACK_TRAIL_LINE = 200

    /** Reports one player may send within 24 hours (rolling, by the server's clock). */
    const val FEEDBACK_PER_DAY = 20

    /** The most reports `GET /feedback/notices` answers a feedback admin. */
    const val FEEDBACK_NOTICES = 100
}

/** NEL: Unicode white space, but neither [Character.isWhitespace] nor [Character.isSpaceChar]. */
private const val NEXT_LINE = 0x85

/**
 * Unicode white space, checked per code point. No regex: Android's ICU engine rejects the `(?U)` flag, and phone and
 * server must agree on every name.
 */
private fun isWhite(cp: Int): Boolean = Character.isWhitespace(cp) || Character.isSpaceChar(cp) || cp == NEXT_LINE

/** [s] with every run of white space (Unicode, as names count it) turned into one space. */
internal fun collapseWhitespace(s: String): String {
    val out = StringBuilder(s.length)
    var inRun = false
    s.codePoints().forEach { cp ->
        if (isWhite(cp)) {
            if (!inRun) out.append(' ')
            inRun = true
        } else {
            out.appendCodePoint(cp)
            inRun = false
        }
    }
    return out.toString()
}

/** Character types a name must not contain: invisible, direction overrides, broken or unknown code points. */
private val FORBIDDEN_TYPES =
    setOf(
        Character.FORMAT,
        Character.SURROGATE,
        Character.PRIVATE_USE,
        Character.UNASSIGNED,
        Character.CONTROL,
    ).map { it.toInt() }.toSet()

/**
 * A player name as stored: NFKC normalised (so NFC/NFD forms and NBSP become one), trimmed, inner whitespace
 * collapsed to one space, 1 to [maxChars] code points ([ApiLimits.MAX_NAME_CHARS] for players; landmark names allow
 * more). Null when nothing valid is left or it holds a format (zero-width, direction override), surrogate, private
 * use, unassigned or control character.
 */
fun normalizeName(
    raw: String,
    maxChars: Int = ApiLimits.MAX_NAME_CHARS,
): String? {
    val name = collapseWhitespace(Normalizer.normalize(raw, Normalizer.Form.NFKC)).trim()
    val codePoints = name.codePointCount(0, name.length)
    if (codePoints !in 1..maxChars) return null
    if (name.codePoints().anyMatch { Character.getType(it) in FORBIDDEN_TYPES }) return null
    return name
}

/** The key names are unique by: NFKC plus case folding, so "Ann", "ANN" and "ａｎｎ" are one name. */
fun nameKey(name: String): String {
    val nfkc = Normalizer.normalize(name, Normalizer.Form.NFKC)
    val folded = nfkc.uppercase(Locale.ROOT).lowercase(Locale.ROOT)
    return Normalizer.normalize(folded, Normalizer.Form.NFKC)
}
