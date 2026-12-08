package app.pervio.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pervio.R
import app.pervio.core.chat.ChatGroup
import app.pervio.core.chat.ChatMessage

// What the pages say about a group, in the iOS app's words (GroupView.swift): the
// member's role by its place, one line for where a task or a round stands, the
// row a list shows instead of the members, the rail of rounds, and the picture
// of a mode on the sheet that makes one.

/** A member's role by its key. Two windows have no primary: they are Partner 1 and Partner 2. */
@Composable
internal fun roleName(group: ChatGroup, key: String): String {
    val at = group.keyed.indexOfFirst { it.first == key }
    return when {
        group.isDuo && at >= 0 -> stringResource(R.string.group_partner_n, at + 1)
        key == "p" -> stringResource(R.string.group_primary)
        group.isWatch -> stringResource(R.string.group_watcher)
        else -> stringResource(R.string.group_partner)
    }
}

/** A supervised group in one line, by where its task stands. */
@Composable
internal fun watchStatus(g: ChatGroup): String {
    val t = g.task ?: return stringResource(R.string.group_mode_watch) + " · " + stringResource(R.string.group_watch_no_task)
    val cap = ChatGroup.ROUNDS_CAP
    return stringResource(R.string.group_task_n, t.n) + " · " + when (t.state) {
        "working" -> stringResource(R.string.group_watch_rounds, t.round, cap) + " · " + stringResource(R.string.group_watch_working)
        "reviewing" -> stringResource(R.string.group_watch_rounds, t.round, cap) + " · " + stringResource(R.string.group_watch_reviewing)
        "passed" -> stringResource(R.string.group_watch_passed, t.rounds.size)
        "waiting" -> stringResource(R.string.group_watch_waiting)
        "capped" -> stringResource(R.string.group_watch_capped, cap)
        "failed" -> stringResource(R.string.group_watch_failed)
        "stopped" -> stringResource(R.string.group_watch_stopped, t.round)
        else -> t.state
    }
}

/** Two windows: each one's state — "Partner 1 answering · Partner 2 idle". */
@Composable
internal fun duoStatus(g: ChatGroup): String {
    val parts = ArrayList<String>()
    g.keyed.forEachIndexed { i, (key, _) ->
        val who = stringResource(R.string.group_partner_n, i + 1)
        parts += stringResource(if (g.isLive(key)) R.string.group_duo_answering else R.string.group_duo_idle, who)
    }
    return parts.joinToString(" · ")
}

/** The line above the message field. */
@Composable
internal fun groupStatus(g: ChatGroup): String = when {
    g.isWatch -> watchStatus(g)
    g.isDuo -> duoStatus(g)
    else -> when (g.round.state) {
        "answering" -> stringResource(R.string.group_round, g.round.n) + " · " + stringResource(R.string.group_state_answering, g.round.answers.size, g.keyed.size)
        "synthesizing" -> stringResource(R.string.group_round, g.round.n) + " · " + stringResource(R.string.group_state_synth)
        "done" -> stringResource(R.string.group_round, g.round.n) + " · " + stringResource(R.string.group_state_done)
        else -> stringResource(R.string.group_state_idle)
    }
}

/** What a turn the group delivered was. */
@Composable
internal fun viaLabel(via: String): String = stringResource(when (via) {
    "synth" -> R.string.group_via_synth
    "relay" -> R.string.group_via_relay
    "watcher" -> R.string.group_via_watcher
    "review" -> R.string.group_via_review
    "fix" -> R.string.group_via_fix
    "critique" -> R.string.group_via_critique
    else -> R.string.group_via_human
})

@Composable
private fun modeName(g: ChatGroup): String = stringResource(when {
    g.isWatch -> R.string.group_mode_watch
    g.isDuo -> R.string.group_mode_duo
    else -> R.string.group_mode_parallel
})

/**
 * A group as one row of a list of conversations: who is in it and where it
 * stands. Its members are not listed beside it — leaving the group never
 * leaves two loose conversations behind in the list.
 */
