package app.pervio.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pervio.R
import app.pervio.core.chat.ChatGroup
import app.pervio.core.chat.Conversation
import app.pervio.core.chat.ModelMenu
import app.pervio.core.sessions.AgentBackend

/** What a group's page can ask of whoever shows it. */
class GroupActions(
    val back: () -> Unit,
    val draft: (String) -> Unit,
    /** Send what is typed (and attached) to everyone ("all") or to one member by its key. */
    val send: (to: String) -> Unit,
    /** Two windows: hand the first the other's last reply to judge. */
    val critique: (by: String, of: String) -> Unit,
    val stop: () -> Unit,
    /** One member's model, level, permission or sandbox, from its next run on. */
    val setMember: (key: String, fields: Map<String, String>) -> Unit,
    val disband: () -> Unit,
    /** A task that ran out of rounds: go on from the watcher's last word. */
    val again: () -> Unit,
    /** The round has its conclusion: the primary's own conversation, with its own permissions, is where it is acted on. */
    val openPrimary: () -> Unit,
)

/**
 * A group, laid out as the iOS app's page is (GroupView.swift). A row of
 * chips names every member — the primary in the accent colour — and picks the
 * pane; the panes are the members' real conversations, one above the other or
 * one at a time; and ONE strip at the bottom is the only place to type, with
 * a chip for who it goes to: everyone (a round) or one member (a private
 * word). [panes]: each member's conversation by its key, null while it has none.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun GroupScreen(
    ui: GroupUi, panes: Map<String, ChatUi?>, paneActions: (String) -> ChatActions,
    composer: ChatUi, composerOn: ChatActions, on: GroupActions,
    menu: ModelMenu = ModelMenu(), focus: String? = null,
) {
    val group = ui.group ?: return
    val members = group.keyed
    var page by rememberSaveable(group.id) { mutableIntStateOf(members.indexOfFirst { it.first == focus }.coerceAtLeast(0)) }
    // A brainstorm and two windows are for seeing both answers at once; a supervised task is read one at a time.
    var split by rememberSaveable(group.id) { mutableStateOf(!group.isWatch) }
    // Under watch there is no "everyone": a message is a task for the primary.
    var target by rememberSaveable(group.id) { mutableStateOf(if (group.isWatch) "p" else "all") }
    var confirmDisband by remember { mutableStateOf(false) }
    var configMember by remember { mutableStateOf<String?>(null) }
    var pickingContext by rememberSaveable { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().background(Palette.bg).safeDrawingPadding().imePadding().testTag("group-page")) {
        TopBar(group, split, on.back, toggleSplit = { split = !split }, openConfig = { configMember = it }, disband = { confirmDisband = true })
        ChipBar(group, page) { i -> if (page == i) configMember = members[i].first else page = i }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (split) SplitPanes(group, page, panes, paneActions)
            else {
                val pager = rememberPagerState(initialPage = page) { members.size }
                // The chips move the pager and a swipe moves the chips.
                LaunchedEffect(page) { if (pager.currentPage != page) pager.animateScrollToPage(page) }
                LaunchedEffect(pager.settledPage) { page = pager.settledPage }
                HorizontalPager(pager, Modifier.fillMaxSize().testTag("group-pager")) { i -> Pane(group, members[i].first, members[i].second, split = false, panes, paneActions) }
            }
        }
        Strip(ui, group, target, { target = it }, composer, composerOn, on, pickContext = { pickingContext = true })
    }

    if (pickingContext) composerOn.context?.let { source -> ContextFrom(composer, composerOn, source, group.dir, null) { pickingContext = false } }
    composer.linkQuestion?.let { LinkQuestionDialog(it, composerOn.answerLink) }
    composer.files?.let { FilesFrom(composer, composerOn, it) }
    configMember?.let { key -> members.firstOrNull { it.first == key }?.let { MemberSettings(it.second, menu, onDone = { fields -> configMember = null; if (fields.isNotEmpty()) on.setMember(key, fields) }) } }
    if (confirmDisband) AlertDialog(
        onDismissRequest = { confirmDisband = false }, containerColor = Palette.surface,
        title = { Text(stringResource(R.string.group_close), color = Palette.primary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold) },
        text = { Text(stringResource(R.string.group_close_confirm), color = Palette.secondary, fontSize = 14.sp, lineHeight = 20.sp) },
        confirmButton = { DialogWord(stringResource(R.string.group_close), Palette.red, "group-disband-confirm", bold = true) { confirmDisband = false; on.disband() } },
        dismissButton = { DialogWord(stringResource(R.string.cancel), Palette.accent, "group-disband-cancel") { confirmDisband = false } },
    )
}

@Composable
private fun TopBar(group: ChatGroup, split: Boolean, back: () -> Unit, toggleSplit: () -> Unit, openConfig: (String) -> Unit, disband: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp)) {
        val backLabel = stringResource(R.string.chat_back)
        Box(Modifier.align(Alignment.CenterStart).size(38.dp, 44.dp).clip(CircleShape).clickable(onClick = back).semantics { contentDescription = backLabel }.testTag("group-back-key"),
            contentAlignment = Alignment.Center) { Icon(Glyph.chevronLeft, contentDescription = null, tint = Palette.primary, modifier = Modifier.size(24.dp)) }
        Text(stringResource(R.string.group_title), color = Palette.primary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.align(Alignment.Center).testTag("group-title"))
        Box(Modifier.align(Alignment.CenterEnd)) {
            val more = stringResource(R.string.group_more)
            Box(Modifier.size(44.dp).clip(CircleShape).clickable { open = true }.semantics { contentDescription = more }.testTag("group-menu"), contentAlignment = Alignment.Center) {
                Icon(Glyph.ellipsisCircle, contentDescription = null, tint = Palette.accent, modifier = Modifier.size(24.dp))
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                MenuRow(stringResource(if (split) R.string.group_pager else R.string.group_split), if (split) Glyph.onePane else Glyph.splitRows, "group-menu-split") { open = false; toggleSplit() }
                HorizontalDivider(color = Palette.hairline)
                for ((key, m) in group.keyed) {
                    MenuRow(stringResource(R.string.group_member_settings, roleName(group, key) + " " + m.backend), Glyph.sliders, "group-menu-settings-$key") { open = false; openConfig(key) }
                }
                HorizontalDivider(color = Palette.hairline)
                MenuRow(stringResource(R.string.group_close), Glyph.xCircle, "group-menu-disband", Palette.red) { open = false; disband() }
            }
        }
    }
}

@Composable
private fun MenuRow(label: String, glyph: ImageVector, tag: String, color: Color = Palette.primary, onClick: () -> Unit) {
    DropdownMenuItem(text = { Text(label, color = color) }, modifier = Modifier.testTag(tag),
        leadingIcon = { Icon(glyph, contentDescription = null, tint = if (color == Palette.primary) Palette.secondary else color, modifier = Modifier.size(18.dp)) }, onClick = onClick)
}

/**
 * Who is in the group and whose pane is in view. The chip you are ON is
 * filled — the primary in the accent colour, a partner in the text colour —
 * and the others are outlines. Tapping the chip you are already on opens that
 * member's settings, which the small sliders on it say.
 */
