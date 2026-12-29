package de.gebites.server

import de.gebites.core.api.ClaimDto
import de.gebites.core.api.LinkEventDto
import de.gebites.core.api.nameKey
import de.gebites.core.api.normalizeName
import de.gebites.core.landmark.LandmarkPoint
import de.gebites.core.landmark.Landmarks
import de.gebites.core.territory.World
import java.io.PrintStream
import java.security.SecureRandom
import java.time.Instant

/**
 * `gebites-server admin <command>`: account chores on the database at `GEBITES_DB`, while the server is stopped (the
 * server keeps everything in memory and reads the database only at start; [DbLock] refuses to run both at once).
 * Every command is one transaction. A player is given by id or by name.
 *
 * - `players`: id, name, colour, tokens and runs of every player, and whether a feedback admin.
 * - `rename <player> <new name>`: the name as the app would accept it (unique, 1 to 16 characters).
 * - `devices <player>`: the player's devices (tokens): id, name, when it joined and when it was last used.
 * - `revoke-tokens <player>`: every device of the player is signed out (it answers 401 from then on) and its open
 *   pairing codes are deleted. A Garmin key on the server stays.
 * - `feedback-admin <player> on|off`: the player is told of other players' feedback reports (concept rule 16) from the
 *   server's next start, or no longer.
 * - `handover <player> [hours]`: for a player without a signed-in device (one with a device adds another itself, with
 *   a pairing code from the app's settings), prints a one-time code. For the next [hours] (default 1), registering on a new phone
 *   with the player's name and that code in place of the invite code gets this player (with its land and points),
 *   once. Only the code's SHA-256 is stored.
 * - `remove <player>`: signs the player out (deleting their pairing codes too) and deletes all their runs, as if each was deleted in the app (a run
 *   closed by hand with both its claims): their land goes back to whoever held it before, from the start. Their
 *   pending landmark proposals and their votes on pending proposals are withdrawn; approved landmarks they proposed
 *   stay. Their landmark photos are deleted, and the reactions they gave to others'. Their Garmin key on the server and its state are deleted, and so is their link to Polar (the server asks
 *   Polar to withdraw its access once it runs again). The player stays listed with 0 points. The world is replayed (with the approved landmarks) before the
 *   commit, so a removal the server could not replay at its next start is not stored.
 *
 * - `landmark-photos`: every landmark photo: its id, the landmark, who sent it and when.
 * - `delete-landmark-photo <id>`: deletes a landmark photo (rule 41) wherever it shows, as its holder's Remove does.
 *
 * [replay] builds the world as the server does at start ([World.replay] with the approved landmarks; tests inject
 * failures).
 */
