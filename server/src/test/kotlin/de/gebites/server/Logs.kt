package de.gebites.server

import de.gebites.core.api.ClaimDto
import de.gebites.core.api.LinkEventDto
import de.gebites.core.api.SyncRequest
import de.gebites.core.sync.SyncParts
import de.gebites.core.sync.SyncedWorld

/** The claims of the log with a seq above [after]. */
internal fun GameService.claimsAfter(after: Long): List<ClaimDto> = claimState().claims.filter { it.seq > after }

/** The link events with a seq above [after]. */
internal fun GameService.linksAfter(after: Long): List<LinkEventDto> = claimState().links.filter { it.seq > after }

/** What a phone of [player] that held nothing has after a sync. */
internal fun GameService.synced(player: PlayerRow): SyncedWorld =
    checkNotNull(SyncParts.world(sync(player, SyncRequest(lost = true)).parts))

/** The tag of part [name] for [player]. */
internal fun GameService.tagOf(
    player: PlayerRow,
    name: String,
): String = sync(player, SyncRequest(lost = true)).parts.getValue(name).tag
