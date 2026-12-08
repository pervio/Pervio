package app.pervio.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pervio.R
import app.pervio.core.chat.ChatGroup
import app.pervio.core.chat.GroupRefused
import app.pervio.core.sessions.AgentBackend
import app.pervio.core.sessions.SessionSummary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** What the sheet that makes a group asks of the computer. */
class GroupCreateSource(
    /** The folder's conversations: one of them can be the second member. */
    val sessions: suspend () -> List<SessionSummary>,
    /** Make the group, with the conversation on screen as its primary. A refusal is thrown. */
    val create: suspend (mode: String, autoSynth: Boolean, partner: AgentBackend, partnerSession: String) -> ChatGroup,
    /** Whether the computer has Cursor: a new Cursor conversation is offered only then. */
    val hasCursor: () -> Boolean,
    /** The same for Antigravity. */
    val hasAntigravity: () -> Boolean = { false },
)

/** The second member: a new conversation with one of the agents, or one that is already there. */
private enum class PartnerChoice(val agent: AgentBackend?) { NewCodex(AgentBackend.Codex), NewClaude(AgentBackend.Claude), NewCursor(AgentBackend.Cursor), NewAntigravity(AgentBackend.Antigravity), Existing(null) }

/**
 * "Duet…": the conversation on screen becomes the primary of a group (the iOS
 * app's GroupCreateSheet). Three ways of working, each with its picture and a
 * sentence; then who the second member is. The rules of what each starts
 * allowed to do are the computer's and the iOS app's (Groups.payload).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GroupCreateSheet(
    source: GroupCreateSource, primary: AgentBackend, primaryPermission: String, primarySession: String,
    onMade: (ChatGroup) -> Unit, onClose: () -> Unit,
) {
    var mode by rememberSaveable { mutableStateOf("parallel") }
    var autoSynth by rememberSaveable { mutableStateOf(true) }
    // The other agent by default: two of a kind tend to agree.
    var partner by rememberSaveable { mutableStateOf(if (primary == AgentBackend.Codex) PartnerChoice.NewClaude else PartnerChoice.NewCodex) }
    var existing by remember { mutableStateOf<SessionSummary?>(null) }
    var sessions by remember { mutableStateOf<List<SessionSummary>>(emptyList()) }
    var creating by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val failed = stringResource(R.string.group_send_failed)

    LaunchedEffect(Unit) {
        sessions = try { source.sessions() } catch (c: CancellationException) { throw c } catch (t: Throwable) { emptyList() }
    }

    val canStart = !creating && primarySession.isNotEmpty() && (partner != PartnerChoice.Existing || existing != null)
    fun start() {
        if (!canStart) return
        val agent = partner.agent ?: existing?.agent ?: return
        val session = if (partner == PartnerChoice.Existing) existing?.id ?: return else ""
        creating = true; error = null
        scope.launch {
            try {
                onMade(source.create(mode, autoSynth, agent, session))
            } catch (c: CancellationException) {
                throw c
            } catch (r: GroupRefused) {
                error = r.said.ifBlank { failed }
            } catch (t: Throwable) {
                error = failed
            }
            creating = false
        }
    }

    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Palette.bg) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.92f).testTag("group-create")) {
            Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp).padding(bottom = 4.dp), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.group_open), color = Palette.primary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.cancel), color = Palette.accent, fontSize = 16.sp,
                    modifier = Modifier.align(Alignment.CenterStart).clip(RoundedCornerShape(8.dp)).clickable(onClick = onClose).padding(8.dp).testTag("group-create-cancel"))
                Text(stringResource(R.string.group_start), color = Palette.accent, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.align(Alignment.CenterEnd).alpha(if (canStart) 1f else 0.4f).clip(RoundedCornerShape(8.dp)).clickable(enabled = canStart, onClick = ::start)
                        .padding(8.dp).testTag("group-create-start"))
            }
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 28.dp)) {
                Card {
                    // The three ways, side by side.
                    Row(Modifier.fillMaxWidth().padding(12.dp).clip(RoundedCornerShape(9.dp)).background(Palette.surface2).padding(2.dp)) {
                        for ((id, label) in listOf("parallel" to R.string.group_mode_parallel, "watch" to R.string.group_mode_watch, "duo" to R.string.group_mode_duo)) {
                            val chosen = mode == id
                            Text(stringResource(label), color = Palette.primary, fontSize = 13.sp, fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                modifier = Modifier.weight(1f).clip(RoundedCornerShape(7.dp)).background(if (chosen) Palette.hairline else androidx.compose.ui.graphics.Color.Transparent)
                                    .clickable { mode = id }.padding(vertical = 7.dp).semantics { selected = chosen }
                                    .testTag("group-mode-$id"))
                        }
                    }
                    GroupModeDiagram(mode, primary.wireName(), (partner.agent ?: existing?.agent ?: AgentBackend.Codex).wireName(),
                        Modifier.fillMaxWidth().height(96.dp).padding(horizontal = 12.dp, vertical = 2.dp))
                    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AgentMark(primary, 18.dp)
                        Text((if (mode == "duo") stringResource(R.string.group_partner_n, 1) else stringResource(R.string.group_primary)) + " · " + primary.wireName(),
                            color = Palette.primary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    }
                    when (mode) {
                        "watch" -> {
                            Hint(stringResource(R.string.group_watch_hint), tag = "group-hint")
                            // A task runs with nobody there to ask: a primary set to ask starts accepting edits, and is told so here.
                            if (primary != AgentBackend.Codex && primaryPermission == "default") Hint(stringResource(R.string.group_perm_warn), Palette.orange, "group-perm-warn")
                        }
                        "duo" -> Hint(stringResource(R.string.group_duo_hint), tag = "group-hint")
                        else -> {
                            Hint(stringResource(R.string.group_brainstorm_hint), tag = "group-hint")
                            Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 10.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(stringResource(R.string.group_auto_synth), color = Palette.primary, fontSize = 16.sp, modifier = Modifier.weight(1f))
                                Switch(autoSynth, { autoSynth = it }, modifier = Modifier.testTag("group-auto-synth"),
                                    colors = SwitchDefaults.colors(checkedTrackColor = Palette.green, checkedThumbColor = Palette.primary))
                            }
                        }
                    }
                    Box(Modifier.height(8.dp))
                }

                Text(stringResource(when (mode) { "watch" -> R.string.group_watcher; "duo" -> R.string.group_partner_n; else -> R.string.group_partner }, 2),
                    color = Palette.secondary, fontSize = 13.sp, modifier = Modifier.padding(start = 14.dp, top = 18.dp, bottom = 6.dp))
                Card {
                    val choices = listOfNotNull(PartnerChoice.NewCodex, PartnerChoice.NewClaude, PartnerChoice.NewCursor.takeIf { source.hasCursor() },
                        PartnerChoice.NewAntigravity.takeIf { source.hasAntigravity() }, PartnerChoice.Existing)
                    choices.forEachIndexed { i, choice ->
                        if (i > 0) Line()
                        val label = choice.agent?.let { stringResource(R.string.group_partner_new, it.wireName()) } ?: stringResource(R.string.group_partner_existing)
                        Row(Modifier.fillMaxWidth().clickable { partner = choice }.padding(horizontal = 14.dp, vertical = 12.dp).semantics(mergeDescendants = true) {}
                            .testTag("group-partner-${choice.name.lowercase()}"), verticalAlignment = Alignment.CenterVertically) {
                            Text(label, color = Palette.primary, fontSize = 16.sp, modifier = Modifier.weight(1f))
                            if (partner == choice) Icon(Glyph.check, contentDescription = "chosen", tint = Palette.accent, modifier = Modifier.size(16.dp))
                        }
                    }
                    if (partner == PartnerChoice.Existing) {
                        // Not the conversation itself, and not one that is already in a group.
                        for (s in sessions.filter { it.id != primarySession && it.group == null }) {
                            Line()
                            Row(Modifier.fillMaxWidth().clickable { existing = s }.padding(horizontal = 14.dp, vertical = 11.dp).semantics(mergeDescendants = true) {}.testTag("group-existing"),
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                AgentMark(s.agent, 16.dp)
                                Text(s.title, color = Palette.primary, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                if (existing?.id == s.id) Icon(Glyph.check, contentDescription = "chosen", tint = Palette.accent, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
                // A group is made of a conversation that exists: one with nothing said yet has no id to give.
                if (primarySession.isEmpty()) Text(stringResource(R.string.group_primary_needs_turn), color = Palette.secondary, fontSize = 12.sp, lineHeight = 17.sp,
                    modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 12.dp).testTag("group-needs-turn"))
                error?.let { Text(it, color = Palette.orange, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 12.dp).testTag("group-create-error")) }
            }
        }
    }
}

/** The agent as the computer names it, which is how the iOS sheet prints it. */
internal fun AgentBackend.wireName(): String = when (this) {
    AgentBackend.Claude -> "claude"
    AgentBackend.Codex -> "codex"
    AgentBackend.Cursor -> "cursor"
    AgentBackend.Antigravity -> "antigravity"
}

@Composable
private fun Card(rows: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Palette.surface), content = rows)
}

@Composable
private fun Line() {
    Box(Modifier.fillMaxWidth().padding(start = 14.dp).height(1.dp).background(Palette.hairline))
}

@Composable
private fun Hint(text: String, color: androidx.compose.ui.graphics.Color = Palette.secondary, tag: String) {
    Text(text, color = color, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 8.dp).testTag(tag))
}
