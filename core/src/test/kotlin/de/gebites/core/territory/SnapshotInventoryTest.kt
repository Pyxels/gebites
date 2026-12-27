package de.gebites.core.territory

import de.gebites.core.api.ClaimDto
import de.gebites.core.api.LinkEventDto
import de.gebites.core.landmark.LandmarkPoint
import java.lang.reflect.Modifier
import kotlin.test.Test
import kotlin.test.assertEquals

/** What becomes of a field in a [WorldSnapshot]. */
private enum class How {
    /** Written to the snapshot and read back. */
    WRITTEN,

    /** Not written: given again by the inputs (the claims, the link events, the landmarks, the policy). */
    FROM_INPUTS,

    /** Not written: worked out from what is written, or a cache filled when asked. */
    WORKED_OUT,

    /** Part of the inputs: in a digest of the snapshot, so another value is another snapshot. */
    DIGESTED,

    /** Part of the inputs that replay never reads, so it changes no world. */
    NOT_READ,
}

/**
 * Every field of every class a [WorldSnapshot] holds or is bound to, and what becomes of it. A field added to one of
 * these classes fails here until it is decided: a world restored without it would differ from the replayed one and
 * nothing else would say so.
 *
 * For a new field of a class that is written: write and read it ([World.writeState] and [World.readState],
 * [Territory.write], [CheckpointKeeper.write]), or build it again in the reading, raise [WorldSnapshot.FORMAT] when
 * the bytes changed, and list it here. For a new field of an input: put it in its digest in [WorldSnapshot].
 */
