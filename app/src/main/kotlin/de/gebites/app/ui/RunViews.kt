package de.gebites.app.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.IntrinsicMeasurable
import androidx.compose.ui.layout.IntrinsicMeasureScope
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.offset
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import de.gebites.app.R
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardCard
import de.gebites.app.ui.theme.boardText
import de.gebites.app.ui.theme.lightText
import de.gebites.core.api.RunRefusals
import de.gebites.core.landmark.LANDMARK_HA
import de.gebites.core.score.GroupBonus

/** Why the server refused a run, from its refusal [code] (see [RunRefusals]); a general line for an unknown one. */
@StringRes
internal fun rejectedReason(code: String?): Int =
    when (code) {
        RunRefusals.STALE_IMPORT -> R.string.stale_import
        RunRefusals.BAD_RUN -> R.string.rejected_bad_run
        RunRefusals.TOO_LARGE -> R.string.rejected_too_large
        RunRefusals.RUN_CONFLICT -> R.string.rejected_run_conflict
        else -> R.string.summary_rejected
    }

/**
 * A player's round badge in their colour: their initial, or "You" for the own player, as on the map's badges (the one
 * way the app marks me). [size] (30 dp unless the recap wants a larger one), and larger when large fonts need it, so
 * the text is never cut.
 */
@Composable
internal fun OwnerBadge(
    owner: OwnerUi,
    modifier: Modifier = Modifier,
    size: Dp = 30.dp,
    /** Whether my badge says "You"; not where my name stands right by it. */
    label: Boolean = true,
) {
    val colors = LocalGebitesColors.current
    Box(
        modifier
            .circleAround(size)
            .background(colors.surface, CircleShape)
            .padding(2.dp)
            .background(Color(owner.color.base), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (owner.isMe) {
            if (!label) return@Box
            Text(
                stringResource(R.string.you),
                // Clear of the round edge
                Modifier.padding(horizontal = 3.dp),
                // 12 sp at least, larger in a large badge
                style = boardText((9f * size.value / 30f).coerceAtLeast(12f).sp, FontWeight.W900),
                color = Color(owner.color.badgeText),
                maxLines = 1,
                softWrap = false,
            )
        } else {
            Text(
                initialOf(owner.name.orEmpty()),
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.W900),
                color = Color(owner.color.badgeText),
            )
        }
    }
}

/**
 * A circle of at least [min] around its content: as large as the content's wider side when that is more, so text in
 * it grows with the system font size instead of being cut.
 */
internal fun Modifier.circleAround(min: Dp): Modifier = this then CircleAroundElement(min)

private data class CircleAroundElement(
    val min: Dp,
) : ModifierNodeElement<CircleAroundNode>() {
    override fun create() = CircleAroundNode(min)

    override fun update(node: CircleAroundNode) {
        node.min = min
    }
}

/**
 * As wide as high, in layout and in intrinsics alike: the side is [min] or the content's wider side (from its
 * intrinsics, as text measures them), so whatever is drawn under it stays round.
 */
private class CircleAroundNode(
    var min: Dp,
) : Modifier.Node(),
    LayoutModifierNode {
    override fun MeasureScope.measure(
        measurable: Measurable,
        constraints: Constraints,
    ): MeasureResult {
        // The content (background and text) gets a square, the largest the constraints allow on both sides, so its
        // background stays round even when only one side is bounded; centred where a minimum asks for more
        val wanted = side(measurable)
        val side = minOf(constraints.constrainWidth(wanted), constraints.constrainHeight(wanted))
        val placeable = measurable.measure(Constraints.fixed(side, side))
        val width = constraints.constrainWidth(side)
        val height = constraints.constrainHeight(side)
        return layout(width, height) { placeable.place((width - side) / 2, (height - side) / 2) }
    }

    private fun IntrinsicMeasureScope.side(measurable: IntrinsicMeasurable): Int =
        maxOf(
            min.roundToPx(),
            measurable.maxIntrinsicWidth(Constraints.Infinity),
            measurable.maxIntrinsicHeight(Constraints.Infinity),
        )

    override fun IntrinsicMeasureScope.minIntrinsicWidth(
        measurable: IntrinsicMeasurable,
        height: Int,
    ) = side(measurable)

    override fun IntrinsicMeasureScope.maxIntrinsicWidth(
        measurable: IntrinsicMeasurable,
        height: Int,
    ) = side(measurable)

    override fun IntrinsicMeasureScope.minIntrinsicHeight(
        measurable: IntrinsicMeasurable,
        width: Int,
    ) = side(measurable)

    override fun IntrinsicMeasureScope.maxIntrinsicHeight(
        measurable: IntrinsicMeasurable,
        width: Int,
    ) = side(measurable)
}

