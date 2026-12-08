package app.pervio.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimePickerDefaults
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pervio.R
import app.pervio.core.workflow.GraphNode
import app.pervio.core.workflow.WorkflowGitState
import app.pervio.core.workflow.WorkflowGraph
import app.pervio.core.workflow.WorkflowResult
import app.pervio.core.workflow.WorkflowSchedule
import app.pervio.core.workflow.WorkflowStepState
import app.pervio.core.workflow.WorkflowSummary
import java.text.DateFormat
import java.util.Date
import java.util.TimeZone

// The pages for a computer's workflows, laid out as the iOS app's are
// (WorkflowsView.swift, WorkflowMonitorView.swift, WorkflowGraphView.swift).
// What those pages say in English only, these say in the same English.

// ---- a status, coloured the same wherever it is shown

internal fun statusColor(status: String): Color = when (status) {
    "done" -> Palette.green
    "failed" -> Palette.red
    "running" -> Palette.accent
    "skipped" -> Palette.orange
    else -> Palette.secondary
}

@Composable
internal fun StatusBadge(status: String, modifier: Modifier = Modifier) {
    val color = statusColor(status)
    Text(status.uppercase(), color = color, fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.SemiBold,
        modifier = modifier.clip(CircleShape).background(color.copy(alpha = 0.18f)).padding(horizontal = 8.dp, vertical = 3.dp).testTag("status-badge"))
}

