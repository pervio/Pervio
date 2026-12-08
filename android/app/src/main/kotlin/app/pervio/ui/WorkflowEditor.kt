package app.pervio.ui

import android.app.Application
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimePickerDefaults
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.pervio.PervioApp
import app.pervio.R
import app.pervio.core.chat.AntigravityFamily
import app.pervio.core.chat.ModelMenu
import app.pervio.core.chat.TurnSettings
import app.pervio.core.sessions.AgentBackend
import app.pervio.core.workflow.DraftStep
import app.pervio.core.workflow.PublicationNotice
import app.pervio.core.workflow.PublicationTarget
import app.pervio.core.workflow.ScheduleFirstIssue
import app.pervio.core.workflow.WorkflowAction
import app.pervio.core.workflow.WorkflowDraft
import app.pervio.core.workflow.WorkflowGraph
import app.pervio.core.workflow.WorkflowRefused
import app.pervio.core.workflow.WorkflowShare
import app.pervio.core.workflow.WorkflowSpec
import app.pervio.core.workflow.WorkflowTemplates
import app.pervio.core.workflow.Workflows
import app.pervio.data.DeviceId
import app.pervio.data.ServerProfile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Calendar

// The workflow editor, laid out as the iOS app's is (WorkflowEditorView.swift):
// a stack of STAGES — the steps of a stage run side by side, the stages one
// after another — and a page for each step. Its words are that page's words.

data class EditorUi(
    val draft: WorkflowDraft = WorkflowDraft(),
    /** The agent a new step starts with: the computer's own. */
    val agent: AgentBackend = AgentBackend.Claude,
    /** "Run daily on the server": Save then also makes a daily schedule at [schedTime]. */
    val schedOn: Boolean = false,
    val schedTime: String = PublicationTarget.DEFAULT_DAILY_TIME,
    val saving: Boolean = false,
    /** A save that did not happen, in words. */
    val error: String? = null,
    /** When the schedule just made first runs: shown for a moment before the page closes. */
    val toast: String? = null,
    val saved: Boolean = false,
    /** A schedule was saved: the page closes by itself. */
    val done: Boolean = false,
)

class WorkflowEditorViewModel(app: Application) : AndroidViewModel(app) {
    private val link = (app as PervioApp).link
    private val deviceId = DeviceId.get(app)
    private var profile: ServerProfile? = null
    private var settings = TurnSettings()

    private val _ui = MutableStateFlow(EditorUi())
    val ui: StateFlow<EditorUi> = _ui

    /**
     * A new workflow, or [seed] opened for editing (a past run to run again, a
     * template). A template that is MEANT to be daily names a time
     * ([suggestedTime]): the page then opens with the schedule already on.
     */
    fun begin(profile: ServerProfile, seed: WorkflowSpec? = null, suggestedTime: String? = null) {
        this.profile = profile
        settings = profile.turnSettings(deviceId)
        val draft = if (seed != null) WorkflowDraft.from(seed, profile.projectDir) else WorkflowDraft.fresh(profile.projectDir, profile.backend)
        val time = suggestedTime?.takeIf(Workflows::isTime)
        _ui.value = EditorUi(draft = draft, agent = profile.backend, schedOn = time != null, schedTime = time ?: PublicationTarget.DEFAULT_DAILY_TIME)
    }

    fun edit(change: (WorkflowDraft) -> WorkflowDraft) = _ui.update { it.copy(draft = change(it.draft), error = null) }
    fun editStep(key: Long, change: (DraftStep) -> DraftStep) = edit { it.update(key, change) }
    fun setSchedule(on: Boolean) = _ui.update { it.copy(schedOn = on) }
    fun setScheduleTime(hhmm: String) { if (Workflows.isTime(hhmm)) _ui.update { it.copy(schedTime = hhmm) } }
    fun dismissSaved() = _ui.update { it.copy(saved = false) }
    fun dismissError() = _ui.update { it.copy(error = null) }

    /** The spec as it stands, when nothing stands in the way of running it. */
    fun built(): WorkflowSpec? = _ui.value.draft.takeIf { it.problem == null }?.build()

    /**
     * Save the draft as a template of the person's own in the computer's
     * library — and, with "Run daily" on, as a daily schedule too. A second
     * Save makes a second schedule and never changes the first: a template is
     * a pattern, and the Workflows page keeps the copies. Making a schedule
     * runs nothing; [firstIssue] words when it will first run, by the
     * COMPUTER's clock.
     */
    fun save(firstIssue: (today: Boolean, hhmm: String) -> String) {
        val profile = profile ?: return
        val state = _ui.value
        if (state.saving || state.draft.problem != null) return
        val spec = state.draft.build()
        _ui.update { it.copy(saving = true, error = null) }
        viewModelScope.launch {
            try {
                link.asked(profile, Workflows.templateSave(Workflows.templateFilename(spec.name), WorkflowTemplates.json(spec)))
                if (!state.schedOn) { _ui.update { it.copy(saving = false, saved = true) }; return@launch }
                Workflows.scheduleId(link.asked(profile, Workflows.scheduleAdd(settings, spec, spec.scheduleName, state.schedTime)))
                // The computer's clock decides "today" or "tomorrow"; if it will not say, the phone's is the only guess left.
                val now = runCatching { ScheduleFirstIssue.clock(link.run(profile, ScheduleFirstIssue.CLOCK_COMMAND)) }.getOrNull()
                    ?: Calendar.getInstance().let { it.get(Calendar.HOUR_OF_DAY) to it.get(Calendar.MINUTE) }
                // Saving stays on through the line: a second tap must not make a second schedule while it is shown.
                _ui.update { it.copy(toast = firstIssue(ScheduleFirstIssue.stillAheadToday(state.schedTime, now), state.schedTime)) }
                delay(1_600)
                _ui.update { it.copy(saving = false, toast = null, done = true) }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                Log.w("PervioEditor", "could not save", t)
                _ui.update { it.copy(saving = false, error = (t as? WorkflowRefused)?.message?.takeIf { m -> m.isNotEmpty() } ?: if (state.schedOn) "Couldn't save." else "Couldn't save the template.") }
            }
        }
    }
}

