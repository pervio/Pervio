package app.pervio.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pervio.R
import app.pervio.core.events.BackgroundBoard
import app.pervio.core.events.BackgroundTask
import app.pervio.core.events.BackgroundTaskRecord
import app.pervio.core.events.TaskKind
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.roundToInt

// ---- a plan to review

/**
 * "Review plan" — the iOS app's sheet (ChatView.swift, PlanApprovalSheet): the
 * plan Claude presented, and the two things a phone can do with it. Proceed
 * leaves plan mode for the tier that applies file edits without asking (a
 * phone cannot answer an edit at a time); Keep planning asks what should
 * change first. Later decides nothing: the plan's row opens this again.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlanSheet(plan: String, onProceed: () -> Unit, onRefine: (String) -> Unit, onLater: () -> Unit) {
    var refining by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf("") }
    ModalBottomSheet(onDismissRequest = onLater, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Palette.surface) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 16.dp).testTag("plan-sheet")) {
            Box(Modifier.fillMaxWidth().padding(bottom = 12.dp), contentAlignment = Alignment.Center) {
                Text("Review plan", color = Palette.primary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Text("Later", color = Palette.accent, fontSize = 16.sp,
                    modifier = Modifier.align(Alignment.CenterStart).clip(RoundedCornerShape(8.dp)).clickable(onClick = onLater).padding(vertical = 8.dp).padding(end = 12.dp).testTag("plan-later"))
            }
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Glyph.clipboard, contentDescription = null, tint = Palette.primary, modifier = Modifier.size(20.dp))
                    Text("Plan ready for review", color = Palette.primary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                }
                SelectionContainer { MessageText(plan, Palette.primary, Modifier.testTag("plan-text")) }
                if (refining) {
                    HorizontalDivider(color = Palette.hairline)
                    Text("What should change?", color = Palette.primary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Palette.bg).border(1.dp, Palette.hairline, RoundedCornerShape(8.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp)) {
                        if (feedback.isEmpty()) Text("Feedback for Claude…", color = Palette.secondary, fontSize = 15.sp)
                        BasicTextField(feedback, { feedback = it }, textStyle = TextStyle(color = Palette.primary, fontSize = 15.sp, lineHeight = 21.sp),
                            cursorBrush = SolidColor(Palette.accent), minLines = 2, maxLines = 6, modifier = Modifier.fillMaxWidth().testTag("plan-feedback"))
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            if (refining) {
                val ready = feedback.isNotBlank()
                FilledKey("Send feedback · keep planning", Palette.primary, Palette.accent, "plan-send", enabled = ready) { onRefine(feedback) }
                Text("Back", color = Palette.accent, fontSize = 15.sp, textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp).clip(RoundedCornerShape(10.dp)).clickable { refining = false }.padding(vertical = 10.dp).testTag("plan-back"))
            } else {
                FilledKey("Proceed · auto-accept edits", Palette.primary, Palette.accent, "plan-proceed", glyph = Glyph.play, onClick = onProceed)
                Text("Claude Code's “auto-accept edits” — applies edits without asking.", color = Palette.secondary, fontSize = 11.sp,
                    textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp))
                FilledKey("Keep planning…", Palette.accent, Palette.accent.copy(alpha = 0.18f), "plan-refine") { refining = true }
            }
        }
    }
}

/** A sheet's wide key: filled for the thing to do, tinted for the other. */
@Composable
internal fun FilledKey(label: String, ink: Color, fill: Color, tag: String, glyph: ImageVector? = null, enabled: Boolean = true, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.4f).clip(CircleShape).background(fill)
        .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier).padding(vertical = 13.dp)
        .semantics(mergeDescendants = true) {}.testTag(tag),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        if (glyph != null) {
            Icon(glyph, contentDescription = null, tint = ink, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(label, color = ink, fontSize = 17.sp)
    }
}

// ---- sub-agents and background tasks

/** How long, as the iOS list says it: 2:18, or 1:02:03 past the hour. */
internal fun clock(seconds: Double): String {
    val s = seconds.roundToInt().coerceAtLeast(0)
    return if (s >= 3600) String.format(Locale.US, "%d:%02d:%02d", s / 3600, (s % 3600) / 60, s % 60) else String.format(Locale.US, "%d:%02d", s / 60, s % 60)
}

/** A token count at a glance: 950, 12.3k, 240k, 1.2M. */
internal fun tokensShort(n: Int): String {
    fun trimmed(x: Double) = String.format(Locale.US, "%.1f", x).removeSuffix(".0")
    return when {
        n < 1000 -> "$n"
        n < 100_000 -> trimmed(n / 1000.0) + "k"
        n < 1_000_000 -> "${(n / 1000.0).roundToInt()}k"
        else -> trimmed(n / 1_000_000.0) + "M"
    }
}

