package app.pervio.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pervio.R
import app.pervio.core.chat.ProviderInfo
import app.pervio.core.chat.ProviderPreset
import app.pervio.core.chat.ProviderUrlShape
import app.pervio.core.chat.Providers
import app.pervio.core.chat.supportsProviders
import app.pervio.core.sessions.AgentBackend

/** What a page does about a computer's providers and sign-ins, and what is known of them. */
class ProviderActions(
    val ui: ProvidersUi = ProvidersUi(),
    /** Add a provider or change one of ours; the second part runs once the computer has it. */
    val save: (payload: String, onSaved: () -> Unit) -> Unit = { _, _ -> },
    val refresh: (name: String) -> Unit = {},
    val remove: (name: String) -> Unit = {},
    val refreshRoster: () -> Unit = {},
    val clearFormError: () -> Unit = {},
    val claudeToken: (String) -> Unit = {},
    val cursorKey: (String) -> Unit = {},
    val cursorLogin: () -> Unit = {},
)

@Composable
private fun Group(title: String?, tag: String = "", rows: @Composable ColumnScope.() -> Unit) {
    if (title != null) Text(title, color = Palette.secondary, fontSize = 13.sp, modifier = Modifier.padding(start = 14.dp, top = 18.dp, bottom = 6.dp))
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Palette.surface).then(if (tag.isEmpty()) Modifier else Modifier.testTag(tag)), content = rows)
}

@Composable
private fun Small(text: String, color: Color = Palette.secondary, tag: String = "") =
    Text(text, color = color, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 6.dp).then(if (tag.isEmpty()) Modifier else Modifier.testTag(tag)))

@Composable
private fun Line() = Box(Modifier.fillMaxWidth().padding(start = 14.dp).height(1.dp).background(Palette.hairline))

@Composable
private fun Input(value: String, hint: String, tag: String, enabled: Boolean = true, hidden: Boolean = false, keyboard: KeyboardType = KeyboardType.Ascii, onChange: (String) -> Unit) {
    Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp)) {
        if (value.isEmpty()) Text(hint, color = Palette.tertiary, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        BasicTextField(value, onChange, singleLine = true, enabled = enabled,
            textStyle = TextStyle(color = if (enabled) Palette.primary else Palette.secondary, fontSize = 15.sp), cursorBrush = SolidColor(Palette.accent),
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, capitalization = KeyboardCapitalization.None, keyboardType = if (hidden) KeyboardType.Password else keyboard),
            visualTransformation = if (hidden) PasswordVisualTransformation() else VisualTransformation.None,
            modifier = Modifier.fillMaxWidth().testTag(tag))
    }
}

/** A row that says what is chosen and opens onto the choices. */
@Composable
private fun <T> PickRow(label: String, shown: String, choices: List<Pair<T, String>>, tag: String, onPick: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Row(Modifier.fillMaxWidth().clickable { open = true }.padding(horizontal = 14.dp, vertical = 12.dp).testTag(tag), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(label, color = Palette.primary, fontSize = 15.sp, modifier = Modifier.weight(1f))
            Text(shown, color = Palette.accent, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            Icon(Glyph.chevronDown, contentDescription = null, tint = Palette.accent, modifier = Modifier.size(11.dp))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            choices.forEachIndexed { i, (value, text) ->
                DropdownMenuItem(text = { Text(text, color = Palette.primary) }, modifier = Modifier.testTag("$tag-$i"), onClick = { open = false; onPick(value) })
            }
        }
    }
}

@Composable
private fun Segments(choices: List<Pair<String, String>>, chosen: String, tag: String, onPick: (String) -> Unit) {
    Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp).clip(RoundedCornerShape(50)).background(Palette.bg)) {
        for ((value, label) in choices) Text(label, color = if (value == chosen) Palette.primary else Palette.secondary, fontSize = 13.sp,
            fontWeight = if (value == chosen) FontWeight.SemiBold else FontWeight.Normal,
            modifier = Modifier.clip(RoundedCornerShape(50)).background(if (value == chosen) Palette.surface2 else Color.Transparent).clickable { onPick(value) }
                .padding(horizontal = 16.dp, vertical = 8.dp).testTag("$tag-$value"))
    }
}

