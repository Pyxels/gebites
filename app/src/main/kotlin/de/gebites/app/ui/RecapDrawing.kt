package de.gebites.app.ui

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.gebites.app.ui.theme.boardText
import de.gebites.core.story.AwardKind
import de.gebites.core.story.Sketch
import de.gebites.core.story.SketchCircle
import de.gebites.core.story.SketchShape
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/*
 * What the recap's story draws: the month's land, a picture per award and the confetti, each as of a time t (ms after
 * its page opened), so a page that is told, or removed animations, just draws its last picture. The web app draws the
 * same (web/src/storyDraw.ts).
 */

private const val TURN = 2 * PI.toFloat()

/** What the winner's colours are before the reveal. */
internal val HIDDEN = Color(0xFFCBD5E1)
internal val HIDDEN_DARK = Color(0xFF7B8499)
private val INK = Color(0xFF1B2440)
private val STEM = Color(0xFF166534)
private val LEAF = Color(0xFF4ADE80)
private val SOIL = Color(0xFFD6B08C)

private val OwnerUi.base get() = Color(color.base)
private val OwnerUi.pastel get() = Color(color.pastel)

/**
 * What a picture is drawn with: [winners] (all of a tie, both of a team), whom a thief took [from] and the land of the
 * biggest bite or of a round run.
 */
class AwardScene(
    val kind: AwardKind,
    val winners: List<OwnerUi>,
    val from: OwnerUi?,
    sketch: Sketch?,
    /** My badge's word. */
    val you: String,
    val text: TextMeasurer,
) {
    internal val sketch = sketch?.takeIf { it.shapes.isNotEmpty() } ?: ROUND
    internal val land by lazy { ringsPath(this.sketch.shapes.first()) }
    internal val all by lazy { this.sketch.shapes.map(::ringsPath) }

    /** Whose land the sketch is: of a tie it draws one winner's. */
    internal val runner =
        winners.firstOrNull {
            it.id ==
                this.sketch.shapes
                    .first()
                    .playerId
        } ?: winners.first()
}

/** The month's land ready to draw: each claim's path and its middle. */
class OpeningScene(
    val sketch: Sketch,
    ownerOf: (String) -> OwnerUi?,
) {
    internal class Claim(
        val path: Path,
        val middle: Offset,
        val pastel: Color,
        val base: Color,
    )

    internal val claims =
        sketch.shapes.map { s ->
            val path = ringsPath(s)
            val owner = ownerOf(s.playerId)
            Claim(path, path.getBounds().center, owner?.pastel ?: HIDDEN, owner?.base ?: HIDDEN_DARK)
        }
}

/** A steady made-up number (0 to 1) for piece [i]: the same in every frame. */
private fun scatter(
    i: Int,
    salt: Int,
): Float {
    val x = sin(i * 127.1 + salt * 311.7) * 43_758.5453
    return (x - floor(x)).toFloat()
}

private fun ringsPath(shape: SketchShape): Path =
    Path().apply {
        fillType = PathFillType.EvenOdd
        shape.rings.forEach { ring ->
            for (i in 0 until ring.size - 1 step 2) {
                if (i ==
                    0
                ) {
                    moveTo(ring[0].toFloat(), ring[1].toFloat())
                } else {
                    lineTo(ring[i].toFloat(), ring[i + 1].toFloat())
                }
            }
            close()
        }
    }

private fun DrawScope.disc(
    color: Color,
    radius: Float,
    at: Offset,
    alpha: Float = 1f,
) = drawCircle(color, max(0f, radius), at, alpha = alpha.coerceIn(0f, 1f))

/** A ring growing out of [at] and fading, [f] of the way. */
private fun DrawScope.pulse(
    at: Offset,
    reach: Float,
    f: Float,
    color: Color,
) {
    if (f <= 0f || f >= 1f) return
    drawCircle(color, reach * easeOut(f), at, alpha = 1 - f, style = Stroke((5 * (1 - f) + 1).dp.toPx()))
}

