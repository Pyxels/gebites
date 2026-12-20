package de.gebites.server

import de.gebites.core.GebitesJson
import de.gebites.core.api.ApiLimits
import de.gebites.core.api.FeedbackDiagnostics
import de.gebites.core.api.FeedbackKind
import de.gebites.core.api.FeedbackNoticeDto
import de.gebites.core.api.FeedbackNoticesDto
import de.gebites.core.api.FeedbackResult
import de.gebites.core.api.FeedbackRun
import de.gebites.core.api.FeedbackTrailLine
import de.gebites.core.api.FeedbackUpload
import de.gebites.core.notify.FeedbackNotices
import de.gebites.core.score.SEASON_ZONE
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.slf4j.LoggerFactory
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

private val log = LoggerFactory.getLogger(FeedbackStore::class.java)

private val PrettyJson =
    Json(from = GebitesJson) {
        prettyPrint = true
    }

private val PNG_SIGNATURE = byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10)

private val REPORT_DIR = Regex("""^\d{4}-\d{2}-\d{2}-[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$""")

private const val TMP_PREFIX = ".tmp-"

/** The length of `yyyy-mm-dd-` before the id in a report directory's name. */
private const val DATE_PREFIX = 11

private const val DAY_MS = 24 * 60 * 60 * 1000L

/** What `report.json` holds: the report without its pictures and run (those are files beside it). */
@Serializable
data class StoredFeedback(
    val id: String,
    val receivedAtMs: Long,
    /** [receivedAtMs] as ISO 8601 with the offset of Europe/Berlin, for people reading the file. */
    val receivedAt: String,
    val playerId: String,
    val playerName: String,
    val kind: FeedbackKind,
    val text: String,
    val createdAtMs: Long,
    val diagnostics: FeedbackDiagnostics,
    val trail: List<FeedbackTrailLine> = emptyList(),
    val dropped: List<String> = emptyList(),
    /** The files beside `report.json`: screen.png, marked.png, run.json. */
    val files: List<String> = emptyList(),
)

/** The part of `report.json` the index needs. */
@Serializable
private data class StoredHead(
    val id: String,
    val playerId: String,
    val receivedAtMs: Long,
    val playerName: String = "",
    val kind: FeedbackKind = FeedbackKind.Other,
    val text: String = "",
)

/** A report the index knows: [playerId] is null when its `report.json` could not be read (owner unknown). */
private data class Entry(
    val playerId: String?,
    val receivedAtMs: Long,
)

/**
 * Feedback reports as plain files for the host: one directory per report, `<yyyy-mm-dd>-<id>/` under [dir], with
 * `report.json` and, when sent, `screen.png`, `marked.png` and `run.json`. The directories are the record: an index
 * of id, player and time is rebuilt from them at start and gives idempotency (on the report id), the rate limit
 * ([ApiLimits.FEEDBACK_PER_DAY] per player in 24 hours) and what feedback admins are told ([notices]). Its own lock,
 * so a large write never blocks the game.
 */