/**
 * One provider, typed once (the iOS app's ProviderAddSheet). The key goes
 * straight to the computer; the field is gone with the page and nothing of it
 * is kept on the phone. With [editing] the same form opens filled in: the
 * name is fixed (it is the file's name on the computer), the key may stay
 * empty (the stored one is kept), the rest is written back.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ProviderFormSheet(on: ProviderActions, editing: ProviderInfo?, startAgent: AgentBackend, onSaved: (name: String) -> Unit, onClose: () -> Unit) {
    val presets = on.ui.engines?.presets ?: emptyList()
    var engine by rememberSaveable { mutableStateOf(editing?.agent ?: if (startAgent.supportsProviders) startAgent else AgentBackend.Claude) }
    var presetId by rememberSaveable { mutableStateOf(editing?.preset.orEmpty()) }
    var regionId by rememberSaveable { mutableStateOf(editing?.region.orEmpty()) }
    var name by rememberSaveable { mutableStateOf(editing?.name.orEmpty()) }
    var label by rememberSaveable { mutableStateOf(editing?.label.orEmpty()) }
    var baseUrl by rememberSaveable { mutableStateOf(editing?.baseUrl.orEmpty()) }
    // Not saveable on purpose: a key is never written anywhere on the phone, a saved page's state included.
    var apiKey by remember { mutableStateOf("") }
    var models by rememberSaveable { mutableStateOf(editing?.models?.joinToString(", ").orEmpty()) }
    var defaultModel by rememberSaveable { mutableStateOf(editing?.defaultModel.orEmpty()) }
    var wireApi by rememberSaveable { mutableStateOf(editing?.wireApi?.ifEmpty { null } ?: "chat") }

    val preset = presets.firstOrNull { it.id == presetId }
    val regionMissing = preset?.needsRegion == true && regionId.isEmpty()
    // A new provider needs a key; a change may leave it empty to keep the one the computer has.
    val keyOk = apiKey.isNotEmpty() || editing?.hasKey == true
    val ready = name.isNotBlank() && baseUrl.trim().startsWith("http") && keyOk && !regionMissing && !on.ui.busy

    /** Fill in what the vendor's table knows. */
    fun apply(p: ProviderPreset?, toRegion: String = regionId) {
        if (p == null) return
        if (name.isEmpty() || presets.any { it.id == name }) name = p.id
        label = p.label
        models = p.models.joinToString(", ")
        defaultModel = p.defaultModel
        wireApi = p.wireApi ?: "chat"
        regionId = when { p.regions.size == 1 -> p.regions[0].id; p.regions.any { it.id == toRegion } -> toRegion; else -> "" }
        baseUrl = p.url(engine, regionId).orEmpty()
    }

    // The agent and the address do not suit each other. Said, never corrected: what was typed is the person's.
    val urlHint: String? = ProviderUrlShape.guess(baseUrl)?.let { shape ->
        val text = when {
            engine == AgentBackend.Claude && shape == ProviderUrlShape.OpenAi -> stringResource(R.string.provider_url_looks_openai)
            engine == AgentBackend.Codex && shape == ProviderUrlShape.Anthropic -> stringResource(R.string.provider_url_looks_anthropic)
            else -> return@let null
        }
        val theirs = preset?.url(engine, regionId).orEmpty()
        if (theirs.isNotEmpty() && !theirs.equals(baseUrl.trim(), ignoreCase = true)) text + " " + stringResource(R.string.provider_url_vendor_has, theirs) else text
    }

    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Palette.bg) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 28.dp).testTag("provider-form")) {
            Box(Modifier.fillMaxWidth().padding(bottom = 6.dp), contentAlignment = Alignment.Center) {
                Text(if (editing == null) "Add provider" else stringResource(R.string.provider_edit_title), color = Palette.primary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.cancel), color = Palette.accent, fontSize = 16.sp,
                    modifier = Modifier.align(Alignment.CenterStart).clip(RoundedCornerShape(8.dp)).clickable(onClick = onClose).padding(8.dp).testTag("provider-cancel"))
                Text(stringResource(if (on.ui.busy) R.string.credential_saving else R.string.credential_save), color = Palette.accent, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.align(Alignment.CenterEnd).alpha(if (ready) 1f else 0.4f).clip(RoundedCornerShape(8.dp)).then(if (ready) Modifier.clickable {
                        val saved = name.trim().lowercase()
                        on.save(Providers.payload(saved, engine, label, baseUrl, apiKey, models, defaultModel, wireApi, preset, regionId)) { apiKey = ""; onSaved(saved) }
                    } else Modifier).padding(8.dp).testTag("provider-save"))
            }

            Group(null) {
                PickRow(stringResource(R.string.provider_vendor), preset?.label ?: stringResource(R.string.provider_custom),
                    listOf<Pair<String, String>>("" to stringResource(R.string.provider_custom)) + presets.map { it.id to it.label }, "provider-vendor") { id ->
                    presetId = id
                    apply(presets.firstOrNull { it.id == id })
                }
                if (preset != null && preset.needsRegion) {
                    Line()
                    PickRow(stringResource(R.string.provider_region), preset.regions.firstOrNull { it.id == regionId }?.label ?: stringResource(R.string.provider_region_pick),
                        preset.regions.map { it.id to it.label }, "provider-region") { id -> regionId = id; baseUrl = preset.url(engine, id).orEmpty() }
                }
                if (presets.isEmpty()) {
                    Line()
                    Text(stringResource(R.string.provider_presets_missing, on.ui.engines?.probeError?.takeIf { it.isNotEmpty() }?.let { " ($it)" }.orEmpty()), color = Palette.orange, fontSize = 12.sp,
                        lineHeight = 17.sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp).testTag("provider-presets-missing"))
                    Line()
                    Text(stringResource(R.string.refresh_now), color = Palette.accent, fontSize = 15.sp,
                        modifier = Modifier.fillMaxWidth().clickable(onClick = on.refreshRoster).padding(horizontal = 14.dp, vertical = 12.dp).testTag("provider-presets-refresh"))
                }
            }
            if (preset != null && preset.needsRegion) Small(stringResource(R.string.provider_region_hint))
            preset?.note?.takeIf { it.isNotEmpty() }?.let { Small(it) }
            preset?.docs?.takeIf { it.isNotEmpty() }?.let { Small(it, Palette.tertiary) }
            Small(stringResource(R.string.provider_preset_hint))

            Group("Engine") {
                Segments(AgentBackend.entries.filter { it.supportsProviders }.map { it.name to it.label() }, engine.name, "provider-engine") { picked ->
                    engine = AgentBackend.valueOf(picked)
                    if (preset != null) { baseUrl = preset.url(engine, regionId).orEmpty(); wireApi = preset.wireApi ?: "chat" }
                }
            }

            Group("Provider") {
                Input(name, "name (short, e.g. glm)", "provider-name", enabled = editing == null) { name = it }
                Line()
                Input(label, "label shown in menus (e.g. 智谱 GLM)", "provider-label", keyboard = KeyboardType.Text) { label = it }
                Line()
                Input(baseUrl, if (engine == AgentBackend.Claude) "base URL (…/api/anthropic)" else "base URL (…/v1)", "provider-url", keyboard = KeyboardType.Uri) { baseUrl = it; on.clearFormError() }
                if (urlHint != null) Text("⚠ $urlHint", color = Palette.orange, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(horizontal = 14.dp).padding(bottom = 10.dp).testTag("provider-url-hint"))
                Line()
                Input(apiKey, if (editing?.hasKey == true) stringResource(R.string.provider_key_keep) else "API key", "provider-key", hidden = true) { apiKey = it }
            }
            if (editing != null) Small(stringResource(R.string.provider_name_fixed))

            Group("Models") {
                Input(models, "model names, comma-separated", "provider-models") { models = it }
                Line()
                Input(defaultModel, "default model (empty = the first)", "provider-default-model") { defaultModel = it }
                if (engine == AgentBackend.Codex) {
                    Line()
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Wire API", color = Palette.primary, fontSize = 15.sp, modifier = Modifier.padding(start = 14.dp).weight(1f))
                        Segments(listOf("chat" to "chat", "responses" to "responses"), wireApi, "provider-wire") { wireApi = it }
                    }
                }
            }
            Small(if (engine == AgentBackend.Claude) "Claude Code will run with ANTHROPIC_BASE_URL and ANTHROPIC_AUTH_TOKEN set to these — the way GLM, Kimi and MiniMax document it."
            else "Codex will run with a model_providers override pointing here; most OpenAI-compatible endpoints use the chat wire API.")
            on.ui.formError?.let { Small(it, Palette.orange, "provider-error") }
        }
    }
}

