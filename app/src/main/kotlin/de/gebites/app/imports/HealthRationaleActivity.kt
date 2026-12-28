package de.gebites.app.imports

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.gebites.app.R
import de.gebites.app.ui.BigButton
import de.gebites.app.ui.LightTitle
import de.gebites.app.ui.theme.GebitesTheme
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardCard
import de.gebites.app.ui.theme.boardText

/**
 * Says which Health Connect data gebites reads and why. Health Connect opens it from its permission screens; without
 * it (and its alias for API 34+) the permission dialog never shows.
 */
class HealthRationaleActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            GebitesTheme {
                val colors = LocalGebitesColors.current
                Column(
                    Modifier
                        .fillMaxSize()
                        .background(colors.surface)
                        .verticalScroll(rememberScrollState())
                        .safeDrawingPadding()
                        .padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    LightTitle(stringResource(R.string.health_rationale_title))
                    Text(
                        stringResource(R.string.health_rationale_body),
                        style = boardText(16.sp, FontWeight.W600),
                        color = colors.ink,
                    )
                    BigButton(stringResource(R.string.close), ::finish, Modifier.fillMaxWidth())
                }
            }
        }
    }
}
