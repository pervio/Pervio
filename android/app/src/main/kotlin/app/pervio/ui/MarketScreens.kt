package app.pervio.ui

import android.text.format.DateUtils
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pervio.R
import app.pervio.core.sessions.AgentBackend
import app.pervio.core.workflow.Market
import app.pervio.core.workflow.MarketItem
import app.pervio.core.workflow.ServerTemplate
import app.pervio.core.workflow.SubscribeBlock
import app.pervio.core.workflow.SubscriptionState
import app.pervio.core.workflow.WorkflowShare
import app.pervio.core.workflow.WorkflowSpec
import app.pervio.core.workflow.WorkflowStep
import app.pervio.core.workflow.isPublication
import app.pervio.core.workflow.marketItem

// The workflow market, laid out as the iOS app's is (WorkflowMarketView.swift):
// two shelves — what is subscribed to once and read on the home page, and what
// is run when it is wanted — holding the computer's own template library, a
// page for a workflow pasted in from elsewhere, and a page for a playbook.
//
// One thing is left out on purpose: the three workflows the iOS app carries in
// its own code. The computer's library already has them — both apps put the
// same six templates there when they lay the scripts down — and a copy frozen
// into an app is the copy that goes stale (the iOS source says so of the paper
// digest, which it took out for that reason).

class MarketActions(
    val back: () -> Unit,
    val refresh: () -> Unit,
    /** A conversation that begins as a workflow builder. */
    val build: () -> Unit,
    /** One of the person's own workflow templates: the editor, with its steps. */
    val openTemplate: (ServerTemplate) -> Unit,
    val openPlaybook: (ServerTemplate) -> Unit,
    /** A conversation with the playbook's text in the box, not sent. */
    val usePlaybook: (ServerTemplate) -> Unit,
    val subscribe: (MarketItem) -> Unit,
    val deleteTemplate: (ServerTemplate) -> Unit,
    /** A pasted workflow, read: its own page follows. */
    val imported: (MarketItem) -> Unit,
    val dismissError: () -> Unit = {},
)

/** A capsule key on a row: filled for the thing to do, tinted for the other. */
@Composable
private fun SmallKey(label: String, prominent: Boolean, enabled: Boolean, tag: String, onClick: () -> Unit) {
    val fill = if (prominent) Palette.accent else Palette.accent.copy(alpha = 0.16f)
    val ink = if (prominent) Color.White else Palette.accent
    Text(label, color = if (enabled) ink else Palette.secondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
        modifier = Modifier.clip(CircleShape).background(if (enabled) fill else Palette.surface2).then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 12.dp, vertical = 6.dp).semantics { if (!enabled) disabled() }.testTag(tag))
}

@Composable
private fun Tag(text: String, ink: Color = Palette.accent, tag: String = "") =
    Text(text, color = ink, fontSize = 11.sp, lineHeight = 14.sp, maxLines = 1,
        modifier = Modifier.clip(CircleShape).background(Palette.surface2).padding(horizontal = 6.dp, vertical = 1.dp).then(if (tag.isEmpty()) Modifier else Modifier.testTag(tag)))

@Composable
private fun Fact(glyph: ImageVector, text: String, color: Color) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
    Icon(glyph, contentDescription = null, tint = color, modifier = Modifier.size(11.dp))
    Text(text, color = color, fontSize = 11.sp, maxLines = 1)
}