/** How many of a fanned-out step's children have landed: plain while they run, green when all are in, orange once one has failed. */
@Composable
private fun FanoutChip(ok: Int, fail: Int, total: Int) {
    val done = ok + fail
    val color = if (fail > 0) Palette.orange else if (done == total) Palette.green else Palette.secondary
    Row(Modifier.clip(CircleShape).background(color.copy(alpha = 0.18f)).padding(horizontal = 8.dp, vertical = 3.dp).testTag("fanout-chip"),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        Icon(Glyph.branch, contentDescription = null, tint = color, modifier = Modifier.size(10.dp))
        Text("$done/$total", color = color, fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
internal fun PublicationChip() = Text(stringResource(R.string.wf_publication_badge), color = Palette.accent, fontSize = 10.sp, lineHeight = 13.sp, fontWeight = FontWeight.SemiBold,
    modifier = Modifier.clip(CircleShape).background(Palette.accent.copy(alpha = 0.16f)).padding(horizontal = 7.dp, vertical = 2.dp).testTag("publication-chip"))

// ---- the list

class WorkflowsActions(
    val back: () -> Unit,
    val newWorkflow: (() -> Unit)? = null,
    val market: (() -> Unit)? = null,
    val open: (WorkflowSummary) -> Unit,
    /** The latest run of a schedule, by its id and the schedule's name. */
    val openRun: (wfId: String, name: String) -> Unit,
    val runAgain: ((wfId: String) -> Unit)? = null,
    val copySpec: (wfId: String) -> Unit = {},
    val delete: (wfId: String) -> Unit,
    val runNow: (WorkflowSchedule) -> Unit,
    val setEnabled: (id: String, Boolean) -> Unit,
    val setTime: (id: String, hhmm: String) -> Unit,
    val removeSchedule: (id: String) -> Unit,
    val retry: () -> Unit,
)

private sealed interface PendingDelete {
    data class Run(val wfId: String) : PendingDelete
    /** [publishes]: it prints a home card, so deleting it also ends the morning card — said before the tap. */
    data class Schedule(val id: String, val publishes: Boolean) : PendingDelete
}

/** A computer's workflows: start one, look through the templates, the schedules it fires by itself, and the runs so far. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun WorkflowsScreen(ui: WorkflowsUi, on: WorkflowsActions) {
    var pending by remember { mutableStateOf<PendingDelete?>(null) }
    var editingTime by remember { mutableStateOf<WorkflowSchedule?>(null) }
    Column(Modifier.fillMaxSize().background(Palette.bg).safeDrawingPadding().testTag("workflows-page")) {
        PageBar("Workflows", "workflows-back", on.back)
        LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
            if (on.newWorkflow != null || on.market != null) item(key = " start") {
                Spacer(Modifier.height(10.dp))
                CardRow {
                    Column {
                        on.newWorkflow?.let { EntryRow(Glyph.plus, "New workflow", bold = true, tag = "workflows-new", onClick = it) }
                        if (on.newWorkflow != null && on.market != null) Box(Modifier.fillMaxWidth().padding(start = 14.dp).height(1.dp).background(Palette.hairline))
                        on.market?.let { EntryRow(Glyph.grid, "Browse the market", bold = false, tag = "workflows-market", onClick = it) }
                    }
                }
                SectionFooter("Chain Claude Code and Codex across steps — one agent's output feeds the next, independent steps run in parallel. Start from a template in the market or build your own.")
            }
            if (ui.schedules.isNotEmpty()) {
                item(key = " scheduled") { SectionHeader("Scheduled") }
                card(ui.schedules, key = { "s " + it.id }) { s ->
                    ScheduleRow(s, publishes = s.id in ui.publishing,
                        onOpen = { if (s.lastWfId.isNotEmpty()) on.openRun(s.lastWfId, s.name) }, onRunNow = { on.runNow(s) }, onTime = { editingTime = s },
                        onDelete = { pending = PendingDelete.Schedule(s.id, s.id in ui.publishing) }, onEnabled = { on.setEnabled(s.id, it) })
                }
                item(key = " scheduled-foot") {
                    SectionFooter("The server fires these itself — your phone doesn't need to be on. Times are the server's clock${serverZoneHint(ui.schedules)}. " +
                        "Tap a schedule's name for its latest run; the Delete button on the row stops it, with a confirmation first.")
                }
            }
            item(key = " recent") { SectionHeader("Recent") }
            val items = ui.items
            when {
                ui.unreachable -> item(key = " unreachable") {
                    CardRow {
                        Row(Modifier.fillMaxWidth().clickable(onClick = on.retry).padding(14.dp).testTag("workflows-unreachable"), verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.home_failed_unreachable), color = Palette.orange, fontSize = 14.sp, modifier = Modifier.weight(1f))
                            Text(stringResource(R.string.home_retry), color = Palette.accent, fontSize = 14.sp)
                        }
                    }
                }
                items == null -> item(key = " loading") { Waiting("Loading…") }
                items.isEmpty() && ui.error == null -> item(key = " none") { CardRow { Text("No workflows yet.", color = Palette.secondary, fontSize = 15.sp, modifier = Modifier.padding(14.dp).testTag("workflows-empty")) } }
            }
            ui.error?.let { item(key = " error") { CardRow { Text(it, color = Palette.red, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(14.dp).testTag("workflows-error")) } } }
            if (!items.isNullOrEmpty()) {
                card(items, key = { "w " + it.wfId }) { w ->
                    var menu by remember { mutableStateOf(false) }
                    Box {
                        Row(Modifier.fillMaxWidth().combinedClickable(onClick = { on.open(w) }, onLongClick = { menu = true }).padding(horizontal = 14.dp, vertical = 10.dp)
                            .semantics(mergeDescendants = true) {}.testTag("workflow-row"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            StatusBadge(w.status)
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(w.name.ifEmpty { "Untitled workflow" }, color = Palette.primary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    if (w.isScheduled) Icon(Glyph.calendarClock, contentDescription = "scheduled", tint = Palette.secondary, modifier = Modifier.size(11.dp))
                                    Text(dateTime(w.startedAt), color = Palette.secondary, fontSize = 12.sp)
                                }
                            }
                            if (w.isRunning) CircularProgressIndicator(Modifier.size(16.dp), color = Palette.secondary, strokeWidth = 2.dp)
                        }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            on.runAgain?.let { again -> MenuItem("Run again", Glyph.reload, "workflow-run-again") { menu = false; again(w.wfId) } }
                            MenuItem("Copy spec JSON", Glyph.clipboard, "workflow-copy-spec") { menu = false; on.copySpec(w.wfId) }
                            MenuItem(stringResource(R.string.delete), Glyph.trash, "workflow-delete", Palette.red) { menu = false; pending = PendingDelete.Run(w.wfId) }
                        }
                    }
                }
                item(key = " recent-foot") { SectionFooter("Long-press a row to run it again — the editor opens pre-filled with that run's steps — or to delete it.") }
            }
            item(key = " end") { Spacer(Modifier.height(24.dp)) }
        }
    }
    // Deleting cannot be undone, so every delete is asked about first — whichever way it was reached.
    pending?.let { p ->
        val (title, confirm) = when (p) {
            is PendingDelete.Run -> R.string.wf_delete_run_title to R.string.wf_delete_run_confirm
            is PendingDelete.Schedule -> if (p.publishes) R.string.wf_delete_subscription_title to R.string.wf_delete_subscription_confirm
                else R.string.wf_delete_schedule_title to R.string.wf_delete_schedule_confirm
        }
        AlertDialog(onDismissRequest = { pending = null }, containerColor = Palette.surface,
            text = { Text(stringResource(title), color = Palette.primary, fontSize = 15.sp, lineHeight = 21.sp, modifier = Modifier.testTag("workflows-delete-prompt")) },
            confirmButton = { DialogWord(stringResource(confirm), Palette.red, "workflows-delete-confirm", bold = true) {
                when (p) { is PendingDelete.Run -> on.delete(p.wfId); is PendingDelete.Schedule -> on.removeSchedule(p.id) }
                pending = null
            } },
            dismissButton = { DialogWord(stringResource(R.string.cancel), Palette.accent, "workflows-delete-cancel") { pending = null } })
    }
    editingTime?.let { s -> ScheduleTimeSheet(s, onSave = { on.setTime(s.id, it); editingTime = null }) { editingTime = null } }
}

@Composable
private fun EntryRow(glyph: ImageVector, label: String, bold: Boolean, tag: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 13.dp).semantics(mergeDescendants = true) {}.testTag(tag),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(glyph, contentDescription = null, tint = Palette.accent, modifier = Modifier.size(20.dp))
        Text(label, color = Palette.primary, fontSize = 16.sp, fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal, modifier = Modifier.weight(1f))
        Icon(Glyph.chevronRight, contentDescription = null, tint = Palette.tertiary, modifier = Modifier.size(12.dp))
    }
}

@Composable
private fun MenuItem(label: String, glyph: ImageVector, tag: String, color: Color = Palette.primary, onClick: () -> Unit) {
    DropdownMenuItem(text = { Text(label, color = color) }, modifier = Modifier.testTag(tag),
        leadingIcon = { Icon(glyph, contentDescription = null, tint = if (color == Palette.primary) Palette.secondary else color, modifier = Modifier.size(18.dp)) }, onClick = onClick)
}

/** "(server +0800)" when the computer's offset from UTC is not the phone's; nothing when they are the same. */
private fun serverZoneHint(schedules: List<WorkflowSchedule>): String {
    val tz = schedules.firstOrNull()?.tz?.takeIf { it.isNotEmpty() } ?: return ""
    val minutes = TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 60_000
    val mine = String.format("%s%02d%02d", if (minutes < 0) "-" else "+", Math.abs(minutes) / 60, Math.abs(minutes) % 60)
    return if (mine == tz) "" else " (server $tz)"
}

internal fun dateTime(seconds: Long): String = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(seconds * 1000))

/** One line under a schedule's name: when it runs, when it is next due, how the last one went. */
internal fun scheduleSubtitle(s: WorkflowSchedule): String {
    val bits = arrayListOf("Daily ${s.time}")
    if (!s.enabled) bits += "paused" else if (s.nextDue > 0) bits += "next ${relativeTime(s.nextDue)}"
    when (s.lastStatus) {
        "done" -> bits += if (s.lastFiredAt > 0) "last ✓ ${relativeTime(s.lastFiredAt)}" else "last ✓"
        "failed" -> bits += "last ✗ failed"
        "running" -> bits += "running now"
    }
    return bits.joinToString(" · ")
}

@Composable
private fun ScheduleRow(s: WorkflowSchedule, publishes: Boolean, onOpen: () -> Unit, onRunNow: () -> Unit, onTime: () -> Unit, onDelete: () -> Unit, onEnabled: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 10.dp, top = 10.dp, bottom = 10.dp).testTag("schedule-row"), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(Glyph.calendarClock, contentDescription = null, tint = if (s.enabled) Palette.accent else Palette.secondary, modifier = Modifier.size(22.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            // The name and its lines open the latest run. The keys below are keys: a tap on Delete never opens a run.
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).clickable(onClick = onOpen).semantics(mergeDescendants = true) {}.testTag("schedule-open"), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(s.name.ifEmpty { "Scheduled workflow" }, color = Palette.primary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false))
                    if (publishes) PublicationChip()
                }
                Text(scheduleSubtitle(s), color = Palette.secondary, fontSize = 12.sp, lineHeight = 16.sp, modifier = Modifier.testTag("schedule-subtitle"))
                if (s.lastError.isNotEmpty()) Text(s.lastError, color = Palette.orange, fontSize = 11.sp, lineHeight = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Row(Modifier.padding(top = 3.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillKey(Glyph.play, "Run now", Palette.accent, "schedule-run-now", onRunNow)
                PillKey(Glyph.calendarClock, stringResource(R.string.wf_change_time), Palette.accent, "schedule-change-time", onTime)
                PillKey(Glyph.trash, stringResource(if (publishes) R.string.wf_delete_subscription_confirm else R.string.wf_delete_schedule_confirm), Palette.red, "schedule-delete", onDelete)
            }
        }
        Switch(s.enabled, onEnabled, modifier = Modifier.testTag("schedule-enabled"), colors = SwitchDefaults.colors(checkedTrackColor = Palette.green, checkedThumbColor = Palette.primary,
            uncheckedTrackColor = Palette.surface2, uncheckedThumbColor = Palette.midGray, uncheckedBorderColor = Palette.hairline))
    }
}

