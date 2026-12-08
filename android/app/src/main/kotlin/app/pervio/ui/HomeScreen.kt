package app.pervio.ui

import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pervio.R
import app.pervio.core.provision.ProvisionOutcome
import app.pervio.core.sessions.AgentBackend
import app.pervio.core.sessions.HomeProject
import app.pervio.core.chat.ChatGroup
import app.pervio.core.workflow.ArchivePublication
import app.pervio.core.sessions.SessionSummary
import app.pervio.data.ServerProfile
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date

/**
 * The entry page, laid out as the iOS app's is (HomeDashboard.swift): the
 * otter and a greeting, a line to ask something on, the chips under it, what
 * is running, the recent conversations, and at the foot the computer in use.
 * What that page has and this app does not yet (workflows, the morning
 * paper) is left out rather than drawn as a key that does nothing.
 */
@Composable
fun HomeScreen(
    state: HomeState,
    computers: List<ServerProfile>,
    onRetry: () -> Unit,
    onAllowLocalNetwork: () -> Unit,
    onOpen: (SessionSummary) -> Unit,
    onNew: (AgentBackend) -> Unit,
    onAddComputer: () -> Unit,
    onSwitch: (String) -> Unit,
    onRemove: (String) -> Unit,
    onNotifications: () -> Unit = {},
    /** Words typed on this page: a new conversation that opens already saying them. */
    onAsk: (AgentBackend, String) -> Unit = { agent, _ -> onNew(agent) },
    now: Long = System.currentTimeMillis(),
    /** A row held down: name it, pin it, delete it. */
    onRename: (SessionSummary, String) -> Unit = { _, _ -> },
    onPin: (SessionSummary, Boolean) -> Unit = { _, _ -> },
    onDelete: (SessionSummary) -> Unit = {},
    onEditComputer: (ServerProfile) -> Unit = {},
    onSettings: () -> Unit = {},
    /** A conversation held in a folder below the entry's own, and that folder's whole list. */
    onOpenGroup: (ChatGroup) -> Unit = {},
    publications: PublicationsUi = PublicationsUi(), onOpenPublication: (ArchivePublication) -> Unit = {}, onReprint: (ArchivePublication) -> Unit = {},
    onOpenIn: (dir: String, SessionSummary) -> Unit = { _, s -> onOpen(s) },
    onFolder: (dir: String) -> Unit = {},
    onToggleFolder: (dir: String) -> Unit = {},
    onDeleteIn: (dir: String, SessionSummary) -> Unit = { _, s -> onDelete(s) },
    /** "New chat in another directory…": what the page that picks one reads (null, and it is not offered), and the folder picked. */
    dirs: DirSource? = null,
    onNewIn: (AgentBackend, dir: String) -> Unit = { agent, _ -> onNew(agent) },
    /** The computer's line at the foot: into its folders. */
    onProjects: () -> Unit = {},
    /** A computer that cannot be reached: look at the way to it step by step. */
    onCheckup: () -> Unit = {},
    /** The two keys about workflows under the line to type on: the computer's workflows, and building one in a conversation (null, and the key is not shown). */
    onWorkflows: (() -> Unit)? = null,
    build: BuildSource? = null,
    /** The word at the foot that manages the saved computers: their own page. Null, and it opens a small menu here instead. */
    onServers: (() -> Unit)? = null,
) {
    val profile = when (state) {
        HomeState.NoComputer -> null
        is HomeState.NeedsLocalNetwork -> state.profile
        is HomeState.Working -> state.profile
        is HomeState.Failed -> state.profile
        is HomeState.Ready -> state.profile
    }
    Column(Modifier.fillMaxSize().background(Palette.bg).safeDrawingPadding().imePadding()) {
        Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 20.dp)) {
            Spacer(Modifier.height(18.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { Greeting(now) }
                val label = stringResource(R.string.settings_title)
                Box(Modifier.size(40.dp).clip(CircleShape).clickable(onClick = onSettings).semantics { contentDescription = label }.testTag("home-settings"), contentAlignment = Alignment.Center) {
                    Icon(Glyph.gear, contentDescription = null, tint = Palette.secondary, modifier = Modifier.size(22.dp))
                }
            }
            Spacer(Modifier.height(20.dp))
            when (state) {
                HomeState.NoComputer -> {
                    Text(stringResource(R.string.home_no_computer), color = Palette.primary, fontSize = 15.sp, modifier = Modifier.testTag("status-none"))
                    Text(stringResource(R.string.home_no_computer_why), color = Palette.secondary, fontSize = 13.sp, lineHeight = 19.sp,
                        modifier = Modifier.padding(top = 6.dp, bottom = 18.dp))
                    Prominent(stringResource(R.string.home_add_computer), "home-add", onAddComputer)
                }
                is HomeState.NeedsLocalNetwork -> {
                    Text(stringResource(R.string.home_local_network_why), color = Palette.secondary, fontSize = 13.sp, lineHeight = 19.sp,
                        modifier = Modifier.testTag("status-local-network"))
                    Word(stringResource(R.string.home_local_network_allow), "home-allow-local", onAllowLocalNetwork)
                }
                is HomeState.Working -> Text(
                    stringResource(
                        when (state.step) {
                            HomeState.Step.Connecting -> R.string.home_connecting
                            HomeState.Step.Scripts -> R.string.home_scripts
                            HomeState.Step.Reading -> R.string.home_reading
                        },
                    ),
                    color = Palette.secondary, fontSize = 13.sp, modifier = Modifier.testTag("status-working"),
                )
                is HomeState.Failed -> {
                    val refusal = state.refusal
                    Text(
                        if (refusal != null) stringResource(when (refusal.why) {
                            app.pervio.net.RouteRefused.Why.Unpinned -> R.string.home_failed_route_unpinned
                            app.pervio.net.RouteRefused.Why.SharedPassword -> R.string.home_failed_route_shared_password
                            app.pervio.net.RouteRefused.Why.MissingSecret -> R.string.home_failed_route_missing_secret
                        }, refusal.hop, refusal.at)
                        else stringResource(
                            when (state.why) {
                                HomeState.Why.HostKey -> R.string.home_failed_hostkey
                                HomeState.Why.Login -> R.string.home_failed_login
                                HomeState.Why.Unreachable -> R.string.home_failed_unreachable
                                HomeState.Why.Other, HomeState.Why.Route -> R.string.home_failed_other
                            },
                        ),
                        color = Palette.orange, fontSize = 13.sp, lineHeight = 19.sp, modifier = Modifier.testTag("status-failed"),
                    )
                    if (refusal == null) Text(state.detail, color = Palette.secondary, fontSize = 12.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.padding(top = 6.dp))
                    Word(stringResource(R.string.home_retry), "home-retry", onRetry)
                    // The way out of a line that says only "cannot": a login the computer refused is fixed in its
                    // settings; anything else is looked at step by step.
                    when (state.why) {
                        HomeState.Why.Login, HomeState.Why.HostKey, HomeState.Why.Route -> Word(stringResource(R.string.home_open_settings), "home-open-settings") { onEditComputer(state.profile) }
                        HomeState.Why.Unreachable, HomeState.Why.Other -> Word(stringResource(R.string.doctor_open), "home-checkup", onCheckup)
                    }
                }
                is HomeState.Ready -> Ready(state, onOpen, onNew, onAsk, onNotifications, now, onRename, onPin, onDelete,
                    onOpenIn, onFolder, onToggleFolder, onDeleteIn, dirs, onNewIn, onOpenGroup, publications, onOpenPublication, onReprint, onWorkflows, build)
            }
        }
        if (profile != null) ServersLine(profile, computers, ready = state is HomeState.Ready, onSwitch, onAddComputer, onRemove, onEdit = { onEditComputer(profile) },
            onProjects = if (state is HomeState.Ready) onProjects else null, onServers = onServers)
    }
}