@Composable
internal fun GroupRow(group: ChatGroup, modifier: Modifier = Modifier, onOpen: () -> Unit) {
    val waiting = group.task?.state == "waiting"
    val subtitle = when {
        group.isWatch && waiting -> stringResource(R.string.group_needs_you) + " · " + group.task?.question.orEmpty()
        group.isWatch -> watchStatus(group)
        group.isDuo -> duoStatus(group)
        group.round.text.isEmpty() -> stringResource(R.string.group_state_idle)
        else -> stringResource(R.string.group_round, group.round.n) + " · " + group.round.text
    }
    Row(modifier.fillMaxWidth().clickable(onClick = onOpen).padding(horizontal = 14.dp, vertical = 10.dp).semantics(mergeDescendants = true) {}.testTag("group-row"),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(28.dp).clip(CircleShape).background(Palette.accent.copy(alpha = 0.2f)), contentAlignment = Alignment.Center) {
            Icon(Glyph.people, contentDescription = null, tint = Palette.accent, modifier = Modifier.size(15.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(modeName(group) + " · " + stringResource(R.string.group_row_title, group.keyed.joinToString(" × ") { it.second.backend }),
                color = Palette.primary, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, color = if (waiting) Palette.accent else Palette.secondary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("group-row-status"))
        }
        if (group.isActive) CircularProgressIndicator(Modifier.size(16.dp).testTag("group-row-busy"), color = Palette.secondary, strokeWidth = 2.dp)
    }
}

/**
 * A turn the GROUP put into a conversation — a request to write the round up,
 * a review sheet, a hand-off to judge — and not the person's own words. One
 * centred line naming what it was; the text is behind a tap. As a bubble it
 * read as something the person had sent and could not remember.
 */
@Composable
internal fun GroupInjectedRow(message: ChatMessage) {
    var open by rememberSaveable(message.id) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.clip(CircleShape).background(Palette.surface).border(1.dp, Palette.hairline, CircleShape).clickable { open = !open }
            .padding(horizontal = 10.dp, vertical = 5.dp).testTag("group-injected"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            // The gray dot: a message in flight, the mark the mode pictures use.
            Box(Modifier.size(6.dp).clip(CircleShape).background(Palette.secondary))
            Text(stringResource(R.string.group_injected_line, viaLabel(message.via.orEmpty())), color = Palette.secondary, fontSize = 11.sp)
            Icon(if (open) Glyph.chevronUp else Glyph.chevronDown, contentDescription = null, tint = Palette.secondary, modifier = Modifier.size(10.dp))
        }
        if (open) SelectionContainer {
            Text(message.text, color = Palette.secondary, fontSize = 12.sp, lineHeight = 17.sp,
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Palette.surface).padding(10.dp).testTag("group-injected-text"))
        }
    }
}

/** One line that visibly moves while the primary writes the round up, so that nothing happening never reads as done. */
@Composable
internal fun SynthPulseBar(text: String) {
    val slide by rememberInfiniteTransition(label = "synth").animateFloat(0f, 1f, infiniteRepeatable(tween(1100), RepeatMode.Reverse), label = "synth-slide")
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Palette.accent.copy(alpha = 0.08f)).padding(10.dp).testTag("group-synth-running"),
        verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CircularProgressIndicator(Modifier.size(14.dp), color = Palette.accent, strokeWidth = 2.dp)
            Text(text, color = Palette.accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
        Canvas(Modifier.fillMaxWidth().height(3.dp)) {
            val r = CornerRadius(size.height / 2)
            drawRoundRect(Palette.accent.copy(alpha = 0.18f), cornerRadius = r)
            drawRoundRect(Palette.accent, topLeft = Offset(size.width * 0.7f * slide, 0f), size = Size(size.width * 0.3f, size.height), cornerRadius = r)
        }
    }
}

// ---- the rail of rounds

private enum class SegState { Pending, Running, Done }

/** One segment of a round's cell: filled when done, striped while running, an outline before. */
@Composable
private fun Seg(state: SegState, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.height(7.dp)) {
        val r = CornerRadius(3.dp.toPx())
        if (state == SegState.Done) drawRoundRect(color, cornerRadius = r)
        drawRoundRect(if (state == SegState.Pending) Palette.hairline else color, cornerRadius = r, style = Stroke(1.dp.toPx()))
        if (state == SegState.Running) {
            val bar = 3.dp.toPx(); val step = 6.dp.toPx(); val inset = 1.dp.toPx()
            var x = step / 2
            while (x + bar <= size.width - inset) {
                drawRoundRect(color, topLeft = Offset(x, inset * 2), size = Size(bar, size.height - inset * 4), cornerRadius = CornerRadius(1.dp.toPx()))
                x += step
            }
        }
    }
}

/**
 * Where it is, at a glance. Under watch: three cells, one per round a task may
 * take, each with the primary's segment and the watcher's and the verdict word
 * below. In a brainstorm: one cell for the round — each member, then the
 * write-up.
 */
