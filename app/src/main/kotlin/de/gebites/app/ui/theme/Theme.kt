package de.gebites.app.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import de.gebites.app.R
import de.gebites.core.PlayerColor
import de.gebites.core.PlayerPalette

/** The look (concept, Look): pale ground, white cards, primary blue, and the player colours from core. */
@Immutable
data class GebitesColors(
    /** The map's ground, pale screens and the blocks on white ones. */
    val ground: Color = Color(0xFFF3F6FA),
    val ink: Color = Color(0xFF1B2440),
    val inkSecondary: Color = Color(0xFF55607A),
    val surface: Color = Color(0xFFFFFFFF),
    /** Actions and links only; numbers and headlines are in [ink]. */
    val primary: Color = Color(0xFF1E40AF),
    /** Behind [primary] on second actions: a tinted button. */
    val primaryTint: Color = Color(0xFFDFE8FD),
    /** Destructive actions (Delete); 6.5:1 on white. */
    val danger: Color = Color(0xFFB91C1C),
    /** Behind [danger] where something failed (the sync chip): 5.4:1. */
    val dangerTint: Color = Color(0xFFFEE2E2),
    /** Quiet fills and lines: chips, tracks of switches. */
    val line: Color = Color(0xFFD5DCE6),
    /** The row that is mine, and in Recent runs the run the map shows. */
    val mineGround: Color = Color(0xFFEDF2FF),
    /** Between the rows of a block. */
    val divider: Color = Color(0xFFE3E9F3),
    /** Bonuses (Look, "Effects"): dark green on [bonusTint], 6.5:1 (7.1:1 on white). */
    val bonus: Color = Color(0xFF166534),
    val bonusTint: Color = Color(0xFFDCFCE7),
    /** Aging (Look, "Effects"): dark amber on [agingTint], 6.2:1 (6.9:1 on white); apart from [danger]'s red. */
    val aging: Color = Color(0xFF854D0E),
    val agingTint: Color = Color(0xFFFEF3C7),
    val park: Color = Color(0xFFE0F1DD),
    val water: Color = Color(0xFFD3E9FB),
    val players: List<PlayerColors> = PlayerPalette.colors.map(::PlayerColors),
)

/** What changes what land earns: a bonus (green) or aging (amber). The sign and the word say which, not the colour. */
enum class Effect { BONUS, AGING }

/** The text colour of [effect]: on its [tintOf] in a chip, or on white. */
fun GebitesColors.textOf(effect: Effect): Color =
    when (effect) {
        Effect.BONUS -> bonus
        Effect.AGING -> aging
    }

/** The pale fill of an [EffectChip] of [effect]. */
fun GebitesColors.tintOf(effect: Effect): Color =
    when (effect) {
        Effect.BONUS -> bonusTint
        Effect.AGING -> agingTint
    }

/**
 * A small rounded chip for an effect, "+10 % group" or "−25 % aged": the effect's colour on its tint. Not tappable.
 * Its text wraps rather than being cut, so the word that says what it is always shows.
 */
@Composable
fun EffectChip(
    text: String,
    effect: Effect,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    Text(
        text,
        modifier
            .background(colors.tintOf(effect), CircleShape)
            .padding(horizontal = 9.dp, vertical = 2.dp),
        style = boardText(13.sp, FontWeight.W800),
        color = colors.textOf(effect),
    )
}

/**
 * A small neutral chip for a value that is no effect: time left ("4 d left", "9:41"), an overlap ("2.3 ha overlap").
 * Ink on the pale ground colour; [spoken] replaces the text for screen readers when the short form needs words.
 */
@Composable
fun InfoChip(
    text: String,
    modifier: Modifier = Modifier,
    spoken: String? = null,
) {
    val colors = LocalGebitesColors.current
    Text(
        text,
        modifier
            .background(colors.ground, CircleShape)
            .then(if (spoken != null) Modifier.clearAndSetSemantics { contentDescription = spoken } else Modifier)
            .padding(horizontal = 9.dp, vertical = 2.dp),
        style = boardText(13.sp, FontWeight.W800),
        color = colors.inkSecondary,
    )
}

@Immutable
data class PlayerColors(
    val base: Color,
    val pastel: Color,
    val badgeText: Color,
) {
    constructor(color: PlayerColor) : this(Color(color.base), Color(color.pastel), Color(color.badgeText))
}

val LocalGebitesColors = staticCompositionLocalOf { GebitesColors() }

val Nunito =
    FontFamily(
        Font(R.font.nunito_light, FontWeight.W300),
        Font(R.font.nunito_semibold, FontWeight.W600),
        Font(R.font.nunito_bold, FontWeight.W700),
        Font(R.font.nunito_extrabold, FontWeight.W800),
        Font(R.font.nunito_black, FontWeight.W900),
    )

/**
 * All 15 Material text styles in Nunito, so nothing falls back to Roboto (dialog titles use headlineSmall, small
 * texts bodySmall and labelSmall). Display and headline in Black, titles and labels in ExtraBold, body in SemiBold;
 * Light is for the few large titles and numbers only ([lightText]).
 */
private val typography =
    Typography().run {
        fun TextStyle.board(weight: FontWeight) =
            copy(
                fontFamily = Nunito,
                fontWeight = weight,
                fontFeatureSettings = TABULAR_FIGURES,
                // Material spaces the letters of its own font
                letterSpacing = 0.sp,
            )
        Typography(
            displayLarge = displayLarge.board(FontWeight.W900),
            displayMedium = displayMedium.board(FontWeight.W900),
            displaySmall = displaySmall.board(FontWeight.W900),
            headlineLarge = headlineLarge.board(FontWeight.W900),
            headlineMedium = headlineMedium.board(FontWeight.W900),
            headlineSmall = headlineSmall.board(FontWeight.W900),
            titleLarge = titleLarge.board(FontWeight.W800),
            titleMedium = titleMedium.board(FontWeight.W800),
            titleSmall = titleSmall.board(FontWeight.W800),
            bodyLarge = bodyLarge.board(FontWeight.W600),
            bodyMedium = bodyMedium.board(FontWeight.W600),
            bodySmall = bodySmall.board(FontWeight.W600),
            labelLarge = labelLarge.board(FontWeight.W800),
            labelMedium = labelMedium.board(FontWeight.W800),
            labelSmall = labelSmall.board(FontWeight.W800),
        )
    }