@Composable
private fun relative(seconds: Long): String = remember(seconds) { DateUtils.getRelativeTimeSpanString(seconds * 1000, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString() }

/** The word on a subscribe key that is off because something stands in the way. */
@Composable
private fun SubscribeBlock.label(): String = when (this) {
    SubscribeBlock.NameConflict -> stringResource(R.string.mk_blocked_name_conflict)
    SubscribeBlock.NameFirst -> stringResource(R.string.mk_blocked_name_first)
    is SubscribeBlock.AgentMissing -> stringResource(R.string.mk_blocked_agent, agent.name.lowercase())
}

/** The sentence under it: which name is taken, why it cannot be told whose it is, and the one thing that gets out of it. Null when nothing is in the way. */
@Composable
internal fun MarketUi.note(item: MarketItem): String? = when (val state = state(item)) {
    is SubscriptionState.NameTaken -> stringResource(R.string.mk_note_name_taken, item.scheduleName, state.sharedBy)
    SubscriptionState.UnnamedBucket -> stringResource(R.string.mk_note_unnamed, item.scheduleName)
    SubscriptionState.None, SubscriptionState.Subscribed -> (block(item) as? SubscribeBlock.AgentMissing)?.let { stringResource(R.string.mk_note_agent, it.agent.fullName(), it.agent.name.lowercase()) }
}

/** An agent by its full name (the iOS app's `backend.label`). */
private fun AgentBackend.fullName(): String = when (this) {
    AgentBackend.Claude -> "Claude Code"
    AgentBackend.Codex -> "OpenAI Codex"
    AgentBackend.Cursor -> "Cursor Agent"
    AgentBackend.Antigravity -> "Antigravity"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MarketScreen(ui: MarketUi, on: MarketActions) {
    var importing by rememberSaveable { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<ServerTemplate?>(null) }
    // The turning mark at the top is for a pull; the first read says "Loading…" on the page itself.
    var pulled by remember { mutableStateOf(false) }
    LaunchedEffect(ui.loading) { if (!ui.loading) pulled = false }
    Box(Modifier.fillMaxSize().background(Palette.bg)) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().testTag("market-page")) {
            PageBar("Workflow Market", "market-back", on.back) {
                Box(Modifier.size(44.dp).clip(CircleShape).clickable { importing = true }.semantics { contentDescription = "Import JSON" }.testTag("market-import"), contentAlignment = Alignment.Center) {
                    Icon(Glyph.trayDown, contentDescription = null, tint = Palette.accent, modifier = Modifier.size(22.dp))
                }
            }
            PullToRefreshBox(isRefreshing = pulled && ui.loading, onRefresh = { pulled = true; on.refresh() }, modifier = Modifier.fillMaxWidth().weight(1f)) {
                LazyColumn(Modifier.fillMaxSize().testTag("market-list")) {
                    item(key = " intro") {
                        Text(stringResource(R.string.mk_intro), color = Palette.secondary, fontSize = 12.sp, lineHeight = 17.sp,
                            modifier = Modifier.padding(start = 26.dp, end = 26.dp, top = 10.dp, bottom = 12.dp).testTag("market-intro"))
                    }
                    item(key = " build") {
                        CardRow {
                            Row(Modifier.fillMaxWidth().clickable(onClick = on.build).padding(horizontal = 14.dp, vertical = 12.dp).semantics(mergeDescendants = true) {}.testTag("market-build"),
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Icon(Glyph.hammer, contentDescription = null, tint = Palette.accent, modifier = Modifier.size(26.dp))
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(stringResource(R.string.mk_build_title), color = Palette.primary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                                    Text(stringResource(R.string.mk_build_subtitle), color = Palette.secondary, fontSize = 12.sp, lineHeight = 16.sp)
                                }
                                Icon(Glyph.chevronRight, contentDescription = null, tint = Palette.tertiary, modifier = Modifier.size(12.dp))
                            }
                        }
                    }
                    if (ui.loadError != null || (ui.loading && ui.templates.isEmpty())) item(key = " state") {
                        Spacer(Modifier.height(14.dp))
                        CardRow {
                            if (ui.loadError != null) Text(ui.loadError, color = Palette.red, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(14.dp).testTag("market-error"))
                            else Row(Modifier.padding(14.dp).testTag("market-loading"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                androidx.compose.material3.CircularProgressIndicator(color = Palette.secondary, trackColor = Palette.hairline, strokeWidth = 1.6.dp, modifier = Modifier.size(16.dp))
                                Text("Loading…", color = Palette.secondary, fontSize = 15.sp)
                            }
                        }
                    }
                    shelf("pub", Glyph.sunrise, R.string.mk_shelf_publications, Market.publications(ui.templates), R.string.mk_pub_footer, ui, on) { pendingDelete = it }
                    shelf("cap", Glyph.wand, R.string.mk_shelf_capabilities, Market.capabilities(ui.templates),
                        if (ui.templates.isEmpty()) R.string.mk_cap_footer_empty else R.string.mk_cap_footer_mixed, ui, on) { pendingDelete = it }
                    item(key = " end") { Spacer(Modifier.height(24.dp)) }
                }
            }
        }
        ActionFeedback(ui.toast, ui.actionError, on.dismissError)
    }
    // The file on the computer is the only copy: asked about first.
    pendingDelete?.let { t ->
        AlertDialog(onDismissRequest = { pendingDelete = null }, containerColor = Palette.surface,
            text = { Text(stringResource(R.string.mk_delete_template_confirm, t.name.ifEmpty { t.file }), color = Palette.primary, fontSize = 15.sp, lineHeight = 21.sp, modifier = Modifier.testTag("market-delete-prompt")) },
            confirmButton = { DialogWord(stringResource(R.string.mk_delete_template), Palette.red, "market-delete-confirm", bold = true) { on.deleteTemplate(t); pendingDelete = null } },
            dismissButton = { DialogWord(stringResource(R.string.cancel), Palette.accent, "market-delete-cancel") { pendingDelete = null } })
    }
    if (importing) ImportSheet(onImport = { importing = false; on.imported(it) }) { importing = false }
}

private fun LazyListScope.shelf(id: String, glyph: ImageVector, title: Int, rows: List<ServerTemplate>, footer: Int, ui: MarketUi, on: MarketActions, onDelete: (ServerTemplate) -> Unit) {
    item(key = " $id-head") {
        Row(Modifier.padding(start = 26.dp, end = 26.dp, top = 18.dp, bottom = 6.dp).testTag("market-shelf-$id"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(glyph, contentDescription = null, tint = Palette.secondary, modifier = Modifier.size(14.dp))
            Text(stringResource(title), color = Palette.secondary, fontSize = 12.sp)
        }
    }
    card(rows, key = { "$id " + it.file }) { t -> TemplateRow(t, ui, on, onDelete) }
    item(key = " $id-foot") { SectionFooter(stringResource(footer)) }
}

/**
 * One of the computer's templates on a shelf. A workflow opens the editor with
 * its steps — to change, run once, or save as a daily schedule; a playbook
 * opens its own page; a file that did not parse stays in sight with what was
 * wrong, so that it can be mended. Held down, a workflow's file can be removed.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TemplateRow(t: ServerTemplate, ui: MarketUi, on: MarketActions, onDelete: (ServerTemplate) -> Unit) {
    val broken = Market.isBroken(t)
    val opens: (() -> Unit)? = when {
        t.isUsablePlaybook -> ({ on.openPlaybook(t) })
        t.ok && !t.isPlaybook && t.spec != null -> ({ on.openTemplate(t) })
        else -> null
    }
    var menu by remember { mutableStateOf(false) }
    Box {
        Column(Modifier.fillMaxWidth()
            .then(if (t.isUsablePlaybook) Modifier.clickable { on.openPlaybook(t) } else Modifier.combinedClickable(enabled = true, onClick = { opens?.invoke() }, onLongClick = { menu = true }))
            .padding(horizontal = 14.dp, vertical = 10.dp).testTag("market-row"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(t.name.ifEmpty { t.file }, color = if (broken) Palette.secondary else Palette.primary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false).testTag("market-row-name"))
                Tag(stringResource(R.string.mk_chip_mine))
                if (t.isPlaybook) Tag(stringResource(R.string.mk_chip_playbook), tag = "market-row-playbook")
                if (t.isPublication) PublicationChip()
            }
            if (broken) {
                Text(t.error ?: "Unreadable template file.", color = Palette.red, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("market-row-error"))
            } else {
                if (!t.summary.isNullOrEmpty()) Text(t.summary!!, color = Palette.secondary, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (t.isPlaybook) Text(stringResource(R.string.mk_char_count, t.body.orEmpty().length), color = Palette.accent, fontSize = 11.sp)
                    else t.steps?.let { Text("$it steps", color = Palette.accent, fontSize = 11.sp, modifier = Modifier.testTag("market-row-steps")) }
                    t.mtime?.takeIf { it > 0 }?.let { Text(relative(it), color = Palette.secondary, fontSize = 11.sp) }
                }
                // A playbook's one verb, on the shelf: into a new conversation.
                if (t.isUsablePlaybook) Box(Modifier.padding(top = 2.dp)) { SmallKey(stringResource(R.string.mk_use_in_chat), prominent = true, enabled = true, tag = "market-use-playbook") { on.usePlaybook(t) } }
                // …and a publication's: subscribed to here, in one tap, at the hour the key names.
                val item = t.marketItem
                if (item != null && item.isPublication) SubscribeOnRow(item, ui) { on.subscribe(item) }
            }
        }
        if (!t.isUsablePlaybook) DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(text = { Text(stringResource(R.string.mk_delete_template), color = Palette.red) }, modifier = Modifier.testTag("market-row-delete"),
                leadingIcon = { Icon(Glyph.trash, contentDescription = null, tint = Palette.red, modifier = Modifier.size(18.dp)) }, onClick = { menu = false; onDelete(t) })
        }
    }
}

/**
 * Subscribe, on a row. It waits while the first read is out — subscribing
 * blind could make a second daily schedule — and when it is off for a reason
 * the reason is written under it: a grey key with nothing said is the thing
 * this is here to prevent.
 */
@Composable
private fun SubscribeOnRow(item: MarketItem, ui: MarketUi, onSubscribe: () -> Unit) {
    val subscribed = ui.isSubscribed(item)
    val note = ui.note(item)
    val busy = item.id in ui.busy
    val label = if (subscribed) stringResource(R.string.mk_subscribed)
        else ui.block(item)?.label() ?: if (busy) stringResource(R.string.mk_subscribing) else stringResource(R.string.mk_subscribe_daily, item.subscribeTime)
    Column(Modifier.padding(top = 2.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        SmallKey(label, prominent = true, enabled = !(subscribed || busy || ui.unjudged || note != null), tag = "market-subscribe", onClick = onSubscribe)
        if (note != null) Text(note, color = Palette.secondary, fontSize = 11.sp, lineHeight = 15.sp, modifier = Modifier.testTag("market-subscribe-note"))
    }
}

// ---- bringing one in

/**
 * A workflow somebody shared, pasted in as text. What is checked here is only
 * that it is one; what makes it safe to bring in is that it comes out as an
 * item, whose page says what it may do before any key about it can be pressed.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ImportSheet(onImport: (MarketItem) -> Unit, onClose: () -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val clipboard = LocalClipboardManager.current
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Palette.bg) {
        Column(Modifier.fillMaxWidth().imePadding().padding(horizontal = 16.dp).padding(bottom = 24.dp).testTag("import-sheet"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text("Import workflow", color = Palette.primary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.cancel), color = Palette.accent, fontSize = 16.sp,
                    modifier = Modifier.align(Alignment.CenterStart).clip(RoundedCornerShape(8.dp)).clickable(onClick = onClose).padding(8.dp).testTag("import-cancel"))
                val can = text.isNotBlank()
                Text("Review", color = Palette.accent, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.align(Alignment.CenterEnd).alpha(if (can) 1f else 0.4f).clip(RoundedCornerShape(8.dp)).then(if (can) Modifier.clickable {
                        when (val r = MarketItem.import(text)) {
                            is MarketItem.Imported.Ok -> { error = null; onImport(r.item) }
                            is MarketItem.Imported.Refused -> error = r.why
                        }
                    } else Modifier).padding(8.dp).semantics { if (!can) disabled() }.testTag("import-review"))
            }
            Text("Paste a workflow JSON someone shared with you (a market item or a bare spec). You'll see its steps and safety warnings before anything reaches the editor — and nothing ever runs automatically.",
                color = Palette.secondary, fontSize = 12.sp, lineHeight = 17.sp)
            BasicTextField(text, { text = it; error = null }, textStyle = TextStyle(color = Palette.primary, fontSize = 12.sp, lineHeight = 16.sp, fontFamily = FontFamily.Monospace),
                cursorBrush = SolidColor(Palette.accent),
                modifier = Modifier.fillMaxWidth().heightIn(min = 180.dp, max = 320.dp).clip(RoundedCornerShape(10.dp)).background(Palette.surface).padding(10.dp).testTag("import-text"))
            error?.let {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Glyph.warning, contentDescription = null, tint = Palette.red, modifier = Modifier.size(13.dp))
                    Text(it, color = Palette.red, fontSize = 12.sp, lineHeight = 16.sp, modifier = Modifier.testTag("import-error"))
                }
            }
            Row(Modifier.clip(RoundedCornerShape(8.dp)).clickable { clipboard.getText()?.text?.let { text = it; error = null } }.padding(vertical = 6.dp).testTag("import-paste"),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Glyph.clipboard, contentDescription = null, tint = Palette.accent, modifier = Modifier.size(16.dp))
                Text("Paste from clipboard", color = Palette.accent, fontSize = 15.sp)
            }
        }
    }
}

// ---- one workflow's own page

class MarketDetailActions(
    val back: () -> Unit,
    val subscribe: (MarketItem) -> Unit,
    val runIssueNow: (MarketItem) -> Unit,
    val install: (MarketItem) -> Unit,
    /** Run once, now, in the folder the sheet settled: the run's page follows. */
    val run: (WorkflowSpec) -> Unit,
    /** The editor, with this workflow's steps and the time it suggests. */
    val customize: (MarketItem) -> Unit,
    val dismissError: () -> Unit = {},
)

/**
 * A workflow before anything is done with it: what it may do, its shape, each
 * step as it is written, and then the keys — Subscribe for a publication,
 * Install and Run for anything else, and the editor for changing it first.
 * One that can run anything without asking keeps every key off until the
 * person has said they read its steps. [dirs]: the folders offered for a run.
 */
@Composable
fun MarketDetailScreen(ui: MarketUi, item: MarketItem, dirs: List<String>, on: MarketDetailActions) {
    var acknowledged by rememberSaveable(item.id) { mutableStateOf(false) }
    var running by remember { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current
    val locked = item.needsAcknowledgement && !acknowledged
    Box(Modifier.fillMaxSize().background(Palette.bg)) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().testTag("market-detail")) {
            PageBar(item.title, "market-detail-back", on.back) {
                Box(Modifier.size(44.dp).clip(CircleShape).clickable { clipboard.setText(AnnotatedString(WorkflowShare.exportJson(item))) }
                    .semantics { contentDescription = "Copy JSON" }.testTag("market-copy"), contentAlignment = Alignment.Center) {
                    Icon(Glyph.clipboard, contentDescription = null, tint = Palette.accent, modifier = Modifier.size(20.dp))
                }
            }
            Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                // Who it is from and which agents it uses; one the computer does not have is shown faint.
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (b in item.backends) Row(Modifier.alpha(if (ui.hasAgent(b)) 1f else 0.3f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            AgentMark(b, 16.dp)
                            Text(b.tag(), color = Palette.secondary, fontSize = 12.sp)
                        }
                        Spacer(Modifier.weight(1f))
                        Text("by ${item.author}", color = Palette.secondary, fontSize = 11.sp, modifier = Modifier.testTag("market-author"))
                    }
                    if (item.summary.isNotEmpty()) Text(item.summary, color = Palette.primary, fontSize = 15.sp, lineHeight = 20.sp)
                    if (item.tags.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { for (t in item.tags) Tag(t, Palette.secondary) }
                }
                SafetyCard(item, acknowledged) { acknowledged = it }
                if (item.spec.steps.size > 1) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Label("Flow")
                    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Palette.surface.copy(alpha = 0.4f)).padding(vertical = 6.dp)) {
                        WorkflowGraphView(item.graphNodes, scrolls = false)
                    }
                }
                val shown = Market.presentation(item.spec)
                if (!shown.isEmpty) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Label("Presentation")
                    Row(Modifier.horizontalScroll(rememberScrollState()).testTag("market-presentation"), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        shown.publishDir?.let { Tag(stringResource(R.string.mk_chip_publish, it), Palette.secondary) }
                        if (shown.folds.isNotEmpty()) Tag(stringResource(R.string.mk_chip_fold, shown.folds.joinToString(stringResource(R.string.mk_list_separator))), Palette.secondary)
                        if (shown.actions > 0) Tag(stringResource(R.string.mk_chip_actions, shown.actions), Palette.secondary)
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Label("Steps")
                    item.spec.steps.forEachIndexed { i, step -> StepCard(i + 1, step) }
                }
                Column(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val busy = item.id in ui.busy
                    if (item.isPublication) {
                        val subscribed = ui.isSubscribed(item)
                        val taken = ui.block(item) != null
                        WideKey(if (subscribed) Glyph.checkCircle else if (taken) Glyph.warning else Glyph.sunrise,
                            if (subscribed) stringResource(R.string.mk_subscribed) else ui.block(item)?.label() ?: stringResource(if (busy) R.string.mk_subscribing else R.string.mk_subscribe),
                            dimmed = locked || subscribed || taken || ui.unjudged, enabled = !(locked || subscribed || taken || busy || ui.unjudged), tag = "detail-subscribe") { on.subscribe(item) }
                        if (!locked && subscribed) WideKey(Glyph.play, stringResource(R.string.mk_run_issue_now), dimmed = false, enabled = !busy, tag = "detail-issue-now", plain = true) { on.runIssueNow(item) }
                        Note(if (locked) "Acknowledge the risk above to continue." else ui.note(item) ?: stringResource(R.string.mk_subscribe_detail_note, item.subscribeTime), "detail-note")
                    } else {
                        val installed = ui.isInstalled(item)
                        WideKey(if (installed) Glyph.checkCircle else Glyph.trayDown, stringResource(if (installed) R.string.mk_installed else if (busy) R.string.mk_installing else R.string.mk_install),
                            dimmed = locked || installed, enabled = !(locked || installed || busy), tag = "detail-install") { on.install(item) }
                        WideKey(Glyph.play, stringResource(R.string.mk_run), dimmed = locked, enabled = !locked, tag = "detail-run") { running = true }
                        Note(if (locked) "Acknowledge the risk above to continue." else stringResource(R.string.mk_install_detail_note), "detail-note")
                    }
                    Row(Modifier.fillMaxWidth().alpha(if (locked) 0.4f else 1f).clip(RoundedCornerShape(12.dp)).background(Palette.surface)
                        .then(if (locked) Modifier else Modifier.clickable { on.customize(item) }).padding(vertical = 10.dp).semantics(mergeDescendants = true) { if (locked) disabled() }.testTag("detail-customize"),
                        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                        Icon(Glyph.sliders, contentDescription = null, tint = Palette.accent, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(8.dp))
                        Text(stringResource(R.string.mk_customize), color = Palette.accent, fontSize = 15.sp)
                    }
                    Note(stringResource(R.string.mk_customize_note), "detail-customize-note")
                }
            }
        }
        ActionFeedback(ui.toast, ui.actionError, on.dismissError)
    }
    if (running) RunSheet(item, ui.computer, ui.projectDir, dirs, onRun = { running = false; on.run(it) }) { running = false }
}

