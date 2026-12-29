package de.gebites.core.landmark

/**
 * The emojis a landmark photo can be reacted to with (rule 47), in the order they show. The wire and the database hold
 * the [key], never the emoji itself, whose spelling differs (the heart is one with and without its variation selector).
 */
enum class Reaction(
    val key: String,
    val emoji: String,
) {
    HEART("heart", "\u2764\uFE0F"),
    LAUGH("laugh", "\uD83D\uDE02"),
    FIRE("fire", "\uD83D\uDD25"),
    WOW("wow", "\uD83D\uDE2E"),
    CLAP("clap", "\uD83D\uDC4F"),
    MUSCLE("muscle", "\uD83D\uDCAA"),
    ;

    companion object {
        /** The reaction of [key]; null for one this version does not know. */
        fun of(key: String?): Reaction? = entries.firstOrNull { it.key == key }
    }
}
