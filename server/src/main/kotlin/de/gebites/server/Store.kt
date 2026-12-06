package de.gebites.server

import de.gebites.core.GebitesJson
import de.gebites.core.api.nameKey
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import java.sql.Connection
import java.sql.DriverManager
import java.sql.ResultSet

/** A player as stored. Tokens live in their own table (a player can hold several). */
data class PlayerRow(
    val id: String,
    val name: String,
    val colorIndex: Int,
    val createdAtMs: Long,
    /** SHA-256 (hex) of the phone's registration id, for a retried register; null when registered without one. */
    val registrationHash: String? = null,
)

/** A bearer token as stored: its SHA-256 (hex), never the token itself. */
data class TokenRow(
    val tokenHash: String,
    val playerId: String,
    val createdAtMs: Long,
)

/** The owner and loop count of a stored run, without its track. */
data class RunRef(
    val playerId: String,
    val loops: Int,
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
)

/** A stored claim: [geometryJson] is the `ClaimDto.coordinates` JSON. */
data class ClaimRow(
    val seq: Long,
    val playerId: String,
    val runId: String,
    val acceptedAtMs: Long,
    val geometryJson: String,
)

/**
 * The SQLite database: one connection, plain JDBC, WAL. Blocking and not thread-safe: [GameService] serialises every
 * call. The claims table is append-only.
 */
class Store private constructor(
    private val connection: Connection,
) : AutoCloseable {
    /** Inserts a player with its first token, in one transaction. */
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
        }

    /** Adds a token for an existing player; earlier tokens stay valid. */
    fun insertToken(token: TokenRow) {
        insertTokenRow(token)
    }

    private fun insertTokenRow(t: TokenRow) {
        connection.prepareStatement("INSERT INTO tokens(token_hash, player_id, created_at) VALUES (?, ?, ?)").use {
            it.setString(1, t.tokenHash)
            it.setString(2, t.playerId)
            it.setLong(3, t.createdAtMs)
            it.executeUpdate()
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
        query("SELECT id, name, color, created_at, registration_hash FROM players ORDER BY created_at, id") {
            PlayerRow(it.getString(1), it.getString(2), it.getInt(3), it.getLong(4), it.getString(5))
        }

    fun loadTokens(): List<TokenRow> =
        query("SELECT token_hash, player_id, created_at FROM tokens ORDER BY created_at") {
            TokenRow(it.getString(1), it.getString(2), it.getLong(3))
        }

    /** Who uploaded the run [id] and how many loops it had; null when unknown. Reads no track. */
    fun findRunRef(id: String): RunRef? =
        connection.prepareStatement("SELECT player_id, loops FROM runs WHERE id = ?").use { st ->
            st.setString(1, id)
            st.executeQuery().use { rs -> if (rs.next()) RunRef(rs.getString(1), rs.getInt(2)) else null }
        }

    fun findRun(id: String): RunRow? =
        connection
            .prepareStatement(
                "SELECT id, player_id, started_at, ended_at, uploaded_at, imported, loops, track_json, " +
                    "segment_starts FROM runs WHERE id = ?",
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
                        "segment_starts) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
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
                    st.executeUpdate()
                }
            claim?.let { c ->
                connection
                    .prepareStatement(
                        "INSERT INTO claims(player_id, run_id, accepted_at, geometry_json) VALUES (?, ?, ?, ?) " +
                            "RETURNING seq",
                    ).use { st ->
                        st.setString(1, run.playerId)
                        st.setString(2, run.id)
                        st.setLong(3, c.acceptedAtMs)
                        st.setString(4, c.geometryJson)
                        st.executeQuery().use { rs ->
                            check(rs.next()) { "no seq returned" }
                            rs.getLong(1)
                        }
                    }
            }
        }

    /** Every claim, in seq order. */
    fun loadClaims(): List<ClaimRow> =
        query("SELECT seq, player_id, run_id, accepted_at, geometry_json FROM claims ORDER BY seq") {
            ClaimRow(it.getLong(1), it.getString(2), it.getString(3), it.getLong(4), it.getString(5))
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

    private fun <T> transaction(block: () -> T): T {
        connection.autoCommit = false
        try {
            val result = block()
            connection.commit()
            return result
        } catch (t: Throwable) {
            connection.rollback()
            throw t
        } finally {
            connection.autoCommit = true
        }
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
        )

    /** Creates the schema, or brings an older one up to [SCHEMA_VERSION] step by step, each step in a transaction. */
    private fun migrate() {
        var version = scalar("PRAGMA user_version").toInt()
        check(version <= SCHEMA_VERSION) {
            "database is newer than this server (user_version $version, expected $SCHEMA_VERSION)"
        }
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

    companion object {
        const val SCHEMA_VERSION = 3

        private val startsSerializer = ListSerializer(Int.serializer())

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
            )

        private val SCHEMA =
            listOf(
                """
                CREATE TABLE players(id TEXT PRIMARY KEY, name TEXT NOT NULL, name_key TEXT NOT NULL UNIQUE,
                  color INTEGER NOT NULL, created_at INTEGER NOT NULL, registration_hash TEXT UNIQUE)
                """.trimIndent(),
                """
                CREATE TABLE tokens(token_hash TEXT PRIMARY KEY, player_id TEXT NOT NULL REFERENCES players(id),
                  created_at INTEGER NOT NULL)
                """.trimIndent(),
                """
                CREATE TABLE runs(id TEXT PRIMARY KEY, player_id TEXT NOT NULL REFERENCES players(id),
                  started_at INTEGER NOT NULL, ended_at INTEGER NOT NULL, uploaded_at INTEGER NOT NULL,
                  imported INTEGER NOT NULL, loops INTEGER NOT NULL, track_json TEXT NOT NULL,
                  segment_starts TEXT NOT NULL DEFAULT '[]')
                """.trimIndent(),
                """
                CREATE TABLE claims(seq INTEGER PRIMARY KEY AUTOINCREMENT, player_id TEXT NOT NULL REFERENCES players(id),
                  run_id TEXT NOT NULL UNIQUE REFERENCES runs(id), accepted_at INTEGER NOT NULL,
                  geometry_json TEXT NOT NULL)
                """.trimIndent(),
            )

        /** Opens (or creates) the database at [path] in WAL mode and brings its schema up to date. */
        fun open(path: String): Store {
            val connection = DriverManager.getConnection("jdbc:sqlite:$path")
            try {
                connection.createStatement().use { st ->
                    st.executeQuery("PRAGMA journal_mode=WAL").use { rs ->
                        rs.next()
                        val mode = rs.getString(1)
                        check(mode.equals("wal", ignoreCase = true)) { "journal_mode is $mode, not wal" }
                    }
                    st.execute("PRAGMA synchronous=NORMAL")
                    st.execute("PRAGMA foreign_keys=ON")
                    st.execute("PRAGMA busy_timeout=5000")
                }
                return Store(connection).also { it.migrate() }
            } catch (t: Throwable) {
                connection.close()
                throw t
            }
        }
    }
}

/** A claim to insert with its run. */
data class ClaimInsert(
    val acceptedAtMs: Long,
    val geometryJson: String,
)
