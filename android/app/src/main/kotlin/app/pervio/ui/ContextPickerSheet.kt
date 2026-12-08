package app.pervio.ui

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pervio.R
import app.pervio.core.chat.ContextDoc
import app.pervio.core.sessions.ProjectDoc
import app.pervio.core.sessions.ProjectInfo
import app.pervio.core.sessions.SessionSearchHit
import app.pervio.core.sessions.SessionSummary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * What the Context page asks of the computer. Each is one command; a failure
 * is thrown and the page says so where the rows would be.
 */
class ContextSource(
    /** Every folder that has conversations — what is handed over is not kept to the folder this computer was added with. */
    val projects: suspend () -> List<ProjectInfo>,
    val sessions: suspend (dir: String) -> List<SessionSummary>,
    /** The notes, rules and memory files of a folder; a computer whose scripts do not know them lists none. */
    val docs: suspend (dir: String) -> List<ProjectDoc>,
    val search: suspend (query: String) -> List<SessionSearchHit>,
)

internal fun relativeTime(seconds: Long): String =
    DateUtils.getRelativeTimeSpanString(seconds * 1000, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()

/**
 * Is [path] (a folder as the computer names it, whole) the conversation's own
 * [currentDir]? That one may be written from home ("~/site") while the
 * computer answers with whole paths, so "~/site" also matches ".../site". A
 * bare "~" matches nothing — the phone does not know where home is — and the
 * mark is simply not shown.
 */
internal fun isCurrentProject(path: String, currentDir: String): Boolean =
    path == currentDir || (currentDir.startsWith("~/") && path.endsWith("/" + currentDir.drop(2)))

/**
 * "Context": past conversations — and the notes a folder's agents read on
 * their own — handed to the message being written as background. Laid out as
 * the iOS app's page is (ContextPickerSheet.swift): the folders, this
 * conversation's first; inside one, tick what to bring and one key brings it
 * all; and a search across every folder by what was said.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ContextPickerSheet(
    source: ContextSource, currentDir: String, currentSessionId: String?,
    onPick: (projectPath: String, SessionSummary) -> Unit,
    onPickMany: (projectPath: String, List<SessionSummary>, docs: List<String>) -> Unit,
    /**
     * [remote]: the page lists ANOTHER computer, and a pick is carried here
     * through the phone — the lines that describe a pick on this computer (the
     * command to page further back, the 300 KB document) do not hold and are
     * not shown. [header]: above the search box, whose computer this is.
     */
    remote: Boolean = false, header: (@Composable () -> Unit)? = null,
    onClose: () -> Unit,
) {
    var projects by remember { mutableStateOf<List<ProjectInfo>?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var opened by remember { mutableStateOf<ProjectInfo?>(null) }
    // Search runs when it is submitted, never while typing: each one reads
    // every conversation on the computer. A query that is set = results are shown.
    var searchText by remember { mutableStateOf("") }
    var query by remember { mutableStateOf<String?>(null) }
    var searching by remember { mutableStateOf(false) }
    var searchError by remember { mutableStateOf(false) }
    var hits by remember { mutableStateOf<List<SessionSearchHit>>(emptyList()) }
    var searchJob by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        try {
            projects = source.projects()
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            loadError = "Couldn't load the projects."
            projects = emptyList()
        }
    }

    fun clearSearch() { searchJob?.cancel(); searchJob = null; query = null; searching = false; searchError = false; hits = emptyList() }
    fun runSearch() {
        val q = searchText.trim()
        if (q.isEmpty()) return clearSearch()
        searchJob?.cancel()
        query = q; searching = true; searchError = false; hits = emptyList()
        // A search started again drops the one before it: a late answer never replaces a newer one's.
        searchJob = scope.launch {
            try {
                hits = source.search(q)
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                searchError = true
            }
            searching = false
        }
    }

    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Palette.bg) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.92f).testTag("context-sheet")) {
            val inside = opened
            Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp).padding(bottom = 4.dp), contentAlignment = Alignment.Center) {
                Text(inside?.path?.trimEnd('/')?.substringAfterLast('/') ?: stringResource(R.string.context_title), color = Palette.primary, fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.MiddleEllipsis, modifier = Modifier.padding(horizontal = 76.dp))
                if (inside != null) {
                    val back = stringResource(R.string.chat_back)
                    Box(Modifier.align(Alignment.CenterStart).size(40.dp).clip(CircleShape).clickable { opened = null }.semantics { contentDescription = back }.testTag("context-back"),
                        contentAlignment = Alignment.Center) { Icon(Glyph.chevronLeft, contentDescription = null, tint = Palette.accent, modifier = Modifier.size(20.dp)) }
                } else {
                    Text(stringResource(R.string.cancel), color = Palette.accent, fontSize = 16.sp,
                        modifier = Modifier.align(Alignment.CenterStart).clip(RoundedCornerShape(8.dp)).clickable(onClick = onClose).padding(8.dp).testTag("context-cancel"))
                }
            }
            if (inside != null) {
                ProjectLayer(source, inside, currentSessionId, remote) { sessions, docs -> onPickMany(inside.path, sessions, docs) }
                return@Column
            }
            header?.invoke()

            val shape = RoundedCornerShape(10.dp)
            Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp).fillMaxWidth().clip(shape).background(Palette.surface).border(1.dp, Palette.hairline, shape)
                .padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Icon(Glyph.magnifier, contentDescription = null, tint = Palette.secondary, modifier = Modifier.size(14.dp))
                Box(Modifier.weight(1f)) {
                    if (searchText.isEmpty()) Text(stringResource(R.string.context_search_hint), color = Palette.secondary, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    BasicTextField(searchText, { searchText = it; if (it.isBlank()) clearSearch() }, singleLine = true,
                        textStyle = TextStyle(color = Palette.primary, fontSize = 15.sp), cursorBrush = SolidColor(Palette.accent),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { runSearch() }),
                        modifier = Modifier.fillMaxWidth().testTag("context-search"))
                }
                if (searchText.isNotEmpty()) Icon(Glyph.xCircle, contentDescription = null, tint = Palette.secondary,
                    modifier = Modifier.size(16.dp).clip(CircleShape).clickable { searchText = ""; clearSearch() }.testTag("context-search-clear"))
            }

            val asked = query
            val all = projects
            when {
                asked != null && searching -> Waiting("Searching…")
                asked != null && searchError -> Text(stringResource(R.string.context_search_failed), color = Palette.red, fontSize = 12.sp, modifier = Modifier.padding(16.dp).testTag("context-error"))
                asked != null && hits.isEmpty() -> Text(stringResource(R.string.context_no_mentions, asked), color = Palette.secondary, fontSize = 15.sp, modifier = Modifier.padding(16.dp).testTag("context-none"))
                asked != null -> LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                    card(hits, key = { it.project + "\n" + it.id }) { hit ->
                        val current = hit.id == currentSessionId
                        // The conversation being written into is shown and cannot be picked: it is not background to itself.
                        Column(Modifier.fillMaxWidth().then(if (current) Modifier.semantics(mergeDescendants = true) {} else Modifier.clickable { onPick(hit.project, hit.summary) })
                            .padding(horizontal = 14.dp, vertical = 10.dp).testTag("context-hit"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(hit.projectName, color = if (current) Palette.secondary else Palette.primary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                                    maxLines = 1, overflow = TextOverflow.MiddleEllipsis, modifier = Modifier.weight(1f, fill = false))
                                if (current) TagChip(stringResource(R.string.context_current), Palette.secondary, Palette.surface2, "context-current")
                            }
                            if (hit.snippet.isNotEmpty()) Text(hit.snippet, color = Palette.secondary, fontSize = 12.sp, lineHeight = 17.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                            AgentAndTime(hit.agent.tag(), hit.modified)
                        }
                    }
                    if (!remote) item { SectionFooter(stringResource(R.string.context_search_footer, ContextDoc.TURN_LIMIT)) }
                }
                all == null -> Waiting("Loading…")
                loadError != null -> Text(loadError!!, color = Palette.red, fontSize = 12.sp, modifier = Modifier.padding(16.dp).testTag("context-error"))
                all.isEmpty() -> Text(stringResource(R.string.context_none_on_server), color = Palette.secondary, fontSize = 15.sp, modifier = Modifier.padding(16.dp).testTag("context-empty"))
                else -> LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                    // This conversation's folder first; the rest as the computer orders them, the latest worked in on top.
                    val mine = all.filter { isCurrentProject(it.path, currentDir) }
                    card(mine + all.filter { !isCurrentProject(it.path, currentDir) }, key = { it.path }) { p ->
                        Row(Modifier.fillMaxWidth().clickable { opened = p }.padding(horizontal = 14.dp, vertical = 10.dp).testTag("context-project"), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(p.path.trimEnd('/').substringAfterLast('/').ifEmpty { p.path }, color = Palette.primary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                                        maxLines = 1, overflow = TextOverflow.MiddleEllipsis, modifier = Modifier.weight(1f, fill = false))
                                    if (isCurrentProject(p.path, currentDir)) TagChip(stringResource(R.string.context_this_project), Palette.accent, Palette.accent.copy(alpha = 0.18f), "context-this-project")
                                }
                                Text(p.path, color = Palette.secondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(stringResource(R.string.context_session_count, p.sessions), color = Palette.accent, fontSize = 11.sp)
                                    if (p.modified > 0) Text(relativeTime(p.modified), color = Palette.secondary, fontSize = 11.sp)
                                }
                            }
                            Icon(Glyph.chevronRight, contentDescription = null, tint = Palette.tertiary, modifier = Modifier.size(13.dp))
                        }
                    }
                    if (!remote) item { SectionFooter(stringResource(R.string.context_projects_footer)) }
                }
            }
        }
    }
}

