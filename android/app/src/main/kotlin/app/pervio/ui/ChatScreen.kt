package app.pervio.ui

import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.material3.AlertDialog
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pervio.R
import app.pervio.core.chat.Anchors
import app.pervio.core.chat.Attachment
import app.pervio.core.chat.Attachments
import app.pervio.core.chat.ChatMessage
import app.pervio.core.chat.Delivery
import app.pervio.core.chat.ModelMenu
import app.pervio.core.chat.ModelVendor
import app.pervio.core.chat.asksThePhone
import app.pervio.core.chat.supportsProviders
import app.pervio.core.chat.PermissionAsk
import app.pervio.core.chat.Role
import app.pervio.core.chat.Segment
import app.pervio.core.chat.Usage
import app.pervio.core.events.TaskKind
import app.pervio.core.events.ToolCall
import app.pervio.core.sessions.AgentBackend
import app.pervio.core.chat.ChatGroup
import app.pervio.core.workflow.ApprovalWords
import app.pervio.core.workflow.PervioToolCall
import app.pervio.core.workflow.WorkflowSpecDigest
import app.pervio.core.chat.GroupVia
import app.pervio.core.sessions.SessionSummary
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** What the conversation page can ask of whoever shows it. */
class ChatActions(
    val back: () -> Unit,
    val draft: (String) -> Unit,
    val send: () -> Unit,
    val stop: () -> Unit,
    val answer: (PermissionAsk, Boolean) -> Unit,
    val runMode: (Boolean) -> Unit,
    val permissionMode: (String) -> Unit,
    val agent: (AgentBackend) -> Unit,
    val reconnect: () -> Unit,
    val dismissNotice: () -> Unit,
    /** A tool row was tapped: show what the call did. */
    val tool: (ToolCall) -> Unit = {},
    val closeTool: () -> Unit = {},
    /** Refused, with what the person wrote for the agent to read. */
    val deny: (PermissionAsk, String) -> Unit = { ask, _ -> answer(ask, false) },
    /** The key at the top right: leave this conversation for a fresh one. */
    val newChat: () -> Unit = {},
    /** The settings sheet: the model and reasoning level of the next turn, Codex's mode and speed. */
    val model: (String) -> Unit = {},
    val effort: (String) -> Unit = {},
    val codexMode: (sandbox: String, reviewer: String) -> Unit = { _, _ -> },
    val codexFast: (tier: String?) -> Unit = {},
    /** A plan put up for review: go ahead with it, keep planning with what should change, or decide later. */
    val approvePlan: () -> Unit = {},
    val refinePlan: (String) -> Unit = {},
    val dismissPlan: () -> Unit = {},
    /** Stop one sub-agent or background command by its id. */
    val stopTask: (String) -> Unit = {},
    /** The drawer of this folder's conversations: read them, show one, delete one. */
    val loadHistory: () -> Unit = {},
    val switchTo: (SessionSummary) -> Unit = {},
    val deleteSession: (SessionSummary) -> Unit = {},
    /** The conversation on screen: name it, or delete it and leave. */
    val rename: (String) -> Unit = {},
    val deleteCurrent: () -> Unit = {},
    /** Going back: say a typed message again in a branch that ends before it, or take the conversation another way from a turn. */
    val restate: (ChatMessage) -> Unit = {},
    val branch: (ChatMessage) -> Unit = {},
    /** The + beside the message field: pick a photo or a file on the phone to send with the message. */
    val attachPhoto: () -> Unit = {},
    val attachFile: () -> Unit = {},
    val removeAttachment: (Attachment) -> Unit = {},
    val cancelUpload: () -> Unit = {},
    /** The computer's own files: open the sheet at a folder (null is the conversation's), attach a file from it, close it. */
    val browse: (String?) -> Unit = {},
    val takeServerFile: (String) -> Unit = {},
    val closeFiles: () -> Unit = {},
    /**
     * The Context page: what it reads from the computer (null, and the page is
     * not offered), one conversation picked from a search, and what was ticked
     * inside a folder — conversations and that folder's notes.
     */
    val context: ContextSource? = null,
    val attachContext: (projectPath: String, SessionSummary) -> Unit = { _, _ -> },
    val attachMany: (projectPath: String, List<SessionSummary>, docs: List<String>) -> Unit = { _, _, _ -> },
    /**
     * The workflow key over the message field: the switch that tells this
     * conversation's agent about the computer's workflows, the templates its
     * panel lists (read when it first opens), and a pick — a new workflow
     * (null) or one to revise — which becomes a chip on the message.
     */
    val toggleWorkflows: () -> Unit = {},
    val loadWfTemplates: () -> Unit = {},
    val attachBuilder: (app.pervio.core.workflow.ServerTemplate?) -> Unit = {},
    /**
     * The key at the top right also offers a new conversation in ANOTHER
     * folder — a conversation cannot move, so that is where a folder is chosen
     * — and, once this one has said something, taking it along as background.
     * [dirs]: what the page that picks a folder reads; null, and neither is offered.
     */
    val dirs: DirSource? = null,
    val newIn: (dir: String, carry: Boolean) -> Unit = { _, _ -> },
    /**
     * Another saved computer's things, carried here through the phone: what
     * the Context page reads there (null, and no other computer is offered),
     * the file sheet listing a folder there, the pick itself — conversations
     * of a folder, notes, files — the answer to the question about a link,
     * and word that the sheets listing it have closed.
     */
    val contextFrom: ((app.pervio.data.ServerProfile) -> ContextSource)? = null,
    val browseFrom: (app.pervio.data.ServerProfile, String?) -> Unit = { _, _ -> },
    val attachFrom: (app.pervio.data.ServerProfile, projectPath: String, List<SessionSummary>, notes: List<String>, files: List<String>) -> Unit = { _, _, _, _, _ -> },
    val answerLink: (Boolean) -> Unit = {},
    val doneWithSource: () -> Unit = {},
    /** A folder handed to the conversation by its path, and one it should stop using. */
    val attachDirectory: (String) -> Unit = {},
    val stopUsingDir: (String) -> Unit = {},
    /** Point the next turn at a third-party provider by name (empty: the agent's own account). */
    val provider: (String) -> Unit = {},
    /** Adding and changing providers from the settings sheet (null, and the sheet only picks among those there), and what follows a save. */
    val providers: ProviderActions? = null,
    val providerSaved: (name: String, isNew: Boolean) -> Unit = { _, _ -> },
    /** The folder's terminal: a live shell on the computer (null, and the key is not shown). */
    val terminal: (() -> Unit)? = null,
    /** A file the reply linked by its path on the computer: fetch it and show it; close it; hand it to another app. Null, and such links are words. */
    val openFile: ((String) -> Unit)? = null,
    val closePreview: () -> Unit = {},
    val openElsewhere: (java.io.File) -> Unit = {},
    /** A page served on the computer's own loopback: the menu of what is listening there (null, and it is not offered), and a link to one in a reply. */
    val webPreview: (() -> Unit)? = null,
    val openLocal: ((String) -> Unit)? = null,
    /** "Duet…": what the sheet that makes this conversation the primary of a group asks of the computer (null, and it is not offered). */
    val pairUp: GroupCreateSource? = null,
    /** Show a group's page, on the pane of the member with this key (null: the primary's). */
    val openGroup: ((ChatGroup, String?) -> Unit)? = null,
)

fun AgentBackend.label(): String = when (this) {
    AgentBackend.Claude -> "Claude Code"
    AgentBackend.Codex -> "Codex"
    AgentBackend.Cursor -> "Cursor"
    AgentBackend.Antigravity -> "Antigravity"
}

/**
 * One conversation, laid out as the iOS app's is (ChatView.swift): the agent
 * at the top, the person's words in bubbles on the right and the agent's work
 * down the left, the Chat/Run chip, and the message field with its one round
 * key. What that page has and this app does not yet (the terminal,
 * attachments, the workflow key) is left out rather than drawn dead.
 */