@Composable
private fun ChipBar(group: ChatGroup, page: Int, onTap: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().background(Palette.surface).horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        group.keyed.forEachIndexed { i, (key, m) ->
            val chosen = page == i
            val primary = key == "p"
            val role = if (primary) Palette.accent else Palette.primary
            val ink = if (chosen) (if (primary) Color.White else Palette.bg) else (if (primary) Palette.accent else Palette.secondary)
            Row(Modifier.clip(CircleShape).background(if (chosen) role else Color.Transparent)
                .border(1.dp, if (chosen) Color.Transparent else if (primary) Palette.accent.copy(alpha = 0.6f) else Palette.hairline, CircleShape)
                .clickable { onTap(i) }.padding(horizontal = 11.dp, vertical = 7.dp).semantics(mergeDescendants = true) { selected = chosen }.testTag("group-chip-$key"),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                AgentMark(m.agent, 14.dp, Modifier.alpha(if (chosen) 1f else 0.7f), tint = if (chosen) ink else null)
                Text(roleName(group, key), color = ink, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                Text(m.backend, color = ink, fontSize = 12.sp, maxLines = 1)
                when {
                    // A round going: who has answered, who has not yet.
                    group.round.state == "answering" -> Icon(if (key in group.round.answers) Glyph.checkCircle else Glyph.dottedCircle,
                        contentDescription = if (key in group.round.answers) "answered" else "answering", tint = ink, modifier = Modifier.size(12.dp))
                    group.isLive(key) -> CircularProgressIndicator(Modifier.size(11.dp), color = ink, strokeWidth = 1.5.dp)
                    chosen -> Icon(Glyph.sliders, contentDescription = null, tint = ink.copy(alpha = 0.8f), modifier = Modifier.size(12.dp))
                }
            }
        }
    }
}