/**
 * One folder: its notes, Claude's memory for it, and its conversations — tick
 * what to bring, then one key attaches them all. The files are listed by name
 * so what goes over is seen before it does.
 */
@Composable
private fun ProjectLayer(source: ContextSource, project: ProjectInfo, currentSessionId: String?, remote: Boolean = false, onBring: (List<SessionSummary>, List<String>) -> Unit) {
    var sessions by remember(project.path) { mutableStateOf<List<SessionSummary>?>(null) }
    var docs by remember(project.path) { mutableStateOf<List<ProjectDoc>>(emptyList()) }
    var failed by remember(project.path) { mutableStateOf(false) }
    var tickedSessions by remember(project.path) { mutableStateOf(setOf<String>()) }
    var tickedDocs by remember(project.path) { mutableStateOf(setOf<String>()) }
    var explaining by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(project.path) {
        try {
            sessions = source.sessions(project.path)
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            failed = true
            sessions = emptyList()
        }
        // The folder's own files ride along; a computer that does not know them lists none.
        docs = try { source.docs(project.path) } catch (c: CancellationException) { throw c } catch (t: Throwable) { emptyList() }
    }

    val rows = sessions
    when {
        rows == null -> Waiting("Loading…")
        failed -> Text("Couldn't load this project's conversations.", color = Palette.red, fontSize = 12.sp, modifier = Modifier.padding(16.dp).testTag("context-error"))
        rows.isEmpty() && docs.isEmpty() -> Text(stringResource(R.string.context_none_in_project), color = Palette.secondary, fontSize = 15.sp, modifier = Modifier.padding(16.dp).testTag("context-empty"))
        else -> Column(Modifier.fillMaxWidth().fillMaxHeight()) {
            LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                val notes = docs.filter { !it.isMemory }
                val memory = docs.filter { it.isMemory }
                @Composable fun docRow(d: ProjectDoc) {
                    val on = d.path in tickedDocs
                    Row(Modifier.fillMaxWidth().toggleable(on, role = Role.Checkbox) { tickedDocs = if (on) tickedDocs - d.path else tickedDocs + d.path }
                        .padding(horizontal = 14.dp, vertical = 10.dp).testTag("context-doc"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Tick(on)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(d.name, color = Palette.primary, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.MiddleEllipsis, modifier = Modifier.weight(1f, fill = false))
                                // Whose file it is: the agents that read it by themselves. A tap says so in words.
                                if (d.readBy.isNotEmpty()) Row(Modifier.clip(RoundedCornerShape(6.dp)).clickable { explaining = d.kind }.padding(2.dp).testTag("context-doc-marks"),
                                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                    for (a in d.readBy) AgentMark(a, 14.dp)
                                    if (d.isMemory) Text(stringResource(R.string.context_memory_word), color = Palette.secondary, fontSize = 11.sp)
                                }
                            }
                            Text(d.path, color = Palette.secondary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.StartEllipsis)
                        }
                        Text(fileSize(d.bytes), color = Palette.tertiary, fontSize = 11.sp)
                    }
                }
                if (notes.isNotEmpty()) {
                    item { SectionHeader(stringResource(R.string.context_notes_section)) }
                    card(notes, key = { "doc " + it.path }) { docRow(it) }
                }
                if (memory.isNotEmpty()) {
                    item { SectionHeader(stringResource(R.string.context_memory_section)) }
                    card(memory, key = { "doc " + it.path }) { docRow(it) }
                    item { SectionFooter(stringResource(R.string.context_memory_footer)) }
                }
                if (rows.isNotEmpty()) {
                    item { SectionHeader(stringResource(R.string.context_conversations_section)) }
                    card(rows, key = { "session " + it.id }) { s ->
                        val current = s.id == currentSessionId
                        val on = s.id in tickedSessions
                        Column(Modifier.fillMaxWidth()
                            .then(if (current) Modifier.semantics(mergeDescendants = true) {} else Modifier.toggleable(on, role = Role.Checkbox) { tickedSessions = if (on) tickedSessions - s.id else tickedSessions + s.id })
                            .padding(horizontal = 14.dp, vertical = 10.dp).testTag("context-row"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (!current) Tick(on)
                                Text(s.title, color = if (current) Palette.secondary else Palette.primary, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false))
                                if (current) TagChip(stringResource(R.string.context_current), Palette.secondary, Palette.surface2, "context-current")
                            }
                            AgentAndTime(s.agent.tag(), s.modified)
                        }
                    }
                    if (!remote) item { SectionFooter(stringResource(R.string.context_session_footer)) }
                }
            }
            val count = tickedSessions.size + tickedDocs.size
            val shape = RoundedCornerShape(10.dp)
            Box(Modifier.fillMaxWidth().background(Palette.surface).padding(horizontal = 16.dp, vertical = 8.dp)) {
                Box(Modifier.fillMaxWidth().clip(shape).background(if (count == 0) Palette.surface2 else Palette.accent)
                    .then(if (count == 0) Modifier else Modifier.clickable {
                        // In the order shown, not the order ticked.
                        onBring(rows.filter { it.id in tickedSessions }, docs.filter { it.path in tickedDocs }.map { it.path })
                    }).padding(vertical = 11.dp).testTag("context-attach"), contentAlignment = Alignment.Center) {
                    Text(if (count == 0) stringResource(R.string.context_bring_none) else stringResource(R.string.context_bring, count),
                        color = if (count == 0) Palette.tertiary else Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }

    explaining?.let { kind ->
        AlertDialog(onDismissRequest = { explaining = null }, containerColor = Palette.surface,
            title = { Text(docKind(kind), color = Palette.primary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("context-doc-kind")) },
            confirmButton = { DialogWord("OK", Palette.accent, "context-doc-ok", bold = true) { explaining = null } })
    }
}

@Composable
private fun docKind(kind: String): String = when (kind) {
    "claude-md" -> stringResource(R.string.context_kind_claude_md)
    "agents-md" -> stringResource(R.string.context_kind_agents_md)
    "rules" -> stringResource(R.string.context_kind_rules)
    "cursor-rules" -> stringResource(R.string.context_kind_cursor_rules)
    "memory" -> stringResource(R.string.context_kind_memory)
    else -> kind
}

/** A group of rows on one rounded ground, a hairline between each two. */
internal fun <T> LazyListScope.card(rows: List<T>, key: (T) -> Any, row: @Composable (T) -> Unit) {
    items(rows.size, key = { key(rows[it]) }) { i ->
        val shape = when {
            rows.size == 1 -> RoundedCornerShape(12.dp)
            i == 0 -> RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp)
            i == rows.lastIndex -> RoundedCornerShape(bottomStart = 12.dp, bottomEnd = 12.dp)
            else -> RoundedCornerShape(0.dp)
        }
        Column(Modifier.padding(horizontal = 12.dp).fillMaxWidth().clip(shape).background(Palette.surface)) {
            if (i > 0) Box(Modifier.fillMaxWidth().padding(start = 14.dp).height(1.dp).background(Palette.hairline))
            row(rows[i])
        }
    }
}

