package de.gebites.server

import de.gebites.core.GebitesJson
import de.gebites.core.api.nameKey
import de.gebites.core.api.normalizeName
import de.gebites.core.score.Season
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import java.io.File
import java.io.IOException

/**
 * An award the server's operator gives by hand for a season (concept rule 48): its [title], what it is for ([text]),
 * the [winner] and the [runnersUp] from second place on, each a player's id or name.
 */
@Serializable
data class SpecialAward(
    val title: String,
    val text: String,
    val winner: String,
    val runnersUp: List<String> = emptyList(),
)

/**
 * The special awards in the JSON [file] (GEBITES_SPECIAL_AWARDS_FILE): an object of [SpecialAward]s by season key
 * ("2026-12"). [IllegalStateException] (a refused setting) when it cannot be read, or an award's season is none or its
 * title, text or a player is blank.
 */
internal fun readSpecialAwards(file: File): Map<Season, SpecialAward> {
    val awards =
        try {
            GebitesJson.decodeFromString(
                MapSerializer(String.serializer(), SpecialAward.serializer()),
                file.readText(),
            )
        } catch (_: IOException) {
            error("GEBITES_SPECIAL_AWARDS_FILE cannot be read: $file")
        } catch (e: SerializationException) {
            error("GEBITES_SPECIAL_AWARDS_FILE holds no special awards: ${e.message}")
        }
    return awards.entries.associate { (key, award) ->
        val season = Season.parse(key) ?: error("GEBITES_SPECIAL_AWARDS_FILE: $key is no season like 2026-12")
        check((listOf(award.title, award.text, award.winner) + award.runnersUp).none { it.isBlank() }) {
            "GEBITES_SPECIAL_AWARDS_FILE: the award of $key has a blank title, text or player"
        }
        season to award
    }
}

private val WHITESPACE = Regex("""\s+""")

/** [text] on one line: one wrapped in the configuration reads the same in the app and the web app. */
internal fun oneLine(text: String): String = text.trim().replace(WHITESPACE, " ")

/** The player [who] names, by id or else by name as registering compares them; null when there is none. */
internal fun Map<String, PlayerRow>.named(who: String): PlayerRow? =
    this[who.trim()]
        ?: normalizeName(who)?.let(::nameKey)?.let { key -> values.firstOrNull { nameKey(it.name) == key } }