/** Both answers at once: the primary and the chosen partner (or the first), one above the other — side by side when the page is wider than tall. */
@Composable
private fun SplitPanes(group: ChatGroup, page: Int, panes: Map<String, ChatUi?>, paneActions: (String) -> ChatActions) {
    val members = group.keyed
    val second = if (page == 0) minOf(1, members.size - 1) else page
    BoxWithConstraints(Modifier.fillMaxSize().testTag("group-split")) {
        if (maxWidth > maxHeight) Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            Box(Modifier.weight(1f).fillMaxHeight()) { Pane(group, members[0].first, members[0].second, split = true, panes, paneActions) }
            if (members.size > 1) Box(Modifier.weight(1f).fillMaxHeight()) { Pane(group, members[second].first, members[second].second, split = true, panes, paneActions) }
        } else Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Box(Modifier.weight(1f).fillMaxWidth()) { Pane(group, members[0].first, members[0].second, split = true, panes, paneActions) }
            if (members.size > 1) Box(Modifier.weight(1f).fillMaxWidth()) { Pane(group, members[second].first, members[second].second, split = true, panes, paneActions) }
        }
    }
}

/**
 * One member: its real conversation — live, with its questions to answer —
 * under a hairline naming it when two are in view. A member new to the group
 * has no conversation until its first run has made one; until then the pane
 * says what is happening rather than sitting empty.
 */
@Composable
private fun Pane(group: ChatGroup, key: String, m: ChatGroup.Member, split: Boolean, panes: Map<String, ChatUi?>, paneActions: (String) -> ChatActions) {
    Column(Modifier.fillMaxSize().testTag("group-pane-$key")) {
        if (split) Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.size(6.dp).clip(CircleShape).background(if (key == "p") Palette.accent else Palette.secondary))
            Text(roleName(group, key) + " · " + m.backend, color = Palette.secondary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("group-pane-name"))
            if (group.isLive(key)) {
                CircularProgressIndicator(Modifier.size(10.dp), color = Palette.secondary, strokeWidth = 1.5.dp)
                Text(stringResource(R.string.group_duo_answering_word), color = Palette.secondary, fontSize = 11.sp)
            }
        }
        val pane = panes[key]
        if (m.session.isEmpty()) {
            val answering = (group.round.isBusy && !group.round.runs[key].isNullOrEmpty()) || (key != "p" && group.task?.state == "reviewing")
                || (key == "p" && group.task?.state == "working") || group.isLive(key)
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically)) {
                if (answering) {
                    CircularProgressIndicator(Modifier.size(30.dp), color = Palette.secondary, strokeWidth = 3.dp)
                    Text(stringResource(R.string.group_pane_answering), color = Palette.secondary, fontSize = 12.sp, modifier = Modifier.testTag("group-pane-answering"))
                } else {
                    Icon(Glyph.bubbles, contentDescription = null, tint = Palette.tertiary, modifier = Modifier.size(40.dp))
                    Text(stringResource(R.string.group_state_idle), color = Palette.secondary, fontSize = 12.sp, modifier = Modifier.testTag("group-pane-idle"))
                }
            }
        } else if (pane == null || pane.conversation.sessionId != m.session) {
            // Its conversation exists and is being opened.
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(22.dp), color = Palette.secondary, strokeWidth = 2.dp) }
        } else ChatPane(pane, paneActions(key), Modifier.fillMaxSize())
    }
}