@Composable
internal fun SectionHeader(text: String) =
    Text(text.uppercase(), color = Palette.secondary, fontSize = 12.sp, modifier = Modifier.padding(start = 26.dp, end = 26.dp, top = 16.dp, bottom = 6.dp))

@Composable
internal fun SectionFooter(text: String) =
    Text(text, color = Palette.secondary, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(start = 26.dp, end = 26.dp, top = 7.dp, bottom = 10.dp))

@Composable
internal fun Waiting(word: String) = Row(Modifier.fillMaxWidth().padding(24.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
    CircularProgressIndicator(color = Palette.secondary, trackColor = Palette.hairline, strokeWidth = 1.6.dp, modifier = Modifier.size(16.dp))
    Text(word, color = Palette.secondary, fontSize = 15.sp, modifier = Modifier.padding(start = 10.dp))
}

/** A small word on a tinted ground. It keeps its width; the name beside it is the one that gives. */
@Composable
internal fun TagChip(text: String, color: Color, ground: Color, tag: String) =
    Text(text, color = color, fontSize = 11.sp, maxLines = 1, softWrap = false, modifier = Modifier.clip(CircleShape).background(ground).padding(horizontal = 6.dp, vertical = 2.dp).testTag(tag))

@Composable
private fun AgentAndTime(agent: String, modified: Long) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
    Text(agent, color = Palette.accent, fontSize = 11.sp, modifier = Modifier.clip(CircleShape).background(Palette.surface2).padding(horizontal = 6.dp, vertical = 1.dp))
    if (modified > 0) Text(relativeTime(modified), color = Palette.secondary, fontSize = 11.sp)
}

/** The round mark at the head of a row that can be ticked. */
@Composable
private fun Tick(on: Boolean) {
    Box(Modifier.size(20.dp).clip(CircleShape).then(if (on) Modifier.background(Palette.accent) else Modifier.border(1.5.dp, Palette.secondary, CircleShape)), contentAlignment = Alignment.Center) {
        if (on) Icon(Glyph.check, contentDescription = null, tint = Color.White, modifier = Modifier.size(12.dp))
    }
}