/**
 * Figures of one width, so numbers in a column (standings, the strip, run stats, the recap) line up digit under digit.
 * The bundled Nunito's figures are of one width already; asked for all the same, so a font with proportional default
 * figures keeps them aligned.
 */
const val TABULAR_FIGURES = "tnum"

/** Nunito at [size] and [weight], for the Board's small labels and numbers; with [TABULAR_FIGURES]. */
fun boardText(
    size: TextUnit,
    weight: FontWeight,
): TextStyle =
    TextStyle(fontFamily = Nunito, fontWeight = weight, fontSize = size, fontFeatureSettings = TABULAR_FIGURES)

/**
 * Large light letters: a screen's title, the month, my score, a run's hectares. [size] at 28 sp or more, thinner
 * strokes do not read below it.
 */
fun lightText(size: TextUnit): TextStyle = boardText(size, FontWeight.W300).copy(letterSpacing = (-0.02).em)

/** Big numbers and the Run button label. */
val ButtonTextStyle =
    TextStyle(
        fontFamily = Nunito,
        fontWeight = FontWeight.W900,
        fontSize = 22.sp,
        fontFeatureSettings = TABULAR_FIGURES,
    )

@Composable
fun GebitesTheme(content: @Composable () -> Unit) {
    val colors = GebitesColors()
    val scheme =
        lightColorScheme(
            primary = colors.primary,
            onPrimary = colors.surface,
            primaryContainer = colors.ground,
            onPrimaryContainer = colors.ink,
            // Chips, switches and the like: the Board's greys, not Material's default purple
            secondary = colors.inkSecondary,
            onSecondary = colors.surface,
            secondaryContainer = colors.ground,
            onSecondaryContainer = colors.ink,
            tertiary = colors.inkSecondary,
            onTertiary = colors.surface,
            tertiaryContainer = colors.ground,
            onTertiaryContainer = colors.ink,
            background = colors.ground,
            onBackground = colors.ink,
            surface = colors.surface,
            onSurface = colors.ink,
            surfaceVariant = colors.ground,
            onSurfaceVariant = colors.inkSecondary,
            surfaceTint = colors.surface,
            surfaceBright = colors.surface,
            surfaceDim = colors.ground,
            surfaceContainerLowest = colors.surface,
            surfaceContainerLow = colors.surface,
            surfaceContainer = colors.surface,
            surfaceContainerHigh = colors.surface,
            surfaceContainerHighest = colors.ground,
            inverseSurface = colors.ink,
            inverseOnSurface = colors.surface,
            inversePrimary = colors.water,
            outline = colors.inkSecondary,
            outlineVariant = colors.line,
            error = colors.danger,
            onError = colors.surface,
            errorContainer = Color(0xFFFDE2E2),
            onErrorContainer = colors.danger,
            scrim = Color.Black,
            // Same in light and dark (only light here): the quiet fills again
            primaryFixed = colors.ground,
            primaryFixedDim = colors.line,
            onPrimaryFixed = colors.ink,
            onPrimaryFixedVariant = colors.primary,
            secondaryFixed = colors.ground,
            secondaryFixedDim = colors.line,
            onSecondaryFixed = colors.ink,
            onSecondaryFixedVariant = colors.inkSecondary,
            tertiaryFixed = colors.ground,
            tertiaryFixedDim = colors.line,
            onTertiaryFixed = colors.ink,
            onTertiaryFixedVariant = colors.inkSecondary,
        )
    CompositionLocalProvider(LocalGebitesColors provides colors) {
        MaterialTheme(colorScheme = scheme, typography = typography, content = content)
    }
}

/** A flat drop shadow: the shape drawn again [offsetY] lower, with no blur. */
fun Modifier.flatShadow(
    offsetY: Dp,
    color: Color,
    shape: Shape,
): Modifier =
    drawBehind {
        val outline = shape.createOutline(size, layoutDirection, this)
        translate(top = offsetY.toPx()) { drawOutline(outline, color) }
    }

/** The soft shadow of what floats on the map or a pale screen, in [color]. */
fun Modifier.softShadow(
    shape: Shape,
    color: Color = Color(0xFF1B2440).copy(alpha = 0.14f),
    blur: Dp = 34.dp,
    offsetY: Dp = 10.dp,
): Modifier = dropShadow(shape, Shadow(radius = blur, color = color, offset = DpOffset(0.dp, offsetY)))

/** The glow under a large button in the primary blue. */
fun Modifier.primaryShadow(
    colors: GebitesColors,
    shape: Shape,
): Modifier = softShadow(shape, colors.primary.copy(alpha = 0.32f), blur = 20.dp, offsetY = 6.dp)

private val CardShape = RoundedCornerShape(28.dp)

/** A white card: rounded, with the soft shadow; it takes the touches on it, so they never reach the map below. */
fun Modifier.boardCard(
    colors: GebitesColors,
    shape: Shape = CardShape,
): Modifier = softShadow(shape).background(colors.surface, shape).blocksMap()

/** Takes the touches on this element (without handling them), so they do not fall through to the map below. */
fun Modifier.blocksMap(): Modifier = pointerInput(Unit) {}