@Composable
internal fun PillKey(glyph: ImageVector?, label: String, color: Color, tag: String, onClick: () -> Unit) {
    Row(Modifier.clip(CircleShape).background(color.copy(alpha = 0.14f)).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 5.dp).semantics(mergeDescendants = true) {}.testTag(tag),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (glyph != null) Icon(glyph, contentDescription = null, tint = color, modifier = Modifier.size(12.dp))
        Text(label, color = color, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

/** Another time of day for one schedule: pick, Save. The computer moves the same schedule and sets its clock again. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ScheduleTimeSheet(schedule: WorkflowSchedule, onSave: (String) -> Unit, onClose: () -> Unit) {
    val zone = if (schedule.tz.isEmpty()) "" else stringResource(R.string.wf_change_time_zone, schedule.tz)
    TimeSheet(schedule.time, schedule.name.ifEmpty { "Scheduled workflow" }, stringResource(R.string.wf_change_time_note, zone), onSave, onClose)
}

/**
 * A time of day, set on a sheet of its own: the hour and minute are typed, and
 * the keyboard that comes up for them comes up HERE — set in a row of a longer
 * page, the same input takes the keyboard the moment that page opens.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TimeSheet(time: String, name: String, note: String, onSave: (String) -> Unit, onClose: () -> Unit) {
    val parts = time.split(":").mapNotNull { it.toIntOrNull() }
    val state = rememberTimePickerState(initialHour = parts.getOrNull(0)?.coerceIn(0, 23) ?: 6, initialMinute = parts.getOrNull(1)?.coerceIn(0, 59) ?: 30, is24Hour = true)
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Palette.bg) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 24.dp).testTag("schedule-time-sheet"), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.fillMaxWidth().padding(bottom = 8.dp), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.wf_change_time), color = Palette.primary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.cancel), color = Palette.accent, fontSize = 16.sp,
                    modifier = Modifier.align(Alignment.CenterStart).clip(RoundedCornerShape(8.dp)).clickable(onClick = onClose).padding(8.dp).testTag("schedule-time-cancel"))
                Text(stringResource(R.string.save), color = Palette.accent, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.align(Alignment.CenterEnd).clip(RoundedCornerShape(8.dp)).clickable { onSave(String.format("%02d:%02d", state.hour, state.minute)) }.padding(8.dp)
                        .testTag("schedule-time-save"))
            }
            if (name.isNotEmpty()) Text(name, color = Palette.primary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(bottom = 12.dp))
            TimeInput(state, modifier = Modifier.testTag("schedule-time-input"), colors = TimePickerDefaults.colors(timeSelectorSelectedContainerColor = Palette.surface2,
                timeSelectorUnselectedContainerColor = Palette.surface, timeSelectorSelectedContentColor = Palette.primary, timeSelectorUnselectedContentColor = Palette.primary))
            if (note.isNotEmpty()) Text(note, color = Palette.secondary, fontSize = 12.sp, lineHeight = 17.sp, textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 12.dp, start = 12.dp, end = 12.dp).testTag("schedule-time-note"))
        }
    }
}

// ---- one run

class MonitorActions(
    val back: () -> Unit,
    /** Open a conversation that begins by reading this run's ledger. Null, and it is not offered. */
    val discuss: (() -> Unit)? = null,
    /** Open the editor with this run's steps. Null, and it is not offered. */
    val runAgain: (() -> Unit)? = null,
    /** A report button's command, to run on the computer. */
    val action: (String) -> Unit = {},
    val dismissActionError: () -> Unit = {},
)

private enum class MonitorTab { Result, Diagram, List }

/**
 * One workflow, in two lives: while it RUNS, a page of progress — the flow
 * diagram or the list of steps; once it is OVER, a page to read — the Result
 * tab, chosen by itself, lays out what the last steps wrote, since that is
 * what the workflow was for.
 */
@Composable
fun WorkflowMonitorScreen(ui: MonitorUi, on: MonitorActions) {
    var tab by rememberSaveable(ui.wfId) { mutableStateOf(MonitorTab.Diagram) }
    var stepId by rememberSaveable(ui.wfId) { mutableStateOf<String?>(null) }
    // Watch it run, then read what it made: the moment it ends — or on opening one that already has — the result.
    LaunchedEffect(ui.finished) { if (ui.finished) tab = MonitorTab.Result }
    val steps = ui.ledger?.steps.orEmpty()
    val collapse = ui.spec?.display?.collapseSections.orEmpty()
    val actions = ui.spec?.actions.orEmpty()
    val shownStep = stepId?.let { id -> steps.firstOrNull { it.id == id } }
    if (shownStep != null) {
        BackHandler { stepId = null }
        StepDetail(shownStep, collapse, actions, on.action) { stepId = null }
    } else Column(Modifier.fillMaxSize().background(Palette.bg).safeDrawingPadding().testTag("monitor-page")) {
        PageBar(ui.title, "monitor-back", on.back) {
            if (ui.wfId != null) Row {
                on.discuss?.let { BarGlyph(Glyph.bubbles, "Discuss with Claude", "monitor-discuss", it) }
                on.runAgain?.let { BarGlyph(Glyph.reload, "Run again", "monitor-run-again", it) }
            }
        }
        Header(ui)
        if (steps.isNotEmpty()) {
            Row(Modifier.padding(horizontal = 16.dp).padding(bottom = 10.dp).fillMaxWidth().clip(RoundedCornerShape(9.dp)).background(Palette.surface2).padding(2.dp)) {
                for ((t, label) in listOf(MonitorTab.Result to "Result", MonitorTab.Diagram to "Diagram", MonitorTab.List to "List")) {
                    val chosen = tab == t
                    Text(label, color = Palette.primary, fontSize = 13.sp, fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Normal, textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1f).clip(RoundedCornerShape(7.dp)).background(if (chosen) Palette.hairline else Color.Transparent).clickable { tab = t }
                            .padding(vertical = 7.dp).semantics { selected = chosen }.testTag("monitor-tab-${label.lowercase()}"))
                }
            }
            when (tab) {
                MonitorTab.Result -> Result(ui, steps, collapse, actions, on.action)
                MonitorTab.Diagram -> WorkflowGraphView(steps.map { GraphNode(it.id, it.backend, it.status, it.dependsOn, it.inputs, it.isCommand) }, Modifier.weight(1f).fillMaxWidth(), scrolls = true) { stepId = it }
                MonitorTab.List -> LazyColumn(Modifier.weight(1f).fillMaxWidth().testTag("monitor-list")) {
                    items(steps, key = { it.id }) { step -> StepRow(step) { stepId = step.id } }
                }
            }
        } else Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            if (ui.error == null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CircularProgressIndicator(Modifier.size(18.dp), color = Palette.secondary, strokeWidth = 2.dp)
                Text(statusLine(ui.status), color = Palette.secondary, fontSize = 15.sp)
            }
        }
    }
    ActionFeedback(ui.toast, ui.actionError, on.dismissActionError)
}