/** [owners]' badges side by side, overlapping, each over the next, so the first ("You") reads whole. */
@Composable
internal fun OverlappingBadges(
    owners: List<OwnerUi>,
    modifier: Modifier = Modifier,
    size: Dp = 30.dp,
) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy((-8).dp)) {
        owners.forEachIndexed { i, owner -> OwnerBadge(owner, Modifier.zIndex((owners.size - i).toFloat()), size) }
    }
}

/** A small grey pill with [text], such as a run's status. */
@Composable
internal fun RunPill(
    text: String,
    modifier: Modifier = Modifier,
    /** White, on a pale block. */
    onPale: Boolean = false,
) {
    val colors = LocalGebitesColors.current
    Text(
        text,
        modifier
            .background(if (onPale) colors.surface else colors.ground, CircleShape)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        style = boardText(12.sp, FontWeight.W800),
        color = colors.inkSecondary,
    )
}

/** "Waiting for upload": the numbers above are a preview until the server took the run. */
@Composable
internal fun WaitingPill(modifier: Modifier = Modifier) {
    RunPill(stringResource(R.string.waiting_for_upload), modifier)
}

private val SheetShape = RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp)

/**
 * A run over the map (concept, Look > Dock): [tools], round buttons floating at the top, and a white sheet at the
 * bottom that reaches the screen's edges and takes at most [maxShare] of its height; [body] scrolls in it, [footer]
 * stays below it. The message of the moment shows under the tools, but not what the run's facts say already.
 * [onCardSpace] gets the room from the sheet's top to the bottom of the screen, so the map frames the run above it.
 */
@Composable
internal fun RunSheet(
    onCardSpace: (Dp) -> Unit,
    maxShare: Float,
    tools: @Composable RowScope.() -> Unit,
    modifier: Modifier = Modifier,
    footer: (@Composable () -> Unit)? = null,
    body: @Composable ColumnScope.() -> Unit,
) {
    val colors = LocalGebitesColors.current
    val density = LocalDensity.current
    val sides = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)
    BoxWithConstraints(modifier.fillMaxSize()) {
        Column(
            Modifier
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top),
                ).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
                content = tools,
            )
            ScreenMessage(runFacts = true)
        }
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .heightIn(max = maxHeight * maxShare)
                .onGloballyPositioned { sheet ->
                    val below = sheet.findRootCoordinates().size.height - sheet.positionInRoot().y
                    onCardSpace(with(density) { below.toDp() })
                }.boardCard(colors, SheetShape)
                .clip(SheetShape)
                .windowInsetsPadding(sides),
        ) {
            Column(
                Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
                    .then(if (footer == null) Modifier.sheetBottom() else Modifier)
                    .padding(start = 20.dp, end = 20.dp, top = 16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                content = body,
            )
            if (footer != null) {
                Box(Modifier.sheetBottom().padding(start = 20.dp, end = 20.dp, top = 14.dp)) { footer() }
            }
        }
    }
}

/** Room under a sheet's last line, over the navigation bar. */
@Composable
private fun Modifier.sheetBottom(): Modifier =
    windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)).padding(bottom = 18.dp)

/**
 * A run's big line in large light letters, "55.4 ha claimed": the string [text] with [value] as its first value at
 * 60 sp, and the words after it smaller.
 */
@Composable
internal fun RunHeadline(
    @StringRes text: Int,
    value: String,
) {
    // As the resource has it, its "%1$s" in place
    val pattern = LocalResources.current.getString(text)
    val at = pattern.indexOf(FIRST_ARG)
    val ink = LocalGebitesColors.current.ink
    // The words go below the number where the width does not hold both; read as one line all the same
    FlowRow(
        Modifier.semantics(mergeDescendants = true) { heading() },
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        BasicText(
            pattern.substring(0, at) + value,
            Modifier.alignByBaseline(),
            style = lightText(60.sp).copy(color = ink, lineHeight = 1.1.em),
            maxLines = 1,
            autoSize = TextAutoSize.StepBased(minFontSize = 32.sp, maxFontSize = 60.sp, stepSize = 1.sp),
        )
        Text(
            pattern.substring(at + FIRST_ARG.length).trim(),
            Modifier.alignByBaseline(),
            style = boardText(25.sp, FontWeight.W600),
            color = ink,
        )
    }
}

/** Where a string's first value goes. */
private const val FIRST_ARG = "%1\$s"

