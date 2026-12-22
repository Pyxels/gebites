package de.gebites.core.territory

import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A snapshot outlives app updates as long as [WorldSnapshot.REPLAY] stays the same, so a change that makes a replay
 * come out differently must raise it, or phones would keep a world the new code would not build. This test replays
 * fixed logs (joint claims, disputes, joins, deleted runs, landmarks, checkpoints thinned and not) and compares what
 * their snapshots hold with what they held when [WorldSnapshot.REPLAY] was last set.
 *
 * When it fails:
 * - the replay changed (core, or a JTS update): raise [WorldSnapshot.REPLAY], then put the new digest here;
 * - only the snapshot's layout changed: [WorldSnapshot.FORMAT] is raised already, put the new digest here;
 * - only the log generator ([RandomLogs]) changed: put the new digest here.
 */
class ReplayVersionTest {
    @Test
    fun theReplayOfFixedLogsIsWhatItWasWhenTheReplayVersionWasSet() {
        val digest = MessageDigest.getInstance("SHA-256")
        for (seed in 1L..3L) {
            val log = RandomLogs.log(seed, count = 30)
            for (policy in listOf(CheckpointPolicy(), CheckpointPolicy(every = 2, maxCount = 7), null)) {
                val inputs = log.inputs(policy)
                digest.update(WorldSnapshot.encode(inputs.replay(), inputs, "replay-version"))
            }
        }
        val hex = digest.digest().joinToString("") { "%02x".format(it) }
        assertEquals(
            DIGEST,
            hex,
            "The replay of the fixed logs changed: raise WorldSnapshot.REPLAY if replaying does (see the KDoc)",
        )
    }

    private companion object {
        /** Of [WorldSnapshot.REPLAY] 6. */
        const val DIGEST = "6880545c20bdc823b5d782d000a49b19ef33f2e24a41d3839de7c3f22f2a8682"
    }
}
