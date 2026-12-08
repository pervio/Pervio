package app.pervio.ui

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.pervio.PervioApp
import app.pervio.core.chat.ChatCommands
import app.pervio.core.chat.ChatDecoding
import app.pervio.core.chat.ServerFs
import app.pervio.core.chat.TurnSettings
import app.pervio.core.sessions.ProjectInfo
import app.pervio.core.sessions.SessionService
import app.pervio.core.sessions.SessionSummary
import app.pervio.core.sessions.forListing
import app.pervio.core.chat.ChatGroup
import app.pervio.core.chat.Groups
import app.pervio.data.DeviceId
import app.pervio.data.ProfileStore
import app.pervio.data.ServerProfile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** A computer's folders that have conversations in them. */
data class ProjectsUi(
    val computer: String = "",
    /** Null until read. What was listed stays while it is read again. */
    val projects: List<ProjectInfo>? = null,
    val failed: Boolean = false,
    /** The folder a new conversation starts in: the row that wears the tag. */
    val defaultDir: String = "",
)

/** One folder's conversations. */
data class FolderUi(
    val dir: String = "",
    val sessions: List<SessionSummary>? = null,
    val failed: Boolean = false,
    /** By conversation: a run of this phone's still going there, or stopped on an approval. */
    val runs: Map<String, RunBadge> = emptyMap(),
    /** The folder's groups: each is one row, and its members are not listed beside it. */
    val groups: List<ChatGroup> = emptyList(),
)

/**
 * Looking through a computer's folders: the ones that have conversations, one
 * folder's conversations, and — for picking a folder to work in — its real
 * directories. Everything shown stays inside the folder the computer's entry
 * was added with; the computer itself refuses what is outside it.
 */
class BrowseViewModel(app: Application) : AndroidViewModel(app) {
    private val link = (app as PervioApp).link
    private val store = ProfileStore(app)
    private val deviceId = DeviceId.get(app)

    private var profile: ServerProfile? = null
    private var projectsJob: Job? = null
    private var folderJob: Job? = null

    private val _projects = MutableStateFlow(ProjectsUi())
    val projects: StateFlow<ProjectsUi> = _projects
    private val _folder = MutableStateFlow(FolderUi())
    val folder: StateFlow<FolderUi> = _folder

    private val chinese: Boolean get() = getApplication<Application>().resources.configuration.locales[0].language == "zh"

    // ---- the computer's folders

    fun showProjects(profile: ServerProfile) {
        this.profile = profile
        if (_projects.value.computer != profile.name || _projects.value.defaultDir != profile.projectDir) _projects.value = ProjectsUi(profile.name, defaultDir = profile.projectDir)
        refreshProjects()
    }

    fun refreshProjects() {
        val profile = profile ?: return
        projectsJob?.cancel()
        projectsJob = viewModelScope.launch {
            try {
                val listed = SessionService.readProjects(link.run(profile, SessionService.projectsCommand(profile.launcherDir, profile.scopeDir)))
                _projects.update { it.copy(projects = listed, failed = false) }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                Log.w(TAG, "could not read the folders", t)
                _projects.update { it.copy(projects = it.projects ?: emptyList(), failed = true) }
            }
        }
    }

    /**
     * Make [dir] the folder a new conversation starts in. It is also what the
     * phone is shown of this computer from now on (an entry for "~" sees
     * everything, one for "~/a" only a and below) — the iOS app's rule.
     */
    fun setDefault(dir: String) {
        val current = profile ?: return
        val next = (store.profiles.firstOrNull { it.id == current.id } ?: current).copy(projectDir = dir)
        store.upsert(next)
        profile = next
        _projects.update { it.copy(defaultDir = dir) }
        refreshProjects()
    }

    // ---- one folder's conversations

    fun showFolder(profile: ServerProfile, dir: String) {
        this.profile = profile
        if (_folder.value.dir != dir) _folder.value = FolderUi(dir)
        refreshFolder()
    }

    private fun settingsIn(profile: ServerProfile, dir: String): TurnSettings =
        profile.turnSettings(deviceId).let { if (dir == profile.projectDir) it else it.copy(projectDir = dir, scope = profile.projectDir) }

    fun refreshFolder() {
        val profile = profile ?: return
        val dir = _folder.value.dir.ifEmpty { return }
        folderJob?.cancel()
        folderJob = viewModelScope.launch {
            try {
                val all = SessionService.readSessions(link.run(profile, SessionService.listCommand(profile.launcherDir, dir)))
                val listed = all.forListing()
                val settings = settingsIn(profile, dir)
                val groups = try {
                    Groups.shownIn(Groups.groups(link.run(profile, Groups.list(settings, ""))), setOf(dir), all.mapNotNull { it.group }.toSet())
                } catch (c: CancellationException) {
                    throw c
                } catch (t: Throwable) {
                    Log.w(TAG, "could not read the folder's groups", t)
                    emptyList()
                }
                val runs = try {
                    ChatDecoding.runs(link.run(profile, ChatCommands.runList(settings, dir)))
                        .filter { it.sessionId.isNotEmpty() && (it.waiting || it.isRunning) }
                        .associate { it.sessionId to if (it.waiting) RunBadge.Waiting else RunBadge.Running }
                } catch (c: CancellationException) {
                    throw c
                } catch (t: Throwable) {
                    Log.w(TAG, "could not read the runs", t)
                    emptyMap()
                }
                _folder.update { if (it.dir == dir) it.copy(sessions = listed, failed = false, runs = runs, groups = groups) else it }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                Log.w(TAG, "could not read the folder's conversations", t)
                _folder.update { if (it.dir == dir) it.copy(sessions = it.sessions ?: emptyList(), failed = true) else it }
            }
        }
    }

    /** Run one command about a conversation of the folder, then read the list again: what is shown is what the computer says. */
    private fun change(what: String, command: (TurnSettings) -> String) {
        val profile = profile ?: return
        val dir = _folder.value.dir.ifEmpty { return }
        viewModelScope.launch {
            try {
                link.run(profile, command(settingsIn(profile, dir)))
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                Log.w(TAG, "could not $what", t)
            }
            refreshFolder()
        }
    }

    fun rename(session: SessionSummary, title: String) = change("rename the conversation") { ChatCommands.rename(it, session.id, title) }

    fun setPinned(session: SessionSummary, pinned: Boolean) = change("pin the conversation") {
        if (pinned) ChatCommands.pin(it, session.id, System.currentTimeMillis() / 1000) else ChatCommands.unpin(it, session.id)
    }

    /** Gone from the page at once, then from the computer; the next read shows whether it really went. */
    fun delete(session: SessionSummary) {
        _folder.update { it.copy(sessions = it.sessions?.filter { row -> row.id != session.id }) }
        change("delete the conversation") { ChatCommands.delete(it, session.id, session.agent) }
    }

    // ---- picking a folder to work in

    /** What a page that picks a folder on [profile] asks of it: one folder's listing, and the folders worked in before. */
    fun dirs(profile: ServerProfile) = DirSource(
        list = { path ->
            try {
                ServerFs.listing(link.run(profile, ServerFs.command("ls", path, chinese, under = profile.scopeDir)))
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                Log.w(TAG, "could not list the folder", t)
                ServerFs.Listing(error = "unreadable")
            }
        },
        recent = { SessionService.readProjects(link.run(profile, SessionService.projectsCommand(profile.launcherDir, profile.scopeDir))).sortedByDescending { it.modified } },
    )

    private companion object {
        const val TAG = "Pervio"
    }
}
