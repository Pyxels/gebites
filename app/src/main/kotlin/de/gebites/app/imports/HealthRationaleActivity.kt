package de.gebites.app.imports

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import de.gebites.app.R
import de.gebites.app.ui.theme.GebitesTheme
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardCard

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
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(colors.ground)
                        .safeDrawingPadding()
                        .padding(16.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .boardCard(colors, RoundedCornerShape(20.dp))
                            .verticalScroll(rememberScrollState())
                            .padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            stringResource(R.string.health_rationale_title),
                            style = MaterialTheme.typography.titleLarge,
                            color = colors.ink,
                        )
                        Text(
                            stringResource(R.string.health_rationale_body),
                            style = MaterialTheme.typography.bodyLarge,
                            color = colors.ink,
                        )
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                                .clip(CircleShape)
                                .background(colors.primary)
                                .clickable(role = Role.Button, onClick = ::finish),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                stringResource(R.string.close),
                                style = MaterialTheme.typography.titleMedium,
                                color = colors.surface,
                            )
                        }
                    }
                }
            }
        }
    }
}
