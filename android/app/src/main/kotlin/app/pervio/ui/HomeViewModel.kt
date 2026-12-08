package app.pervio.ui

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.pervio.PervioApp
import app.pervio.core.LocalNetwork
import app.pervio.core.chat.ChatCommands
import app.pervio.core.chat.ChatDecoding
import app.pervio.core.chat.Engines
import app.pervio.core.provision.ConnectDoctor
import app.pervio.core.provision.ProvisionOutcome
import app.pervio.core.provision.Provisioner
import app.pervio.core.sessions.HomeProject
import app.pervio.core.sessions.SessionService
import app.pervio.core.sessions.forListing
import app.pervio.core.chat.ChatGroup
import app.pervio.core.chat.Groups
import app.pervio.core.workflow.ArchivePublication
import app.pervio.core.workflow.Publications
import app.pervio.core.workflow.Workflows
import kotlinx.coroutines.flow.update
import app.pervio.core.sessions.SessionSummary
import app.pervio.core.ssh.HostKeyMismatchException
import app.pervio.core.ssh.SshAuthException
import app.pervio.core.ssh.SshConnectException
import app.pervio.core.ssh.SshConnection
import app.pervio.data.DeviceId
import app.pervio.data.HomeFolders
import app.pervio.data.ProfileStore
import app.pervio.data.SecretStore
import app.pervio.data.ServerProfile
import app.pervio.net.RouteRefused
import app.pervio.net.scripts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.InetAddress

/** What a conversation's run is doing while nobody looks. */
enum class RunBadge { Running, Waiting }

sealed interface HomeState {
    data object NoComputer : HomeState
    /** The computer is on the local network and the person has not yet let the app reach it. */
    data class NeedsLocalNetwork(val profile: ServerProfile) : HomeState
    data class Working(val profile: ServerProfile, val step: Step) : HomeState
    data class Ready(
        val profile: ServerProfile,
        val scripts: ProvisionOutcome,
        val sessions: List<SessionSummary>,
        /** By conversation: a run of this phone's still going there, or stopped on an approval. */
        val runs: Map<String, RunBadge> = emptyMap(),
        /** Which agents the computer has; null when it could not be asked. */
        val engines: Engines? = null,
        /** The folders worked in most recently below the entry's own, each with its newest conversations. */
        val projects: List<HomeProject> = emptyList(),
        /** Which of them are open on the page. */
        val openFolders: Set<String> = emptySet(),
        /** The entry's own groups: each is one row, and its members are not listed beside it. */
        val groups: List<ChatGroup> = emptyList(),
    ) : HomeState
    data class Failed(
        val profile: ServerProfile, val why: Why, val detail: String,
        /** A route that was not dialed at all, and which hop of it stood in the way. */
        val refusal: RouteRefused? = null,
    ) : HomeState

    enum class Step { Connecting, Scripts, Reading }
    enum class Why { HostKey, Login, Unreachable, Other, Route }
}

private const val TAG = "Pervio"

private fun isOnLocalNetwork(host: String): Boolean =
    LocalNetwork.isLocalName(host) ||
        runCatching { InetAddress.getAllByName(host).any(LocalNetwork::isLocal) }.getOrDefault(false)

class HomeViewModel(app: Application) : AndroidViewModel(app) {
    private val link = (app as PervioApp).link
    private val profiles = ProfileStore(app)
    private val secrets = SecretStore(app)
    private val deviceId = DeviceId.get(app)
    private val folders = HomeFolders(app)

    private val _state = MutableStateFlow<HomeState>(HomeState.NoComputer)
    val state: StateFlow<HomeState> = _state

    private val _computers = MutableStateFlow<List<ServerProfile>>(emptyList())
    /** Every saved computer, for switching between them. */
    val computers: StateFlow<List<ServerProfile>> = _computers

    private val _doctor = MutableStateFlow<DoctorUi?>(null)
    /** The check-up of the way to the home computer, while its page is up. */
    val doctor: StateFlow<DoctorUi?> = _doctor
    private var doctorJob: Job? = null