@Composable
fun ChatScreen(ui: ChatUi, on: ChatActions, menu: ModelMenu = ModelMenu()) {
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    var tasksOpen by rememberSaveable { mutableStateOf(false) }
    var historyOpen by rememberSaveable { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var deletingCurrent by remember { mutableStateOf(false) }
    var pickingContext by rememberSaveable { mutableStateOf(false) }
    var pairingUp by rememberSaveable { mutableStateOf(false) }
    var wfOpen by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().background(Palette.bg).safeDrawingPadding().imePadding()) {
        TopBar(ui, on, openSettings = { settingsOpen = true }, openHistory = { historyOpen = true; on.loadHistory() },
            rename = { renaming = true }, deleteCurrent = { deletingCurrent = true })
        // A member of a group opened on its own (from a list, from a search): the way back to the group.
        val group = ui.memberOf
        if (group != null && on.openGroup != null) {
            Row(Modifier.fillMaxWidth().background(Palette.surface).clickable {
                on.openGroup.invoke(group, group.keyed.firstOrNull { it.second.session == ui.conversation.sessionId }?.first)
            }.padding(horizontal = 14.dp, vertical = 8.dp).testTag("group-back"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Glyph.people, contentDescription = null, tint = Palette.accent, modifier = Modifier.size(16.dp))
                Text(stringResource(R.string.group_back_to), color = Palette.primary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Icon(Glyph.chevronRight, contentDescription = null, tint = Palette.secondary, modifier = Modifier.size(11.dp))
            }
        }
        // Links to files on the computer in what the agent wrote are opened by this page.
        val links = remember(on.openFile, on.openLocal) { if (on.openFile == null && on.openLocal == null) null else ReplyLinks(on.openFile, on.openLocal) }
        CompositionLocalProvider(LocalReplyLinks provides links) { Messages(ui, Modifier.weight(1f).fillMaxWidth(), on) }
        ui.notice?.let { Notice(it, on) }
        // Why a word was not sent: this conversation's group is running it.
        if (ui.groupGuard) Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 6.dp).testTag("group-guard"), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(Glyph.people, contentDescription = null, tint = Palette.orange, modifier = Modifier.size(12.dp))
            Text(stringResource(R.string.group_in_group_running), color = Palette.orange, fontSize = 11.sp)
        }
        ModeBar(ui, on)
        TaskLine(ui) { tasksOpen = true }
        ConversationDirsBar(ui, on)
        AttachmentStrip(ui, on)
        if (wfOpen) WfPanel(ui, on) { wfOpen = false }
        Composer(ui, on, pickContext = { pickingContext = true }, pairUp = if (on.pairUp != null && ui.memberOf == null) ({ pairingUp = true }) else null,
            wfOpen = wfOpen, onWfKey = { wfOpen = !wfOpen; if (wfOpen) on.loadWfTemplates() })
    }
    if (pairingUp) on.pairUp?.let { source ->
        GroupCreateSheet(source, ui.agent, ui.permissionMode, primarySession = ui.conversation.sessionId.orEmpty(),
            onMade = { made -> pairingUp = false; on.openGroup?.invoke(made, null) }) { pairingUp = false }
    }
    if (pickingContext) on.context?.let { source -> ContextFrom(ui, on, source, ui.projectDir, ui.conversation.sessionId) { pickingContext = false } }
    ui.linkQuestion?.let { LinkQuestionDialog(it, on.answerLink) }
    ui.conversation.asks.firstOrNull()?.let { ask -> ApprovalSheet(ask, ui.agent, on) }
    ui.detail?.let { call -> ToolDetailSheet(call, on.closeTool) }
    if (settingsOpen) ConfigSheet(ui, menu, on, onClose = { settingsOpen = false })
    if (tasksOpen) BackgroundSheet(ui.conversation.board, ui.stoppingTasks, if (ui.canStopTasks) on.stopTask else null) { tasksOpen = false }
    ui.files?.let { FilesFrom(ui, on, it) }
    ui.preview?.let { FilePreviewSheet(it, on.openElsewhere, on.closePreview) }
    if (historyOpen) HistoryDrawer(ui, onPick = { historyOpen = false; on.switchTo(it) }, onDelete = on.deleteSession) { historyOpen = false }
    if (renaming) RenameDialog("", onSave = { renaming = false; on.rename(it) }, onCancel = { renaming = false })
    if (deletingCurrent) DeleteConversationDialog(ui.title, onDelete = { deletingCurrent = false; on.deleteCurrent() }, onCancel = { deletingCurrent = false })
    // A question the agent is stopped on comes first; the plan waits its turn.
    if (ui.conversation.asks.isEmpty()) ui.plan?.let { PlanSheet(it, on.approvePlan, on.refinePlan, on.dismissPlan) }
}

/**
 * One member of a group, as its pane on the group's page (the iOS app's
 * embedded ChatView): the conversation itself — what was said, the work, a
 * stopped tool to answer, a row to open — with no bar and no message field of
 * its own. The group's one field is the place to type.
 */
@Composable
internal fun ChatPane(ui: ChatUi, on: ChatActions, modifier: Modifier = Modifier) {
    Column(modifier) {
        val links = remember(on.openFile, on.openLocal) { if (on.openFile == null && on.openLocal == null) null else ReplyLinks(on.openFile, on.openLocal) }
        CompositionLocalProvider(LocalReplyLinks provides links) { Messages(ui, Modifier.weight(1f).fillMaxWidth(), on, pane = true) }
        ui.notice?.let { Notice(it, on) }
    }
    ui.conversation.asks.firstOrNull()?.let { ask -> ApprovalSheet(ask, ui.agent, on) }
    ui.detail?.let { call -> ToolDetailSheet(call, on.closeTool) }
    ui.preview?.let { FilePreviewSheet(it, on.openElsewhere, on.closePreview) }
}

/**
 * Back, the conversation's engine in the middle, a new conversation on the
 * right — the iOS page's bar. The middle is the agent's mark, how full its
 * context is, and the model it runs; under it, how much of the plan is used.
 * Tapping it offers the agents (until the first words are said: a
 * conversation belongs to the agent that began it) and the settings sheet.
 */
@Composable
private fun TopBar(ui: ChatUi, on: ChatActions, openSettings: () -> Unit, openHistory: () -> Unit, rename: () -> Unit, deleteCurrent: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    var newMenu by remember { mutableStateOf(false) }
    // Picking the folder of a new conversation; true: this conversation goes along as background.
    var pickingDirFor by remember { mutableStateOf<Boolean?>(null) }
    // Nothing said yet: the conversation is not yet anywhere, and has nothing to carry.
    val free = ui.conversation.sessionId == null && !ui.busy && ui.conversation.messages.none { it.role == Role.User || it.role == Role.Assistant }
    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        BarKey(Glyph.chevronLeft, Palette.primary, stringResource(R.string.chat_back), "chat-back", on.back, width = 38)
        BarKey(Glyph.sidebar, Palette.primary, stringResource(R.string.history), "chat-history", openHistory, width = 38)
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(1.dp),
                modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable { open = true }.padding(horizontal = 10.dp, vertical = 4.dp).testTag("chat-agent")) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AgentMark(ui.agent, 16.dp)
                    if (ui.conversation.contextWindow > 0) ContextRing(ui.conversation.contextTokens, ui.conversation.contextWindow)
                    Text(ui.modelTitle, color = Palette.accent, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false).testTag("chat-model"))
                    // Who is behind the agent, after the model's name (the iOS app's badge): a third-party provider's
                    // mark and name — "Claude Code on GLM" reads at a glance —, or, for the agents that run several
                    // makers' models under one roof (Cursor, Antigravity), the mark of the maker of the one picked.
                    val providerName = if (ui.agent.supportsProviders) ui.config.provider else ""
                    val provider = ui.providers.firstOrNull { it.name == providerName }
                    if (provider != null) {
                        val label = provider.label.ifEmpty { provider.name }
                        VendorMark(provider.preset, label, 14.dp, Modifier.testTag("chat-vendor"))
                        Text(label, color = Palette.secondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("chat-provider"))
                    } else if (providerName.isNotEmpty()) {
                        Text("· $providerName", color = Palette.secondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("chat-provider"))
                    } else if (!ui.agent.asksThePhone) {
                        ModelVendor.of(ui.conversation.model.orEmpty().ifEmpty { ui.config.model })?.let {
                            VendorMark(it.preset, it.label, 14.dp, Modifier.testTag("chat-vendor"))
                        }
                    }
                    Icon(Glyph.chevronDown, contentDescription = null, tint = Palette.accent.copy(alpha = 0.8f), modifier = Modifier.size(12.dp))
                }
                val usage = ui.usage?.let { usageLine(it) }
                if (usage != null) {
                    Text(usage, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("chat-usage"))
                } else {
                    Text(ui.projectDir, color = Palette.accent.copy(alpha = 0.6f), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                if (ui.isNew) {
                    for (agent in AgentBackend.entries) {
                        DropdownMenuItem(
                            text = { Text(agent.label(), color = Palette.primary) }, modifier = Modifier.testTag("agent-${agent.name.lowercase()}"),
                            leadingIcon = { AgentMark(agent, 18.dp) },
                            trailingIcon = { if (agent == ui.agent) Icon(Glyph.check, contentDescription = null, tint = Palette.accent, modifier = Modifier.size(16.dp)) },
                            onClick = { open = false; on.agent(agent) },
                        )
                    }
                } else {
                    Text(stringResource(R.string.chat_engine_locked), color = Palette.secondary, fontSize = 12.sp, lineHeight = 17.sp,
                        modifier = Modifier.widthIn(max = 260.dp).padding(horizontal = 14.dp, vertical = 8.dp))
                }
                HorizontalDivider(color = Palette.hairline)
                DropdownMenuItem(text = { Text(stringResource(R.string.chat_more_settings), color = Palette.primary) }, modifier = Modifier.testTag("chat-settings"),
                    leadingIcon = { Icon(Glyph.sliders, contentDescription = null, tint = Palette.secondary, modifier = Modifier.size(18.dp)) },
                    onClick = { open = false; openSettings() })
                if (ui.conversation.sessionId != null) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.rename_conversation), color = Palette.primary) }, modifier = Modifier.testTag("chat-rename"),
                        leadingIcon = { Icon(Glyph.pencil, contentDescription = null, tint = Palette.secondary, modifier = Modifier.size(18.dp)) },
                        onClick = { open = false; rename() })
                }
            }
        }
        // Two keys on the left, so the title's own width is balanced by this much on the right.
        Spacer(Modifier.width(32.dp))
        Box {
            BarKey(Glyph.compose, Palette.accent, stringResource(R.string.chat_new), "chat-new", { newMenu = true })
            // A new conversation — and, apart from it and in red, the end of this one.
            DropdownMenu(expanded = newMenu, onDismissRequest = { newMenu = false }) {
                Text(ui.projectDir.trimEnd('/').substringAfterLast('/').ifEmpty { ui.projectDir }, color = Palette.secondary, fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp))
                DropdownMenuItem(text = { Text(stringResource(R.string.new_here), color = Palette.primary) }, modifier = Modifier.testTag("chat-new-here"),
                    leadingIcon = { Icon(Glyph.compose, contentDescription = null, tint = Palette.secondary, modifier = Modifier.size(18.dp)) },
                    onClick = { newMenu = false; on.newChat() })
                if (on.dirs != null) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.new_elsewhere), color = Palette.primary) }, modifier = Modifier.testTag("chat-new-elsewhere"),
                        leadingIcon = { Icon(Glyph.folder, contentDescription = null, tint = Palette.secondary, modifier = Modifier.size(18.dp)) },
                        onClick = { newMenu = false; pickingDirFor = false })
                    if (!free) DropdownMenuItem(text = { Text(stringResource(R.string.new_elsewhere_carry), color = Palette.primary) }, modifier = Modifier.testTag("chat-new-carry"),
                        leadingIcon = { Icon(Glyph.folder, contentDescription = null, tint = Palette.secondary, modifier = Modifier.size(18.dp)) },
                        onClick = { newMenu = false; pickingDirFor = true })
                }
                if (ui.conversation.sessionId != null) {
                    HorizontalDivider(color = Palette.hairline)
                    DropdownMenuItem(text = { Text(stringResource(R.string.delete_conversation), color = if (ui.canDelete) Palette.red else Palette.tertiary) },
                        modifier = Modifier.testTag("chat-delete"), enabled = ui.canDelete,
                        leadingIcon = { Icon(Glyph.trash, contentDescription = null, tint = if (ui.canDelete) Palette.red else Palette.tertiary, modifier = Modifier.size(18.dp)) },
                        onClick = { newMenu = false; deleteCurrent() })
                }
            }
        }
        val carry = pickingDirFor
        val dirs = on.dirs
        // The folder is picked on the computer; picking the one it is already in changes nothing.
        if (carry != null && dirs != null) DirectoryPickerSheet(dirs, ui.projectDir, onPick = { d -> pickingDirFor = null; if (d != ui.projectDir) on.newIn(d, carry) }) { pickingDirFor = null }
    }
}