@Composable
private fun BarGlyph(glyph: ImageVector, label: String, tag: String, onClick: () -> Unit) {
    Box(Modifier.size(40.dp, 44.dp).clip(CircleShape).clickable(onClick = onClick).semantics { contentDescription = label }.testTag(tag), contentAlignment = Alignment.Center) {
        Icon(glyph, contentDescription = null, tint = Palette.accent, modifier = Modifier.size(22.dp))
    }
}

private fun statusLine(status: MonitorUi.Status): String = when (status) {
    MonitorUi.Status.Connecting -> "Connecting…"
    MonitorUi.Status.Starting -> "Starting…"
    MonitorUi.Status.Running -> "Running…"
    MonitorUi.Status.Reconnecting -> "Reconnecting…"
    MonitorUi.Status.Done -> "Done"
    MonitorUi.Status.Failed -> "Failed"
    MonitorUi.Status.Error -> "Error"
}

@Composable
private fun Header(ui: MonitorUi) {
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatusBadge(ui.ledger?.status ?: "running")
            ui.ledger?.steps?.takeIf { it.isNotEmpty() }?.let { steps ->
                Text("${steps.count { it.status == "done" }}/${steps.size} done", color = Palette.secondary, fontSize = 12.sp, modifier = Modifier.testTag("monitor-progress"))
            }
            Spacer(Modifier.weight(1f))
            if (!ui.finished && ui.error == null) CircularProgressIndicator(Modifier.size(16.dp).testTag("monitor-busy"), color = Palette.secondary, strokeWidth = 2.dp)
        }
        if (!ui.finished) Text(statusLine(ui.status), color = Palette.secondary, fontSize = 12.sp, modifier = Modifier.testTag("monitor-status"))
        ui.wfId?.let { SelectionContainer { Text(it, color = Palette.secondary, fontSize = 11.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.testTag("monitor-id")) } }
        ui.ledger?.git?.let { GitRow(it, ui.finished) }
        ui.error?.let { Text(it, color = Palette.orange, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.testTag("monitor-error")) }
    }
}