    /**
     * Look at the way to the home computer step by step: can it be reached and
     * logged in to, is Claude Code there and signed in, is there a python3.
     * Each step says what it found and what to do about it.
     */
    fun runCheckup() {
        val profile = profiles.home ?: return
        doctorJob?.cancel()
        _doctor.value = DoctorUi(running = true)
        doctorJob = viewModelScope.launch {
            // A login of its own, made now: what is asked is whether one can be made, not whether one was.
            link.drop()
            val checks = withContext(Dispatchers.IO) { ConnectDoctor.run { kotlinx.coroutines.runBlocking { link.commander(profile) } } }
            _doctor.value = DoctorUi(checks)
        }
    }

    /** The check-up's page is closed: whatever it found, the home page reads the computer again. */
    fun closeCheckup() {
        doctorJob?.cancel()
        _doctor.value = null
        refresh(restart = true)
    }

    private var job: Job? = null
    /** The scripts are checked once per connection, not once per look at the page. */
    private var checked: Pair<SshConnection, ProvisionOutcome>? = null
    private var engines: Pair<SshConnection, Engines>? = null
    /** The connection the model menus were last asked over: once per connection is plenty. */
    private var menusAsked: SshConnection? = null

    val home: ServerProfile? get() = profiles.home

    /**
     * Connects to the home computer if it is not connected, brings its scripts
     * up to date, and reads its conversations and what its runs are doing.
     * Called whenever the page comes into view; a read already under way is
     * left to finish.
     */
    fun refresh(restart: Boolean = false) {
        if (job?.isActive == true) {
            if (!restart) return
            job?.cancel()
        }
        _computers.value = profiles.profiles
        val profile = profiles.home ?: run { _state.value = HomeState.NoComputer; return }
        job = viewModelScope.launch {
            // What is on screen stays while it is read again.
            val shown = _state.value as? HomeState.Ready
            if (shown == null || shown.profile.id != profile.id) _state.value = HomeState.Working(profile, HomeState.Step.Connecting)
            _state.value = withContext(Dispatchers.IO) {
                // Without the permission a connection to a local address does not
                // fail, it hangs for the whole timeout: ask first.
                if (!LocalNetworkAccess.granted(getApplication()) && isOnLocalNetwork(profile.host)) {
                    return@withContext HomeState.NeedsLocalNetwork(profile)
                }
                try {
                    val connection = link.connection(profile)
                    val computer = link.commander(profile)
                    val outcome = checked?.takeIf { it.first === connection }?.second ?: run {
                        if (shown == null) _state.value = HomeState.Working(profile, HomeState.Step.Scripts)
                        val assets = getApplication<Application>().assets
                        Provisioner(computer, assets.scripts("bin"), assets.scripts("templates")).ensureCurrent().also { checked = connection to it }
                    }
                    (getApplication<Application>() as PervioApp).push.attach(connection, profile)
                    if (shown == null) _state.value = HomeState.Working(profile, HomeState.Step.Reading)
                    // The page in one answer: the folders worked in most recently, and the entry's own conversations.
                    val feed = SessionService.readHome(computer.run(SessionService.homeCommand(profile.launcherDir, profile.scopeDir)).stdout)
                    val sessions = feed.recent.forListing()
                    val settings = profile.turnSettings(deviceId)
                    // What the runs are doing is read on every look: this is how a
                    // phone that got no notification still learns of it.
                    val runs = runCatching {
                        ChatDecoding.runs(computer.run(ChatCommands.runList(settings)).stdout)
                            .filter { it.sessionId.isNotEmpty() && (it.waiting || it.isRunning) }
                            .associate { it.sessionId to if (it.waiting) RunBadge.Waiting else RunBadge.Running }
                    }.onFailure { Log.w(TAG, "could not read the runs", it) }.getOrDefault(emptyMap())
                    val has = engines?.takeIf { it.first === connection }?.second
                        ?: runCatching { ChatDecoding.engines(computer.run(ChatCommands.engines(settings)).stdout) }
                            .onSuccess { engines = connection to it; (getApplication<Application>() as PervioApp).engines.take(profile.id, it) }.onFailure { Log.w(TAG, "could not ask which agents are there", it) }.getOrNull()
                    if (menusAsked !== connection) {
                        runCatching { (getApplication<Application>() as PervioApp).menus.take(computer.run(ChatCommands.models(settings)).stdout) }
                            .onSuccess { menusAsked = connection }.onFailure { Log.w(TAG, "could not ask for the model menus", it) }
                    }
                    // The groups of the entry's own folder. Read on every look, like the runs: where a round stands is what the row says.
                    val groups = runCatching {
                        Groups.shownIn(Groups.groups(computer.run(Groups.list(settings, "")).stdout), setOf(profile.projectDir, feed.dir), feed.recent.mapNotNull { it.group }.toSet())
                    }.onFailure { Log.w(TAG, "could not read the groups", it) }.getOrDefault(emptyList())
                    HomeState.Ready(profile, outcome, sessions, runs, has, feed.projects, folders.open(profile.id), groups)
                } catch (e: RouteRefused) {
                    Log.w(TAG, "the route was not dialed", e)
                    HomeState.Failed(profile, HomeState.Why.Route, e.at, e)
                } catch (e: HostKeyMismatchException) {
                    Log.w(TAG, "host key refused", e)
                    HomeState.Failed(profile, HomeState.Why.HostKey, e.presented)
                } catch (e: SshAuthException) {
                    Log.w(TAG, "login refused", e)
                    HomeState.Failed(profile, HomeState.Why.Login, "${e.host}:${e.port}")
                } catch (e: SshConnectException) {
                    Log.w(TAG, "cannot connect", e)
                    HomeState.Failed(profile, HomeState.Why.Unreachable, "${e.host}:${e.port}")
                } catch (c: kotlinx.coroutines.CancellationException) {
                    throw c
                } catch (t: Throwable) {
                    Log.w(TAG, "home refresh failed", t)
                    link.drop()   // a connection that failed a command is not kept
                    HomeState.Failed(profile, HomeState.Why.Other, t.toString())
                }
            }
            // The page is up; what the computer publishes is read beside it, and never holds it back.
            if (_state.value is HomeState.Ready) loadPublications(profile)
        }
    }

