package app.pervio.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pervio.R
import app.pervio.data.AuthKind
import app.pervio.data.HopAuth
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.style.TextOverflow

/** What is done to the machines on the way: one more, one less, one moved, a field changed, a key fetched, a key trusted. */
class RouteActions(
    val add: () -> Unit = {},
    val remove: (id: String) -> Unit = {},
    val move: (id: String, up: Boolean) -> Unit = { _, _ -> },
    val edit: (id: String, (HopForm) -> HopForm) -> Unit = { _, _ -> },
    val fetch: (id: String) -> Unit = {},
    val trust: (id: String) -> Unit = {},
)

@Composable
fun AddComputerScreen(
    ui: AddComputerUi,
    onEdit: ((AddComputerUi) -> AddComputerUi) -> Unit,
    onCheck: () -> Unit,
    onTrust: () -> Unit,
    onBackToForm: () -> Unit,
    onAllowLocalNetwork: () -> Unit,
    onClose: () -> Unit,
    route: RouteActions = RouteActions(),
    /** A saved computer's providers and sign-ins, shown under its form (null, and they are not). */
    providers: ProviderActions? = null,
) {
    // The provider form, when it is up: null adds one, a provider changes it.
    var formUp by remember { mutableStateOf(false) }
    var formFor by remember { mutableStateOf<app.pervio.core.chat.ProviderInfo?>(null) }
    if (formUp && providers != null) ProviderFormSheet(providers, formFor, app.pervio.core.sessions.AgentBackend.Claude, onSaved = { formUp = false }) { formUp = false }
    Column(Modifier.fillMaxSize().background(Palette.bg).safeDrawingPadding().imePadding().verticalScroll(rememberScrollState())
        .padding(horizontal = 20.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Text(stringResource(if (ui.editing) R.string.edit_title else R.string.add_title), color = Palette.primary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.testTag("add-title"))
            Text(stringResource(R.string.add_cancel), color = Palette.accent, fontSize = 16.sp,
                modifier = Modifier.align(Alignment.CenterStart).clip(RoundedCornerShape(10.dp)).clickable(onClick = onClose).padding(vertical = 8.dp).padding(end = 12.dp).testTag("add-cancel"))
        }
        when {
            ui.step == AddComputerUi.Step.Confirm -> Confirm(ui, onTrust, onBackToForm)
            // Logging in after the key was confirmed stays on that page; a saved
            // computer whose key is unchanged was never asked, and stays on the form.
            ui.step == AddComputerUi.Step.LoggingIn && !ui.editing -> Confirm(ui, onTrust, onBackToForm)
            else -> {
                Form(ui, onEdit, onCheck, onAllowLocalNetwork, route)
                // What is kept ON the computer for its agents: written there over the connection already saved,
                // so only a computer that is saved has these.
                if (ui.editing && providers != null) Column(Modifier.testTag("computer-providers")) {
                    ProvidersSection(providers) { p -> formFor = p; formUp = true }
                    CredentialSections(providers)
                }
            }
        }
    }
}