/** A run's big line without a number: "No loop closed". */
@Composable
internal fun RunHeadline(text: String) {
    Text(
        text,
        Modifier.semantics { heading() },
        style = boardText(25.sp, FontWeight.W600),
        color = LocalGebitesColors.current.ink,
    )
}

/** A grey line of a run's sheet: where it came from, how its loop was closed, what came of a request. */
@Composable
internal fun RunLine(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text,
        modifier,
        style = boardText(14.sp, FontWeight.W600),
        color = LocalGebitesColors.current.inkSecondary,
    )
}

/** A number and what it counts, under it. */
internal data class Figure(
    val value: String,
    val label: String,
)

/** Side by side over the whole width, with room between them; they wrap where the width does not hold them. */
private object Spread : Arrangement.Horizontal {
    override val spacing = 12.dp

    override fun Density.arrange(
        totalSize: Int,
        sizes: IntArray,
        layoutDirection: LayoutDirection,
        outPositions: IntArray,
    ) = with(Arrangement.SpaceBetween) { arrange(totalSize, sizes, layoutDirection, outPositions) }
}

/** [figures] as numbers over their labels ([labelColor]), spread over the width; each reads as one ("2.90 km"). */
@Composable
internal fun Figures(
    figures: List<Figure>,
    modifier: Modifier = Modifier,
    labelColor: Color = LocalGebitesColors.current.inkSecondary,
) {
    FlowRow(
        modifier.fillMaxWidth(),
        horizontalArrangement = Spread,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        for (figure in figures) {
            Column(Modifier.semantics(mergeDescendants = true) {}) {
                Text(
                    figure.value,
                    style = boardText(21.sp, FontWeight.W800),
                    color = LocalGebitesColors.current.ink,
                    maxLines = 1,
                )
                Text(figure.label, style = boardText(14.sp, FontWeight.W600), color = labelColor, maxLines = 1)
            }
        }
    }
}

/**
 * A run's distance, times, pace and loops as [Figures]; what is not known, or a pause there was not, is left out.
 */
@Composable
internal fun RunFigures(
    distanceM: Double,
    movingMs: Long,
    paceMsPerKm: Long?,
    pausedMs: Long,
    loops: Int?,
) {
    Figures(
        listOfNotNull(
            Figure(formatKm(distanceM), stringResource(R.string.figure_km)),
            Figure(formatDuration(movingMs), stringResource(R.string.figure_moving)),
            if (pausedMs > 0) Figure(formatDuration(pausedMs), stringResource(R.string.figure_paused)) else null,
            paceMsPerKm?.let { Figure(formatPace(it).removeSuffix(" /km"), stringResource(R.string.figure_per_km)) },
            loops?.let { Figure("$it", pluralStringResource(R.plurals.figure_loops, it)) },
        ),
    )
}

/** An action of a card or a sheet as text, 48 dp high; [danger] for a final one (Delete), in red. */
@Composable
internal fun TextAction(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    danger: Boolean = false,
) {
    val colors = LocalGebitesColors.current
    Box(
        modifier
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = ActionSides, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = boardText(16.sp, FontWeight.W800), color = if (danger) colors.danger else colors.primary)
    }
}

/** Room at the sides of a [TextAction]'s text. */
private val ActionSides = 8.dp

/** A spinner in the place of an action that runs. */
@Composable
internal fun ActionSpinner(modifier: Modifier = Modifier) {
    CircularProgressIndicator(
        modifier.padding(13.dp).size(22.dp),
        color = LocalGebitesColors.current.ink,
        strokeWidth = 3.dp,
    )
}

/** Where a run came from, in words. */
@Composable
internal fun sourceLabel(source: RunSource): String =
    stringResource(
        when (source) {
            RunSource.Recorded -> R.string.run_source_recorded
            RunSource.Gpx -> R.string.run_source_gpx
            RunSource.HealthConnect -> R.string.run_source_health
            RunSource.Garmin -> R.string.run_source_garmin
            RunSource.Polar -> R.string.run_source_polar
            RunSource.OtherPhone -> R.string.run_source_other_phone
            RunSource.Elsewhere -> R.string.run_source_elsewhere
        },
    )

/**
 * Where a run came from in words for its detail ("Recorded on another phone"), and once the server took it when
 * ([acceptedAtMs]): "Recorded on another phone · uploaded Jan 19, 09:12".
 */