/** Where a run's results are when its parallel steps worked in git worktrees — above all when they were NOT brought back onto the person's branch. */
@Composable
private fun GitRow(git: WorkflowGitState, finished: Boolean) {
    val text = when {
        git.merged -> git.note.ifEmpty { "Merged back" }
        !finished -> "Parallel steps run in isolated git worktrees"
        git.note.isEmpty() -> "Results on branch ${git.branch}"
        else -> git.note
    }
    Row(Modifier.testTag("monitor-git"), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(if (git.merged) Glyph.checkCircle else Glyph.branch, contentDescription = null, tint = if (git.merged) Palette.green else Palette.orange, modifier = Modifier.padding(top = 2.dp).size(12.dp))
        SelectionContainer { Text(text, color = Palette.secondary, fontSize = 12.sp, lineHeight = 17.sp) }
    }
}

@Composable
private fun androidx.compose.foundation.layout.ColumnScope.Result(ui: MonitorUi, steps: List<WorkflowStepState>, collapse: List<String>, actions: List<app.pervio.core.workflow.WorkflowAction>, onAction: (String) -> Unit) {
    val clipboard = LocalClipboardManager.current
    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp).testTag("monitor-result"), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        // A run that failed says what failed before anything else.
        if (ui.ledger?.status == "failed") for (s in steps.filter { it.error.isNotEmpty() }) ErrorBox("${s.id} failed", s.error, "monitor-failed-step")
        for (s in WorkflowResult.terminalSteps(steps)) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(s.id, color = Palette.secondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("result-step"))
                    StatusBadge(s.status)
                    Spacer(Modifier.weight(1f))
                    if (s.output.isNotEmpty()) PillKey(Glyph.clipboard, stringResource(R.string.copy), Palette.accent, "result-copy") { clipboard.setText(AnnotatedString(s.output)) }
                }
                if (s.output.isEmpty()) Text(if (ui.finished) "No output." else "Working… the result lands here when it finishes.", color = Palette.secondary, fontSize = 15.sp, modifier = Modifier.testTag("result-empty"))
                else ReportText(s.output, collapseSections = collapse, actions = actions, onAction = onAction)
            }
        }
    }
}