class EditorActions(
    val back: () -> Unit,
    val edit: ((WorkflowDraft) -> WorkflowDraft) -> Unit,
    val editStep: (Long, (DraftStep) -> DraftStep) -> Unit,
    val schedule: (Boolean) -> Unit,
    val scheduleTime: (String) -> Unit,
    /** Run it now, once: the run's page follows. */
    val run: () -> Unit,
    val save: () -> Unit,
    val dismissSaved: () -> Unit = {},
    val dismissError: () -> Unit = {},
)

@Composable
fun WorkflowEditorScreen(ui: EditorUi, on: EditorActions, menu: ModelMenu = ModelMenu()) {
    var stepKey by rememberSaveable { mutableStateOf<Long?>(null) }
    val draft = ui.draft
    val editing = stepKey?.let(draft::step)
    // A schedule saved: the line that says when it first runs has been shown, and the page closes.
    LaunchedEffect(ui.done) { if (ui.done) on.back() }
    if (editing != null) {
        BackHandler { stepKey = null }
        StepEditor(editing, draft.refsBefore(draft.stageIndexOf(editing.key)), menu, { change -> on.editStep(editing.key, change) }) { stepKey = null }
        return
    }
    val problem = draft.problem
    val clipboard = LocalClipboardManager.current
    Column(Modifier.fillMaxSize().background(Palette.bg).safeDrawingPadding().imePadding().testTag("editor-page")) {
        PageBar("New workflow", "editor-back", on.back) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                var more by remember { mutableStateOf(false) }
                Box {
                    Box(Modifier.size(36.dp, 44.dp).clip(CircleShape).clickable { more = true }.semantics { contentDescription = "More" }.testTag("wf-more"), contentAlignment = Alignment.Center) {
                        Icon(Glyph.ellipsisCircle, contentDescription = null, tint = Palette.accent, modifier = Modifier.size(22.dp))
                    }
                    DropdownMenu(expanded = more, onDismissRequest = { more = false }) {
                        // The form another phone's market takes in: the whole wrapper, its folder made the home folder.
                        DropdownMenuItem(text = { Text("Copy spec JSON (backup / share)", color = Palette.primary) }, modifier = Modifier.testTag("wf-copy"),
                            leadingIcon = { Icon(Glyph.clipboard, contentDescription = null, tint = Palette.secondary, modifier = Modifier.size(18.dp)) },
                            onClick = { more = false; clipboard.setText(AnnotatedString(WorkflowShare.exportJson(draft.build()))) })
                        HorizontalDivider(color = Palette.hairline)
                        Text(stringResource(R.string.wf_template_menu_hint), color = Palette.secondary, fontSize = 12.sp, lineHeight = 17.sp,
                            modifier = Modifier.widthIn(max = 260.dp).padding(horizontal = 14.dp, vertical = 8.dp))
                    }
                }
                // Run and Save side by side whatever the schedule switch says: Run is always the test.
                BarWord("Run", enabled = problem == null, tag = "wf-run", onClick = on.run)
                BarWord(if (ui.saving) "Saving…" else "Save", enabled = problem == null && !ui.saving, tag = "wf-save", onClick = on.save)
            }
        }
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 28.dp)) {
            Header("Workflow")
            Card {
                Field(draft.name, "Name (optional)", "wf-name") { v -> on.edit { it.copy(name = v) } }
                Divider()
                Field(draft.dir, "Working directory", "wf-dir") { v -> on.edit { it.copy(dir = v) } }
            }

            Header("Interactions")
            Card {
                Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val actions = draft.actions.orEmpty()
                    if (actions.isEmpty()) Text("No actions — add via Build-with-Claude", color = Palette.secondary, fontSize = 12.sp)
                    else {
                        for (a in actions) ActionRow(a)
                        Text("Actions are edited in the template JSON or via the Build-with-Claude chat.", color = Palette.secondary, fontSize = 12.sp, lineHeight = 17.sp)
                    }
                    // Not edited here any more, and never dropped: what the spec said about how its report is shown goes along as it was.
                    if (draft.legacyDisplay != null) Text("Legacy display hints carried along", color = Palette.secondary, fontSize = 12.sp, modifier = Modifier.testTag("wf-legacy-display"))
                }
            }
            Footer("Menus on matching report text; they ride along the spec. Folding lives in the report content (<details>); a home card comes from a step's Publish toggle.")

            Header("Schedule")
            Card {
                Toggle("Run daily on the server", ui.schedOn, "wf-daily", on.schedule)
                if (ui.schedOn) { Divider(); TimeRow(ui.schedTime, draft.name.trim(), on.scheduleTime) }
            }
            Footer(if (ui.schedOn) "The server fires this by itself every day at the chosen time (its own clock, survives reboots) — your phone doesn't need to be on. Runs appear under Workflows; the last 7 are kept, older ones are cleaned up. Tap Save above to store it."
                else "Off = run once now. On = save it as a daily job the server runs unattended — e.g. a paper digest ready when you wake up.")
            ui.error?.let { Card { Warning(it, Palette.red, "wf-save-error") } }

            val nodes = draft.graphNodes
            if (nodes.size > 1) {
                Header("Shape")
                Card { WorkflowGraphView(nodes, Modifier.fillMaxWidth().padding(8.dp), scrolls = false) }
            }

            draft.stages.forEachIndexed { index, stage ->
                val order = if (index == 0) "runs first" else "after stage $index"
                Row(Modifier.fillMaxWidth().padding(start = 26.dp, end = 26.dp, top = 18.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("STAGE ${index + 1}", color = Palette.secondary, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    Text(if (stage.steps.size > 1) "${stage.steps.size} parallel · $order" else order, color = Palette.secondary, fontSize = 12.sp, modifier = Modifier.testTag("wf-stage-hint"))
                }
                Card {
                    for (s in stage.steps) {
                        StepRow(s, onOpen = { stepKey = s.key }, onDelete = { on.edit { it.removeStep(s.key) } })
                        Divider()
                    }
                    Row(Modifier.fillMaxWidth().clickable { on.edit { it.addStep(stage.key, ui.agent) } }.padding(horizontal = 14.dp, vertical = 12.dp).testTag("wf-add-step"),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(Glyph.plus, contentDescription = null, tint = Palette.accent, modifier = Modifier.size(18.dp))
                        Text("Add parallel step", color = Palette.accent, fontSize = 16.sp)
                    }
                }
                if (stage.steps.size > 1) Footer("These ${stage.steps.size} steps run in parallel.")
            }

            Spacer(Modifier.height(18.dp))
            Card {
                Row(Modifier.fillMaxWidth().clickable { on.edit { it.addStage(ui.agent) } }.padding(horizontal = 14.dp, vertical = 12.dp).testTag("wf-add-stage"),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(Glyph.chevronDown, contentDescription = null, tint = Palette.accent, modifier = Modifier.size(18.dp))
                    Text("Add stage (runs after)", color = Palette.accent, fontSize = 16.sp)
                }
            }
            Footer("Steps in the same stage run in parallel; each stage runs after the one above. Use {{id.output}} in a prompt to pull in an earlier step's result.")

            // Does this workflow print a home card? Said here, under the steps it is about — not left to be found inside one of them.
            val notice = draft.publicationNotice
            Spacer(Modifier.height(18.dp))
            if (notice != null) PublicationNoticeCard(notice) else {
                Card {
                    Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp).testTag("wf-publish-off"), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Glyph.doc, contentDescription = null, tint = Palette.secondary, modifier = Modifier.size(14.dp))
                        Text(stringResource(R.string.wf_publish_off_label), color = Palette.secondary, fontSize = 12.sp, lineHeight = 17.sp)
                    }
                }
                Footer(stringResource(R.string.wf_publish_off_footer, PublicationTarget.ROOT))
            }
            if (problem != null) { Spacer(Modifier.height(18.dp)); Card { Warning(problem, Palette.orange, "wf-problem") } }
        }
    }
    ActionFeedback(ui.toast, null) {}
    if (ui.saved) AlertDialog(onDismissRequest = on.dismissSaved, containerColor = Palette.surface,
        text = { Text(stringResource(R.string.wf_template_saved), color = Palette.primary, fontSize = 15.sp, lineHeight = 21.sp, modifier = Modifier.testTag("wf-saved")) },
        confirmButton = { DialogWord("OK", Palette.accent, "wf-saved-ok", bold = true, onClick = on.dismissSaved) })
}