/** Rows under the row that started them, each with how deep it sits; a row whose parent is not in the list is a top row. */
internal fun <T> nested(rows: List<T>, id: (T) -> String, parent: (T) -> String?): List<Pair<T, Int>> {
    val ids = rows.map(id).toSet()
    val out = mutableListOf<Pair<T, Int>>()
    fun add(row: T, depth: Int) {
        out += row to depth
        if (depth < 8) rows.filter { parent(it) == id(row) && id(it) != id(row) }.forEach { add(it, depth + 1) }
    }
    rows.filter { p -> parent(p).let { it == null || it !in ids } }.forEach { add(it, 0) }
    // Anything a cycle left out is still shown.
    rows.filter { r -> out.none { id(it.first) == id(r) } }.forEach { out += it to 0 }
    return out
}

@Composable
private fun kindGlyph(kind: TaskKind): ImageVector = when (kind) {
    TaskKind.Agent -> Glyph.sparkles
    TaskKind.Command -> Glyph.terminal
    TaskKind.Other -> Glyph.gear
}

@Composable
private fun unnamed(kind: TaskKind): String = when (kind) {
    TaskKind.Agent -> stringResource(R.string.bg_unnamed_agent)
    TaskKind.Command -> "Bash"
    TaskKind.Other -> stringResource(R.string.bg_unnamed_task)
}

@Composable
private fun totals(tokens: Int?, toolUses: Int?): List<String> = listOfNotNull(
    tokens?.takeIf { it > 0 }?.let { stringResource(R.string.bg_tokens, tokensShort(it)) },
    toolUses?.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.bg_tool_uses, it, it) },
)

/** "2 个子 agent · 1 个后台命令" — what is going, by kind. */
@Composable
internal fun taskCount(tasks: List<BackgroundTask>): String {
    val agents = tasks.count { it.kind == TaskKind.Agent }
    val commands = tasks.count { it.kind == TaskKind.Command }
    val others = tasks.size - agents - commands
    return listOfNotNull(
        if (agents > 0) pluralStringResource(R.plurals.chat_tasks_agents, agents, agents) else null,
        if (commands > 0) pluralStringResource(R.plurals.chat_tasks_commands, commands, commands) else null,
        if (others > 0) pluralStringResource(R.plurals.chat_tasks_others, others, others) else null,
    ).joinToString(" · ")
}