/** The scale of [sketch] in this picture with [room] around it, and where it starts. */
private fun DrawScope.fit(
    sketch: Sketch,
    room: Float,
): Pair<Float, Offset> {
    val scale =
        min(
            (size.width - 2 * room) / sketch.width,
            (size.height - 2 * room) / sketch.height,
        ).coerceAtLeast(0.001f)
    return scale to Offset((size.width - sketch.width * scale) / 2, (size.height - sketch.height * scale) / 2)
}

private const val OPENING_START_MS = 300f
private const val OPENING_SPREAD_MS = 1_900f
private const val STAMP_MS = 300f

/** The month's claims stamp in one after the other, whatever their number. */
internal fun DrawScope.drawOpening(
    t: Float,
    scene: OpeningScene,
) {
    val (scale, start) = fit(scene.sketch, 0f)
    val step = OPENING_SPREAD_MS / max(1, scene.claims.size)
    scene.claims.forEachIndexed { i, claim ->
        val f = progress(t, OPENING_START_MS + i * step, STAMP_MS)
        if (f <= 0f) return@forEachIndexed
        withTransform({
            translate(start.x, start.y)
            scale(scale, scale, Offset.Zero)
            val stamp = 1 + 0.35f * (1 - easeOut(f))
            scale(stamp, stamp, claim.middle)
        }) {
            drawPath(claim.path, claim.pastel, alpha = f)
            // A white rim, then the edge land has on the map
            for ((color, width) in listOf(Color.White to 5.dp, claim.base to 1.75f.dp)) {
                drawPath(claim.path, color, alpha = f, style = Stroke(width.toPx() / scale, join = StrokeJoin.Round))
            }
        }
    }
}

/** The picture of an award, as of [t]. */
internal fun DrawScope.drawAward(
    t: Float,
    scene: AwardScene,
) = clipRect {
    when (scene.kind) {
        AwardKind.BITE -> drawBite(t, scene)
        AwardKind.THIEF -> drawThief(t, scene)
        AwardKind.EXPLORER -> drawExplorer(t, scene)
        AwardKind.GARDENER -> drawGardener(t, scene)
        AwardKind.LANDMARKS -> drawLandmarks(t, scene)
        AwardKind.CIRCLE -> drawCircle(t, scene)
        AwardKind.TEAM -> drawTeam(t, scene)
    }
}

/** A round loop for a bite whose land is too small to draw. */
private val ROUND =
    Sketch(
        1_000,
        1_000,
        listOf(
            SketchShape(
                "",
                listOf(
                    (0 until 48).flatMap { i ->
                        val a = i * PI / 24
                        val r = 400 + 50 * sin(3 * a)
                        listOf((500 + r * cos(a)).toInt(), (500 + r * sin(a)).toInt())
                    },
                ),
            ),
        ),
    )

/** Biggest bite: the loop is run once around, then its land falls in. */
private fun DrawScope.drawBite(
    t: Float,
    scene: AwardScene,
) {
    val winner = scene.runner
    val (scale, start) = fit(scene.sketch, 6.dp.toPx())
    val landed = progress(t, STORY_REVEAL_MS, 450f)
    if (landed > 0f) {
        val stamp = 1 + 0.18f * (1 - overshoot(landed))
        withTransform({
            scale(stamp, stamp, center)
            translate(start.x, start.y)
            scale(scale, scale, Offset.Zero)
        }) {
            val alpha = min(1f, landed * 2)
            drawPath(scene.land, winner.base, alpha = alpha)
            drawPath(
                scene.land,
                Color.White,
                alpha = alpha,
                style = Stroke(4.dp.toPx() / scale, join = StrokeJoin.Round),
            )
        }
        pulse(center, max(size.width, size.height) * 0.6f, progress(t, STORY_REVEAL_MS, 700f), winner.base)
        return
    }
    // The longest ring, as far as it has been run
    val ring =
        scene.sketch.shapes
            .first()
            .rings
            .maxBy { it.size }
    val points = ring.chunked(2).map { (x, y) -> Offset(x * scale + start.x, y * scale + start.y) }
    val run = along(points + points.first(), easeOut(progress(t, 250f, STORY_REVEAL_MS - 350)))
    drawRunner(run)
}