@Composable
private fun Label(text: String) = Text(text, color = Palette.secondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)

@Composable
private fun Note(text: String, tag: String) = Text(text, color = Palette.secondary, fontSize = 11.sp, lineHeight = 15.sp, modifier = Modifier.testTag(tag))

/** A page's wide key: tinted, dimmer when it would do nothing. [plain]: the quieter of two. */
@Composable
private fun WideKey(glyph: ImageVector, label: String, dimmed: Boolean, enabled: Boolean, tag: String, plain: Boolean = false, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().alpha(if (dimmed) 0.4f else 1f).clip(RoundedCornerShape(12.dp)).background(Palette.accent.copy(alpha = if (dimmed) 0.06f else if (plain) 0.10f else 0.18f))
        .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier).padding(vertical = 11.dp).semantics(mergeDescendants = true) { if (!enabled) disabled() }.testTag(tag),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        Icon(glyph, contentDescription = null, tint = Palette.accent, modifier = Modifier.size(17.dp))
        Spacer(Modifier.size(8.dp))
        Text(label, color = Palette.accent, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** What it may do, in sentences worked out from its steps; and, for one with no limits at all, the switch that unlocks its keys. */
@Composable
private fun SafetyCard(item: MarketItem, acknowledged: Boolean, onAcknowledge: (Boolean) -> Unit) {
    val warnings = item.warnings
    val color = if (warnings.isEmpty()) Palette.green else Palette.orange
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(color.copy(alpha = 0.12f)).padding(12.dp).testTag("market-safety"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (warnings.isEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Glyph.lock, contentDescription = null, tint = Palette.green, modifier = Modifier.size(13.dp))
                Text("Read-only — explores and plans, doesn't change anything.", color = Palette.green, fontSize = 12.sp, lineHeight = 16.sp, modifier = Modifier.testTag("market-read-only"))
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Glyph.warning, contentDescription = null, tint = Palette.orange, modifier = Modifier.size(13.dp))
                Text("Before you run this", color = Palette.orange, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
            for (w in warnings) Text("• $w", color = Palette.secondary, fontSize = 12.sp, lineHeight = 16.sp, modifier = Modifier.testTag("market-warning"))
        }
        if (item.needsAcknowledgement) Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("I've read every step — this can run anything on my server.", color = Palette.primary, fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Switch(acknowledged, onAcknowledge, modifier = Modifier.testTag("market-acknowledge"), colors = SwitchDefaults.colors(checkedTrackColor = Palette.orange, checkedThumbColor = Palette.primary,
                uncheckedTrackColor = Palette.surface2, uncheckedThumbColor = Palette.midGray, uncheckedBorderColor = Palette.hairline))
        }
    }
}

