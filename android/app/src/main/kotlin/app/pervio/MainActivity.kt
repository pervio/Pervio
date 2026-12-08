package app.pervio

import android.os.Bundle
import android.os.Build
import android.Manifest
import android.app.AlertDialog
import android.content.pm.PackageManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pervio.core.sessions.AgentBackend
import app.pervio.core.chat.wire
import app.pervio.core.sessions.SessionSummary
import app.pervio.ui.AddComputerScreen
import app.pervio.ui.AddComputerViewModel
import app.pervio.ui.ChatActions
import app.pervio.ui.ChatScreen
import app.pervio.ui.ChatViewModel
import app.pervio.ui.HomeScreen
import app.pervio.ui.HomeViewModel
import app.pervio.ui.LocalNetworkAccess
import app.pervio.ui.PervioTheme

private enum class Page { Home, Chat, AddComputer, Settings, Projects, Folder, Terminal, Web, Group, Workflows, WorkflowRun, Reader, WorkflowEditor, Market, MarketDetail, Playbook, Servers, Licenses }

class MainActivity : ComponentActivity() {
    private val home: HomeViewModel by viewModels()
    private val chat: ChatViewModel by viewModels()
    private val adding: AddComputerViewModel by viewModels()
    private val browse: app.pervio.ui.BrowseViewModel by viewModels()
    private val providers: app.pervio.ui.ProvidersViewModel by viewModels()
    private val terminal: app.pervio.ui.TerminalViewModel by viewModels()
    private val web: app.pervio.ui.WebPreviewViewModel by viewModels()
    private val group: app.pervio.ui.GroupViewModel by viewModels()
    private val workflows: app.pervio.ui.WorkflowsViewModel by viewModels()
    private val workflowRun: app.pervio.ui.WorkflowMonitorViewModel by viewModels()
    private val reader: app.pervio.ui.ReaderViewModel by viewModels()
    private val editor: app.pervio.ui.WorkflowEditorViewModel by viewModels()
    private val market: app.pervio.ui.MarketViewModel by viewModels()

    // ---- a group's page: each member is a pane, and a pane is a conversation of its own

    /** The conversation shown in the group page's pane number [i]. Kept by place, not by conversation, so a few serve every group. */
    private fun pane(i: Int): ChatViewModel = androidx.lifecycle.ViewModelProvider(this)["group-pane-$i", ChatViewModel::class.java]

    /**
     * What is attached on the group's one message strip is collected by a
     * conversation that has none of its own (as the iOS page does): its
     * uploads and picks are folded into the message the group sends.
     */
    private val groupComposer: ChatViewModel get() = androidx.lifecycle.ViewModelProvider(this)["group-composer", ChatViewModel::class.java]

    /** The panes stop watching. Nothing on the computer is stopped by this. */
    private fun leaveGroup() {
        group.leave()
        group.ui.value.group?.keyed?.indices?.forEach { pane(it).leave() }
        groupComposer.leave()
    }

    /** Which message field a photo or a file picked on the phone is for: the conversation's, or the group strip's. */
    private var attachTo: ChatViewModel? = null

