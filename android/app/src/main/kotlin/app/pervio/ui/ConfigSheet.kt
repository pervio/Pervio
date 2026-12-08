package app.pervio.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pervio.R
import app.pervio.core.chat.AntigravityFamily
import app.pervio.core.chat.ModelMenu
import app.pervio.core.chat.ProviderInfo
import app.pervio.core.chat.supportsProviders
import app.pervio.core.sessions.AgentBackend

/** One way a turn may use its tools: the value the agent is given, and how the row reads. */
private data class Mode(val id: String, val title: String, val subtitle: String, val glyph: ImageVector, val dangerous: Boolean = false)

// The iOS app's own rows and words (RunMode.swift, ClaudeOptions.swift): the
// two apps set the same thing, so they say it the same way.
private val CLAUDE_MODES = listOf(
    Mode("auto", "Auto", "Picks the best permission mode for each task", Glyph.bolt),
    Mode("default", "Ask before edits", "Claude asks before each edit or command — approve or deny right on your phone.", Glyph.hand),
    Mode("acceptEdits", "Edit automatically", "Apply file edits without asking", Glyph.code),
    Mode("plan", "Plan", "Explore and present a plan before editing — read-only", Glyph.clipboard),
    Mode("bypassPermissions", "Bypass — yolo", "Run anything without asking · trusted servers only", Glyph.warning, dangerous = true),
)
private val CURSOR_MODES = listOf(
    Mode("plan", "Read-only (plan)", "Reads and proposes a plan — never edits (agent --mode plan)", Glyph.clipboard),
    Mode("acceptEdits", "Edit files, allowlisted commands", "Cursor's default: edits files; shell only from its allowlist, the rest is refused", Glyph.code),
    Mode("bypassPermissions", "Run everything — force", "Every command and edit, no questions (agent --force) · trusted servers only", Glyph.warning, dangerous = true),
)

// Antigravity's three (the iOS app's CursorRunMode.antigravity): held to a real agy 1.5.25 — on its own it
// writes inside the project and runs commands in its sandbox; what would need a person is refused, since
// nobody can be asked, and the turn ends there.
private val ANTIGRAVITY_MODES = listOf(
    Mode("plan", "Plan first", "Writes a plan for you to approve — changes nothing (agy --mode plan)", Glyph.clipboard),
    Mode("acceptEdits", "Work in the project, sandboxed", "Edits files in the project; commands run in Antigravity's sandbox. What would need your approval is refused and ends the turn", Glyph.code),
    Mode("bypassPermissions", "Run everything", "Every command and edit, no questions (agy --dangerously-skip-permissions) · trusted servers only", Glyph.warning, dangerous = true),
)

/** Codex's modes: a sandbox and who settles what reaches beyond it. Only the workspace sandbox ever asks. */
private data class CodexMode(val sandbox: String, val reviewer: String, val title: String, val subtitle: String, val glyph: ImageVector) {
    val id: String get() = if (reviewer == "user") "$sandbox+ask" else sandbox
    fun matches(c: ChatConfig) = sandbox == c.codexSandbox && (sandbox != "workspace-write" || (c.codexReviewer == "user") == (reviewer == "user"))
}
private val CODEX_MODES = listOf(
    CodexMode("danger-full-access", "auto", "Full access", "No sandbox, never asks — the Codex app's default", Glyph.bolt),
    CodexMode("workspace-write", "auto", "Approve for me", "Stays inside the project folder; Codex's own reviewer decides anything beyond it", Glyph.code),
    CodexMode("workspace-write", "user", "Ask for approval", "Stays inside the project folder; anything beyond it waits for your Allow/Deny here (Chat only)", Glyph.hand),
    CodexMode("read-only", "auto", "Read-only", "Read & plan only — can't edit files or run commands", Glyph.clipboard),
)

private fun AgentBackend.tagline(): String = when (this) {
    AgentBackend.Claude -> "claude -p · full model & effort control"
    AgentBackend.Codex -> "codex exec · server's default model"
    AgentBackend.Cursor -> "agent -p · your Cursor account's models"
    AgentBackend.Antigravity -> "agy -p · your Google account's models"
}

