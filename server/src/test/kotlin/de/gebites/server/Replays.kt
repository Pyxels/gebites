package de.gebites.server

import de.gebites.core.api.ClaimDto
import de.gebites.core.api.LinkEventDto
import de.gebites.core.landmark.LandmarkPoint
import de.gebites.core.territory.ReplayedLog

/** The replay [GameService] uses by default, for tests that put failures before it. */
internal fun replayOf(
    claims: List<ClaimDto>,
    links: List<LinkEventDto>,
    landmarks: List<LandmarkPoint>,
    before: ReplayedLog?,
): ReplayedLog = before?.replayed(claims, links, landmarks) ?: ReplayedLog.of(claims, links, landmarks)
