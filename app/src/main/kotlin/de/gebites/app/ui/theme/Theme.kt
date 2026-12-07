package de.gebites.app.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.gebites.app.R
import de.gebites.core.PlayerColor
import de.gebites.core.PlayerPalette

/** The "Board" look: pale ground, white cards, primary blue, and the player colours from core. */
@Immutable
data class GebitesColors(
    val ground: Color = Color(0xFFEEF3F8),
    val ink: Color = Color(0xFF1B2440),
    val inkSecondary: Color = Color(0xFF55607A),
    val surface: Color = Color(0xFFFFFFFF),
    /** Actions and links only; numbers and headlines are in [ink]. */
    val primary: Color = Color(0xFF1E40AF),
    /** Destructive actions (Delete); 6.5:1 on white. */
    val danger: Color = Color(0xFFB91C1C),
    /** Quiet fills and lines: chips, tracks of switches, dividers. */
    val line: Color = Color(0xFFD5DCE6),
    val park: Color = Color(0xFFCFEFCB),
    val water: Color = Color(0xFFBFE2FF),
    val players: List<PlayerColors> = PlayerPalette.colors.map(::PlayerColors),
)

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
        Font(R.font.nunito_semibold, FontWeight.W600),
        Font(R.font.nunito_bold, FontWeight.W700),
        Font(R.font.nunito_extrabold, FontWeight.W800),
        Font(R.font.nunito_black, FontWeight.W900),
    )

/**
 * All 15 Material text styles in Nunito, so nothing falls back to Roboto (dialog titles use headlineSmall, small
 * texts bodySmall and labelSmall). Display and headline in Black, titles and labels in ExtraBold, body in SemiBold
 * (the lightest weight bundled).
 */
private val typography =
    Typography().run {
        fun TextStyle.board(weight: FontWeight) = copy(fontFamily = Nunito, fontWeight = weight)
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

/** Nunito at [size] and [weight], for the Board's small labels and numbers. */
fun boardText(
    size: TextUnit,
    weight: FontWeight,
): TextStyle = TextStyle(fontFamily = Nunito, fontWeight = weight, fontSize = size)

/** Big numbers and the Run button label. */
val ButtonTextStyle = TextStyle(fontFamily = Nunito, fontWeight = FontWeight.W900, fontSize = 22.sp)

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

private val CardShape = RoundedCornerShape(18.dp)

/** A white Board card: rounded, with the flat shadow; it takes the touches on it, so they never reach the map below. */
fun Modifier.boardCard(
    colors: GebitesColors,
    shape: Shape = CardShape,
): Modifier = flatShadow(3.dp, colors.ink.copy(alpha = 0.10f), shape).background(colors.surface, shape).blocksMap()

/** Takes the touches on this element (without handling them), so they do not fall through to the map below. */
fun Modifier.blocksMap(): Modifier = pointerInput(Unit) {}