@Composable
internal fun originLine(
    source: RunSource,
    acceptedAtMs: Long?,
): String {
    val origin =
        stringResource(
            when (source) {
                RunSource.Recorded -> R.string.run_origin_recorded
                RunSource.Gpx -> R.string.run_origin_gpx
                RunSource.HealthConnect -> R.string.run_origin_health
                RunSource.Garmin -> R.string.run_origin_garmin
                RunSource.Polar -> R.string.run_origin_polar
                RunSource.OtherPhone -> R.string.run_origin_other_phone
                RunSource.Elsewhere -> R.string.run_origin_elsewhere
            },
        )
    return acceptedAtMs?.let { stringResource(R.string.run_origin_uploaded, origin, formatRunTime(it)) } ?: origin
}

/** Why a run can no longer be deleted ([deletionOf]), in words; null while it can (its Delete says so) or not known. */
@Composable
internal fun deletionLine(
    acceptedAtMs: Long?,
    nowMs: Long = System.currentTimeMillis(),
): String? =
    when (val deletion = deletionOf(acceptedAtMs, nowMs)) {
        null, is DeletionUi.Until, is DeletionUi.UntilFinal -> {
            null
        }

        is DeletionUi.Final -> {
            stringResource(R.string.run_not_deletable_final, formatMonth(deletion.season))
        }

        DeletionUi.TooOld -> {
            stringResource(R.string.run_not_deletable_old)
        }
    }

/** Where a run stands with the server and since when, in grey under its numbers: origin, upload and deletion. */
@Composable
internal fun RunOriginLines(
    source: RunSource,
    status: RunStatus,
    uploadFailedStatus: Int?,
    acceptedAtMs: Long?,
) {
    val uploaded = status == RunStatus.Uploaded
    val lines =
        listOfNotNull(
            originLine(source, acceptedAtMs.takeIf { uploaded }),
            // The usual state goes without saying; waiting, failed, refused and deleted do not
            statusLabel(status, uploadFailedStatus).takeUnless { uploaded },
            deletionLine(acceptedAtMs).takeIf { uploaded },
        )
    lines.forEach { RunLine(it) }
}

/**
 * Where a run stands with the server, in words, when it is not the usual (uploaded; null then); a pending run whose
 * last upload the server answered with an error ([uploadFailedStatus]) says so, with the HTTP status.
 */
@Composable
internal fun statusLabel(
    status: RunStatus,
    uploadFailedStatus: Int?,
): String? =
    when {
        status == RunStatus.Pending && uploadFailedStatus != null -> {
            stringResource(R.string.run_status_upload_failed, uploadFailedStatus)
        }

        status == RunStatus.Pending -> {
            stringResource(R.string.run_status_pending)
        }

        status == RunStatus.Rejected -> {
            stringResource(R.string.run_status_rejected)
        }

        status == RunStatus.Deleted -> {
            stringResource(R.string.run_status_deleted)
        }

        // The usual state goes without saying
        else -> {
            null
        }
    }

/**
 * A row of a run's facts, at least 60 dp high: [badge], what it says with its [bonus] in green under it, and its
 * hectares ([m2]) or what else stands at its [end].
 */
@Composable
private fun FactRow(
    text: String,
    bonus: String?,
    m2: Double? = null,
    end: @Composable () -> Unit = {},
    badge: @Composable () -> Unit = {},
) {
    val colors = LocalGebitesColors.current
    Row(
        Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 14.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        badge()
        Column(Modifier.weight(1f)) {
            Text(text, style = boardText(16.sp, FontWeight.W600), color = colors.ink)
            bonus?.let { Text(it, style = boardText(14.sp, FontWeight.W700), color = colors.bonus) }
        }
        m2?.let {
            Text(
                stringResource(R.string.ha_value, formatHa(it)),
                style = boardText(16.sp, FontWeight.W900),
                color = colors.ink,
                maxLines = 1,
                softWrap = false,
            )
        }
        end()
    }
}

/** The badges of [FactRow]s are a little larger than in lists. */
private val FactBadge = 34.dp

/** A landmark the run's land holds now: its marker, name and bonus, "Add a photo" for its holders, and its photo. */
@Composable
private fun LandmarkFact(landmark: LandmarkUi) {
    Column {
        FactRow(
            landmark.name,
            stringResource(R.string.run_landmark_bonus, LANDMARK_HA.toInt()),
            end = { AddLandmarkPhotoButton(landmark) },
        ) {
            // As large as the badges above: its white edge does not show here
            Box(Modifier.size(FactBadge).wrapContentSize(unbounded = true)) { LandmarkMarkerView(landmark) }
        }
        LandmarkPhoto(landmark, Modifier.padding(start = 14.dp, end = 14.dp, bottom = 12.dp))
    }
}

/**
 * A run's claim facts, the same on its summary and its detail: one pale block with whom it took land from ("+12
 * steal"), whom it is shared with ("+5 % group") and the [landmarks] its land holds; then who keeps the land in common
 * after a dispute, the requests sent, and a row of actions: "We didn't run together" while possible, "Ran with
 * someone?" when offered, then the screen's own [actions]. The actions wrap when they do not fit on one line.
 */