@Composable
private fun Form(ui: AddComputerUi, onEdit: ((AddComputerUi) -> AddComputerUi) -> Unit, onCheck: () -> Unit, onAllowLocalNetwork: () -> Unit, route: RouteActions) {
    Field(stringResource(R.string.add_host), ui.host, "add-host", hint = stringResource(R.string.add_host_hint), keyboard = KeyboardType.Uri) { v -> onEdit { it.copy(host = v) } }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.weight(2f)) { Field(stringResource(R.string.add_username), ui.username, "add-username") { v -> onEdit { it.copy(username = v) } } }
        Box(Modifier.weight(1f)) { Field(stringResource(R.string.add_port), ui.port, "add-port", keyboard = KeyboardType.Number) { v -> onEdit { it.copy(port = v.filter(Char::isDigit).take(5)) } } }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.clip(RoundedCornerShape(50)).background(Palette.surface)) {
            Tab(stringResource(R.string.add_auth_key), ui.authKind == AuthKind.PrivateKey, "add-auth-key") { onEdit { it.copy(authKind = AuthKind.PrivateKey, secret = "") } }
            Tab(stringResource(R.string.add_auth_password), ui.authKind == AuthKind.Password, "add-auth-password") { onEdit { it.copy(authKind = AuthKind.Password, secret = "") } }
        }
        if (ui.authKind == AuthKind.PrivateKey) {
            Field(null, ui.secret, "add-secret", hint = stringResource(if (ui.editing) R.string.edit_key_hint else R.string.add_key_hint), lines = 5, mono = true) { v -> onEdit { it.copy(secret = v) } }
        } else {
            Field(null, ui.secret, "add-secret", hint = stringResource(if (ui.editing) R.string.edit_password_hint else R.string.add_password_hint), keyboard = KeyboardType.Password, hidden = true) { v -> onEdit { it.copy(secret = v) } }
        }
        Text(stringResource(R.string.add_secret_note), color = Palette.secondary, fontSize = 12.sp, lineHeight = 17.sp)
    }
    RouteSection(ui, route)
    Field(stringResource(R.string.add_dir), ui.projectDir, "add-dir", hint = "~", note = stringResource(R.string.add_dir_hint)) { v -> onEdit { it.copy(projectDir = v) } }
    Field(stringResource(R.string.add_name), ui.name, "add-name", hint = ui.host) { v -> onEdit { it.copy(name = v) } }

    ui.problem?.let { problem ->
        // On a route, which machine it happened at comes first: "cannot reach" about the third of four is not about the computer.
        val where = if (ui.problemAt.isEmpty()) "" else stringResource(R.string.route_problem_at, ui.problemAt)
        Text(where + stringResource(when (problem) {
            AddComputerUi.Problem.Missing -> R.string.add_missing
            AddComputerUi.Problem.Unreachable -> R.string.add_failed_unreachable
            AddComputerUi.Problem.Login -> R.string.add_failed_login
            AddComputerUi.Problem.BadKey -> R.string.add_failed_key
            AddComputerUi.Problem.Other -> R.string.add_failed_other
            AddComputerUi.Problem.RouteBlank -> R.string.route_blank_row
            AddComputerUi.Problem.RouteNoCredential -> R.string.route_hop_no_credential
            AddComputerUi.Problem.RouteSharedPassword -> R.string.route_hop_shared_password
            AddComputerUi.Problem.RouteUnpinned -> R.string.route_unpinned
        }), color = Palette.orange, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.testTag("add-problem"))
    }
    when (ui.step) {
        AddComputerUi.Step.NeedsLocalNetwork -> {
            Text(stringResource(R.string.home_local_network_why), color = Palette.secondary, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.testTag("add-local-network"))
            Action(stringResource(R.string.home_local_network_allow), "add-allow-local", onClick = onAllowLocalNetwork)
        }
        AddComputerUi.Step.Checking -> Text(stringResource(R.string.add_checking), color = Palette.accent, fontSize = 14.sp, modifier = Modifier.testTag("add-checking"))
        AddComputerUi.Step.LoggingIn -> Text(stringResource(R.string.add_logging_in), color = Palette.accent, fontSize = 14.sp, modifier = Modifier.testTag("add-logging-in"))
        else -> Action(stringResource(if (ui.editing) R.string.save else R.string.add_check), "add-check", onClick = onCheck)
    }
}

/**
 * "Route": the machines passed through on the way, in the order they are
 * dialed. Each is a row that opens out to its address, who it is logged in to
 * as and with what, and the key it must show — fetched through the rows above
 * it, looked at, and only then trusted. The iOS app's route section.
 */