@Composable
private fun BarWord(label: String, enabled: Boolean, tag: String, onClick: () -> Unit) {
    Text(label, color = Palette.accent, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.alpha(if (enabled) 1f else 0.35f).clip(RoundedCornerShape(8.dp)).clickable(enabled = enabled, onClick = onClick).padding(horizontal = 8.dp, vertical = 8.dp).testTag(tag))
}

@Composable
private fun Header(text: String, trailing: @Composable (() -> Unit)? = null) {
    Row(Modifier.padding(start = 26.dp, end = 26.dp, top = 18.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(text.uppercase(), color = Palette.secondary, fontSize = 13.sp)
        trailing?.invoke()
    }
}

@Composable
private fun Footer(text: String) = Text(text, color = Palette.secondary, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(start = 26.dp, end = 26.dp, top = 6.dp))

@Composable
private fun Card(ground: Color = Palette.surface, content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.padding(horizontal = 12.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(ground), content = content)

@Composable
private fun Divider() = Box(Modifier.fillMaxWidth().padding(start = 14.dp).height(1.dp).background(Palette.hairline))

@Composable
private fun Field(value: String, hint: String, tag: String, lines: Int = 1, mono: Boolean = false, number: Boolean = false, onChange: (String) -> Unit) {
    Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp)) {
        if (value.isEmpty()) Text(hint, color = Palette.tertiary, fontSize = 16.sp, maxLines = lines, overflow = TextOverflow.Ellipsis)
        BasicTextField(value, onChange, singleLine = lines == 1, minLines = lines,
            textStyle = TextStyle(color = Palette.primary, fontSize = 16.sp, lineHeight = 22.sp, fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default),
            keyboardOptions = if (number) KeyboardOptions(keyboardType = KeyboardType.Number) else KeyboardOptions.Default,
            cursorBrush = SolidColor(Palette.accent), modifier = Modifier.fillMaxWidth().testTag(tag))
    }
}