/** The way [run] so far, its runner at the end. */
private fun DrawScope.drawRunner(run: List<Offset>) {
    val line = Path().apply { run.forEachIndexed { i, p -> if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y) } }
    drawPath(line, HIDDEN_DARK, style = Stroke(5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    disc(Color.White, 9.dp.toPx(), run.last())
    disc(INK, 6.dp.toPx(), run.last())
}

/** The circle around [ROUND], for a run whose land is too small to draw. */
private val ROUND_CIRCLE = SketchCircle(500, 500, 480)

private const val CIRCLE_STEPS = 72

/** Full circle: the circle of the run's distance is run once around, then the land the run got comes down inside it. */
private fun DrawScope.drawCircle(
    t: Float,
    scene: AwardScene,
) {
    val winner = scene.runner
    val circle = scene.sketch.circle ?: ROUND_CIRCLE
    val (scale, start) = fit(scene.sketch, 6.dp.toPx())
    val middle = Offset(circle.x.toFloat(), circle.y.toFloat())
    val at = start + middle * scale
    val r = circle.r * scale
    val landed = progress(t, STORY_REVEAL_MS, 450f)
    if (landed <= 0f) {
        val f = easeOut(progress(t, 250f, STORY_REVEAL_MS - 350))
        val steps = max(1, (f * CIRCLE_STEPS).toInt())
        drawRunner(
            (0..steps).map { i ->
                val a = f * TURN * i / steps - TURN / 4
                at + Offset(cos(a), sin(a)) * r
            },
        )
        return
    }
    disc(Color.White, r, at, alpha = 0.6f * landed)
    val dashes = PathEffect.dashPathEffect(floatArrayOf(9.dp.toPx(), 7.dp.toPx()))
    drawCircle(HIDDEN_DARK, r, at, style = Stroke(3.5f.dp.toPx(), pathEffect = dashes))
    val stamp = 1 + 0.18f * (1 - overshoot(landed))
    withTransform({
        translate(start.x, start.y)
        scale(scale, scale, Offset.Zero)
        scale(stamp, stamp, middle)
    }) {
        val alpha = min(1f, landed * 2)
        val edge = Stroke(3.dp.toPx() / scale, join = StrokeJoin.Round)
        for (land in scene.all) {
            drawPath(land, winner.base, alpha = alpha)
            drawPath(land, Color.White, alpha = alpha, style = edge)
        }
    }
    pulse(at, max(size.width, size.height) * 0.6f, progress(t, STORY_REVEAL_MS, 700f), winner.base)
}

/** The start of the line through [points], [f] of its length. */
internal fun along(
    points: List<Offset>,
    f: Float,
): List<Offset> {
    val lengths = points.zipWithNext { a, b -> (b - a).getDistance() }
    var left = lengths.sum() * f
    val out = arrayListOf(points.first())
    for (i in lengths.indices) {
        if (left <= 0f) break
        val k = if (lengths[i] > 0f) min(1f, left / lengths[i]) else 1f
        out += points[i] + (points[i + 1] - points[i]) * k
        left -= lengths[i]
    }
    return out
}

private const val TILE_COLUMNS = 8
private const val TILE_ROWS = 4

/** Land thief: tiles of others' land tremble, then flip to the thief's colour in a wave. */
private fun DrawScope.drawThief(
    t: Float,
    scene: AwardScene,
) {
    val tile = min(size.width / TILE_COLUMNS, size.height / TILE_ROWS)
    val left = (size.width - tile * TILE_COLUMNS) / 2
    val top = (size.height - tile * TILE_ROWS) / 2
    val shake = if (t < STORY_REVEAL_MS) progress(t, 700f, STORY_REVEAL_MS - 700) * 2.5f.dp.toPx() else 0f
    for (i in 0 until TILE_COLUMNS * TILE_ROWS) {
        val winner = scene.winners[i % scene.winners.size]
        val (row, column) = i / TILE_COLUMNS to i % TILE_COLUMNS
        val side = tile * 0.88f * max(0f, overshoot(progress(t, 100 + scatter(i, 1) * 400, 300f)))
        val flip = progress(t, STORY_REVEAL_MS + (column + row) * 55, 320f)
        val turn = abs(cos(flip * PI.toFloat()))
        val at =
            Offset(
                left + (column + 0.5f) * tile + sin(t / 22 + i * 2) * shake,
                top + (row + 0.5f) * tile + cos(t / 19 + i * 3) * shake,
            )
        val taken = flip >= 0.5f
        drawRoundRect(
            if (taken) winner.base else scene.from?.pastel ?: HIDDEN,
            Offset(at.x - side * turn / 2, at.y - side / 2),
            Size(side * turn, side),
            CornerRadius(min(side * 0.22f, side * turn / 2)),
        )
        if (taken && scatter(i, 2) > 0.55f) disc(winner.pastel, tile * 0.12f * turn, at)
    }
}

/** Explorer: a compass looks for its way through the fog, then the fog lifts from new land. */
private fun DrawScope.drawExplorer(
    t: Float,
    scene: AwardScene,
) {
    val winner = scene.winners.first()
    val lift = progress(t, STORY_REVEAL_MS, 900f)
    val reach = hypot(size.width, size.height) / 2
    if (lift > 0f) {
        val card = Path().apply { addRoundRect(RoundRect(Rect(Offset.Zero, size), CornerRadius(20.dp.toPx()))) }
        withTransform({ clipPath(card) }) { disc(Color.White, reach * easeOut(lift), center, 0.55f) }
        repeat(3) { pulse(center, reach, progress(t, STORY_REVEAL_MS + it * 180, 900f), winner.base) }
    }
    val gap = 26.dp.toPx()
    for (row in 0..(size.height / gap).toInt()) {
        for (column in 0..(size.width / gap).toInt()) {
            val at = Offset((column + 0.5f) * gap, (row + 0.5f) * gap)
            val away = (at - center).getDistance() / reach
            val alpha = 0.75f * progress(t, 100 + away * 400, 300f) * (1 - progress(lift, away * 0.7f, 0.3f))
            if (alpha > 0f) disc(HIDDEN, gap * 0.62f * (1 + 0.12f * sin(t / 260 + row + column * 1.7f)), at, alpha)
        }
    }
    // The compass: spins slower and slower until it points the way
    val dial = min(size.width, size.height) * 0.3f * overshoot(progress(t, 150f, 400f)).coerceAtLeast(0f)
    disc(Color.White, dial, center)
    drawCircle(if (lift > 0f) winner.base else HIDDEN_DARK, dial, center, style = Stroke(6.dp.toPx()))
    val turn = (1 - easeOut(progress(t, 200f, STORY_REVEAL_MS - 200))) * 14 + PI.toFloat() / 5
    rotate(Math.toDegrees(turn.toDouble()).toFloat(), center) {
        fun needle(
            tip: Float,
            color: Color,
        ) = drawPath(
            Path().apply {
                moveTo(center.x, center.y + tip)
                lineTo(center.x + dial * 0.2f, center.y)
                lineTo(center.x - dial * 0.2f, center.y)
                close()
            },
            color,
        )
        needle(dial * 0.9f, HIDDEN)
        needle(-dial * 0.9f, INK)
    }
}

private const val SEEDLINGS = 7
private const val PETALS = 6

/** Gardener: a row of seedlings comes up, then flowers around the winner's colour. */
private fun DrawScope.drawGardener(
    t: Float,
    scene: AwardScene,
) {
    val ground = size.height * 0.88f
    val full = easeOut(progress(t, STORY_REVEAL_MS, 400f))
    val stem = Stroke(5.dp.toPx(), cap = StrokeCap.Round)
    for (i in 0 until SEEDLINGS) {
        val x = size.width * (i + 0.5f) / SEEDLINGS
        val up = easeOut(progress(t, 200f + i * 130, 700f)) * (0.6f + 0.4f * full)
        val tall = size.height * (0.42f + 0.26f * scatter(i, 3)) * up
        val sway = sin(t / 420 + i) * 5.dp.toPx() * up * (1 - progress(t, STORY_STILL_MS - 900, 900f))
        val head = Offset(x + sway, ground - tall)
        if (up <= 0f) continue
        val path =
            Path().apply {
                moveTo(x, ground)
                quadraticTo(x, (ground + head.y) / 2, head.x, head.y)
            }
        drawPath(path, STEM, style = stem)
        val leaf = 15.dp.toPx() * up
        for (side in listOf(-1, 1)) {
            val at = Offset(x + side * leaf * 0.8f, ground - tall * 0.45f)
            rotate(side * -34f, at) {
                drawOval(LEAF, Offset(at.x - leaf, at.y - leaf * 0.45f), Size(leaf * 2, leaf * 0.9f))
            }
        }
        if (t <= STORY_REVEAL_MS) {
            disc(HIDDEN_DARK, 6.dp.toPx() * up, head)
            continue
        }
        val bloom = overshoot(progress(t, STORY_REVEAL_MS + abs(i - SEEDLINGS / 2) * 90, 450f))
        val r = min(size.width / SEEDLINGS, size.height * 0.3f) * 0.24f * bloom
        for (k in 0 until PETALS) {
            val a = k * TURN / PETALS + (1 - bloom) * 2
            disc(Color.White, r * 0.72f, head + Offset(cos(a) * r, sin(a) * r))
        }
        // A tie flowers in all its winners' colours
        disc(scene.winners[i % scene.winners.size].base, r * 0.62f, head)
    }
    drawLine(SOIL, Offset(size.width * 0.03f, ground), Offset(size.width * 0.97f, ground), 7.dp.toPx(), StrokeCap.Round)
}

/** Where the pins stand, as shares of the picture; the last, in the middle, is the tallest. */
private val PINS = listOf(0.12f to 0.72f, 0.88f to 0.7f, 0.31f to 0.88f, 0.7f to 0.9f, 0.5f to 0.78f)

/** Landmark keeper: pins drop onto the map one after the other, then light up. */
private fun DrawScope.drawLandmarks(
    t: Float,
    scene: AwardScene,
) {
    PINS.forEachIndexed { i, (px, py) ->
        val winner = scene.winners[i % scene.winners.size]
        val start = 150f + i * 260
        val f = progress(t, start, 420f)
        if (f <= 0f) return@forEachIndexed
        val foot = Offset(size.width * px, size.height * py)
        val litMs = STORY_REVEAL_MS + i * 70
        val lit = t >= litMs
        pulse(foot, size.width * 0.12f, progress(t, start + 170, 450f), HIDDEN_DARK)
        pulse(foot, size.width * 0.2f, progress(t, litMs, 900f), winner.base)
        val hop = sin(progress(t, litMs, 380f) * PI.toFloat()) * size.height * 0.1f
        val y = foot.y - (1 - bounce(f)) * size.height - hop
        val tall = size.height * (if (i == PINS.lastIndex) 0.62f else 0.4f)
        val r = tall * 0.32f
        val head = Offset(foot.x, y - tall + r)
        val pin =
            Path().apply {
                arcTo(Rect(head, r), 153f, 234f, true)
                quadraticTo(foot.x + r * 0.55f, head.y + r * 1.1f, foot.x, y)
                quadraticTo(
                    foot.x - r * 0.55f,
                    head.y + r * 1.1f,
                    head.x + r * cos(PI.toFloat() * 0.85f),
                    head.y + r * sin(PI.toFloat() * 0.85f),
                )
                close()
            }
        drawPath(pin, if (lit) winner.base else HIDDEN_DARK)
        disc(Color.White, r * 0.45f, head)
    }
}

private const val TRAIL = 22

/** Dream team: two runners come from either side, meet in the middle, and are one team. */
private fun DrawScope.drawTeam(
    t: Float,
    scene: AwardScene,
) {
    val two = listOf(scene.winners.first(), scene.winners.getOrElse(1) { scene.winners.first() })
    val run = progress(t, 200f, STORY_REVEAL_MS - 200)
    val met = t >= STORY_REVEAL_MS
    val badge = min(size.width * 0.16f, size.height * 0.3f)

    fun path(
        side: Int,
        f: Float,
    ) = center + Offset(side * (size.width * 0.46f * (1 - f) + badge * 0.9f), side * sin(f * TURN) * size.height * 0.3f)
    repeat(3) { pulse(center, size.width * 0.5f, progress(t, STORY_REVEAL_MS + it * 160, 850f), two[it % 2].base) }
    val trail = 1 - progress(t, STORY_REVEAL_MS, 400f)
    two.forEachIndexed { i, owner ->
        val side = if (i == 0) -1 else 1
        for (k in 1 until TRAIL) {
            val f = k / TRAIL.toFloat()
            if (f >= run || trail <= 0f) break
            disc(HIDDEN_DARK, 3.5f.dp.toPx(), path(side, f), trail)
        }
        val bump = sin(progress(t, STORY_REVEAL_MS, 350f) * PI.toFloat()) * badge * 0.35f
        val at = if (met) center + Offset(side * (badge * 0.9f - bump), 0f) else path(side, run)
        val r = badge * if (met) 0.55f + 0.45f * overshoot(progress(t, STORY_REVEAL_MS, 450f)) else 0.55f
        disc(Color.White, r + 4.dp.toPx(), at)
        disc(if (met) owner.base else HIDDEN_DARK, r, at)
        val word =
            when {
                !met -> "?"
                owner.isMe -> scene.you
                else -> initialOf(owner.name.orEmpty())
            }
        val textSize = (r * if (met && owner.isMe) 0.62f else 0.95f).toSp()
        val color = if (met) Color(owner.color.badgeText) else Color.White
        val layout =
            scene.text.measure(
                word,
                boardText(textSize, FontWeight.W900).copy(color = color),
                softWrap = false,
            )
        drawText(layout, topLeft = at - Offset(layout.size.width / 2f, layout.size.height / 2f))
    }
}

/** Confetti in [colors] from the reveal on: thrown up from both lower corners, falling over the page. */
internal fun DrawScope.drawConfetti(
    t: Float,
    colors: List<Color>,
    count: Int,
) {
    val s = (t - STORY_REVEAL_MS) / 1000
    val whole = (STORY_STILL_MS - STORY_REVEAL_MS) / 1000
    if (s <= 0f || s >= whole) return
    val alpha = 1 - progress(s, whole - 0.6f, 0.6f)
    val piece = Size(10.dp.toPx(), 7.dp.toPx())
    for (i in 0 until count) {
        val out = size.width * (0.1f + 0.75f * scatter(i, 5)) * easeOut(min(1f, s / 1.6f))
        val x = if (i % 2 == 0) out else size.width - out
        val speed = 0.75f + 0.65f * scatter(i, 4)
        val y = size.height * (0.75f - 1.15f * speed * s + 0.62f * s * s) + sin(s * 5 + i) * 6.dp.toPx()
        val at = Offset(x, y)
        withTransform({
            rotate(Math.toDegrees((scatter(i, 6) * 6 + s * (scatter(i, 7) - 0.5f) * 16).toDouble()).toFloat(), at)
            scale(1f, abs(cos(s * 7 + i)), at)
        }) {
            drawRect(colors[i % colors.size], at - Offset(piece.width / 2, piece.height / 2), piece, alpha)
        }
    }
}