class SnapshotInventoryTest {
    private val inventory: Map<Class<*>, Map<String, How>> =
        mapOf(
            World::class.java to
                mapOf(
                    // The link events as settled, the constructor's arguments
                    "overrides" to How.FROM_INPUTS,
                    "joinedAtMs" to How.FROM_INPUTS,
                    "retracted" to How.FROM_INPUTS,
                    "territory" to How.WRITTEN,
                    "mutableTimeline" to How.WRITTEN,
                    "mutableEffects" to How.WRITTEN,
                    "lastSeq" to How.WRITTEN,
                    // The claims applied, by seq
                    "refs" to How.FROM_INPUTS,
                    "rootOfMember" to How.WRITTEN,
                    "members" to How.WRITTEN,
                    "unions" to How.WRITTEN,
                    "linkTimes" to How.WRITTEN,
                    "stealRecords" to How.WRITTEN,
                    "landRecords" to How.WRITTEN,
                    // The last entry's land
                    "currentLand" to How.WORKED_OUT,
                    // The claims that say so themselves
                    "markedRetracted" to How.FROM_INPUTS,
                    "policy" to How.FROM_INPUTS,
                    "keeper" to How.WRITTEN,
                    // The landmarks in their order, and their points and boxes
                    "approvals" to How.FROM_INPUTS,
                    "landmarkPoints" to How.FROM_INPUTS,
                    "takePoints" to How.FROM_INPUTS,
                    "landmarkBoxes" to How.FROM_INPUTS,
                    "holders" to How.WRITTEN,
                    "heldFrom" to How.WRITTEN,
                    "tied" to How.WRITTEN,
                    "passed" to How.WRITTEN,
                    "holdingLog" to How.WRITTEN,
                    "approvalsIn" to How.WRITTEN,
                    // The timeline with the approvals after the last claim, made when asked for
                    "withTrailing" to How.WORKED_OUT,
                ),
            Territory::class.java to
                mapOf(
                    "owners" to How.WRITTEN,
                    "setAreas" to How.WRITTEN,
                    "areas" to How.WRITTEN,
                    "gainedAt" to How.WRITTEN,
                    "pieceMap" to How.WRITTEN,
                    // Summed from the pieces in the reading
                    "earningMap" to How.WORKED_OUT,
                    "playerPieces" to How.WORKED_OUT,
                    // Only what the claim being applied did
                    "earningsChanged" to How.WORKED_OUT,
                    "lastMoved" to How.WORKED_OUT,
                ),
            StealRecord::class.java to mapOf("entry" to How.WRITTEN, "paid" to How.WRITTEN),
            LandBefore::class.java to mapOf("free" to How.WRITTEN, "held" to How.WRITTEN),
            LandPiece::class.java to
                mapOf(
                    "seq" to How.WRITTEN,
                    "owners" to How.WRITTEN,
                    "fromMs" to How.WRITTEN,
                    "land" to How.WRITTEN,
                    "areaM2" to How.WRITTEN,
                ),
            LandEarning::class.java to
                mapOf("fromMinutes" to How.WRITTEN, "coOwners" to How.WRITTEN, "areasM2" to How.WRITTEN),
            CheckpointKeeper::class.java to
                mapOf(
                    "policy" to How.FROM_INPUTS,
                    // The claims applied, in order
                    "applied" to How.FROM_INPUTS,
                    "envelopes" to How.WRITTEN,
                    "jointTargets" to How.WRITTEN,
                    "moved" to How.WRITTEN,
                    "checkpoints" to How.WRITTEN,
                    // How often each geometry of the checkpoints is held and their coordinates: counted in the reading
                    "refs" to How.WORKED_OUT,
                    "coords" to How.WORKED_OUT,
                ),
            Checkpoint::class.java to mapOf("index" to How.WRITTEN, "territory" to How.WRITTEN),
            JointTarget::class.java to mapOf("owners" to How.WRITTEN, "union" to How.WRITTEN),
            // The key is the ids joined
            OwnerSet::class.java to mapOf("ids" to How.WRITTEN, "key" to How.WORKED_OUT),
            TimelineEntry::class.java to
                mapOf(
                    "tMs" to How.WRITTEN,
                    "areas" to How.WRITTEN,
                    "bonusM2" to How.WRITTEN,
                    "land" to How.WRITTEN,
                    "stealM2" to How.WRITTEN,
                ),
            ClaimEffect::class.java to
                mapOf(
                    "seq" to How.WRITTEN,
                    "playerId" to How.WRITTEN,
                    "claimM2" to How.WRITTEN,
                    "gainedM2" to How.WRITTEN,
                    "takenFrom" to How.WRITTEN,
                    "owners" to How.WRITTEN,
                    "sharedM2" to How.WRITTEN,
                    "jointWith" to How.WRITTEN,
                    "stolenM2" to How.WRITTEN,
                    "stolenFrom" to How.WRITTEN,
                    "newM2" to How.WRITTEN,
                    "ownM2" to How.WRITTEN,
                ),
            Holding::class.java to
                mapOf(
                    "owners" to How.WRITTEN,
                    "fromSeq" to How.WRITTEN,
                    "fromMs" to How.WRITTEN,
                    "lastSeq" to How.WRITTEN,
                    "untilSeq" to How.WRITTEN,
                    "untilMs" to How.WRITTEN,
                ),
            ClaimDto::class.java to
                mapOf(
                    "seq" to How.DIGESTED,
                    "playerId" to How.DIGESTED,
                    "runId" to How.DIGESTED,
                    "acceptedAtMs" to How.DIGESTED,
                    "coordinates" to How.DIGESTED,
                    "jointWith" to How.DIGESTED,
                    "jointKind" to How.DIGESTED,
                    "retracted" to How.DIGESTED,
                    "closing" to How.DIGESTED,
                    // Only for telling followers (rule 45)
                    "runEndedAtMs" to How.NOT_READ,
                ),
            // Digested as replay settles them (LinkEvents): the seq orders them, the rest says what a claim becomes
            LinkEventDto::class.java to
                mapOf(
                    "seq" to How.DIGESTED,
                    "kind" to How.DIGESTED,
                    "claimSeq" to How.DIGESTED,
                    "withSeq" to How.DIGESTED,
                    "atMs" to How.DIGESTED,
                    // Who disputed, joined or deleted
                    "playerId" to How.NOT_READ,
                ),
            LandmarkPoint::class.java to
                mapOf(
                    "id" to How.DIGESTED,
                    "lon" to How.DIGESTED,
                    "lat" to How.DIGESTED,
                    "approvedAtMs" to How.DIGESTED,
                ),
            CheckpointPolicy::class.java to
                mapOf("every" to How.DIGESTED, "maxCount" to How.DIGESTED, "maxCoords" to How.DIGESTED),
            ReplayInputs::class.java to
                mapOf(
                    "claims" to How.DIGESTED,
                    "links" to How.DIGESTED,
                    "checkpoints" to How.DIGESTED,
                    "landmarks" to How.DIGESTED,
                ),
        )

    /** The fields an object of [type] holds: not those of its companion, nor what the compiler adds. */
    private fun fieldsOf(type: Class<*>): Set<String> =
        type.declaredFields
            .filter { !Modifier.isStatic(it.modifiers) && !it.isSynthetic }
            .mapTo(sortedSetOf()) { it.name }

    @Test
    fun everyFieldOfASnapshottedClassIsAccountedFor() {
        for ((type, fields) in inventory) {
            assertEquals(
                fields.keys.toSortedSet(),
                fieldsOf(type),
                "${type.simpleName} has other fields than the snapshot knows of: decide whether each new one is " +
                    "written, built again or digested (see SnapshotInventoryTest), then list it here",
            )
        }
    }

    @Test
    fun theClassesHoldNothingOfAParent() {
        // A field moved to a superclass would no longer be seen above
        for (type in inventory.keys) assertEquals(Any::class.java, type.superclass, type.simpleName)
    }
}
