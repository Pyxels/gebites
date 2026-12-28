package de.gebites.app.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.gebites.app.BuildConfig
import de.gebites.app.R
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

/** The app's version, the server it plays on, licences and whose map data it shows. */
@Composable
fun AboutScreen(
    serverUrl: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var licenses by rememberSaveable { mutableStateOf(false) }
    HeaderedScreen(stringResource(R.string.settings_about), onBack, modifier) { padding ->
        LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
            item {
                Block {
                    item {
                        BlockRow(
                            stringResource(R.string.settings_version),
                            text = stringResource(R.string.you_version, BuildConfig.VERSION_NAME),
                        )
                    }
                    item { BlockRow(stringResource(R.string.settings_server), text = serverUrl) }
                    item {
                        BlockRow(
                            stringResource(R.string.settings_license),
                            text = stringResource(R.string.settings_license_value),
                        )
                    }
                    item {
                        BlockRow(
                            stringResource(R.string.settings_map_data),
                            text = stringResource(R.string.settings_map_data_value),
                        )
                    }
                    item { LinkRow(stringResource(R.string.settings_open_source), onClick = { licenses = true }) }
                }
            }
        }
    }
    if (licenses) LicensesDialog(onDismiss = { licenses = false })
}

/**
 * Every third-party part the app ships, with its licence: what it is ([Licence.parts]) and the licence text from the
 * app's assets, shown when the entry is tapped; the map data's attribution has no file.
 */
@Composable
private fun LicensesDialog(onDismiss: () -> Unit) {
    val colors = LocalGebitesColors.current
    val context = LocalContext.current
    val texts by produceState<Map<String, String?>?>(null) {
        value =
            withContext(Dispatchers.IO) {
                LICENSES.mapNotNull { it.file }.associateWith { file ->
                    try {
                        context.assets
                            .open("licenses/$file")
                            .bufferedReader()
                            .use { it.readText() }
                    } catch (_: IOException) {
                        null
                    }
                }
            }
    }
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    val showText = R.string.licenses_show_text
    val hideText = R.string.licenses_hide_text
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
        title = { Text(stringResource(R.string.licenses_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                LICENSES.forEach { licence ->
                    val file = licence.file
                    val expanded = file != null && open == file
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .then(
                                if (file != null) {
                                    Modifier.clickable(
                                        role = Role.Button,
                                        onClickLabel = stringResource(if (expanded) hideText else showText),
                                        onClick = { open = if (expanded) null else file },
                                    )
                                } else {
                                    Modifier
                                },
                            ).padding(vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            stringResource(licence.title),
                            style = boardText(15.sp, FontWeight.W800),
                            color = colors.ink,
                        )
                        Text(
                            stringResource(licence.parts),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.inkSecondary,
                        )
                        if (file != null && !expanded) {
                            Text(
                                stringResource(R.string.licenses_show_text),
                                style = MaterialTheme.typography.labelLarge,
                                color = colors.primary,
                            )
                        }
                    }
                    if (expanded) {
                        // As written: the texts are wrapped by hand, so they scroll sideways instead of wrapping again
                        Text(
                            texts?.get(file) ?: stringResource(R.string.licenses_missing),
                            Modifier
                                .horizontalScroll(rememberScrollState())
                                .padding(bottom = 8.dp),
                            style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 15.sp),
                            color = colors.inkSecondary,
                            softWrap = false,
                        )
                    }
                }
            }
        },
        containerColor = colors.surface,
    )
}

/** A licence entry: its [title] (part and licence), the [parts] under it, and its text in `assets/licenses/`. */
private class Licence(
    @param:StringRes val title: Int,
    @param:StringRes val parts: Int,
    val file: String?,
)

/** What the APK ships besides gebites itself (see the release runtime classpath), and the map data's attribution. */
private val LICENSES =
    listOf(
        Licence(R.string.licenses_maplibre, R.string.licenses_maplibre_parts, "maplibre-BSD-2.txt"),
        Licence(
            R.string.licenses_maplibre_native,
            R.string.licenses_maplibre_native_parts,
            "maplibre-native-third-party.txt",
        ),
        Licence(R.string.licenses_apache, R.string.licenses_apache_parts, "apache-2.0.txt"),
        Licence(R.string.licenses_material_symbols, R.string.licenses_material_symbols_parts, "apache-2.0.txt"),
        Licence(R.string.licenses_checker, R.string.licenses_checker_parts, "checker-qual-MIT.txt"),
        Licence(R.string.licenses_qrcodegen, R.string.licenses_qrcodegen_parts, "qrcodegen-MIT.txt"),
        Licence(R.string.licenses_protobuf, R.string.licenses_protobuf_parts, "protobuf-BSD-3.txt"),
        Licence(R.string.licenses_publicsuffix, R.string.licenses_publicsuffix_parts, "publicsuffix-MPL-2.0.txt"),
        Licence(R.string.licenses_jts, R.string.licenses_jts_parts, "jts-EDL.txt"),
        Licence(R.string.licenses_nunito, R.string.licenses_nunito_parts, "nunito-OFL.txt"),
        Licence(R.string.licenses_noto, R.string.licenses_noto_parts, "noto-OFL.txt"),
        Licence(R.string.licenses_map_data, R.string.licenses_map_data_parts, null),
    )