/**
 * A step, as it is written. Where it runs when that is not the workflow's own
 * folder, and the line that checks it, are said in orange: on a workflow
 * brought in from elsewhere those are the two places to look.
 */
@Composable
private fun StepCard(n: Int, step: WorkflowStep) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Palette.surface).padding(12.dp).testTag("market-step"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (step.isCommand) Icon(Glyph.terminal, contentDescription = null, tint = Palette.secondary, modifier = Modifier.size(18.dp)) else AgentMark(step.backend, 18.dp)
            Text("$n. ${step.id}", color = Palette.primary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Tag(Market.modeLabel(step), Palette.secondary, tag = "market-step-mode")
        }
        if (step.dependsOn.isNotEmpty()) Text("needs: " + step.dependsOn.joinToString(", "), color = Palette.accent, fontSize = 11.sp)
        step.dir?.takeIf { it.isNotEmpty() }?.let { Fact(Glyph.folder, "runs in: $it", Palette.orange) }
        if (step.isCommand) Text("$ " + step.command, color = Palette.secondary, fontSize = 12.sp, lineHeight = 16.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.testTag("market-step-command"))
        else Text(step.prompt, color = Palette.secondary, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 14, overflow = TextOverflow.Ellipsis)
        step.verify?.takeIf { it.isNotBlank() }?.let { Fact(Glyph.shield, "verify: $it", Palette.orange) }
    }
}