@Composable
private fun ErrorBox(title: String, text: String, tag: String) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Palette.orange.copy(alpha = 0.12f)).padding(12.dp).testTag(tag), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, color = Palette.orange, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        SelectionContainer { Text(text, color = Palette.primary, fontSize = 15.sp, lineHeight = 21.sp) }
    }
}

@Composable
private fun StepMark(step: WorkflowStepState, size: Int) {
    if (step.isCommand) Icon(Glyph.terminal, contentDescription = "shell", tint = Palette.secondary, modifier = Modifier.size(size.dp)) else AgentMark(step.backend, size.dp)
}

private fun stepPreview(s: WorkflowStepState): String {
    if (s.error.isNotEmpty()) return s.error
    s.output.lineSequence().firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
    return when (s.status) { "pending" -> "Waiting…"; "running" -> "Working…"; "skipped" -> "Skipped"; else -> "No output" }
}

@Composable
private fun StepRow(s: WorkflowStepState, onOpen: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(horizontal = 16.dp, vertical = 10.dp).testTag("step-row"), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        StepMark(s, 22)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(s.id, color = Palette.primary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                StatusBadge(s.status)
                if ((s.fanoutTotal ?: 0) > 0) FanoutChip(s.fanoutOk ?: 0, s.fanoutFail ?: 0, s.fanoutTotal ?: 0)
            }
            Text(stepPreview(s), color = Palette.secondary, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("step-preview"))
        }
        if (s.isRunning) CircularProgressIndicator(Modifier.size(16.dp), color = Palette.secondary, strokeWidth = 2.dp)
    }
}

