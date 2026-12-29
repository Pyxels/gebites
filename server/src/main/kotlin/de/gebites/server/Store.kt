package de.gebites.server

import de.gebites.core.GebitesJson
import de.gebites.core.TrackPoint
import de.gebites.core.api.DeviceLimits
import de.gebites.core.api.FollowedDto
import de.gebites.core.api.LandmarkDto
import de.gebites.core.api.LandmarkPhotoDto
import de.gebites.core.api.LandmarkVoteDto
import de.gebites.core.api.LinkEventDto
import de.gebites.core.api.PhotoReactionDto
import de.gebites.core.api.nameKey
import de.gebites.core.geo.Areas
import de.gebites.core.geo.GeoCodec
import de.gebites.core.loop.ClaimTrim
import de.gebites.core.loop.LoopCount
import de.gebites.core.score.Season
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import org.slf4j.LoggerFactory
import java.io.File
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.PosixFilePermissions
import java.sql.Connection
import java.sql.DriverManager
import java.sql.ResultSet
import java.sql.SQLException
import java.sql.Types
import java.util.Locale

/** A player as stored. Tokens live in their own table (a player can hold several). */
data class PlayerRow(
    val id: String,
    val name: String,
    val colorIndex: Int,
    val createdAtMs: Long,
    /** SHA-256 (hex) of the phone's registration id, for a retried register; null when registered without one. */
    val registrationHash: String? = null,
    /** Told of other players' feedback reports (rule 16); only the host sets it, with the admin command. */
    val feedbackAdmin: Boolean = false,
)

/**
 * A bearer token as stored: its SHA-256 (hex), never the token itself. Every token is a device of its player (concept
 * rule 22): [id] names it in the API, [label] is the name the device sent, [lastSeenAtMs] when it was last used (kept
 * at most hourly; null for a token not used since devices were introduced).
 */
data class TokenRow(
    val tokenHash: String,
    val playerId: String,
    val createdAtMs: Long,
    val id: String,
    val label: String = DeviceLimits.DEFAULT_LABEL,
    val lastSeenAtMs: Long? = null,
)

/** The owner, loop count, upload time and deletion of a stored run, without its track. */
data class RunRef(
    val playerId: String,
    val loops: Int,
    val uploadedAtMs: Long,
    /** When its player deleted it; null while it counts. */
    val deletedAtMs: Long? = null,
)

/** A stored run's times, without its track: what the web app's views and the GPX preview need. */
data class RunInfoRow(
    val id: String,
    val startedAtMs: Long,
    val endedAtMs: Long,
    val uploadedAtMs: Long,
    val imported: Boolean,
    /** Where an import came from when the server fetched it (`garmin`, `polar`); null for an upload. */
    val source: String? = null,
)

/**
 * A stored run; [trackJson] is the uploaded points as JSON and [segmentStarts] where it resumed after a pause, so the
 * raw input can be detected again.
 */
data class RunRow(
    val id: String,
    val playerId: String,
    val startedAtMs: Long,
    val endedAtMs: Long,
    val uploadedAtMs: Long,
    val imported: Boolean,
    val loops: Int,
    val trackJson: String,
    val segmentStarts: List<Int> = emptyList(),
    /** Where an import came from when the server fetched it (`garmin`, `polar`); null for an upload. */
    val source: String? = null,
)

/** A stored claim: [geometryJson] is the `ClaimDto.coordinates` JSON; [jointWith]/[jointKind] as in `ClaimDto`. */
data class ClaimRow(
    val seq: Long,
    val playerId: String,
    val runId: String,
    val acceptedAtMs: Long,
    val geometryJson: String,
    val jointWith: Long? = null,
    val jointKind: String? = null,
    /** Its run was deleted: the claim is retracted and [geometryJson] is blanked ("[]"). */
    val retracted: Boolean = false,
    /** It closes the loop of its run by hand (rule 21), besides the run's own claim; as in `ClaimDto`. */
    val closing: Boolean = false,
    /** When its run ended; as in `ClaimDto`. */
    val runEndedAtMs: Long? = null,
)

/** How long a landmark picture's upload is noted: the daily limit looks back a day. */
private const val UPLOADS_KEPT_MS = 24 * 60 * 60 * 1000L

/**
 * The SQLite database: one connection, plain JDBC, WAL. Blocking and not thread-safe: [GameService] serialises every
 * call. The claims table is append-only; a deleted run keeps its claim rows, retracted by link events, but its track
 * and its claims' geometry are blanked so nobody can read them any more, and one migration took the thin parts off the
 * claims of open seasons. A run has at most one claim of its own and one closing claim (rule 21).
 */