    /** Whatever the person answers, the page that asked tries again: allowed connects, refused says so. */
    private var afterLocalNetwork: () -> Unit = {}
    private val askForLocalNetwork = registerForActivityResult(ActivityResultContracts.RequestPermission()) { afterLocalNetwork() }
    /** A choice of the settings page that needed notifications allowed first; made once they are. */
    private var pendingNotify: app.pervio.push.NotifyMode? = null
    private val askForNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val push = (application as PervioApp).push
        val wanted = pendingNotify
        pendingNotify = null
        if (granted && wanted != null) push.choose(wanted) else push.consent(granted)
        afterNotifications()
    }

    /** The settings page's choice: one that sends anything asks for notifications to be allowed first, if they are not. */
    private fun chooseNotify(mode: app.pervio.push.NotifyMode) {
        val push = (application as PervioApp).push
        if (mode != app.pervio.push.NotifyMode.OnOpen && Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            pendingNotify = mode
            askForNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            push.choose(mode)
            afterNotifications()
        }
    }
    // ---- a photo or a file from the phone, to go with a message

    private val pickPhoto = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> if (uri != null) attachFrom(uri, photo = true) }
    private val pickFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) attachFrom(uri, photo = false) }

    /**
     * Read what was picked and hand it to the conversation, which sends it to
     * the computer. A photo is made smaller first (2048 at its longer side,
     * JPEG), as the iOS app does: a camera original is many times what an
     * agent needs to see.
     */
    private fun attachFrom(uri: android.net.Uri, photo: Boolean) {
        lifecycleScope.launch {
            val picked = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    val raw = contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return@runCatching null
                    if (photo) app.pervio.data.Photos.shrunk(raw)?.let { it to "image-${java.util.UUID.randomUUID().toString().take(6)}.jpg" }
                    else raw to (app.pervio.data.Photos.nameOf(contentResolver, uri) ?: "file")
                }.getOrNull()
            }
            when {
                picked == null -> Unit
                picked.first.size > 30 * 1024 * 1024 -> chat.note(getString(R.string.attach_too_big))
                // A photo's chip shows the photo itself, small.
                else -> (attachTo ?: chat).attach(picked.first, picked.second, isImage = photo || app.pervio.data.Photos.looksLikeImage(picked.second),
                    thumb = if (photo) app.pervio.data.Photos.thumb(picked.first) else null)
            }
        }
    }

    /**
     * Hand a file fetched for a preview to whatever app on the phone opens its kind. Only that one file is
     * shared, read-only, and only for as long as the other app is looking at it.
     */
    private fun openElsewhere(file: java.io.File) {
        runCatching {
            val uri = androidx.core.content.FileProvider.getUriForFile(this, "$packageName.files", file)
            val type = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase()) ?: "*/*"
            startActivity(android.content.Intent.createChooser(android.content.Intent(android.content.Intent.ACTION_VIEW).setDataAndType(uri, type)
                .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION), null))
        }.onFailure { android.util.Log.w("Pervio", "nothing on the phone opens this file", it) }
    }

    /** What the pages do about a computer's providers and sign-ins, over what is known of them now. */
    private fun providerActions(ui: app.pervio.ui.ProvidersUi) = app.pervio.ui.ProviderActions(
        ui, save = providers::save, refresh = providers::refresh, remove = providers::remove, refreshRoster = providers::refreshRoster,
        clearFormError = providers::clearFormError, claudeToken = providers::sendClaudeToken, cursorKey = providers::sendCursorKey,
        // Cursor's sign-in happens in the browser: the link the computer gives is opened there, and the page waits.
        cursorLogin = { providers.cursorLogin { url -> runCatching { startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))) } } },
    )

    /** Called once the person has answered about notifications, so a page showing whether they are on can look again. */
    private var afterNotifications: () -> Unit = {}

    private fun offerNotifications() {
        val push = (application as PervioApp).push
        if (!push.available()) {
            AlertDialog.Builder(this).setTitle(R.string.push_permission_title)
                .setMessage(R.string.push_unavailable)
                .setPositiveButton(android.R.string.ok, null).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.push_permission_title)
            .setMessage(R.string.push_permission_body)
            .setOnDismissListener { afterNotifications() }
            .setNegativeButton(R.string.push_later, null)
            .setNeutralButton(R.string.push_disable) { _, _ -> push.consent(false) }
            .setPositiveButton(R.string.push_allow) { _, _ ->
                if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                    askForNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                else push.consent(true)
            }.show()
    }

    /** The thread of a notification the app was opened by, until a page has gone to it. */
    private val tapped = androidx.compose.runtime.mutableStateOf<String?>(null)

    private fun takeTap(intent: android.content.Intent?) {
        val thread = intent?.getStringExtra(app.pervio.push.PervioMessagingService.THREAD) ?: return
        intent.removeExtra(app.pervio.push.PervioMessagingService.THREAD)   // once: not again on a rotation
        if (app.pervio.push.NotificationRoute.parse(thread) != null) tapped.value = thread
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        takeTap(intent)
    }

    override fun attachBaseContext(newBase: android.content.Context) = super.attachBaseContext(app.pervio.data.AppSettings.localized(newBase))

    override fun onResume() {
        super.onResume()
        (application as PervioApp).push.refresh()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The pages are dark whatever the phone is set to (as the iOS app's
        // are), so the system's own marks over them are always the light ones.
        enableEdgeToEdge(SystemBarStyle.dark(android.graphics.Color.TRANSPARENT), SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        // Debug builds only: a test harness can hand the app a computer to know
        // (see src/debug). In a release build this is an empty function.
        DebugBootstrap.apply(this, intent)
        if (savedInstanceState == null) takeTap(intent)
        setContent {
            val settings = (application as PervioApp).settings
            var textSize by remember { mutableStateOf(settings.textSize) }
            var notifyMode by remember { mutableStateOf((application as PervioApp).push.mode) }
            var keepConnected by remember { mutableStateOf(settings.keepConnected) }
            var figureBytes by remember { mutableStateOf(0L) }
            // The size chosen in Settings scales every text in the app; "System" leaves the phone's own setting alone.
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides (textSize.scale?.let { Density(density.density, it) } ?: density)) {
            PervioTheme {
                // The pages gone through to get here, the one shown last. Kept across a
                // rotation or a language change, as the pages' own state is.
                var trail by rememberSaveable { mutableStateOf(listOf(Page.Home)) }
                val page = trail.last()
                /** A page is in view again: it reads what happened meanwhile. */
                fun look(at: Page) = when (at) {
                    Page.Home -> home.refresh()
                    Page.Chat -> chat.comeBack()
                    Page.Projects -> browse.refreshProjects()
                    Page.Folder -> browse.refreshFolder()
                    Page.Web -> web.resume()
                    Page.Group -> group.comeBack()
                    Page.Workflows -> workflows.refresh()
                    Page.WorkflowRun -> workflowRun.resume()
                    Page.Reader -> reader.resume()
                    Page.Market -> market.refresh()
                    else -> Unit
                }
                fun go(to: Page) { trail = trail + to }
                /** One page back: a conversation left is no longer watched, and the page under it reads itself again. */
                fun back() {
                    if (trail.size <= 1) return
                    if (page == Page.Chat) chat.leave()
                    if (page == Page.Terminal) terminal.close()   // the shell goes on in tmux; only the looking stops
                    if (page == Page.Web) web.close()
                    if (page == Page.Group) leaveGroup()
                    if (page == Page.WorkflowRun) workflowRun.leave()   // the workflow runs on; only the watching stops
                    if (page == Page.Reader) reader.leave()
                    trail = trail.dropLast(1)
                    look(trail.last())
                }
                /** Subscribe to a publication in one tap; the line says when its first issue comes. */
                fun subscribe(item: app.pervio.core.workflow.MarketItem) = market.subscribe(item,
                    { today, hhmm -> getString(if (today) R.string.wf_first_issue_today else R.string.wf_first_issue_tomorrow, hhmm) }, getString(R.string.mk_toast_already))
                /** A playbook, into a new conversation: its text in the box, for the person to read and send. */
                fun usePlaybook(t: app.pervio.core.workflow.ServerTemplate, workflows: Boolean) {
                    val profile = home.home ?: return
                    val text = t.playbookLoadText(chinese = resources.configuration.locales[0].language == "zh") ?: return
                    chat.open(profile, null, "", profile.backend, workflows = workflows, draft = text)
                    go(Page.Chat)
                }
                // The member whose pane a group's page opens on (null: the primary's).
                var groupFocus by rememberSaveable { mutableStateOf<String?>(null) }
                // The computer whose folders are being looked through: the home one, or one opened from the
                // computers' page — which, as on the iOS app, does not change which computer the home page shows.
                var browsingId by rememberSaveable { mutableStateOf<String?>(null) }
                fun browsing(): app.pervio.data.ServerProfile? = browsingId?.let { id -> home.computers.value.firstOrNull { it.id == id } } ?: home.home
                /** Show a group's page. From a member's own page that was itself reached from the group, this is the way back to it — not one more of it on top. */
                fun openGroup(g: app.pervio.core.chat.ChatGroup, focus: String?) {
                    // The group is on the computer of the page it was opened from.
                    val profile = when (page) { Page.Chat -> chat.currentProfile ?: home.home; Page.Home -> home.home; else -> browsing() } ?: return
                    groupFocus = focus
                    group.open(profile, g)
                    groupComposer.open(profile, null, "", g.primary.agent, g.dir, pane = true)
                    if (Page.Group in trail) {
                        if (page == Page.Chat) chat.leave()
                        trail = trail.subList(0, trail.indexOf(Page.Group) + 1)
                    } else go(Page.Group)
                }
                fun toHome() {
                    browsingId = null
                    chat.leave()
                    terminal.close()
                    web.close()
                    leaveGroup()
                    workflowRun.leave()
                    reader.leave()
                    trail = listOf(Page.Home)
                    home.refresh()
                }
                // Coming back to the app is when it reads what happened meanwhile.
                LifecycleEventEffect(Lifecycle.Event.ON_START) { look(page) }
                // Leaving it: a web preview keeps nothing open behind the person's back.
                LifecycleEventEffect(Lifecycle.Event.ON_STOP) { if (page == Page.Web) web.pause() }
                BackHandler(enabled = trail.size > 1) { back() }
                // A tapped notification: what it was about, once the home computer is known (the iOS app's consumeNotificationRoute).
                val tap by tapped
                val homeReady = home.home != null
                LaunchedEffect(tap, homeReady) {
                    val thread = tap ?: return@LaunchedEffect
                    val profile = home.home ?: return@LaunchedEffect
                    // Cleared only once it has been gone to: clearing it first changed this effect's key and cancelled it mid-way
                    // (the run was never looked up — found by the test, 2026-11-28).
                    when (val route = app.pervio.push.NotificationRoute.parse(thread)) {
                        is app.pervio.push.NotificationRoute.Run -> {
                            val run = home.findRun(profile, route.runId)
                            toHome()
                            if (run != null) {
                                // The computer the run was started from, when it is one this phone has saved; else the home one.
                                val on = home.computers.value.firstOrNull { it.id == run.origin } ?: profile
                                chat.open(on, run.sessionId.ifEmpty { null }, run.preview, AgentBackend.entries.firstOrNull { it.wire == run.backend } ?: on.backend, run.dir)
                                go(Page.Chat)
                            }
                        }
                        is app.pervio.push.NotificationRoute.Workflow -> {
                            toHome()
                            workflowRun.attach(profile, route.wfId, "", getString(R.string.wf_fallback_name))
                            go(Page.WorkflowRun)
                        }
                        app.pervio.push.NotificationRoute.Home -> toHome()
                        null -> Unit
                    }
                    tapped.value = null
                }
                // The names the pages give their parts are what a test finds them by.
                Box(Modifier.fillMaxSize().semantics { testTagsAsResourceId = true }) {
                when (page) {
                    Page.Home -> {
                        val state by home.state.collectAsStateWithLifecycle()
                        val computers by home.computers.collectAsStateWithLifecycle()
                        val doctor by home.doctor.collectAsStateWithLifecycle()
                        val publications by home.publications.collectAsStateWithLifecycle()
                        doctor?.let { app.pervio.ui.DoctorSheet(it, onRerun = home::runCheckup, onClose = home::closeCheckup) }
                        HomeScreen(
                            state, computers,
                            onRetry = { home.refresh(restart = true) },
                            onAllowLocalNetwork = {
                                afterLocalNetwork = { home.refresh(restart = true) }
                                askForLocalNetwork.launch(LocalNetworkAccess.PERMISSION)
                            },
                            onOpen = { session: SessionSummary ->
                                home.home?.let { chat.open(it, session.id, session.title, session.agent); go(Page.Chat) }
                            },
                            onNew = { agent: AgentBackend -> home.home?.let { chat.open(it, null, "", agent); go(Page.Chat) } },
                            onAddComputer = { adding.begin(); go(Page.AddComputer) },
                            // A folder below the entry's own: one of its conversations, its whole list, a new conversation in one picked.
                            onOpenIn = { dir: String, session: SessionSummary ->
                                home.home?.let { chat.open(it, session.id, session.title, session.agent, dir); go(Page.Chat) }
                            },
                            onOpenGroup = { g -> openGroup(g, null) },
                            publications = publications,
                            onOpenPublication = { pub -> home.home?.let { reader.open(it, pub); go(Page.Reader) } },
                            onReprint = { pub -> home.reprint(pub, getString(R.string.pub_reprint_failed)) },
                            onFolder = { dir: String -> home.home?.let { browse.showFolder(it, dir); go(Page.Folder) } },
                            onToggleFolder = home::toggleFolder,
                            onDeleteIn = { dir: String, session: SessionSummary -> home.delete(session, dir) },
                            dirs = home.home?.let { remember(it.id, it.projectDir) { browse.dirs(it) } },
                            onNewIn = { agent: AgentBackend, dir: String -> home.home?.let { chat.open(it, null, "", agent, dir); go(Page.Chat) } },
                            onProjects = { home.home?.let { browsingId = null; browse.showProjects(it); go(Page.Projects) } },
                            onCheckup = home::runCheckup,
                            onSwitch = home::switchTo,
                            onRemove = home::remove,
                            onNotifications = ::offerNotifications,
                            onWorkflows = { home.home?.let { workflows.show(it); go(Page.Workflows) } },
                            onServers = { go(Page.Servers) },
                            // Build: a conversation that opens with the builder's chip on its first message, and tells its agent about the computer's workflows.
                            build = home.home?.let { p ->
                                remember(p.id) {
                                    app.pervio.ui.BuildSource(templates = { market.workflowTemplates(p) }) { t ->
                                        chat.open(p, null, "", p.backend, workflows = true, attachments = listOf(chat.builderAttachment(t)))
                                        go(Page.Chat)
                                    }
                                }
                            },
                            // Words typed on the entry page: the conversation opens already saying them.
                            onRename = home::rename, onPin = home::setPinned, onDelete = { home.delete(it) },
                            onEditComputer = { adding.beginEdit(it); providers.bind(it); go(Page.AddComputer) },
                            onSettings = { notifyMode = (application as PervioApp).push.mode; figureBytes = app.pervio.ui.ReportImages.usage(cacheDir); go(Page.Settings) },
                            onAsk = { agent: AgentBackend, words: String ->
                                home.home?.let {
                                    chat.open(it, null, "", agent)
                                    chat.setDraft(words)
                                    chat.send()
                                    go(Page.Chat)
                                }
                            },
                        )
                    }
                    Page.Chat -> {
                        val ui by chat.ui.collectAsStateWithLifecycle()
                        val menu by chat.menu.collectAsStateWithLifecycle()
                        val providersUi by providers.ui.collectAsStateWithLifecycle()
                        LaunchedEffect((chat.currentProfile ?: home.home)?.id) { (chat.currentProfile ?: home.home)?.let(providers::bind) }
                        // The menu of what is listening on the computer, when it is up.
                        var portsUp by rememberSaveable { mutableStateOf(false) }
                        val webUi by web.ui.collectAsStateWithLifecycle()
                        if (portsUp) app.pervio.ui.WebPortsSheet(webUi.ports, onOpen = { port -> portsUp = false; (chat.currentProfile ?: home.home)?.let { web.open(it, port); go(Page.Web) } }) { portsUp = false }
                        ChatScreen(ui, menu = menu, on = remember(providersUi) {
                            ChatActions(back = ::back, draft = chat::setDraft, send = chat::send, stop = chat::stop, answer = chat::answer,
                                runMode = chat::setRunMode, permissionMode = chat::setPermissionMode, agent = chat::setAgent,
                                reconnect = chat::comeBack, dismissNotice = chat::dismissNotice, tool = chat::openTool, closeTool = chat::closeTool,
                                deny = chat::deny, model = chat::setModel, effort = chat::setEffort,
                                codexMode = chat::setCodexMode, codexFast = chat::setCodexFast,
                                approvePlan = chat::approvePlan, refinePlan = chat::refinePlan, dismissPlan = chat::dismissPlan, stopTask = chat::stopTask,
                                loadHistory = chat::loadHistory, switchTo = chat::switchTo, deleteSession = { chat.deleteSession(it, ::back) },
                                rename = chat::renameCurrent, deleteCurrent = { chat.deleteCurrent(::back) },
                                restate = chat::restate, branch = chat::branch,
                                attachPhoto = { attachTo = chat; pickPhoto.launch(androidx.activity.result.PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                                attachFile = { attachTo = chat; pickFile.launch(arrayOf("*/*")) },
                                removeAttachment = chat::removeAttachment, cancelUpload = chat::cancelUpload,
                                browse = chat::browse, takeServerFile = chat::takeServerFile, closeFiles = chat::closeFiles,
                                context = chat.contextSource, attachContext = chat::attachContext, attachMany = chat::attachMany,
                                attachDirectory = chat::attachDirectory, stopUsingDir = chat::stopUsingDir,
                                toggleWorkflows = chat::toggleWorkflows, loadWfTemplates = chat::loadWfTemplates, attachBuilder = { chat.attachBuilder(it) },
                                dirs = (chat.currentProfile ?: home.home)?.let { browse.dirs(it) }, newIn = chat::newIn,
                                contextFrom = chat::contextSourceOf, browseFrom = chat::browseFrom, answerLink = chat::answerLink, doneWithSource = chat::doneWithSource,
                                attachFrom = { source, path, sessions, notes, files -> chat.attachFrom(source, path, sessions, notes, files) },
                                provider = chat::setProvider, providers = providerActions(providersUi), providerSaved = chat::providerSaved,
                                terminal = { (chat.currentProfile ?: home.home)?.let { terminal.open(it, chat.ui.value.projectDir); go(Page.Terminal) } },
                                openFile = chat::openFile, closePreview = chat::closePreview, openElsewhere = ::openElsewhere,
                                webPreview = { (chat.currentProfile ?: home.home)?.let { web.listPorts(it); portsUp = true } },
                                openLocal = { url -> (chat.currentProfile ?: home.home)?.let { web.open(it, app.pervio.core.chat.WebPreview.port(url), app.pervio.core.chat.WebPreview.path(url)); go(Page.Web) } },
                                // This conversation as the primary of a group, and the group it is a member of.
                                pairUp = chat.pairUpSource, openGroup = ::openGroup,
                                // A fresh conversation with the same agent, on the same computer.
                                newChat = { chat.newHere(chat.ui.value.agent) })
                        })
                    }
                    Page.Settings -> app.pervio.ui.SettingsScreen(
                        figureBytes = figureBytes, onClearFigures = { app.pervio.ui.ReportImages.clear(cacheDir); figureBytes = 0 },
                        language = settings.language, textSize = textSize, notifyMode = notifyMode,
                        keepConnected = keepConnected, onKeepConnected = { settings.keepConnected = it; keepConnected = it },
                        notifyAvailable = (application as PervioApp).push.available(),
                        // Read again every second while the page is up: a computer is told as soon as the app is connected to it.
                        notifyBehind = run {
                            var tick by remember { mutableStateOf(0) }
                            LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(1_000); tick++ } }
                            val computers by home.computers.collectAsStateWithLifecycle()
                            remember(tick, notifyMode, computers) { (application as PervioApp).push.behind(computers).map { it.name } }
                        },
                        // The whole app is rebuilt in the new language; this page comes back as it was.
                        onLanguage = { if (it != settings.language) { settings.language = it; recreate() } },
                        onTextSize = { settings.textSize = it; textSize = it },
                        onNotifyMode = { m -> afterNotifications = { notifyMode = (application as PervioApp).push.mode }; chooseNotify(m) },
                        onPrivacy = {
                            val english = resources.configuration.locales[0].language != "zh"
                            runCatching { startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://pervio.dev/privacy.html" + if (english) "#en" else ""))) }
                        },
                        onDone = ::toHome,
                        onLicenses = { go(Page.Licenses) },
                    )
                    Page.Licenses -> app.pervio.ui.LicensesScreen(onBack = ::back)
                    Page.Projects -> {
                        val ui by browse.projects.collectAsStateWithLifecycle()
                        val profile = browsing()
                        if (profile == null) LaunchedEffect(Unit) { toHome() } else app.pervio.ui.ProjectsScreen(
                            ui, dirs = remember(profile.id, ui.defaultDir) { browse.dirs(profile.copy(projectDir = ui.defaultDir.ifEmpty { profile.projectDir })) },
                            onOpen = { dir: String -> browsing()?.let { browse.showFolder(it, dir); go(Page.Folder) } },
                            onSetDefault = browse::setDefault, onRetry = browse::refreshProjects, onBack = ::back,
                            onWorkflows = { browsing()?.let { workflows.show(it); go(Page.Workflows) } })
                    }
                    Page.Folder -> {
                        val ui by browse.folder.collectAsStateWithLifecycle()
                        app.pervio.ui.FolderScreen(
                            ui,
                            onNew = { browsing()?.let { chat.open(it, null, "", it.backend, ui.dir); go(Page.Chat) } },
                            onOpen = { session: SessionSummary -> browsing()?.let { chat.open(it, session.id, session.title, session.agent, ui.dir); go(Page.Chat) } },
                            onRename = browse::rename, onPin = browse::setPinned, onDelete = browse::delete, onRetry = browse::refreshFolder, onBack = ::back,
                            onTerminal = { browsing()?.let { terminal.open(it, ui.dir); go(Page.Terminal) } },
                            onOpenGroup = { g -> openGroup(g, null) })
                    }
                    Page.Reader -> {
                        val ui by reader.ui.collectAsStateWithLifecycle()
                        if (ui.publication == null) LaunchedEffect(Unit) { back() } else app.pervio.ui.ReaderScreen(ui, app.pervio.ui.ReaderActions(back = ::back,
                            older = reader::older, newer = reader::newer,
                            action = { command -> reader.runAction(command, getString(R.string.done)) }, dismissActionError = reader::dismissActionError,
                            desktop = { reader.askDesktop(getString(R.string.pub_desktop_no_address)) }, closeDesktop = reader::closeDesktop,
                            // A conversation that begins by reading this issue; the question is typed after it.
                            discuss = {
                                val profile = home.home
                                val pub = ui.publication
                                val file = ui.current?.file
                                if (profile != null && pub != null && file != null) {
                                    reader.leave()
                                    chat.open(profile, null, "", profile.backend, workflows = true)   // begun from a workflow's report: its context is on from the first turn
                                    chat.setDraft(app.pervio.core.workflow.Publications.discussPrompt(pub.dir, file, chinese = resources.configuration.locales[0].language == "zh"))
                                    go(Page.Chat)
                                }
                            }))
                    }
                    Page.Workflows -> {
                        val ui by workflows.ui.collectAsStateWithLifecycle()
                        val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
                        fun watch(wfId: String, name: String) { home.home?.let { workflowRun.attach(it, wfId, name, getString(R.string.wf_fallback_name)); go(Page.WorkflowRun) } }
                        app.pervio.ui.WorkflowsScreen(ui, app.pervio.ui.WorkflowsActions(back = ::back,
                            newWorkflow = { home.home?.let { editor.begin(it); go(Page.WorkflowEditor) } },
                            market = { home.home?.let { market.show(it); go(Page.Market) } },
                            // A past run again: the editor opens with that run's steps.
                            runAgain = { wfId -> workflows.spec(wfId) { spec -> home.home?.let { editor.begin(it, spec); go(Page.WorkflowEditor) } } },
                            open = { w -> watch(w.wfId, w.name) }, openRun = ::watch,
                            // What is copied is the form another phone's market takes in.
                            copySpec = { wfId -> workflows.spec(wfId) { spec -> clipboard.setText(androidx.compose.ui.text.AnnotatedString(app.pervio.core.workflow.WorkflowShare.exportJson(spec))) } },
                            delete = workflows::delete, runNow = { s -> workflows.fireSchedule(s.id) { wf -> watch(wf, s.name) } },
                            setEnabled = workflows::setScheduleEnabled, setTime = workflows::updateScheduleTime, removeSchedule = workflows::removeSchedule,
                            retry = workflows::refresh))
                    }
                    Page.Servers -> {
                        val computers by home.computers.collectAsStateWithLifecycle()
                        val known by (application as PervioApp).engines.byComputer.collectAsStateWithLifecycle()
                        val state by home.state.collectAsStateWithLifecycle()
                        // Which one the home page leads with: read again whenever the home page's own state moves.
                        val homeId = remember(state, computers) { home.home?.id }
                        app.pervio.ui.ServersScreen(computers, homeId, { known[it] }, app.pervio.ui.ServersActions(back = ::back,
                            add = { adding.begin(); go(Page.AddComputer) },
                            // A row tapped: that computer's folders, as on the iOS app. The home page stays on the computer it shows.
                            open = { p -> browsingId = p.id; browse.showProjects(p); go(Page.Projects) },
                            setHome = { p -> home.switchTo(p.id) },
                            edit = { p -> adding.beginEdit(p); providers.bind(p); go(Page.AddComputer) },
                            delete = { p -> home.remove(p.id) }))
                    }
                    Page.Market -> {
                        val ui by market.ui.collectAsStateWithLifecycle()
                        app.pervio.ui.MarketScreen(ui, app.pervio.ui.MarketActions(back = ::back, refresh = market::refresh,
                            // A conversation that begins as a workflow builder: the chip on its first message, the workflows context on.
                            build = { home.home?.let { chat.open(it, null, "", it.backend, workflows = true, attachments = listOf(chat.builderAttachment())); go(Page.Chat) } },
                            // One of the person's own workflows: the editor, with its steps — to change, run once, or save as a daily schedule.
                            openTemplate = { t -> val p = home.home; val spec = t.spec; if (p != null && spec != null) { editor.begin(p, spec); go(Page.WorkflowEditor) } },
                            openPlaybook = { t -> market.openPlaybook(t); go(Page.Playbook) },
                            // From the shelf a playbook is plain text in the box, and nothing more is switched on for it.
                            usePlaybook = { t -> usePlaybook(t, workflows = false) },
                            subscribe = ::subscribe, deleteTemplate = market::deleteTemplate,
                            imported = { item -> market.openItem(item); go(Page.MarketDetail) }, dismissError = market::dismissError))
                    }
                    Page.MarketDetail -> {
                        val ui by market.ui.collectAsStateWithLifecycle()
                        val computers by home.computers.collectAsStateWithLifecycle()
                        val item = ui.item
                        if (item == null) LaunchedEffect(Unit) { back() } else {
                            // The folders offered for a run: this computer's own first, then every other saved one's.
                            val dirs = (listOfNotNull(home.home) + computers).map { it.projectDir.trim() }.filter { it.isNotEmpty() }.distinct()
                            app.pervio.ui.MarketDetailScreen(ui, item, dirs, app.pervio.ui.MarketDetailActions(back = ::back, subscribe = ::subscribe,
                                runIssueNow = { market.runIssueNow(it, getString(R.string.mk_issue_printing)) },
                                install = { market.install(it, getString(R.string.mk_toast_installed)) },
                                run = { spec -> home.home?.let { workflowRun.start(it, spec, getString(R.string.wf_fallback_name)); go(Page.WorkflowRun) } },
                                customize = { it -> home.home?.let { p -> editor.begin(p, it.spec, it.suggestedTime); go(Page.WorkflowEditor) } },
                                dismissError = market::dismissError))
                        }
                    }
                    Page.Playbook -> {
                        val ui by market.ui.collectAsStateWithLifecycle()
                        val t = ui.playbook
                        // From its own page a playbook's conversation has the workflows context on: what it reads is outside the folder.
                        if (t == null) LaunchedEffect(Unit) { back() } else app.pervio.ui.PlaybookScreen(t, onUse = { usePlaybook(t, workflows = true) }, onBack = ::back)
                    }
                    Page.WorkflowRun -> {
                        val ui by workflowRun.ui.collectAsStateWithLifecycle()
                        app.pervio.ui.WorkflowMonitorScreen(ui, app.pervio.ui.MonitorActions(back = ::back,
                            // A conversation that begins by reading this run's ledger; the question is typed after it.
                            discuss = {
                                val profile = home.home
                                val id = ui.wfId
                                if (profile != null && id != null) {
                                    workflowRun.leave()
                                    chat.open(profile, null, "", profile.backend, workflows = true)   // begun from a run: the workflows context is on from the first turn
                                    chat.setDraft(getString(R.string.wf_discuss_prompt, ui.title, id))
                                    go(Page.Chat)
                                }
                            },
                            runAgain = { workflowRun.spec { spec -> home.home?.let { workflowRun.leave(); editor.begin(it, spec); go(Page.WorkflowEditor) } } },
                            action = { command -> workflowRun.runAction(command, getString(R.string.done)) }, dismissActionError = workflowRun::dismissActionError))
                    }
                    Page.WorkflowEditor -> {
                        val ui by editor.ui.collectAsStateWithLifecycle()
                        val menu by chat.menu.collectAsStateWithLifecycle()
                        app.pervio.ui.WorkflowEditorScreen(ui, app.pervio.ui.EditorActions(back = ::back, edit = editor::edit, editStep = editor::editStep,
                            schedule = editor::setSchedule, scheduleTime = editor::setScheduleTime,
                            // Run it now, once, and watch it.
                            run = { val profile = home.home; val spec = editor.built(); if (profile != null && spec != null) { workflowRun.start(profile, spec, getString(R.string.wf_fallback_name)); go(Page.WorkflowRun) } },
                            save = { editor.save { today, hhmm -> getString(if (today) R.string.wf_first_issue_today else R.string.wf_first_issue_tomorrow, hhmm) } },
                            dismissSaved = editor::dismissSaved, dismissError = editor::dismissError), menu = menu)
                    }
                    Page.Group -> {
                        val ui by group.ui.collectAsStateWithLifecycle()
                        val composerUi by groupComposer.ui.collectAsStateWithLifecycle()
                        val menu by chat.menu.collectAsStateWithLifecycle()
                        val g = ui.group
                        val profile = home.home
                        // Disbanded from here, or nothing to show: the page under this one.
                        LaunchedEffect(ui.gone, g == null, profile == null) { if (ui.gone || g == null || profile == null) back() }
                        if (g != null && profile != null && !ui.gone) {
                            val panes = LinkedHashMap<String, app.pervio.ui.ChatUi?>()
                            g.keyed.forEachIndexed { i, (key, m) ->
                                androidx.compose.runtime.key(i) {
                                    val vm = pane(i)
                                    // A member's conversation is opened when it has one (a member new to the group gets its
                                    // id when its first run ends), and read again whenever the computer's copy of the group moved.
                                    LaunchedEffect(g.id, m.session) { if (m.session.isNotEmpty()) vm.open(profile, m.session, "", m.agent, g.dir, pane = true) }
                                    LaunchedEffect(ui.refresh) { if (m.session.isNotEmpty()) vm.comeBack() }
                                    val paneUi by vm.ui.collectAsStateWithLifecycle()
                                    panes[key] = paneUi.takeIf { m.session.isNotEmpty() }
                                }
                            }
                            val paneOn = remember(g.id, g.keyed.size) {
                                g.keyed.mapIndexed { i, (key, _) ->
                                    val vm = pane(i)
                                    key to ChatActions(back = {}, draft = {}, send = {}, stop = vm::stop, answer = vm::answer, runMode = {}, permissionMode = {}, agent = {},
                                        reconnect = vm::comeBack, dismissNotice = vm::dismissNotice, tool = vm::openTool, closeTool = vm::closeTool, deny = vm::deny,
                                        openFile = vm::openFile, closePreview = vm::closePreview, openElsewhere = ::openElsewhere)
                                }.toMap()
                            }
                            val composerOn = remember {
                                val c = groupComposer
                                ChatActions(back = {}, draft = {}, send = {}, stop = {}, answer = { _, _ -> }, runMode = {}, permissionMode = {}, agent = {}, reconnect = {}, dismissNotice = {},
                                    attachPhoto = { attachTo = c; pickPhoto.launch(androidx.activity.result.PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                                    attachFile = { attachTo = c; pickFile.launch(arrayOf("*/*")) },
                                    removeAttachment = c::removeAttachment, cancelUpload = c::cancelUpload,
                                    browse = c::browse, takeServerFile = c::takeServerFile, closeFiles = c::closeFiles,
                                    context = c.contextSource, attachContext = c::attachContext, attachMany = c::attachMany, attachDirectory = c::attachDirectory,
                                    toggleWorkflows = c::toggleWorkflows, loadWfTemplates = c::loadWfTemplates, attachBuilder = { c.attachBuilder(it) },
                                    contextFrom = c::contextSourceOf, browseFrom = c::browseFrom, answerLink = c::answerLink, doneWithSource = c::doneWithSource,
                                    attachFrom = { source, path, sessions, notes, files -> c.attachFrom(source, path, sessions, notes, files) })
                            }
                            app.pervio.ui.GroupScreen(ui, panes, paneActions = { key -> paneOn.getValue(key) }, composer = composerUi, composerOn = composerOn,
                                on = app.pervio.ui.GroupActions(back = ::back, draft = group::setDraft,
                                    // What is typed, with what is attached folded in as a turn of a conversation would carry it.
                                    send = { to -> group.say(groupComposer.wireWithAttachments(group.ui.value.draft), to, pervioContext = groupComposer.ui.value.workflows) { groupComposer.clearAttachments() } },
                                    critique = group::critique, stop = group::stop, setMember = group::setMember, disband = group::disband,
                                    again = { group.say(getString(R.string.group_again_text), to = "p", fromDraft = false) },
                                    // The round's conclusion is acted on in the primary's own conversation, with its own permissions.
                                    openPrimary = {
                                        g.primary.session.takeIf { it.isNotEmpty() }?.let { session ->
                                            leaveGroup()
                                            chat.open(profile, session, "", g.primary.agent, g.dir)
                                            go(Page.Chat)
                                        }
                                    }),
                                menu = menu, focus = groupFocus)
                        }
                    }
                    Page.Web -> {
                        val ui by web.ui.collectAsStateWithLifecycle()
                        val scope = androidx.compose.runtime.rememberCoroutineScope()
                        app.pervio.ui.WebPreviewScreen(ui, onReconnect = web::connect, onRetarget = web::retarget,
                            onOpenBrowser = { url -> runCatching { startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))) } },
                            // A picture of the page goes to the conversation it was opened from, like a photo picked there; then the preview steps aside.
                            onShot = { jpeg, port ->
                                val small = app.pervio.data.Photos.shrunk(jpeg) ?: jpeg
                                chat.attach(small, "web-$port-${java.util.UUID.randomUUID().toString().take(6)}.jpg", isImage = true, thumb = app.pervio.data.Photos.thumb(small))
                                android.widget.Toast.makeText(this@MainActivity, R.string.web_shot_done, android.widget.Toast.LENGTH_SHORT).show()
                                scope.launch { kotlinx.coroutines.delay(350); back() }
                            },
                            onClose = ::back)
                    }
                    Page.Terminal -> {
                        val ui by terminal.ui.collectAsStateWithLifecycle()
                        app.pervio.ui.TerminalScreen(ui, terminal, onBack = ::back)
                    }
                    Page.AddComputer -> {
                        val ui by adding.ui.collectAsStateWithLifecycle()
                        val providersUi by providers.ui.collectAsStateWithLifecycle()
                        LaunchedEffect(ui.saved) { if (ui.saved) { trail = listOf(Page.Home); home.refresh(restart = true) } }
                        AddComputerScreen(
                            ui, onEdit = adding::edit, onCheck = adding::check, onTrust = adding::trust, onBackToForm = adding::backToForm,
                            onAllowLocalNetwork = {
                                afterLocalNetwork = adding::check
                                askForLocalNetwork.launch(LocalNetworkAccess.PERMISSION)
                            },
                            onClose = ::toHome,
                            route = remember { app.pervio.ui.RouteActions(adding::addHop, adding::removeHop, adding::moveHop, adding::editHop, adding::fetchHopKey, adding::trustHop) },
                            providers = if (ui.editing) providerActions(providersUi) else null,
                        )
                    }
                }
                }
            }
            }
        }
        home.refresh()
    }
}
