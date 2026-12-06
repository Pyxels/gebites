package de.gebites.core.territory

/**
 * The players who own a piece of land together: one id for solo land, several for land of a joint run. The ids are
 * sorted and distinct, and sets compare by [key], so every device orders them the same way. Player ids are UUIDs and
 * never contain "+".
 */
class OwnerSet private constructor(
    val ids: List<String>,
) : Comparable<OwnerSet> {
    /** The ids joined by "+": the plain id for a solo owner. */
    val key: String = ids.joinToString(SEPARATOR)

    val isSolo: Boolean get() = ids.size == 1

    operator fun contains(id: String): Boolean = ids.binarySearch(id) >= 0

    override fun compareTo(other: OwnerSet): Int = key.compareTo(other.key)

    override fun equals(other: Any?): Boolean = other is OwnerSet && other.key == key

    override fun hashCode(): Int = key.hashCode()

    override fun toString(): String = key

    companion object {
        const val SEPARATOR = "+"

        fun solo(id: String): OwnerSet = OwnerSet(listOf(id))

        /** The set of [ids]; at least one. */
        fun of(ids: Collection<String>): OwnerSet {
            require(ids.isNotEmpty()) { "an owner set needs an owner" }
            return OwnerSet(ids.toSortedSet().toList())
        }

        fun of(vararg ids: String): OwnerSet = of(ids.toList())

        /** The set of a [key]. */
        fun parse(key: String): OwnerSet = of(key.split(SEPARATOR))
    }
}