@Composable
private fun RouteSection(ui: AddComputerUi, on: RouteActions) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag("route-section")) {
        Text(stringResource(R.string.route_title), color = Palette.secondary, fontSize = 13.sp)
        Text(stringResource(R.string.route_blurb), color = Palette.secondary, fontSize = 12.sp, lineHeight = 17.sp)
        if (ui.route.isEmpty()) Text(stringResource(R.string.route_empty), color = Palette.secondary, fontSize = 12.sp, modifier = Modifier.testTag("route-empty"))
        ui.route.forEachIndexed { index, hop -> HopRow(ui, index, hop, on) }
        Row(Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClick = on.add).padding(vertical = 8.dp).padding(end = 12.dp).testTag("route-add"),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Glyph.plus, contentDescription = null, tint = Palette.accent, modifier = Modifier.size(16.dp))
            Text(stringResource(R.string.route_add_hop), color = Palette.accent, fontSize = 15.sp)
        }
        // Said while the form is filled, not only when Save is pressed.
        if (!ui.routeIsWellFormed) Text(stringResource(R.string.route_blank_row), color = Palette.orange, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.testTag("route-blank"))
        if (!ui.routeCredentialsFilled) Text(stringResource(R.string.route_hop_no_credential), color = Palette.orange, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.testTag("route-no-credential"))
        if (ui.routeSharesThePassword) Text(stringResource(R.string.route_hop_shared_password), color = Palette.orange, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.testTag("route-shared-password"))
    }
}