/**
 * A computer's providers (the iOS app's ProviderSection): each a row, ours
 * opened by a tap to change them and held down to refresh their model names
 * or delete them; ones found in the agent's own settings are shown and left
 * alone. [onForm] opens the form: with a provider to change it, with null to add one.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ProvidersSection(on: ProviderActions, onForm: (ProviderInfo?) -> Unit) {
    val providers = on.ui.engines?.providers ?: emptyList()
    Group("Providers (keys live on the computer)", "providers-section") {
        if (providers.isEmpty()) Text("None yet. A provider is a third-party endpoint for Claude Code or Codex (GLM, Kimi, MiniMax, DeepSeek…): a base URL, its API key and its model names. Accounts (Claude / Codex / Cursor logins) stay where their CLIs keep them.",
            color = Palette.secondary, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(14.dp).testTag("providers-none"))
        providers.forEachIndexed { i, p ->
            if (i > 0) Line()
            var menu by remember(p.name) { mutableStateOf(false) }
            Row(Modifier.fillMaxWidth().combinedClickable(onClick = { if (p.isOurs) onForm(p) }, onLongClick = { if (p.isOurs) menu = true })
                .padding(horizontal = 14.dp, vertical = 10.dp).semantics(mergeDescendants = true) {}.testTag("provider-row"),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                // The agent's mark with the maker's over its edge, as on the iOS app's row.
                Row(horizontalArrangement = Arrangement.spacedBy((-4).dp), verticalAlignment = Alignment.CenterVertically) {
                    AgentMark(p.agent, 18.dp)
                    VendorMark(p.preset, p.label.ifEmpty { p.name }, 16.dp, Modifier.testTag("provider-mark"))
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(p.label.ifEmpty { p.name }, color = Palette.primary, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        if (!p.hasKey) Text("· no key", color = Palette.orange, fontSize = 12.sp)
                        if (!p.isOurs) Text(if (p.source == "claude-settings") "settings.json" else "config.toml", color = Palette.tertiary, fontSize = 11.sp)
                    }
                    Text(p.baseUrl + if (p.defaultModel.isEmpty()) "" else " · " + p.defaultModel, color = Palette.secondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (p.isOurs && p.modelsSource != null && p.modelsSource != "manual") Text(
                        stringResource(if (p.modelsSource == "live") R.string.provider_models_live else R.string.provider_models_preset),
                        color = if (p.modelsSource == "live") Palette.green else Palette.orange, fontSize = 11.sp)
                }
                if (p.isOurs) Icon(Glyph.chevronRight, contentDescription = null, tint = Palette.tertiary, modifier = Modifier.size(12.dp))
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.provider_edit_title), color = Palette.primary) }, modifier = Modifier.testTag("provider-edit"), onClick = { menu = false; onForm(p) })
                    DropdownMenuItem(text = { Text(stringResource(R.string.provider_refresh_models), color = Palette.primary) }, modifier = Modifier.testTag("provider-refresh"), onClick = { menu = false; on.refresh(p.name) })
                    DropdownMenuItem(text = { Text(stringResource(R.string.delete), color = Palette.red) }, modifier = Modifier.testTag("provider-delete"), onClick = { menu = false; on.remove(p.name) })
                }
            }
        }
        if (providers.isNotEmpty() || true) Line()
        Text(stringResource(R.string.provider_add), color = Palette.accent, fontSize = 15.sp,
            modifier = Modifier.fillMaxWidth().alpha(if (on.ui.busy) 0.4f else 1f).then(if (on.ui.busy) Modifier else Modifier.clickable { onForm(null) })
                .padding(horizontal = 14.dp, vertical = 12.dp).testTag("provider-add"))
    }
    if (providers.any { it.isOurs }) Small(stringResource(R.string.provider_row_hint))
    on.ui.note?.let { Small(it, Palette.orange, "providers-note") }
}

/**
 * The sign-ins the computer must hold for a login over SSH, which cannot
 * reach its keychain: `claude setup-token` for Claude, and for Cursor's agent
 * a sign-in through a link — or an API key instead. Typed once, sent once,
 * never kept on the phone.
 */