    // ---- what the computer publishes: a card for each, with one line of its latest issue

    private val _publications = MutableStateFlow(PublicationsUi())
    val publications: StateFlow<PublicationsUi> = _publications
    private var publicationsJob: Job? = null

    private fun loadPublications(profile: ServerProfile) {
        if (_publications.value.computer != profile.id) _publications.value = PublicationsUi(computer = profile.id)
        publicationsJob?.cancel()
        publicationsJob = viewModelScope.launch {
            val settings = profile.turnSettings(deviceId)
            try {
                val items = Workflows.archives(link.asked(profile, Workflows.archivesList(settings))).map { pub ->
                    // Two thousand bytes of the newest issue are enough for its opening line; the rest stays on the computer.
                    val head = pub.files.firstOrNull()?.let { latest -> runCatching { link.run(profile, Workflows.archiveRead(pub.dir, latest.file, 2048)) }.getOrNull() }.orEmpty()
                    PublicationItem(pub, Publications.previewLine(head))
                }
                _publications.update { it.copy(items = items, error = null) }
            } catch (c: kotlinx.coroutines.CancellationException) {
                throw c
            } catch (t: Throwable) {
                // What was read before stays: an old card is better than none, and the page's own line says when the computer is out of reach.
                Log.w(TAG, "could not read the publications", t)
            }
        }
    }

    /** Today's issue did not print: run its schedule again, once. The next read sees the new run. */
    fun reprint(publication: ArchivePublication, failed: String) {
        val profile = profiles.home ?: return
        val schedule = publication.scheduleId?.takeIf { it.isNotEmpty() } ?: return
        if (publication.dir in _publications.value.reprinting) return
        _publications.update { it.copy(reprinting = it.reprinting + publication.dir) }
        viewModelScope.launch {
            try {
                Workflows.startedId(link.asked(profile, Workflows.scheduleFire(profile.turnSettings(deviceId), schedule)))
                loadPublications(profile)
            } catch (c: kotlinx.coroutines.CancellationException) {
                throw c
            } catch (t: Throwable) {
                Log.w(TAG, "could not reprint", t)
                _publications.update { it.copy(error = (t as? app.pervio.core.workflow.WorkflowRefused)?.message?.takeIf { m -> m.isNotEmpty() } ?: failed) }
            } finally {
                _publications.update { it.copy(reprinting = it.reprinting - publication.dir) }
            }
        }
    }