class Admin(
    private val store: Store,
    private val out: PrintStream,
    private val clock: () -> Long = System::currentTimeMillis,
    private val replay: (List<ClaimDto>, List<LinkEventDto>, List<LandmarkPoint>) -> World = { c, l, m ->
        World.replay(c, l, landmarks = m)
    },
) {
    private val random = SecureRandom()

    /** Runs [args] (the command and its arguments); returns the exit status, 64 on a usage error. */
    fun run(args: List<String>): Int {
        val command = args.firstOrNull()
        val rest = args.drop(1)
        return try {
            when {
                command == "players" && rest.isEmpty() -> {
                    players()
                }

                command == "devices" && rest.size == 1 -> {
                    devices(rest[0])
                }

                command == "rename" && rest.size == 2 -> {
                    rename(rest[0], rest[1])
                }

                command == "revoke-tokens" && rest.size == 1 -> {
                    revokeTokens(rest[0])
                }

                command == "handover" && rest.size in 1..2 -> {
                    handover(rest[0], rest.getOrNull(1))
                }

                command == "remove" && rest.size == 1 -> {
                    remove(rest[0])
                }

                command == "landmark-photos" && rest.isEmpty() -> {
                    landmarkPhotos()
                }

                command == "delete-landmark-photo" && rest.size == 1 -> {
                    deleteLandmarkPhoto(rest[0])
                }

                command == "feedback-admin" && rest.size == 2 && rest[1] in setOf("on", "off") -> {
                    feedbackAdmin(rest[0], rest[1] == "on")
                }

                else -> {
                    return usage()
                }
            }
            0
        } catch (e: AdminException) {
            out.println("error: ${e.message}")
            1
        }
    }

    private fun usage(): Int {
        out.println(
            """
            usage: gebites-server admin <command>, with the server stopped
              players                         list the players
              devices <player>                list the devices of a player
              rename <player> <name>          rename a player
              revoke-tokens <player>          sign every device of a player out
              handover <player> [hours]       a one-time code to join as the player on a new phone (default 1 hour)
              remove <player>                 sign a player out, delete all their runs, their Garmin key and Polar link
              feedback-admin <player> on|off  tell the player of other players' feedback reports, or stop
              landmark-photos                 list the landmark photos
              delete-landmark-photo <id>      delete a landmark photo wherever it shows
            <player> is a player id or name.
            """.trimIndent(),
        )
        return EXIT_USAGE
    }

    private fun players() {
        for (p in store.loadPlayers()) {
            val tokens = store.countOf("tokens", p.id)
            val runs = store.liveRunsOf(p.id).size
            val admin = if (p.feedbackAdmin) "  feedback admin" else ""
            out.println("${p.id}  ${p.name}  colour ${p.colorIndex}  tokens $tokens  runs $runs$admin")
        }
    }

    private fun devices(who: String) {
        val player = find(who)
        val devices = store.loadTokens().filter { it.playerId == player.id }
        if (devices.isEmpty()) out.println("${player.name} has no signed-in device")
        for (d in devices) {
            val seen = d.lastSeenAtMs?.let { Instant.ofEpochMilli(it).toString() } ?: "never"
            out.println("${d.id}  ${d.label}  joined ${Instant.ofEpochMilli(d.createdAtMs)}  last seen $seen")
        }
    }

    private fun rename(
        who: String,
        newName: String,
    ) {
        val player = find(who)
        val name = normalizeName(newName) ?: throw AdminException("names have 1 to 16 characters, no control ones")
        val taken = store.loadPlayers().any { it.id != player.id && nameKey(it.name) == nameKey(name) }
        if (taken) throw AdminException("the name $name is taken")
        store.renamePlayer(player.id, name)
        out.println("Renamed ${player.name} to $name")
    }

    private fun feedbackAdmin(
        who: String,
        on: Boolean,
    ) {
        val player = find(who)
        store.setFeedbackAdmin(player.id, on)
        out.println(
            if (on) "${player.name} is a feedback admin from the next start" else "${player.name} is no feedback admin",
        )
    }

    private fun landmarkPhotos() {
        val players = store.loadPlayers().associate { it.id to it.name }
        val names = store.loadLandmarks().associate { it.id to it.name }
        val pictures = store.loadLandmarkPictureInfos()
        if (pictures.isEmpty()) out.println("No landmark photos")
        for (p in pictures) {
            val who = players[p.playerId] ?: p.playerId
            out.println("${p.id}  ${names[p.landmarkId] ?: p.landmarkId}  by $who  ${Instant.ofEpochMilli(p.atMs)}")
        }
    }

    private fun deleteLandmarkPhoto(id: String) {
        // Each change that showed it becomes a removal at its moment, as after the holder's Remove
        val n = store.transaction { store.deleteLandmarkPictures(listOf(id)) }
        if (n == 0) throw AdminException("no landmark photo $id")
        out.println("Deleted landmark photo $id")
    }

    private fun revokeTokens(who: String) {
        val player = find(who)
        val n = store.deleteTokens(player.id)
        out.println("Revoked $n tokens of ${player.name}")
    }

    private fun handover(
        who: String,
        hours: String?,
    ) {
        val player = find(who)
        val h = hours?.let { it.toIntOrNull()?.takeIf { n -> n in 1..MAX_HANDOVER_HOURS } }
        if (hours != null && h == null) throw AdminException("hours must be 1 to $MAX_HANDOVER_HOURS")
        val until = clock() + (h ?: 1) * HOUR_MS
        val code = handoverCode()
        store.putHandover(Handover(player.id, sha256(code), until))
        out.println("Handover code for ${player.name}: $code")
        out.println(
            "Within ${h ?: 1} h, join on the new phone with the name ${player.name} and this code as the invite " +
                "code, once. The old phone stays signed in; revoke-tokens signs it out (and the new one too, so do " +
                "that first).",
        )
    }

    private fun remove(who: String) {
        val player = find(who)
        val now = clock()
        val runs = store.liveRunsOf(player.id)
        var proposals = 0
        var photos = 0
        var reactions = 0
        try {
            store.transaction {
                store.deleteTokens(player.id)
                store.deleteGarminOf(player.id)
                // The server asks Polar to withdraw the access once it runs again
                store.deletePolarOf(player.id, now)
                for ((runId, seqs) in runs) {
                    val close = seqs.flatMap(store::openJoinRequestsOf).distinct()
                    store.deleteRun(runId, seqs, player.id, now, close)
                }
                proposals = store.removePendingLandmarksOf(player.id, now - Landmarks.EXPIRES_AFTER_MS)
                photos = store.deleteLandmarkPhotosOf(player.id)
                reactions = store.deleteReactionsOf(player.id)
                // What the server replays at its next start, checked before the commit
                replay(
                    store.loadClaims().map(::claimDto),
                    store.loadLinkEvents(),
                    Landmarks.scored(store.loadLandmarks()),
                )
            }
        } catch (e: UnreadableDataException) {
            throw AdminException("nothing changed: ${e.message}")
        } catch (e: RuntimeException) {
            throw AdminException("the removal cannot be replayed, nothing changed: ${e.message}")
        }
        out.println(
            "Removed ${player.name}: signed out, ${runs.size} runs deleted, $proposals pending landmark proposals " +
                "withdrawn, $photos landmark photos and $reactions reactions deleted",
        )
    }

    /** The player with id [who], else the one named [who] (as the app normalises names). */
    private fun find(who: String): PlayerRow {
        val players = store.loadPlayers()
        return players.firstOrNull { it.id == who }
            ?: normalizeName(who)?.let(::nameKey)?.let { key -> players.firstOrNull { nameKey(it.name) == key } }
            ?: throw AdminException("no player $who")
    }

    /** [HANDOVER_CODE_LENGTH] characters of [CODE_ALPHABET]: 50 random bits. */
    private fun handoverCode(): String = oneTimeCode(random, HANDOVER_CODE_LENGTH)

    private class AdminException(
        message: String,
    ) : Exception(message)

    companion object {
        const val EXIT_USAGE = 64
        private const val HOUR_MS = 60 * 60 * 1000L
        private const val MAX_HANDOVER_HOURS = 72
        private const val HANDOVER_CODE_LENGTH = 10
    }
}

/** The characters of one-time codes (handover and pairing): base32 without look-alikes (no 0, 1, l, o). */
internal const val CODE_ALPHABET = "abcdefghijkmnpqrstuvwxyz23456789"

/** A one-time code of [length] random characters of [CODE_ALPHABET] (5 bits each). */
internal fun oneTimeCode(
    random: SecureRandom,
    length: Int,
): String = String(CharArray(length) { CODE_ALPHABET[random.nextInt(CODE_ALPHABET.length)] })