@Composable
internal fun CredentialSections(on: ProviderActions) {
    // Never saveable: what is typed here is a secret, and leaves the phone or is forgotten.
    var token by remember { mutableStateOf("") }
    Group(stringResource(R.string.claude_token_header), "claude-token-section") {
        Input(token, stringResource(R.string.claude_token_placeholder), "claude-token-field", hidden = true) { token = it }
        Line()
        SaveAndClear("claude-token", canSave = token.isNotEmpty() && !on.ui.busy, busy = on.ui.busy, onSave = { on.claudeToken(token); token = "" }, onClear = { on.claudeToken("") })
    }
    Small(stringResource(R.string.claude_token_note))
    on.ui.claudeNote?.let { OutcomeLine(it, "claude-token-note") }

    val engines = on.ui.engines
    var key by remember { mutableStateOf("") }
    var keyOpen by rememberSaveable { mutableStateOf(false) }
    Group(stringResource(R.string.cursor_section_header), "cursor-section") {
        val fileLogin = engines?.cursorLogin == true
        Text(stringResource(if (fileLogin) R.string.cursor_file_login else R.string.cursor_login_status), color = if (fileLogin) Palette.green else Palette.secondary, fontSize = 12.sp,
            lineHeight = 17.sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp).testTag("cursor-status"))
        Line()
        Text(stringResource(if (on.ui.cursorLoginBusy) R.string.cursor_login_waiting else R.string.cursor_login_button), color = Palette.accent, fontSize = 15.sp,
            modifier = Modifier.fillMaxWidth().alpha(if (on.ui.cursorLoginBusy) 0.5f else 1f).then(if (on.ui.cursorLoginBusy) Modifier else Modifier.clickable(onClick = on.cursorLogin))
                .padding(horizontal = 14.dp, vertical = 12.dp).testTag("cursor-login"))
        on.ui.cursorLoginError?.let { Text(stringResource(R.string.cursor_login_failed, it), color = Palette.orange, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(horizontal = 14.dp).padding(bottom = 10.dp).testTag("cursor-login-error")) }
        Line()
        Row(Modifier.fillMaxWidth().clickable { keyOpen = !keyOpen }.padding(horizontal = 14.dp, vertical = 12.dp).testTag("cursor-key-toggle"), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.cursor_key_alternative), color = Palette.primary, fontSize = 15.sp, modifier = Modifier.weight(1f))
            Icon(if (keyOpen) Glyph.chevronDown else Glyph.chevronRight, contentDescription = null, tint = Palette.tertiary, modifier = Modifier.size(12.dp))
        }
        if (keyOpen) {
            Line()
            Input(key, stringResource(R.string.cursor_key_placeholder), "cursor-key-field", hidden = true) { key = it }
            Line()
            SaveAndClear("cursor-key", canSave = key.isNotEmpty() && !on.ui.busy, busy = on.ui.busy, onSave = { on.cursorKey(key); key = "" }, onClear = { on.cursorKey("") })
        }
    }
    if (keyOpen) {
        Small(stringResource(R.string.cursor_key_note))
        engines?.let { Small(stringResource(if (it.cursorKey) R.string.cursor_key_on_file else R.string.cursor_key_not_on_file), if (it.cursorKey) Palette.green else Palette.secondary, "cursor-key-on-file") }
        on.ui.cursorNote?.let { OutcomeLine(it, "cursor-key-note") }
    }
}