@Composable
internal fun ColumnScope.ClaimFactsBlock(
    facts: RunClaimFacts,
    onDispute: (Long) -> Unit,
    onAskJoin: (Long) -> Unit,
    landmarks: List<LandmarkUi> = emptyList(),
    actions: (@Composable RowScope.() -> Unit)? = null,
) {
    val s = scoreStrings()
    val steal = facts.stealPoints?.let { stealEffect(s, it) }?.label
    val you = stringResource(R.string.you)
    Block(Modifier.padding(top = 6.dp)) {
        facts.takenFrom.forEach { (owner, m2) ->
            item {
                // The steal bonus (rule 32) is for all land taken: beside it when that was one player's
                FactRow(
                    stringResource(R.string.run_taken_from, owner.name ?: you),
                    steal.takeIf { facts.takenFrom.size == 1 },
                    m2,
                ) { OwnerBadge(owner, size = FactBadge) }
            }
        }
        if (steal != null && facts.takenFrom.size != 1) {
            item { FactRow(stringResource(R.string.run_steal), steal) }
        }
        if (facts.sharedWith.isNotEmpty()) {
            item {
                val runners = facts.sharedWith.size + 1
                FactRow(
                    stringResource(R.string.shared_with, ownerNames(facts.sharedWith)),
                    groupEffect(s, GroupBonus.percent(runners), runners)?.label,
                    facts.sharedM2,
                ) { OverlappingBadges(facts.sharedWith, size = FactBadge) }
            }
        }
        for (landmark in landmarks) item { LandmarkFact(landmark) }
    }
    facts.disputedKeeper?.let { keeper ->
        RunLine(
            if (keeper.isMe) {
                stringResource(R.string.summary_disputed_you)
            } else {
                stringResource(R.string.summary_disputed_other, keeper.name.orEmpty())
            },
        )
    }
    facts.outgoingJoins.forEach { OutgoingJoinRow(it) }
    val disputes = if (facts.sharedWith.isNotEmpty()) facts.disputes.filter { it.disputable } else emptyList()
    val askSeq = facts.askJoinSeq
    if (disputes.isNotEmpty() || askSeq != null || actions != null) {
        FlowRow(
            // Their texts begin and end where the lines above do
            Modifier.outset(ActionSides).fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            disputes.forEach { dispute ->
                val label =
                    if (facts.disputes.size == 1) {
                        stringResource(R.string.dispute_action)
                    } else {
                        stringResource(R.string.dispute_action_with, ownerNames(dispute.partners))
                    }
                TextAction(label, onClick = { onDispute(dispute.seq) })
            }
            if (askSeq != null) TextAction(stringResource(R.string.join_ask), onClick = { onAskJoin(askSeq) })
            actions?.invoke(this)
        }
    }
}

/** Reaches [by] past the width given on both sides. */
private fun Modifier.outset(by: Dp): Modifier =
    layout { measurable, constraints ->
        val extra = by.roundToPx()
        val placeable = measurable.measure(constraints.offset(horizontal = 2 * extra))
        layout(placeable.width - 2 * extra, placeable.height) { placeable.place(-extra, 0) }
    }

/** "Bob", "Bob and Cleo", "Bob, Cleo and Dan"; "You" for the own player. */
@Composable
internal fun ownerNames(owners: List<OwnerUi>): String {
    val you = stringResource(R.string.you)
    val pairFormat = stringResource(R.string.names_pair)
    return joinNames(owners.map { it.name ?: you }) { a, b -> String.format(java.util.Locale.ROOT, pairFormat, a, b) }
}

/** "Loop closed by hand · 91 m back · +0.62 ha" under a closed run's numbers (rule 21). */
@Composable
internal fun ClosedByHandLine(closed: ClosedByHandUi) {
    val added = formatHa(closed.addedM2)
    RunLine(
        closed.lineM?.let { stringResource(R.string.closed_by_hand_line, formatDistance(it), added) }
            ?: stringResource(R.string.closed_by_hand_line_plain, added),
    )
}

/** "Close the loop" while [offer]ed, a spinner while [closing]; nothing else. */
@Composable
internal fun CloseLoopAction(
    offer: RunCloseUi?,
    closing: Boolean,
    onClose: (RunCloseUi) -> Unit,
) {
    if (closing) {
        ActionSpinner()
    } else if (offer != null) {
        TextAction(stringResource(R.string.close_loop), onClick = { onClose(offer) })
    }
}