/** All of one step: what went wrong, and what it wrote. */
@Composable
private fun StepDetail(step: WorkflowStepState, collapse: List<String>, actions: List<app.pervio.core.workflow.WorkflowAction>, onAction: (String) -> Unit, onBack: () -> Unit) {
    val clipboard = LocalClipboardManager.current
    Column(Modifier.fillMaxSize().background(Palette.bg).safeDrawingPadding().testTag("step-page")) {
        PageBar(step.id, "step-back", onBack)
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StepMark(step, 24)
                Text(if (step.isCommand) "Shell" else step.backend.label(), color = Palette.secondary, fontSize = 14.sp)
                Spacer(Modifier.weight(1f))
                if ((step.fanoutTotal ?: 0) > 0) FanoutChip(step.fanoutOk ?: 0, step.fanoutFail ?: 0, step.fanoutTotal ?: 0)
                StatusBadge(step.status)
            }
            if (step.error.isNotEmpty()) ErrorBox("Error", step.error, "step-error")
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Output", color = Palette.secondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                if (step.output.isNotEmpty()) PillKey(Glyph.clipboard, stringResource(R.string.copy), Palette.accent, "step-copy") { clipboard.setText(AnnotatedString(step.output)) }
            }
            when {
                step.output.isEmpty() -> Text(when (step.status) {
                    "running" -> "Working… output appears when the step finishes."
                    "pending" -> "Waiting for its dependencies to finish."
                    "skipped" -> "Skipped because a dependency failed."
                    else -> "No output."
                }, color = Palette.secondary, fontSize = 15.sp, modifier = Modifier.testTag("step-empty"))
                // What a shell printed is not Markdown — a leading '#' is a comment there, not a heading — so it is shown as it came.
                step.isCommand -> SelectionContainer { Text(step.output, color = Palette.primary, fontSize = 14.sp, lineHeight = 20.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.testTag("step-raw")) }
                else -> ReportText(step.output, collapseSections = collapse, actions = actions, onAction = onAction)
            }
        }
    }
}