class FeedbackStore(
    private val dir: File,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val index = HashMap<String, Entry>()

    /** What feedback admins are told of each readable report, by id; read without the lock ([notices]). */
    private val noticesById = ConcurrentHashMap<String, FeedbackNoticeDto>()

    init {
        dir.mkdirs()
        dir.listFiles().orEmpty().forEach { child ->
            if (child.isDirectory && child.name.startsWith(TMP_PREFIX)) {
                child.deleteRecursively()
            } else if (child.isDirectory && REPORT_DIR.matches(child.name)) {
                try {
                    val head =
                        GebitesJson.decodeFromString(
                            StoredHead.serializer(),
                            child.resolve("report.json").readText(),
                        )
                    index[head.id] = Entry(head.playerId, head.receivedAtMs)
                    noticesById[head.id] =
                        noticeOf(head.id, head.playerId, head.playerName, head.kind, head.text, head.receivedAtMs)
                } catch (e: Exception) {
                    // Its id stays taken: a repeat is answered as a duplicate, never written twice
                    index[idOf(child)] = Entry(null, child.lastModified())
                    log.warn("Unreadable feedback report {}: {}", child.name, e.message)
                }
            }
        }
    }

    /**
     * Keeps report [r] from [player]. 400 `bad_feedback` when it breaks a limit, 409 `feedback_conflict` when another
     * player sent the same id, 429 `rate_limited` above the daily limit; a repeat from the same player is OK, as is a
     * repeat of a report whose owner is unknown (unreadable at start, or its directory there already).
     */
    @Synchronized
    fun save(
        player: PlayerRow,
        r: FeedbackUpload,
    ): FeedbackResult {
        val pictures = validate(r)
        index[r.id]?.let { known ->
            if (known.playerId != null && known.playerId != player.id) {
                throw ApiException(409, "feedback_conflict", "Another player's report")
            }
            return FeedbackResult(r.id, duplicate = true)
        }
        val now = clock()
        val recent = index.values.count { it.playerId == player.id && it.receivedAtMs > now - DAY_MS }
        if (recent >= ApiLimits.FEEDBACK_PER_DAY) {
            throw ApiException(429, "rate_limited", "At most ${ApiLimits.FEEDBACK_PER_DAY} reports a day")
        }
        val received = Instant.ofEpochMilli(now).atZone(SEASON_ZONE)
        val target = dir.resolve("${received.toLocalDate()}-${r.id}")
        if (target.exists()) {
            // Put there behind the index's back: kept as it is, the report counts as received
            index[r.id] = Entry(null, now)
            return FeedbackResult(r.id, duplicate = true)
        }
        val tmp = dir.resolve("$TMP_PREFIX${r.id}-${System.nanoTime()}")
        try {
            tmp.mkdirs()
            val files = mutableListOf<String>()
            pictures.screen?.let { write(tmp.resolve("screen.png"), it).also { files += "screen.png" } }
            pictures.marked?.let { write(tmp.resolve("marked.png"), it).also { files += "marked.png" } }
            r.run?.let { run ->
                write(
                    tmp.resolve("run.json"),
                    PrettyJson.encodeToString(FeedbackRun.serializer(), run).encodeToByteArray(),
                )
                files += "run.json"
            }
            val stored =
                StoredFeedback(
                    id = r.id,
                    receivedAtMs = now,
                    receivedAt = DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(received),
                    playerId = player.id,
                    playerName = player.name,
                    kind = r.kind,
                    text = r.text,
                    createdAtMs = r.createdAtMs,
                    diagnostics = r.diagnostics,
                    trail = r.trail,
                    dropped = r.dropped,
                    files = files,
                )
            write(
                tmp.resolve("report.json"),
                PrettyJson.encodeToString(StoredFeedback.serializer(), stored).encodeToByteArray(),
            )
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
            syncDirectory(dir)
        } catch (e: Exception) {
            tmp.deleteRecursively()
            throw e
        }
        index[r.id] = Entry(player.id, now)
        noticesById[r.id] = noticeOf(r.id, player.id, player.name, r.kind, r.text, now)
        log.info("Feedback {} from player {}", r.id, player.id)
        return FeedbackResult(r.id)
    }

    /**
     * The reports of players other than [playerId] received within [FeedbackNotices.WINDOW_MS] before [nowMs], newest
     * first, at most [ApiLimits.FEEDBACK_NOTICES]: what a feedback admin is told about (`GET /feedback/notices`, the
     * pushes). Their words as a preview only; never the pictures, run or details. A sender in [names] (id to name)
     * goes by that name, one renamed since; else by the name at sending. Not under the store's lock, so a large report
     * being written never holds it up.
     */
    fun notices(
        playerId: String,
        nowMs: Long = clock(),
        names: Map<String, String> = emptyMap(),
    ): List<FeedbackNoticeDto> =
        noticesById.values
            .filter { it.playerId != playerId && it.receivedAtMs > nowMs - FeedbackNotices.WINDOW_MS }
            .sortedWith(compareByDescending<FeedbackNoticeDto> { it.receivedAtMs }.thenByDescending { it.id })
            .take(ApiLimits.FEEDBACK_NOTICES)
            .map { notice -> names[notice.playerId]?.let { notice.copy(playerName = it) } ?: notice }

    /** `GET /feedback/notices` for [playerId], a feedback [admin] or not, at the store's clock; [names] as in [notices]. */
    fun answer(
        playerId: String,
        admin: Boolean,
        names: () -> Map<String, String> = { emptyMap() },
    ): FeedbackNoticesDto {
        val now = clock()
        return FeedbackNoticesDto(admin, if (admin) notices(playerId, now, names()) else emptyList(), now)
    }

    private fun noticeOf(
        id: String,
        playerId: String,
        playerName: String,
        kind: FeedbackKind,
        text: String,
        receivedAtMs: Long,
    ) = FeedbackNoticeDto(id, playerId, playerName, kind, FeedbackNotices.preview(text), receivedAtMs)

    private class Pictures(
        val screen: ByteArray?,
        val marked: ByteArray?,
    )

    private fun validate(r: FeedbackUpload): Pictures {
        fun bad(why: String): Nothing = throw ApiException(400, "bad_feedback", why)
        if (!isCanonicalUuid(r.id)) bad("The report id is no UUID")
        if (r.text.codePointCount(0, r.text.length) > ApiLimits.MAX_FEEDBACK_TEXT_CHARS) {
            bad("The text is longer than ${ApiLimits.MAX_FEEDBACK_TEXT_CHARS} characters")
        }
        if (r.trail.size >
            ApiLimits.MAX_FEEDBACK_TRAIL
        ) {
            bad("The trail has more than ${ApiLimits.MAX_FEEDBACK_TRAIL} lines")
        }
        if (r.trail.any { it.what.length > ApiLimits.MAX_FEEDBACK_TRAIL_LINE }) bad("A trail line is too long")
        if ((r.run?.points?.size ?: 0) >
            ApiLimits.MAX_POINTS
        ) {
            bad("The run has more than ${ApiLimits.MAX_POINTS} points")
        }

        fun png(
            base64: String?,
            name: String,
        ): ByteArray? {
            base64 ?: return null
            val bytes =
                try {
                    Base64.getDecoder().decode(base64)
                } catch (_: IllegalArgumentException) {
                    bad("The $name picture is no base64")
                }
            if (bytes.size < PNG_SIGNATURE.size || !bytes.copyOf(PNG_SIGNATURE.size).contentEquals(PNG_SIGNATURE)) {
                bad("The $name picture is no PNG")
            }
            return bytes
        }
        return Pictures(png(r.screenPng, "screen"), png(r.markedPng, "marked"))
    }

    /** The directory's entries on disk (the move above), where the file system allows it. */
    private fun syncDirectory(directory: File) {
        try {
            FileChannel.open(directory.toPath(), StandardOpenOption.READ).use { it.force(true) }
        } catch (_: IOException) {
            // Some file systems refuse to sync a directory: the move stands anyway
        } catch (_: UnsupportedOperationException) {
            // Neither can every platform
        }
    }

    private fun idOf(reportDir: File): String = reportDir.name.substring(DATE_PREFIX)

    private fun write(
        file: File,
        bytes: ByteArray,
    ) {
        FileOutputStream(file).use { out ->
            out.write(bytes)
            out.fd.sync()
        }
    }
}
