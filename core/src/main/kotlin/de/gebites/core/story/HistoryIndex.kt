package de.gebites.core.story

/**
 * The claims of a log that count by number (from 0, in the order they were applied) and by time, for the history
 * slider: claim number i is [seqs] i and shows from the minute [shownMs] i, never before the claim ahead of it. The
 * same numbers and minutes as [de.gebites.core.territory.WorldHistory], without the land.
 */
class HistoryIndex(
    private val seqs: List<Long>,
    private val shownMs: List<Long>,
) {
    init {
        require(seqs.size == shownMs.size) { "${seqs.size} seqs, ${shownMs.size} times" }
    }

    /** How many claims there are. */
    val size: Int get() = seqs.size

    /** The seq of claim number [index]. */
    fun seqAt(index: Int): Long = seqs[index]

    /** The number of claim [seq], -1 when it is not among them. */
    fun indexOf(seq: Long): Int = seqs.binarySearch(seq).coerceAtLeast(-1)

    /** From when claim number [index] shows: the start of its minute. */
    fun shownFrom(index: Int): Long = shownMs[index]

    /** How many claims show at [tMs]: those whose minute is at or before the one of [tMs]. */
    fun indexAt(tMs: Long): Int {
        var lo = 0
        var hi = shownMs.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (shownMs[mid] <= tMs) lo = mid + 1 else hi = mid
        }
        return lo
    }

    companion object {
        val EMPTY = HistoryIndex(emptyList(), emptyList())
    }
}
