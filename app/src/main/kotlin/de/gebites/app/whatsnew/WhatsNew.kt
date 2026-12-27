package de.gebites.app.whatsnew

import android.content.Context
import androidx.core.content.edit
import de.gebites.core.GebitesJson
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** The asset with the entries; the web app reads the same file (web/src/whatsNew.ts). */
const val WHATS_NEW_ASSET = "whats-new.json"

private const val PREFS = "whats_new"
private const val SEEN = "seen"

/** An app an entry is for. */
@Serializable
enum class WhatsNewPlatform {
    @SerialName("app")
    App,

    @SerialName("web")
    Web,
}

/** The screen the button of an entry opens. */
@Serializable
enum class WhatsNewTarget {
    @SerialName("standings")
    Standings,

    @SerialName("landmarks")
    Landmarks,

    @SerialName("history")
    History,

    @SerialName("import")
    Import,

    /** "How it works" at a section. */
    @SerialName("how-landmarks")
    HowLandmarks,

    @SerialName("how-awards")
    HowAwards,

    @SerialName("how-points")
    HowPoints,

    @SerialName("how-loops")
    HowLoops,
}

/**
 * One highlight of whats-new.json. [id] counts up and is never used again: a device remembers the newest it saw.
 * [rule] marks a changed game rule. [icon] is a drawable's name without "ic_" that both apps have.
 */
@Serializable
data class WhatsNewEntry(
    val id: Int,
    /** The release it comes with, like "0.18.0": the next minor when it is written, as a highlight is always a feat. */
    val version: String,
    /** The day it was written, like "2026-12-26". */
    val date: String,
    val on: List<WhatsNewPlatform>,
    val rule: Boolean = false,
    val icon: String,
    val title: String,
    val text: String,
    val open: WhatsNewTarget? = null,
)

/** The entries of whats-new.json's [text], newest first. */
fun parseWhatsNew(text: String): List<WhatsNewEntry> = GebitesJson.decodeFromString(text)

/** Those of [entries] after [seen], changed rules first, else in their order. */
fun unseenEntries(
    entries: List<WhatsNewEntry>,
    seen: Int,
): List<WhatsNewEntry> = entries.filter { it.id > seen }.sortedByDescending { it.rule }

/**
 * What changed for the player: [entries] for this app, and those not seen on this phone yet ([unseen]). Without an
 * account everything counts as seen ([watch]), as nothing is new to a new player. A phone that played before this list
 * existed has seen none of it.
 */
class WhatsNew(
    private val load: () -> Int?,
    private val save: (Int) -> Unit,
    read: () -> String,
) {
    private val all: List<WhatsNewEntry> by lazy { runCatching { parseWhatsNew(read()) }.getOrDefault(emptyList()) }

    /** Every entry for this app, newest first. */
    val entries: List<WhatsNewEntry> by lazy { all.filter { WhatsNewPlatform.App in it.on } }

    private val seen = MutableStateFlow(load() ?: 0)

    val unseen: Flow<List<WhatsNewEntry>> = seen.map { unseenEntries(entries, it) }

    /** Marks everything seen whenever [joined] says this phone has no account: at the start, or once it lost it. */
    suspend fun watch(joined: Flow<Boolean>) {
        joined.collect { if (!it) markSeen() }
    }

    /** The list was closed, or its card put away: nothing up to now shows again. Never goes back. */
    @Synchronized
    fun markSeen() {
        val newest = all.maxOfOrNull { it.id } ?: return
        if (newest <= (load() ?: 0)) return
        save(newest)
        seen.update { maxOf(it, newest) }
    }
}

/** [WhatsNew] from the app's asset, its memory in SharedPreferences. */
fun whatsNewOf(context: Context): WhatsNew {
    val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    return WhatsNew(
        load = { prefs.getInt(SEEN, 0).takeIf { it > 0 } },
        save = { prefs.edit { putInt(SEEN, it) } },
        read = {
            context.assets
                .open(WHATS_NEW_ASSET)
                .bufferedReader()
                .use { it.readText() }
        },
    )
}
