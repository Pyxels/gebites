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
    val primary: Color = Color(0xFF1E40AF),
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

private val typography =
    Typography().run {
        Typography(
            displayLarge = displayLarge.copy(fontFamily = Nunito, fontWeight = FontWeight.W900),
            headlineLarge = headlineLarge.copy(fontFamily = Nunito, fontWeight = FontWeight.W900),
            headlineMedium = headlineMedium.copy(fontFamily = Nunito, fontWeight = FontWeight.W900),
            titleLarge = titleLarge.copy(fontFamily = Nunito, fontWeight = FontWeight.W800),
            titleMedium = titleMedium.copy(fontFamily = Nunito, fontWeight = FontWeight.W800),
            bodyLarge = bodyLarge.copy(fontFamily = Nunito, fontWeight = FontWeight.W600),
            bodyMedium = bodyMedium.copy(fontFamily = Nunito, fontWeight = FontWeight.W600),
            labelLarge = labelLarge.copy(fontFamily = Nunito, fontWeight = FontWeight.W800),
            labelMedium = labelMedium.copy(fontFamily = Nunito, fontWeight = FontWeight.W800),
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
            background = colors.ground,
            onBackground = colors.ink,
            surface = colors.surface,
            onSurface = colors.ink,
            onSurfaceVariant = colors.inkSecondary,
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