/**
 * The folder's conversations, slid in from the left as on the iOS page: a
 * search box that filters by title, the one on screen marked, a tap to switch.
 * Held down, a row offers to delete its conversation.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HistoryDrawer(ui: ChatUi, onPick: (SessionSummary) -> Unit, onDelete: (SessionSummary) -> Unit, onClose: () -> Unit) {
    var search by remember { mutableStateOf("") }
    var deleting by remember { mutableStateOf<SessionSummary?>(null) }
    deleting?.let { s -> DeleteConversationDialog(s.title, onDelete = { onDelete(s); deleting = null }, onCancel = { deleting = null }) }
    BackHandler(onBack = onClose)
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.4f)).clickable(interactionSource = null, indication = null, onClick = onClose).testTag("history-scrim"))
        Column(Modifier.widthIn(max = 310.dp).fillMaxWidth(0.82f).fillMaxSize().background(Palette.bg).safeDrawingPadding().testTag("history-drawer")) {
            Text("Conversations", color = Palette.primary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 16.dp, top = 14.dp, end = 16.dp, bottom = 10.dp))
            Text(ui.projectDir.trimEnd('/').substringAfterLast('/').ifEmpty { ui.projectDir }, color = Palette.secondary, fontSize = 12.sp,
                modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 8.dp))
            HorizontalDivider(color = Palette.hairline)
            val all = ui.history
            when {
                all == null -> Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CircularProgressIndicator(color = Palette.secondary, trackColor = Palette.hairline, strokeWidth = 1.6.dp, modifier = Modifier.size(16.dp))
                    Text("Loading…", color = Palette.secondary, fontSize = 15.sp)
                }
                all.isEmpty() -> Text("No conversations here yet.", color = Palette.secondary, fontSize = 15.sp, modifier = Modifier.padding(16.dp).testTag("history-empty"))
                else -> {
                    val shape = RoundedCornerShape(10.dp)
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp).fillMaxWidth().clip(shape).background(Palette.surface).border(1.dp, Palette.hairline, shape)
                        .padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        Icon(Glyph.magnifier, contentDescription = null, tint = Palette.secondary, modifier = Modifier.size(14.dp))
                        Box(Modifier.weight(1f)) {
                            if (search.isEmpty()) Text("Search conversations", color = Palette.secondary, fontSize = 15.sp, maxLines = 1)
                            BasicTextField(search, { search = it }, singleLine = true, textStyle = TextStyle(color = Palette.primary, fontSize = 15.sp),
                                cursorBrush = SolidColor(Palette.accent), modifier = Modifier.fillMaxWidth().testTag("history-search"))
                        }
                        if (search.isNotEmpty()) Icon(Glyph.xCircle, contentDescription = null, tint = Palette.secondary,
                            modifier = Modifier.size(16.dp).clip(CircleShape).clickable { search = "" })
                    }
                    val q = search.trim().lowercase()
                    val rows = if (q.isEmpty()) all else all.filter { it.title.lowercase().contains(q) }
                    if (rows.isEmpty()) Text("No matches.", color = Palette.secondary, fontSize = 15.sp, modifier = Modifier.padding(16.dp).testTag("history-none"))
                    LazyColumn {
                        items(rows, key = { it.id }) { s ->
                            val current = s.id == ui.conversation.sessionId
                            Row(Modifier.fillMaxWidth().background(if (current) Palette.accent.copy(alpha = 0.18f) else Color.Transparent)
                                .combinedClickable(onClick = { onPick(s) }, onLongClick = { if (s.pinned != true && (!current || ui.canDelete)) deleting = s })
                                .padding(horizontal = 16.dp, vertical = 10.dp).testTag("history-row"),
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Icon(Glyph.bubbles, contentDescription = null, tint = Palette.accent, modifier = Modifier.size(20.dp))
                                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(s.title, color = Palette.primary, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    if (s.modified > 0) Text(DateUtils.getRelativeTimeSpanString(s.modified * 1000, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString(),
                                        color = Palette.secondary, fontSize = 11.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** How full the agent's context is: green, then orange past six tenths, then red. */
@Composable
private fun ContextRing(used: Int, total: Int) {
    val fraction = if (total > 0) (used.toFloat() / total).coerceIn(0f, 1f) else 0f
    val color = if (fraction < 0.6f) Palette.green else if (fraction < 0.85f) Palette.orange else Palette.red
    val track = Palette.hairline
    Canvas(Modifier.size(15.dp).testTag("chat-context")) {
        val w = 2.5.dp.toPx()
        val inset = Offset(w / 2, w / 2)
        val box = Size(size.width - w, size.height - w)
        drawArc(track, 0f, 360f, false, inset, box, style = Stroke(w))
        drawArc(color, -90f, 360f * fraction, false, inset, box, style = Stroke(w, cap = StrokeCap.Round))
    }
}

/**
 * The quiet line under the model: Claude's five-hour and seven-day windows and
 * any pool a model has of its own, or Codex's one plan week — said in the iOS
 * page's words. A pool that is nearly spent is the one thing given a colour.
 */
@Composable
private fun usageLine(u: Usage): AnnotatedString? {
    val quiet = Palette.accent.copy(alpha = 0.6f)
    val five = u.fiveHour?.percent
    val weekly = u.weekly?.percent
    if (five == null && weekly == null) return null
    return buildAnnotatedString {
        withStyle(SpanStyle(color = quiet)) {
            if (five != null) {
                append("5h ${five.roundToInt()}%")
                UsageClock.time(u.fiveHour?.resetsAt)?.let { append(" · resets $it") }
                u.sevenDay?.percent?.let { append(" · 7d ${it.roundToInt()}%") }
            } else if (weekly != null) {
                // Said out loud: a bare percentage beside Codex's mark would read as Claude's five hours.
                append("weekly ${weekly.roundToInt()}%")
                UsageClock.reset(u.weekly?.resetsAt)?.let { append(" · resets $it") }
            }
            Unit
        }
        if (five != null) for (pool in u.scoped) {
            val pct = pool.percent ?: continue
            withStyle(SpanStyle(color = if (pool.critical) Palette.orange else quiet)) { append(" · ${pool.name} ${pct.roundToInt()}%") }
        }
        // Real numbers on an old clock: say so.
        if (u.stale) withStyle(SpanStyle(color = Palette.tertiary)) { append(" · 旧") }
    }
}