@Composable
private fun HopRow(ui: AddComputerUi, index: Int, hop: HopForm, on: RouteActions) {
    val shape = RoundedCornerShape(12.dp)
    Column(Modifier.fillMaxWidth().clip(shape).background(Palette.surface).border(1.dp, Palette.hairline, shape).testTag("route-hop")) {
        // Closed, the row still says which machine, whether it is pinned, and whether it has a key of its own.
        Row(Modifier.fillMaxWidth().clickable { on.edit(hop.id) { it.copy(open = !it.open) } }.padding(horizontal = 14.dp, vertical = 10.dp).testTag("route-hop-summary"),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(stringResource(R.string.route_hop_title, index + 1), color = Palette.primary, fontSize = 15.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (hop.host.isBlank()) "—" else hop.endpoint, color = Palette.secondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.MiddleEllipsis,
                        modifier = Modifier.weight(1f, fill = false))
                    if (hop.isPinned) Text(stringResource(R.string.route_hop_pinned), color = Palette.green, fontSize = 11.sp, maxLines = 1, modifier = Modifier.testTag("route-hop-pinned"))
                    else Text(stringResource(R.string.route_hop_unpinned), color = Palette.orange, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("route-hop-unpinned"))
                    if (hop.hasOwnCredential) Text(stringResource(R.string.route_hop_own_credential), color = Palette.secondary, fontSize = 11.sp, maxLines = 1, modifier = Modifier.testTag("route-hop-own"))
                }
            }
            Icon(if (hop.open) Glyph.chevronDown else Glyph.chevronRight, contentDescription = null, tint = Palette.tertiary, modifier = Modifier.size(12.dp))
        }
        if (!hop.open) return@Column
        Column(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Field(null, hop.host, "hop-host", hint = stringResource(R.string.route_hop_host), keyboard = KeyboardType.Uri) { v -> on.edit(hop.id) { it.copy(host = v) } }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.weight(2f)) { Field(null, hop.username, "hop-username", hint = stringResource(R.string.route_hop_user)) { v -> on.edit(hop.id) { it.copy(username = v) } } }
                Box(Modifier.weight(1f)) { Field(null, hop.port, "hop-port", hint = stringResource(R.string.route_hop_port), keyboard = KeyboardType.Number) { v -> on.edit(hop.id) { it.copy(port = v.filter(Char::isDigit).take(5)) } } }
            }
            // Whose key opens this machine: one row that says which, and opens onto the choices (three do not fit side by side in any language).
            Box {
                var choosing by remember { mutableStateOf(false) }
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { choosing = true }.padding(vertical = 6.dp).testTag("hop-auth"),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.route_hop_auth), color = Palette.secondary, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    Text(stringResource(when (hop.auth) {
                        HopAuth.Profile -> R.string.route_hop_auth_profile
                        HopAuth.PrivateKey -> R.string.route_hop_auth_key
                        HopAuth.Password -> R.string.route_hop_auth_password
                    }), color = Palette.accent, fontSize = 14.sp, maxLines = 1)
                    Icon(Glyph.chevronDown, contentDescription = null, tint = Palette.accent, modifier = Modifier.size(11.dp))
                }
                DropdownMenu(expanded = choosing, onDismissRequest = { choosing = false }) {
                    // Under a password login "same as the server" is not offered — unless a route saved earlier already says it, and then it is shown as it is.
                    if (ui.authKind != AuthKind.Password || hop.auth == HopAuth.Profile)
                        DropdownMenuItem(text = { Text(stringResource(R.string.route_hop_auth_profile), color = Palette.primary) }, modifier = Modifier.testTag("hop-auth-profile"),
                            onClick = { choosing = false; on.edit(hop.id) { it.copy(auth = HopAuth.Profile) } })
                    DropdownMenuItem(text = { Text(stringResource(R.string.route_hop_auth_key), color = Palette.primary) }, modifier = Modifier.testTag("hop-auth-key"),
                        onClick = { choosing = false; on.edit(hop.id) { it.copy(auth = HopAuth.PrivateKey) } })
                    DropdownMenuItem(text = { Text(stringResource(R.string.route_hop_auth_password), color = Palette.primary) }, modifier = Modifier.testTag("hop-auth-password"),
                        onClick = { choosing = false; on.edit(hop.id) { it.copy(auth = HopAuth.Password) } })
                }
            }
            when (hop.auth) {
                HopAuth.Profile -> Unit
                HopAuth.PrivateKey -> Field(null, hop.secret, "hop-secret", hint = stringResource(if (hop.saved) R.string.route_hop_key_saved else R.string.route_hop_key_hint), lines = 4, mono = true) { v -> on.edit(hop.id) { it.copy(secret = v) } }
                HopAuth.Password -> Field(null, hop.secret, "hop-secret", hint = stringResource(if (hop.saved) R.string.route_hop_password_saved else R.string.route_hop_password),
                    keyboard = KeyboardType.Password, hidden = true) { v -> on.edit(hop.id) { it.copy(secret = v) } }
            }

            val blocker = ui.firstUnpinnedAbove(index)
            val canFetch = hop.host.isNotBlank() && blocker == null && ui.route.none { it.probing }
            Row(Modifier.alpha(if (canFetch) 1f else 0.4f).clip(RoundedCornerShape(10.dp)).then(if (canFetch) Modifier.clickable { on.fetch(hop.id) } else Modifier)
                .padding(vertical = 6.dp).padding(end = 12.dp).testTag("hop-fetch"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Glyph.lock, contentDescription = null, tint = Palette.accent, modifier = Modifier.size(16.dp))
                Text(stringResource(if (hop.probing) R.string.route_hop_fetching else R.string.route_hop_fetch), color = Palette.accent, fontSize = 15.sp)
            }
            if (blocker != null) Text(stringResource(R.string.route_hop_blocked, blocker + 1), color = Palette.secondary, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.testTag("hop-blocked"))
            when (hop.probeProblem) {
                HopForm.ProbeProblem.NeedsSecret -> Text("Enter the private key / password first.", color = Palette.red, fontSize = 12.sp, modifier = Modifier.testTag("hop-probe-problem"))
                HopForm.ProbeProblem.Unreachable -> Text(stringResource(R.string.route_hop_unreachable), color = Palette.red, fontSize = 12.sp, modifier = Modifier.testTag("hop-probe-problem"))
                null -> Unit
            }
            if (hop.probed.isNotBlank()) {
                Text(stringResource(R.string.route_hop_verify), color = Palette.secondary, fontSize = 12.sp, lineHeight = 17.sp)
                Text(hop.probed.substringBefore(' ') + "  " + hop.fingerprint, color = Palette.primary, fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 17.sp,
                    modifier = Modifier.testTag("hop-fingerprint"))
                Row(Modifier.clip(RoundedCornerShape(10.dp)).clickable { on.trust(hop.id) }.padding(vertical = 6.dp).padding(end = 12.dp).testTag("hop-trust"),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Glyph.shield, contentDescription = null, tint = Palette.green, modifier = Modifier.size(16.dp))
                    Text(stringResource(R.string.route_hop_trust), color = Palette.green, fontSize = 15.sp)
                }
            }
            // On a route the order is the meaning: a row is moved by a key, one place at a time, and removed by another.
            Row(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.CenterVertically) {
                if (index > 0) Text(stringResource(R.string.route_hop_move_up), color = Palette.accent, fontSize = 13.sp,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { on.move(hop.id, true) }.padding(vertical = 6.dp).testTag("hop-up"))
                if (index < ui.route.lastIndex) Text(stringResource(R.string.route_hop_move_down), color = Palette.accent, fontSize = 13.sp,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { on.move(hop.id, false) }.padding(vertical = 6.dp).testTag("hop-down"))
                Text(stringResource(R.string.route_hop_remove), color = Palette.red, fontSize = 13.sp,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { on.remove(hop.id) }.padding(vertical = 6.dp).testTag("hop-remove"))
            }
        }
    }
}