    // ---- a conversation's name, its pin, its end

    /** Open a folder on the page, or close it; the phone remembers which are open, per computer. */
    fun toggleFolder(path: String) {
        val shown = _state.value as? HomeState.Ready ?: return
        val open = if (path in shown.openFolders) shown.openFolders - path else shown.openFolders + path
        folders.set(shown.profile.id, open)
        _state.value = shown.copy(openFolders = open)
    }

    /**
     * Run one command about a conversation on the home computer, then read the
     * list again: what is shown is what the computer says. [dir] is the folder
     * the conversation is held in, when that is not the entry's own.
     */
    private fun change(what: String, dir: String? = null, command: (app.pervio.core.chat.TurnSettings) -> String) {
        val profile = profiles.home ?: return
        viewModelScope.launch {
            try {
                val settings = profile.turnSettings(deviceId).let { if (dir == null || dir == profile.projectDir) it else it.copy(projectDir = dir, scope = profile.projectDir) }
                link.run(profile, command(settings))
            } catch (c: kotlinx.coroutines.CancellationException) {
                throw c
            } catch (t: Throwable) {
                Log.w(TAG, "could not $what", t)
            }
            refresh(restart = true)
        }
    }

    fun rename(session: SessionSummary, title: String) = change("rename the conversation") { ChatCommands.rename(it, session.id, title) }

    fun setPinned(session: SessionSummary, pinned: Boolean) = change("pin the conversation") {
        if (pinned) ChatCommands.pin(it, session.id, System.currentTimeMillis() / 1000) else ChatCommands.unpin(it, session.id)
    }

    /** Gone from the page at once, then from the computer; the next read shows whether it really went. [dir] is its folder, when it is listed under one. */
    fun delete(session: SessionSummary, dir: String? = null) {
        (_state.value as? HomeState.Ready)?.let { shown ->
            _state.value = shown.copy(sessions = shown.sessions.filter { it.id != session.id },
                projects = shown.projects.map { p -> if (p.recent.any { it.id == session.id }) p.copy(recent = p.recent.filter { it.id != session.id }) else p })
        }
        change("delete the conversation", dir) { ChatCommands.delete(it, session.id, session.agent) }
    }

    /** Make another saved computer the one in use. */
    fun switchTo(id: String) {
        if (profiles.homeProfileId == id) return
        profiles.homeProfileId = id
        refresh(restart = true)
    }

    /**
     * The run a tapped notification was about, read from [profile]'s run list
     * at tap time: the conversation it belongs to. Null when it is gone (a
     * finished run is kept some hours) or the computer cannot be asked — the
     * tap then lands on the home page, where the same conversations are.
     */
    suspend fun findRun(profile: ServerProfile, runId: String): app.pervio.core.chat.RunInfo? = try {
        val settings = profile.turnSettings(deviceId)
        ChatDecoding.runs(link.run(profile, ChatCommands.runList(settings))).firstOrNull { it.runId == runId }
    } catch (c: kotlinx.coroutines.CancellationException) {
        throw c
    } catch (t: Throwable) {
        android.util.Log.w("PervioHome", "could not read the runs for a tapped notification", t)
        null
    }

    /** Forget a computer and its key or password. Nothing on the computer itself is touched. */
    fun remove(id: String) {
        (getApplication<Application>() as PervioApp).push.detach()
        profiles.profiles = profiles.profiles.filter { it.id != id }
        secrets.remove(id)
        if (profiles.homeProfileId == id) profiles.homeProfileId = profiles.profiles.firstOrNull()?.id
        viewModelScope.launch {
            link.drop()
            refresh(restart = true)
        }
    }
}

/** The home page's publication cards. */
data class PublicationsUi(
    /** The computer they were read from. */
    val computer: String = "",
    val items: List<PublicationItem> = emptyList(),
    /** The publications being printed again just now, by their folder. */
    val reprinting: Set<String> = emptySet(),
    /** A reprint that failed, in words. */
    val error: String? = null,
)