@Composable
private fun Toggle(label: String, on: Boolean, tag: String, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 10.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Palette.primary, fontSize = 16.sp, modifier = Modifier.weight(1f))
        Switch(on, onChange, modifier = Modifier.testTag(tag), colors = SwitchDefaults.colors(checkedTrackColor = Palette.green, checkedThumbColor = Palette.primary,
            uncheckedTrackColor = Palette.surface2, uncheckedThumbColor = Palette.midGray, uncheckedBorderColor = Palette.hairline))
    }
}

@Composable
private fun Warning(text: String, color: Color, tag: String) {
    Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(Glyph.warning, contentDescription = null, tint = color, modifier = Modifier.padding(top = 2.dp).size(13.dp))
        Text(text, color = color, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.testTag(tag))
    }
}

/**
 * The daily time, as the iOS page has it: a row that SHOWS the time, which
 * opens to set it. (Set in the row itself, the input took the keyboard every
 * time a workflow with a schedule was opened — seen in a picture of the page.)
 */
@Composable
private fun TimeRow(hhmm: String, name: String, onChange: (String) -> Unit) {
    var setting by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().clickable { setting = true }.padding(horizontal = 14.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("At", color = Palette.primary, fontSize = 16.sp, modifier = Modifier.weight(1f))
        Text(hhmm, color = Palette.primary, fontSize = 16.sp, modifier = Modifier.clip(RoundedCornerShape(7.dp)).background(Palette.surface2).padding(horizontal = 11.dp, vertical = 6.dp).testTag("wf-daily-time"))
    }
    if (setting) TimeSheet(hhmm, name, "", onSave = { onChange(it); setting = false }) { setting = false }
}

/** One of a report's buttons, to be read: what it catches, how many words it offers, what it runs. */
@Composable
private fun ActionRow(a: WorkflowAction) {
    Row(Modifier.testTag("wf-action"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(a.match, color = Palette.primary, fontSize = 12.sp, fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Text("${a.menu.size} items", color = Palette.accent, fontSize = 11.sp)
        Text(a.run, color = Palette.secondary, fontSize = 11.sp, fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.MiddleEllipsis, modifier = Modifier.widthIn(max = 130.dp))
    }
}

@Composable
private fun StepRow(s: DraftStep, onOpen: () -> Unit, onDelete: () -> Unit) {
    val preview = if (s.isShell && s.command.isNotBlank()) "$ " + s.command.trim().lineSequence().first()
        else s.prompt.lineSequence().firstOrNull()?.trim()?.takeIf { it.isNotEmpty() } ?: "No prompt yet"
    Row(Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp).testTag("wf-step"), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (s.isShell) Icon(Glyph.terminal, contentDescription = "shell", tint = Palette.secondary, modifier = Modifier.size(22.dp)) else AgentMark(s.backend, 22.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(s.stepId.ifEmpty { "untitled step" }, color = Palette.primary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (s.fanoutOver.isNotBlank()) Icon(Glyph.branch, contentDescription = "fans out", tint = Palette.secondary, modifier = Modifier.size(12.dp))
                // Which step prints the card: in the list, so that turning it off does not mean opening every step.
                if (s.publishEnabled) PublicationChip()
            }
            Text(preview, color = Palette.secondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("wf-step-preview"))
        }
        // The iOS page takes a step out with a swipe; here its own small key does.
        Box(Modifier.size(34.dp).clip(CircleShape).clickable(onClick = onDelete).semantics { contentDescription = "Delete step" }.testTag("wf-step-delete"), contentAlignment = Alignment.Center) {
            Icon(Glyph.trash, contentDescription = null, tint = Palette.tertiary, modifier = Modifier.size(16.dp))
        }
        Icon(Glyph.chevronRight, contentDescription = null, tint = Palette.tertiary, modifier = Modifier.padding(end = 8.dp).size(12.dp))
    }
}

/** "This workflow prints a home card": which step's output it is, and where the issues are kept. */
@Composable
internal fun PublicationNoticeCard(notice: PublicationNotice, modifier: Modifier = Modifier) {
    Column(modifier.padding(horizontal = 12.dp).fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Palette.accent.copy(alpha = 0.14f)).padding(12.dp).testTag("publication-notice"),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.wf_publication_card_title), color = Palette.accent, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        Text((if (notice.stepId.isEmpty()) "" else stringResource(R.string.wf_publication_card_step, notice.stepId)) + stringResource(R.string.wf_publication_card_where),
            color = Palette.secondary, fontSize = 12.sp, lineHeight = 17.sp)
        SelectionContainer { Text(notice.archiveDir, color = Palette.secondary, fontSize = 11.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.testTag("publication-notice-dir")) }
    }
}