/**
 * The one thing asked before a run from here: which folder. It starts as the
 * person's own on this computer unless the workflow names a real one, and an
 * empty one is refused — the workflow would land wherever the computer's
 * shell happens to wake up.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RunSheet(item: MarketItem, computer: String, projectDir: String, dirs: List<String>, onRun: (WorkflowSpec) -> Unit, onClose: () -> Unit) {
    var dir by rememberSaveable { mutableStateOf(item.spec.dir.takeIf { it.isNotEmpty() && it != "~" } ?: projectDir) }
    var choosing by remember { mutableStateOf(false) }
    val trimmed = dir.trim()
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Palette.bg) {
        Column(Modifier.fillMaxWidth().imePadding().padding(horizontal = 16.dp).padding(bottom = 24.dp).testTag("run-sheet")) {
            Box(Modifier.fillMaxWidth().padding(bottom = 8.dp), contentAlignment = Alignment.Center) {
                Text(item.title, color = Palette.primary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 72.dp))
                Text(stringResource(R.string.cancel), color = Palette.accent, fontSize = 16.sp,
                    modifier = Modifier.align(Alignment.CenterStart).clip(RoundedCornerShape(8.dp)).clickable(onClick = onClose).padding(8.dp).testTag("run-cancel"))
                val can = trimmed.isNotEmpty()
                Text(stringResource(R.string.mk_run_now), color = Palette.accent, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.align(Alignment.CenterEnd).alpha(if (can) 1f else 0.4f).clip(RoundedCornerShape(8.dp))
                        .then(if (can) Modifier.clickable { onRun(item.spec.copy(dir = trimmed)) } else Modifier).padding(8.dp).semantics { if (!can) disabled() }.testTag("run-go"))
            }
            Text("RUN IN DIRECTORY", color = Palette.secondary, fontSize = 12.sp, modifier = Modifier.padding(start = 14.dp, top = 8.dp, bottom = 6.dp))
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Palette.surface)) {
                Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp)) {
                    if (dir.isEmpty()) Text("Working directory", color = Palette.tertiary, fontSize = 16.sp)
                    BasicTextField(dir, { dir = it }, singleLine = true, textStyle = TextStyle(color = Palette.primary, fontSize = 16.sp), cursorBrush = SolidColor(Palette.accent),
                        modifier = Modifier.fillMaxWidth().testTag("run-dir"))
                }
                if (dirs.size > 1) {
                    Box(Modifier.fillMaxWidth().padding(start = 14.dp).height(1.dp).background(Palette.hairline))
                    Box {
                        Text(stringResource(R.string.mk_change_dir), color = Palette.accent, fontSize = 15.sp,
                            modifier = Modifier.fillMaxWidth().clickable { choosing = true }.padding(horizontal = 14.dp, vertical = 12.dp).testTag("run-dir-change"))
                        DropdownMenu(expanded = choosing, onDismissRequest = { choosing = false }) {
                            for (d in dirs) DropdownMenuItem(text = { Text(d, color = Palette.primary, fontSize = 14.sp) }, modifier = Modifier.testTag("run-dir-choice"), onClick = { choosing = false; dir = d })
                        }
                    }
                }
            }
            Text(if (trimmed.isEmpty()) stringResource(R.string.mk_run_empty_dir) else stringResource(R.string.mk_run_ready, computer), color = Palette.secondary, fontSize = 12.sp, lineHeight = 17.sp,
                modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 7.dp).testTag("run-footer"))
        }
    }
}

// ---- a playbook

/**
 * A playbook: a method written out, read here whole. It has one verb — into a
 * new conversation, the text in the box for the person to read and send — and
 * no editor, no subscribing and no running: the computer refuses to start a
 * playbook as a workflow, and this page says the same.
 */