/**
 * Everything the agent runs beside the conversation: what is going (each with
 * its clock, what it has used, what it is doing, and — where the agent can be
 * told to — a key that stops that one alone) and what has ended.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BackgroundSheet(board: BackgroundBoard, stopping: Set<String>, onStop: ((String) -> Unit)?, onClose: () -> Unit) {
    // The clocks tick while the sheet is up.
    val now by produceState(System.currentTimeMillis()) { while (true) { delay(1000); value = System.currentTimeMillis() } }
    var asking by remember { mutableStateOf<BackgroundTask?>(null) }
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Palette.bg) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 28.dp).testTag("background-list"),
            verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.bg_sheet_title), color = Palette.primary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.done), color = Palette.accent, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.align(Alignment.CenterEnd).clip(RoundedCornerShape(8.dp)).clickable(onClick = onClose).padding(8.dp).testTag("background-done"))
            }
            if (board.running.isEmpty() && board.done.isEmpty()) {
                Text(stringResource(R.string.bg_empty), color = Palette.secondary, fontSize = 15.sp, textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(top = 36.dp).testTag("background-empty"))
            }
            if (board.running.isNotEmpty()) {
                TaskSection(stringResource(R.string.bg_running, board.running.size), taskCount(board.running)) {
                    nested(board.running, { it.id }, { it.parentId }).forEachIndexed { i, (task, depth) ->
                        val isStopping = task.id in stopping
                        TaskRow(task.kind, task.description.ifEmpty { unnamed(task.kind) }, depth, first = i == 0, dim = false,
                            wordsTag = "background-running-${task.id}",
                            stop = if (onStop != null && !isStopping) ({ asking = task }) else null, stopTag = "background-stop-${task.id}") {
                            Figures(task.agentType, (listOf(clock((now - task.startedAtMs) / 1000.0)) + totals(task.tokens, task.toolUses)).joinToString(" · "), Palette.secondary)
                            if (isStopping) {
                                Text(stringResource(R.string.bg_stopping), color = Palette.orange, fontSize = 12.sp)
                            } else task.activity?.takeIf { it.isNotEmpty() && it != task.description }?.let {
                                Text(it, color = Palette.tertiary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                            }
                        }
                    }
                }
            }
            if (board.done.isNotEmpty()) {
                TaskSection(stringResource(R.string.bg_ended, board.done.size), null) {
                    nested(board.done, { it.id }, { it.parentId }).forEachIndexed { i, (record, depth) ->
                        val took = clock(record.durationSeconds)
                        val (word, tint) = when (record.status) {
                            "completed" -> stringResource(R.string.bg_done, took) to Palette.green
                            "stopped" -> stringResource(R.string.bg_stopped, took) to Palette.midGray
                            else -> stringResource(R.string.bg_failed, took) to Palette.orange
                        }
                        TaskRow(record.kind, record.description.ifEmpty { unnamed(record.kind) }, depth, first = i == 0, dim = true,
                            wordsTag = "background-ended-${record.id}", stop = null, stopTag = "") {
                            Figures(record.agentType, word, tint, totals(record.tokens, record.toolUses).joinToString("") { " · $it" })
                            record.summary?.takeIf { it.isNotEmpty() }?.let { Text(it, color = Palette.secondary, fontSize = 12.sp, lineHeight = 17.sp, maxLines = 3, overflow = TextOverflow.Ellipsis) }
                        }
                    }
                }
            }
            if (board.running.isNotEmpty()) Text(stringResource(R.string.bg_hint), color = Palette.tertiary, fontSize = 12.sp, lineHeight = 17.sp)
        }
    }
    asking?.let { task ->
        AlertDialog(onDismissRequest = { asking = null }, containerColor = Palette.surface,
            title = { Text(stringResource(R.string.bg_stop_ask, task.description.ifEmpty { unnamed(task.kind) }), color = Palette.primary, fontSize = 17.sp) },
            text = { Text(stringResource(R.string.bg_stop_note), color = Palette.secondary, fontSize = 13.sp, lineHeight = 19.sp) },
            confirmButton = {
                Text(stringResource(R.string.bg_stop), color = Palette.red, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { onStop?.invoke(task.id); asking = null }.padding(10.dp).testTag("background-stop-confirm"))
            },
            dismissButton = {
                Text(stringResource(R.string.cancel), color = Palette.accent, fontSize = 16.sp,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { asking = null }.padding(10.dp))
            })
    }
}

@Composable
private fun TaskSection(title: String, note: String?, rows: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, color = Palette.secondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            if (note != null) Text(note, color = Palette.tertiary, fontSize = 12.sp, maxLines = 1)
        }
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Palette.surface).border(1.dp, Palette.hairline, RoundedCornerShape(12.dp))) { rows() }
    }
}

@Composable
private fun TaskRow(kind: TaskKind, title: String, depth: Int, first: Boolean, dim: Boolean, wordsTag: String,
                    stop: (() -> Unit)?, stopTag: String, lines: @Composable () -> Unit) {
    Column {
        if (!first) Box(Modifier.fillMaxWidth().padding(start = 12.dp).height(0.5.dp).background(Palette.hairline))
        Row(Modifier.fillMaxWidth().padding(start = (12 + minOf(depth, 3) * 22).dp, end = if (stop == null) 12.dp else 4.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(kindGlyph(kind), contentDescription = null, tint = if (dim) Palette.tertiary else Palette.accent, modifier = Modifier.padding(top = 2.dp).size(16.dp))
            Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}.testTag(wordsTag), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(title, color = if (dim) Palette.secondary else Palette.primary, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                lines()
            }
            if (stop != null) {
                val label = stringResource(R.string.bg_stop)
                Box(Modifier.size(36.dp).clip(CircleShape).clickable(onClick = stop).semantics { contentDescription = label }.testTag(stopTag), contentAlignment = Alignment.Center) {
                    Icon(Glyph.stopCircle, contentDescription = null, tint = Palette.secondary, modifier = Modifier.size(22.dp))
                }
            }
        }
    }
}

/** A sub-agent's type as a small badge, then its figures on the same line. */
@Composable
private fun Figures(agentType: String?, lead: String, leadColor: Color, rest: String = "") {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (!agentType.isNullOrEmpty()) {
            Text(agentType, color = Palette.secondary, fontSize = 11.sp, maxLines = 1,
                modifier = Modifier.clip(CircleShape).background(Palette.surface2).padding(horizontal = 6.dp, vertical = 1.5.dp))
        }
        Text(lead, color = leadColor, fontSize = 12.sp, maxLines = 1)
        if (rest.isNotEmpty()) Text(rest, color = Palette.secondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