// ---- one step

private data class Option(val id: String, val title: String, val subtitle: String, val glyph: ImageVector, val dangerous: Boolean = false)

// The iOS app's own rows and words (RunMode.swift, ClaudeOptions.swift).
private val CLAUDE_STEP_MODES = listOf(
    Option("auto", "Auto", "Picks the best permission mode for each task", Glyph.bolt),
    Option("default", "Ask before edits", "Claude asks before each edit or command — approve or deny right on your phone.", Glyph.hand),
    Option("acceptEdits", "Edit automatically", "Apply file edits without asking", Glyph.code),
    Option("plan", "Plan", "Explore and present a plan before editing — read-only", Glyph.clipboard),
    Option("bypassPermissions", "Bypass — yolo", "Run anything without asking · trusted servers only", Glyph.warning, dangerous = true),
)
private val CURSOR_STEP_MODES = listOf(
    Option("plan", "Read-only (plan)", "Reads and proposes a plan — never edits (agent --mode plan)", Glyph.clipboard),
    Option("acceptEdits", "Edit files, allowlisted commands", "Cursor's default: edits files; shell only from its allowlist, the rest is refused", Glyph.code),
    Option("bypassPermissions", "Run everything — force", "Every command and edit, no questions (agent --force) · trusted servers only", Glyph.warning, dangerous = true),
)
private val ANTIGRAVITY_STEP_MODES = listOf(
    Option("plan", "Plan first", "Writes a plan for you to approve — changes nothing (agy --mode plan)", Glyph.clipboard),
    Option("acceptEdits", "Work in the project, sandboxed", "Edits files in the project; commands run in Antigravity's sandbox. What would need your approval is refused and ends the turn", Glyph.code),
    Option("bypassPermissions", "Run everything", "Every command and edit, no questions (agy --dangerously-skip-permissions) · trusted servers only", Glyph.warning, dangerous = true),
)
// A step runs with nobody there to answer, so the sandbox that waits for an answer is not among its choices.
private val CODEX_STEP_SANDBOXES = listOf(
    Option("danger-full-access", "Full access", "No sandbox, never asks — the Codex app's default", Glyph.bolt),
    Option("workspace-write", "Approve for me", "Stays inside the project folder; Codex's own reviewer decides anything beyond it", Glyph.code),
    Option("read-only", "Read-only", "Read & plan only — can't edit files or run commands", Glyph.clipboard),
)

/**
 * One step: what kind it is — an agent's turn or a shell line — what it is
 * told, what it takes from earlier steps, how it may fail, and how freely it
 * may act. When it runs is its stage's business: nothing here picks what it
 * waits for.
 */