@Composable
fun PlaybookScreen(t: ServerTemplate, onUse: () -> Unit, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().background(Palette.bg).safeDrawingPadding().testTag("playbook-page")) {
        PageBar(t.name.ifEmpty { t.file }, "playbook-back", onBack)
        Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Tag(stringResource(R.string.mk_chip_playbook))
                    Text(stringResource(R.string.mk_char_count, t.body.orEmpty().length), color = Palette.secondary, fontSize = 11.sp, modifier = Modifier.testTag("playbook-chars"))
                    t.mtime?.takeIf { it > 0 }?.let { Text(relative(it), color = Palette.secondary, fontSize = 11.sp) }
                }
                if (!t.summary.isNullOrEmpty()) Text(t.summary!!, color = Palette.primary, fontSize = 15.sp, lineHeight = 20.sp)
            }
            // What a playbook is, and what "use" does: it becomes the conversation's first message, so read it.
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Palette.green.copy(alpha = 0.12f)).padding(12.dp).testTag("playbook-nature"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Glyph.book, contentDescription = null, tint = Palette.green, modifier = Modifier.size(14.dp))
                    Text(stringResource(R.string.mk_playbook_nature), color = Palette.green, fontSize = 12.sp, lineHeight = 16.sp)
                }
                Text(stringResource(R.string.mk_playbook_explainer), color = Palette.secondary, fontSize = 12.sp, lineHeight = 16.sp)
            }
            // A playbook has no steps. A file that carries some all the same is told on, by the rules any workflow is judged by.
            val smuggled = t.spec?.let { MarketItem("playbook", t.name, spec = it).warnings }.orEmpty()
            if (smuggled.isNotEmpty()) Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Palette.orange.copy(alpha = 0.12f)).padding(12.dp).testTag("playbook-smuggled"),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Glyph.warning, contentDescription = null, tint = Palette.orange, modifier = Modifier.size(13.dp))
                    Text(stringResource(R.string.mk_playbook_smuggled), color = Palette.orange, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
                for (w in smuggled) Text("• $w", color = Palette.secondary, fontSize = 12.sp, lineHeight = 16.sp)
            }
            if (!t.body.isNullOrEmpty()) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Label(stringResource(R.string.mk_playbook_body))
                Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Palette.surface).padding(12.dp).testTag("playbook-body")) { MessageText(t.body!!, Palette.primary) }
            }
            if (t.isUsablePlaybook) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                WideKey(Glyph.textBubble, stringResource(R.string.mk_use_in_chat), dimmed = false, enabled = true, tag = "playbook-use", onClick = onUse)
                Note(stringResource(R.string.mk_playbook_footer), "playbook-footer")
            }
        }
    }
}

