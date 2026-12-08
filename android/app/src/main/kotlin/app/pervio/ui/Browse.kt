package app.pervio.ui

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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pervio.R
import app.pervio.core.chat.DirAutocomplete
import app.pervio.core.chat.ServerFs
import app.pervio.core.sessions.ProjectInfo
import app.pervio.core.chat.ChatGroup
import app.pervio.core.sessions.SessionSummary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * What a page that picks a folder asks of the computer. [list] never throws:
 * a folder that cannot be listed comes back with the computer's word for why
 * (`outside` the entry's folder, `not-found`, `not-dir`, `permission`…).
 */
class DirSource(
    val list: suspend (path: String) -> ServerFs.Listing,
    /** The folders worked in before, the latest first. */
    val recent: suspend () -> List<ProjectInfo>,
)

private fun tail(path: String) = path.trimEnd('/').substringAfterLast('/').ifEmpty { path }

/** A page's top line: the way back, and what the page is. */
@Composable
internal fun PageBar(title: String, backTag: String, onBack: () -> Unit, trailing: @Composable (() -> Unit)? = null) {
    Box(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp), contentAlignment = Alignment.Center) {
        Text(title, color = Palette.primary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.MiddleEllipsis,
            modifier = Modifier.padding(horizontal = if (trailing == null) 56.dp else 96.dp).testTag("page-title"))
        val back = stringResource(R.string.chat_back)
        Box(Modifier.align(Alignment.CenterStart).size(44.dp).clip(CircleShape).clickable(onClick = onBack).semantics { contentDescription = back }.testTag(backTag),
            contentAlignment = Alignment.Center) { Icon(Glyph.chevronLeft, contentDescription = null, tint = Palette.primary, modifier = Modifier.size(24.dp)) }
        if (trailing != null) Box(Modifier.align(Alignment.CenterEnd)) { trailing() }
    }
}

/** One row on a card's ground, standing alone. */
@Composable
internal fun CardRow(modifier: Modifier = Modifier, content: @Composable () -> Unit) =
    Box(modifier.padding(horizontal = 12.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Palette.surface)) { content() }

/**
 * A path, completed as it is typed: a quarter of a second after the last key
 * the folder typed so far is listed on the computer and its sub-folders that
 * fit are offered as chips; a tap fills that level and the next is listed.
 * One listing per folder: a longer beginning under the same one is matched
 * here, with no further trip.
 */
@Composable
private fun DirField(text: String, onText: (String) -> Unit, source: DirSource, tag: String, onDone: () -> Unit = {}) {
    var chips by remember { mutableStateOf(emptyList<String>()) }
    var listedParent by remember { mutableStateOf<String?>(null) }
    var entries by remember { mutableStateOf(emptyList<ServerFs.Entry>()) }
    LaunchedEffect(text) {
        delay(250)
        val parent = DirAutocomplete.split(text).parent
        if (parent != listedParent) {
            val listing = source.list(parent)
            if (listing.error != null) { chips = emptyList(); return@LaunchedEffect }
            listedParent = parent
            entries = listing.entries
        }
        chips = DirAutocomplete.completions(text, entries)
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box {
            if (text.isEmpty()) Text("~/path/to/project", color = Palette.tertiary, fontSize = 15.sp, fontFamily = FontFamily.Monospace)
            BasicTextField(text, onText, singleLine = true, textStyle = TextStyle(color = Palette.primary, fontSize = 15.sp, fontFamily = FontFamily.Monospace),
                cursorBrush = SolidColor(Palette.accent),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { onDone() }), modifier = Modifier.fillMaxWidth().testTag(tag))
        }
        if (chips.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (c in chips) Text(tail(c) + "/", color = Palette.primary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clip(CircleShape).background(Palette.surface2).border(1.dp, Palette.hairline, CircleShape).clickable { onText(c) }
                    .padding(horizontal = 10.dp, vertical = 5.dp).testTag("dir-chip"))
        }
    }
}

/**
 * Ask the computer whether [typed] can be worked in: it must be there, be a
 * folder, and sit inside the entry's own. The fence is kept on the computer,
 * not guessed here. Returns the computer's word for why not, or null.
 */
private suspend fun DirSource.refusal(typed: String): String? = list(typed).error