@Composable
private fun StepEditor(step: DraftStep, earlier: List<String>, menu: ModelMenu, edit: ((DraftStep) -> DraftStep) -> Unit, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().background(Palette.bg).safeDrawingPadding().imePadding().testTag("step-editor")) {
        PageBar(step.stepId.ifEmpty { "Step" }, "step-editor-back", onBack)
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 28.dp)) {
            Header("Step id")
            Card { Field(step.stepId, "step id (letters, numbers, _ -)", "step-id") { v -> edit { it.copy(stepId = v) } } }

            Header("Type")
            Card {
                for (agent in AgentBackend.entries) {
                    PickRow({ AgentMark(agent, 28.dp) }, agent.label(), agent.stepTagline(), chosen = step.backend == agent && !step.isShell, tag = "step-type-${agent.name.lowercase()}") {
                        edit { it.copy(backend = agent, isShell = false) }
                    }
                    Divider()
                }
                PickRow({ Icon(Glyph.terminal, contentDescription = null, tint = Palette.secondary, modifier = Modifier.size(24.dp)) }, "Shell command",
                    "A fixed shell line runs instead of an agent — zero tokens", chosen = step.isShell, tag = "step-type-shell") { edit { it.copy(isShell = true) } }
            }

            if (!step.isShell) {
                val used = WorkflowGraph.outputRefs(step.prompt)
                Header("Prompt")
                Card {
                    if (used.isNotEmpty()) Row(Modifier.padding(start = 14.dp, end = 14.dp, top = 10.dp).horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Inputs", color = Palette.secondary, fontSize = 11.sp)
                        for (id in used) Text(id, color = Palette.accent, fontSize = 11.sp, fontWeight = FontWeight.Medium,
                            modifier = Modifier.clip(CircleShape).background(Palette.surface2).padding(horizontal = 7.dp, vertical = 3.dp).testTag("step-input"))
                    }
                    Field(step.prompt, "What should this step do?", "step-prompt", lines = 5) { v -> edit { it.copy(prompt = v) } }
                    if (earlier.isNotEmpty()) {
                        Divider()
                        // On its own line, so that it never runs into the words before it.
                        MenuKey("Insert an earlier step's output…", "step-insert", earlier.map { "{{$it.output}}" to "{{$it.output}}" }) { ref ->
                            edit { it.copy(prompt = it.prompt + (if (it.prompt.isNotEmpty() && !it.prompt.endsWith("\n")) "\n" else "") + ref) }
                        }
                    }
                }
                if (used.isNotEmpty()) Footer("This step pulls in: ${used.joinToString(", ")}.") else if (earlier.isNotEmpty()) Footer("Use {{id.output}} to pull in an earlier step's result.")
            } else {
                Header("Shell command")
                Card {
                    Field(step.command, "e.g. ~/.pervio/bin/pervio-arxiv-fetch …", "step-command", mono = true) { v -> edit { it.copy(command = v) } }
                    Divider()
                    Field(step.stdinText, "stdin (optional) — e.g. {{score.json}}", "step-stdin", mono = true) { v -> edit { it.copy(stdinText = v) } }
                    if (earlier.isNotEmpty()) {
                        Divider()
                        MenuKey("Feed an earlier step on stdin…", "step-stdin-pick", earlier.flatMap { listOf("{{$it.output}} — its text" to "{{$it.output}}", "{{$it.json}} — its parsed value" to "{{$it.json}}") }) { ref ->
                            edit { it.copy(stdinText = ref) }
                        }
                    }
                }
                Footer("Runs this fixed shell line instead of an agent — stdout becomes the step's output; zero tokens. {{refs}} are never spliced into the command line; to hand it an earlier step's result, use the stdin field (data flows in on standard input, injection-free).")
            }

            if (!step.isShell) {
                val over = step.fanoutOver.trim()
                Header("Fan out (optional)")
                Card {
                    Field(step.fanoutOver, "{{id.output}} — an earlier step's list", "step-fanout", mono = true) { v -> edit { it.copy(fanoutOver = v) } }
                    if (earlier.isNotEmpty()) {
                        Divider()
                        MenuKey("Fan out over…", "step-fanout-pick", earlier.flatMap { listOf("{{$it.output}} — its text, split below" to "{{$it.output}}", "{{$it.json}} — its parsed array, one child per element" to "{{$it.json}}") }) { ref ->
                            edit { it.copy(fanoutOver = ref) }
                        }
                    }
                    if (over.isNotEmpty() && !over.contains(".json")) {
                        Divider()
                        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("Split items by", color = Palette.primary, fontSize = 16.sp, modifier = Modifier.weight(1f))
                            MenuKey(mapOf("numbered" to "Numbered list", "lines" to "Lines", "json" to "JSON array")[step.fanoutSplit] ?: step.fanoutSplit, "step-fanout-split",
                                listOf("Numbered list" to "numbered", "Lines" to "lines", "JSON array" to "json"), plain = true) { v -> edit { it.copy(fanoutSplit = v) } }
                        }
                    }
                    if (over.isNotEmpty()) {
                        Divider(); NumberRow("Max items", step.fanoutMax, "50", "step-fanout-max") { v -> edit { it.copy(fanoutMax = v) } }
                        Divider(); NumberRow("Parallel children", step.fanoutMaxParallel, "4", "step-fanout-parallel") { v -> edit { it.copy(fanoutMaxParallel = v) } }
                        Divider()
                        Text("Insert {{${step.fanoutVar}}} into the prompt", color = Palette.accent, fontSize = 15.sp, modifier = Modifier.fillMaxWidth().clickable {
                            edit { it.copy(prompt = it.prompt + (if (it.prompt.isNotEmpty() && !it.prompt.endsWith("\n")) "\n" else "") + "{{${it.fanoutVar}}}") }
                        }.padding(horizontal = 14.dp, vertical = 12.dp).testTag("step-fanout-insert"))
                    }
                }
                Footer(if (over.isEmpty()) "Runs this step once per item of an earlier step's list output — e.g. one child per file. Leave empty to run it once."
                    else if (over.contains(".json")) "One child agent turn per array element, in parallel. {{${step.fanoutVar}}} is the whole element; {{${step.fanoutVar}}}.key reaches into an object element's fields (write it as {{${step.fanoutVar}.key}}). Max items is a safety cap — extras are dropped. Parallel children = how many run at once."
                    else "One child agent turn per item, in parallel. Split says how the source text becomes items (numbered = '1. … 2. …' lines). {{${step.fanoutVar}}} in the prompt stands for the current item. Max items is a safety cap — extras are dropped. Parallel children = how many run at once.")
            }

            Header("Failure policy")
            Card {
                Toggle("Optional (failure doesn't block)", step.isOptional, "step-optional") { v -> edit { it.copy(isOptional = v) } }
                Divider()
                NumberRow("Retries on failure", step.retryText, "0", "step-retries") { v -> edit { it.copy(retryText = v) } }
            }
            Footer("Optional: if this step fails, later steps still run (their {{refs}} to it come back empty) and the workflow still counts as done. Retries: extra attempts (0–5) on any failure — left empty, the server retries once and only for network-ish blips.")

            if (!step.isShell) when (step.backend) {
                AgentBackend.Codex -> {
                    Header("Model")
                    Card {
                        Field(step.codexModel, "codex model (empty = config default)", "step-model", mono = true) { v -> edit { it.copy(codexModel = v) } }
                        Divider(); MenuKey("Quick pick…", "step-model-pick", menu.codex.map { it.label to it.value }) { v -> edit { it.copy(codexModel = v) } }
                    }
                    Header("Effort (reasoning depth)")
                    Card { EffortRows(menu.codexEfforts(step.codexModel).map { it.label to it.value }, step.codexEffort) { v -> edit { it.copy(codexEffort = v) } } }
                    Header("Sandbox")
                    Card { OptionRows(CODEX_STEP_SANDBOXES, step.sandbox, "step-sandbox") { v -> edit { it.copy(sandbox = v) } } }
                }
                AgentBackend.Cursor -> {
                    Header("Model")
                    Card {
                        Field(step.cursorModel, "cursor model (empty = auto)", "step-model", mono = true) { v -> edit { it.copy(cursorModel = v) } }
                        Divider(); MenuKey("Quick pick…", "step-model-pick", menu.cursor.map { it.label to it.value }) { v -> edit { it.copy(cursorModel = v) } }
                    }
                    Footer("Cursor's own menu (your account's models). Empty = auto, Cursor picks; effort is built into the model name.")
                    Header("Run mode")
                    Card { OptionRows(CURSOR_STEP_MODES, CURSOR_STEP_MODES.firstOrNull { it.id == step.perm }?.id ?: "acceptEdits", "step-perm") { v -> edit { it.copy(perm = v) } } }
                }
                AgentBackend.Antigravity -> {
                    Header("Model")
                    Card {
                        Field(step.antigravityModel, "antigravity model (empty = its default)", "step-model", mono = true) { v -> edit { it.copy(antigravityModel = v) } }
                        // A model, then its effort (see the conversation's settings): one line a model, and under it the
                        // efforts that model has. An older computer's flat list is shown as it always was.
                        val families = menu.antigravityFamilies
                        val picks = if (families.isEmpty()) menu.antigravity.map { it.label to it.value }
                            else listOf("Antigravity default (empty)" to "") + families.map { it.name to it.pick(step.antigravityModel.trim(), families) }
                        Divider(); MenuKey("Quick pick…", "step-model-pick", picks) { v -> edit { it.copy(antigravityModel = v) } }
                        val at = AntigravityFamily.locate(step.antigravityModel.trim(), families)
                        if (at != null && at.first.efforts.isNotEmpty()) {
                            Divider(); MenuKey("Effort: ${ModelMenu.effortLabel(at.second)}", "step-effort-pick",
                                at.first.efforts.map { ModelMenu.effortLabel(it.level) to it.id }) { v -> edit { it.copy(antigravityModel = v) } }
                        }
                    }
                    Footer("Your Google account's models (`agy models` on the computer), each with the efforts it has. Empty = Antigravity's own default.")
                    Header("Run mode")
                    Card { OptionRows(ANTIGRAVITY_STEP_MODES, ANTIGRAVITY_STEP_MODES.firstOrNull { it.id == step.perm }?.id ?: "acceptEdits", "step-perm") { v -> edit { it.copy(perm = v) } } }
                    Footer("A step has nobody to ask: what would need your approval is refused and the step ends there.")
                }
                AgentBackend.Claude -> {
                    Header("Model")
                    Card {
                        Field(step.claudeModel, "claude model (empty = account default)", "step-model", mono = true) { v -> edit { it.copy(claudeModel = v) } }
                        // Tiers first: a workflow is kept for months while model names change, and a tier is turned into a model by the computer when it runs.
                        Divider(); MenuKey("Quick pick…", "step-model-pick", (menu.tiers + menu.claude).map { it.label to it.value }) { v -> edit { it.copy(claudeModel = v) } }
                    }
                    Footer("Tier names (flagship / balanced / fast) are translated to a concrete model by your server when the workflow runs — they survive model upgrades. A raw model id pins that exact model.")
                    Header("Effort (reasoning depth)")
                    Card { EffortRows(menu.claudeEfforts.map { it.label to it.value }, step.claudeEffort) { v -> edit { it.copy(claudeEffort = v) } } }
                    Header("Run mode")
                    Card { OptionRows(CLAUDE_STEP_MODES, step.perm, "step-perm") { v -> edit { it.copy(perm = v) } } }
                    Header("Network")
                    Card { Toggle("Allow network (WebFetch)", step.allowNetwork, "step-network") { v -> edit { it.copy(allowNetwork = v) } } }
                    Footer("Lets this step fetch URLs / APIs with WebFetch — without bypassing permissions. Off by default.")
                    Header("Helper agents")
                    Card { Toggle("Allow helper agents (dispatch)", step.allowDispatch, "step-dispatch") { v -> edit { it.copy(allowDispatch = v) } } }
                    Footer("Lets this step spawn short-lived child agent turns via pervio-dispatch — capped in depth, width, and budget, never above this step's own permissions. Off by default.")
                }
            }

            Header("Verify (optional)")
            Card { Field(step.verify, "shell command, e.g. npm test", "step-verify", mono = true) { v -> edit { it.copy(verify = v) } } }
            Footer("Runs in the working dir after the step. Must exit 0 for the step to count as done; otherwise the step fails.")

            Header("Run in directory (optional)")
            Card { Field(step.dirOverride, "e.g. ~/.pervio/papers", "step-dir", mono = true) { v -> edit { it.copy(dirOverride = v) } } }
            Footer("Overrides the workflow's working directory for THIS step — e.g. a state dir a digest step maintains, or a package inside a monorepo. Empty = the workflow's directory.")

            Header("Publish") { if (step.publishEnabled) PublicationChip() }
            Card(if (step.publishEnabled) Palette.accent.copy(alpha = 0.14f) else Palette.surface) {
                Toggle("Publish as home card", step.publishEnabled, "step-publish") { v -> edit { it.copy(publishEnabled = v) } }
                if (step.publishEnabled) { Divider(); Field(step.publishDir, "Custom directory (optional)", "step-publish-dir", mono = true) { v -> edit { it.copy(publishDir = v) } } }
            }
            Footer("On = this step's output is archived daily as the workflow's publication — home card + back-issue reader. Directory defaults to ~/.pervio/archives/<name>/.")
        }
    }
}