@Composable
internal fun RoundRail(group: ChatGroup) {
    if (group.isWatch) {
        Row(Modifier.fillMaxWidth().testTag("group-rail"), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for (i in 1..ChatGroup.ROUNDS_CAP) WatchCell(group, i, Modifier.weight(1f))
        }
    } else if (!group.isDuo && group.round.n > 0) {
        val r = group.round
        RailCell(stringResource(R.string.group_round, r.n), current = false, modifier = Modifier.fillMaxWidth().testTag("group-rail"),
            word = when (r.state) {
                "answering" -> stringResource(R.string.group_state_answering, r.answers.size, group.keyed.size)
                "synthesizing" -> stringResource(R.string.group_state_synth)
                "done" -> stringResource(R.string.group_state_done)
                else -> " "
            }, wordColor = Palette.secondary) {
            for ((key, _) in group.keyed) {
                val state = if (key in r.answers) SegState.Done else if (r.runs[key].isNullOrEmpty()) SegState.Pending else SegState.Running
                Seg(state, if (key == "p") Palette.accent else Palette.primary, Modifier.weight(1f))
            }
            if (group.autoSynth) {
                val state = if (r.state == "done" && r.synth.isNotEmpty()) SegState.Done else if (r.state == "synthesizing") SegState.Running else SegState.Pending
                Seg(state, Palette.accent.copy(alpha = 0.6f), Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun WatchCell(group: ChatGroup, i: Int, modifier: Modifier) {
    val t = group.task
    val r = t?.rounds?.firstOrNull { it.round == i }
    val current = t?.isBusy == true && t.round == i
    val primary = if (r == null) SegState.Pending else if (t?.state == "working" && current) SegState.Running else SegState.Done
    val watcher = if (r == null || r.w.isEmpty()) SegState.Pending else if (t?.state == "reviewing" && current) SegState.Running else SegState.Done
    val verdict = r?.verdict.orEmpty()
    val word = when {
        current -> stringResource(if (t?.state == "working") R.string.group_watch_working else R.string.group_watch_reviewing)
        verdict == "通过" -> stringResource(R.string.group_verdict_pass)
        verdict == "继续" -> stringResource(R.string.group_verdict_go)
        verdict == "需要你" -> stringResource(R.string.group_verdict_ask)
        t?.state == "failed" && r != null && verdict.isEmpty() -> stringResource(R.string.group_watch_failed)
        else -> " "
    }
    RailCell(stringResource(R.string.group_round, i), current, modifier.testTag("group-rail-$i"), word,
        wordColor = when (verdict) { "需要你" -> Palette.accent; "通过" -> Palette.green; else -> Palette.secondary }) {
        Seg(primary, Palette.accent, Modifier.weight(1f))
        Seg(watcher, Palette.primary, Modifier.weight(1f))
    }
}

@Composable
private fun RailCell(title: String, current: Boolean, modifier: Modifier, word: String, wordColor: Color, segments: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    val shape = RoundedCornerShape(7.dp)
    Column(modifier.clip(shape).background(Palette.surface).border(1.dp, if (current) Palette.accent else Color.Transparent, shape)
        .padding(horizontal = 6.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(title, color = Palette.secondary, fontSize = 9.5.sp, lineHeight = 12.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(3.dp), content = segments)
        Text(word, color = wordColor, fontSize = 9.5.sp, lineHeight = 12.sp, fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace, maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("group-rail-word"))
    }
}

// ---- the picture of a mode

private enum class NodeFill { Accent, Ink, Outline }
private class DiagNode(val id: String, val label: String, val x: Float, val y: Float, val fill: NodeFill = NodeFill.Outline, val sub: String? = null)
private class DiagEdge(val from: String, val to: String, val dashed: Boolean = false, val phase: Float = 0f, val label: String? = null,
                       val lx: Float = 0f, val ly: Float = 0f, /** Sideways, so two lines between one pair of nodes do not lie on each other. */ val dx: Dp = 0.dp)

/**
 * A mode as a picture: who speaks to whom, with dots moving the way the words
 * do. Orange is the primary, white the partner or the watcher, an outline the
 * person and what comes out; a solid line is travelled every round, a dashed
 * one only on a condition or on the person's tap.
 */
@Composable
internal fun GroupModeDiagram(mode: String, primaryEngine: String, partnerEngine: String, modifier: Modifier = Modifier) {
    val you = stringResource(R.string.diag_you)
    val nodes = when (mode) {
        "watch" -> listOf(DiagNode("you", you, 0.12f, 0.5f), DiagNode("p", stringResource(R.string.group_primary), 0.48f, 0.2f, NodeFill.Accent),
            DiagNode("w", stringResource(R.string.group_watcher), 0.48f, 0.8f, NodeFill.Ink), DiagNode("out", stringResource(R.string.diag_verdict), 0.86f, 0.5f))
        "duo" -> listOf(DiagNode("p", stringResource(R.string.group_partner_n, 1), 0.27f, 0.3f, NodeFill.Accent, primaryEngine),
            DiagNode("m", stringResource(R.string.group_partner_n, 2), 0.73f, 0.3f, NodeFill.Ink, partnerEngine), DiagNode("you", you, 0.5f, 0.82f))
        else -> listOf(DiagNode("you", you, 0.12f, 0.5f), DiagNode("p", stringResource(R.string.group_primary), 0.46f, 0.2f, NodeFill.Accent),
            DiagNode("m", stringResource(R.string.group_partner), 0.46f, 0.8f, NodeFill.Ink), DiagNode("out", stringResource(R.string.diag_conclusion), 0.86f, 0.5f, NodeFill.Accent))
    }
    val edges = when (mode) {
        "watch" -> listOf(DiagEdge("you", "p", label = stringResource(R.string.diag_task), lx = 0.27f, ly = 0.26f),
            DiagEdge("p", "w", phase = 0.33f, label = stringResource(R.string.diag_result), lx = 0.6f, ly = 0.52f, dx = 7.dp),
            DiagEdge("w", "p", dashed = true, phase = 0.66f, label = stringResource(R.string.diag_feedback), lx = 0.35f, ly = 0.58f, dx = (-7).dp),
            DiagEdge("w", "out", phase = 0.5f))
        "duo" -> listOf(DiagEdge("you", "p", label = stringResource(R.string.diag_say), lx = 0.32f, ly = 0.66f),
            DiagEdge("you", "m", phase = 0.5f, label = stringResource(R.string.diag_say), lx = 0.68f, ly = 0.66f),
            DiagEdge("m", "p", dashed = true, phase = 0.25f, label = stringResource(R.string.diag_critique), lx = 0.5f, ly = 0.1f),
            DiagEdge("p", "m", dashed = true, phase = 0.75f))
        else -> listOf(DiagEdge("you", "p", label = stringResource(R.string.diag_ask), lx = 0.27f, ly = 0.26f),
            DiagEdge("you", "m", label = stringResource(R.string.diag_ask), lx = 0.27f, ly = 0.78f),
            DiagEdge("p", "out", phase = 0.5f, label = stringResource(R.string.diag_answer), lx = 0.68f, ly = 0.26f),
            DiagEdge("m", "out", phase = 0.5f, label = stringResource(R.string.diag_answer), lx = 0.68f, ly = 0.78f))
    }
    val t by rememberInfiniteTransition(label = "mode").animateFloat(0f, 1f, infiniteRepeatable(tween(2600, easing = LinearEasing)), label = "mode-t")
    // A picture for the eye; the sentence under it says the same to a screen reader.
    BoxWithConstraints(modifier.testTag("group-diagram").clearAndSetSemantics {}) {
        val w = maxWidth; val h = maxHeight
        val at = nodes.associate { it.id to (w * it.x to h * it.y) }
        Canvas(Modifier.fillMaxSize()) {
            for (e in edges) {
                val a = at[e.from] ?: continue; val b = at[e.to] ?: continue
                val from = Offset((a.first + e.dx).toPx(), a.second.toPx()); val to = Offset((b.first + e.dx).toPx(), b.second.toPx())
                drawLine(Palette.hairline, from, to, strokeWidth = 1.5.dp.toPx(),
                    pathEffect = if (e.dashed) PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())) else null)
                val f = (t + e.phase) % 1f
                drawCircle(Palette.secondary, radius = 3.dp.toPx(), center = Offset(from.x + (to.x - from.x) * f, from.y + (to.y - from.y) * f))
            }
        }
        for (e in edges) e.label?.let { label ->
            Centered(w * e.lx, h * e.ly) { Text(label, color = Palette.secondary, fontSize = 9.5.sp, lineHeight = 12.sp, fontFamily = FontFamily.Monospace, maxLines = 1, softWrap = false) }
        }
        for (n in nodes) {
            val (fill, ink) = when (n.fill) {
                NodeFill.Accent -> Palette.accent to Color.White
                NodeFill.Ink -> Palette.primary to Palette.bg
                NodeFill.Outline -> Palette.surface2 to Palette.primary
            }
            Centered(at.getValue(n.id).first, at.getValue(n.id).second) {
                Column(Modifier.clip(CircleShape).background(fill).border(1.dp, if (n.fill == NodeFill.Outline) Palette.hairline else Color.Transparent, CircleShape)
                    .padding(horizontal = 10.dp, vertical = if (n.sub == null) 5.dp else 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(n.label, color = ink, fontSize = 11.sp, lineHeight = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                    n.sub?.let { Text(it, color = ink.copy(alpha = 0.85f), fontSize = 9.sp, lineHeight = 11.sp, fontFamily = FontFamily.Monospace, maxLines = 1, softWrap = false) }
                }
            }
        }
    }
}

/** [content] with its middle at ([x], [y]) of the box it is in. */
@Composable
private fun Centered(x: Dp, y: Dp, content: @Composable () -> Unit) {
    Layout(content, Modifier.offset(x, y)) { measurables, _ ->
        val placed = measurables.map { it.measure(androidx.compose.ui.unit.Constraints()) }
        layout(0, 0) { placed.forEach { it.place(-it.width / 2, -it.height / 2) } }
    }
}