/** A member's settings, in the conversation's own settings sheet. What was changed goes to the computer when the sheet closes. */
@Composable
private fun MemberSettings(m: ChatGroup.Member, menu: ModelMenu, onDone: (Map<String, String>) -> Unit) {
    val codex = m.agent == AgentBackend.Codex
    val before = remember(m) { Triple(m.model.orEmpty(), m.effort.orEmpty(), if (codex) m.sandbox ?: "workspace-write" else m.perm ?: "auto") }
    var model by remember(m) { mutableStateOf(before.first) }
    var effort by remember(m) { mutableStateOf(before.second) }
    var access by remember(m) { mutableStateOf(before.third) }
    val shown = ChatUi(conversation = Conversation(sessionId = m.session.ifEmpty { "member" }), agent = m.agent, permissionMode = if (codex) "auto" else access,
        config = ChatConfig(model = model, effort = effort, codexSandbox = if (codex) access else "danger-full-access", codexReviewer = "auto"))
    val edits = remember(m) {
        ChatActions(back = {}, draft = {}, send = {}, stop = {}, answer = { _, _ -> }, runMode = {}, permissionMode = { access = it }, agent = {}, reconnect = {}, dismissNotice = {},
            model = { model = it }, effort = { effort = it }, codexMode = { sandbox, _ -> access = sandbox })
    }
    ConfigSheet(shown, menu, edits, memberMode = true) {
        val fields = LinkedHashMap<String, String>()
        if (model != before.first) fields["model"] = model
        if (effort != before.second) fields["effort"] = effort
        if (access != before.third) fields[if (codex) "sandbox" else "perm"] = access
        onDone(fields)
    }
}

// ---- the one message strip