/** When a window starts over, as the line says it: the hour today, the day when it is days away. */
internal object UsageClock {
    private fun parse(iso: String?): Date? {
        val s = iso?.replace(Regex("\\.\\d+"), "") ?: return null
        return runCatching { Date.from(java.time.OffsetDateTime.parse(s).toInstant()) }.getOrNull()
    }
    fun time(iso: String?): String? = parse(iso)?.let { SimpleDateFormat("HH:mm", Locale.US).format(it) }
    fun reset(iso: String?, now: Long = System.currentTimeMillis()): String? = parse(iso)?.let {
        SimpleDateFormat(if (it.time - now < 20 * 3600_000L) "HH:mm" else "MMM d", Locale.US).format(it)
    }
}

@Composable
private fun BarKey(glyph: ImageVector, tint: Color, label: String, tag: String, onClick: () -> Unit, width: Int = 44) {
    Box(Modifier.size(width.dp, 44.dp).clip(CircleShape).clickable(onClick = onClick).semantics { contentDescription = label }.testTag(tag), contentAlignment = Alignment.Center) {
        Icon(glyph, contentDescription = null, tint = tint, modifier = Modifier.size(24.dp))
    }
}

@Composable
private fun Messages(ui: ChatUi, modifier: Modifier, on: ChatActions, pane: Boolean = false) {
    val onTool = on.tool
    val messages = ui.conversation.messages
    // A pane of a group shows its conversation and answers its questions; taking it another way is done from its own page.
    val canFork = !pane && Anchors.canFork(ui.agent)
    /** Whether the turn [m] belongs to can be branched from: its typed message has the computer's id. */
    fun branchable(m: ChatMessage) = canFork && Anchors.turnStart(messages, m)?.id in ui.anchors
    /** The last reply of its turn, the turn over: where the quiet "branch" word sits. */
    fun endsItsTurn(m: ChatMessage): Boolean {
        val after = messages.dropWhile { it.id != m.id }.drop(1).firstOrNull { it.role == Role.User || it.role == Role.Assistant }
        return if (after != null) after.role == Role.User else !m.streaming && !ui.busy && ui.runId == null
    }
    if (messages.isEmpty()) {
        Box(modifier.padding(32.dp), contentAlignment = Alignment.Center) {
            Text(stringResource(if (ui.loading) R.string.chat_loading else R.string.chat_empty), color = Palette.secondary, fontSize = 14.sp,
                lineHeight = 20.sp, textAlign = TextAlign.Center, modifier = Modifier.testTag(if (ui.loading) "chat-loading" else "chat-empty"))
        }
        return
    }
    // Laid out from the bottom: the newest row stays in view while it grows,
    // and someone reading further up is left where they are. A NEW row is
    // another matter: the list keeps showing the rows it showed, so the new
    // one would arrive out of sight below. It is brought into view when the
    // person was at the bottom, or when the new row is their own words.
    val list = rememberLazyListState()
    StayAtStart(list, newest = messages.last().id, own = messages.lastOrNull { it.role == Role.User }?.id)
    LazyColumn(modifier.testTag(if (pane) "pane-messages" else "chat-messages"), state = list, reverseLayout = true,
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        items(messages.asReversed(), key = { it.id }) { m ->
            when (m.role) {
                // What the group itself put in is one quiet line, not a bubble of the person's.
                Role.User -> if (GroupVia.isInjected(m.via)) GroupInjectedRow(m) else UserRow(m,
                    onRestate = if (canFork && m.id in ui.anchors && !ui.busy) ({ on.restate(m) }) else null,
                    onBranch = if (branchable(m)) ({ on.branch(m) }) else null)
                Role.Assistant -> ReplyRow(m, onTool, onBranch = if (branchable(m) && endsItsTurn(m)) ({ on.branch(m) }) else null)
                Role.System -> Text(m.text, color = Palette.secondary, fontSize = 12.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp))
            }
        }
    }
}