/**
 * "Conversation settings" — the iOS app's sheet of the same name
 * (ChatConfigView.swift): which agent, the model and reasoning level of the
 * next turn, and how freely it may use its tools. What is chosen here is kept
 * with the computer and used from the next turn on.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ConfigSheet(ui: ChatUi, menu: ModelMenu, on: ChatActions, memberMode: Boolean = false, onClose: () -> Unit) {
    val c = ui.config
    val providers = on.providers
    // The provider form, when it is up: null adds one, a provider changes it.
    var formUp by remember { mutableStateOf(false) }
    var formFor by remember { mutableStateOf<ProviderInfo?>(null) }
    if (formUp && providers != null) ProviderFormSheet(providers, formFor, ui.agent,
        onSaved = { name -> val isNew = formFor == null; formUp = false; on.providerSaved(name, isNew) }) { formUp = false }
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Palette.bg) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 28.dp).testTag("config-sheet")) {
            Box(Modifier.fillMaxWidth().padding(bottom = 6.dp), contentAlignment = Alignment.Center) {
                Text("Conversation settings", color = Palette.primary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.done), color = Palette.accent, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.align(Alignment.CenterEnd).clip(RoundedCornerShape(8.dp)).clickable(onClick = onClose).padding(8.dp).testTag("config-done"))
            }

            // A member of a group: its agent is the conversation's and cannot change; what is set here is how its next run is started.
            if (!memberMode) Section("Agent") {
                AgentBackend.entries.forEachIndexed { i, agent ->
                    if (i > 0) Hairline()
                    val dimmed = !ui.isNew && agent != ui.agent
                    Row(Modifier.fillMaxWidth().alpha(if (dimmed) 0.35f else 1f)
                        .then(if (ui.isNew) Modifier.clickable { on.agent(agent) } else Modifier).padding(horizontal = 14.dp, vertical = 10.dp)
                        .testTag("config-agent-${agent.name.lowercase()}"), verticalAlignment = Alignment.CenterVertically) {
                        AgentMark(agent, 28.dp)
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            Text(agent.label(), color = Palette.primary, fontSize = 16.sp)
                            Text(agent.tagline(), color = Palette.secondary, fontSize = 12.sp)
                        }
                        if (agent == ui.agent) Icon(if (ui.isNew) Glyph.check else Glyph.lock, contentDescription = null, tint = Palette.accent, modifier = Modifier.size(17.dp))
                    }
                }
            }
            if (!ui.isNew && !memberMode) Note("This conversation runs on ${ui.agent.label()}. Agents keep separate, incompatible histories, so you can't switch mid-conversation — start a New conversation to use a different agent.")

            // A third-party endpoint for this agent, from the computer's own list. Keys never leave the
            // computer; this only names one. It can be changed at any time, like the model.
            val active = ui.activeProvider
            if (ui.agent.supportsProviders && !memberMode) {
                Section("Provider") {
                    var open by remember { mutableStateOf(false) }
                    Box {
                        Row(Modifier.fillMaxWidth().clickable { open = true }.padding(horizontal = 14.dp, vertical = 12.dp).testTag("config-provider"), verticalAlignment = Alignment.CenterVertically) {
                            Text("Provider", color = Palette.primary, fontSize = 16.sp, modifier = Modifier.weight(1f))
                            Text(active?.let { it.label.ifEmpty { it.name } } ?: stringResource(R.string.provider_account_default), color = Palette.accent, fontSize = 15.sp, maxLines = 1)
                            Icon(Glyph.chevronDown, contentDescription = null, tint = Palette.accent, modifier = Modifier.padding(start = 6.dp).size(11.dp))
                        }
                        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                            DropdownMenuItem(text = { Text(stringResource(R.string.provider_account_default), color = Palette.primary) }, modifier = Modifier.testTag("config-provider-account"),
                                trailingIcon = { if (active == null) Icon(Glyph.check, contentDescription = null, tint = Palette.accent, modifier = Modifier.size(15.dp)) },
                                onClick = { open = false; on.provider("") })
                            for (p in ui.providers) {
                                val label = p.label.ifEmpty { p.name } + if (p.hasKey) "" else " · " + stringResource(R.string.provider_no_key)
                                DropdownMenuItem(text = { Text(label, color = Palette.primary) }, modifier = Modifier.testTag("config-provider-${p.name}"),
                                    trailingIcon = { if (p.name == active?.name) Icon(Glyph.check, contentDescription = null, tint = Palette.accent, modifier = Modifier.size(15.dp)) },
                                    onClick = { open = false; on.provider(p.name) })
                            }
                        }
                    }
                    if (active != null) {
                        Hairline()
                        Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            VendorMark(active.preset, active.label.ifEmpty { active.name }, 14.dp, Modifier.testTag("config-provider-mark"))
                            Text(active.baseUrl, color = Palette.secondary, fontSize = 12.sp, maxLines = 1, modifier = Modifier.testTag("config-provider-url"))
                        }
                    }
                    if (providers != null) {
                        if (active != null && active.isOurs) {
                            Hairline()
                            Text(stringResource(R.string.provider_edit), color = Palette.accent, fontSize = 15.sp,
                                modifier = Modifier.fillMaxWidth().clickable { formFor = active; formUp = true }.padding(horizontal = 14.dp, vertical = 12.dp).testTag("config-provider-edit"))
                        }
                        Hairline()
                        Text(stringResource(R.string.provider_add), color = Palette.accent, fontSize = 15.sp,
                            modifier = Modifier.fillMaxWidth().clickable { formFor = null; formUp = true }.padding(horizontal = 14.dp, vertical = 12.dp).testTag("config-provider-add"))
                    }
                }
                if (ui.providers.isEmpty()) Note(stringResource(R.string.provider_none_hint))
            }

            Section("Model") {
                // On a provider, the names are that provider's: the agent's own menu means nothing to it.
                val onProvider = active != null && active.models.isNotEmpty()
                val (hint, choices) = when {
                    onProvider -> "model" to active!!.models.map { it to it }
                    ui.agent == AgentBackend.Claude -> "model — alias or full version" to menu.claude.map { it.value to it.label }
                    ui.agent == AgentBackend.Codex -> "codex model — e.g. gpt-5.6-sol" to menu.codex.map { it.value to it.label }
                    // Antigravity: one line a model. A model agy lists at several efforts is ONE line here (its effort is the
                    // choice under it); picking it keeps the effort in use where the new model has it. A computer whose
                    // scripts do not group the rows (older ones) gets the flat list it always got.
                    ui.agent == AgentBackend.Antigravity && menu.antigravityFamilies.isNotEmpty() -> "antigravity model — empty = its default" to
                        (listOf("" to "Antigravity default (empty)") + menu.antigravityFamilies.map { it.pick(c.model, menu.antigravityFamilies) to it.name })
                    ui.agent == AgentBackend.Antigravity -> "antigravity model — empty = its default" to menu.antigravity.map { it.value to it.label }
                    else -> "cursor model — empty = auto" to menu.cursor.map { it.value to it.label }
                }
                Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp)) {
                    if (c.model.isEmpty()) Text(hint, color = Palette.secondary, fontSize = 16.sp)
                    BasicTextField(c.model, { on.model(it.trim()) }, singleLine = true,
                        textStyle = TextStyle(color = Palette.primary, fontSize = 16.sp), cursorBrush = SolidColor(Palette.accent),
                        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, capitalization = KeyboardCapitalization.None),
                        modifier = Modifier.fillMaxWidth().testTag("config-model"))
                }
                Hairline()
                var open by remember { mutableStateOf(false) }
                Box {
                    Text("Quick pick…", color = Palette.accent, fontSize = 15.sp,
                        modifier = Modifier.fillMaxWidth().clickable { open = true }.padding(horizontal = 14.dp, vertical = 12.dp).testTag("config-model-pick"))
                    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                        for ((value, label) in choices) {
                            DropdownMenuItem(text = { Text(label, color = Palette.primary, fontSize = 14.sp) }, modifier = Modifier.testTag("config-model-$value"),
                                trailingIcon = { if (value == c.model) Icon(Glyph.check, contentDescription = null, tint = Palette.accent, modifier = Modifier.size(15.dp)) },
                                onClick = { open = false; on.model(value) })
                        }
                    }
                }
            }
            if (active != null && active.models.isNotEmpty()) Note("Models ${active.label.ifEmpty { active.name }} offers (from its provider file on the computer).")
            else if (ui.agent == AgentBackend.Cursor && ui.cursorNeedsLogin) Text("⚠ " + stringResource(R.string.cursor_login_hint), color = Palette.orange, fontSize = 12.sp, lineHeight = 17.sp,
                modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 6.dp).testTag("config-cursor-login-hint"))
            if (active == null || active.models.isEmpty()) Note(when (ui.agent) {
                AgentBackend.Claude -> "The quick-pick list is the model table of the claude on your computer — every version it knows, newest first — so a new model appears once Claude Code there has updated. Pick a full version (e.g. claude-fable-5-2) to pin one exactly; an alias like \"opus\", \"sonnet\" or \"fable\" always means that family's newest. Fable draws from its own weekly quota."
                AgentBackend.Codex -> "Codex model slugs (gpt-5.x). Empty = the server's codex config default. Codex runs under the server's `codex login`."
                AgentBackend.Cursor -> "Cursor's own menu (your account's models; `agent models` on the computer). Empty = auto, Cursor picks. Effort is built into the model name."
                AgentBackend.Antigravity -> "Your Google account's models (`agy models` on the computer). Empty = Antigravity's own default."
            })

            // Antigravity's effort, the second of its two choices. With a model picked: the efforts THAT model has on
            // this account, and choosing one changes the model id asked for (to agy the effort is part of the id).
            // With none picked: any of agy's levels, sent as an effort alone — agy then runs its default model at it.
            // Nothing for a row of its own or an id typed by hand.
            if (ui.agent == AgentBackend.Antigravity && (active == null || active.models.isEmpty())) {
                val families = menu.antigravityFamilies
                val at = AntigravityFamily.locate(c.model, families)
                if (c.model.isEmpty()) {
                    Section("Effort (reasoning depth)") {
                        Choice("Default", c.effort.isEmpty(), "config-effort-default") { on.effort("") }
                        for (level in AntigravityFamily.LEVELS) {
                            Hairline()
                            Choice(ModelMenu.effortLabel(level), c.effort == level, "config-effort-$level") { on.effort(level) }
                        }
                    }
                    Note("No model is picked, so Antigravity runs its own default model — at this effort.")
                } else if (at != null && at.first.efforts.isNotEmpty()) {
                    Section("Effort (reasoning depth)") {
                        at.first.efforts.forEachIndexed { i, e ->
                            if (i > 0) Hairline()
                            Choice(ModelMenu.effortLabel(e.level), e.level == at.second, "config-effort-${e.level}") { on.model(e.id) }
                        }
                    }
                    Note("The efforts ${at.first.name} has on your account. To Antigravity the effort is part of the model's name, so this changes the model asked for (now ${c.model}).")
                }
            }

            if (ui.agent == AgentBackend.Claude || ui.agent == AgentBackend.Codex) {
                Section("Effort (reasoning depth)") {
                    val levels = if (ui.agent == AgentBackend.Codex) menu.codexEfforts(c.model) else menu.claudeEfforts
                    // A level set earlier that this model's table does not list stays visible, never silently swapped.
                    val shown = if (c.effort.isNotEmpty() && levels.none { it.value == c.effort })
                        levels + app.pervio.core.chat.EffortChoice(c.effort, ModelMenu.effortLabel(c.effort) + " (not in this model's table)") else levels
                    shown.forEachIndexed { i, level ->
                        if (i > 0) Hairline()
                        Choice(level.label, level.value == c.effort, "config-effort-${level.value.ifEmpty { "default" }}") { on.effort(level.value) }
                    }
                    if (ui.agent == AgentBackend.Codex && !memberMode) {
                        val tier = menu.codex.firstOrNull { it.value == c.model.ifEmpty { menu.codexDefaultModel } }?.fast
                        if (tier != null) {
                            Hairline()
                            val fast = c.codexServiceTier.ifEmpty { menu.codexServiceTier }.let { it.isNotEmpty() && it != "default" }
                            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(tier.name, color = Palette.primary, fontSize = 16.sp)
                                    Text(tier.description.ifEmpty { "Codex's faster service tier" }, color = Palette.secondary, fontSize = 12.sp)
                                }
                                Switch(fast, { on.codexFast(if (it) tier.id else null) }, modifier = Modifier.testTag("config-fast"),
                                    colors = SwitchDefaults.colors(checkedTrackColor = Palette.accent, checkedThumbColor = Palette.primary,
                                        uncheckedTrackColor = Palette.surface2, uncheckedThumbColor = Palette.midGray, uncheckedBorderColor = Palette.hairline))
                            }
                        }
                    }
                }
                Note(if (ui.agent == AgentBackend.Codex)
                    "The levels come from Codex's own model table on your computer, per model; \"Default\" is that model's own default. Pick Low for quick replies."
                else
                    "Higher effort = more thinking. xhigh/max for hard problems, low for quick replies. \"Ultracode\" runs xhigh PLUS multi-agent workflow orchestration — most thorough, but spawns many agents (much higher token cost). Use it for big, hard tasks.")
            }

            Section("Run mode (tool permissions)") {
                if (ui.agent == AgentBackend.Codex) {
                    // A member's run has nobody to ask, so the mode that waits for an answer is not among its choices.
                    (if (memberMode) CODEX_MODES.filter { it.reviewer != "user" } else CODEX_MODES).forEachIndexed { i, mode ->
                        if (i > 0) Hairline()
                        ModeRow(mode.glyph, mode.title, mode.subtitle, mode.sandbox == "danger-full-access", mode.matches(c), "config-codex-${mode.id}") { on.codexMode(mode.sandbox, mode.reviewer) }
                    }
                } else {
                    val modes = when (ui.agent) { AgentBackend.Cursor -> CURSOR_MODES; AgentBackend.Antigravity -> ANTIGRAVITY_MODES; else -> CLAUDE_MODES }
                    // Cursor and Antigravity have three levels; any other saved tier lands on the middle one.
                    val chosen = modes.firstOrNull { it.id == ui.permissionMode }?.id ?: if (ui.agent == AgentBackend.Claude) "auto" else "acceptEdits"
                    modes.forEachIndexed { i, mode ->
                        if (i > 0) Hairline()
                        ModeRow(mode.glyph, mode.title, mode.subtitle, mode.dangerous, mode.id == chosen, "config-perm-${mode.id}") { on.permissionMode(mode.id) }
                    }
                }
            }
            if (memberMode) Text(stringResource(R.string.group_member_settings_hint), color = Palette.secondary, fontSize = 12.sp, lineHeight = 17.sp,
                modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 10.dp).testTag("config-member-hint"))
            else when (ui.agent) {
                AgentBackend.Codex -> Note("Full access is the default, as in the Codex app. The two sandboxed modes keep Codex inside the project folder and differ in who settles anything beyond it: Codex's own reviewer, or you, here. In Run mode nobody can answer, so Ask never asks.")
                AgentBackend.Cursor -> Note("Cursor can't show approval prompts on the phone, so it never asks — pick the level above (agent --mode plan / default / --force).")
                AgentBackend.Antigravity -> Note("Antigravity can't ask the phone for approval. What would need it is refused, and the turn ends there — pick the level above (agy --mode plan / its default / --dangerously-skip-permissions).")
                AgentBackend.Claude -> Unit
            }
        }
    }
}

@Composable
private fun Section(title: String, rows: @Composable ColumnScope.() -> Unit) {
    Text(title, color = Palette.secondary, fontSize = 13.sp, modifier = Modifier.padding(start = 14.dp, top = 18.dp, bottom = 6.dp))
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Palette.surface), content = rows)
}

@Composable
private fun Note(text: String) {
    Text(text, color = Palette.secondary, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 6.dp))
}

@Composable
private fun Hairline() {
    Box(Modifier.fillMaxWidth().padding(start = 14.dp).height(1.dp).background(Palette.hairline))
}

@Composable
private fun Choice(label: String, chosen: Boolean, tag: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 12.dp).semantics(mergeDescendants = true) {}.testTag(tag),
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Palette.primary, fontSize = 16.sp, modifier = Modifier.weight(1f))
        if (chosen) Icon(Glyph.check, contentDescription = "chosen", tint = Palette.accent, modifier = Modifier.size(16.dp))
    }
}

@Composable
private fun ModeRow(glyph: ImageVector, title: String, subtitle: String, dangerous: Boolean, chosen: Boolean, tag: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp).semantics(mergeDescendants = true) {}.testTag(tag),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(glyph, contentDescription = null, tint = if (dangerous) Palette.orange else Palette.accent, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = Palette.primary, fontSize = 16.sp)
            Text(subtitle, color = Palette.secondary, fontSize = 12.sp, lineHeight = 16.sp)
        }
        if (chosen) Icon(Glyph.check, contentDescription = "chosen", tint = Palette.accent, modifier = Modifier.padding(start = 8.dp).size(16.dp))
    }
}
