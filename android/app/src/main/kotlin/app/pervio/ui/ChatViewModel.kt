package app.pervio.ui

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.pervio.PervioApp
import app.pervio.core.chat.Anchors
import app.pervio.core.chat.Attachment
import app.pervio.core.chat.Attachments
import app.pervio.core.chat.UploadFailed
import app.pervio.core.chat.ChatCommands
import app.pervio.core.chat.ChatMessage
import app.pervio.core.chat.ContextDoc
import app.pervio.core.chat.ChatDecoding
import app.pervio.core.chat.ChatGroup
import app.pervio.core.chat.Groups
import app.pervio.core.chat.Conversation
import app.pervio.core.chat.PermissionAsk
import app.pervio.core.chat.ProviderInfo
import app.pervio.core.chat.supportsProviders
import app.pervio.core.chat.ModelMenu
import app.pervio.core.chat.ServerFiles
import app.pervio.core.chat.ServerFs
import app.pervio.core.chat.TurnSettings
import app.pervio.core.chat.Usage
import app.pervio.core.chat.agentEvents
import app.pervio.core.events.AgentEvent
import app.pervio.core.events.ToolCall
import app.pervio.core.sessions.AgentBackend
import app.pervio.core.sessions.SessionService
import app.pervio.core.sessions.SessionSummary
import app.pervio.data.ConversationDirs
import app.pervio.data.DeviceId
import app.pervio.core.ssh.run
import app.pervio.core.chat.RemoteRead
import app.pervio.core.chat.RemoteFailure
import kotlinx.coroutines.sync.withLock
import app.pervio.core.chat.Role
import app.pervio.data.ProfileStore
import app.pervio.keep.KeepConnected
import app.pervio.data.ServerProfile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

/** Something the page has to tell the person that is not part of the conversation. */
sealed interface ChatNotice {
    /** The connection dropped. A run goes on regardless; a Chat-mode turn also runs to its end on the computer. */
    data class ConnectionLost(val runGoesOn: Boolean) : ChatNotice
    data object CouldNotLoad : ChatNotice
    data object CouldNotStop : ChatNotice
    data object CouldNotAnswer : ChatNotice
    /** The words did not reach the run; they are back in the box. */
    data object NotDelivered : ChatNotice
    /** The turn ended and said nothing. [why] is what the computer printed instead, if anything. */
    data class NoAnswer(val why: String) : ChatNotice
    data class RunFailed(val why: String) : ChatNotice
    data class CouldNotStart(val why: String) : ChatNotice
}

/** How this conversation's turns are run by its agent: what the settings sheet shows ticked. */
data class ChatConfig(
    val model: String = "", val effort: String = "",
    val codexSandbox: String = "danger-full-access", val codexReviewer: String = "auto", val codexServiceTier: String = "",
    /** The third-party provider the next turn goes to, by name; empty is the agent's own account. */
    val provider: String = "",
)

private fun ServerProfile.configFor(agent: AgentBackend) =
    ChatConfig(modelFor(agent), effortFor(agent), codexSandbox, codexReviewer, codexServiceTier, if (agent.supportsProviders) provider else "")

data class ChatUi(
    val conversation: Conversation = Conversation(),
    val title: String = "",
    val agent: AgentBackend = AgentBackend.Claude,
    val projectDir: String = "~",
    /** What the page shows; always set from the computer's own setting when a conversation is opened (ServerProfile.runMode is where a conversation starts). */
    val runMode: Boolean = false,
    val permissionMode: String = "auto",
    val draft: String = "",
    /** The saved conversation is being read. */
    val loading: Boolean = false,
    /** An answer is being written. */
    val busy: Boolean = false,
    /** The run this conversation is attached to: alive on the computer, answering or waiting for more. */
    val runId: String? = null,
    val stopping: Boolean = false,
    val notice: ChatNotice? = null,
    /** The tool call whose detail is open. */
    val detail: ToolCall? = null,
    val config: ChatConfig = ChatConfig(),
    /** How much of the plan is used, for this conversation's agent only; null until read, or when there is none to show. */
    val usage: Usage? = null,
    /** A plan the agent has presented and the person has not yet decided on: the review sheet is up. */
    val plan: String? = null,
    /** Background tasks the person asked to stop and the agent has not yet said ended. */
    val stoppingTasks: Set<String> = emptySet(),
    /** The conversations of this folder, for the drawer; null while they are being read. */
    val history: List<SessionSummary>? = null,
    /**
     * The computer's own id for each message the person typed, by the row's
     * id here: what going back forks at. A row not in it offers no going back.
     */
    val anchors: Map<Long, String> = emptyMap(),
    /** What the next message will carry: files already on the computer, waiting to be sent with it. */
    val attachments: List<Attachment> = emptyList(),
    /**
     * This conversation's turns tell the agent about the computer's workflows
     * (the key over the message field, lit). It sticks to the conversation,
     * and a change counts from the next message.
     */
    val workflows: Boolean = false,
    /**
     * The conversation's own computer, and the other saved ones that are not
     * the same machine by another name: whose files and conversations the
     * sheets can also list, to be carried here through the phone.
     */
    val here: ServerProfile? = null,
    val others: List<ServerProfile> = emptyList(),
    /** The other computer the file sheet is listing (its id); null, this one. */
    val filesFrom: String? = null,
    /** What a pick from another computer is doing right now; null for anything else that travels. */
    val transfer: TransferStage? = null,
    /** A picked name on the other computer is a link out of its folder: asked before it is read. */
    val linkQuestion: LinkQuestion? = null,
    /** The computer's workflow templates, for the panel that key opens; read when it first opens. */
    val wfTemplates: List<app.pervio.core.workflow.ServerTemplate> = emptyList(),
    val wfLoaded: Boolean = false,
    /** A file on its way to the computer: how far along, 0 to 1. Null when nothing is. */
    val uploading: Float? = null,
    /** The computer's files being looked through to attach one: the folder shown, or null when the sheet is not up. */
    val files: ServerFs.Listing? = null,
    val filesBusy: Boolean = false,
    /** The folders handed to this conversation: where its agent may write besides its own. */
    val dirs: List<String> = emptyList(),
    /** Folders the conversation's text names that are NOT handed over: shown, never used. */
    val namedDirs: List<String> = emptyList(),
    /** A small picture of each photo waiting to be sent, by where it is on the computer. */
    val thumbs: Map<String, android.graphics.Bitmap> = emptyMap(),
    /** The third-party providers this conversation's agent can be pointed at, as the computer lists them. */
    val providers: List<ProviderInfo> = emptyList(),
    /** Cursor is on the computer and not signed in there in a way a login over SSH can use: said before the first turn, not after a failed one. */
    val cursorNeedsLogin: Boolean = false,
    /** A file of the computer's being looked at: on its way, here, or why it is not. Null when no preview is up. */
    val preview: FilePreview? = null,
    /** The group this conversation is a member of, when it is opened on its own page: the way back to the group is shown. */
    val memberOf: ChatGroup? = null,
    /** Words were held back because the group is running this conversation just now. */
    val groupGuard: Boolean = false,
) {
    /** The provider the next turn goes to, when one is chosen and the computer still lists it. */
    val activeProvider: ProviderInfo? get() = providers.firstOrNull { it.name == config.provider }

    /** Named in the text and not in use — less the ones about to be handed over with the next message. */
    val formerDirs: List<String> get() = if (namedDirs.isEmpty()) namedDirs else Attachments.extraDirs(attachments).let { pending -> namedDirs.filter { it !in pending } }

    /** The conversation on screen can be deleted once it exists on the computer, and never while it is working. */
    val canDelete: Boolean get() = conversation.sessionId != null && !busy && runId == null

    /** One task can be stopped by itself only where the agent can be told to: Claude Code, in a living run. */
    val canStopTasks: Boolean get() = agent == AgentBackend.Claude && runId != null

    /**
     * What the top of the page calls this conversation: the model the agent
     * said it is running (Claude's ids read as names), else the one chosen,
     * else the agent itself.
     */
    val modelTitle: String get() {
        val running = conversation.model.orEmpty()
        if (running.isNotEmpty()) return if (agent == AgentBackend.Claude) ModelMenu.prettyModel(running) else running
        return config.model.ifEmpty { agent.tag() }
    }

    /** Nothing has been said yet: the agent can still be chosen. */
    val isNew: Boolean get() = conversation.sessionId == null && conversation.messages.isEmpty()
    /** A message can go out now: a new turn, or words into the living run. */
    val canSend: Boolean get() = !loading && !stopping && (runId != null || !busy)
    val canStop: Boolean get() = !stopping && (busy || (runId != null && conversation.board.running.isNotEmpty()))
}

private const val TAG = "Pervio"
private const val PLAN_TOOL = "ExitPlanMode"

/**
 * One conversation on screen: reads it from the computer, sends turns in Chat
 * or Run mode, feeds words into a running turn, answers stopped tools, and
 * picks a run back up when the page is opened again.
 */
class ChatViewModel(app: Application) : AndroidViewModel(app) {
    private val link = (app as PervioApp).link
    private val profiles = ProfileStore(app)
    private val deviceId = DeviceId.get(app)

    private var profile: ServerProfile? = null
    private var settings = TurnSettings()
    /** The channel a stopped tool of the current turn asks over. */
    private var approveSid: String? = null
    /** What a Stop finds a Chat-mode turn by. */
    private var stopTag: String? = null
    private var turnJob: Job? = null
    private var loadJob: Job? = null
    private var otherOutput = ArrayDeque<String>()

    private val _ui = MutableStateFlow(ChatUi())
    val ui: StateFlow<ChatUi> = _ui

    // ---- a file the reply linked by its path