/** The otter the app wears as its icon, the time of day, and today's date. */
@Composable
private fun Greeting(now: Long) {
    val locale = LocalConfiguration.current.locales[0]
    val hour = remember(now) { Calendar.getInstance().apply { timeInMillis = now }.get(Calendar.HOUR_OF_DAY) }
    val date = remember(now, locale) {
        // "8月12日 星期三", "Wednesday, Aug 12": the phone's own order for the three
        // parts, with the gap the iOS page leaves before a Chinese weekday.
        SimpleDateFormat(DateFormat.getBestDateTimePattern(locale, "EEEEMMMd").replace("日EEEE", "日 EEEE"), locale).format(Date(now))
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Image(painterResource(R.drawable.otter_face), contentDescription = null,
            modifier = Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)))
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                stringResource(
                    when (hour) {
                        in 5..10 -> R.string.greeting_morning
                        in 11..17 -> R.string.greeting_afternoon
                        in 18..22 -> R.string.greeting_evening
                        else -> R.string.greeting_late
                    },
                ),
                color = Palette.primary, fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("home-greeting"),
            )
            Text(date, color = Palette.secondary, fontSize = 12.sp)
        }
    }
}

@Composable
private fun Ready(
    state: HomeState.Ready, onOpen: (SessionSummary) -> Unit, onNew: (AgentBackend) -> Unit,
    onAsk: (AgentBackend, String) -> Unit, onNotifications: () -> Unit, now: Long,
    onRename: (SessionSummary, String) -> Unit, onPin: (SessionSummary, Boolean) -> Unit, onDelete: (SessionSummary) -> Unit,
    onOpenIn: (String, SessionSummary) -> Unit, onFolder: (String) -> Unit, onToggleFolder: (String) -> Unit, onDeleteIn: (String, SessionSummary) -> Unit,
    dirs: DirSource?, onNewIn: (AgentBackend, String) -> Unit, onOpenGroup: (ChatGroup) -> Unit = {},
    publications: PublicationsUi = PublicationsUi(), onOpenPublication: (ArchivePublication) -> Unit = {}, onReprint: (ArchivePublication) -> Unit = {},
    onWorkflows: (() -> Unit)? = null, build: BuildSource? = null,
) {
    var renaming by remember { mutableStateOf<SessionSummary?>(null) }
    var building by rememberSaveable { mutableStateOf(false) }
    // The row whose delete is being asked about, and the folder it is listed under (null: the entry's own).
    var deleting by remember { mutableStateOf<Pair<SessionSummary, String?>?>(null) }
    var pickingDir by rememberSaveable { mutableStateOf(false) }
    renaming?.let { s -> RenameDialog(s.customTitle.orEmpty(), onSave = { onRename(s, it); renaming = null }, onCancel = { renaming = null }) }
    deleting?.let { (s, dir) -> DeleteConversationDialog(s.title, onDelete = { if (dir == null) onDelete(s) else onDeleteIn(dir, s); deleting = null }, onCancel = { deleting = null }) }
    val engines = state.engines
    // A new conversation starts with the agent chosen for this computer,
    // or with one the computer actually has when that one is missing.
    val agent = when {
        engines == null -> state.profile.backend
        state.profile.backend.isOn(engines) -> state.profile.backend
        else -> AgentBackend.entries.firstOrNull { it.isOn(engines) } ?: state.profile.backend
    }
    AskLine { words -> if (words.isBlank()) onNew(agent) else onAsk(agent, words) }
    Spacer(Modifier.height(12.dp))
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        var newMenu by remember { mutableStateOf(false) }
        Box {
            // Held down: choose the folder first, then the conversation.
            Chip(stringResource(R.string.home_new_conversation), "home-new", onLongClick = if (dirs == null) null else ({ newMenu = true })) { onNew(agent) }
            DropdownMenu(expanded = newMenu, onDismissRequest = { newMenu = false }) {
                DropdownMenuItem(text = { Text(stringResource(R.string.home_new_chat_in), color = Palette.primary) }, modifier = Modifier.testTag("home-new-in"),
                    leadingIcon = { Icon(Glyph.folder, contentDescription = null, tint = Palette.secondary, modifier = Modifier.size(18.dp)) },
                    onClick = { newMenu = false; pickingDir = true })
            }
        }
        onWorkflows?.let { Chip(stringResource(R.string.home_chip_workflows), "home-workflows", onClick = it) }
        // Build opens a sheet first: from scratch, or one of the computer's templates to revise.
        if (build != null) Chip(stringResource(R.string.home_chip_build), "home-build") { building = true }
        Chip(stringResource(R.string.push_channel), "home-notifications", onClick = onNotifications)
    }
    if (building && build != null) BuildPickerSheet(BuildSource(build.templates) { building = false; build.pick(it) }) { building = false }
    if (pickingDir && dirs != null) DirectoryPickerSheet(dirs, state.profile.projectDir, onPick = { pickingDir = false; onNewIn(agent, it) }) { pickingDir = false }
    if (engines != null && !engines.any) {
        Text(stringResource(R.string.home_no_agent), color = Palette.orange, fontSize = 12.sp, lineHeight = 17.sp,
            modifier = Modifier.padding(top = 12.dp).testTag("home-no-agent"))
    }
    // Said only when there is something to say: scripts that were just laid
    // down, or could not be. A computer that is simply up to date says nothing.
    val scripts = when (val s = state.scripts) {
        is ProvisionOutcome.Paved -> stringResource(R.string.home_scripts_paved, s.rev) to Palette.secondary
        is ProvisionOutcome.Restored -> stringResource(R.string.home_scripts_restored) to Palette.orange
        is ProvisionOutcome.Failed -> stringResource(R.string.home_scripts_failed) to Palette.orange
        ProvisionOutcome.UpToDate, ProvisionOutcome.Skipped -> null
    }
    if (scripts != null) {
        Text(scripts.first, color = scripts.second, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(top = 12.dp).testTag("home-scripts"))
    }
    Spacer(Modifier.height(18.dp))
    if (state.runs.isNotEmpty()) {
        Running(state.runs.size)
        Spacer(Modifier.height(14.dp))
    }
    val list = rememberLazyListState()
    // Whatever arrives at the top of the page — the newest conversation, a publication's card read a moment after the lists —
    // arrives above the rows already shown; the page is moved to it unless the person has scrolled away. (The cards did
    // arrive out of sight: the real-app test found none on the page while the page held one, 2026-11-27.)
    StayAtStart(list, newest = publications.items.map { it.publication.dir } to state.sessions.firstOrNull()?.id)
    LazyColumn(state = list, contentPadding = PaddingValues(bottom = 16.dp), modifier = Modifier.testTag("sessions")) {
        // What the computer publishes — the morning's digest — comes first: a strip each, the latest issue's date and one line of it.
        if (publications.items.isNotEmpty() || publications.error != null) {
            items(publications.items, key = { "publication " + it.publication.dir }) { item ->
                PublicationCard(item, reprinting = item.publication.dir in publications.reprinting, onOpen = { onOpenPublication(item.publication) },
                    onReprint = { onReprint(item.publication) }, modifier = Modifier.padding(bottom = 10.dp))
            }
            publications.error?.let { item(key = " publication-error") { Text(it, color = Palette.orange, fontSize = 12.sp, maxLines = 2, modifier = Modifier.padding(bottom = 10.dp).testTag("publication-error")) } }
            item(key = " publication-gap") { Spacer(Modifier.height(4.dp)) }
        }
        // The folders worked in most recently: closed, a name and a count; open, the newest of its conversations and the way to all of them.
        if (state.projects.isNotEmpty()) {
            item(key = " projects") { Text(stringResource(R.string.home_projects), color = Palette.secondary, fontSize = 12.sp, modifier = Modifier.padding(bottom = 4.dp)) }
            for (p in state.projects) {
                val open = p.path in state.openFolders
                item(key = "folder " + p.path) { FolderRow(p, open, now) { onToggleFolder(p.path) } }
                if (open) {
                    items(p.recent.filter { it.group == null }, key = { "in " + p.path + " " + it.id }) { s ->
                        Box(Modifier.padding(start = 32.dp)) {
                            SessionRow(s, state.runs[s.id], now, onClick = { onOpenIn(p.path, s) }, onRename = null, onPin = null,
                                onDelete = if (state.runs[s.id] == null && s.pinned != true) ({ deleting = s to p.path }) else null)
                        }
                    }
                    item(key = "all " + p.path) {
                        Row(Modifier.padding(start = 32.dp).clip(RoundedCornerShape(8.dp)).clickable { onFolder(p.path) }.padding(vertical = 6.dp).padding(end = 10.dp).testTag("home-see-all"),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(stringResource(R.string.home_see_all, p.sessions), color = Palette.accent, fontSize = 12.sp)
                            Icon(Glyph.chevronRight, contentDescription = null, tint = Palette.accent, modifier = Modifier.size(10.dp))
                        }
                    }
                }
            }
            item(key = " gap") { Spacer(Modifier.height(14.dp)) }
        }
        if (state.sessions.isNotEmpty() || state.groups.isNotEmpty()) {
            item(key = " recent") { Text(stringResource(R.string.home_recent), color = Palette.secondary, fontSize = 12.sp, modifier = Modifier.padding(bottom = 4.dp)) }
        }
        // A group is one row, above the conversations; its members hide behind it.
        items(state.groups, key = { "group " + it.id }) { g -> GroupRow(g) { onOpenGroup(g) } }
        items(state.sessions, key = { it.id }) { s ->
            SessionRow(s, state.runs[s.id], now, onClick = { onOpen(s) },
                onRename = { renaming = s }, onPin = { onPin(s, s.pinned != true) },
                // Never while its task is going (the process would write the record
                // back), and not while it is pinned: the computer keeps a pinned
                // conversation until it is unpinned, so that is the order here too.
                onDelete = if (state.runs[s.id] == null && s.pinned != true) ({ deleting = s to null }) else null)
        }
    }
}