/**
 * "Choose a directory": look through the computer's real folders, type a path
 * with completions, or take one worked in before. The iOS app's
 * DirectoryPickerSheet; used for a new conversation somewhere else.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DirectoryPickerSheet(source: DirSource, startPath: String, onPick: (String) -> Unit, onClose: () -> Unit) {
    var typed by rememberSaveable { mutableStateOf("") }
    var note by remember { mutableStateOf<String?>(null) }
    var checking by remember { mutableStateOf(false) }
    var recent by remember { mutableStateOf<List<ProjectInfo>?>(null) }
    // The browser, when it is up: the folder shown, and whether another is being read.
    var browsing by remember { mutableStateOf<ServerFs.Listing?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        recent = try { source.recent() } catch (c: CancellationException) { throw c } catch (t: Throwable) { emptyList() }
    }
    fun pick(path: String) { path.trim().takeIf { it.isNotEmpty() }?.let(onPick) }
    fun open(path: String) {
        busy = true
        if (browsing == null) browsing = ServerFs.Listing(path = path)
        scope.launch {
            var listing = source.list(path)
            // A first look that fails outright (the starting folder is gone) opens at home instead of on an error over nothing.
            if (listing.error != null && browsing?.entries.isNullOrEmpty() && path != "~") listing = source.list("~").let { home -> if (home.error == null) home else listing }
            browsing = if (listing.error == null) listing else browsing?.copy(error = listing.error)
            busy = false
        }
    }
    fun useTyped() {
        val p = typed.trim()
        if (p.isEmpty() || checking) return
        checking = true
        scope.launch {
            val why = source.refusal(p)
            checking = false
            if (why == null) { note = null; pick(p) } else note = why
        }
    }

    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Palette.bg) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.92f).testTag("dir-sheet")) {
            val shown = browsing
            Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp).padding(bottom = 4.dp), contentAlignment = Alignment.Center) {
                Text(stringResource(if (shown == null) R.string.dir_choose_title else R.string.fs_title), color = Palette.primary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                if (shown == null) Text(stringResource(R.string.cancel), color = Palette.accent, fontSize = 16.sp,
                    modifier = Modifier.align(Alignment.CenterStart).clip(RoundedCornerShape(8.dp)).clickable(onClick = onClose).padding(8.dp).testTag("dir-cancel"))
                else {
                    val back = stringResource(R.string.chat_back)
                    Box(Modifier.align(Alignment.CenterStart).size(40.dp).clip(CircleShape).clickable { browsing = null }.semantics { contentDescription = back }.testTag("dir-back"),
                        contentAlignment = Alignment.Center) { Icon(Glyph.chevronLeft, contentDescription = null, tint = Palette.accent, modifier = Modifier.size(20.dp)) }
                }
            }
            if (shown != null) {
                // A file stands for the folder it is in: this page picks a place to work, not a file.
                ServerFilesBody(shown, busy, onOpen = { it?.let(::open) }, onTake = { file -> ServerFs.parent(file)?.let(::pick) }, onHandoff = ::pick,
                    dirAction = stringResource(R.string.dir_use_this))
                return@Column
            }
            LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                item {
                    CardRow {
                        Row(Modifier.fillMaxWidth().clickable { open(startPath) }.padding(horizontal = 14.dp, vertical = 12.dp).testTag("dir-browse"),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Icon(Glyph.folder, contentDescription = null, tint = Palette.accent, modifier = Modifier.size(18.dp))
                            Text(stringResource(R.string.dir_browse), color = Palette.accent, fontSize = 15.sp, modifier = Modifier.weight(1f))
                            Icon(Glyph.chevronRight, contentDescription = null, tint = Palette.tertiary, modifier = Modifier.size(13.dp))
                        }
                    }
                }
                item {
                    SectionHeader(stringResource(R.string.dir_type_path))
                    CardRow {
                        Column {
                            Box(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) { DirField(typed, { typed = it }, source, "dir-typed", onDone = ::useTyped) }
                            Box(Modifier.fillMaxWidth().padding(start = 14.dp).height(1.dp).background(Palette.hairline))
                            val ready = typed.isNotBlank() && !checking
                            Row(Modifier.fillMaxWidth().alpha(if (ready) 1f else 0.4f).then(if (ready) Modifier.clickable { useTyped() } else Modifier)
                                .padding(horizontal = 14.dp, vertical = 12.dp).testTag("dir-use"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Icon(Glyph.check, contentDescription = null, tint = Palette.accent, modifier = Modifier.size(16.dp))
                                Text(if (checking) "…" else stringResource(R.string.dir_use_this), color = Palette.accent, fontSize = 15.sp)
                            }
                            note?.let {
                                Box(Modifier.fillMaxWidth().padding(start = 14.dp).height(1.dp).background(Palette.hairline))
                                Text(fsError(it), color = Palette.orange, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp).testTag("dir-note"))
                            }
                        }
                    }
                    SectionFooter(stringResource(R.string.dir_type_hint))
                }
                item { SectionHeader(stringResource(R.string.dir_recent)) }
                val rows = recent
                when {
                    rows == null -> item { CardRow { Text("…", color = Palette.secondary, fontSize = 15.sp, modifier = Modifier.padding(14.dp)) } }
                    rows.isEmpty() -> item { CardRow { Text("—", color = Palette.secondary, fontSize = 15.sp, modifier = Modifier.padding(14.dp).testTag("dir-no-recent")) } }
                    else -> card(rows, key = { it.path }) { p ->
                        Row(Modifier.fillMaxWidth().clickable { pick(p.path) }.padding(horizontal = 14.dp, vertical = 10.dp).testTag("dir-recent"),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Icon(Glyph.folder, contentDescription = null, tint = Palette.accent, modifier = Modifier.size(18.dp))
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(tail(p.path), color = Palette.primary, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                                Text(p.path, color = Palette.secondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                            }
                            if (p.path == startPath) Text(stringResource(R.string.dir_default_tag), color = Palette.tertiary, fontSize = 11.sp)
                        }
                    }
                }
                item { Box(Modifier.height(20.dp)) }
            }
        }
    }
}

/**
 * A computer's folders (the iOS app's ProjectsView): open any directory —
 * looked for or typed — or one that has conversations in it. A long press on
 * a folder makes it the one a new conversation starts in.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ProjectsScreen(ui: ProjectsUi, dirs: DirSource, onOpen: (String) -> Unit, onSetDefault: (String) -> Unit, onRetry: () -> Unit, onBack: () -> Unit,
                   onWorkflows: (() -> Unit)? = null) {
    var typed by rememberSaveable { mutableStateOf("") }
    var note by remember { mutableStateOf<String?>(null) }
    var checking by remember { mutableStateOf(false) }
    var picking by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun openTyped() {
        val p = typed.trim()
        if (p.isEmpty() || checking) return
        checking = true
        scope.launch {
            val why = dirs.refusal(p)
            checking = false
            if (why == null) { note = null; onOpen(p) } else note = why
        }
    }
    Column(Modifier.fillMaxSize().background(Palette.bg).safeDrawingPadding().imePadding().testTag("projects-page")) {
        PageBar(ui.computer, "projects-back", onBack)
        LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
            item {
                SectionHeader("Open a directory")
                CardRow {
                    Column {
                        Row(Modifier.fillMaxWidth().clickable { picking = true }.padding(horizontal = 14.dp, vertical = 12.dp).testTag("projects-browse"),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Icon(Glyph.folder, contentDescription = null, tint = Palette.accent, modifier = Modifier.size(18.dp))
                            Text(stringResource(R.string.dir_browse), color = Palette.accent, fontSize = 15.sp)
                        }
                        Box(Modifier.fillMaxWidth().padding(start = 14.dp).height(1.dp).background(Palette.hairline))
                        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Box(Modifier.weight(1f)) { DirField(typed, { typed = it }, dirs, "projects-typed", onDone = ::openTyped) }
                            val ready = typed.isNotBlank() && !checking
                            // Checked on the computer before it opens: there, a folder, and inside this entry's own.
                            Text(if (checking) "…" else "Open", color = Palette.accent, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.alpha(if (ready) 1f else 0.4f).clip(RoundedCornerShape(8.dp)).then(if (ready) Modifier.clickable { openTyped() } else Modifier).testTag("projects-open"))
                        }
                        note?.let {
                            Box(Modifier.fillMaxWidth().padding(start = 14.dp).height(1.dp).background(Palette.hairline))
                            Text(fsError(it), color = Palette.orange, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp).testTag("projects-note"))
                        }
                    }
                }
            }
            // The computer's multi-step workflows: their own pages, reached from here as on the iOS page.
            if (onWorkflows != null) item {
                SectionHeader("Workflows")
                CardRow {
                    Row(Modifier.fillMaxWidth().clickable(onClick = onWorkflows).padding(horizontal = 14.dp, vertical = 11.dp).semantics(mergeDescendants = true) {}.testTag("projects-workflows"),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(Glyph.branch, contentDescription = null, tint = Palette.accent, modifier = Modifier.size(22.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("Multi-step workflows", color = Palette.primary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                            Text("Chain Claude & Codex across steps", color = Palette.secondary, fontSize = 12.sp)
                        }
                        Icon(Glyph.chevronRight, contentDescription = null, tint = Palette.tertiary, modifier = Modifier.size(12.dp))
                    }
                }
            }
            item { SectionHeader("Projects with history") }
            val rows = ui.projects
            when {
                rows == null -> item { Waiting("Loading…") }
                ui.failed && rows.isEmpty() -> item {
                    CardRow {
                        Row(Modifier.fillMaxWidth().clickable(onClick = onRetry).padding(14.dp).testTag("projects-failed"), verticalAlignment = Alignment.CenterVertically) {
                            Text("Couldn't load projects.", color = Palette.orange, fontSize = 14.sp, modifier = Modifier.weight(1f))
                            Text(stringResource(R.string.home_retry), color = Palette.accent, fontSize = 14.sp)
                        }
                    }
                }
                rows.isEmpty() -> item { CardRow { Text("No projects found yet.", color = Palette.secondary, fontSize = 15.sp, modifier = Modifier.padding(14.dp).testTag("projects-empty")) } }
                else -> card(rows, key = { it.path }) { p ->
                    var menu by remember { mutableStateOf(false) }
                    Row(Modifier.fillMaxWidth().combinedClickable(onClick = { onOpen(p.path) }, onLongClick = { menu = true }).padding(horizontal = 14.dp, vertical = 10.dp).testTag("project-row"),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(Glyph.folder, contentDescription = null, tint = Palette.accent, modifier = Modifier.size(22.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(tail(p.path), color = Palette.primary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.MiddleEllipsis,
                                    modifier = Modifier.weight(1f, fill = false))
                                if (p.path == ui.defaultDir) TagChip(stringResource(R.string.dir_default_tag), Palette.accent, Palette.accent.copy(alpha = 0.18f), "project-default")
                            }
                            Text("${p.sessions} conversations · ${p.path}", color = Palette.secondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Icon(Glyph.chevronRight, contentDescription = null, tint = Palette.tertiary, modifier = Modifier.size(13.dp))
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text(stringResource(R.string.dir_set_default), color = Palette.primary) }, modifier = Modifier.testTag("project-set-default"),
                                leadingIcon = { Icon(Glyph.pin, contentDescription = null, tint = Palette.secondary, modifier = Modifier.size(18.dp)) },
                                onClick = { menu = false; onSetDefault(p.path) })
                        }
                    }
                }
            }
            item { Box(Modifier.height(20.dp)) }
        }
    }
    if (picking) DirectoryPickerSheet(dirs, ui.defaultDir, onPick = { picking = false; onOpen(it) }) { picking = false }
}

/**
 * One folder's conversations (the iOS app's SessionsView): a new one in this
 * folder, and the ones held here — pinned first, each opened by a tap and
 * renamed, pinned or deleted from a long press.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FolderScreen(ui: FolderUi, onNew: () -> Unit, onOpen: (SessionSummary) -> Unit, onRename: (SessionSummary, String) -> Unit,
                 onPin: (SessionSummary, Boolean) -> Unit, onDelete: (SessionSummary) -> Unit, onRetry: () -> Unit, onBack: () -> Unit,
                 onTerminal: (() -> Unit)? = null, onOpenGroup: (ChatGroup) -> Unit = {}) {
    var renaming by remember { mutableStateOf<SessionSummary?>(null) }
    var deleting by remember { mutableStateOf<SessionSummary?>(null) }
    renaming?.let { s -> RenameDialog(s.customTitle.orEmpty(), onSave = { onRename(s, it); renaming = null }, onCancel = { renaming = null }) }
    deleting?.let { s -> DeleteConversationDialog(s.title, onDelete = { onDelete(s); deleting = null }, onCancel = { deleting = null }) }
    Column(Modifier.fillMaxSize().background(Palette.bg).safeDrawingPadding().testTag("folder-page")) {
        PageBar(tail(ui.dir), "folder-back", onBack)
        LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
            item {
                Box(Modifier.height(8.dp))
                CardRow {
                    Column {
                        Row(Modifier.fillMaxWidth().clickable(onClick = onNew).padding(horizontal = 14.dp, vertical = 13.dp).testTag("folder-new"),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Icon(Glyph.compose, contentDescription = null, tint = Palette.accent, modifier = Modifier.size(20.dp))
                            Text("New conversation", color = Palette.accent, fontSize = 16.sp)
                        }
                        // A live shell in this folder, kept on the computer between visits.
                        if (onTerminal != null) {
                            Box(Modifier.fillMaxWidth().padding(start = 46.dp).height(1.dp).background(Palette.hairline))
                            Row(Modifier.fillMaxWidth().clickable(onClick = onTerminal).padding(horizontal = 14.dp, vertical = 13.dp).testTag("folder-terminal"),
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Icon(Glyph.terminal, contentDescription = null, tint = Palette.accent, modifier = Modifier.size(20.dp))
                                Text("Terminal", color = Palette.accent, fontSize = 16.sp)
                            }
                        }
                    }
                }
            }
            item { SectionHeader("History") }
            // A group is one row, above the conversations; its members hide behind it.
            if (ui.groups.isNotEmpty()) card(ui.groups, key = { "group " + it.id }) { g -> GroupRow(g) { onOpenGroup(g) } }
            val rows = ui.sessions
            when {
                rows == null -> item { Waiting("Loading…") }
                ui.failed && rows.isEmpty() -> item {
                    CardRow {
                        Row(Modifier.fillMaxWidth().clickable(onClick = onRetry).padding(14.dp).testTag("folder-failed"), verticalAlignment = Alignment.CenterVertically) {
                            Text("Couldn't load conversations.", color = Palette.orange, fontSize = 14.sp, modifier = Modifier.weight(1f))
                            Text(stringResource(R.string.home_retry), color = Palette.accent, fontSize = 14.sp)
                        }
                    }
                }
                rows.isEmpty() && ui.groups.isNotEmpty() -> Unit
                rows.isEmpty() -> item { CardRow { Text("No conversations here yet.", color = Palette.secondary, fontSize = 15.sp, modifier = Modifier.padding(14.dp).testTag("folder-empty")) } }
                else -> card(rows, key = { it.id }) { s ->
                    var menu by remember { mutableStateOf(false) }
                    val run = ui.runs[s.id]
                    Row(Modifier.fillMaxWidth().combinedClickable(onClick = { onOpen(s) }, onLongClick = { menu = true }).padding(horizontal = 14.dp, vertical = 10.dp).testTag("folder-row"),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        AgentMark(s.agent, 24.dp)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(s.title, color = Palette.primary, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            // The folders this conversation was handed, besides its own.
                            s.dirs?.takeIf { it.isNotEmpty() }?.let { dirs ->
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    for (d in dirs.take(3)) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.testTag("folder-row-dir")) {
                                        Icon(Glyph.folder, contentDescription = null, tint = Palette.secondary, modifier = Modifier.size(10.dp))
                                        Text(tail(d), color = Palette.secondary, fontSize = 11.sp, maxLines = 1)
                                    }
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (s.modified > 0) Text(relativeTime(s.modified), color = Palette.secondary, fontSize = 11.sp)
                                when (run) {
                                    RunBadge.Running -> Text(stringResource(R.string.home_run_running), color = Palette.accent, fontSize = 11.sp, modifier = Modifier.testTag("badge-running"))
                                    RunBadge.Waiting -> Text(stringResource(R.string.home_run_waiting), color = Palette.orange, fontSize = 11.sp, fontWeight = FontWeight.Medium, modifier = Modifier.testTag("badge-waiting"))
                                    null -> Unit
                                }
                            }
                        }
                        if (s.pinned == true) Icon(Glyph.pin, contentDescription = null, tint = Palette.tertiary, modifier = Modifier.size(12.dp).testTag("row-pinned"))
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text(stringResource(R.string.rename_conversation), color = Palette.primary) }, modifier = Modifier.testTag("row-rename"),
                                leadingIcon = { Icon(Glyph.pencil, contentDescription = null, tint = Palette.secondary, modifier = Modifier.size(18.dp)) },
                                onClick = { menu = false; renaming = s })
                            DropdownMenuItem(text = { Text(stringResource(if (s.pinned == true) R.string.unpin else R.string.pin), color = Palette.primary) }, modifier = Modifier.testTag("row-pin"),
                                leadingIcon = { Icon(Glyph.pin, contentDescription = null, tint = Palette.secondary, modifier = Modifier.size(18.dp)) },
                                onClick = { menu = false; onPin(s, s.pinned != true) })
                            // Never while its task is going, and not while it is pinned: the computer keeps a pinned conversation until it is unpinned.
                            if (run == null && s.pinned != true) DropdownMenuItem(text = { Text(stringResource(R.string.delete), color = Palette.red) }, modifier = Modifier.testTag("row-delete"),
                                leadingIcon = { Icon(Glyph.trash, contentDescription = null, tint = Palette.red, modifier = Modifier.size(18.dp)) },
                                onClick = { menu = false; deleting = s })
                        }
                    }
                }
            }
            item { Box(Modifier.height(20.dp)) }
        }
    }
}