@Composable
private fun Strip(ui: GroupUi, group: ChatGroup, target: String, setTarget: (String) -> Unit, composer: ChatUi, composerOn: ChatActions, on: GroupActions, pickContext: () -> Unit) {
    val waiting = group.task?.state == "waiting"
    var wfOpen by rememberSaveable { mutableStateOf(false) }
    // Mid-loop under watch the field is closed: only Stop works.
    val loopBusy = group.isWatch && group.task?.isBusy == true
    val targetBusy = group.isDuo && (if (target == "all") group.duoActive else group.isLive(target))
    val canSend = !(ui.draft.isBlank() && composer.attachments.isEmpty()) && composer.uploading == null && !ui.sending && !loopBusy
        && !(target == "all" && group.round.isBusy) && !targetBusy
    // Short on height (a phone on its side): the rail goes first; the status line says the same in words.
    val roomy = LocalConfiguration.current.screenHeightDp >= 480
    Column(Modifier.fillMaxWidth().drawBehind { drawLine(Palette.hairline, Offset(0f, 0f), Offset(size.width, 0f), 1.dp.toPx()) }.background(Palette.bg)
        .padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        TaskBanner(group, on)
        SynthCard(group, compact = !roomy, on.openPrimary)
        if (group.isBrainstorm && group.round.state == "synthesizing") SynthPulseBar(stringResource(R.string.group_synth_running))
        // Two or more members can change the same folder at once: said, not prevented.
        if (group.writers.size >= 2) Row(Modifier.fillMaxWidth().testTag("group-writers-warn"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(Glyph.warning, contentDescription = null, tint = Palette.orange, modifier = Modifier.size(12.dp))
            Text(stringResource(R.string.group_writable_warn), color = Palette.orange, fontSize = 11.sp)
        }
        if (roomy) RoundRail(group)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (ui.busy) CircularProgressIndicator(Modifier.size(14.dp).testTag("group-busy"), color = Palette.secondary, strokeWidth = 2.dp)
            Text(groupStatus(group), color = if (waiting) Palette.accent else Palette.secondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).testTag("group-status"))
            if (group.isWatch || group.isDuo) {
                if (group.task?.isBusy == true || group.duoActive) {
                    val shape = RoundedCornerShape(7.dp)
                    Row(Modifier.clip(shape).background(Palette.red.copy(alpha = 0.15f)).clickable(onClick = on.stop).padding(horizontal = 9.dp, vertical = 4.dp).testTag("group-stop"),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Icon(Glyph.stop, contentDescription = null, tint = Palette.red, modifier = Modifier.size(12.dp))
                        Text(stringResource(R.string.group_stop), color = Palette.red, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            } else if (group.autoSynth) Text(stringResource(R.string.group_auto_synth), color = Palette.tertiary, fontSize = 11.sp)
        }
        ui.problem?.let { Text(problemText(it), color = Palette.orange, fontSize = 11.sp, lineHeight = 15.sp, modifier = Modifier.testTag("group-problem")) }
        AttachmentStrip(composer, composerOn)
        if (wfOpen) WfPanel(composer, composerOn, Modifier.padding(bottom = 2.dp)) { wfOpen = false }
        if (group.isDuo && group.keyed.size > 1) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val other = group.keyed[1].first
            CritiqueKey(ui, group, by = "p", of = other, on)
            CritiqueKey(ui, group, by = other, of = "p", on)
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            TargetChip(group, target, setTarget)
            PlusKey(composerOn, pickContext)
            WfKey(lit = wfOpen || composer.workflows) { wfOpen = !wfOpen; if (wfOpen) composerOn.loadWfTemplates() }
            val shape = RoundedCornerShape(22.dp)
            Row(Modifier.weight(1f).clip(shape).background(Palette.surface).border(1.dp, if (waiting) Palette.accent else Palette.hairline, shape)
                .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.Bottom) {
                Box(Modifier.weight(1f).padding(vertical = 5.dp)) {
                    if (ui.draft.isEmpty()) Text(fieldPrompt(group, target, loopBusy), color = Palette.secondary, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("group-prompt"))
                    BasicTextField(ui.draft, on.draft, enabled = !loopBusy, textStyle = TextStyle(color = Palette.primary, fontSize = 16.sp, lineHeight = 22.sp),
                        cursorBrush = SolidColor(Palette.accent), modifier = Modifier.fillMaxWidth().heightIn(max = 116.dp).testTag("group-input"))
                }
                Spacer(Modifier.width(6.dp))
                val label = stringResource(R.string.chat_send)
                RoundKey(Glyph.arrowUp, if (canSend) Palette.accent else Palette.surface2, if (canSend) Palette.primary else Palette.secondary,
                    modifier = Modifier.clip(CircleShape).clickable(enabled = canSend) { on.send(target) }.semantics { contentDescription = label }.testTag("group-send"))
            }
        }
    }
}

@Composable
private fun problemText(problem: GroupProblem): String = when (problem) {
    GroupProblem.RoundBusy -> stringResource(R.string.group_round_busy)
    GroupProblem.MemberBusy -> stringResource(R.string.group_member_busy)
    GroupProblem.LoopRunning -> stringResource(R.string.group_loop_running)
    GroupProblem.NothingToCritique -> stringResource(R.string.group_nothing_to_critique)
    GroupProblem.NotSent -> stringResource(R.string.group_send_failed)
    GroupProblem.Unreachable -> stringResource(R.string.home_failed_unreachable)
    is GroupProblem.Said -> problem.text
}

@Composable
private fun targetLabel(group: ChatGroup, target: String): String =
    if (target == "all" || group.keyed.none { it.first == target }) stringResource(if (group.isDuo) R.string.group_to_both else R.string.group_to_all) else roleName(group, target)

@Composable
private fun fieldPrompt(group: ChatGroup, target: String, loopBusy: Boolean): String = when {
    loopBusy -> stringResource(R.string.group_loop_running)
    group.isDuo && target == "all" -> stringResource(R.string.group_ask_both)
    group.isDuo && group.isLive(target) -> stringResource(R.string.group_member_busy)
    target == "all" -> stringResource(R.string.group_ask_all)
    // A task waiting on the person: what is typed is the answer to the watcher's question.
    group.isWatch && target == "p" -> stringResource(if (group.task?.state == "waiting") R.string.group_answer_it else R.string.group_ask_worker)
    else -> stringResource(R.string.group_to_one, targetLabel(group, target)) + "…"
}

/** Who the next message goes to. Short on purpose: the row also holds the +, and the field. */
@Composable
private fun TargetChip(group: ChatGroup, target: String, setTarget: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val all = target == "all"
    Box(Modifier.padding(bottom = 4.dp)) {
        Row(Modifier.height(34.dp).clip(CircleShape).background(if (all) Palette.accent else Palette.surface2).border(1.dp, if (all) Palette.accent else Palette.hairline, CircleShape)
            .clickable { open = true }.padding(horizontal = 10.dp).semantics(mergeDescendants = true) {}.testTag("group-target"),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Icon(if (all) Glyph.people else Glyph.person, contentDescription = null, tint = if (all) Color.White else Palette.primary, modifier = Modifier.size(13.dp))
            Text(targetLabel(group, target), color = if (all) Color.White else Palette.primary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            if (!group.isWatch) {
                MenuRow(stringResource(if (group.isDuo) R.string.group_to_both else R.string.group_to_all), Glyph.people, "group-target-all") { open = false; setTarget("all") }
                HorizontalDivider(color = Palette.hairline)
            }
            for ((key, m) in group.keyed) {
                MenuRow(stringResource(R.string.group_to_one, roleName(group, key) + " " + m.backend), if (key == "p") Glyph.star else Glyph.person, "group-target-$key") { open = false; setTarget(key) }
            }
        }
    }
}

/** Two windows' one push: enabled once the other side has replied and this side is free. Whatever is typed goes along as the person's note. */
@Composable
private fun CritiqueKey(ui: GroupUi, group: ChatGroup, by: String, of: String, on: GroupActions) {
    val enabled = group.hasReply(of) && !group.isLive(by) && !ui.sending
    val shape = RoundedCornerShape(7.dp)
    Row(Modifier.alpha(if (enabled) 1f else 0.4f).clip(shape).background(Palette.surface2).clickable(enabled = enabled) { on.critique(by, of) }
        .padding(horizontal = 9.dp, vertical = 5.dp).semantics(mergeDescendants = true) {}.testTag("group-critique-$by"),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Icon(Glyph.textBubble, contentDescription = null, tint = Palette.accent, modifier = Modifier.size(12.dp))
        Text(stringResource(R.string.group_critique, roleName(group, by), roleName(group, of)), color = Palette.accent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

/**
 * How a supervised task ended, kept above the rail until it is dismissed: the
 * watcher's question (needs you), its summary (passed), its last word with
 * "3 more rounds" (not passed in three), or what went wrong. Mid-loop nothing
 * is shown here: the rail says where it is.
 */
@Composable
private fun TaskBanner(group: ChatGroup, on: GroupActions) {
    val t = group.task ?: return
    var dismissed by rememberSaveable(group.id) { mutableIntStateOf(0) }
    var expanded by rememberSaveable(group.id) { mutableStateOf(false) }
    if (!group.isWatch || t.isBusy || t.n == dismissed || t.state == "stopped" || t.state.isEmpty()) return
    val waiting = t.state == "waiting"
    val passed = t.state == "passed"
    val failed = t.state == "failed"
    val cap = ChatGroup.ROUNDS_CAP
    val tint = if (waiting || failed) Palette.accent else if (passed) Palette.green else Palette.secondary
    val shape = RoundedCornerShape(12.dp)
    Column(Modifier.fillMaxWidth().clip(shape).background(tint.copy(alpha = 0.12f)).border(1.dp, tint.copy(alpha = 0.6f), shape).padding(10.dp).testTag("group-task-banner"),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(if (waiting) Glyph.questionCircle else if (passed) Glyph.checkCircle else if (failed) Glyph.warning else Glyph.minusCircle, contentDescription = null, tint = tint,
                modifier = Modifier.size(16.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(if (waiting) stringResource(R.string.group_needs_you) else if (passed) stringResource(R.string.group_passed_title)
                    else if (failed) stringResource(R.string.group_watch_failed) else stringResource(R.string.group_capped_title, cap),
                    color = tint, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("group-task-banner-title"))
                Text(if (waiting) t.question else if (passed) t.summary else if (failed) t.error
                    else stringResource(R.string.group_capped_last_line, t.rounds.lastOrNull()?.text.orEmpty()),
                    color = Palette.primary, fontSize = 12.sp, lineHeight = 17.sp, maxLines = if (expanded) Int.MAX_VALUE else 4, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.clickable { expanded = !expanded }.testTag("group-task-banner-text"))
            }
            // A question stays until it is answered.
            if (!waiting) Icon(Glyph.xSmall, contentDescription = stringResource(R.string.group_dismiss), tint = Palette.secondary,
                modifier = Modifier.size(22.dp).clip(CircleShape).clickable { dismissed = t.n }.padding(5.dp).testTag("group-task-banner-close"))
        }
        if (t.state == "capped") Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val key = RoundedCornerShape(7.dp)
            Text(stringResource(R.string.group_again, cap), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clip(key).background(Palette.accent).clickable { dismissed = t.n; on.again() }.padding(horizontal = 10.dp, vertical = 5.dp).testTag("group-again"))
            Text(stringResource(R.string.group_dismiss), color = Palette.primary, fontSize = 12.sp,
                modifier = Modifier.clip(key).background(Palette.surface2).clickable { dismissed = t.n }.padding(horizontal = 10.dp, vertical = 5.dp).testTag("group-leave-it"))
        }
    }
}

/** The round's conclusion in its own box — what the brainstorm was for — with the way to act on it: the primary's own conversation. */
@Composable
private fun SynthCard(group: ChatGroup, compact: Boolean, openPrimary: () -> Unit) {
    val r = group.round
    var dismissed by rememberSaveable(group.id) { mutableIntStateOf(0) }
    var expanded by rememberSaveable(group.id) { mutableStateOf(false) }
    if (!group.isBrainstorm || r.state != "done" || r.synth.isEmpty() || r.n == dismissed) return
    val shape = RoundedCornerShape(12.dp)
    val canHand = group.primary.session.isNotEmpty()
    @Composable fun hand() = Text(stringResource(R.string.group_hand_to_primary), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.clip(RoundedCornerShape(7.dp)).background(Palette.accent).clickable(onClick = openPrimary).padding(horizontal = 10.dp, vertical = 5.dp).testTag("group-hand"))
    Column(Modifier.fillMaxWidth().clip(shape).background(Palette.accent.copy(alpha = 0.10f)).border(1.dp, Palette.accent.copy(alpha = 0.5f), shape).padding(10.dp).testTag("group-synth"),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(Glyph.textCheck, contentDescription = null, tint = Palette.accent, modifier = Modifier.size(15.dp))
            Text(stringResource(R.string.group_synth_title, r.n), color = Palette.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f).testTag("group-synth-title"))
            // Short on height: one line and the key in the header, or the card alone would take the two panes' room.
            if (compact && canHand) hand()
            Icon(if (expanded) Glyph.chevronUp else Glyph.chevronDown, contentDescription = null, tint = Palette.secondary,
                modifier = Modifier.size(22.dp).clip(CircleShape).clickable { expanded = !expanded }.padding(5.dp).testTag("group-synth-expand"))
            Icon(Glyph.xSmall, contentDescription = stringResource(R.string.group_dismiss), tint = Palette.secondary,
                modifier = Modifier.size(22.dp).clip(CircleShape).clickable { dismissed = r.n }.padding(5.dp).testTag("group-synth-close"))
        }
        // Opened, a long conclusion scrolls inside its box rather than pushing the panes off the page.
        SelectionContainer(if (expanded) Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState()) else Modifier) {
            Text(r.synth, color = Palette.primary, fontSize = 12.sp, lineHeight = 17.sp, maxLines = if (expanded) Int.MAX_VALUE else if (compact) 1 else 6, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.clickable { expanded = !expanded }.testTag("group-synth-text"))
        }
        if (!compact && canHand) hand()
    }
}