/** A folder on the home page: its name, how many conversations it holds and when it was last worked in; the mark says whether it is open. */
@Composable
private fun FolderRow(p: HomeProject, open: Boolean, now: Long, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(vertical = 6.dp).semantics(mergeDescendants = true) {}.testTag("home-folder"),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(Glyph.folder, contentDescription = null, tint = Palette.accent, modifier = Modifier.size(20.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(p.name, color = Palette.primary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val count = pluralStringResource(R.plurals.home_project_count, p.sessions, p.sessions)
            Text(if (p.modified > 0) count + " · " + DateUtils.getRelativeTimeSpanString(p.modified * 1000, now, DateUtils.MINUTE_IN_MILLIS) else count,
                color = Palette.secondary, fontSize = 11.sp, maxLines = 1)
        }
        Icon(if (open) Glyph.chevronDown else Glyph.chevronRight, contentDescription = null, tint = Palette.tertiary, modifier = Modifier.size(11.dp))
    }
}

private fun AgentBackend.isOn(engines: app.pervio.core.chat.Engines): Boolean = when (this) {
    AgentBackend.Claude -> engines.claude.isNotEmpty()
    AgentBackend.Codex -> engines.codex.isNotEmpty()
    AgentBackend.Cursor -> engines.cursor.isNotEmpty()
    AgentBackend.Antigravity -> engines.antigravity.isNotEmpty()
}

/** One line to type on, a hairline under it, and the arrow that sends. Sent empty, it is simply a new conversation. */
@Composable
private fun AskLine(onSend: (String) -> Unit) {
    var words by rememberSaveable { mutableStateOf("") }
    fun send() {
        val said = words.trim()
        words = ""
        onSend(said)
    }
    val sendLabel = stringResource(R.string.chat_send)
    Column {
        Row(Modifier.padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.weight(1f)) {
                if (words.isEmpty()) Text(stringResource(R.string.home_ask_hint), color = Palette.secondary, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                BasicTextField(words, { words = it }, singleLine = true,
                    textStyle = TextStyle(color = Palette.primary, fontSize = 15.sp), cursorBrush = SolidColor(Palette.accent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send), keyboardActions = KeyboardActions(onSend = { send() }),
                    modifier = Modifier.fillMaxWidth().testTag("home-ask"))
            }
            Icon(Glyph.arrowUpCircle, contentDescription = null, tint = if (words.isBlank()) Palette.secondary else Palette.accent,
                modifier = Modifier.size(26.dp).clip(CircleShape).clickable { send() }.semantics { contentDescription = sendLabel }.testTag("home-ask-send"))
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.hairline))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Chip(label: String, tag: String, onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
    Text(label, color = Palette.secondary, fontSize = 12.sp,
        modifier = Modifier.clip(CircleShape).background(Palette.surface2).combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 10.dp, vertical = 5.dp).testTag(tag))
}

/** How many of this phone's tasks are going on the computer, beside the otter at rest. */
@Composable
private fun Running(count: Int) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.testTag("home-running")) {
        Box(Modifier.size(28.dp).clip(RoundedCornerShape(7.dp)).background(Color(0xFFF9F4F0)).padding(horizontal = 3.dp), contentAlignment = Alignment.Center) {
            Image(painterResource(R.drawable.otter0), contentDescription = null)
        }
        Text(pluralStringResource(R.plurals.home_running, count, count), color = Palette.secondary, fontSize = 15.sp)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SessionRow(s: SessionSummary, run: RunBadge?, now: Long, onClick: () -> Unit,
                       onRename: (() -> Unit)?, onPin: (() -> Unit)?, onDelete: (() -> Unit)?) {
    var menu by remember { mutableStateOf(false) }
    val hasMenu = onRename != null || onPin != null || onDelete != null
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).combinedClickable(onClick = onClick, onLongClick = if (hasMenu) ({ menu = true }) else null)
            .padding(vertical = 6.dp).testTag("session-row"),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AgentMark(s.agent, 20.dp)
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            if (onRename != null) DropdownMenuItem(text = { Text(stringResource(R.string.rename_conversation), color = Palette.primary) }, modifier = Modifier.testTag("row-rename"),
                leadingIcon = { Icon(Glyph.pencil, contentDescription = null, tint = Palette.secondary, modifier = Modifier.size(18.dp)) },
                onClick = { menu = false; onRename() })
            if (onPin != null) DropdownMenuItem(text = { Text(stringResource(if (s.pinned == true) R.string.unpin else R.string.pin), color = Palette.primary) }, modifier = Modifier.testTag("row-pin"),
                leadingIcon = { Icon(Glyph.pin, contentDescription = null, tint = Palette.secondary, modifier = Modifier.size(18.dp)) },
                onClick = { menu = false; onPin() })
            if (onDelete != null) {
                DropdownMenuItem(text = { Text(stringResource(R.string.delete), color = Palette.red) }, modifier = Modifier.testTag("row-delete"),
                    leadingIcon = { Icon(Glyph.trash, contentDescription = null, tint = Palette.red, modifier = Modifier.size(18.dp)) },
                    onClick = { menu = false; onDelete() })
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(s.title, color = Palette.primary, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically) {
                // "5分钟前", and under a minute "现在" — the system's own way of saying
                // that would be "0分钟前".
                val justNow = stringResource(R.string.home_now)
                val meta = when {
                    s.modified <= 0 -> ""
                    now - s.modified * 1000 < DateUtils.MINUTE_IN_MILLIS -> justNow
                    else -> DateUtils.getRelativeTimeSpanString(s.modified * 1000, now, DateUtils.MINUTE_IN_MILLIS).toString()
                }
                if (meta.isNotEmpty()) Text(meta, color = Palette.secondary, fontSize = 11.sp, maxLines = 1)
                val lead = if (meta.isEmpty()) "" else " · "
                when (run) {
                    RunBadge.Running -> Text(lead + stringResource(R.string.home_run_running), color = Palette.accent, fontSize = 11.sp, modifier = Modifier.testTag("badge-running"))
                    RunBadge.Waiting -> Text(lead + stringResource(R.string.home_run_waiting), color = Palette.orange, fontSize = 11.sp, fontWeight = FontWeight.Medium, modifier = Modifier.testTag("badge-waiting"))
                    null -> Unit
                }
            }
        }
        // Kept handy: a quiet mark, not a second icon.
        if (s.pinned == true) Icon(Glyph.pin, contentDescription = null, tint = Palette.tertiary, modifier = Modifier.size(12.dp).testTag("row-pinned"))
    }
}