/** What a report button's command said, for two seconds at the bottom; and what went wrong, until it is read. */
@Composable
internal fun ActionFeedback(toast: String?, error: String?, dismissError: () -> Unit) {
    if (toast != null) Box(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 24.dp, vertical = 20.dp), contentAlignment = Alignment.BottomCenter) {
        Text(toast, color = Palette.primary, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.clip(CircleShape).background(Palette.surface2).border(0.5.dp, Palette.hairline, CircleShape).padding(horizontal = 14.dp, vertical = 10.dp).testTag("action-toast"))
    }
    if (error != null) AlertDialog(onDismissRequest = dismissError, containerColor = Palette.surface,
        title = { Text("Action failed", color = Palette.primary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold) },
        text = { Text(error, color = Palette.secondary, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.testTag("action-error")) },
        confirmButton = { DialogWord("OK", Palette.accent, "action-error-ok", bold = true, onClick = dismissError) })
}

// ---- the flow diagram

/**
 * A workflow's steps as a diagram: rows from the top down, a line from a step
 * to each step that takes its output in. Read-only; a step's card is coloured
 * by how it stands and opens that step. [scrolls]: the diagram fills its space
 * and slides both ways (a run's page); otherwise it is as tall as it is and
 * slides sideways only, inside a page that scrolls (the editor, a template).
 */
@Composable
internal fun WorkflowGraphView(nodes: List<GraphNode>, modifier: Modifier = Modifier, scrolls: Boolean = true, onSelect: ((String) -> Unit)? = null) {
    if (nodes.isEmpty()) return
    val layout = remember(nodes.map { Triple(it.id, it.dependsOn, it.inputs) }, nodes.map { it.status }) { WorkflowGraph.layout(nodes) }
    val frame = if (scrolls) modifier.verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState()) else modifier.horizontalScroll(rememberScrollState())
    Box(frame.testTag("workflow-graph"), contentAlignment = Alignment.TopCenter) {
        Box(Modifier.size(layout.width.dp, layout.height.dp)) {
            Canvas(Modifier.fillMaxSize()) {
                for (e in layout.edges) {
                    val color = if (e.done) Palette.green.copy(alpha = 0.55f) else Palette.hairline
                    val from = Offset(e.from.x.dp.toPx(), e.from.y.dp.toPx()); val to = Offset(e.to.x.dp.toPx(), e.to.y.dp.toPx())
                    val midY = (from.y + to.y) / 2
                    drawPath(Path().apply { moveTo(from.x, from.y); cubicTo(from.x, midY, to.x, midY, to.x, to.y) }, color, style = Stroke(1.5.dp.toPx()))
                    val a = 5.dp.toPx()
                    drawPath(Path().apply { moveTo(to.x - a, to.y - a); lineTo(to.x, to.y); lineTo(to.x + a, to.y - a) }, color, style = Stroke(1.5.dp.toPx()))
                }
            }
            for (n in nodes.distinctBy { it.id }) {
                val c = layout.centers[n.id] ?: continue
                val color = statusColor(n.status)
                val neutral = n.status.isEmpty()
                val shape = RoundedCornerShape(10.dp)
                Column(Modifier.offset((c.x - WorkflowGraph.CELL_W / 2).dp, (c.y - WorkflowGraph.CELL_H / 2).dp).size(WorkflowGraph.CELL_W.dp, WorkflowGraph.CELL_H.dp)
                    .clip(shape).background(Palette.surface).border(1.5.dp, if (neutral) Palette.hairline else color.copy(alpha = 0.7f), shape)
                    .then(if (onSelect != null) Modifier.clickable { onSelect(n.id) } else Modifier).padding(horizontal = 9.dp, vertical = 7.dp)
                    .semantics(mergeDescendants = true) {}.testTag("graph-node"), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        if (n.isCommand) Icon(Glyph.terminal, contentDescription = null, tint = Palette.secondary, modifier = Modifier.size(14.dp)) else AgentMark(n.backend, 14.dp)
                        Text(n.id, color = Palette.primary, fontSize = 12.sp, lineHeight = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        if (n.status == "running") CircularProgressIndicator(Modifier.size(10.dp), color = color, strokeWidth = 1.5.dp)
                        else if (!neutral) Box(Modifier.size(7.dp).clip(CircleShape).background(color))
                    }
                    if (!neutral) Text(n.status.uppercase(), color = color, fontSize = 9.sp, lineHeight = 11.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