@Composable
private fun Confirm(ui: AddComputerUi, onTrust: () -> Unit, onBackToForm: () -> Unit) {
    Text(stringResource(R.string.add_confirm_title), color = Palette.primary, fontSize = 18.sp, fontWeight = FontWeight.Medium)
    Text(stringResource(R.string.add_confirm_why, "${ui.host.trim()}:${ui.portNumber}"), color = Palette.secondary, fontSize = 14.sp, lineHeight = 21.sp)
    Text(ui.fingerprint, color = Palette.primary, fontFamily = FontFamily.Monospace, fontSize = 15.sp, lineHeight = 22.sp,
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Palette.surface).padding(14.dp).testTag("add-fingerprint"))
    Text(ui.hostKey.substringBefore(' '), color = Palette.secondary, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
    Text(stringResource(R.string.add_confirm_how), color = Palette.secondary, fontSize = 12.sp, lineHeight = 17.sp, fontFamily = FontFamily.Monospace)
    if (ui.step == AddComputerUi.Step.LoggingIn) {
        Text(stringResource(R.string.add_logging_in), color = Palette.accent, fontSize = 14.sp, modifier = Modifier.testTag("add-logging-in"))
    } else {
        Action(stringResource(R.string.add_trust), "add-trust", onClick = onTrust)
        Text(stringResource(R.string.add_cancel), color = Palette.secondary, fontSize = 15.sp,
            modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClick = onBackToForm).padding(vertical = 8.dp))
    }
}

@Composable
private fun Field(
    label: String?, value: String, tag: String, hint: String = "", note: String = "", lines: Int = 1, mono: Boolean = false,
    keyboard: KeyboardType = KeyboardType.Ascii, hidden: Boolean = false, onChange: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (label != null) Text(label, color = Palette.secondary, fontSize = 13.sp)
        Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Palette.surface).border(1.dp, Palette.hairline, RoundedCornerShape(12.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp)) {
            if (value.isEmpty() && hint.isNotEmpty()) Text(hint, color = Palette.secondary, fontSize = if (mono) 13.sp else 16.sp, lineHeight = if (mono) 18.sp else 22.sp)
            BasicTextField(value, onChange, singleLine = lines == 1, minLines = lines,
                textStyle = TextStyle(color = Palette.primary, fontSize = if (mono) 13.sp else 16.sp, lineHeight = if (mono) 18.sp else 22.sp,
                    fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default),
                cursorBrush = SolidColor(Palette.accent),
                keyboardOptions = KeyboardOptions(keyboardType = keyboard, autoCorrectEnabled = false, capitalization = KeyboardCapitalization.None),
                visualTransformation = if (hidden) PasswordVisualTransformation() else VisualTransformation.None,
                modifier = Modifier.fillMaxWidth().heightIn(max = 160.dp).testTag(tag))
        }
        if (note.isNotEmpty()) Text(note, color = Palette.secondary, fontSize = 12.sp, lineHeight = 17.sp)
    }
}

@Composable
private fun Tab(label: String, chosen: Boolean, tag: String, onClick: () -> Unit) {
    Text(label, color = if (chosen) Palette.primary else Palette.secondary, fontSize = 13.sp, fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Normal,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(if (chosen) Palette.surface2 else Color.Transparent)
            .clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp).testTag(tag))
}

@Composable
private fun Action(label: String, tag: String, onClick: () -> Unit) {
    Prominent(label, tag, onClick)
}
