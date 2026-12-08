package app.pervio.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.disabled
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pervio.R
import app.pervio.data.AppSettings

/**
 * Settings, as the iOS app's page of the same name is laid out
 * (SettingsView.swift): the app's language, its text size, the task
 * notifications, and the privacy policy — and, on Android, the licences of
 * the open-source work the app is built with. Nothing is listed that is not
 * there to set.
 */
@Composable
fun SettingsScreen(
    language: String,
    textSize: AppSettings.TextSize,
    /** How much this phone is told, the saved computers not yet told it (by name), and whether notifications can work on this phone at all. */
    notifyMode: app.pervio.push.NotifyMode,
    onLanguage: (String) -> Unit,
    onTextSize: (AppSettings.TextSize) -> Unit,
    onNotifyMode: (app.pervio.push.NotifyMode) -> Unit,
    onPrivacy: () -> Unit,
    onDone: () -> Unit,
    /** The open-source licences the app is shipped under. */
    onLicenses: () -> Unit = {},
    /** How much room the kept pictures of reports take, in bytes, and the way to clear them. */
    figureBytes: Long = 0,
    onClearFigures: () -> Unit = {},
    notifyBehind: List<String> = emptyList(),
    notifyAvailable: Boolean = true,
    /** Keep the connection to the computer while a turn goes on and the app is put away. */
    keepConnected: Boolean = true,
    onKeepConnected: (Boolean) -> Unit = {},
) {
    Column(Modifier.fillMaxSize().background(Palette.bg).safeDrawingPadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 28.dp)
        .testTag("settings-page")) {
        Box(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 6.dp), contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.settings_title), color = Palette.primary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Text(stringResource(R.string.done), color = Palette.accent, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.align(Alignment.CenterEnd).clip(RoundedCornerShape(8.dp)).clickable(onClick = onDone).padding(8.dp).testTag("settings-done"))
        }

        Group(stringResource(R.string.settings_language)) {
            listOf("" to stringResource(R.string.settings_follow_system), "zh" to "中文", "en" to "English").forEachIndexed { i, (value, label) ->
                if (i > 0) Line()
                Pick(label, value == language, "settings-language-${value.ifEmpty { "system" }}") { onLanguage(value) }
            }
        }
        Footnote(stringResource(R.string.settings_language_note))

        Group(stringResource(R.string.settings_text_size)) {
            AppSettings.TextSize.entries.forEachIndexed { i, size ->
                if (i > 0) Line()
                Pick(stringResource(when (size) {
                    AppSettings.TextSize.System -> R.string.settings_follow_system
                    AppSettings.TextSize.Small -> R.string.settings_size_small
                    AppSettings.TextSize.Medium -> R.string.settings_size_medium
                    AppSettings.TextSize.Large -> R.string.settings_size_large
                }), size == textSize, "settings-size-${size.key}") { onTextSize(size) }
            }
        }
        Footnote(stringResource(R.string.settings_text_size_note))

        // The three choices, as the iOS page has them: what each costs is said in the row itself, not behind a tap.
        Group(stringResource(R.string.settings_notify_section)) {
            app.pervio.push.NotifyMode.entries.forEachIndexed { i, m ->
                if (i > 0) Line()
                val (title, what) = when (m) {
                    app.pervio.push.NotifyMode.Full -> R.string.notify_full_title to R.string.notify_full_what
                    app.pervio.push.NotifyMode.NoContent -> R.string.notify_nocontent_title to R.string.notify_nocontent_what
                    app.pervio.push.NotifyMode.OnOpen -> R.string.notify_onopen_title to R.string.notify_onopen_what
                }
                // Without Google's push service on the phone only the last can be true.
                val can = notifyAvailable || m == app.pervio.push.NotifyMode.OnOpen
                Row(Modifier.fillMaxWidth().then(if (can) Modifier.clickable { onNotifyMode(m) } else Modifier).padding(horizontal = 14.dp, vertical = 12.dp)
                    .semantics(mergeDescendants = true) { selected = m == notifyMode; if (!can) disabled() }.testTag("settings-notify-${m.wire}"),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(stringResource(title), color = if (can) Palette.primary else Palette.tertiary, fontSize = 16.sp)
                        Text(stringResource(what), color = Palette.secondary, fontSize = 12.sp, lineHeight = 17.sp)
                    }
                    if (m == notifyMode) Icon(Glyph.check, contentDescription = "chosen", tint = Palette.accent, modifier = Modifier.padding(start = 10.dp).size(16.dp))
                }
            }
        }
        if (!notifyAvailable) Footnote(stringResource(R.string.push_unavailable))
        // Staying connected while the app is put away: what it does and what it costs, in the row's own words.
        Group(null) {
            Row(Modifier.fillMaxWidth().clickable { onKeepConnected(!keepConnected) }.padding(horizontal = 14.dp, vertical = 10.dp)
                .semantics(mergeDescendants = true) {}.testTag("settings-keep"), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.settings_keep_title), color = Palette.primary, fontSize = 16.sp, modifier = Modifier.weight(1f))
                androidx.compose.material3.Switch(keepConnected, onKeepConnected, modifier = Modifier.testTag("settings-keep-switch"),
                    colors = androidx.compose.material3.SwitchDefaults.colors(checkedTrackColor = Palette.green, checkedThumbColor = Palette.primary,
                        uncheckedTrackColor = Palette.surface2, uncheckedThumbColor = Palette.midGray, uncheckedBorderColor = Palette.hairline))
            }
        }
        Footnote(stringResource(R.string.settings_keep_note))
        // A computer not reached since the choice still notifies as before: said by name.
        if (notifyBehind.isNotEmpty()) Text(stringResource(R.string.settings_notify_behind, notifyBehind.joinToString(stringResource(R.string.settings_notify_behind_join))),
            color = Palette.orange, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 6.dp).testTag("settings-notify-behind"))

        // The pictures of the reports read so far, kept so they open at once.
        Group(null) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp).testTag("settings-figures"), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.settings_figures), color = Palette.primary, fontSize = 16.sp, modifier = Modifier.weight(1f))
                Text(android.text.format.Formatter.formatShortFileSize(androidx.compose.ui.platform.LocalContext.current, figureBytes), color = Palette.secondary, fontSize = 15.sp,
                    modifier = Modifier.testTag("settings-figures-size"))
                if (figureBytes > 0) Text(stringResource(R.string.settings_figures_clear), color = Palette.accent, fontSize = 15.sp,
                    modifier = Modifier.padding(start = 12.dp).clip(RoundedCornerShape(8.dp)).clickable(onClick = onClearFigures).padding(horizontal = 6.dp, vertical = 4.dp).testTag("settings-figures-clear"))
            }
        }
        Footnote(stringResource(R.string.settings_figures_note))

        Group(null) {
            Row(Modifier.fillMaxWidth().clickable(onClick = onPrivacy).padding(horizontal = 14.dp, vertical = 12.dp).testTag("settings-privacy"),
                verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.settings_privacy), color = Palette.primary, fontSize = 16.sp, modifier = Modifier.weight(1f))
                Icon(Glyph.arrowUpRight, contentDescription = null, tint = Palette.secondary, modifier = Modifier.size(14.dp))
            }
            Line()
            Row(Modifier.fillMaxWidth().clickable(onClick = onLicenses).padding(horizontal = 14.dp, vertical = 12.dp).testTag("settings-licenses"),
                verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.settings_licenses), color = Palette.primary, fontSize = 16.sp, modifier = Modifier.weight(1f))
                Icon(Glyph.chevronRight, contentDescription = null, tint = Palette.tertiary, modifier = Modifier.size(13.dp))
            }
        }
    }
}

@Composable
private fun Group(title: String?, rows: @Composable () -> Unit) {
    if (title != null) Text(title, color = Palette.secondary, fontSize = 13.sp, modifier = Modifier.padding(start = 14.dp, top = 18.dp, bottom = 6.dp))
    else Box(Modifier.height(22.dp))
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Palette.surface)) { rows() }
}

@Composable
private fun Footnote(text: String) {
    Text(text, color = Palette.secondary, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 6.dp))
}

@Composable
private fun Line() {
    Box(Modifier.fillMaxWidth().padding(start = 14.dp).height(1.dp).background(Palette.hairline))
}

@Composable
private fun Pick(label: String, chosen: Boolean, tag: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 12.dp).semantics(mergeDescendants = true) {}.testTag(tag),
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Palette.primary, fontSize = 16.sp, modifier = Modifier.weight(1f))
        if (chosen) Icon(Glyph.check, contentDescription = "chosen", tint = Palette.accent, modifier = Modifier.size(16.dp))
    }
}
