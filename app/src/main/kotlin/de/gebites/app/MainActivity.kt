package de.gebites.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import de.gebites.app.ui.theme.ButtonTextStyle
import de.gebites.app.ui.theme.GebitesTheme
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.flatShadow
import java.time.YearMonth
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            GebitesTheme { HelloScreen() }
        }
    }
}

/** M0 placeholder: the title card and the (not yet working) Run button in the Board look. */
@Composable
fun HelloScreen(modifier: Modifier = Modifier) {
    val colors = LocalGebitesColors.current
    // Seasons are UTC months (core gets Season in M3)
    val season = YearMonth.now(ZoneOffset.UTC).format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH))
    Box(
        modifier
            .fillMaxSize()
            .background(colors.ground)
            .safeDrawingPadding()
            .padding(16.dp),
    ) {
        val cardShape = RoundedCornerShape(18.dp)
        Column(
            Modifier
                .fillMaxWidth()
                .flatShadow(3.dp, colors.ink.copy(alpha = 0.10f), cardShape)
                .background(colors.surface, cardShape)
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                stringResource(R.string.hello_title),
                style = MaterialTheme.typography.headlineLarge,
                color = colors.ink,
            )
            Text(
                stringResource(R.string.hello_subtitle),
                style = MaterialTheme.typography.bodyLarge,
                color = colors.inkSecondary,
            )
            Spacer(Modifier.height(4.dp))
            SeasonPill(season)
        }
        RunButton(Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp))
    }
}

@Composable
private fun SeasonPill(
    season: String,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    Text(
        stringResource(R.string.season_pill, season),
        modifier
            .background(colors.ground, CircleShape)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        style = MaterialTheme.typography.labelLarge,
        color = colors.ink,
    )
}

@Composable
private fun RunButton(modifier: Modifier = Modifier) {
    val colors = LocalGebitesColors.current
    Box(
        modifier
            .size(96.dp)
            .flatShadow(6.dp, Color(0x591E40AF), CircleShape)
            .background(colors.primary, CircleShape)
            .border(5.dp, colors.surface, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(stringResource(R.string.run), style = ButtonTextStyle, color = colors.surface)
    }
}