    private var previewJob: Job? = null

    /**
     * Bring [path] from the computer and show it. The bytes come once, into a
     * file under the app's own cache (by its real name, so what opens it
     * knows what it is); nothing on the computer is touched.
     */
    fun openFile(path: String) {
        val profile = profile ?: return
        previewJob?.cancel()
        _ui.update { it.copy(preview = FilePreview(path)) }
        previewJob = viewModelScope.launch {
            val state = try {
                val out = link.run(profile, ServerFiles.readCommand(path))
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    when (val read = ServerFiles.read(out)) {
                        ServerFiles.Read.Missing -> FilePreview.State.Missing
                        ServerFiles.Read.TooBig -> FilePreview.State.TooBig
                        ServerFiles.Read.Failed -> FilePreview.State.Failed
                        is ServerFiles.Read.Bytes -> {
                            val name = path.trimEnd('/').substringAfterLast('/').ifEmpty { "file" }
                            // A folder of its own for each path: two files of one name do not overwrite each other.
                            val dir = java.io.File(getApplication<Application>().cacheDir, "pervio-preview/" + Integer.toHexString(path.hashCode())).apply { mkdirs() }
                            val file = java.io.File(dir, name).apply { writeBytes(read.data) }
                            val kind = ServerFiles.kind(name, read.data)
                            // Text is shown from its first megabyte: enough to read, and a log of a hundred is not laid out whole.
                            FilePreview.State.Ready(kind, file, read.data.size.toLong(),
                                text = if (kind == ServerFiles.Kind.Text) String(read.data, 0, minOf(read.data.size, 1_000_000), Charsets.UTF_8) else null)
                        }
                    }
                }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                Log.w(TAG, "the file did not come through", t)
                FilePreview.State.Failed
            }
            _ui.update { if (it.preview?.path == path) it.copy(preview = FilePreview(path, state)) else it }
        }
    }

    fun closePreview() {
        previewJob?.cancel()
        _ui.update { it.copy(preview = null) }
    }

    /** The model and reasoning-level menus, as the computers list them. */
    val menu: StateFlow<ModelMenu> = (app as PervioApp).menus.menu

    /** What each computer says it has; the providers on screen follow it. */
    private val engineStore = (app as PervioApp).engines
    init {
        // A turn going on the page in front keeps the connection while the app is put away (Settings can switch that off);
        // a group's panes and strip are not the page in front, and leave this to it.
        viewModelScope.launch {
            _ui.map { s -> Triple(s.busy, s.title.ifBlank { s.conversation.messages.firstOrNull { it.role == Role.User }?.text?.lineSequence()?.firstOrNull().orEmpty() }, s.runMode) }
                .distinctUntilChanged().collect { (busy, title, run) ->
                    if (pane) return@collect
                    if (busy) KeepConnected.begin(getApplication(), title.take(80), run) else KeepConnected.end()
                }
        }
        viewModelScope.launch { engineStore.byComputer.collect { showProviders() } }
    }

    private fun showProviders() {
        val has = profile?.let { engineStore.of(it.id) }
        _ui.update { it.copy(providers = has?.providers(settings.backend) ?: emptyList(),
            cursorNeedsLogin = has != null && has.cursor.isNotEmpty() && !has.cursorKey && !has.cursorLogin) }
    }

    /**
     * Point the next turn at a provider ([name] empty: back to the agent's own
     * account). The model follows it — the provider's own default — so that a
     * name from another vendor's list is never sent to this one.
     */
    fun setProvider(name: String) = remember { p ->
        val picked = engineStore.of(p.id)?.provider(name)?.takeIf { it.agent == settings.backend }
        when (settings.backend) {
            AgentBackend.Codex -> p.copy(provider = picked?.name.orEmpty(), codexModel = picked?.defaultModel.orEmpty())
            AgentBackend.Claude -> p.copy(provider = picked?.name.orEmpty(), model = picked?.defaultModel ?: ModelMenu.RECOMMENDED)
            AgentBackend.Cursor, AgentBackend.Antigravity -> p
        }
    }

    /**
     * A provider was just saved from this conversation's settings. A new one
     * becomes the conversation's right away; one that was changed stays
     * picked, and its model is read again only if its list no longer has it.
     */
    fun providerSaved(name: String, isNew: Boolean) {
        val p = profile?.let { engineStore.of(it.id)?.provider(name) } ?: return
        if (p.agent != settings.backend) return
        val current = _ui.value.config.model
        if (isNew || (_ui.value.config.provider == name && p.models.isNotEmpty() && current !in p.models)) setProvider(name)
    }
    private var usageJob: Job? = null
    /**
     * A plan presented in the turn being watched live. It is put up for review
     * when the turn ends — not the moment it is seen, or the sheet would cover
     * the agent's closing words — and never from a replay: picking a run back
     * up reads its turn again, and a plan already decided on must not pop again.
     */
    private var capturedPlan: String? = null
    private var watchingLive = false
    /** A line to leave in the conversation once it has been read (a branch says where it came from). */
    private var pendingNote: String? = null
    private var anchorJob: Job? = null

    /** Codex says when it takes words fed into its turn; the others do not. */
    private val announced: Boolean get() = settings.backend == AgentBackend.Codex

    // ---- opening and leaving

    /**
     * The folder this conversation is held in, when it is not the one the
     * computer's entry was added with: a project below it, or one picked for a
     * new conversation. Null is the entry's own.
     */
    private var dir: String? = null

    /** How a turn of this conversation is run: the entry's settings, in the conversation's own folder. */
    private fun settingsFor(profile: ServerProfile, agent: AgentBackend): TurnSettings {
        val base = profile.turnSettings(deviceId, agent)
        val held = dir?.takeIf { it.isNotBlank() && it != profile.projectDir } ?: return base
        return base.copy(projectDir = held, scope = profile.projectDir)
    }

    /**
     * This conversation is shown as a pane of its group's page, not on a page
     * of its own: the group is not looked up (the page around it is the
     * group), and nothing is typed here.
     */
    private var pane = false

    /** The computer this conversation is on: not always the home page's (a computer's own page can open one elsewhere). */
    val currentProfile: ServerProfile? get() = profile

    /**
     * Show [sessionId] (or an empty page for a new conversation) on [profile], held in [dir] (null: the entry's own folder).
     * [pane]: as one member's pane on a group's page.
     */
    fun open(profile: ServerProfile, sessionId: String?, title: String, agent: AgentBackend, dir: String? = null, pane: Boolean = false,
             workflows: Boolean = false, attachments: List<Attachment> = emptyList(), draft: String = "") {
        leave()
        this.profile = profile
        this.dir = dir
        this.pane = pane
        settings = settingsFor(profile, agent)
        approveSid = null
        capturedPlan = null; watchingLive = false
        _ui.value = ChatUi(
            conversation = Conversation(sessionId = sessionId), title = title, agent = agent,
            projectDir = settings.projectDir, runMode = profile.runMode, permissionMode = profile.permissionMode,
            loading = sessionId != null, config = profile.configFor(agent), attachments = attachments, draft = draft,
            here = profile, others = profiles.profiles.filter { it.id != profile.id && !it.reachesSameMachine(profile) },
        )
        loadDirs(sessionId)
        loadWorkflows(sessionId, workflows)
        showProviders()
        if (sessionId != null) loadJob = viewModelScope.launch { load(sessionId) }
        readUsage()
    }

    /**
     * Ask the computer how much of the plan is used. Read when the page opens,
     * when the agent changes, and after each answer (that is when it moves).
     * Best-effort: no answer leaves the line as it was.
     */
    private fun readUsage() {
        val profile = profile ?: return
        val asked = settings
        usageJob?.cancel()
        usageJob = viewModelScope.launch {
            val usage = try {
                Usage.read(link.run(profile, ChatCommands.usage(asked)))?.poolsFor(asked.backend)
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                Log.w(TAG, "could not read the usage", t)
                return@launch
            }
            // Only for the agent that was asked about: the page may have moved on.
            if (settings.backend == asked.backend) _ui.update { it.copy(usage = usage) }
        }
    }

    /** A fresh conversation in the same folder, on the same computer, with [agent]. */
    fun newHere(agent: AgentBackend) { profile?.let { open(it, null, "", agent, dir, workflows = wfSeed) } }

    /**
     * A new conversation in another folder, on the same computer with the same
     * agent: a conversation cannot move — its folder is where it works and
     * where its record is kept. [carry]: this conversation comes along as
     * background (its record, exported on the computer), as a chip on the
     * first message. What was being typed comes along either way.
     */
    fun newIn(dir: String, carry: Boolean) {
        val profile = profile ?: return
        val state = _ui.value
        val from = settings.projectDir
        val session = state.conversation.sessionId
        val first = state.conversation.messages.firstOrNull { it.role == app.pervio.core.chat.Role.User }?.text.orEmpty()
        open(profile, null, "", state.agent, dir, workflows = wfSeed, draft = state.draft)
        if (carry && session != null) attachContext(from, SessionSummary(session, preview = first, modified = System.currentTimeMillis() / 1000, backend = state.agent))
    }

    /** Stop watching. Nothing on the computer is stopped by this. */
    fun leave() {
        if (!pane) KeepConnected.end()
        loadJob?.cancel(); loadJob = null
        turnJob?.cancel(); turnJob = null
        uploadJob?.cancel(); uploadJob = null
        usageJob?.cancel(); usageJob = null
        anchorJob?.cancel(); anchorJob = null
        stopTag = null
    }

    /** The app is in front again: read what happened meanwhile, unless the page is already following it. */
    fun comeBack() {
        val sessionId = _ui.value.conversation.sessionId ?: return
        if (turnJob?.isActive == true || loadJob?.isActive == true || _ui.value.busy) return
        loadJob = viewModelScope.launch { load(sessionId) }
    }

    /**
     * Is this conversation a member of a group? Asked beside the reading of
     * the conversation, not before it: the page does not wait for the answer.
     */
    private fun findGroup(sessionId: String) {
        val profile = profile ?: return
        if (pane) return
        val asked = settings
        viewModelScope.launch {
            val groups = try {
                Groups.groups(link.run(profile, Groups.list(asked, asked.projectDir)))
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                Log.w(TAG, "could not read the folder's groups", t)
                return@launch
            }
            // Only for the conversation that was asked about: the page may have moved on.
            if (_ui.value.conversation.sessionId == sessionId) _ui.update { s -> s.copy(memberOf = groups.firstOrNull { g -> g.keyed.any { it.second.session == sessionId } }) }
        }
    }

    private suspend fun load(sessionId: String) {
        val profile = profile ?: return
        findGroup(sessionId)
        try {
            val turns = ChatDecoding.transcript(link.run(profile, ChatCommands.transcript(settings, sessionId)))
            _ui.update { s ->
                val loaded = s.conversation.loaded(turns, contextLabel, builderWords)
                s.copy(conversation = pendingNote?.let(loaded::note) ?: loaded, loading = false, notice = null)
            }
            pendingNote = null
            showDirs()
            readAnchors()
            readFill(sessionId)
            // A run still alive for this conversation is picked back up: its
            // answer so far, and anything it is waiting on the person for.
            val runs = ChatDecoding.runs(link.run(profile, ChatCommands.runList(settings, settings.projectDir)))
            val active = runs.firstOrNull { it.sessionId == sessionId && (it.isRunning || it.accepting) }
            if (active == null) {
                _ui.update { it.copy(runId = null, busy = false) }
                return
            }
            active.approveSid?.let { approveSid = it }
            watchingLive = false   // what follows is read again from the turn's start
            _ui.update {
                it.copy(conversation = it.conversation.reattached(landed = active.replied).withBackground(active.background),
                    runId = active.runId, busy = !active.replied)
            }
            follow(active.runId, active.turnFrom)
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            Log.w(TAG, "could not read the conversation", t)
            pendingNote = null
            _ui.update { it.copy(loading = false, notice = ChatNotice.CouldNotLoad) }
        }
    }

    // ---- sending

    fun setDraft(text: String) = _ui.update { it.copy(draft = text) }

    /**
     * Send what is typed. A member of a group is asked about first: while the
     * group is running this conversation (a round, a supervised task, a window
     * answering), a word here would start a second process on the same
     * conversation — it is held back, with the reason, and stays in the box.
     * A computer that cannot be asked never blocks: the send then goes its own way.
     */
    fun send() {
        val group = _ui.value.memberOf
        val profile = profile
        if (group == null || pane || profile == null) return sendNow()
        viewModelScope.launch {
            val listed = try {
                Groups.groups(link.run(profile, Groups.list(settings, settings.projectDir)))
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                Log.w(TAG, "could not ask about the group", t)
                null
            }
            val fresh = if (listed == null) group else listed.firstOrNull { it.id == group.id }
            val running = listed != null && fresh?.isActive == true
            _ui.update { it.copy(memberOf = fresh, groupGuard = running) }
            if (!running) sendNow()
        }
    }

    /** What the group's page folds into its one message: [text] with what is attached here, as a turn of a conversation would carry it. */
    fun wireWithAttachments(text: String): String = Attachments.wireText(text.trim(), _ui.value.attachments, chinese)

    /** The message they went with was taken. */
    fun clearAttachments() = _ui.update { it.copy(attachments = emptyList(), thumbs = emptyMap()) }

    /** What the sheet that makes a group of this conversation asks of the computer. */
    val pairUpSource = GroupCreateSource(
        sessions = { SessionService.readSessions(ask(SessionService.listCommand(settings.safeLauncherDir, settings.projectDir))) },
        create = { mode, autoSynth, partner, partnerSession ->
            val session = _ui.value.conversation.sessionId ?: error("the conversation has not begun")
            Groups.group(ask(Groups.create(settings, settings.projectDir, Groups.payload(settings, session, autoSynth, partner, partnerSession, mode))))
        },
        hasCursor = { profile?.let { engineStore.of(it.id) }?.cursor?.isNotEmpty() == true },
        hasAntigravity = { profile?.let { engineStore.of(it.id) }?.antigravity?.isNotEmpty() == true },
    )

    private fun sendNow() {
        val state = _ui.value
        val text = state.draft.trim()
        val carried = state.attachments
        // A message may be attachments alone; a file still on its way is waited for.
        if ((text.isEmpty() && carried.isEmpty()) || state.uploading != null || !state.canSend || profile == null) return
        _ui.update { it.copy(draft = "", attachments = emptyList(), thumbs = emptyMap(), notice = null) }
        // The folders among them are the conversation's from here on.
        grantDirs(carried)
        // A handed-over conversation keeps the name it was picked by; a file is shown by its own.
        val chips = carried.map { if (it.isContext) it.name else Attachments.chip(it.path, contextLabel) }
        val wire = Attachments.wireText(text, carried, chinese)
        val runId = state.runId
        if (runId != null) { watchingLive = true; feed(runId, text, chips, wire, carried) } else newTurn(text, chips, wire)
        showDirs()
    }

    // ---- the workflows context, and building a workflow from here

    /** The page was opened from somewhere about workflows (a run to talk over, the builder): on from the first turn. */
    private var wfSeed = false
    /** Switched before the conversation had an id: filed once it has one. */
    private var wfTogglePending = false
    /** The id the switch was last read or filed under. */
    private var wfFiledFor: String? = null
    private var wfJob: Job? = null

    private fun loadWorkflows(sessionId: String?, seed: Boolean) {
        wfJob?.cancel()
        wfSeed = seed; wfTogglePending = false; wfFiledFor = sessionId
        val on = if (sessionId == null) seed else {
            val stored = dirStore.workflows(dirScope, sessionId)
            // A seed always wins — coming in from a run means "talk about workflows" — and is kept, so that the conversation is still on when opened from the plain list.
            (seed || stored == true).also { if (it && stored == null) dirStore.setWorkflows(dirScope, sessionId, true) }
        }
        _ui.update { it.copy(workflows = on) }
    }

    /** The switch in the panel: it sticks to THIS conversation. A new one has no id until its first answer; the choice is held until then. */
    fun toggleWorkflows() {
        val on = !_ui.value.workflows
        _ui.update { it.copy(workflows = on) }
        val session = _ui.value.conversation.sessionId
        if (session != null) dirStore.setWorkflows(dirScope, session, on) else wfTogglePending = true
    }

    /** The conversation's id became known, or changed (a resume that forked): the switch follows the conversation, and no key of an id left behind stays. */
    private fun adoptWorkflows(session: String) {
        val previous = wfFiledFor
        if (session == previous) return
        wfFiledFor = session
        when {
            wfTogglePending -> { wfTogglePending = false; dirStore.setWorkflows(dirScope, session, _ui.value.workflows) }
            previous != null && dirStore.workflows(dirScope, previous) != null -> {
                dirStore.setWorkflows(dirScope, session, _ui.value.workflows)
                dirStore.forgetWorkflows(dirScope, previous)
            }
            previous == null -> {
                val stored = dirStore.workflows(dirScope, session)
                val on = wfSeed || stored == true
                if (on && stored == null) dirStore.setWorkflows(dirScope, session, true)
                _ui.update { it.copy(workflows = on) }
            }
        }
    }

    /** The computer's workflow templates, for the panel over the message field: read once, when the panel first opens. No answer leaves only "from scratch". */
    fun loadWfTemplates() {
        val profile = profile ?: return
        if (_ui.value.wfLoaded || wfJob?.isActive == true) return
        wfJob = viewModelScope.launch {
            val all = try {
                app.pervio.core.workflow.Workflows.templates(link.asked(profile, app.pervio.core.workflow.Workflows.templatesList(settings))).filter { !it.isPlaybook }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                Log.w(TAG, "could not read the templates", t)
                null
            }
            _ui.update { it.copy(wfTemplates = all ?: it.wfTemplates, wfLoaded = true) }
        }
    }

    private val builderWords: app.pervio.core.chat.BuilderWords get() {
        val context = getApplication<Application>()
        return app.pervio.core.chat.BuilderWords(context.getString(app.pervio.R.string.chip_build_workflow)) { name -> context.getString(app.pervio.R.string.chip_revise_workflow, name) }
    }

    /**
     * A pick in the workflow panel: a chip on the message being written — the
     * builder's words ride the message, and the person types only what they
     * want. One builder at a time. [template]: one to revise; null, a new one.
     */
    fun attachBuilder(template: app.pervio.core.workflow.ServerTemplate? = null) = _ui.update { s ->
        s.copy(attachments = s.attachments.filter { it.inlinePrompt == null } + builderAttachment(template))
    }

    /** The same chip, to open a conversation with. */
    fun builderAttachment(template: app.pervio.core.workflow.ServerTemplate? = null): Attachment =
        if (template == null) Attachments.workflowBuilder(chinese, builderWords)
        else Attachments.workflowRevise(template.name.ifEmpty { template.file }, template.file, chinese, builderWords)

    // ---- the folders handed to this conversation

    private val dirStore = ConversationDirs(app)
    /** Handed over by the person, in the order given. */
    private var granted: List<String> = emptyList()
    /** Ones the person told this conversation to stop using. */
    private var parked: Set<String> = emptySet()
    /** The conversation the two lists above are filed under; a first turn has no id until the agent answers. */
    private var dirsFiledFor: String? = null
    /** What the computer's own record was last told, by conversation. */
    private val notedDirs = mutableMapOf<String, List<String>>()

    private val dirScope: String get() = profile?.let { ConversationDirs.scope(it) }.orEmpty()

    private fun loadDirs(sessionId: String?) {
        granted = sessionId?.let { dirStore.granted(dirScope, it) } ?: emptyList()
        parked = sessionId?.let { dirStore.parked(dirScope, it) } ?: emptySet()
        dirsFiledFor = sessionId
        showDirs()
    }

    /** Where a turn's agent may write besides its own folder: what was handed over, less what was parked. */
    private fun extraDirs(): List<String> = granted.filter { it !in parked }

    private fun showDirs() = _ui.update { s ->
        val named = s.conversation.messages.filter { it.role == app.pervio.core.chat.Role.User }.flatMap { Attachments.directoryPaths(it.sent) }.distinct()
        s.copy(dirs = extraDirs(), namedDirs = named.filter { it !in granted && it !in parked })
    }

    /** A message is going out with [carried]: the folders among them were picked by the person, the one way a folder is handed over. */
    private fun grantDirs(carried: List<Attachment>) {
        val picked = Attachments.extraDirs(carried)
        if (picked.isEmpty()) return
        granted = granted + picked.filter { it !in granted }
        parked = parked - picked.toSet()   // handed over again: no longer parked
        fileDirs()
    }

    private fun fileDirs() {
        val session = _ui.value.conversation.sessionId ?: return
        dirStore.set(dirScope, session, granted, parked)
        dirsFiledFor = session
    }

    /** Long-press on a folder's chip: this conversation's turns no longer get it. */
    fun stopUsingDir(path: String) {
        parked = parked + path
        granted = granted - path
        fileDirs()
        showDirs()
    }

    /** "Hand this directory to the chat": a chip on the message being written. Nothing is packed; the agent reads what it needs. */
    fun attachDirectory(path: String) = _ui.update {
        it.copy(files = null, filesBusy = false, attachments = if (it.attachments.any { a -> a.isDirectory && a.path == path }) it.attachments else it.attachments + Attachments.directory(path))
    }

    /** The computer's own record of the conversation learns its folders after a turn, so its lists can show them; only when they changed. */
    private fun noteDirs() {
        val profile = profile ?: return
        val session = _ui.value.conversation.sessionId ?: return
        val dirs = extraDirs()
        if (notedDirs[session] == dirs || (dirs.isEmpty() && session !in notedDirs)) return
        notedDirs[session] = dirs
        viewModelScope.launch {
            try {
                link.run(profile, ChatCommands.noteDirs(settings, session, dirs))
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                Log.w(TAG, "could not tell the computer the conversation's folders", t)
                notedDirs.remove(session)   // told again after the next turn
            }
        }
    }

    private val contextLabel: String get() = getApplication<Application>().getString(app.pervio.R.string.chip_context)

    // ---- attachments: a photo or a file from the phone

    private var uploadJob: Job? = null

    /**
     * Send [bytes] to the computer as [name]; once there, it waits with the
     * message being written and goes with it. Nothing of it stays on the phone.
     */
    fun attach(bytes: ByteArray, name: String, isImage: Boolean, thumb: android.graphics.Bitmap? = null) {
        val profile = profile ?: return
        if (busyUploading()) return
        _ui.update { it.copy(uploading = 0f) }
        uploadJob = viewModelScope.launch {
            try {
                val computer = link.commander(profile)
                val path = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    Attachments.upload({ computer.run(it).stdout }, settings, bytes, name,
                        onProgress = { p -> _ui.update { it.copy(uploading = p) } }, stillWanted = { coroutineContext[Job]?.isActive != false })
                }
                _ui.update { it.copy(uploading = null, attachments = it.attachments + Attachment(name, path, isImage), thumbs = if (thumb == null) it.thumbs else it.thumbs + (path to thumb)) }
            } catch (c: CancellationException) {
                _ui.update { it.copy(uploading = null) }
                throw c
            } catch (t: Throwable) {
                Log.w(TAG, "the upload did not go through", t)
                val gaveUp = t is UploadFailed && t.why == "stopped"
                _ui.update { s ->
                    s.copy(uploading = null, conversation = if (gaveUp) s.conversation else s.conversation.note(
                        getApplication<Application>().getString(app.pervio.R.string.attach_failed, (t as? UploadFailed)?.why ?: name)))
                }
            }
        }
    }

    // ---- attachments: another conversation, as background

    /** One thing travels at a time; a second pick while one is on its way says so and is not taken. */
    private fun busyUploading(): Boolean {
        if (_ui.value.uploading == null) return false
        note("⚠️ An upload is already in progress — wait for it to finish.")
        return true
    }

    private fun word(id: Int, vararg args: Any): String = getApplication<Application>().getString(id, *args)

    /** What the Context page reads from the computer: every folder, a folder's conversations and notes, a search by what was said. */
    val contextSource = ContextSource(
        projects = { SessionService.readProjects(ask(SessionService.projectsCommand(settings.safeLauncherDir))) },
        sessions = { dir -> SessionService.readSessions(ask(SessionService.listCommand(settings.safeLauncherDir, dir))) },
        docs = { dir -> SessionService.readDocs(ask(SessionService.projectDocsCommand(settings.safeLauncherDir, dir))) },
        search = { query -> SessionService.readHits(ask(SessionService.searchCommand(settings.safeLauncherDir, query))) },
    )

    private suspend fun ask(command: String): String = link.run(profile ?: error("no computer chosen"), command)

    /** Hand one conversation of [projectPath] to the message being written. */
    fun attachContext(projectPath: String, session: SessionSummary) = attachMany(projectPath, listOf(session), emptyList())

    /**
     * What was ticked on the Context page — conversations of [projectPath] and
     * that folder's own notes — attached one after another. What cannot be
     * brought says so in the conversation and the rest still comes.
     */
    fun attachMany(projectPath: String, sessions: List<SessionSummary>, docs: List<String>) {
        val profile = profile ?: return
        if (busyUploading()) return
        _ui.update { it.copy(uploading = 0f) }
        uploadJob = viewModelScope.launch {
            try {
                for (s in sessions) bringConversation(profile, projectPath, s)
                // A note or a memory file may be anywhere (Claude's are under its own folder), so it is not kept to the entry's.
                for (d in docs) bringServerFile(profile, d, under = null)?.let(::note)
            } finally {
                _ui.update { it.copy(uploading = null) }
            }
        }
    }

    /**
     * [session] as background: its latest turns are read on the computer,
     * written into one document that says what it is and how to read further
     * back, and sent up like a file. The conversation may be another agent's:
     * it is read from ITS store.
     */
    private suspend fun bringConversation(profile: ServerProfile, projectPath: String, session: SessionSummary) {
        try {
            _ui.update { it.copy(uploading = 0f) }
            val computer = link.commander(profile)
            val window = ContextDoc.window(link.run(profile, ContextDoc.turnsCommand(settings, projectPath, session.id, session.agent)))
            if (window == null || window.turns.none { it.text.isNotEmpty() || it.tools.isNotEmpty() }) return note(word(app.pervio.R.string.context_empty))
            val doc = ContextDoc.document(projectPath, session.id, session.agent, window, "${settings.safeLauncherDir}/pervio-sessions",
                chinese, exported = java.time.Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS).toString())
            val path = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                Attachments.upload({ computer.run(it).stdout }, settings, doc.toByteArray(), ContextDoc.filename(session.id),
                    onProgress = { p -> _ui.update { it.copy(uploading = p) } }, stillWanted = { coroutineContext[Job]?.isActive != false })
            }
            _ui.update { it.copy(attachments = it.attachments + Attachment(ContextDoc.chip(projectPath, session), path, isContext = true)) }
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            Log.w(TAG, "could not hand the conversation over", t)
            if (!(t is UploadFailed && t.why == "stopped")) note(word(app.pervio.R.string.context_failed))
        }
    }

    /**
     * Attach a text file of the computer's. The computer copies it into its
     * own uploads folder (with a line saying where it came from and that it is
     * background, not instructions) and only the copy's path comes back: the
     * file is never brought to the phone. Returns why not, in words, or null.
     */
    private suspend fun bringServerFile(profile: ServerProfile, path: String, under: String?): String? {
        val taken = try {
            ServerFs.taken(link.run(profile, ServerFs.command("file", path, chinese, under = under)))
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            Log.w(TAG, "could not take the file", t)
            ServerFs.Taken(error = "unreadable")
        }
        taken.error?.let { return "⚠️ " + word(fsErrorWord(it), it) }
        val tail = path.trimEnd('/').substringAfterLast('/').ifEmpty { path }
        _ui.update { it.copy(attachments = it.attachments + Attachment("📄 $tail", taken.path, isContext = true)) }
        return null
    }

    // ---- attachments: a file already on the computer

    /** Show [path] (the conversation's own folder when null) in the file sheet. A folder that cannot be listed says why and leaves the last one up. */
    fun browse(path: String? = null) {
        val profile = profile ?: return
        val target = path ?: settings.projectDir
        _ui.update { it.copy(files = it.files ?: ServerFs.Listing(path = target), filesBusy = true) }
        viewModelScope.launch {
            val listing = try {
                ServerFs.listing(link.run(profile, ServerFs.command("ls", target, chinese, under = settings.scopeDir)))
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                Log.w(TAG, "could not list the folder", t)
                ServerFs.Listing(error = "unreadable")
            }
            _ui.update { s ->
                if (s.files == null) s   // the sheet was closed meanwhile
                else s.copy(filesBusy = false, files = if (listing.error == null) listing else s.files.copy(error = listing.error))
            }
        }
    }

    fun closeFiles() { _ui.update { it.copy(files = null, filesBusy = false, filesFrom = null) }; dropFar() }

    /** The sheets that list another computer have closed without a pick: hang up there. */
    fun doneWithSource() { if (uploadJob?.isActive != true) dropFar() }

    /**
     * Attach a text file of the computer's. The computer copies it into its
     * own uploads folder (with a line saying where it came from) and only the
     * copy's path comes back: the file is never brought to the phone.
     */
    fun takeServerFile(path: String) {
        val profile = profile ?: return
        _ui.update { it.copy(filesBusy = true) }
        viewModelScope.launch {
            val taken = try {
                ServerFs.taken(link.run(profile, ServerFs.command("file", path, chinese, under = settings.scopeDir)))
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                Log.w(TAG, "could not take the file", t)
                ServerFs.Taken(error = "unreadable")
            }
            val tail = path.trimEnd('/').substringAfterLast('/').ifEmpty { path }
            _ui.update { s ->
                // Why not is said in the sheet, over the folder still shown.
                if (taken.error != null) s.copy(filesBusy = false, files = s.files?.copy(error = taken.error))
                else s.copy(filesBusy = false, files = null, attachments = s.attachments + Attachment("📄 $tail", taken.path, isContext = true))
            }
        }
    }

    /** Stop the transfer under way; what reached the computer so far is removed there. */
    fun cancelUpload() { uploadJob?.cancel() }

    // ---- attachments: from another of the person's computers, through the phone

    /** The connection to the other computer being looked at or read from: its own, apart from the conversation's. */
    private var far: Pair<String, app.pervio.core.ssh.SshConnection>? = null
    private val farLock = kotlinx.coroutines.sync.Mutex()

    private suspend fun farRun(source: ServerProfile, command: String): String = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val connection = farLock.withLock {
            far?.takeIf { it.first == source.id && it.second.isConnected }?.second ?: run {
                runCatching { far?.second?.close() }
                far = null
                link.separate(source).also { far = source.id to it }
            }
        }
        connection.run(command).stdout
    }

    /** Hang up on the other computer: the sheet that was listing it has closed, or the conversation was left. */
    private fun dropFar() {
        val connection = far?.second ?: return
        far = null
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) { runCatching { connection.close() } }
    }

    /** What the Context page reads from ANOTHER computer: the same four questions, asked there with its own scripts. */
    fun contextSourceOf(source: ServerProfile): ContextSource {
        val there = source.turnSettings(deviceId)
        return ContextSource(
            projects = { SessionService.readProjects(farRun(source, SessionService.projectsCommand(there.safeLauncherDir))) },
            sessions = { dir -> SessionService.readSessions(farRun(source, SessionService.listCommand(there.safeLauncherDir, dir))) },
            docs = { dir -> SessionService.readDocs(farRun(source, SessionService.projectDocsCommand(there.safeLauncherDir, dir))) },
            search = { query -> SessionService.readHits(farRun(source, SessionService.searchCommand(there.safeLauncherDir, query))) },
        )
    }

    /** The file sheet, listing ANOTHER computer's folder ([path]; null, the folder that computer was added with). Its fence is that computer's own. */
    fun browseFrom(source: ServerProfile, path: String? = null) {
        val target = path ?: source.scopeDir
        _ui.update { s -> s.copy(files = (s.files?.takeIf { s.filesFrom == source.id }) ?: ServerFs.Listing(path = target), filesBusy = true, filesFrom = source.id) }
        viewModelScope.launch {
            val listing = try {
                ServerFs.listing(farRun(source, ServerFs.command("ls", target, chinese, under = source.scopeDir)))
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                Log.w(TAG, "could not list the other computer's folder", t)
                ServerFs.Listing(error = "unreadable")
            }
            _ui.update { s ->
                if (s.files == null || s.filesFrom != source.id) s   // the sheet was closed, or turned to another computer, meanwhile
                else s.copy(filesBusy = false, files = if (listing.error == null) listing else s.files.copy(error = listing.error))
            }
        }
    }

    /** What every item of one pick shares: the two computers as the strip and the documents name them. */
    private class Bring(val source: ServerProfile, val far: String, val near: String, val computer: app.pervio.core.Commander)

    private fun stage(stage: TransferStage) = _ui.update { it.copy(transfer = stage, uploading = 0f) }
    private fun progress(p: Float) = _ui.update { it.copy(uploading = p) }
    private fun stamp(): String = java.time.Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS).toString()

    private suspend fun deliver(job: Bring, bytes: ByteArray, name: String, from: Float = 0f, share: Float = 1f): String =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            Attachments.upload({ job.computer.run(it).stdout }, settings, bytes, name,
                onProgress = { p -> progress(from + p * share) }, stillWanted = { coroutineContext[Job]?.isActive != false })
        }

    /**
     * Bring what was picked on [source] — conversations of [projectPath], the
     * notes ticked beside them (carried as background documents) and files
     * (carried as they are) — to this conversation's computer. One connection
     * there for the whole pick; each item is read from it, then written here,
     * and lands as a chip like anything else. One thing travels at a time,
     * and the ✕ on the strip stops it.
     */
    fun attachFrom(source: ServerProfile, projectPath: String = "", sessions: List<SessionSummary> = emptyList(), notes: List<String> = emptyList(), files: List<String> = emptyList()) {
        val profile = profile ?: return
        if (busyUploading()) return
        val farName = transferName(source, profile)
        _ui.update { it.copy(uploading = 0f, transfer = TransferStage.Connecting(farName), files = null, filesBusy = false, filesFrom = null) }
        uploadJob = viewModelScope.launch {
            try {
                // What is brought is written to this computer: without it there is nowhere to bring it.
                val computer = try { link.commander(profile) } catch (c: CancellationException) { throw c } catch (t: Throwable) {
                    Log.w(TAG, "this computer is not reachable", t)
                    return@launch note("⚠️ " + word(app.pervio.R.string.remote_not_connected))
                }
                try { farRun(source, "true") } catch (c: CancellationException) { throw c } catch (t: Throwable) {
                    Log.w(TAG, "the other computer is not reachable", t)
                    return@launch note("⚠️ " + word(app.pervio.R.string.remote_connect_failed, farName, word(app.pervio.R.string.remote_connect_generic)))
                }
                val job = Bring(source, farName, transferName(profile, source), computer)
                for (s in sessions) bringFarConversation(s, projectPath, job)
                for (n in notes) bringFarNote(n, job)
                for (f in files) bringFarFile(f, job)
            } finally {
                answerLink(false)
                _ui.update { it.copy(uploading = null, transfer = null) }
                dropFar()
            }
        }
    }

    private fun words(f: RemoteFailure): String = when (f) {
        is RemoteFailure.Missing -> word(app.pervio.R.string.remote_file_missing, f.name)
        is RemoteFailure.NotAFile -> word(app.pervio.R.string.remote_not_a_file, f.name)
        is RemoteFailure.Unreadable -> word(app.pervio.R.string.remote_file_unreadable, f.name)
        is RemoteFailure.Empty -> word(app.pervio.R.string.remote_file_empty, f.name)
        is RemoteFailure.TooBig -> word(app.pervio.R.string.remote_file_too_big, f.name, android.text.format.Formatter.formatShortFileSize(getApplication(), f.bytes), f.cap / 1_048_576)
        is RemoteFailure.Changed -> word(app.pervio.R.string.remote_file_changed, f.name)
        RemoteFailure.ContextChanged -> word(app.pervio.R.string.remote_context_changed)
    }

    private var linkAnswer: kotlinx.coroutines.CompletableDeferred<Boolean>? = null

    /** Puts the question on the page and waits for the answer. A transfer that is stopped answers no. */
    private suspend fun askAboutLink(q: LinkQuestion): Boolean {
        linkAnswer?.complete(false)          // never two questions at once
        val answer = kotlinx.coroutines.CompletableDeferred<Boolean>()
        linkAnswer = answer
        _ui.update { it.copy(linkQuestion = q) }
        return try { answer.await() } finally { if (linkAnswer === answer) { linkAnswer = null; _ui.update { it.copy(linkQuestion = null) } } }
    }

    /** The person's answer to the question about a link. */
    fun answerLink(bring: Boolean) {
        val answer = linkAnswer
        linkAnswer = null
        _ui.update { it.copy(linkQuestion = null) }
        answer?.complete(bring)
    }

    /**
     * What the other computer says is at a picked path — and, when the name
     * is a link to a file outside the folder it was picked in, the person's
     * word that it is that file they want. Null: not followed, and said so.
     */
    private suspend fun findToBring(path: String, job: Bring): RemoteRead.Found? {
        val found = RemoteRead.find(path) { farRun(job.source, it) }
        if (!found.leavesItsFolder) return found
        val name = path.trimEnd('/').substringAfterLast('/')
        if (askAboutLink(LinkQuestion(name, found.real, job.far))) return found
        note(word(app.pervio.R.string.remote_link_skipped, name, found.real))
        return null
    }

    /** One file: its bytes as they are, whatever the type, under its own name — an attachment like one picked from the phone. */
    private suspend fun bringFarFile(path: String, job: Bring, known: RemoteRead.Found? = null) {
        val name = path.trimEnd('/').substringAfterLast('/')
        try {
            stage(TransferStage.Reading(job.far))
            val found = known ?: findToBring(path, job) ?: return
            val data = RemoteRead.read(found, name, run = { farRun(job.source, it) }, onProgress = ::progress)
            stage(TransferStage.Delivering(job.near))
            val landed = deliver(job, data, name)
            val isImage = name.substringAfterLast('.', "").lowercase() in RemoteRead.IMAGE_EXTENSIONS
            _ui.update { it.copy(attachments = it.attachments + Attachment(name, landed, isImage)) }
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            Log.w(TAG, "could not bring the file over", t)
            if (!(t is UploadFailed && t.why == "stopped")) note("⚠️ " + ((t as? RemoteFailure)?.let(::words) ?: word(app.pervio.R.string.remote_file_failed, name, job.far)))
        }
    }

    /**
     * A notes / rules / memory file ticked on the Context page: its text under
     * a header saying where it is from and that it is background material.
     * These files ARE instructions, written for another agent in another
     * folder; handed over bare, the agent here would have every reason to
     * follow them. Only the first 60 KB is carried. A file that does not open
     * like text is brought as the file it is.
     */
    private suspend fun bringFarNote(path: String, job: Bring) {
        val name = path.trimEnd('/').substringAfterLast('/')
        try {
            stage(TransferStage.Reading(job.far))
            val found = findToBring(path, job) ?: return
            val head = RemoteRead.read(found, name, limit = RemoteRead.CHUNK_BYTES, run = { farRun(job.source, it) }, onProgress = ::progress)
            if (!RemoteRead.opensLikeText(head)) return bringFarFile(path, job, found)
            val text = String(head, Charsets.UTF_8)
            val body = ContextDoc.prefixBytes(text, RemoteRead.NOTE_BODY_CAP)
            // Where the text really came from, when the ticked name was a link elsewhere.
            val doc = RemoteRead.noteDocument(job.far, if (found.leavesItsFolder) found.real else path, found.size, body,
                truncated = found.size > head.size || body.toByteArray().size < text.toByteArray().size, read = stamp(), chinese = chinese)
            stage(TransferStage.Delivering(job.near))
            val landed = deliver(job, doc.toByteArray(), "$name.md")
            _ui.update { it.copy(attachments = it.attachments + Attachment("📄 $name", landed, isContext = true)) }
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            Log.w(TAG, "could not bring the notes over", t)
            if (!(t is UploadFailed && t.why == "stopped")) note("⚠️ " + ((t as? RemoteFailure)?.let(::words) ?: word(app.pervio.R.string.remote_file_failed, name, job.far)))
        }
    }

    /**
     * One conversation: the same document a pick on this computer makes (its
     * latest turns, within the same limits) and — when that is not all of it —
     * the fuller record as a second file, since the agent here has no way back
     * to the original. The record goes up first: the document names where it landed.
     */
    private suspend fun bringFarConversation(session: SessionSummary, projectPath: String, job: Bring) {
        val launcher = job.source.turnSettings(deviceId).safeLauncherDir + "/pervio-sessions"
        val run: suspend (String) -> String = { farRun(job.source, it) }
        try {
            stage(TransferStage.Asking(job.far))
            val recent = RemoteRead.latest(ContextDoc.TURN_LIMIT, launcher, projectPath, session.id, session.agent, run)
            if (recent.turns.none { it.text.isNotEmpty() || it.tools.isNotEmpty() }) return note(word(app.pervio.R.string.context_empty))
            val plan = RemoteRead.plan(recent, chinese) { before, budget ->
                stage(TransferStage.Reading(job.far))
                RemoteRead.earlier(before, budget, launcher, projectPath, session.id, session.agent, chinese, run, onProgress = ::progress)
            }
            stage(TransferStage.Delivering(job.near))
            val exported = stamp()
            val body = plan.doc.lines.joinToString("\n\n")
            var record: RemoteRead.BroughtRecord? = null
            var sent = 0f
            if (plan.partial) {
                if (plan.recordLines.isEmpty()) record = RemoteRead.BroughtRecord(null, plan.doc.from)
                else {
                    val bytes = RemoteRead.recordDocument(job.far, projectPath, session.id, session.agent, recent.total, plan.recordFrom, recent.to, plan.recordLines, exported, chinese).toByteArray()
                    val share = bytes.size.toFloat() / maxOf(1, bytes.size + body.toByteArray().size)
                    record = RemoteRead.BroughtRecord(deliver(job, bytes, "context-${session.id.take(8)}-full.md", share = share), plan.recordFrom)
                    sent = share
                }
            }
            val text = RemoteRead.contextDocument(job.far, projectPath, session.id, session.agent, recent.total, plan.doc.from, recent.to, plan.doc.clipped, body, record, exported, chinese)
            val path = deliver(job, text.toByteArray(), ContextDoc.filename(session.id), from = sent, share = 1 - sent)
            _ui.update { it.copy(attachments = it.attachments + Attachment(ContextDoc.chip(projectPath, session), path, isContext = true)) }
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            Log.w(TAG, "could not bring the conversation over", t)
            if (!(t is UploadFailed && t.why == "stopped")) note("⚠️ " + ((t as? RemoteFailure)?.let(::words) ?: word(app.pervio.R.string.remote_context_failed, job.far)))
        }
    }

    fun removeAttachment(attachment: Attachment) = _ui.update { it.copy(attachments = it.attachments - attachment, thumbs = it.thumbs - attachment.path) }

    private fun newTurn(text: String, chips: List<String> = emptyList(), wire: String = text) {
        approveSid = UUID.randomUUID().toString()
        otherOutput.clear()
        capturedPlan = null; watchingLive = true   // turn-local: only this turn's plan may open the sheet
        _ui.update {
            it.copy(conversation = it.conversation.userSays(text, chips, wire), busy = true,
                title = it.title.ifEmpty { text.lineSequence().first().take(60).ifEmpty { chips.firstOrNull().orEmpty() } })
        }
        turnJob?.cancel()
        // The agent is sent the message as it rides the wire: the attached paths, then the words.
        turnJob = viewModelScope.launch { if (_ui.value.runMode) startRun(wire) else chatTurn(wire) }
    }

    /** Chat mode: the answer streams back for as long as the connection holds. */
    private suspend fun chatTurn(text: String) {
        val profile = profile ?: return
        val tag = UUID.randomUUID().toString().replace("-", "")
        stopTag = tag
        var answered = false
        try {
            val command = ChatCommands.chat(settings, text, resume = _ui.value.conversation.sessionId, approveSid = approveSid, stopTag = tag, extraDirs = extraDirs(),
                pervioContext = _ui.value.workflows, english = !chinese)
            link.connection(profile).agentEvents(command, settings.backend, ::noteOtherOutput).collect { event ->
                if (event is AgentEvent.Result) answered = true
                applyEvent(event)
            }
            _ui.update {
                it.copy(conversation = it.conversation.streamEnded(), busy = false,
                    notice = if (answered) it.notice else ChatNotice.NoAnswer(lastOtherOutput()))
            }
            if (answered) readUsage()
            if (answered) readAnchors()
            if (answered) noteDirs()
            showCapturedPlan()
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            Log.w(TAG, "chat turn lost", t)
            _ui.update { it.copy(conversation = it.conversation.streamEnded(), busy = false, notice = ChatNotice.ConnectionLost(runGoesOn = false)) }
        } finally {
            if (stopTag == tag) stopTag = null
        }
    }

    /** Run mode: started detached on the computer, then followed from its first byte. */
    private suspend fun startRun(text: String) {
        val profile = profile ?: return
        val runId = try {
            val out = link.run(profile, ChatCommands.runStart(settings, text, resume = _ui.value.conversation.sessionId, approveSid = approveSid, extraDirs = extraDirs(),
                pervioContext = _ui.value.workflows, english = !chinese))
            ChatDecoding.runId(out) ?: run {
                _ui.update { it.copy(conversation = it.conversation.streamEnded(), busy = false, notice = ChatNotice.CouldNotStart(out.trim().takeLast(300))) }
                return
            }
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            Log.w(TAG, "could not start the run", t)
            _ui.update { it.copy(conversation = it.conversation.streamEnded(), busy = false, notice = ChatNotice.ConnectionLost(runGoesOn = false)) }
            return
        }
        _ui.update { it.copy(runId = runId) }
        followHere(runId, 0)
    }

    private fun follow(runId: String, from: Long) {
        turnJob?.cancel()
        turnJob = viewModelScope.launch { followHere(runId, from) }
    }

    /** Read a run's output from [from] until its process ends. */
    private suspend fun followHere(runId: String, from: Long) {
        val profile = profile ?: return
        try {
            link.connection(profile).agentEvents(ChatCommands.runTail(settings, runId, from), settings.backend, ::noteOtherOutput)
                .collect(::applyEvent)
            // The output ended: the process is gone. Say why if it never answered.
            val unanswered = _ui.value.conversation.isAnswering
            val (state, why) = if (unanswered) ChatDecoding.runState(link.run(profile, ChatCommands.runStatus(settings, runId))) else ("done" to "")
            _ui.update {
                it.copy(conversation = it.conversation.runEnded(), runId = null, busy = false,
                    notice = if (unanswered && state == "failed") ChatNotice.RunFailed(why.ifEmpty { lastOtherOutput() }) else it.notice)
            }
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            // The run itself is on the computer and goes on; only the watching stopped.
            Log.w(TAG, "lost the run's output", t)
            _ui.update { it.copy(conversation = it.conversation.streamEnded(), busy = false, notice = ChatNotice.ConnectionLost(runGoesOn = true)) }
        }
    }

    /** Words into the living run: the same process takes them, so the conversation keeps one writer. */
    private fun feed(runId: String, text: String, chips: List<String> = emptyList(), wire: String = text, carried: List<Attachment> = emptyList()) {
        val profile = profile ?: return
        val (shown, row) = _ui.value.conversation.interjects(text, chips, wire)
        _ui.update { it.copy(conversation = shown) }
        viewModelScope.launch {
            val out = try {
                link.run(profile, ChatCommands.runSay(settings, runId, wire))
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                // Not known whether it arrived. Starting a second turn on a
                // conversation whose run may still be writing is the one thing
                // not to do: the words go back to the box.
                Log.w(TAG, "could not reach the run", t)
                _ui.update { it.copy(conversation = it.conversation.refused(row), draft = text, attachments = carried, notice = ChatNotice.NotDelivered) }
                return@launch
            }
            if (ChatDecoding.accepted(out)) {
                _ui.update { s -> s.conversation.fed(row, announced).let { c -> s.copy(conversation = c, busy = c.isAnswering) } }
            } else {
                // The run has ended: these words start a turn of their own.
                turnJob?.cancel()
                _ui.update { it.copy(conversation = it.conversation.refused(row).runEnded(), runId = null, busy = false) }
                newTurn(text, chips, wire)
            }
        }
    }

    private fun applyEvent(event: AgentEvent) {
        _ui.update { s ->
            val c = s.conversation.apply(event, announced = announced)
            s.copy(conversation = c, busy = c.isAnswering)
        }
        // A conversation's first answer gives it its id: the folders picked for it are filed under that from here on.
        _ui.value.conversation.sessionId?.let { if (it != dirsFiledFor && (granted.isNotEmpty() || parked.isNotEmpty())) fileDirs() }
        _ui.value.conversation.sessionId?.let(::adoptWorkflows)
        if (watchingLive && event is AgentEvent.ToolUse && event.call.name == PLAN_TOOL) {
            event.call.content?.takeIf { it.isNotBlank() }?.let { capturedPlan = it }
        }
        // A run answers and stays alive: each answer is when the usage moved,
        // and when a plan it presented is ready to be decided on.
        if (event is AgentEvent.Result && _ui.value.runId != null) {
            readUsage()
            readAnchors()
            noteDirs()
            showCapturedPlan()
        }
        // A task the agent says has ended is no longer "stopping".
        if (event is AgentEvent.BackgroundTaskDone || event is AgentEvent.BackgroundTasks) _ui.update { s ->
            val going = s.conversation.board.running.map { it.id }.toSet()
            if (s.stoppingTasks.all { it in going }) s else s.copy(stoppingTasks = s.stoppingTasks intersect going)
        }
    }

    // ---- a plan to review (Claude Code's ExitPlanMode)

    private fun showCapturedPlan() {
        val plan = capturedPlan ?: return
        capturedPlan = null
        _ui.update { it.copy(plan = plan) }
    }

    /**
     * Go ahead with the plan: leave plan mode for the tier that can run from a
     * phone (file edits applied without asking), and say so in the same
     * conversation, where the plan still is.
     */
    fun approvePlan() {
        if (_ui.value.plan == null) return
        _ui.update { it.copy(plan = null) }
        remember { it.copy(permissionMode = "acceptEdits") }
        say("The plan is approved — go ahead and implement it now.")
    }

    /** Keep planning: stay in plan mode and hand the agent what should change. */
    fun refinePlan(feedback: String) {
        if (_ui.value.plan == null) return
        _ui.update { it.copy(plan = null) }
        remember { it.copy(permissionMode = "plan") }
        val f = feedback.trim()
        say(if (f.isEmpty()) "Please keep refining the plan before implementing." else "Revise the plan with this feedback, then present it again:\n$f")
    }

    /** Later: nothing is decided. The plan stays in the conversation as a row that opens it again. */
    fun dismissPlan() = _ui.update { it.copy(plan = null) }

    /** Words the app sends on the person's behalf, as a turn of their own; what is in the box stays there. */
    private fun say(text: String) {
        val state = _ui.value
        if (!state.canSend || profile == null) return
        _ui.update { it.copy(notice = null) }
        val runId = state.runId
        if (runId != null) { watchingLive = true; feed(runId, text) } else newTurn(text)
    }

    // ---- going back: restate from a message, branch from a turn

    /**
     * Read the file's ids for the typed messages and match them to the rows on
     * screen. After the conversation is read and after each answer — the file
     * has the newest message only once the agent has written it down.
     */
    private fun readAnchors() {
        val profile = profile ?: return
        val session = _ui.value.conversation.sessionId ?: return
        val command = Anchors.userTurns(settings, session) ?: return
        anchorJob?.cancel()
        anchorJob = viewModelScope.launch {
            val listed = try {
                Anchors.read(link.run(profile, command))
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                Log.w(TAG, "could not read the messages' ids", t)
                return@launch
            }
            // Matched against the rows as they are NOW: one sent meanwhile is simply not in the file yet.
            _ui.update { if (it.conversation.sessionId == session) it.copy(anchors = Anchors.align(it.conversation.messages, listed)) else it }
        }
    }

    /**
     * How full the conversation's context is and on which model, asked of the
     * computer when a saved conversation is opened — so the ring and the title
     * are right before any turn is sent. A turn's own figures replace these.
     */
    private fun readFill(sessionId: String) {
        val profile = profile ?: return
        viewModelScope.launch {
            val fill = try {
                ContextDoc.fill(link.run(profile, ContextDoc.contextCommand(settings, sessionId)), settings.backend, settings.model)
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                Log.w(TAG, "could not read how full the context is", t)
                null
            } ?: return@launch
            _ui.update { s ->
                val c = s.conversation
                if (c.sessionId != sessionId || c.contextTokens > 0) s
                else s.copy(conversation = c.copy(contextTokens = fill.used, contextWindow = fill.window, model = c.model ?: fill.model.ifEmpty { null }))
            }
        }
    }

    private val chinese: Boolean get() = getApplication<Application>().resources.configuration.locales[0].language == "zh"

    /**
     * "Restate from here": a branch that ends before [message], opened with
     * the message's words in the box to be said differently. The original
     * stays in the list. From the very FIRST message there is nothing to keep,
     * so it is simply a new conversation with those words ready.
     */
    fun restate(message: ChatMessage) {
        val profile = profile ?: return
        val state = _ui.value
        val session = state.conversation.sessionId ?: return
        val uuid = state.anchors[message.id] ?: return
        if (!state.canSend || state.busy) return
        if (state.conversation.messages.firstOrNull { it.role == app.pervio.core.chat.Role.User }?.id == message.id) {
            open(profile, null, "", state.agent, dir)
            _ui.update { it.copy(draft = message.text) }
            return
        }
        viewModelScope.launch {
            val branch = fork(profile, session, before = uuid) ?: return@launch
            open(profile, branch, state.title, state.agent, dir)
            _ui.update { it.copy(draft = message.text) }
        }
    }

    /** "Branch in new chat": a new conversation holding everything through [message]'s turn, its answer included. */
    fun branch(message: ChatMessage) {
        val profile = profile ?: return
        val state = _ui.value
        val session = state.conversation.sessionId ?: return
        val start = Anchors.turnStart(state.conversation.messages, message) ?: return
        val uuid = state.anchors[start.id] ?: return
        viewModelScope.launch {
            val branch = fork(profile, session, after = uuid) ?: return@launch
            pendingNote = getApplication<Application>().getString(app.pervio.R.string.branched_here)
            open(profile, branch, state.title, state.agent, dir)
        }
    }

    /** Make the branch on the computer; when it cannot be made, the conversation says so and stays as it is. */
    private suspend fun fork(profile: ServerProfile, session: String, before: String? = null, after: String? = null): String? {
        val out = try {
            link.run(profile, Anchors.fork(settings, session, before, after, chinese))
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            Log.w(TAG, "could not fork the conversation", t)
            ""
        }
        val branch = Anchors.forked(out)
        if (branch != null) {
            // What a branch starts with: the folders its parent could write in.
            val dirs = extraDirs()
            if (dirs.isNotEmpty()) dirStore.set(dirScope, branch, dirs, emptySet())
            return branch
        }
        return run {
            val why = getApplication<Application>().getString(app.pervio.R.string.branch_failed)
            _ui.update { it.copy(conversation = it.conversation.note(why)) }
            null
        }
    }

    // ---- the conversations of this folder

    /** Read the folder's conversations for the drawer. What was shown stays until the new list is in. */
    fun loadHistory() {
        val profile = profile ?: return
        viewModelScope.launch {
            val list = try {
                // Off the main thread: this talks to the computer. (On it, the
                // read failed at once and the drawer was always empty — which a
                // page test with a list handed to it could not show, 2026-11-26.)
                val computer = link.commander(profile)
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { SessionService(computer, profile.launcherDir).sessions(settings.projectDir) }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                Log.w(TAG, "could not read the conversations", t)
                _ui.value.history ?: emptyList()
            }
            _ui.update { it.copy(history = list) }
        }
    }

    /** Show another conversation of this folder, driven by ITS agent: the list mixes Claude's and Codex's. */
    fun switchTo(session: SessionSummary) {
        val profile = profile ?: return
        if (session.id == _ui.value.conversation.sessionId) return
        val shown = _ui.value.history
        open(profile, session.id, session.title, session.agent, dir)
        _ui.update { it.copy(history = shown) }
    }

    /** Name the conversation on screen; empty puts its first words back. */
    fun renameCurrent(title: String) {
        val profile = profile ?: return
        val session = _ui.value.conversation.sessionId ?: return
        viewModelScope.launch {
            try {
                val name = ChatDecoding.renamed(link.run(profile, ChatCommands.rename(settings, session, title))) ?: return@launch
                _ui.update { s -> s.copy(title = name.ifEmpty { s.conversation.messages.firstOrNull { it.role == app.pervio.core.chat.Role.User }?.text?.lineSequence()?.first()?.take(60) ?: s.title }) }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                Log.w(TAG, "could not rename the conversation", t)
            }
        }
    }

    /**
     * Delete a conversation of this folder from the computer. The one on
     * screen only when it is not working — its process would write the record
     * back — and then [onGone] leaves the page.
     */
    fun deleteSession(session: SessionSummary, onGone: () -> Unit = {}) {
        val profile = profile ?: return
        val onScreen = session.id == _ui.value.conversation.sessionId
        if (onScreen && !_ui.value.canDelete) return
        viewModelScope.launch {
            val answer = try {
                link.run(profile, ChatCommands.delete(settings, session.id, session.agent))
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                Log.w(TAG, "could not delete the conversation", t)
                ""
            }
            if (ChatDecoding.deleted(answer)) {
                _ui.update { it.copy(history = it.history?.filter { row -> row.id != session.id }) }
                if (onScreen) onGone()
                return@launch
            }
            // It is still on the computer: say so, and why, rather than show it gone.
            val why = getApplication<Application>().getString(
                if (ChatDecoding.deleteRefusal(answer) == "pinned") app.pervio.R.string.delete_refused_pinned else app.pervio.R.string.delete_refused)
            _ui.update { it.copy(conversation = it.conversation.note(why)) }
        }
    }

    /** The red row of the top-right menu: the conversation on screen, gone. */
    fun deleteCurrent(onGone: () -> Unit) {
        val state = _ui.value
        val id = state.conversation.sessionId ?: return
        deleteSession(SessionSummary(id, preview = state.title, backend = state.agent), onGone)
    }

    // ---- one background task

    /**
     * Stop ONE sub-agent or background command; the conversation, its turn and
     * its other tasks go on. The row reads "stopping" until the agent says it
     * ended — the list is the agent's, not the phone's guess.
     */
    fun stopTask(id: String) {
        val profile = profile ?: return
        val state = _ui.value
        val runId = state.runId ?: return
        if (!state.canStopTasks || id in state.stoppingTasks) return
        val task = state.conversation.board.running.firstOrNull { it.id == id } ?: return
        _ui.update { it.copy(stoppingTasks = it.stoppingTasks + id) }
        viewModelScope.launch {
            val taken = try {
                link.run(profile, ChatCommands.runStopTask(settings, runId, id)).trim().endsWith("rc=0")
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                Log.w(TAG, "could not ask to stop the task", t)
                false
            }
            if (!taken) _ui.update {
                it.copy(stoppingTasks = it.stoppingTasks - id, conversation = it.conversation.note(
                    getApplication<Application>().getString(app.pervio.R.string.bg_stop_refused, task.description.ifEmpty { id })))
            }
        }
    }

    private fun noteOtherOutput(line: String) = synchronized(otherOutput) {
        otherOutput.addLast(line.take(300))
        while (otherOutput.size > 3) otherOutput.removeFirst()
    }

    private fun lastOtherOutput(): String = synchronized(otherOutput) { otherOutput.joinToString("\n") }

    // ---- stopping, answering

    fun stop() {
        val profile = profile ?: return
        val state = _ui.value
        if (!state.canStop) return
        val runId = state.runId
        if (runId != null) {
            // Only once the computer has stopped it does the page say so.
            _ui.update { it.copy(stopping = true) }
            viewModelScope.launch {
                try {
                    link.run(profile, ChatCommands.runStop(settings, runId))
                    turnJob?.cancel()
                    _ui.update { it.copy(conversation = it.conversation.runEnded(), runId = null, busy = false, stopping = false) }
                } catch (c: CancellationException) {
                    throw c
                } catch (t: Throwable) {
                    Log.w(TAG, "could not stop the run", t)
                    _ui.update { it.copy(stopping = false, notice = ChatNotice.CouldNotStop) }
                }
            }
            return
        }
        // Chat mode: hanging up would let the turn run (and bill) to its end.
        val command = stopTag?.let(ChatCommands::stopChat)
        stopTag = null
        turnJob?.cancel()
        _ui.update { it.copy(conversation = it.conversation.streamEnded(), busy = false) }
        if (command != null) viewModelScope.launch {
            try {
                link.run(profile, command)
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                Log.w(TAG, "could not stop the turn", t)
                _ui.update { it.copy(notice = ChatNotice.CouldNotStop) }
            }
        }
    }

    /** Allow or deny a stopped tool. */
    /** Refused, with what the person wrote for the agent to read (it may be nothing). */
    fun deny(ask: PermissionAsk, reason: String) = answer(ask, allow = false, reason = reason)

    fun answer(ask: PermissionAsk, allow: Boolean, reason: String = "") {
        val profile = profile ?: return
        val sid = approveSid ?: return
        _ui.update { it.copy(conversation = it.conversation.answered(ask.requestId)) }
        viewModelScope.launch {
            try {
                link.run(profile, ChatCommands.respond(settings, sid, ask.requestId, if (allow) "allow" else "deny", reason.ifBlank { null }))
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                // It did not go out: the tool is still waiting, and so is the question.
                Log.w(TAG, "could not answer the request", t)
                _ui.update { it.copy(conversation = it.conversation.apply(AgentEvent.PermissionRequest(ask.requestId, ask.call)), notice = ChatNotice.CouldNotAnswer) }
            }
        }
    }

    /**
     * Open a tool row. A live turn's rows carry what they did; a saved turn's
     * carry only the agent's id for the call, and the rest is fetched now.
     */
    fun openTool(call: ToolCall) {
        // A plan's row opens the plan for review again — after "Later", or in a conversation read back.
        if (call.name == PLAN_TOOL) return reopenPlan(call)
        if (call.hasDetail) {
            _ui.update { it.copy(detail = call) }
            return
        }
        val profile = profile ?: return
        val session = _ui.value.conversation.sessionId ?: return
        val id = call.toolUseId ?: return
        viewModelScope.launch {
            val full = try {
                ChatDecoding.toolDetail(link.run(profile, ChatCommands.toolDetail(settings, session, id)), call)
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                Log.w(TAG, "could not read the tool call", t)
                call
            }
            // Nothing came back (an older conversation, a call of another kind): the row has nothing more to show.
            if (full.hasDetail) _ui.update { it.copy(detail = full) }
        }
    }

    fun closeTool() = _ui.update { it.copy(detail = null) }

    private fun reopenPlan(call: ToolCall) {
        call.content?.takeIf { it.isNotBlank() }?.let { plan -> _ui.update { it.copy(plan = plan) }; return }
        val profile = profile ?: return
        val session = _ui.value.conversation.sessionId ?: return
        val id = call.toolUseId ?: return
        viewModelScope.launch {
            val plan = try {
                ChatDecoding.toolDetail(link.run(profile, ChatCommands.toolDetail(settings, session, id)), call).content
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                Log.w(TAG, "could not read the plan", t)
                null
            }
            if (!plan.isNullOrBlank()) _ui.update { it.copy(plan = plan) }
        }
    }

    // ---- how turns are run

    fun setRunMode(on: Boolean) = remember { it.copy(runMode = on) }

    fun setPermissionMode(mode: String) = remember { it.copy(permissionMode = mode) }

    /** The agent can be chosen until the first words are said. */
    fun setAgent(agent: AgentBackend) {
        if (!_ui.value.isNew || agent == settings.backend) return
        _ui.update { it.copy(usage = null) }   // the last agent's quota must not sit under this one's name
        // A provider is one agent's: chosen for another, it is not carried over.
        remember { p -> p.copy(backend = agent, provider = p.provider.takeIf { name -> engineStore.of(p.id)?.provider(name)?.agent == agent }.orEmpty()) }
        readUsage()
    }

    /** The model the next turn runs on, for this conversation's agent. Empty is the agent's own default. */
    fun setModel(value: String) = remember {
        when (settings.backend) {
            AgentBackend.Claude -> it.copy(model = value)
            AgentBackend.Codex -> it.copy(codexModel = value)
            AgentBackend.Cursor -> it.copy(cursorModel = value)
            AgentBackend.Antigravity -> it.copy(antigravityModel = value)
        }
    }

    /** The reasoning level, for the agents that have one. */
    fun setEffort(value: String) = remember {
        when (settings.backend) {
            AgentBackend.Claude -> it.copy(effort = value)
            AgentBackend.Codex -> it.copy(codexEffort = value)
            AgentBackend.Cursor -> it
            // Kept for when no model is picked (see ServerProfile.antigravityEffort); with a model picked the
            // settings page changes the model's id instead (setModel).
            AgentBackend.Antigravity -> it.copy(antigravityEffort = value)
        }
    }

    /** One of Codex's modes: a sandbox, and who settles what reaches beyond it. */
    fun setCodexMode(sandbox: String, reviewer: String) = remember { it.copy(codexSandbox = sandbox, codexReviewer = reviewer) }

    /** Codex's faster tier, on ([tier] is its id) or off. */
    fun setCodexFast(tier: String?) = remember { it.copy(codexServiceTier = tier ?: "default") }

    /** These are the person's settings for this computer: kept with it, and used by the next turn. */
    private fun remember(change: (ServerProfile) -> ServerProfile) {
        val next = change(profile ?: return)
        profile = next
        profiles.upsert(next)
        val agent = if (_ui.value.isNew) next.backend else settings.backend
        settings = settingsFor(next, agent)
        _ui.update { it.copy(runMode = next.runMode, permissionMode = next.permissionMode, agent = agent, config = next.configFor(agent)) }
        showProviders()
    }

    fun dismissNotice() = _ui.update { it.copy(notice = null) }

    /** A line the app leaves in the conversation about something that did not happen. */
    fun note(text: String) = _ui.update { it.copy(conversation = it.conversation.note(text)) }

    override fun onCleared() = leave()
}