private fun AgentBackend.stepTagline(): String = when (this) {
    AgentBackend.Claude -> "claude -p · full model & effort control"
    AgentBackend.Codex -> "codex exec · server's default model"
    AgentBackend.Cursor -> "agent -p · your Cursor account's models"
    AgentBackend.Antigravity -> "agy -p · your Google account's models"
}

@Composable
private fun PickRow(mark: @Composable () -> Unit, title: String, subtitle: String, chosen: Boolean, tag: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp).semantics(mergeDescendants = true) { selected = chosen }.testTag(tag),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) { mark() }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, color = Palette.primary, fontSize = 16.sp)
            Text(subtitle, color = Palette.secondary, fontSize = 12.sp, lineHeight = 16.sp)
        }
        if (chosen) Icon(Glyph.check, contentDescription = "chosen", tint = Palette.accent, modifier = Modifier.size(16.dp))
    }
}

@Composable
private fun OptionRows(options: List<Option>, chosen: String, tag: String, onPick: (String) -> Unit) {
    options.forEachIndexed { i, o ->
        if (i > 0) Divider()
        PickRow({ Icon(o.glyph, contentDescription = null, tint = if (o.dangerous) Palette.orange else Palette.accent, modifier = Modifier.size(20.dp)) }, o.title, o.subtitle,
            chosen = o.id == chosen, tag = "$tag-${o.id}") { onPick(o.id) }
    }
}