@Composable
private fun SaveAndClear(tag: String, canSave: Boolean, busy: Boolean, onSave: () -> Unit, onClear: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(if (busy) R.string.credential_saving else R.string.credential_save), color = Palette.accent, fontSize = 15.sp,
            modifier = Modifier.alpha(if (canSave) 1f else 0.4f).clip(RoundedCornerShape(8.dp)).then(if (canSave) Modifier.clickable(onClick = onSave) else Modifier).padding(vertical = 12.dp).testTag("$tag-save"))
        Box(Modifier.weight(1f))
        Text(stringResource(R.string.credential_clear), color = Palette.red, fontSize = 15.sp,
            modifier = Modifier.alpha(if (busy) 0.4f else 1f).clip(RoundedCornerShape(8.dp)).then(if (busy) Modifier else Modifier.clickable(onClick = onClear)).padding(vertical = 12.dp).testTag("$tag-clear"))
    }
}

@Composable
private fun OutcomeLine(o: ProvidersUi.Outcome, tag: String) {
    val text = when {
        o.error != null -> o.error.ifEmpty { stringResource(R.string.credential_write_failed) }
        o.onFile == true -> stringResource(R.string.credential_saved)
        else -> stringResource(R.string.credential_cleared)
    }
    Small(text, if (o.error == null) Palette.green else Palette.orange, tag)
}