/**
 * The foot of the page: which computer this is, and the word that opens the
 * list of them — switch to another, add one, remove this one.
 */
@Composable
private fun ServersLine(profile: ServerProfile, computers: List<ServerProfile>, ready: Boolean, onSwitch: (String) -> Unit, onAdd: () -> Unit, onRemove: (String) -> Unit, onEdit: () -> Unit,
                        onProjects: (() -> Unit)? = null, onServers: (() -> Unit)? = null) {
    var open by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    // The line itself says whether the computer has answered: its left half is one thing to tap, and
    // what is inside something tappable is not found by name on its own.
    Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 10.dp).testTag(if (ready) "status-ready" else "status-pending"), verticalAlignment = Alignment.CenterVertically) {
        // Two places to tap: the computer itself (into its folders), and the word that manages the list of them.
        Row(Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).then(if (onProjects != null) Modifier.clickable(onClick = onProjects) else Modifier)
            .padding(horizontal = 8.dp, vertical = 8.dp).testTag("home-projects"), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(7.dp).clip(CircleShape).background(Palette.accent))
            Spacer(Modifier.width(8.dp))
            Text("${profile.name} · ${profile.username}@${profile.host}", color = Palette.secondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Box {
            Text(stringResource(R.string.home_servers), color = Palette.accent, fontSize = 12.sp,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { if (onServers != null) onServers() else open = true }.padding(horizontal = 8.dp, vertical = 8.dp).testTag("home-computer"))
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                for (other in computers) if (other.id != profile.id) {
                    DropdownMenuItem(text = { Text(other.name) }, onClick = { open = false; onSwitch(other.id) })
                }
                if (computers.size > 1) HorizontalDivider(color = Palette.hairline)
                DropdownMenuItem(text = { Text(stringResource(R.string.home_edit_computer)) }, modifier = Modifier.testTag("home-edit"), onClick = { open = false; onEdit() })
                DropdownMenuItem(text = { Text(stringResource(R.string.home_add_computer)) }, onClick = { open = false; onAdd() })
                DropdownMenuItem(text = { Text(stringResource(R.string.home_remove_computer), color = Palette.red) }, modifier = Modifier.testTag("home-remove"), onClick = { open = false; removing = true })
            }
        }
    }
    // Removing throws away the key or password saved for the computer: asked about first, here as on the computers' own page.
    if (removing) AlertDialog(onDismissRequest = { removing = false }, containerColor = Palette.surface,
        text = { Text(stringResource(R.string.servers_delete_ask), color = Palette.primary, fontSize = 15.sp, lineHeight = 21.sp, modifier = Modifier.testTag("home-remove-prompt")) },
        confirmButton = { DialogWord(stringResource(R.string.servers_delete), Palette.red, "home-remove-confirm", bold = true) { removing = false; onRemove(profile.id) } },
        dismissButton = { DialogWord(stringResource(R.string.cancel), Palette.accent, "home-remove-cancel") { removing = false } })
}

/** The one filled key on a page. */
@Composable
internal fun Prominent(label: String, tag: String, onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Palette.accent).clickable(onClick = onClick).padding(vertical = 13.dp).testTag(tag),
        contentAlignment = Alignment.Center) {
        Text(label, color = Palette.primary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** A word that can be tapped. */
@Composable
internal fun Word(label: String, tag: String, onClick: () -> Unit) {
    Text(label, color = Palette.accent, fontSize = 14.sp, fontWeight = FontWeight.Medium,
        modifier = Modifier.padding(top = 6.dp).clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(vertical = 8.dp).padding(end = 12.dp).testTag(tag))
}