@Composable
private fun EffortRows(levels: List<Pair<String, String>>, chosen: String, onPick: (String) -> Unit) {
    // A level set earlier that this list does not have stays in view, never quietly swapped for another.
    val shown = if (chosen.isNotEmpty() && levels.none { it.second == chosen }) levels + (chosen to chosen) else levels
    shown.forEachIndexed { i, (label, value) ->
        if (i > 0) Divider()
        Row(Modifier.fillMaxWidth().clickable { onPick(value) }.padding(horizontal = 14.dp, vertical = 12.dp).semantics(mergeDescendants = true) { selected = value == chosen }
            .testTag("step-effort-${value.ifEmpty { "default" }}"), verticalAlignment = Alignment.CenterVertically) {
            Text(label, color = Palette.primary, fontSize = 16.sp, modifier = Modifier.weight(1f))
            if (value == chosen) Icon(Glyph.check, contentDescription = "chosen", tint = Palette.accent, modifier = Modifier.size(16.dp))
        }
    }
}

@Composable
private fun NumberRow(label: String, value: String, hint: String, tag: String, onChange: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Palette.primary, fontSize = 16.sp, modifier = Modifier.weight(1f))
        Box(Modifier.widthIn(max = 90.dp)) {
            if (value.isEmpty()) Text(hint, color = Palette.tertiary, fontSize = 16.sp, textAlign = TextAlign.End, modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp))
            BasicTextField(value, { v -> onChange(v.filter(Char::isDigit).take(4)) }, singleLine = true, textStyle = TextStyle(color = Palette.primary, fontSize = 16.sp, textAlign = TextAlign.End),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), cursorBrush = SolidColor(Palette.accent),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp).testTag(tag))
        }
    }
}

/** A line that opens a list to pick from. [plain]: it is a value on a row, not a row of its own. */
@Composable
private fun MenuKey(label: String, tag: String, choices: List<Pair<String, String>>, plain: Boolean = false, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Text(label, color = Palette.accent, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = (if (plain) Modifier else Modifier.fillMaxWidth()).clip(RoundedCornerShape(8.dp)).clickable { open = true }
                .padding(horizontal = if (plain) 6.dp else 14.dp, vertical = if (plain) 4.dp else 12.dp).testTag(tag))
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = Modifier.heightIn(max = 420.dp)) {
            for ((text, value) in choices) DropdownMenuItem(text = { Text(text, color = Palette.primary, fontSize = 14.sp) }, modifier = Modifier.testTag("$tag-choice"), onClick = { open = false; onPick(value) })
        }
    }
}