class Store private constructor(
    private val connection: Connection,
) : AutoCloseable {
    /**
     * Inserts a player with its first token, followed from now on by those who follow new players
     * ([setFollowsNewPlayers]), in one transaction.
     */
    fun insertPlayer(
        p: PlayerRow,
        token: TokenRow,
    ): Unit =
        transaction {
            connection
                .prepareStatement(
                    "INSERT INTO players(id, name, name_key, color, created_at, registration_hash) " +
                        "VALUES (?, ?, ?, ?, ?, ?)",
                ).use { st ->
                    st.setString(1, p.id)
                    st.setString(2, p.name)
                    st.setString(3, nameKey(p.name))
                    st.setInt(4, p.colorIndex)
                    st.setLong(5, p.createdAtMs)
                    st.setString(6, p.registrationHash)
                    st.executeUpdate()
                }
            insertTokenRow(token)
            connection
                .prepareStatement(
                    "INSERT INTO follows(follower_id, player_id, at) " +
                        "SELECT id, ?, ? FROM players WHERE follows_new = 1 AND id <> ?",
                ).use { st ->
                    st.setString(1, p.id)
                    st.setLong(2, p.createdAtMs)
                    st.setString(3, p.id)
                    st.executeUpdate()
                }
        }

    /** Adds a token for an existing player; earlier tokens stay valid. */
    fun insertToken(token: TokenRow) {
        insertTokenRow(token)
    }

    private fun insertTokenRow(t: TokenRow) {
        connection
            .prepareStatement(
                "INSERT INTO tokens(token_hash, player_id, created_at, id, label, last_seen_at) " +
                    "VALUES (?, ?, ?, ?, ?, ?)",
            ).use {
                it.setString(1, t.tokenHash)
                it.setString(2, t.playerId)
                it.setLong(3, t.createdAtMs)
                it.setString(4, t.id)
                it.setString(5, t.label)
                if (t.lastSeenAtMs == null) it.setNull(6, Types.INTEGER) else it.setLong(6, t.lastSeenAtMs)
                it.executeUpdate()
            }
    }

    /** Notes that the token hashed [tokenHash] was used at [atMs]. */
    fun touchToken(
        tokenHash: String,
        atMs: Long,
    ) {
        connection.prepareStatement("UPDATE tokens SET last_seen_at = ? WHERE token_hash = ?").use { st ->
            st.setLong(1, atMs)
            st.setString(2, tokenHash)
            st.executeUpdate()
        }
    }

    /**
     * Signs one device out: deletes the token hashed [tokenHash] and the pairing codes that device made and nobody used
     * yet, in one transaction. Returns whether the token was there.
     */
    fun deleteToken(tokenHash: String): Boolean =
        transaction {
            val id =
                connection.prepareStatement("SELECT id FROM tokens WHERE token_hash = ?").use { st ->
                    st.setString(1, tokenHash)
                    st.executeQuery().use { rs -> if (rs.next()) rs.getString(1) else null }
                } ?: return@transaction false
            connection.prepareStatement("DELETE FROM pairings WHERE device_id = ? AND used_at IS NULL").use { st ->
                st.setString(1, id)
                st.executeUpdate()
            }
            // A signed-out phone can no longer say it gave its Garmin key up
            connection.prepareStatement("DELETE FROM garmin_phones WHERE device_id = ?").use { st ->
                st.setString(1, id)
                st.executeUpdate()
            }
            // A signed-out device gets no more pushes
            connection.prepareStatement("DELETE FROM push_subscriptions WHERE device_id = ?").use { st ->
                st.setString(1, id)
                st.executeUpdate()
            }
            connection.prepareStatement("DELETE FROM tokens WHERE token_hash = ?").use { st ->
                st.setString(1, tokenHash)
                st.executeUpdate() == 1
            }
        }

    /** Sets player [id]'s colour; the player must exist. */
    fun updateColor(
        id: String,
        colorIndex: Int,
    ) {
        val changed =
            connection.prepareStatement("UPDATE players SET color = ? WHERE id = ?").use { st ->
                st.setInt(1, colorIndex)
                st.setString(2, id)
                st.executeUpdate()
            }
        check(changed == 1) { "no player $id" }
    }

    fun loadPlayers(): List<PlayerRow> =
        query(
            "SELECT id, name, color, created_at, registration_hash, feedback_admin FROM players ORDER BY created_at, id",
        ) {
            PlayerRow(it.getString(1), it.getString(2), it.getInt(3), it.getLong(4), it.getString(5), it.getInt(6) == 1)
        }

    fun loadTokens(): List<TokenRow> =
        query("SELECT token_hash, player_id, created_at, id, label, last_seen_at FROM tokens ORDER BY created_at") {
            TokenRow(
                it.getString(1),
                it.getString(2),
                it.getLong(3),
                it.getString(4),
                it.getString(5),
                it.getLong(6).takeUnless { _ -> it.wasNull() },
            )
        }

    /** Who uploaded the run [id], how many loops it had, when, and whether it is deleted; null when unknown. */
    fun findRunRef(id: String): RunRef? =
        connection
            .prepareStatement("SELECT player_id, loops, uploaded_at, deleted_at FROM runs WHERE id = ?")
            .use { st ->
                st.setString(1, id)
                st.executeQuery().use { rs ->
                    if (rs.next()) {
                        RunRef(rs.getString(1), rs.getInt(2), rs.getLong(3), rs.getLong(4).takeUnless { rs.wasNull() })
                    } else {
                        null
                    }
                }
            }

    /**
     * Deletes run [runId] at [atMs] in one transaction: marks the run and blanks its track, blanks the geometry of each
     * of its claims [claimSeqs] (its own first, then its closing claim) and appends a `retract` link event for each, in
     * that order, and closes the open join requests [closeRequests] as expired. Returns the events' seqs, empty without
     * claims.
     */
    fun deleteRun(
        runId: String,
        claimSeqs: List<Long>,
        playerId: String,
        atMs: Long,
        closeRequests: List<String> = emptyList(),
    ): List<Long> =
        transaction {
            val changed =
                connection
                    .prepareStatement(
                        "UPDATE runs SET deleted_at = ?, track_json = '[]', segment_starts = '[]' " +
                            "WHERE id = ? AND deleted_at IS NULL",
                    ).use {
                        it.setLong(1, atMs)
                        it.setString(2, runId)
                        it.executeUpdate()
                    }
            check(changed == 1) { "no undeleted run $runId" }
            closeRequests.forEach { setJoinRequestStatus(it, "expired", atMs) }
            claimSeqs.map { seq ->
                val blanked =
                    connection
                        .prepareStatement(
                            "UPDATE claims SET geometry_json = '[]' WHERE seq = ? AND run_id = ?",
                        ).use {
                            it.setLong(1, seq)
                            it.setString(2, runId)
                            it.executeUpdate()
                        }
                check(blanked == 1) { "claim $seq is not of run $runId" }
                insertLinkEvent("retract", seq, null, playerId, atMs)
            }
        }

    /** The ids of the runs uploaded from [fromMs] up to before [toMs] that are not deleted, in upload order. */
    fun runIdsUploaded(
        fromMs: Long,
        toMs: Long,
    ): List<String> =
        connection
            .prepareStatement(
                "SELECT id FROM runs WHERE uploaded_at >= ? AND uploaded_at < ? AND deleted_at IS NULL " +
                    "ORDER BY uploaded_at, id",
            ).use { st ->
                st.setLong(1, fromMs)
                st.setLong(2, toMs)
                st.executeQuery().use { rs -> buildList { while (rs.next()) add(rs.getString(1)) } }
            }

    fun findRun(id: String): RunRow? =
        connection
            .prepareStatement(
                "SELECT id, player_id, started_at, ended_at, uploaded_at, imported, loops, track_json, " +
                    "segment_starts, source FROM runs WHERE id = ?",
            ).use { st ->
                st.setString(1, id)
                st.executeQuery().use { rs -> if (rs.next()) runRow(rs) else null }
            }

    /**
     * Inserts [run] and, when given, its claim in one transaction; returns the claim's seq (null without a claim).
     * Nothing is written when any insert fails.
     */
    fun insertRun(
        run: RunRow,
        claim: ClaimInsert?,
    ): Long? =
        transaction {
            connection
                .prepareStatement(
                    "INSERT INTO runs(id, player_id, started_at, ended_at, uploaded_at, imported, loops, track_json, " +
                        "segment_starts, source) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                ).use { st ->
                    st.setString(1, run.id)
                    st.setString(2, run.playerId)
                    st.setLong(3, run.startedAtMs)
                    st.setLong(4, run.endedAtMs)
                    st.setLong(5, run.uploadedAtMs)
                    st.setInt(6, if (run.imported) 1 else 0)
                    st.setInt(7, run.loops)
                    st.setString(8, run.trackJson)
                    st.setString(9, GebitesJson.encodeToString(startsSerializer, run.segmentStarts))
                    st.setString(10, run.source)
                    st.executeUpdate()
                }
            claim?.let { c ->
                connection
                    .prepareStatement(
                        "INSERT INTO claims(player_id, run_id, accepted_at, geometry_json, joint_with, joint_kind) " +
                            "VALUES (?, ?, ?, ?, ?, ?) RETURNING seq",
                    ).use { st ->
                        st.setString(1, run.playerId)
                        st.setString(2, run.id)
                        st.setLong(3, c.acceptedAtMs)
                        st.setString(4, c.geometryJson)
                        st.setObject(5, c.jointWith)
                        st.setString(6, c.jointKind)
                        st.executeQuery().use { rs ->
                            check(rs.next()) { "no seq returned" }
                            rs.getLong(1)
                        }
                    }
            }
        }

    /**
     * Inserts the closing claim (rule 21) of run [runId], which must exist; returns its seq. Fails on a run closed
     * already (the unique index on run and marker).
     */
    fun insertClosingClaim(
        runId: String,
        playerId: String,
        acceptedAtMs: Long,
        geometryJson: String,
    ): Long =
        connection
            .prepareStatement(
                "INSERT INTO claims(player_id, run_id, accepted_at, geometry_json, closing) " +
                    "VALUES (?, ?, ?, ?, 1) RETURNING seq",
            ).use { st ->
                st.setString(1, playerId)
                st.setString(2, runId)
                st.setLong(3, acceptedAtMs)
                st.setString(4, geometryJson)
                st.executeQuery().use { rs ->
                    check(rs.next()) { "no seq returned" }
                    rs.getLong(1)
                }
            }

    /** Every claim, in seq order; those of deleted runs marked retracted. */
    fun loadClaims(): List<ClaimRow> =
        query(
            "SELECT c.seq, c.player_id, c.run_id, c.accepted_at, c.geometry_json, c.joint_with, c.joint_kind, " +
                "r.deleted_at IS NOT NULL, c.closing, r.ended_at FROM claims c JOIN runs r ON r.id = c.run_id ORDER BY c.seq",
        ) {
            ClaimRow(
                it.getLong(1),
                it.getString(2),
                it.getString(3),
                it.getLong(4),
                it.getString(5),
                it.getLong(6).takeUnless { _ -> it.wasNull() },
                it.getString(7),
                it.getInt(8) != 0,
                it.getInt(9) != 0,
                it.getLong(10),
            )
        }

    /** Appends a link event (`void`, `join` or `retract`) for claim [claimSeq]; returns its seq. */
    fun insertLinkEvent(
        kind: String,
        claimSeq: Long,
        withSeq: Long?,
        playerId: String,
        atMs: Long,
    ): Long =
        connection
            .prepareStatement(
                "INSERT INTO link_events(kind, claim_seq, with_seq, player_id, at) VALUES (?, ?, ?, ?, ?) RETURNING seq",
            ).use { st ->
                st.setString(1, kind)
                st.setLong(2, claimSeq)
                st.setObject(3, withSeq)
                st.setString(4, playerId)
                st.setLong(5, atMs)
                st.executeQuery().use { rs ->
                    check(rs.next()) { "no seq returned" }
                    rs.getLong(1)
                }
            }

    /** Inserts an open join request. */
    fun insertJoinRequest(r: JoinRequestRow) {
        connection
            .prepareStatement(
                "INSERT INTO join_requests(id, from_player, from_claim, to_player, to_claim, pair_lo, pair_hi, " +
                    "created_at, status, decided_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
            ).use { st ->
                st.setString(1, r.id)
                st.setString(2, r.fromPlayer)
                st.setLong(3, r.fromClaim)
                st.setString(4, r.toPlayer)
                st.setLong(5, r.toClaim)
                st.setLong(6, minOf(r.fromClaim, r.toClaim))
                st.setLong(7, maxOf(r.fromClaim, r.toClaim))
                st.setLong(8, r.createdAtMs)
                st.setString(9, r.status)
                st.setObject(10, r.decidedAtMs)
                st.executeUpdate()
            }
    }

    /** Sets the status of join request [id], decided at [atMs]. */
    fun setJoinRequestStatus(
        id: String,
        status: String,
        atMs: Long,
    ) {
        val changed =
            connection.prepareStatement("UPDATE join_requests SET status = ?, decided_at = ? WHERE id = ?").use { st ->
                st.setString(1, status)
                st.setLong(2, atMs)
                st.setString(3, id)
                st.executeUpdate()
            }
        check(changed == 1) { "no join request $id" }
    }

    /** Accepts join request [id]: the `join` link event and the status in one transaction; returns the event seq. */
    fun acceptJoinRequest(
        id: String,
        claimSeq: Long,
        withSeq: Long,
        playerId: String,
        atMs: Long,
    ): Long =
        transaction {
            val seq = insertLinkEvent("join", claimSeq, withSeq, playerId, atMs)
            setJoinRequestStatus(id, "accepted", atMs)
            seq
        }

    /** Every join request, oldest first. */
    fun loadJoinRequests(): List<JoinRequestRow> =
        query(
            "SELECT id, from_player, from_claim, to_player, to_claim, created_at, status, decided_at " +
                "FROM join_requests ORDER BY created_at, id",
        ) {
            JoinRequestRow(
                it.getString(1),
                it.getString(2),
                it.getLong(3),
                it.getString(4),
                it.getLong(5),
                it.getLong(6),
                it.getString(7),
                it.getLong(8).takeUnless { _ -> it.wasNull() },
            )
        }

    /** Every link event, in seq order. */
    fun loadLinkEvents(): List<LinkEventDto> =
        query("SELECT seq, kind, claim_seq, with_seq, player_id, at FROM link_events ORDER BY seq") {
            LinkEventDto(
                seq = it.getLong(1),
                kind = it.getString(2),
                claimSeq = it.getLong(3),
                withSeq = it.getLong(4).takeUnless { _ -> it.wasNull() },
                playerId = it.getString(5),
                atMs = it.getLong(6),
            )
        }

    /** Inserts a landmark proposal (its votes are stored by [putLandmarkVote]). */
    fun insertLandmark(l: LandmarkDto) {
        connection
            .prepareStatement(
                "INSERT INTO landmarks(id, name, icon, lon, lat, proposed_by, proposed_at, approved_at) " +
                    "VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
            ).use { st ->
                st.setString(1, l.id)
                st.setString(2, l.name)
                st.setString(3, l.icon)
                st.setDouble(4, l.lon)
                st.setDouble(5, l.lat)
                st.setString(6, l.proposedBy)
                st.setLong(7, l.proposedAtMs)
                st.setObject(8, l.approvedAtMs)
                st.executeUpdate()
            }
    }

    /**
     * Stores [vote] on landmark [landmarkId], replacing the player's earlier one, and sets the landmark's approval
     * time to [approvedAtMs] or its rejection time to [rejectedAtMs] when given, in one transaction. Either needs a
     * landmark that is neither yet: a decided one stays as it is.
     */
    fun putLandmarkVote(
        landmarkId: String,
        vote: LandmarkVoteDto,
        approvedAtMs: Long?,
        rejectedAtMs: Long? = null,
    ): Unit =
        transaction {
            connection
                .prepareStatement(
                    "INSERT INTO landmark_votes(landmark_id, player_id, yes, at) VALUES (?, ?, ?, ?) " +
                        "ON CONFLICT(landmark_id, player_id) DO UPDATE SET yes = excluded.yes, at = excluded.at",
                ).use { st ->
                    st.setString(1, landmarkId)
                    st.setString(2, vote.playerId)
                    st.setInt(3, if (vote.yes) 1 else 0)
                    st.setLong(4, vote.atMs)
                    st.executeUpdate()
                }

            fun decide(
                column: String,
                at: Long,
            ) {
                val changed =
                    connection
                        .prepareStatement(
                            "UPDATE landmarks SET $column = ? WHERE id = ? " +
                                "AND approved_at IS NULL AND rejected_at IS NULL",
                        ).use { st ->
                            st.setLong(1, at)
                            st.setString(2, landmarkId)
                            st.executeUpdate()
                        }
                check(changed == 1) { "no pending landmark $landmarkId" }
            }
            approvedAtMs?.let { decide("approved_at", it) }
            rejectedAtMs?.let { decide("rejected_at", it) }
        }

    /**
     * Removes what a removed player [playerId] left open on landmarks: their pending proposals (proposed after
     * [pendingSinceMs], neither approved nor rejected) with all their votes, and their votes on the pending proposals of
     * others. Approved landmarks, rejected and expired proposals stay. Returns how many proposals were removed. Call in a transaction.
     */
    fun removePendingLandmarksOf(
        playerId: String,
        pendingSinceMs: Long,
    ): Int {
        val pending = "SELECT id FROM landmarks WHERE approved_at IS NULL AND rejected_at IS NULL AND proposed_at > ?"
        connection
            .prepareStatement(
                "DELETE FROM landmark_votes WHERE (player_id = ? AND landmark_id IN ($pending)) " +
                    "OR landmark_id IN ($pending AND proposed_by = ?)",
            ).use { st ->
                st.setString(1, playerId)
                st.setLong(2, pendingSinceMs)
                st.setLong(3, pendingSinceMs)
                st.setString(4, playerId)
                st.executeUpdate()
            }
        return connection
            .prepareStatement(
                "DELETE FROM landmarks WHERE proposed_by = ? AND approved_at IS NULL AND rejected_at IS NULL " +
                    "AND proposed_at > ?",
            ).use { st ->
                st.setString(1, playerId)
                st.setLong(2, pendingSinceMs)
                st.executeUpdate()
            }
    }

    /**
     * Stores a landmark photo change [p] of [landmarkId], with its new picture [jpeg] when it brings one (then
     * [LandmarkPhotoDto.pictureId] is [p]'s id, and the upload is noted for [countLandmarkUploads]), in one
     * transaction.
     */
    fun insertLandmarkPhoto(
        landmarkId: String,
        p: LandmarkPhotoDto,
        jpeg: ByteArray?,
    ): Unit =
        transaction {
            if (jpeg != null) {
                require(p.pictureId == p.id) { "a new picture has its change's id" }
                connection
                    .prepareStatement(
                        "INSERT INTO landmark_pictures(id, landmark_id, player_id, at, jpeg) VALUES (?, ?, ?, ?, ?)",
                    ).use { st ->
                        st.setString(1, p.id)
                        st.setString(2, landmarkId)
                        st.setString(3, p.playerId)
                        st.setLong(4, p.atMs)
                        st.setBytes(5, jpeg)
                        st.executeUpdate()
                    }
                connection.prepareStatement("DELETE FROM landmark_photo_uploads WHERE player_id = ? AND at < ?").use {
                    it.setString(1, p.playerId)
                    it.setLong(2, p.atMs - UPLOADS_KEPT_MS)
                    it.executeUpdate()
                }
                connection.prepareStatement("INSERT INTO landmark_photo_uploads(player_id, at) VALUES (?, ?)").use {
                    it.setString(1, p.playerId)
                    it.setLong(2, p.atMs)
                    it.executeUpdate()
                }
            }
            connection
                .prepareStatement(
                    "INSERT INTO landmark_photos(id, landmark_id, player_id, at, picture_id) VALUES (?, ?, ?, ?, ?)",
                ).use { st ->
                    st.setString(1, p.id)
                    st.setString(2, landmarkId)
                    st.setString(3, p.playerId)
                    st.setLong(4, p.atMs)
                    st.setString(5, p.pictureId)
                    st.executeUpdate()
                }
        }

    /** How many new landmark pictures player [playerId] sent after [sinceMs] (deleted ones too). */
    fun countLandmarkUploads(
        playerId: String,
        sinceMs: Long,
    ): Int =
        connection.prepareStatement("SELECT COUNT(*) FROM landmark_photo_uploads WHERE player_id = ? AND at > ?").use {
            it.setString(1, playerId)
            it.setLong(2, sinceMs)
            it.executeQuery().use { rs -> if (rs.next()) rs.getInt(1) else 0 }
        }

    /**
     * Deletes the landmark pictures [pictureIds] with their reactions. Every change that showed one becomes a removal at
     * its moment, so no photo it replaced shows again and its id stays taken (a retry cannot send it again). Returns how
     * many pictures were deleted. Call in a transaction when it goes with other changes.
     */
    fun deleteLandmarkPictures(pictureIds: Collection<String>): Int {
        var n = 0
        for (id in pictureIds) {
            connection.prepareStatement("UPDATE landmark_photos SET picture_id = NULL WHERE picture_id = ?").use { st ->
                st.setString(1, id)
                st.executeUpdate()
            }
            connection.prepareStatement("DELETE FROM landmark_reactions WHERE picture_id = ?").use { st ->
                st.setString(1, id)
                st.executeUpdate()
            }
            n +=
                connection.prepareStatement("DELETE FROM landmark_pictures WHERE id = ?").use { st ->
                    st.setString(1, id)
                    st.executeUpdate()
                }
        }
        return n
    }

    /**
     * Deletes every landmark picture of player [playerId] (a removed player, rule 41), as [deleteLandmarkPictures]
     * does: the changes that showed one become removals, so no photo they replaced (another player's too) shows again.
     * Their upload notes go too. Returns how many pictures were deleted. Call in a transaction.
     */
    fun deleteLandmarkPhotosOf(playerId: String): Int {
        val pictures =
            connection.prepareStatement("SELECT id FROM landmark_pictures WHERE player_id = ?").use { st ->
                st.setString(1, playerId)
                st.executeQuery().use { rs -> buildList { while (rs.next()) add(rs.getString(1)) } }
            }
        val n = deleteLandmarkPictures(pictures)
        connection.prepareStatement("DELETE FROM landmark_photo_uploads WHERE player_id = ?").use { st ->
            st.setString(1, playerId)
            st.executeUpdate()
        }
        return n
    }

    /**
     * Player [playerId]'s reaction to landmark picture [pictureId] is [emoji] from [atMs] on, null: taken back. Returns
     * its id, the one it had before when they ever reacted to it.
     */
    fun putReaction(
        pictureId: String,
        playerId: String,
        emoji: String?,
        atMs: Long,
    ): Long =
        connection
            .prepareStatement(
                "INSERT INTO landmark_reactions(picture_id, player_id, emoji, at) VALUES (?, ?, ?, ?) " +
                    "ON CONFLICT(picture_id, player_id) DO UPDATE SET emoji = excluded.emoji, at = excluded.at " +
                    "RETURNING id",
            ).use { st ->
                st.setString(1, pictureId)
                st.setString(2, playerId)
                st.setString(3, emoji)
                st.setLong(4, atMs)
                st.executeQuery().use { rs ->
                    check(rs.next()) { "no reaction stored" }
                    rs.getLong(1)
                }
            }

    /** Every reaction to a landmark picture by the picture's id, those taken back too, oldest first. */
    fun loadReactions(): Map<String, List<PhotoReactionDto>> =
        query("SELECT picture_id, id, player_id, emoji FROM landmark_reactions ORDER BY id") {
            it.getString(1) to PhotoReactionDto(it.getLong(2), it.getString(3), it.getString(4))
        }.groupBy({ it.first }, { it.second })

    /** Deletes the reactions player [playerId] gave (a removed player); returns how many showed. */
    fun deleteReactionsOf(playerId: String): Int {
        val shown =
            connection
                .prepareStatement("SELECT count(*) FROM landmark_reactions WHERE player_id = ? AND emoji IS NOT NULL")
                .use { st ->
                    st.setString(1, playerId)
                    st.executeQuery().use { rs -> if (rs.next()) rs.getInt(1) else 0 }
                }
        connection.prepareStatement("DELETE FROM landmark_reactions WHERE player_id = ?").use { st ->
            st.setString(1, playerId)
            st.executeUpdate()
        }
        return shown
    }

    /** The JPEG of landmark picture [id], or null when there is none (any more). */
    fun loadLandmarkPicture(id: String): ByteArray? =
        connection.prepareStatement("SELECT jpeg FROM landmark_pictures WHERE id = ?").use { st ->
            st.setString(1, id)
            st.executeQuery().use { rs -> if (rs.next()) rs.getBytes(1) else null }
        }

    /** The ids of the landmark pictures there are, with who sent each and when (for the admin command). */
    fun loadLandmarkPictureInfos(): List<LandmarkPictureInfo> =
        query("SELECT id, landmark_id, player_id, at FROM landmark_pictures ORDER BY at, id") {
            LandmarkPictureInfo(it.getString(1), it.getString(2), it.getString(3), it.getLong(4))
        }

    /** Every landmark with its votes (in the order first cast), oldest proposal first; their state is not set. */
    fun loadLandmarks(): List<LandmarkDto> {
        val photos =
            query("SELECT landmark_id, id, player_id, at, picture_id FROM landmark_photos ORDER BY rowid") {
                it.getString(1) to LandmarkPhotoDto(it.getString(2), it.getString(3), it.getLong(4), it.getString(5))
            }.groupBy({ it.first }, { it.second })
        val votes =
            query("SELECT landmark_id, player_id, yes, at FROM landmark_votes ORDER BY rowid") {
                it.getString(1) to LandmarkVoteDto(it.getString(2), it.getInt(3) != 0, it.getLong(4))
            }.groupBy({ it.first }, { it.second })
        return query(
            "SELECT id, name, icon, lon, lat, proposed_by, proposed_at, approved_at, rejected_at FROM landmarks " +
                "ORDER BY proposed_at, id",
        ) {
            LandmarkDto(
                id = it.getString(1),
                name = it.getString(2),
                icon = it.getString(3),
                lon = it.getDouble(4),
                lat = it.getDouble(5),
                proposedBy = it.getString(6),
                proposedAtMs = it.getLong(7),
                votes = votes[it.getString(1)].orEmpty(),
                approvedAtMs = it.getLong(8).takeUnless { _ -> it.wasNull() },
                rejectedAtMs = it.getLong(9).takeUnless { _ -> it.wasNull() },
                photos = photos[it.getString(1)].orEmpty(),
            )
        }
    }

    /** Makes player [id] a feedback admin ([on]) or not (the admin command). */
    fun setFeedbackAdmin(
        id: String,
        on: Boolean,
    ) {
        val changed =
            connection.prepareStatement("UPDATE players SET feedback_admin = ? WHERE id = ?").use { st ->
                st.setInt(1, if (on) 1 else 0)
                st.setString(2, id)
                st.executeUpdate()
            }
        check(changed == 1) { "no player $id" }
    }

    /** Renames player [id] (name and its unique key); throws on a name taken (UNIQUE) or an unknown player. */
    fun renamePlayer(
        id: String,
        name: String,
    ) {
        val changed =
            connection.prepareStatement("UPDATE players SET name = ?, name_key = ? WHERE id = ?").use { st ->
                st.setString(1, name)
                st.setString(2, nameKey(name))
                st.setString(3, id)
                st.executeUpdate()
            }
        check(changed == 1) { "no player $id" }
    }

    /**
     * Deletes every token and pairing code of player [playerId], what their phones said about a Garmin key, and their
     * push subscriptions and push state; returns how many tokens there were.
     */
    fun deleteTokens(playerId: String): Int =
        transaction {
            connection.prepareStatement("DELETE FROM pairings WHERE player_id = ?").use { st ->
                st.setString(1, playerId)
                st.executeUpdate()
            }
            connection.prepareStatement("DELETE FROM garmin_phones WHERE player_id = ?").use { st ->
                st.setString(1, playerId)
                st.executeUpdate()
            }
            deletePushOf(playerId)
            connection.prepareStatement("DELETE FROM tokens WHERE player_id = ?").use { st ->
                st.setString(1, playerId)
                st.executeUpdate()
            }
        }

    /**
     * The runs of player [playerId] not deleted yet, oldest first, with the seqs of their claims: none for a run without
     * land, else its own claim first and its closing claim (rule 21) second.
     */
    fun liveRunsOf(playerId: String): List<Pair<String, List<Long>>> =
        connection
            .prepareStatement(
                "SELECT r.id, c.seq FROM runs r LEFT JOIN claims c ON c.run_id = r.id " +
                    "WHERE r.player_id = ? AND r.deleted_at IS NULL ORDER BY r.uploaded_at, r.id, c.closing",
            ).use { st ->
                st.setString(1, playerId)
                st.executeQuery().use { rs ->
                    val runs = LinkedHashMap<String, MutableList<Long>>()
                    while (rs.next()) {
                        val seqs = runs.getOrPut(rs.getString(1)) { ArrayList() }
                        rs.getLong(2).takeUnless { rs.wasNull() }?.let(seqs::add)
                    }
                    runs.map { (id, seqs) -> id to seqs.toList() }
                }
            }

    /** The runs of player [playerId] not deleted, oldest upload first, without their tracks. */
    fun liveRunInfosOf(playerId: String): List<RunInfoRow> =
        connection
            .prepareStatement(
                "SELECT id, started_at, ended_at, uploaded_at, imported, source FROM runs " +
                    "WHERE player_id = ? AND deleted_at IS NULL ORDER BY uploaded_at, id",
            ).use { st ->
                st.setString(1, playerId)
                st.executeQuery().use { rs ->
                    buildList {
                        while (rs.next()) {
                            val imported = rs.getInt(5) != 0
                            add(
                                RunInfoRow(
                                    rs.getString(1),
                                    rs.getLong(2),
                                    rs.getLong(3),
                                    rs.getLong(4),
                                    imported,
                                    rs.getString(6),
                                ),
                            )
                        }
                    }
                }
            }

    /** The ids of the open join requests from or to claim [claimSeq]. */
    fun openJoinRequestsOf(claimSeq: Long): List<String> =
        connection
            .prepareStatement(
                "SELECT id FROM join_requests WHERE status = 'open' AND (from_claim = ? OR to_claim = ?) ORDER BY id",
            ).use { st ->
                st.setLong(1, claimSeq)
                st.setLong(2, claimSeq)
                st.executeQuery().use { rs -> buildList { while (rs.next()) add(rs.getString(1)) } }
            }

    /** How many rows of [table] (a fixed name, never input) belong to player [playerId] by its `player_id`. */
    fun countOf(
        table: String,
        playerId: String,
    ): Int =
        connection.prepareStatement("SELECT count(*) FROM $table WHERE player_id = ?").use { st ->
            st.setString(1, playerId)
            st.executeQuery().use { rs ->
                rs.next()
                rs.getInt(1)
            }
        }

    /**
     * Allows player [h]'s account onto another phone until [Handover.untilMs]: a registration with the player's name
     * and the one-time code hashed in [Handover.codeHash] gets the player with a new token (see
     * `GameService.register`). Replaces an earlier one.
     */
    fun putHandover(h: Handover) {
        connection
            .prepareStatement("INSERT OR REPLACE INTO handovers(player_id, code_hash, until) VALUES (?, ?, ?)")
            .use { st ->
                st.setString(1, h.playerId)
                st.setString(2, h.codeHash)
                st.setLong(3, h.untilMs)
                st.executeUpdate()
            }
    }

    /** Every handover. */
    fun loadHandovers(): List<Handover> =
        query("SELECT player_id, code_hash, until FROM handovers") {
            Handover(it.getString(1), it.getString(2), it.getLong(3))
        }

    /** Hands player [token]'s player over: the new token is stored and the handover is used up, in one transaction. */
    fun completeHandover(token: TokenRow): Unit =
        transaction {
            connection.prepareStatement("DELETE FROM handovers WHERE player_id = ?").use { st ->
                st.setString(1, token.playerId)
                check(st.executeUpdate() == 1) { "no handover for ${token.playerId}" }
            }
            insertTokenRow(token)
        }

    /**
     * Stores a new pairing code [p] (see `GameService.createPairing`), after deleting the codes hashed in [drop] (stale
     * ones and the oldest open ones beyond the limit), in one transaction.
     */
    fun insertPairing(
        p: Pairing,
        drop: Collection<String> = emptyList(),
    ): Unit =
        transaction {
            deletePairings(drop)
            connection
                .prepareStatement(
                    "INSERT INTO pairings(code_hash, player_id, device_id, until) VALUES (?, ?, ?, ?)",
                ).use { st ->
                    st.setString(1, p.codeHash)
                    st.setString(2, p.playerId)
                    st.setString(3, p.deviceId)
                    st.setLong(4, p.untilMs)
                    st.executeUpdate()
                }
        }

    /** Deletes the pairing codes hashed [codeHashes]. */
    fun deletePairings(codeHashes: Collection<String>) {
        if (codeHashes.isEmpty()) return
        connection.prepareStatement("DELETE FROM pairings WHERE code_hash = ?").use { st ->
            for (h in codeHashes) {
                st.setString(1, h)
                st.executeUpdate()
            }
        }
    }

    /**
     * Ends the retries of player [playerId]'s used pairing codes (their pairing id is forgotten): after a device was
     * signed out, a device that joined with a code must not come back by repeating its request.
     */
    fun endPairingRetries(playerId: String) {
        connection
            .prepareStatement("UPDATE pairings SET pairing_hash = NULL WHERE player_id = ? AND used_at IS NOT NULL")
            .use { st ->
                st.setString(1, playerId)
                st.executeUpdate()
            }
    }

    /** Every pairing code, used ones included. */
    fun loadPairings(): List<Pairing> =
        query("SELECT code_hash, player_id, device_id, until, used_at, pairing_hash FROM pairings") {
            Pairing(
                it.getString(1),
                it.getString(2),
                it.getString(3),
                it.getLong(4),
                it.getLong(5).takeUnless { _ -> it.wasNull() },
                it.getString(6),
            )
        }

    /**
     * Redeems the open pairing code hashed [codeHash] for the new device [token]: the code is marked used at [atMs]
     * with the redeeming device's [pairingHash], and the token stored, in one transaction.
     */
    fun usePairing(
        codeHash: String,
        pairingHash: String?,
        atMs: Long,
        token: TokenRow,
    ): Unit =
        transaction {
            connection
                .prepareStatement(
                    "UPDATE pairings SET used_at = ?, pairing_hash = ? WHERE code_hash = ? AND used_at IS NULL",
                ).use { st ->
                    st.setLong(1, atMs)
                    st.setString(2, pairingHash)
                    st.setString(3, codeHash)
                    check(st.executeUpdate() == 1) { "no open pairing code" }
                }
            insertTokenRow(token)
        }

    /** Every Garmin key on the server, sealed, with its interval and check state. */
    fun loadGarminKeys(): List<GarminKeyRow> =
        query("SELECT player_id, sealed_key, interval_minutes, added_at, state_json FROM garmin_keys") {
            GarminKeyRow(it.getString(1), it.getString(2), it.getInt(3), it.getLong(4), it.getString(5))
        }

    /** Stores [row], in place of the player's earlier key. */
    fun putGarminKey(row: GarminKeyRow) {
        connection
            .prepareStatement(
                "INSERT OR REPLACE INTO garmin_keys(player_id, sealed_key, interval_minutes, added_at, state_json) " +
                    "VALUES (?, ?, ?, ?, ?)",
            ).use { st ->
                st.setString(1, row.playerId)
                st.setString(2, row.sealedKey)
                st.setInt(3, row.intervalMinutes)
                st.setLong(4, row.addedAtMs)
                st.setString(5, row.stateJson)
                st.executeUpdate()
            }
    }

    /** Sets the interval and the check state of player [playerId]'s key; nothing without a key. */
    fun updateGarminKey(
        playerId: String,
        intervalMinutes: Int,
        stateJson: String,
    ) {
        connection
            .prepareStatement("UPDATE garmin_keys SET interval_minutes = ?, state_json = ? WHERE player_id = ?")
            .use { st ->
                st.setInt(1, intervalMinutes)
                st.setString(2, stateJson)
                st.setString(3, playerId)
                st.executeUpdate()
            }
    }

    /** Deletes player [playerId]'s key and its check state; returns whether there was one. */
    fun deleteGarminKey(playerId: String): Boolean =
        connection.prepareStatement("DELETE FROM garmin_keys WHERE player_id = ?").use { st ->
            st.setString(1, playerId)
            st.executeUpdate() == 1
        }

    /** The devices of player [playerId] that said they hold a Garmin key of their own. */
    fun garminPhones(playerId: String): Set<String> =
        connection.prepareStatement("SELECT device_id FROM garmin_phones WHERE player_id = ?").use { st ->
            st.setString(1, playerId)
            st.executeQuery().use { rs -> buildSet { while (rs.next()) add(rs.getString(1)) } }
        }

    /** Notes whether device [deviceId] of player [playerId] holds a Garmin key, as it said at [atMs]. */
    fun setGarminPhone(
        playerId: String,
        deviceId: String,
        holds: Boolean,
        atMs: Long,
    ) {
        val sql =
            if (holds) {
                "INSERT OR REPLACE INTO garmin_phones(player_id, device_id, at) VALUES (?, ?, ?)"
            } else {
                "DELETE FROM garmin_phones WHERE player_id = ? AND device_id = ?"
            }
        connection.prepareStatement(sql).use { st ->
            st.setString(1, playerId)
            st.setString(2, deviceId)
            if (holds) st.setLong(3, atMs)
            st.executeUpdate()
        }
    }

    /** Deletes all Garmin data of player [playerId]: the key on the server, its state, what their phones said. */
    fun deleteGarminOf(playerId: String): Unit =
        transaction {
            deleteGarminKey(playerId)
            connection.prepareStatement("DELETE FROM garmin_phones WHERE player_id = ?").use { st ->
                st.setString(1, playerId)
                st.executeUpdate()
            }
        }

    /** Every player's link to Polar, the token sealed. */
    fun loadPolarLinks(): List<PolarLinkRow> =
        query(
            "SELECT player_id, polar_user_id, member_id, sealed_token, connected_at, state_json FROM polar_links",
        ) {
            PolarLinkRow(
                it.getString(1),
                it.getString(2),
                it.getString(3),
                it.getString(4),
                it.getLong(5),
                it.getString(6),
            )
        }

    /** Stores [row], in place of the player's earlier link. */
    fun putPolarLink(row: PolarLinkRow) {
        connection
            .prepareStatement(
                "INSERT OR REPLACE INTO polar_links(player_id, polar_user_id, member_id, sealed_token, connected_at, " +
                    "state_json) VALUES (?, ?, ?, ?, ?, ?)",
            ).use { st ->
                st.setString(1, row.playerId)
                st.setString(2, row.polarUserId)
                st.setString(3, row.memberId)
                st.setString(4, row.sealedToken)
                st.setLong(5, row.connectedAtMs)
                st.setString(6, row.stateJson)
                st.executeUpdate()
            }
    }

    /** Sets the check state of player [playerId]'s link; nothing without a link. */
    fun updatePolarState(
        playerId: String,
        stateJson: String,
    ) {
        connection.prepareStatement("UPDATE polar_links SET state_json = ? WHERE player_id = ?").use { st ->
            st.setString(1, stateJson)
            st.setString(2, playerId)
            st.executeUpdate()
        }
    }

    /** Deletes player [playerId]'s link; returns whether there was one. */
    fun deletePolarLink(playerId: String): Boolean =
        connection.prepareStatement("DELETE FROM polar_links WHERE player_id = ?").use { st ->
            st.setString(1, playerId)
            st.executeUpdate() == 1
        }

    /** The client's webhook, its secret sealed; null when none was made. */
    fun polarWebhook(): PolarWebhookRow? =
        query("SELECT webhook_id, url, sealed_secret, created_at FROM polar_webhook WHERE id = 1") {
            PolarWebhookRow(it.getString(1), it.getString(2), it.getString(3), it.getLong(4))
        }.firstOrNull()

    /** Stores [row] in place of the earlier webhook. */
    fun putPolarWebhook(row: PolarWebhookRow) {
        connection
            .prepareStatement(
                "INSERT OR REPLACE INTO polar_webhook(id, webhook_id, url, sealed_secret, created_at) " +
                    "VALUES (1, ?, ?, ?, ?)",
            ).use { st ->
                st.setString(1, row.webhookId)
                st.setString(2, row.url)
                st.setString(3, row.sealedSecret)
                st.setLong(4, row.createdAtMs)
                st.executeUpdate()
            }
    }

    fun deletePolarWebhook() {
        execute("DELETE FROM polar_webhook")
    }

    /** Notes that the token of Polar user [polarUserId] is to be withdrawn at Polar (in place of an earlier note). */
    fun queuePolarRevocation(row: PolarRevocationRow) {
        connection
            .prepareStatement(
                "INSERT OR REPLACE INTO polar_revocations(polar_user_id, player_id, sealed_token, at) " +
                    "VALUES (?, ?, ?, ?)",
            ).use { st ->
                st.setString(1, row.polarUserId)
                st.setString(2, row.playerId)
                st.setString(3, row.sealedToken)
                st.setLong(4, row.atMs)
                st.executeUpdate()
            }
    }

    /** The tokens still to be withdrawn at Polar. */
    fun polarRevocations(): List<PolarRevocationRow> =
        query("SELECT polar_user_id, player_id, sealed_token, at FROM polar_revocations") {
            PolarRevocationRow(it.getString(1), it.getString(2), it.getString(3), it.getLong(4))
        }

    fun deletePolarRevocation(polarUserId: String) {
        connection.prepareStatement("DELETE FROM polar_revocations WHERE polar_user_id = ?").use { st ->
            st.setString(1, polarUserId)
            st.executeUpdate()
        }
    }

    /**
     * Deletes player [playerId]'s link to Polar and queues its token for withdrawal at Polar, in one transaction (the
     * server withdraws it once it runs); the link, or null when there was none.
     */
    fun deletePolarOf(
        playerId: String,
        atMs: Long,
    ): PolarLinkRow? =
        transaction {
            val link = loadPolarLinks().firstOrNull { it.playerId == playerId } ?: return@transaction null
            queuePolarRevocation(PolarRevocationRow(link.polarUserId, playerId, link.sealedToken, atMs))
            deletePolarLink(playerId)
            link
        }

    /** Every push subscription, oldest first. */
    fun loadPushSubscriptions(): List<PushSubscriptionRow> =
        query(
            "SELECT endpoint, player_id, device_id, p256dh, auth, created_ms FROM push_subscriptions " +
                "ORDER BY created_ms, endpoint",
        ) {
            PushSubscriptionRow(
                it.getString(1),
                it.getString(2),
                it.getString(3),
                it.getString(4),
                it.getString(5),
                it.getLong(6),
            )
        }

    /**
     * Stores [row] in place of any subscription with its endpoint (a browser has one), then drops the oldest of its
     * player's subscriptions beyond [max]; in one transaction.
     */
    fun putPushSubscription(
        row: PushSubscriptionRow,
        max: Int,
    ): Unit =
        transaction {
            connection
                .prepareStatement(
                    "INSERT OR REPLACE INTO push_subscriptions(endpoint, player_id, device_id, p256dh, auth, " +
                        "created_ms) VALUES (?, ?, ?, ?, ?, ?)",
                ).use { st ->
                    st.setString(1, row.endpoint)
                    st.setString(2, row.playerId)
                    st.setString(3, row.deviceId)
                    st.setString(4, row.p256dh)
                    st.setString(5, row.auth)
                    st.setLong(6, row.createdMs)
                    st.executeUpdate()
                }
            connection
                .prepareStatement(
                    "DELETE FROM push_subscriptions WHERE player_id = ? AND endpoint NOT IN (SELECT endpoint FROM " +
                        "push_subscriptions WHERE player_id = ? ORDER BY created_ms DESC, endpoint DESC LIMIT ?)",
                ).use { st ->
                    st.setString(1, row.playerId)
                    st.setString(2, row.playerId)
                    st.setInt(3, max)
                    st.executeUpdate()
                }
        }

    /** Deletes the subscription with [endpoint] (only player [playerId]'s when given); whether there was one. */
    fun deletePushSubscription(
        endpoint: String,
        playerId: String? = null,
    ): Boolean {
        val sql =
            "DELETE FROM push_subscriptions WHERE endpoint = ?" + if (playerId != null) " AND player_id = ?" else ""
        return connection.prepareStatement(sql).use { st ->
            st.setString(1, endpoint)
            if (playerId != null) st.setString(2, playerId)
            st.executeUpdate() == 1
        }
    }

    /** Every player's push state (the watermarks of what was pushed) as JSON, by player id. */
    fun loadPushStates(): Map<String, String> =
        query("SELECT player_id, state_json FROM push_state") { it.getString(1) to it.getString(2) }.toMap()

    /** Stores player [playerId]'s push state [stateJson]. */
    fun putPushState(
        playerId: String,
        stateJson: String,
    ) {
        connection
            .prepareStatement("INSERT OR REPLACE INTO push_state(player_id, state_json) VALUES (?, ?)")
            .use { st ->
                st.setString(1, playerId)
                st.setString(2, stateJson)
                st.executeUpdate()
            }
    }

    /** Deletes player [playerId]'s push subscriptions and push state. */
    fun deletePushOf(playerId: String) {
        for (table in listOf("push_subscriptions", "push_state")) {
            connection.prepareStatement("DELETE FROM $table WHERE player_id = ?").use { st ->
                st.setString(1, playerId)
                st.executeUpdate()
            }
        }
    }

    /** The players [followerId] follows (rule 45), the one followed longest first. */
    fun loadFollows(followerId: String): List<FollowedDto> =
        connection
            .prepareStatement("SELECT player_id, at FROM follows WHERE follower_id = ? ORDER BY at, player_id")
            .use { st ->
                st.setString(1, followerId)
                st.executeQuery().use { rs ->
                    buildList { while (rs.next()) add(FollowedDto(rs.getString(1), rs.getLong(2))) }
                }
            }

    /** [followerId] follows [playerId] from [atMs] on; kept since when it is when they do already. */
    fun insertFollow(
        followerId: String,
        playerId: String,
        atMs: Long,
    ) {
        connection.prepareStatement("INSERT OR IGNORE INTO follows(follower_id, player_id, at) VALUES (?, ?, ?)").use {
            it.setString(1, followerId)
            it.setString(2, playerId)
            it.setLong(3, atMs)
            it.executeUpdate()
        }
    }

    /** [followerId] no longer follows [playerId]. */
    fun deleteFollow(
        followerId: String,
        playerId: String,
    ) {
        connection.prepareStatement("DELETE FROM follows WHERE follower_id = ? AND player_id = ?").use {
            it.setString(1, followerId)
            it.setString(2, playerId)
            it.executeUpdate()
        }
    }

    /** [followerId] follows all other players there are from [atMs] on; those followed already keep since when. */
    fun followEveryone(
        followerId: String,
        atMs: Long,
    ) {
        connection
            .prepareStatement(
                "INSERT OR IGNORE INTO follows(follower_id, player_id, at) SELECT ?, id, ? FROM players WHERE id <> ?",
            ).use {
                it.setString(1, followerId)
                it.setLong(2, atMs)
                it.setString(3, followerId)
                it.executeUpdate()
            }
    }

    /** [followerId] no longer follows any player there is. */
    fun followNobody(followerId: String) {
        connection.prepareStatement("DELETE FROM follows WHERE follower_id = ?").use {
            it.setString(1, followerId)
            it.executeUpdate()
        }
    }

    /** Whether [followerId] follows whoever joins ([insertPlayer]). */
    fun followsNewPlayers(followerId: String): Boolean =
        connection.prepareStatement("SELECT follows_new FROM players WHERE id = ?").use { st ->
            st.setString(1, followerId)
            st.executeQuery().use { rs -> rs.next() && rs.getInt(1) == 1 }
        }

    fun setFollowsNewPlayers(
        followerId: String,
        on: Boolean,
    ) {
        connection.prepareStatement("UPDATE players SET follows_new = ? WHERE id = ?").use {
            it.setInt(1, if (on) 1 else 0)
            it.setString(2, followerId)
            it.executeUpdate()
        }
    }

    /** The server's key pair named [name] (the VAPID keys), null before it was made. */
    fun serverKey(name: String): ServerKeyRow? =
        connection
            .prepareStatement("SELECT name, private_key, public_key, created_at FROM server_keys WHERE name = ?")
            .use { st ->
                st.setString(1, name)
                st.executeQuery().use { rs ->
                    if (!rs.next()) return@use null
                    ServerKeyRow(rs.getString(1), rs.getString(2), rs.getString(3), rs.getLong(4))
                }
            }

    /** Stores [row] unless a key of its name is there; returns the key stored under the name. */
    fun putServerKeyIfAbsent(row: ServerKeyRow): ServerKeyRow =
        transaction {
            connection
                .prepareStatement(
                    "INSERT OR IGNORE INTO server_keys(name, private_key, public_key, created_at) VALUES (?, ?, ?, ?)",
                ).use { st ->
                    st.setString(1, row.name)
                    st.setString(2, row.privateKey)
                    st.setString(3, row.publicKey)
                    st.setLong(4, row.createdAtMs)
                    st.executeUpdate()
                }
            checkNotNull(serverKey(row.name))
        }

    /** For tests and checks: one integer PRAGMA or query value. */
    internal fun scalar(sql: String): String =
        connection.createStatement().use { st ->
            st.executeQuery(sql).use { rs ->
                check(rs.next()) { "no row for $sql" }
                rs.getString(1)
            }
        }

    /** For tests: a raw statement. */
    internal fun execute(sql: String) {
        connection.createStatement().use { it.execute(sql) }
    }

    /** Closes the connection; SQLite checkpoints the WAL into the database file on the last close. */
    override fun close() {
        connection.close()
    }

    /**
     * Runs [block] in a transaction: committed when it returns, rolled back when it throws. Inside another transaction
     * it joins that one, so the outer block decides (for example a check before the commit that throws).
     */
    fun <T> transaction(block: () -> T): T {
        if (!connection.autoCommit) return block()
        connection.autoCommit = false
        val result =
            try {
                block().also { connection.commit() }
            } catch (t: Throwable) {
                // On a full disk SQLite has rolled back by itself and refuses both: what went wrong first counts
                runCatching { connection.rollback() }.onFailure(t::addSuppressed)
                runCatching { connection.autoCommit = true }.onFailure(t::addSuppressed)
                throw t
            }
        connection.autoCommit = true
        return result
    }

    private fun <T> query(
        sql: String,
        row: (ResultSet) -> T,
    ): List<T> =
        connection.createStatement().use { st ->
            st.executeQuery(sql).use { rs ->
                buildList { while (rs.next()) add(row(rs)) }
            }
        }

    private fun runRow(rs: ResultSet) =
        RunRow(
            id = rs.getString(1),
            playerId = rs.getString(2),
            startedAtMs = rs.getLong(3),
            endedAtMs = rs.getLong(4),
            uploadedAtMs = rs.getLong(5),
            imported = rs.getInt(6) != 0,
            loops = rs.getInt(7),
            trackJson = rs.getString(8),
            segmentStarts = GebitesJson.decodeFromString(startsSerializer, rs.getString(9)),
            source = rs.getString(10),
        )

    /**
     * Creates the schema, or brings an older one up to [SCHEMA_VERSION] step by step, each step in a transaction.
     * Before an older schema is touched, the database at [path] is copied beside itself ([copyBeforeMigration]).
     * [nowMs] tells which seasons are final: no step changes those.
     */
    private fun migrate(
        path: String,
        nowMs: Long,
    ) {
        var version = scalar("PRAGMA user_version").toInt()
        check(version <= SCHEMA_VERSION) {
            "database is newer than this server (user_version $version, expected $SCHEMA_VERSION)"
        }
        if (version in 1 until SCHEMA_VERSION) copyBeforeMigration(path, version)
        if (version == 0) {
            transaction {
                SCHEMA.forEach(::execute)
                execute("PRAGMA user_version = $SCHEMA_VERSION")
            }
            return
        }
        while (version < SCHEMA_VERSION) {
            val from = version
            // A step may rebuild a referenced table. PRAGMA foreign_keys is a no-op inside a transaction, so it is
            // switched off around it and the references are checked before the commit (SQLite's 12-step pattern).
            execute("PRAGMA foreign_keys=OFF")
            try {
                transaction {
                    MIGRATIONS.getValue(from).forEach(::execute)
                    if (from == LOOPS_RECOUNTED_FROM) recountLoops()
                    if (from == CLAIMS_TRIMMED_FROM) trimClaims(nowMs)
                    val broken = query("PRAGMA foreign_key_check") { it.getString(1) }
                    check(broken.isEmpty()) { "migration from $from breaks references in $broken" }
                    execute("PRAGMA user_version = ${from + 1}")
                }
            } finally {
                execute("PRAGMA foreign_keys=ON")
            }
            version = from + 1
        }
    }

    /**
     * Counts the loops of the stored runs again as [LoopCount] does now; the claims stay as they are. A run whose
     * track cannot be replayed keeps its count: it is only shown, and must not keep the server from starting.
     */
    private fun recountLoops() {
        val ids = query("SELECT id FROM runs WHERE loops > 1 AND deleted_at IS NULL") { it.getString(1) }
        var changed = 0
        for (id in ids) {
            val (stored, count) =
                try {
                    val run = findRun(id) ?: continue
                    val points = GebitesJson.decodeFromString(pointsSerializer, run.trackJson)
                    run.loops to LoopCount.recount(run.loops, points, run.segmentStarts)
                } catch (e: RuntimeException) {
                    log.warn("Loops of run {} not counted again", id, e)
                    continue
                }
            if (count == stored) continue
            connection.prepareStatement("UPDATE runs SET loops = ? WHERE id = ?").use { st ->
                st.setInt(1, count)
                st.setString(2, id)
                st.executeUpdate()
            }
            changed++
        }
        log.info("Loops counted again: {} of {} runs with several changed", changed, ids.size)
    }

    /**
     * Takes the thin parts off the stored claims, as new claims never have them ([ClaimTrim], rule 2). Only claims
     * whose season is not final at [nowMs] or, with a clock that is behind, at the newest claim: a final season never
     * changes (rule 6). A closing claim (rule 21) lay beside its run's own claim and only loses land, as that does, so
     * the two stay apart. The row of every claim stays with its seq and links; the land is as it was where nothing is
     * thin (the same text), where nothing would be left, and where the geometry cannot be read or trimmed (a start
     * then says which claim it is, as before).
     */
    private fun trimClaims(nowMs: Long) {
        val all = loadClaims()
        val atMs = maxOf(nowMs, all.maxOfOrNull { it.acceptedAtMs } ?: nowMs)
        val claims = all.filter { !it.retracted && Season.isOpenFor(it.acceptedAtMs, atMs) }
        var changed = 0
        var goneM2 = 0.0
        for (claim in claims) {
            val (land, trimmed) =
                try {
                    val land = GeoCodec.fromCoords(GebitesJson.decodeFromString(coordsSerializer, claim.geometryJson))
                    land to ClaimTrim.of(land)
                } catch (e: RuntimeException) {
                    log.warn("Claim {} not trimmed", claim.seq, e)
                    continue
                }
            if (trimmed === land) continue
            if (trimmed.isEmpty) {
                log.info("Claim {} is thin everywhere and stays as it is", claim.seq)
                continue
            }
            connection.prepareStatement("UPDATE claims SET geometry_json = ? WHERE seq = ?").use { st ->
                st.setString(1, GebitesJson.encodeToString(coordsSerializer, GeoCodec.toCoords(trimmed)))
                st.setLong(2, claim.seq)
                st.executeUpdate()
            }
            changed++
            goneM2 += Areas.m2(land) - Areas.m2(trimmed)
        }
        log.info(
            "Claims trimmed: {} of {} in open seasons changed, {} ha gone",
            changed,
            claims.size,
            String.format(Locale.ROOT, "%.2f", goneM2 / 10_000),
        )
    }

    /**
     * Copies the database beside itself with `VACUUM INTO`: one consistent file, the WAL included, and the only way
     * back past a migration. It is written under another name, checked ([copyFault]) and only then named
     * ([migrationCopy]), so a file of that name is whole. Finished copies are never written over or removed (the admin
     * does that once the new version runs well): the next free name is taken, unless the copy is the same as one there
     * is, so a migration that fails at every start does not fill the disk. Like the database it is for the server's
     * user only. Throws when there is no sound copy, or no room for one and the migration after it: then nothing may be
     * migrated. In-memory databases are not copied.
     */
    private fun copyBeforeMigration(
        path: String,
        version: Int,
    ) {
        if (path.isEmpty() || path == ":memory:" || path.startsWith("file:")) return
        val partial = partialCopy(path)
        try {
            // Left by a start that was cut off
            deletePartial(partial)
            // Asked first, or every try fills the disk to the brim for a moment
            val folder = partial.absoluteFile.parentFile
            noRoomFault(File(path).length() + File("$path-wal").length(), folder.usableSpace)?.let(::error)
            Files.createFile(partial.toPath(), PosixFilePermissions.asFileAttribute(OWNER_ONLY))
            execute("VACUUM INTO '${partial.path.replace("'", "''")}'")
            copyFault(
                partial,
                version,
                scalar("SELECT count(*) FROM claims"),
            )?.let { error("the copy is not sound: $it") }
            // On the disk before it has its name: SQLite does not wait for that here
            FileChannel.open(partial.toPath(), StandardOpenOption.WRITE).use { it.force(true) }
            val names = generateSequence(1) { it + 1 }.map { migrationCopy(path, version, it) }
            val finished = names.takeWhile { it.exists() }.toList()
            // One that cannot be read (moved about by root, say) counts as another
            val same =
                finished.lastOrNull {
                    runCatching { Files.mismatch(it.toPath(), partial.toPath()) == -1L }.getOrDefault(false)
                }
            if (same != null) {
                Files.delete(partial.toPath())
                log.info("Schema {} to {}: {} is a copy of the database as it is, kept", version, SCHEMA_VERSION, same)
                return
            }
            val copy = names.first { !it.exists() }
            Files.move(partial.toPath(), copy.toPath(), StandardCopyOption.ATOMIC_MOVE)
            // Its name on the disk too, before the database changes; not every file system can
            runCatching { FileChannel.open(folder.toPath(), StandardOpenOption.READ).use { it.force(true) } }
            log.info("Schema {} to {}: copied the database to {} first", version, SCHEMA_VERSION, copy)
        } catch (e: Exception) {
            // Half a copy only takes the room the next try needs
            runCatching { deletePartial(partial) }
            val why = "Schema $version to $SCHEMA_VERSION: not migrated, no copy of $path first (is the disk full?)"
            log.error("{}: {}", why, e.message)
            throw IllegalStateException(why, e)
        }
    }

    companion object {
        const val SCHEMA_VERSION = 21

        private val log = LoggerFactory.getLogger(Store::class.java)

        /** Random bytes of a device id (16 hex characters). */
        const val DEVICE_ID_BYTES = 8

        /**
         * Where the database at [path] is copied before its schema [version] is migrated: the [n]th copy, when it was
         * migrated from there before (an older copy restored).
         */
        fun migrationCopy(
            path: String,
            version: Int,
            n: Int = 1,
        ): File = File("$path.before-v$SCHEMA_VERSION-from-v$version" + if (n == 1) "" else "-$n")

        /** The copy of the database at [path] while it is written and checked. */
        internal fun partialCopy(path: String): File = File("$path.before-migration.tmp")

        /** Why [free] bytes do not do for a database of [size]: the copy takes one, the migration may write another. */
        internal fun noRoomFault(
            size: Long,
            free: Long,
        ): String? = if (free < 2 * size) "only ${free / 1024} KB free, ${2 * size / 1024} KB needed" else null

        private val OWNER_ONLY = PosixFilePermissions.fromString("rw-------")

        /** Deletes the [partial] copy with its journal, which a full disk leaves and SQLite would play into the next. */
        private fun deletePartial(partial: File) {
            for (file in listOf(File("${partial.path}-journal"), partial)) Files.deleteIfExists(file.toPath())
        }

        /**
         * What is wrong with [copy] of a database of schema [version] with [claims] claims, null when it is sound:
         * another schema (0 for an empty file), damaged pages, or other claims.
         */
        internal fun copyFault(
            copy: File,
            version: Int,
            claims: String,
        ): String? =
            try {
                // Opening a file that is not there would make an empty one
                if (!copy.isFile) return "no file"
                DriverManager.getConnection("jdbc:sqlite:${copy.path}").use { c ->
                    fun value(sql: String) =
                        c.createStatement().use { st ->
                            st.executeQuery(sql).use { rs -> if (rs.next()) rs.getString(1) else "" }
                        }
                    val found = value("PRAGMA user_version")
                    val check = value("PRAGMA quick_check(1)")
                    when {
                        found != "$version" -> {
                            "schema $found, not $version"
                        }

                        check != "ok" -> {
                            check
                        }

                        else -> {
                            value(
                                "SELECT count(*) FROM claims",
                            ).takeIf { it != claims }?.let { "$it claims, not $claims" }
                        }
                    }
                }
            } catch (e: SQLException) {
                "${e.message}"
            }

        private val startsSerializer = ListSerializer(Int.serializer())
        private val pointsSerializer = ListSerializer(TrackPoint.serializer())

        /**
         * Append-only: `void` makes a claim solo, `join` links it to `with_seq`, `retract` deletes it (final); the last
         * event per claim wins.
         */
        private val LINK_EVENTS =
            """
            CREATE TABLE link_events(seq INTEGER PRIMARY KEY AUTOINCREMENT, kind TEXT NOT NULL,
              claim_seq INTEGER NOT NULL REFERENCES claims(seq), with_seq INTEGER REFERENCES claims(seq),
              player_id TEXT NOT NULL REFERENCES players(id), at INTEGER NOT NULL)
            """.trimIndent()

        /** At most one open request per pair of claims, in either direction. */
        private val JOIN_REQUESTS =
            listOf(
                """
                CREATE TABLE join_requests(id TEXT PRIMARY KEY, from_player TEXT NOT NULL REFERENCES players(id),
                  from_claim INTEGER NOT NULL REFERENCES claims(seq), to_player TEXT NOT NULL REFERENCES players(id),
                  to_claim INTEGER NOT NULL REFERENCES claims(seq), pair_lo INTEGER NOT NULL, pair_hi INTEGER NOT NULL,
                  created_at INTEGER NOT NULL, status TEXT NOT NULL, decided_at INTEGER)
                """.trimIndent(),
                "CREATE UNIQUE INDEX join_requests_one_open ON join_requests(pair_lo, pair_hi) WHERE status = 'open'",
            )

        /**
         * A player the admin allowed to register again on another phone, with the one-time code whose SHA-256 is
         * `code_hash`, until `until` (see [putHandover]).
         */
        private val HANDOVERS =
            """
            CREATE TABLE handovers(player_id TEXT PRIMARY KEY REFERENCES players(id), code_hash TEXT NOT NULL,
              until INTEGER NOT NULL)
            """.trimIndent()

        /**
         * Devices (concept rules 22 to 25): every token is a device with a short random `id` for the API, the name it
         * sent and when it was last used. A pairing code (only its SHA-256, `code_hash`) lets another device join as
         * `player_id` until `until`, once; `device_id` made it. Once used, `used_at` and the SHA-256 of the redeeming
         * device's pairing id (`pairing_hash`) let that device retry within the code's validity.
         */
        private val DEVICES =
            listOf(
                "CREATE UNIQUE INDEX tokens_id ON tokens(id)",
                """
                CREATE TABLE pairings(code_hash TEXT PRIMARY KEY, player_id TEXT NOT NULL REFERENCES players(id),
                  device_id TEXT NOT NULL, until INTEGER NOT NULL, used_at INTEGER, pairing_hash TEXT)
                """.trimIndent(),
            )

        /**
         * Landmarks: proposals with their point, and once approved when; one vote per player and landmark, the
         * latest kept. Expiry is not stored: a proposal not approved within 7 days of `proposed_at` has expired. When
         * one was rejected came later ([LANDMARKS_REJECTED]).
         */
        private val LANDMARKS =
            listOf(
                """
                CREATE TABLE landmarks(id TEXT PRIMARY KEY, name TEXT NOT NULL, icon TEXT NOT NULL,
                  lon REAL NOT NULL, lat REAL NOT NULL, proposed_by TEXT NOT NULL REFERENCES players(id),
                  proposed_at INTEGER NOT NULL, approved_at INTEGER)
                """.trimIndent(),
                """
                CREATE TABLE landmark_votes(landmark_id TEXT NOT NULL REFERENCES landmarks(id),
                  player_id TEXT NOT NULL REFERENCES players(id), yes INTEGER NOT NULL, at INTEGER NOT NULL,
                  PRIMARY KEY(landmark_id, player_id))
                """.trimIndent(),
            )

        /** When a landmark proposal was rejected by two no votes; null while it is not. */
        private const val LANDMARKS_REJECTED = "ALTER TABLE landmarks ADD COLUMN rejected_at INTEGER"

        /** A feedback admin (1) is told about other players' reports; only the host sets it, with the admin command. */
        private const val FEEDBACK_ADMIN = "ALTER TABLE players ADD COLUMN feedback_admin INTEGER NOT NULL DEFAULT 0"

        /**
         * Landmark photos (rules 38 to 41): the pictures (JPEG, as the server re-encoded them) by the id of the change
         * that sent them, and the changes in the order taken (`rowid`): a picture, one used again, or a removal (no
         * picture). Deleting a picture turns the changes that show it into removals.
         * `landmark_photo_uploads` notes when each player sent a new picture, for the daily limit: removing a picture
         * does not give its upload back. Rows older than a day go as new ones come.
         */
        private val LANDMARK_PHOTOS =
            listOf(
                """
                CREATE TABLE landmark_pictures(id TEXT PRIMARY KEY, landmark_id TEXT NOT NULL REFERENCES landmarks(id),
                  player_id TEXT NOT NULL REFERENCES players(id), at INTEGER NOT NULL, jpeg BLOB NOT NULL)
                """.trimIndent(),
                """
                CREATE TABLE landmark_photos(id TEXT PRIMARY KEY, landmark_id TEXT NOT NULL REFERENCES landmarks(id),
                  player_id TEXT NOT NULL REFERENCES players(id), at INTEGER NOT NULL,
                  picture_id TEXT REFERENCES landmark_pictures(id))
                """.trimIndent(),
                "CREATE INDEX landmark_photos_picture ON landmark_photos(picture_id)",
                """
                CREATE TABLE landmark_photo_uploads(player_id TEXT NOT NULL REFERENCES players(id),
                  at INTEGER NOT NULL)
                """.trimIndent(),
                "CREATE INDEX landmark_photo_uploads_player ON landmark_photo_uploads(player_id, at)",
            )

        /**
         * The claims table named [name] (the migration to version 9 builds it beside the old one): append-only, `seq`
         * the order of the log. `joint_with` links a claim to its group's root; `closing` marks the claim that closes
         * its run's loop by hand (rule 21), so a run has its own claim and at most one closing claim
         * ([CLAIMS_ONE_PER_RUN]).
         */
        private fun claimsTable(name: String) =
            """
            CREATE TABLE $name(seq INTEGER PRIMARY KEY AUTOINCREMENT, player_id TEXT NOT NULL REFERENCES players(id),
              run_id TEXT NOT NULL REFERENCES runs(id), accepted_at INTEGER NOT NULL, geometry_json TEXT NOT NULL,
              joint_with INTEGER REFERENCES claims(seq), joint_kind TEXT, closing INTEGER NOT NULL DEFAULT 0)
            """.trimIndent()

        /** One own claim and one closing claim per run at most; also the backstop for two closes at once. */
        private const val CLAIMS_ONE_PER_RUN = "CREATE UNIQUE INDEX claims_one_per_run ON claims(run_id, closing)"

        /**
         * Garmin on the server (concept rules 26 to 29): a player's Garmin key sealed with the host's secret
         * (`GarminVault`; never in the clear), the interval of the checks and their state as JSON (`GarminCheckState`:
         * last check, status, backoff, the activities of the last 7 days); and the devices that said they hold a key
         * of their own, which keeps the server from taking one.
         */
        private val GARMIN =
            listOf(
                """
                CREATE TABLE garmin_keys(player_id TEXT PRIMARY KEY REFERENCES players(id), sealed_key TEXT NOT NULL,
                  interval_minutes INTEGER NOT NULL, added_at INTEGER NOT NULL, state_json TEXT NOT NULL)
                """.trimIndent(),
                """
                CREATE TABLE garmin_phones(player_id TEXT NOT NULL REFERENCES players(id), device_id TEXT NOT NULL,
                  at INTEGER NOT NULL, PRIMARY KEY(player_id, device_id))
                """.trimIndent(),
            )

        /**
         * Polar on the server (concept rules 34 to 37): a player's link to their Polar account (the Polar user id, the
         * member id gebites registered them as, the access token sealed with the host's Polar secret, and the check
         * state as JSON, `PolarCheckState`); the client's webhook with its signing secret sealed; and the tokens still
         * to be withdrawn at Polar after a removal.
         */
        private val POLAR =
            listOf(
                """
                CREATE TABLE polar_links(player_id TEXT PRIMARY KEY REFERENCES players(id),
                  polar_user_id TEXT NOT NULL UNIQUE, member_id TEXT NOT NULL, sealed_token TEXT NOT NULL,
                  connected_at INTEGER NOT NULL, state_json TEXT NOT NULL)
                """.trimIndent(),
                """
                CREATE TABLE polar_webhook(id INTEGER PRIMARY KEY CHECK (id = 1), webhook_id TEXT NOT NULL,
                  url TEXT NOT NULL, sealed_secret TEXT NOT NULL, created_at INTEGER NOT NULL)
                """.trimIndent(),
                """
                CREATE TABLE polar_revocations(polar_user_id TEXT PRIMARY KEY, player_id TEXT NOT NULL,
                  sealed_token TEXT NOT NULL, at INTEGER NOT NULL)
                """.trimIndent(),
            )

        /**
         * Web Push: the browsers' subscriptions, each of one device of a player (signing the device out removes it),
         * the player's push state (what was pushed already, as JSON, `PushState`), and the server's own keys (the VAPID
         * key pair, made at the first start that pushes).
         */
        private val PUSH =
            listOf(
                """
                CREATE TABLE push_subscriptions(endpoint TEXT PRIMARY KEY,
                  player_id TEXT NOT NULL REFERENCES players(id), device_id TEXT NOT NULL, p256dh TEXT NOT NULL,
                  auth TEXT NOT NULL, created_ms INTEGER NOT NULL)
                """.trimIndent(),
                "CREATE INDEX push_subscriptions_player ON push_subscriptions(player_id)",
                """
                CREATE TABLE push_state(player_id TEXT PRIMARY KEY REFERENCES players(id), state_json TEXT NOT NULL)
                """.trimIndent(),
                """
                CREATE TABLE server_keys(name TEXT PRIMARY KEY, private_key TEXT NOT NULL, public_key TEXT NOT NULL,
                  created_at INTEGER NOT NULL)
                """.trimIndent(),
            )

        /** Who is told when whom claims land (rule 45): `follower_id` follows `player_id` since `at`. */
        private val FOLLOWS =
            """
            CREATE TABLE follows(follower_id TEXT NOT NULL REFERENCES players(id),
              player_id TEXT NOT NULL REFERENCES players(id), at INTEGER NOT NULL,
              PRIMARY KEY(follower_id, player_id))
            """.trimIndent()

        /** Who follows whoever joins (1): a new player gets their row in `follows` with their own ([insertPlayer]). */
        private const val FOLLOWS_NEW = "ALTER TABLE players ADD COLUMN follows_new INTEGER NOT NULL DEFAULT 0"

        /**
         * The reactions to landmark photos (rule 47), one row per picture and player: `emoji` is a `Reaction` key, null
         * once taken back (the row stays, so its adder is not told again), `at` when it last changed. No id is ever
         * given twice, as devices remember the ones they told.
         */
        private val LANDMARK_REACTIONS =
            """
            CREATE TABLE landmark_reactions(id INTEGER PRIMARY KEY AUTOINCREMENT,
              picture_id TEXT NOT NULL REFERENCES landmark_pictures(id),
              player_id TEXT NOT NULL REFERENCES players(id), emoji TEXT, at INTEGER NOT NULL,
              UNIQUE(picture_id, player_id))
            """.trimIndent()

        /** The version whose stored loop counts are still all loops of a run, small ones too. */
        private const val LOOPS_RECOUNTED_FROM = 16

        /** The version whose stored claims may still have thin parts. */
        private const val CLAIMS_TRIMMED_FROM = 18

        /** The statements that take the schema from version k to k + 1. */
        private val MIGRATIONS =
            mapOf(
                // Pauses: where a run resumed, so its stored raw input can be detected again
                1 to listOf("ALTER TABLE runs ADD COLUMN segment_starts TEXT NOT NULL DEFAULT '[]'"),
                // Colours may repeat: the inline UNIQUE on color cannot be dropped, so the table is rebuilt
                2 to
                    listOf(
                        """
                        CREATE TABLE players_new(id TEXT PRIMARY KEY, name TEXT NOT NULL,
                          name_key TEXT NOT NULL UNIQUE, color INTEGER NOT NULL, created_at INTEGER NOT NULL,
                          registration_hash TEXT UNIQUE)
                        """.trimIndent(),
                        "INSERT INTO players_new(id, name, name_key, color, created_at, registration_hash) " +
                            "SELECT id, name, name_key, color, created_at, registration_hash FROM players",
                        "DROP TABLE players",
                        "ALTER TABLE players_new RENAME TO players",
                    ),
                // Joint runs: the link of a claim to its group's root, and the link events (disputes, later joins)
                3 to
                    listOf(
                        "ALTER TABLE claims ADD COLUMN joint_with INTEGER REFERENCES claims(seq)",
                        "ALTER TABLE claims ADD COLUMN joint_kind TEXT",
                        LINK_EVENTS,
                    ),
                // Join requests ("we ran together" by consent): workflow state, only an accepted one reaches the log
                4 to JOIN_REQUESTS,
                // Deleting runs: a deleted run stays (its id is never taken again), marked; its claim is retracted
                5 to listOf("ALTER TABLE runs ADD COLUMN deleted_at INTEGER"),
                // Moving a player to a new phone (admin command)
                6 to listOf(HANDOVERS),
                // Landmarks: proposed and voted on by the players, a bonus for whoever holds one
                7 to LANDMARKS,
                // Closing a run by hand: a run has its claim and at most one closing claim. The inline UNIQUE on
                // run_id cannot be dropped, so the table is rebuilt with the same seqs; its AUTOINCREMENT counter
                // carries over, so no seq is ever given twice. Link events, join requests and joint_with keep
                // pointing at claims by name
                8 to
                    listOf(
                        claimsTable("claims_new"),
                        "INSERT INTO claims_new(seq, player_id, run_id, accepted_at, geometry_json, joint_with, " +
                            "joint_kind) SELECT seq, player_id, run_id, accepted_at, geometry_json, joint_with, " +
                            "joint_kind FROM claims",
                        // The counter as it was, also when it ran ahead of the rows or the table is empty
                        "DELETE FROM sqlite_sequence WHERE name = 'claims_new'",
                        "INSERT INTO sqlite_sequence(name, seq) SELECT 'claims_new', max(" +
                            "coalesce((SELECT max(seq) FROM claims_new), 0), " +
                            "coalesce((SELECT seq FROM sqlite_sequence WHERE name = 'claims'), 0))",
                        "DROP TABLE claims",
                        "ALTER TABLE claims_new RENAME TO claims",
                        CLAIMS_ONE_PER_RUN,
                    ),
                // Several devices per player: every token gets an id of its own (a fresh random one for each token
                // there is), a name and when it was last used; pairing codes let a device add another
                9 to
                    listOf(
                        "ALTER TABLE tokens ADD COLUMN id TEXT",
                        "ALTER TABLE tokens ADD COLUMN label TEXT NOT NULL DEFAULT '${DeviceLimits.DEFAULT_LABEL}'",
                        "ALTER TABLE tokens ADD COLUMN last_seen_at INTEGER",
                        "UPDATE tokens SET id = lower(hex(randomblob($DEVICE_ID_BYTES)))",
                    ) + DEVICES,
                // Garmin on the server: keys sealed with the host's secret, and the phones that hold one
                10 to GARMIN,
                // Polar on the server, and where a run the server fetched came from
                11 to POLAR + "ALTER TABLE runs ADD COLUMN source TEXT",
                // Web Push for the web app
                12 to PUSH,
                // Landmark proposals can be rejected
                13 to listOf(LANDMARKS_REJECTED),
                // Feedback admins: made by the host with the admin command, told about other players' reports
                14 to listOf(FEEDBACK_ADMIN),
                // Landmark photos: the holders' pictures, and when each holding's photo was set or removed
                15 to LANDMARK_PHOTOS,
                // Small loops no longer count: the stored counts are worked out again ([recountLoops])
                LOOPS_RECOUNTED_FROM to emptyList(),
                // Following players: told when they claim land
                17 to listOf(FOLLOWS),
                // Claims keep only land at least 20 m wide: the stored ones of open seasons too ([trimClaims])
                CLAIMS_TRIMMED_FROM to emptyList(),
                // Following whoever joins: off for everybody
                19 to listOf(FOLLOWS_NEW),
                // Reactions to landmark photos
                20 to listOf(LANDMARK_REACTIONS),
            )

        private val SCHEMA =
            listOf(
                """
                CREATE TABLE players(id TEXT PRIMARY KEY, name TEXT NOT NULL, name_key TEXT NOT NULL UNIQUE,
                  color INTEGER NOT NULL, created_at INTEGER NOT NULL, registration_hash TEXT UNIQUE)
                """.trimIndent(),
                """
                CREATE TABLE tokens(token_hash TEXT PRIMARY KEY, player_id TEXT NOT NULL REFERENCES players(id),
                  created_at INTEGER NOT NULL, id TEXT,
                  label TEXT NOT NULL DEFAULT '${DeviceLimits.DEFAULT_LABEL}', last_seen_at INTEGER)
                """.trimIndent(),
                """
                CREATE TABLE runs(id TEXT PRIMARY KEY, player_id TEXT NOT NULL REFERENCES players(id),
                  started_at INTEGER NOT NULL, ended_at INTEGER NOT NULL, uploaded_at INTEGER NOT NULL,
                  imported INTEGER NOT NULL, loops INTEGER NOT NULL, track_json TEXT NOT NULL,
                  segment_starts TEXT NOT NULL DEFAULT '[]', deleted_at INTEGER, source TEXT)
                """.trimIndent(),
                claimsTable("claims"),
                CLAIMS_ONE_PER_RUN,
                LINK_EVENTS,
                HANDOVERS,
            ) + JOIN_REQUESTS + LANDMARKS + LANDMARKS_REJECTED + DEVICES + GARMIN + POLAR + PUSH +
                FEEDBACK_ADMIN + LANDMARK_PHOTOS + FOLLOWS + FOLLOWS_NEW + LANDMARK_REACTIONS

        /**
         * Opens (or creates) the database at [path] in WAL mode and brings its schema up to date; by [clock] a
         * migration knows which seasons are final.
         */
        fun open(
            path: String,
            clock: () -> Long = System::currentTimeMillis,
        ): Store {
            val connection = DriverManager.getConnection("jdbc:sqlite:$path")
            try {
                connection.createStatement().use { st ->
                    st.executeQuery("PRAGMA journal_mode=WAL").use { rs ->
                        rs.next()
                        val mode = rs.getString(1)
                        check(mode.equals("wal", ignoreCase = true)) { "journal_mode is $mode, not wal" }
                    }
                    // FULL: a commit survives a power loss too, not only a crash of the process. Writes are rare
                    // (a run, a dispute), so the extra sync per commit does not matter
                    st.execute("PRAGMA synchronous=FULL")
                    st.execute("PRAGMA foreign_keys=ON")
                    st.execute("PRAGMA busy_timeout=5000")
                }
                return Store(connection).also { it.migrate(path, clock()) }
            } catch (t: Throwable) {
                connection.close()
                throw t
            }
        }
    }
}

/** A stored landmark picture: [id], of landmark [landmarkId], sent by [playerId] at [atMs]. */
data class LandmarkPictureInfo(
    val id: String,
    val landmarkId: String,
    val playerId: String,
    val atMs: Long,
)

/**
 * A player's Garmin key on the server: [sealedKey] as `GarminVault` sealed it, the interval of the checks and their
 * state ([stateJson], a `GarminCheckState`).
 */
data class GarminKeyRow(
    val playerId: String,
    val sealedKey: String,
    val intervalMinutes: Int,
    val addedAtMs: Long,
    val stateJson: String,
) {
    override fun toString(): String = "GarminKeyRow(playerId=$playerId, sealedKey=<sealed>, interval=$intervalMinutes)"
}

/** A join request as stored (see `JoinRequestDto`); [decidedAtMs] once it is no longer open. */
data class JoinRequestRow(
    val id: String,
    val fromPlayer: String,
    val fromClaim: Long,
    val toPlayer: String,
    val toClaim: Long,
    val createdAtMs: Long,
    val status: String,
    val decidedAtMs: Long? = null,
)

/** A claim to insert with its run; [jointWith]/[jointKind] when the server matched it as a joint run. */
data class ClaimInsert(
    val acceptedAtMs: Long,
    val geometryJson: String,
    val jointWith: Long? = null,
    val jointKind: String? = null,
)

/** The admin's handover of [playerId] to a new phone: [codeHash] is the SHA-256 (hex) of the one-time code. */
data class Handover(
    val playerId: String,
    val codeHash: String,
    val untilMs: Long,
)

/**
 * A pairing code of player [playerId], made by device [deviceId]: [codeHash] is the SHA-256 (hex) of the code, valid
 * until [untilMs] and once. A used one keeps when ([usedAtMs]) and the SHA-256 of the redeeming device's pairing id
 * ([pairingHash]), for that device's retries.
 */
data class Pairing(
    val codeHash: String,
    val playerId: String,
    val deviceId: String,
    val untilMs: Long,
    val usedAtMs: Long? = null,
    val pairingHash: String? = null,
)

/**
 * A player's link to Polar: their Polar user id, the [memberId] gebites registered them as, the token as
 * `SecretVault` sealed it for the player, and the check state ([stateJson], a `PolarCheckState`).
 */
data class PolarLinkRow(
    val playerId: String,
    val polarUserId: String,
    val memberId: String,
    val sealedToken: String,
    val connectedAtMs: Long,
    val stateJson: String,
) {
    override fun toString(): String = "PolarLinkRow(playerId=$playerId, polarUserId=$polarUserId, sealedToken=<sealed>)"
}

/** The client's webhook at Polar: its id, [url] and the signing secret as `SecretVault` sealed it ("webhook"). */
data class PolarWebhookRow(
    val webhookId: String,
    val url: String,
    val sealedSecret: String,
    val createdAtMs: Long,
) {
    override fun toString(): String = "PolarWebhookRow(webhookId=$webhookId, url=$url, sealedSecret=<sealed>)"
}

/**
 * A token to withdraw at Polar: its link's token as `SecretVault` sealed it for player [playerId] (moved as it is, so
 * the admin command needs no secret; the player may be gone).
 */
data class PolarRevocationRow(
    val polarUserId: String,
    val playerId: String,
    val sealedToken: String,
    val atMs: Long,
) {
    override fun toString(): String = "PolarRevocationRow(polarUserId=$polarUserId, sealedToken=<sealed>)"
}

/**
 * A browser's push subscription: its [endpoint] at the push service and its keys ([p256dh], [auth], base64url) for
 * device [deviceId] of player [playerId]. Its [toString] shows neither the endpoint in full nor the keys.
 */
data class PushSubscriptionRow(
    val endpoint: String,
    val playerId: String,
    val deviceId: String,
    val p256dh: String,
    val auth: String,
    val createdMs: Long,
) {
    override fun toString(): String = "PushSubscriptionRow(endpoint=${redactEndpoint(endpoint)}, playerId=$playerId)"
}

/** A key pair of the server's own, named [name]: the private and public key, base64url. */
data class ServerKeyRow(
    val name: String,
    val privateKey: String,
    val publicKey: String,
    val createdAtMs: Long,
) {
    override fun toString(): String = "ServerKeyRow(name=$name, privateKey=<set>)"
}
