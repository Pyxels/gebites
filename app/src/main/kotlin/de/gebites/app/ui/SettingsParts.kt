package de.gebites.app.ui

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.gebites.app.R
import de.gebites.app.run.BackgroundStatus
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardText

/** Teal from the player colours: dark enough on white for a check mark. */
internal val OkColor = Color(0xFF0F766E)

/** Amber from the player colours, for a warning sign (never text). */
internal val WarningColor = Color(0xFFF59E0B)

private val SectionShape = RoundedCornerShape(24.dp)

/** A section [title] (none for plain rows that say what they are) over a pale block holding [content]'s rows. */
@Composable
internal fun SettingsSection(
    title: String?,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        title?.let { SectionLabel(it) }
        Column(
            Modifier
                .fillMaxWidth()
                .clip(SectionShape)
                .background(LocalGebitesColors.current.ground, SectionShape),
        ) { content() }
    }
}

/** A row that does something at once: [title] in ink, or in red when [danger]; dimmed when not [enabled]. */
@Composable
internal fun SettingsActionRow(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    danger: Boolean = false,
) {
    val colors = LocalGebitesColors.current
    BlockRow(
        title,
        modifier,
        onClick = onClick,
        enabled = enabled,
        titleColor = if (danger) colors.danger else colors.primary,
    )
}

/** A row that opens a screen or a page: [title], maybe a [subtitle], and a chevron. */
@Composable
internal fun LinkRow(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    @DrawableRes icon: Int? = null,
    subtitle: String? = null,
) {
    BlockRow(title, modifier, icon = icon, text = subtitle, onClick = onClick, chevron = true)
}

/** A setting that is on or off: the whole row toggles it, the switch at its end only shows it. */
@Composable
internal fun SwitchRow(
    title: String,
    on: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    text: String? = null,
    @DrawableRes icon: Int? = null,
    badge: (@Composable () -> Unit)? = null,
) {
    BlockRow(
        title,
        modifier.toggleable(value = on, role = Role.Switch, onValueChange = { onToggle() }),
        icon = icon,
        badge = badge,
        text = text,
    ) { SwitchMark(on) }
}

/** The look of a switch: blue with the knob at the right while [on]. */
@Composable
private fun SwitchMark(
    on: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGebitesColors.current
    val track by animateColorAsState(if (on) colors.primary else colors.line, label = "switch track")
    val knob by animateDpAsState(if (on) 23.dp else 3.dp, label = "switch knob")
    Box(modifier.size(width = 50.dp, height = 30.dp).background(track, CircleShape)) {
        Box(
            Modifier
                .align(Alignment.CenterStart)
                .offset { IntOffset(knob.roundToPx(), 0) }
                .size(24.dp)
                .background(colors.surface, CircleShape),
        )
    }
}

/** Battery optimisation and background use, each with a check when it lets a run record, else a warning sign. */
@Composable
internal fun BackgroundStatusRows(
    status: BackgroundStatus,
    modifier: Modifier = Modifier,
) {
    val battery = if (status.batteryOptimized) R.string.settings_battery_on else R.string.settings_battery_off
    val restricted =
        if (status.backgroundRestricted) R.string.settings_restricted_yes else R.string.settings_restricted_no
    Column(modifier.fillMaxWidth()) {
        StatusRow(stringResource(battery), ok = !status.batteryOptimized)
        StatusRow(stringResource(restricted), ok = !status.backgroundRestricted)
    }
}

/** One fact about the background: a check mark when [ok], else a warning sign. */
@Composable
private fun StatusRow(
    text: String,
    ok: Boolean,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StatusIcon(ok)
        Text(text, style = boardText(16.sp, FontWeight.W700), color = LocalGebitesColors.current.ink)
    }
}

/** A check when [ok], else a warning sign. */
@Composable
internal fun StatusIcon(
    ok: Boolean,
    modifier: Modifier = Modifier,
) {
    Icon(
        painterResource(if (ok) R.drawable.ic_check else R.drawable.ic_warning),
        stringResource(if (ok) R.string.settings_status_ok else R.string.settings_status_problem),
        modifier.size(22.dp),
        tint = if (ok) OkColor else WarningColor,
    )
}