/**
 * The person's own words. Held down, the bubble offers to copy them — and,
 * where the computer's id for the message is known, to say them again
 * ("Restate from here") or to take the conversation another way from this turn.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun UserRow(m: ChatMessage, onRestate: (() -> Unit)?, onBranch: (() -> Unit)?) {
    var menu by remember { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current
    Column(Modifier.fillMaxWidth().padding(start = 50.dp), horizontalAlignment = Alignment.End) {
        // Sent while the reply was being worked out: it went into that turn,
        // so the words after it are the rest of the same reply.
        if (m.interjected) Text(stringResource(R.string.chat_mid_turn), color = Palette.tertiary, fontSize = 11.sp, modifier = Modifier.padding(bottom = 4.dp, end = 2.dp))
        // Said to the group, and delivered here by it: not typed in this conversation.
        m.via?.let { Text(viaLabel(it), color = Palette.tertiary, fontSize = 11.sp, modifier = Modifier.padding(bottom = 4.dp, end = 2.dp).testTag("via-label")) }
        // What the message carried besides its words, as chips on the bubble's side.
        for (chip in m.chips) {
            Text(chip, color = Palette.primary, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.MiddleEllipsis,
                modifier = Modifier.padding(bottom = 4.dp).clip(CircleShape).background(Palette.surface2).border(1.dp, Palette.hairline, CircleShape)
                    .padding(horizontal = 10.dp, vertical = 5.dp).testTag("message-chip"))
        }
        if (m.text.isNotEmpty() || m.chips.isEmpty()) Box {
            Text(m.text, color = Palette.primary, fontSize = 16.sp, lineHeight = 22.sp,
                modifier = Modifier.clip(RoundedCornerShape(18.dp)).background(Palette.surface2)
                    .combinedClickable(onClick = {}, onLongClick = { menu = true })
                    .padding(horizontal = 14.dp, vertical = 9.dp).testTag("user-message"))
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text(stringResource(R.string.copy), color = Palette.primary) }, modifier = Modifier.testTag("message-copy"),
                    onClick = { menu = false; clipboard.setText(AnnotatedString(m.text)) })
                if (onRestate != null) DropdownMenuItem(text = { Text(stringResource(R.string.restate_from_here), color = Palette.primary) },
                    modifier = Modifier.testTag("message-restate"), onClick = { menu = false; onRestate() })
                if (onBranch != null) DropdownMenuItem(text = { Text(stringResource(R.string.branch_new_chat), color = Palette.primary) },
                    modifier = Modifier.testTag("message-branch"),
                    leadingIcon = { Icon(Glyph.branch, contentDescription = null, tint = Palette.secondary, modifier = Modifier.size(18.dp)) },
                    onClick = { menu = false; onBranch() })
            }
        }
        val waiting = when (m.delivery) {
            Delivery.Sending -> stringResource(R.string.chat_delivery_sending)
            Delivery.Awaiting -> stringResource(R.string.chat_delivery_awaiting)
            null -> null
        }
        if (waiting != null) Text(waiting, color = Palette.secondary, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp, end = 4.dp))
    }
}

@Composable
private fun ReplyRow(m: ChatMessage, onTool: (ToolCall) -> Unit, onBranch: (() -> Unit)? = null) {
    Column(Modifier.fillMaxWidth().testTag("reply"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (segment in m.segments) when (segment) {
            is Segment.Text -> SelectionContainer { MessageText(segment.text, if (m.isError) Palette.red else Palette.primary, highlight = !m.streaming) }
            is Segment.Thinking -> ThinkingRow(segment.text)
            is Segment.Tool -> ToolRow(segment.call, onTool)
            is Segment.Problem -> Text(segment.text, color = Palette.orange, fontSize = 13.sp, lineHeight = 19.sp)
        }
        if (m.compacted) Text(stringResource(R.string.chat_compacted), color = Palette.secondary, fontSize = 13.sp)
        // A spinner the whole time the turn is working, as on the iOS page.
        if (m.streaming) {
            val working = stringResource(R.string.chat_working)
            CircularProgressIndicator(color = Palette.secondary, trackColor = Palette.hairline, strokeWidth = 1.6.dp,
                modifier = Modifier.padding(start = 4.dp, top = 2.dp).size(14.dp).semantics { contentDescription = working }.testTag("reply-working"))
        }
        // Under a finished reply: found when looked for, quiet otherwise.
        if (onBranch != null && !m.streaming) {
            Row(Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = onBranch).padding(vertical = 2.dp).semantics(mergeDescendants = true) {}.testTag("branch-here"),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Icon(Glyph.branch, contentDescription = null, tint = Palette.tertiary, modifier = Modifier.size(11.dp))
                Text(stringResource(R.string.branch_new_chat), color = Palette.tertiary, fontSize = 11.sp)
            }
        }
    }
}

@Composable
private fun ThinkingRow(text: String) {
    var open by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { open = !open }.padding(vertical = 2.dp).testTag("thinking")) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            Icon(Glyph.brain, contentDescription = null, tint = Palette.secondary, modifier = Modifier.size(15.dp))
            Text(stringResource(R.string.chat_thinking_show), color = Palette.secondary, fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            Icon(if (open) Glyph.chevronDown else Glyph.chevronRight, contentDescription = null, tint = Palette.primary, modifier = Modifier.size(12.dp))
        }
        if (open) Text(text, color = Palette.secondary, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(top = 4.dp))
    }
}

/** What the agent did: the tool's own symbol, its name in bold, and what it touched. */
@Composable
private fun ToolRow(call: ToolCall, onTool: (ToolCall) -> Unit) {
    val name = call.label.substringBefore(' ')
    val what = call.label.substringAfter(' ', "").trim()
    val shape = RoundedCornerShape(8.dp)
    val base = Modifier.clip(shape).background(Palette.surface).border(0.5.dp, Palette.hairline, shape)
    Row((if (call.canShowDetail) base.clickable { onTool(call) } else base).padding(horizontal = 10.dp, vertical = 5.dp)
        .semantics(mergeDescendants = true) {}.testTag("tool-row"),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        Icon(Glyph.tool(name), contentDescription = null, tint = Palette.accent, modifier = Modifier.size(13.dp))
        Text(name, color = Palette.primary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        if (what.isNotEmpty()) {
            Text(what, color = Palette.secondary, fontSize = 12.sp, fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun Notice(notice: ChatNotice, on: ChatActions) {
    val text = when (notice) {
        is ChatNotice.ConnectionLost -> stringResource(if (notice.runGoesOn) R.string.chat_notice_lost_run else R.string.chat_notice_lost)
        ChatNotice.CouldNotLoad -> stringResource(R.string.chat_notice_load)
        ChatNotice.CouldNotStop -> stringResource(R.string.chat_notice_stop)
        ChatNotice.CouldNotAnswer -> stringResource(R.string.chat_notice_answer)
        ChatNotice.NotDelivered -> stringResource(R.string.chat_notice_not_delivered)
        is ChatNotice.NoAnswer -> stringResource(R.string.chat_notice_no_answer)
        is ChatNotice.RunFailed -> stringResource(R.string.chat_notice_run_failed)
        is ChatNotice.CouldNotStart -> stringResource(R.string.chat_notice_start)
    }
    val why = when (notice) {
        is ChatNotice.NoAnswer -> notice.why
        is ChatNotice.RunFailed -> notice.why
        is ChatNotice.CouldNotStart -> notice.why
        else -> ""
    }
    val canReconnect = notice is ChatNotice.ConnectionLost || notice is ChatNotice.CouldNotLoad
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).testTag("chat-notice")) {
        Text(text, color = Palette.orange, fontSize = 13.sp, lineHeight = 19.sp)
        if (why.isNotBlank()) Text(why, color = Palette.secondary, fontSize = 12.sp, fontFamily = FontFamily.Monospace, lineHeight = 17.sp, modifier = Modifier.padding(top = 4.dp))
        Row(Modifier.padding(top = 2.dp)) {
            if (canReconnect) Plain(stringResource(R.string.chat_reconnect), on.reconnect, tag = "chat-reconnect")
            Plain(stringResource(R.string.chat_dismiss), on.dismissNotice, color = Palette.secondary)
        }
    }
}

/**
 * How turns are run, on one chip that flips: Chat (a live turn, which stops
 * if the phone leaves) or Run (a task that goes on, on the computer), with a
 * few words beside it saying which is which.
 */
@Composable
private fun ModeBar(ui: ChatUi, on: ChatActions) {
    Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val run = ui.runMode
        val ink = if (run) Palette.accent else Palette.secondary
        Row(Modifier.clip(CircleShape).background(if (run) Palette.accent.copy(alpha = 0.15f) else Palette.surface)
            .border(1.dp, if (run) Palette.accent.copy(alpha = 0.55f) else Palette.hairline, CircleShape)
            .clickable { on.runMode(!run) }.padding(horizontal = 12.dp, vertical = 6.dp)
            .semantics(mergeDescendants = true) {}.testTag("mode-chip"),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Icon(if (run) Glyph.moon else Glyph.bubble, contentDescription = null, tint = ink, modifier = Modifier.size(13.dp))
            Text(stringResource(if (run) R.string.mode_run else R.string.mode_chat), color = ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
        Text(stringResource(if (run) R.string.mode_run_note else R.string.mode_chat_note), color = Palette.secondary, fontSize = 11.sp, maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        on.terminal?.let { open ->
            Row(Modifier.clip(CircleShape).background(Palette.surface).border(1.dp, Palette.hairline, CircleShape).clickable(onClick = open)
                .padding(horizontal = 12.dp, vertical = 6.dp).semantics(mergeDescendants = true) {}.testTag("chat-terminal"),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Icon(Glyph.terminal, contentDescription = null, tint = Palette.accent, modifier = Modifier.size(13.dp))
                Text("Terminal", color = Palette.accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/**
 * One line above the message field for everything the agent runs beside the
 * conversation: how many sub-agents and background commands are going and for
 * how long — or, once all have ended, how they went. A tap opens the list.
 */
@Composable
private fun TaskLine(ui: ChatUi, onOpen: () -> Unit) {
    val board = ui.conversation.board
    if (board.running.isEmpty() && board.done.isEmpty()) return
    val going = board.running.isNotEmpty()
    val text = if (going) {
        val since = board.running.minOf { it.startedAtMs }
        val now by produceState(System.currentTimeMillis(), since) { while (true) { delay(1000); value = System.currentTimeMillis() } }
        taskCount(board.running) + " · " + clock((now - since) / 1000.0)
    } else {
        val done = board.done.count { it.status == "completed" }
        val stopped = board.done.count { it.status == "stopped" }
        val failed = board.done.size - done - stopped
        listOfNotNull(
            if (done > 0) pluralStringResource(R.plurals.bg_sum_done, done, done) else null,
            if (failed > 0) pluralStringResource(R.plurals.bg_sum_failed, failed, failed) else null,
            if (stopped > 0) pluralStringResource(R.plurals.bg_sum_stopped, stopped, stopped) else null,
        ).joinToString(" · ")
    }
    Row(Modifier.fillMaxWidth().padding(top = 6.dp).background(Palette.surface).clickable(onClick = onOpen).padding(horizontal = 18.dp, vertical = 6.dp)
        .semantics(mergeDescendants = true) {}.testTag("chat-tasks"),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(if (going) Palette.accent.copy(alpha = 0.7f) else Palette.tertiary))
        Text(text, color = Palette.secondary, fontSize = 12.sp, modifier = Modifier.weight(1f))
        Icon(Glyph.chevronUp, contentDescription = null, tint = Palette.secondary, modifier = Modifier.size(12.dp))
    }
}

/**
 * The message field with its one key inside it: Send, or — while a turn runs
 * and nothing is typed — Stop.
 */
/**
 * The folders this conversation's agent may write in besides its own: quiet
 * chips above the field, there again when the conversation is reopened. A
 * long press on one says where it is and offers to stop using it. A folder
 * the conversation's text names but that was never handed over is drawn
 * struck through — shown, never used — and a tap says how to hand it over.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ConversationDirsBar(ui: ChatUi, on: ChatActions) {
    val former = ui.formerDirs
    if (ui.dirs.isEmpty() && former.isEmpty()) return
    var explaining by remember { mutableStateOf<String?>(null) }
    fun tail(path: String) = path.trimEnd('/').substringAfterLast('/').ifEmpty { path }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, top = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        for (d in former) {
            Row(Modifier.clip(CircleShape).dashedOutline(Palette.hairline).clickable { explaining = d }.padding(horizontal = 8.dp, vertical = 4.dp).testTag("conversation-dir-former"),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Icon(Glyph.folder, contentDescription = null, tint = Palette.tertiary, modifier = Modifier.size(11.dp))
                Text(tail(d), color = Palette.tertiary, fontSize = 11.sp, maxLines = 1, textDecoration = TextDecoration.LineThrough)
            }
        }
        for (d in ui.dirs) {
            var menu by remember(d) { mutableStateOf(false) }
            Box {
                Row(Modifier.clip(CircleShape).background(Palette.surface).combinedClickable(onClick = { menu = true }, onLongClick = { menu = true })
                    .padding(horizontal = 8.dp, vertical = 4.dp).testTag("conversation-dir"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(Glyph.folder, contentDescription = null, tint = Palette.accent, modifier = Modifier.size(11.dp))
                    Text(tail(d), color = Palette.secondary, fontSize = 11.sp, maxLines = 1)
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    Text(d, color = Palette.secondary, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp).widthIn(max = 280.dp).testTag("conversation-dir-path"))
                    HorizontalDivider(color = Palette.hairline)
                    DropdownMenuItem(text = { Text(stringResource(R.string.dirs_stop_using), color = Palette.red) }, modifier = Modifier.testTag("conversation-dir-stop"),
                        onClick = { menu = false; on.stopUsingDir(d) })
                }
            }
        }
    }
    explaining?.let { path ->
        AlertDialog(onDismissRequest = { explaining = null }, containerColor = Palette.surface,
            title = { Text(stringResource(R.string.dirs_former_title), color = Palette.primary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold) },
            text = { Text(stringResource(R.string.dirs_former_body, path), color = Palette.secondary, fontSize = 13.sp, lineHeight = 19.sp, modifier = Modifier.testTag("conversation-dir-why")) },
            confirmButton = { DialogWord(stringResource(R.string.got_it), Palette.accent, "conversation-dir-ok", bold = true) { explaining = null } })
    }
}

/** A dashed line round a chip: something named, not something in use. */
private fun Modifier.dashedOutline(color: Color): Modifier = drawBehind {
    val stroke = Stroke(width = 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx())))
    drawRoundRect(color, style = stroke, cornerRadius = CornerRadius(size.height / 2))
}

/**
 * The Context page, for this conversation's computer or — chosen at its top
 * when more than one is saved — another one, whose picks are carried here
 * through the phone. Another computer is another page: its own lists, its own
 * place in them.
 */
@Composable
internal fun ContextFrom(ui: ChatUi, on: ChatActions, here: ContextSource, currentDir: String, currentSessionId: String?, onClose: () -> Unit) {
    var sourceId by rememberSaveable { mutableStateOf<String?>(null) }
    val far = ui.others.firstOrNull { it.id == sourceId }?.takeIf { on.contextFrom != null }
    val close = { on.doneWithSource(); onClose() }
    val header: (@Composable () -> Unit)? = ui.here?.takeIf { ui.others.isNotEmpty() && on.contextFrom != null }?.let { own ->
        { SourceSwitcher(own, ui.others, far?.id, if (far == null) null else stringResource(R.string.remote_context_note, own.name)) { sourceId = it } }
    }
    key(far?.id) {
        if (far == null) ContextPickerSheet(here, currentDir, currentSessionId,
            onPick = { path, session -> onClose(); on.attachContext(path, session) },
            onPickMany = { path, sessions, docs -> onClose(); on.attachMany(path, sessions, docs) }, header = header, onClose = close)
        // Nothing there is "this conversation" or "this project": every row can be picked.
        else ContextPickerSheet(remember(far.id) { on.contextFrom!!(far) }, "", null,
            onPick = { path, session -> onClose(); on.attachFrom(far, path, listOf(session), emptyList(), emptyList()) },
            onPickMany = { path, sessions, docs -> onClose(); on.attachFrom(far, path, sessions, docs, emptyList()) }, remote = true, header = header, onClose = close)
    }
}

/** The file sheet, the same way: this computer's files, or another saved computer's — one of which is brought here when tapped. */
@Composable
internal fun FilesFrom(ui: ChatUi, on: ChatActions, listing: app.pervio.core.chat.ServerFs.Listing) {
    val far = ui.others.firstOrNull { it.id == ui.filesFrom }
    val header: (@Composable () -> Unit)? = ui.here?.takeIf { ui.others.isNotEmpty() && on.contextFrom != null }?.let { own ->
        { SourceSwitcher(own, ui.others, far?.id, if (far == null) null else stringResource(R.string.remote_files_note, own.name)) { id ->
            val picked = ui.others.firstOrNull { it.id == id }
            if (picked == null) { on.closeFiles(); on.browse(null) } else on.browseFrom(picked, null)
        } }
    }
    if (far == null) ServerFilesSheet(listing, ui.filesBusy, on.browse, on.takeServerFile, on.attachDirectory, header = header, onClose = on.closeFiles)
    else ServerFilesSheet(listing, ui.filesBusy, onOpen = { on.browseFrom(far, it) }, onTake = { on.attachFrom(far, "", emptyList(), emptyList(), listOf(it)) }, remote = true, header = header, onClose = on.closeFiles)
}

/** What the message being written will carry, and a file on its way: chips above the field, each with a key to drop it. */
@Composable
internal fun AttachmentStrip(ui: ChatUi, on: ChatActions) {
    if (ui.attachments.isEmpty() && ui.uploading == null) return
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, top = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        for (a in ui.attachments) {
            val remove = stringResource(R.string.attach_remove)
            Row(Modifier.clip(CircleShape).background(Palette.surface).border(0.5.dp, Palette.hairline, CircleShape).padding(start = 10.dp, end = 4.dp, top = 3.dp, bottom = 3.dp)
                .testTag("attachment-chip"), verticalAlignment = Alignment.CenterVertically) {
                // The photo itself, small; anything else, a mark for what kind it is.
                val thumb = ui.thumbs[a.path]
                if (thumb != null) Image(thumb.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop,
                    modifier = Modifier.size(22.dp).clip(RoundedCornerShape(4.dp)).testTag("attachment-thumb"))
                else Icon(when { a.inlinePrompt != null -> Glyph.stack; a.isDirectory -> Glyph.folder; a.isContext -> Glyph.bubble; a.isImage -> Glyph.photo; else -> Glyph.doc },
                    contentDescription = null, tint = Palette.accent, modifier = Modifier.size(14.dp))
                Text(a.name, color = Palette.primary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.MiddleEllipsis,
                    modifier = Modifier.padding(start = 6.dp).widthIn(max = 200.dp))
                Box(Modifier.padding(start = 2.dp).size(24.dp).clip(CircleShape).clickable { on.removeAttachment(a) }.semantics { contentDescription = remove }.testTag("attachment-remove"),
                    contentAlignment = Alignment.Center) { Icon(Glyph.xCircle, contentDescription = null, tint = Palette.secondary, modifier = Modifier.size(14.dp)) }
            }
        }
        ui.uploading?.let { p ->
            val stop = stringResource(R.string.transfer_stop)
            Row(Modifier.clip(CircleShape).background(Palette.surface).border(1.dp, Palette.hairline, CircleShape).padding(start = 10.dp, end = 4.dp, top = 3.dp, bottom = 3.dp)
                .testTag("attachment-uploading"), verticalAlignment = Alignment.CenterVertically) {
                // From another computer the strip says which leg this is: connecting, reading there, delivering here.
                Text(ui.transfer?.label((p * 100).roundToInt()) ?: stringResource(R.string.attach_uploading, (p * 100).roundToInt()), color = Palette.secondary, fontSize = 12.sp, maxLines = 1,
                    modifier = Modifier.testTag("attachment-stage"))
                Box(Modifier.padding(start = 2.dp).size(24.dp).clip(CircleShape).clickable(onClick = on.cancelUpload).semantics { contentDescription = stop }.testTag("attachment-stop"),
                    contentAlignment = Alignment.Center) { Icon(Glyph.xSmall, contentDescription = null, tint = Palette.secondary, modifier = Modifier.size(12.dp)) }
            }
        }
    }
}

/**
 * The + beside a message field: a photo or a file from the phone, a file or a
 * conversation from the computer, a page it serves — and, on a conversation's
 * own page, making a group of it.
 */
@Composable
internal fun PlusKey(on: ChatActions, pickContext: () -> Unit, pairUp: (() -> Unit)? = null, modifier: Modifier = Modifier) {
    var plus by remember { mutableStateOf(false) }
    Box(modifier) {
        val label = stringResource(R.string.attach)
        Box(Modifier.size(34.dp).clip(CircleShape).background(Palette.surface).border(1.dp, Palette.hairline, CircleShape).clickable { plus = true }
            .semantics { contentDescription = label }.testTag("chat-plus"), contentAlignment = Alignment.Center) {
            Icon(Glyph.plus, contentDescription = null, tint = Palette.secondary, modifier = Modifier.size(18.dp))
        }
        DropdownMenu(expanded = plus, onDismissRequest = { plus = false }) {
            DropdownMenuItem(text = { Text(stringResource(R.string.attach_photo), color = Palette.primary) }, modifier = Modifier.testTag("attach-photo"),
                leadingIcon = { Icon(Glyph.photo, contentDescription = null, tint = Palette.secondary, modifier = Modifier.size(18.dp)) },
                onClick = { plus = false; on.attachPhoto() })
            DropdownMenuItem(text = { Text(stringResource(R.string.attach_file), color = Palette.primary) }, modifier = Modifier.testTag("attach-file"),
                leadingIcon = { Icon(Glyph.doc, contentDescription = null, tint = Palette.secondary, modifier = Modifier.size(18.dp)) },
                onClick = { plus = false; on.attachFile() })
            HorizontalDivider(color = Palette.hairline)
            DropdownMenuItem(text = { Text(stringResource(R.string.attach_server_file), color = Palette.primary) }, modifier = Modifier.testTag("attach-server"),
                leadingIcon = { Icon(Glyph.folder, contentDescription = null, tint = Palette.secondary, modifier = Modifier.size(18.dp)) },
                onClick = { plus = false; on.browse(null) })
            DropdownMenuItem(text = { Text(stringResource(R.string.attach_context), color = Palette.primary) }, modifier = Modifier.testTag("attach-context"),
                leadingIcon = { Icon(Glyph.bubbles, contentDescription = null, tint = Palette.secondary, modifier = Modifier.size(18.dp)) },
                onClick = { plus = false; pickContext() })
            on.webPreview?.let { open ->
                HorizontalDivider(color = Palette.hairline)
                DropdownMenuItem(text = { Text(stringResource(R.string.web_preview), color = Palette.primary) }, modifier = Modifier.testTag("attach-web"),
                    leadingIcon = { Icon(Glyph.globe, contentDescription = null, tint = Palette.secondary, modifier = Modifier.size(18.dp)) },
                    onClick = { plus = false; open() })
            }
            pairUp?.let { open ->
                HorizontalDivider(color = Palette.hairline)
                DropdownMenuItem(text = { Text(stringResource(R.string.group_open), color = Palette.primary) }, modifier = Modifier.testTag("attach-group"),
                    leadingIcon = { Icon(Glyph.splitRows, contentDescription = null, tint = Palette.secondary, modifier = Modifier.size(18.dp)) },
                    onClick = { plus = false; open() })
            }
        }
    }
}

/**
 * The workflow key beside the +: lit while its panel is open — so that the
 * same tap plainly closes it — and while the conversation carries the
 * workflows context.
 */
@Composable
internal fun WfKey(lit: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val label = stringResource(R.string.wf_ctx_key)
    Box(modifier.size(34.dp).clip(CircleShape).background(if (lit) Palette.accent else Palette.surface).border(1.dp, if (lit) Palette.accent else Palette.hairline, CircleShape)
        .clickable(onClick = onClick).semantics { contentDescription = label; selected = lit }.testTag("chat-wf-key"), contentAlignment = Alignment.Center) {
        Icon(Glyph.branch, contentDescription = null, tint = if (lit) Color.White else Palette.secondary, modifier = Modifier.size(18.dp))
    }
}

/**
 * What the workflow key opens, over the message field: the switch itself
 * first, then a new workflow, then the computer's own templates to revise. A
 * pick puts a chip on the message — what is already typed stays, and becomes
 * what is asked for.
 */
@Composable
internal fun WfPanel(ui: ChatUi, on: ChatActions, modifier: Modifier = Modifier, onPicked: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Column(modifier.padding(horizontal = 10.dp).padding(top = 6.dp).fillMaxWidth().clip(shape).background(Palette.surface).border(1.dp, Palette.hairline, shape).testTag("wf-panel")) {
        Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 10.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Glyph.branch, contentDescription = null, tint = Palette.primary, modifier = Modifier.size(14.dp))
            Text(stringResource(R.string.wf_ctx_toggle), color = Palette.primary, fontSize = 12.sp, modifier = Modifier.weight(1f))
            Switch(ui.workflows, { on.toggleWorkflows() }, modifier = Modifier.testTag("wf-context"), colors = SwitchDefaults.colors(checkedTrackColor = Palette.green, checkedThumbColor = Palette.primary,
                uncheckedTrackColor = Palette.surface2, uncheckedThumbColor = Palette.midGray, uncheckedBorderColor = Palette.hairline))
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.hairline))
        Column(Modifier.heightIn(max = 250.dp).verticalScroll(rememberScrollState())) {
            WfPanelRow(Glyph.plusCircle, stringResource(R.string.build_pick_scratch), null, enabled = true, tag = "wf-pick-scratch") { on.attachBuilder(null); onPicked() }
            if (!ui.wfLoaded) Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp).testTag("wf-pick-loading"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CircularProgressIndicator(color = Palette.secondary, trackColor = Palette.hairline, strokeWidth = 1.6.dp, modifier = Modifier.size(13.dp))
                Text(stringResource(R.string.build_pick_loading), color = Palette.secondary, fontSize = 12.sp)
            }
            // One that did not parse is shown and cannot be picked: there is nothing sound to revise from.
            for (t in ui.wfTemplates) WfPanelRow(Glyph.stack, t.name.ifEmpty { t.file }, t.summary, enabled = t.ok, tag = "wf-pick-template") { on.attachBuilder(t); onPicked() }
        }
    }
}

@Composable
private fun WfPanelRow(glyph: ImageVector, title: String, subtitle: String?, enabled: Boolean, tag: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.4f).then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier).padding(horizontal = 14.dp, vertical = 9.dp)
        .semantics(mergeDescendants = true) { if (!enabled) disabled() }.testTag(tag), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(glyph, contentDescription = null, tint = Palette.accent, modifier = Modifier.size(17.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, color = Palette.primary, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!subtitle.isNullOrEmpty()) Text(subtitle, color = Palette.secondary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun Composer(ui: ChatUi, on: ChatActions, pickContext: () -> Unit = {}, pairUp: (() -> Unit)? = null, wfOpen: Boolean = false, onWfKey: () -> Unit = {}) {
    val shape = RoundedCornerShape(22.dp)
    Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
    PlusKey(on, pickContext, pairUp, Modifier.padding(bottom = 4.dp))
    WfKey(lit = wfOpen || ui.workflows, Modifier.padding(bottom = 4.dp), onWfKey)
    Row(Modifier.weight(1f).clip(shape).background(Palette.surface).border(1.dp, Palette.hairline, shape)
        .padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.Bottom) {
        Box(Modifier.weight(1f).padding(vertical = 5.dp)) {
            if (ui.draft.isEmpty()) {
                Text(stringResource(R.string.chat_hint_agent, ui.agent.tag()),
                    color = Palette.secondary, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            BasicTextField(ui.draft, on.draft, textStyle = TextStyle(color = Palette.primary, fontSize = 16.sp, lineHeight = 22.sp),
                cursorBrush = SolidColor(Palette.accent), modifier = Modifier.fillMaxWidth().heightIn(max = 140.dp).testTag("chat-input"))
        }
        Spacer(Modifier.width(6.dp))
        if (ui.canStop && (ui.draft.isBlank() || !ui.canSend)) {
            val label = stringResource(if (ui.stopping) R.string.chat_stopping else R.string.chat_stop)
            RoundKey(Glyph.stop, Palette.red, Palette.primary,
                modifier = Modifier.alpha(if (ui.stopping) 0.5f else 1f).clip(CircleShape).clickable(onClick = on.stop).semantics { contentDescription = label }.testTag("chat-stop"))
        } else {
            val label = stringResource(R.string.chat_send)
            val ready = ui.canSend && ui.uploading == null && (ui.draft.isNotBlank() || ui.attachments.isNotEmpty())
            RoundKey(Glyph.arrowUp, Palette.accent, Palette.primary,
                modifier = Modifier.alpha(if (ready) 1f else 0.45f).clip(CircleShape).clickable(onClick = on.send).semantics { contentDescription = label }.testTag("chat-send"))
        }
    }
    }
}

@Composable
private fun Plain(label: String, onClick: () -> Unit, color: Color = Palette.accent, tag: String = "") {
    Text(label, color = color, fontSize = 13.sp, fontWeight = FontWeight.Medium,
        modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(horizontal = 4.dp, vertical = 8.dp)
            .padding(end = 14.dp).then(if (tag.isEmpty()) Modifier else Modifier.testTag(tag)))
}

// ---- a stopped tool, and a tool's detail

/** What a tool call is about to do, or did: its command, the file and what goes into it. */
@Composable
private fun CallDetail(call: ToolCall) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        call.filePath?.let { Text(it, color = Palette.secondary, fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 17.sp) }
        call.command?.let { Mono(it, Palette.primary) }
        val old = call.oldString
        val new = call.newString
        if (old != null && new != null) {
            if (old.isNotEmpty()) {
                Text(stringResource(R.string.approval_replace), color = Palette.secondary, fontSize = 12.sp)
                Mono(old, Palette.primary, tag = "detail-old")
                Text(stringResource(R.string.approval_with), color = Palette.secondary, fontSize = 12.sp)
            }
            Mono(new, Palette.primary, tag = "detail-new")
        }
        call.content?.let { Mono(it, Palette.primary) }
        call.mcpInput?.forEach { (key, value) ->
            Row { Text("$key  ", color = Palette.secondary, fontSize = 12.sp); Text(value, color = Palette.primary, fontSize = 13.sp, fontFamily = FontFamily.Monospace) }
        }
    }
}

@Composable
private fun Mono(text: String, color: Color, tag: String = "") {
    Text(text.take(20_000), color = color, fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 18.sp,
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Palette.bg).padding(10.dp)
            .then(if (tag.isEmpty()) Modifier else Modifier.testTag(tag)))
}

/**
 * The agent has stopped on a tool and waits. Allow lets it go on. Deny first
 * asks for a reason (the agent reads it, and can try another way); the reason
 * is optional, the second tap is what refuses.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ApprovalSheet(ask: PermissionAsk, agent: AgentBackend, on: ChatActions) {
    var denying by remember(ask.requestId) { mutableStateOf(false) }
    var reason by remember(ask.requestId) { mutableStateOf("") }
    // One of the computer's own workflow tools is said in plain words, with what the workflow would do — never a tool's raw name and a blob.
    val words = approvalWords()
    val pervio = remember(ask.requestId, words) { PervioToolCall.of(ask.call, words)?.takeIf { it.verb != null } }
    val digest = remember(ask.requestId, words) { WorkflowSpecDigest.of(ask.call, words) }
    // What cannot be shown whole cannot be allowed.
    val canAllow = digest?.readable ?: true
    // Swiping it away is not an answer: the tool goes on waiting, so the sheet
    // does too. It may open; it may not be put away.
    ModalBottomSheet(onDismissRequest = {},
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = { it != SheetValue.Hidden }),
        containerColor = Palette.surface) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 16.dp).testTag("approval-sheet")) {
            Text(stringResource(R.string.approval_sheet_title), color = Palette.primary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 12.dp)) {
                val glyph = when (pervio?.tool) {
                    null -> Glyph.tool(ask.call.name)
                    "pervio_start" -> Glyph.playCircle
                    "pervio_rerun" -> Glyph.reload
                    "pervio_schedule" -> Glyph.calendarClock
                    "pervio_feedback" -> Glyph.thumbUp
                    else -> Glyph.wrench
                }
                Icon(glyph, contentDescription = null, tint = Palette.primary, modifier = Modifier.size(20.dp))
                Text(pervio?.verb?.let { stringResource(R.string.perm_title_q, it) } ?: stringResource(R.string.approval_title, ask.call.name),
                    color = Palette.primary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("approval-title"))
            }
            Column(Modifier.heightIn(max = 340.dp).verticalScroll(rememberScrollState())) {
                if (pervio == null) CallDetail(ask.call) else {
                    val rows = pervio.rows
                    if (rows.isEmpty()) Text(ask.call.label, color = Palette.primary, fontSize = 15.sp)
                    // By position, not by label: a step has several rows under one label — what it may do, then each line it runs.
                    rows.forEach { (label, value) ->
                        Row(Modifier.fillMaxWidth().padding(bottom = 7.dp).testTag("approval-row"), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(label, color = Palette.secondary, fontSize = 12.sp, lineHeight = 20.sp, modifier = Modifier.widthIn(min = 52.dp))
                            SelectionContainer(Modifier.weight(1f)) { Text(value, color = Palette.primary, fontSize = 15.sp, lineHeight = 20.sp) }
                        }
                    }
                }
                // What cannot be shown whole cannot be allowed — and the sheet says which it was.
                digest?.problem?.let { problem ->
                    Row(Modifier.padding(top = 2.dp).testTag("permission-unreadable"), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Glyph.warning, contentDescription = null, tint = Palette.red, modifier = Modifier.padding(top = 2.dp).size(13.dp))
                        Text(problem, color = Palette.red, fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium)
                    }
                }
                if (pervio?.spendsQuota == true) Row(Modifier.padding(top = 6.dp).testTag("approval-spends"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Glyph.bolt, contentDescription = null, tint = Palette.orange, modifier = Modifier.size(13.dp))
                    Text(stringResource(R.string.perm_spends_quota), color = Palette.orange, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                }
            }
            if (denying) {
                HorizontalDivider(color = Palette.hairline, modifier = Modifier.padding(vertical = 12.dp))
                Text(stringResource(R.string.approval_reason, agent.tag()), color = Palette.primary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Box(Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(8.dp)).background(Palette.bg).border(1.dp, Palette.hairline, RoundedCornerShape(8.dp))
                    .padding(horizontal = 12.dp, vertical = 10.dp)) {
                    if (reason.isEmpty()) Text(stringResource(R.string.approval_reason_hint), color = Palette.secondary, fontSize = 15.sp)
                    BasicTextField(reason, { reason = it }, textStyle = TextStyle(color = Palette.primary, fontSize = 15.sp, lineHeight = 21.sp),
                        cursorBrush = SolidColor(Palette.accent), minLines = 2, maxLines = 5, modifier = Modifier.fillMaxWidth().testTag("approval-reason"))
                }
            }
            Spacer(Modifier.height(20.dp))
            if (denying) {
                SheetKey(stringResource(R.string.approval_deny_confirm), Palette.primary, Palette.red, "approval-deny-confirm") { on.deny(ask, reason.trim()) }
                Text(stringResource(R.string.approval_back), color = Palette.accent, fontSize = 15.sp, textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp).clip(RoundedCornerShape(10.dp)).clickable { denying = false }.padding(vertical = 10.dp).testTag("approval-back"))
            } else {
                SheetKey(stringResource(R.string.approval_allow), Palette.primary, Palette.accent, "approval-allow", glyph = Glyph.check, enabled = canAllow) { on.answer(ask, true) }
                Spacer(Modifier.height(10.dp))
                SheetKey(stringResource(R.string.approval_deny), Palette.accent, Palette.accent.copy(alpha = 0.18f), "approval-deny") { denying = true }
            }
        }
    }
}

@Composable
private fun SheetKey(label: String, ink: Color, fill: Color, tag: String, glyph: ImageVector? = null, enabled: Boolean = true, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.35f).clip(CircleShape).background(fill).clickable(enabled = enabled, onClick = onClick).padding(vertical = 13.dp)
        .semantics(mergeDescendants = true) {}.testTag(tag),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        if (glyph != null) {
            Icon(glyph, contentDescription = null, tint = ink, modifier = Modifier.size(17.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(label, color = ink, fontSize = 17.sp)
    }
}

/**
 * What a tool call did, opened from its row — the iOS app's detail page
 * (DiffView.swift, ToolDetailView): an edit as a diff, a file written as all
 * of it added, a command as the command.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ToolDetailSheet(call: ToolCall, onClose: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Palette.bg) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(bottom = 24.dp).testTag("tool-detail")) {
            Box(Modifier.fillMaxWidth().padding(bottom = 10.dp), contentAlignment = Alignment.Center) {
                val file = call.filePath?.trimEnd('/')?.substringAfterLast('/').orEmpty()
                Text(if (file.isEmpty()) call.name else "${call.name} · $file", color = Palette.primary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.MiddleEllipsis, modifier = Modifier.padding(horizontal = 56.dp))
                Text(stringResource(R.string.done), color = Palette.accent, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.align(Alignment.CenterEnd).clip(RoundedCornerShape(8.dp)).clickable(onClick = onClose).padding(8.dp).testTag("tool-detail-done"))
            }
            SelectionContainer {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    call.filePath?.let { Text(it, color = Palette.secondary, fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 17.sp) }
                    val old = call.oldString
                    val new = call.newString
                    val content = call.content
                    val command = call.command
                    when {
                        old != null && new != null -> DiffView(old, new)
                        content != null -> DiffView("", content)     // a file written or overwritten: all of it is new
                        command != null -> Text(command, color = Color(0xFFE0E0E0), fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 19.sp)
                        call.mcpInput != null -> CallDetail(call)
                        else -> Text("No detail available.", color = Palette.secondary, fontSize = 15.sp)
                    }
                }
            }
        }
    }
}

/** The approval sheet's words for the computer's workflow tools, in the language the app is shown in. */
@Composable
internal fun approvalWords(): ApprovalWords {
    val context = androidx.compose.ui.platform.LocalContext.current
    val configuration = androidx.compose.ui.platform.LocalConfiguration.current
    return remember(context, configuration) {
        fun w(id: Int) = context.getString(id)
        ApprovalWords(
            startWorkflow = w(R.string.perm_start_workflow), rerunWorkflow = w(R.string.perm_rerun_workflow), editSubscription = w(R.string.perm_edit_subscription),
            recordFeedback = w(R.string.perm_record_feedback),
            labelTemplate = w(R.string.perm_label_template), labelDir = w(R.string.perm_label_dir), labelSourceRun = w(R.string.perm_label_source_run),
            labelSubscription = w(R.string.perm_label_subscription), labelAction = w(R.string.perm_label_action), labelTime = w(R.string.perm_label_time),
            labelDays = w(R.string.perm_label_days), labelKeepRuns = w(R.string.perm_label_keep_runs), labelStatus = w(R.string.perm_label_status),
            labelPaper = w(R.string.perm_label_paper), labelVerdict = w(R.string.perm_label_verdict), labelNote = w(R.string.perm_label_note),
            actionUpdate = w(R.string.perm_action_update), actionPause = w(R.string.perm_action_pause), actionResume = w(R.string.perm_action_resume),
            actionDelete = w(R.string.perm_action_delete), actionCreate = w(R.string.perm_action_create),
            statusEnabled = w(R.string.perm_status_enabled), statusPaused = w(R.string.perm_status_paused),
            weekdays = listOf(R.string.perm_weekday_1, R.string.perm_weekday_2, R.string.perm_weekday_3, R.string.perm_weekday_4, R.string.perm_weekday_5,
                R.string.perm_weekday_6, R.string.perm_weekday_7).map(::w),
            specNamed = { context.getString(R.string.perm_spec_named, it) }, specSaved = { context.getString(R.string.perm_spec_saved, it) },
            specSize = { context.getString(R.string.perm_spec_size, it) }, specStep = { context.getString(R.string.perm_spec_step, it) },
            specRuns = { context.getString(R.string.perm_spec_runs, it) }, specBefore = w(R.string.perm_spec_before), specMenu = w(R.string.perm_spec_menu),
            specPublishes = { context.getString(R.string.perm_spec_publishes, it) }, specShelf = w(R.string.perm_spec_shelf),
            specUnreadable = w(R.string.perm_spec_unreadable), specTooLong = w(R.string.perm_spec_too_long), specTooMany = w(R.string.perm_spec_too_many),
            tierRead = w(R.string.perm_tier_read), tierAsk = w(R.string.perm_tier_ask), tierWrite = w(R.string.perm_tier_write),
            tierAuto = w(R.string.perm_tier_auto), tierFull = w(R.string.perm_tier_full),
        )
    }
}
