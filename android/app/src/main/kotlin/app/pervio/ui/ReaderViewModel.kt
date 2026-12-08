package app.pervio.ui

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.pervio.PervioApp
import app.pervio.core.chat.TurnSettings
import app.pervio.core.workflow.ActionCommand
import app.pervio.core.workflow.ArchiveFile
import app.pervio.core.workflow.ArchivePublication
import app.pervio.core.workflow.Figures
import app.pervio.core.workflow.Publications
import app.pervio.core.workflow.WorkflowRefused
import app.pervio.core.workflow.Workflows
import app.pervio.data.DeviceId
import app.pervio.data.ServerProfile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** One publication, one issue of it in view. */
data class ReaderUi(
    val publication: ArchivePublication? = null,
    /** Which issue: 0 is the newest. */
    val index: Int = 0,
    val content: String = "",
    val loading: Boolean = false,
    val error: String? = null,
    val toast: String? = null,
    val actionError: String? = null,
    /** The address to open on the computer, once asked for. Shown to be read: nothing here opens anything. */
    val desktopUrl: String? = null,
    val desktopBusy: Boolean = false,
) {
    val files: List<ArchiveFile> get() = publication?.files.orEmpty()
    val current: ArchiveFile? get() = files.getOrNull(index)
    val title: String get() = current?.let { Publications.issueTitle(it.file) } ?: "—"
}

/**
 * The reader of a publication's dated issues (the iOS app's ArchiveReaderStore).
 * An issue that was read is kept for the page's life: going back to it shows
 * it at once, and it is quietly read again in case today's was printed anew.
 */
class ReaderViewModel(app: Application) : AndroidViewModel(app) {
    private val link = (app as PervioApp).link
    private val deviceId = DeviceId.get(app)
    private val cacheDir = app.cacheDir

    private var profile: ServerProfile? = null
    private var settings = TurnSettings()
    private var readJob: Job? = null
    private val issues = HashMap<String, String>()

    private val _ui = MutableStateFlow(ReaderUi())
    val ui: StateFlow<ReaderUi> = _ui

    fun open(profile: ServerProfile, publication: ArchivePublication) {
        leave()
        this.profile = profile
        settings = profile.turnSettings(deviceId)
        issues.clear()
        _ui.value = ReaderUi(publication = publication)
        // The computer kept every figure when it printed the issue: while this page is in view they come from there.
        ReportImages.lane = { ids -> Figures.bulkCommand(ids)?.let { Figures.bulk(link.run(profile, it)) } ?: emptyMap() }
        read()
    }

    fun leave() {
        readJob?.cancel(); readJob = null
        ReportImages.lane = null
    }

    /** The page is in view again. */
    fun resume() {
        val profile = profile ?: return
        if (_ui.value.publication == null) return
        ReportImages.lane = { ids -> Figures.bulkCommand(ids)?.let { Figures.bulk(link.run(profile, it)) } ?: emptyMap() }
        if (_ui.value.content.isEmpty()) read()
    }

    fun older() { if (_ui.value.index < _ui.value.files.size - 1) { _ui.update { it.copy(index = it.index + 1) }; read() } }
    fun newer() { if (_ui.value.index > 0) { _ui.update { it.copy(index = it.index - 1) }; read() } }

    private fun read() {
        val profile = profile ?: return
        val pub = _ui.value.publication ?: return
        val file = _ui.value.current?.file ?: return
        val key = pub.dir + "/" + file
        // Turning to another issue drops the read of the one before: that is moving on, not a failure.
        readJob?.cancel()
        val kept = issues[key]
        if (kept != null) _ui.update { it.copy(content = kept, loading = false, error = null) }
        else _ui.update { it.copy(content = "", loading = true, error = null) }
        readJob = viewModelScope.launch {
            try {
                val text = link.asked(profile, Workflows.archiveRead(pub.dir, file))
                if (kept == null || (text.isNotEmpty() && text != kept)) {
                    issues[key] = text
                    _ui.update { it.copy(content = text, loading = false, error = null) }
                }
                launch { ReportImages.prefetch(cacheDir, Figures.ids(text)) }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                Log.w(TAG, "could not read the issue", t)
                // An issue asked for and not had is said so — unless an earlier reading of it is on the page.
                if (kept == null) _ui.update { it.copy(content = "", loading = false, error = (t as? WorkflowRefused)?.message?.takeIf { m -> m.isNotEmpty() } ?: "Couldn't load this issue.") }
            }
        }
    }

    fun runAction(command: String, done: String) {
        val profile = profile ?: return
        viewModelScope.launch {
            try {
                val line = ActionCommand.feedbackLine(Workflows.adhocResult(link.run(profile, Workflows.adhoc(command))), done)
                _ui.update { it.copy(toast = line) }
                delay(2_000)
                _ui.update { if (it.toast == line) it.copy(toast = null) else it }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                Log.w(TAG, "the action failed", t)
                _ui.update { it.copy(actionError = (t as? WorkflowRefused)?.message?.takeIf { m -> m.isNotEmpty() } ?: "Couldn't run the action on the server.") }
            }
        }
    }

    fun dismissActionError() = _ui.update { it.copy(actionError = null) }

    /**
     * Have the computer lay THIS issue out for a real screen. It raises the
     * page in its own browser; what comes back is the address, shown here in
     * case the page did not come up by itself.
     */
    fun askDesktop(noAddress: String) {
        val profile = profile ?: return
        val pub = _ui.value.publication ?: return
        val file = _ui.value.current?.file ?: return
        if (_ui.value.desktopBusy) return
        _ui.update { it.copy(desktopBusy = true) }
        viewModelScope.launch {
            try {
                val url = Workflows.desktopViewUrl(link.asked(profile, Workflows.desktopView(settings, pub.dir, file)))
                _ui.update { if (url != null) it.copy(desktopUrl = url, desktopBusy = false) else it.copy(actionError = noAddress, desktopBusy = false) }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                Log.w(TAG, "could not prepare the desktop view", t)
                _ui.update { it.copy(desktopBusy = false, actionError = (t as? WorkflowRefused)?.message?.takeIf { m -> m.isNotEmpty() } ?: "Couldn't prepare the desktop view on the server.") }
            }
        }
    }

    fun closeDesktop() = _ui.update { it.copy(desktopUrl = null) }

    override fun onCleared() = leave()

    private companion object {
        const val TAG = "PervioReader"
    }
}
