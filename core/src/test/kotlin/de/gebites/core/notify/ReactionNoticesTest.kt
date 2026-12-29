package de.gebites.core.notify

import de.gebites.core.api.LandmarkDto
import de.gebites.core.api.LandmarkPhotoDto
import de.gebites.core.api.PhotoReactionDto
import de.gebites.core.api.PhotoReactionsDto
import de.gebites.core.landmark.LandmarkPhotos
import de.gebites.core.landmark.Reaction
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ReactionNoticesTest {
    /** Ann ("p1") added a1 and used it again later, Bob ("p2") added b1 to the same landmark. */
    private val mill =
        LandmarkDto(
            "l1",
            "Mill",
            "windmill",
            8.6,
            50.1,
            "p1",
            1,
            photos =
                listOf(
                    LandmarkPhotoDto("a1", "p1", 10, "a1"),
                    LandmarkPhotoDto("b1", "p2", 20, "b1"),
                    LandmarkPhotoDto("a2", "p1", 30, "a1"),
                    LandmarkPhotoDto("gone", "p1", 40, null),
                ),
        )
    private val landmarks = listOf(mill)

    private fun of(
        picture: String,
        vararg reactions: PhotoReactionDto,
    ) = PhotoReactionsDto(picture, reactions.toList())

    private fun tell(
        reactions: List<PhotoReactionsDto>,
        notified: Set<Long>?,
    ): Pair<List<ReactionNotice>, Set<Long>> {
        val told = ReactionNotices.toNotify(reactions, landmarks, "p1", notified)
        return told to ReactionNotices.notifiedAfter(reactions, landmarks, "p1", notified, told)
    }

    @Test
    fun theAdderOfAPictureIsWhoSentIt() {
        assertEquals(mill to "p1", LandmarkPhotos.added(landmarks, "a1"))
        assertEquals(mill to "p2", LandmarkPhotos.added(landmarks, "b1"))
        // Used again under another change's id, removed, never there
        assertNull(LandmarkPhotos.added(landmarks, "a2"))
        assertNull(LandmarkPhotos.added(landmarks, "gone"))
        assertNull(LandmarkPhotos.added(landmarks, "x"))
    }

    @Test
    fun theFirstLookTellsNothing() {
        val there =
            listOf(of("a1", PhotoReactionDto(1, "p2", "fire"), PhotoReactionDto(2, "p3", null)))
        assertEquals(emptyList<ReactionNotice>() to setOf(1L, 2L), tell(there, null))
        // Taken back before the first look, set again after it: still from before
        val later = listOf(of("a1", PhotoReactionDto(1, "p2", "fire"), PhotoReactionDto(2, "p3", "wow")))
        assertEquals(emptyList(), tell(later, setOf(1, 2)).first)
    }

    @Test
    fun eachPlayerIsToldOncePerPicture() {
        val first = listOf(of("a1", PhotoReactionDto(3, "p2", "heart")), of("b1", PhotoReactionDto(4, "p3", "fire")))
        // Bob's photo is not Ann's news
        val (told, after) = tell(first, emptySet())
        assertEquals(listOf(ReactionNotice(3, "a1", "l1", "Mill", "p2", Reaction.HEART)), told)
        assertEquals(setOf(3L), after)
        // Changed, taken back, set again
        for (emoji in listOf("wow", null, "wow")) {
            assertEquals(
                emptyList<ReactionNotice>() to setOf(3L),
                tell(listOf(of("a1", PhotoReactionDto(3, "p2", emoji))), after),
            )
        }
        // Another player is news; the photo removed is forgotten
        val second = listOf(of("a1", PhotoReactionDto(3, "p2", "wow"), PhotoReactionDto(5, "p3", "clap")))
        assertEquals(listOf(5L), tell(second, after).first.map { it.id })
        assertEquals(emptyList<ReactionNotice>() to emptySet(), tell(emptyList(), setOf(3, 5)))
    }

    @Test
    fun oneTakenBackBeforeItWasToldIsToldOnceSetAgain() {
        val (none, after) = tell(listOf(of("a1", PhotoReactionDto(3, "p2", null))), emptySet())
        assertEquals(emptyList<ReactionNotice>() to emptySet(), none to after)
        // A later one told meanwhile does not hide it
        val both = listOf(of("a1", PhotoReactionDto(3, "p2", "fire"), PhotoReactionDto(4, "p3", "fire")))
        assertEquals(listOf(3L), tell(both, setOf(4)).first.map { it.id })
    }

    @Test
    fun anEmojiThisVersionDoesNotKnowIsNotTold() {
        assertEquals(
            emptyList<ReactionNotice>() to emptySet(),
            tell(listOf(of("a1", PhotoReactionDto(3, "p2", "rocket"))), emptySet()),
        )
    }

    @Test
    fun theKeysStayAsTheyAreStored() {
        assertEquals(
            listOf("heart", "laugh", "fire", "wow", "clap", "muscle"),
            Reaction.entries.map { it.key },
        )
        assertEquals("❤️😂🔥😮👏💪", Reaction.entries.joinToString("") { it.emoji })
        assertNull(Reaction.of("❤️"))
        assertNull(Reaction.of(null))
    }
}
