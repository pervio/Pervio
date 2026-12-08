package app.pervio.ui

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.pervio.PervioApp
import app.pervio.core.chat.TurnSettings
import app.pervio.core.ssh.lines
import app.pervio.core.workflow.ArchivePublication
import app.pervio.core.workflow.WorkflowLedger
import app.pervio.core.workflow.WorkflowRefused
import app.pervio.core.workflow.WorkflowSchedule
import app.pervio.core.workflow.WorkflowSpec
import app.pervio.core.workflow.WorkflowSummary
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** The Workflows page: a computer's runs, newest first, and the schedules it fires by itself. */
data class WorkflowsUi(
    val computer: String = "",
    /** Null until the first answer. */
    val items: List<WorkflowSummary>? = null,
    val schedules: List<WorkflowSchedule> = emptyList(),
    /** The schedules that print a card on the home page, by id: the computer says which. */
    val publishing: Set<String> = emptySet(),
    val loading: Boolean = false,
    /** The computer could not be reached for the list. */
    val unreachable: Boolean = false,
    /** Something asked of the computer did not happen, in words: shown until the next thing that does. */
    val error: String? = null,
)

/**
 * A computer's workflows as the list page holds them (the iOS app's
 * WorkflowListStore). The computer is where they are kept: nothing about a run
 * is stored on the phone. A change shows at once and is then made there; when
 * that fails the page reads the computer again and says what did not happen —
 * a schedule that was meant to be turned off and was not goes on running, and
 * spending, every day.
 */
class WorkflowsViewModel(app: Application) : AndroidViewModel(app) {
    private val link = (app as PervioApp).link
    private val deviceId = DeviceId.get(app)

    private var profile: ServerProfile? = null
    private var settings = TurnSettings()
    private var loadJob: Job? = null
    /** One at a time per schedule: taps on a switch reach the computer in the order they were made, so it ends on the last one. */
    private val scheduleWrites = HashMap<String, Mutex>()
    /**
     * Schedules and runs the person has just removed here. A read answers for
     * the moment it ASKED: one that was already out when the removal was made
     * still lists the row, and written to the page as it stood it put a
     * deleted schedule back in sight until the next read (found by a whole
     * run of the tests, 2026-11-27 — the computer had removed it; the page
     * went on showing it). So what was removed stays out of every read until
     * one that began after the computer's answer has come back.
     */
    private val removed = HashSet<String>()

    private val _ui = MutableStateFlow(WorkflowsUi())
    val ui: StateFlow<WorkflowsUi> = _ui

    fun show(profile: ServerProfile) {
        if (this.profile?.id != profile.id) _ui.value = WorkflowsUi(computer = profile.name)
        this.profile = profile
        settings = profile.turnSettings(deviceId)
        refresh()
    }

    /** What a turn or a workflow started from these pages is run with. */
    fun settings(): TurnSettings = settings

    /** Read the lists again. One read at a time: a second asked for while the first is out waits for that one's answer. */
    fun refresh() {
        if (loadJob?.isActive == true) return
        loadJob = viewModelScope.launch { load() }
    }

    private suspend fun load(keeping: String? = null) {
        val profile = profile ?: return
        _ui.update { it.copy(loading = true) }
        try {
            val items = Workflows.summaries(link.asked(profile, Workflows.list(settings)))
            val schedules = Workflows.schedules(link.asked(profile, Workflows.scheduleList(settings)))
            _ui.update { it.copy(items = items.filter { w -> w.wfId !in removed }, schedules = schedules.filter { sc -> sc.id !in removed }, loading = false, unreachable = false, error = keeping) }
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            Log.w(TAG, "could not read the workflows", t)
            _ui.update { it.copy(items = it.items ?: emptyList(), loading = false, unreachable = true, error = keeping) }
            return
        }
        // Which schedules print a home card. A read that fails keeps what was known:
        // a badge that blinks off whenever the line is bad teaches that it means nothing.
        try {
            val publishing = Workflows.archives(link.asked(profile, Workflows.archivesList(settings))).mapNotNull { it.scheduleId?.takeIf(String::isNotEmpty) }.toSet()
            _ui.update { it.copy(publishing = publishing) }
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            Log.w(TAG, "could not read the publications", t)
        }
    }

    /** Ask the computer for one thing; on failure, read it again and say what did not happen. */
    private fun write(failed: String, onFailure: () -> Unit = {}, change: suspend (ServerProfile) -> Unit) {
        val profile = profile ?: return
        viewModelScope.launch {
            try {
                change(profile)
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                Log.w(TAG, failed, t)
                onFailure()
                loadJob?.join()
                load(keeping = (t as? WorkflowRefused)?.message?.takeIf { it.isNotEmpty() } ?: failed)
            }
        }
    }

    // ---- schedules

    fun setScheduleEnabled(id: String, enabled: Boolean) {
        _ui.update { s -> s.copy(schedules = s.schedules.map { if (it.id == id) it.copy(enabled = enabled) else it }) }
        val lock = scheduleWrites.getOrPut(id) { Mutex() }
        write("Couldn't update the schedule.") { profile ->
            lock.withLock { link.asked(profile, Workflows.scheduleEnable(settings, id, enabled)) }
            loadJob?.join(); load()
        }
    }

    fun removeSchedule(id: String) {
        _ui.update { s -> s.copy(schedules = s.schedules.filter { it.id != id }) }
        remove(id, "Couldn't remove the schedule.") { profile -> link.asked(profile, Workflows.scheduleRemove(settings, id)) }
    }

    /**
     * Remove [id] on the computer, the row already gone from the page: it is
     * kept out of whatever reads come back meanwhile, and the lists are read
     * afresh once the computer has answered — which is what says it is gone,
     * or, when it could not be removed, shows it again with the reason.
     */
    private fun remove(id: String, failed: String, ask: suspend (ServerProfile) -> Unit) {
        removed += id
        write(failed, { removed -= id }) { profile ->
            ask(profile)
            loadJob?.join()      // a read that was out is older than the removal
            load()               // this one is not
            removed -= id
        }
    }

    /** The same schedule at another time of day. The row shows it at once; the computer says when it is next due. */
    fun updateScheduleTime(id: String, time: String) {
        if (!Workflows.isTime(time)) return
        _ui.update { s -> s.copy(schedules = s.schedules.map { if (it.id == id) it.copy(time = time) else it }) }
        write("Couldn't change the time.") { profile ->
            link.asked(profile, Workflows.scheduleUpdateTime(settings, id, time))
            loadJob?.join(); load()
        }
    }

    /** Run a schedule now, once; [onStarted] is handed the new run. */
    fun fireSchedule(id: String, onStarted: (wfId: String) -> Unit) {
        val profile = profile ?: return
        viewModelScope.launch {
            try {
                val wf = Workflows.startedId(link.asked(profile, Workflows.scheduleFire(settings, id)))
                refresh()
                onStarted(wf)
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                Log.w(TAG, "could not fire the schedule", t)
                _ui.update { it.copy(error = (t as? WorkflowRefused)?.message?.takeIf { m -> m.isNotEmpty() } ?: "Couldn't start the scheduled workflow.") }
            }
        }
    }

    // ---- runs

    /** The spec a past run was started from: what "Run again" opens the editor with, and what "Copy spec JSON" copies. */
    fun spec(wfId: String, onRead: (WorkflowSpec) -> Unit) {
        val profile = profile ?: return
        viewModelScope.launch {
            val spec = try {
                Workflows.specOf(link.asked(profile, Workflows.spec(settings, wfId)))
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                Log.w(TAG, "could not read the spec", t)
                null
            }
            if (spec != null) onRead(spec) else _ui.update { it.copy(error = "Couldn't load that workflow's spec.") }
        }
    }

    fun delete(wfId: String) {
        _ui.update { s -> s.copy(items = s.items?.filter { it.wfId != wfId }) }
        remove(wfId, "Couldn't delete the workflow.") { profile -> link.asked(profile, Workflows.delete(settings, wfId)) }
    }

    private companion object {
        const val TAG = "PervioWorkflows"
    }
}

/** One run as its page shows it. */
data class MonitorUi(
    val title: String = "",
    val wfId: String? = null,
    val ledger: WorkflowLedger? = null,
    val status: Status = Status.Connecting,
    val error: String? = null,
    /** It reached an end: done or failed. */
    val finished: Boolean = false,
    /** The spec it ran from: how its report is shown (what is folded, what the buttons are). Null until read. */
    val spec: WorkflowSpec? = null,
    /** What a report button's command said, shown for a moment. */
    val toast: String? = null,
    val actionError: String? = null,
) {
    enum class Status { Connecting, Starting, Running, Reconnecting, Done, Failed, Error }
}

/**
 * ONE workflow, watched (the iOS app's WorkflowStore): a new one started from
 * a spec, or one already on the computer. Its ledger is read as it changes;
 * when the stream drops while it is still running the page connects again and
 * asks every three seconds until it is over. Leaving stops the watching and
 * nothing else — the workflow runs on the computer either way.
 */
class WorkflowMonitorViewModel(app: Application) : AndroidViewModel(app) {
    private val link = (app as PervioApp).link
    private val deviceId = DeviceId.get(app)

    private var profile: ServerProfile? = null
    private var settings = TurnSettings()
    private var job: Job? = null

    private val _ui = MutableStateFlow(MonitorUi())
    val ui: StateFlow<MonitorUi> = _ui

    /** Start [spec] on the computer and watch it. */
    fun start(profile: ServerProfile, spec: WorkflowSpec, fallbackTitle: String) {
        begin(profile, MonitorUi(title = spec.name.ifEmpty { fallbackTitle }, spec = spec, status = MonitorUi.Status.Starting))
        job = viewModelScope.launch {
            val id = try {
                Workflows.startedId(link.asked(profile, Workflows.start(settings, spec)))
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                // Nothing was started, so there is nothing to look for: say why, not "reconnecting".
                Log.w(TAG, "could not start the workflow", t)
                _ui.update { it.copy(status = MonitorUi.Status.Error, error = (t as? WorkflowRefused)?.message?.takeIf { m -> m.isNotEmpty() } ?: "Couldn't start the workflow on the server.") }
                return@launch
            }
            _ui.update { it.copy(wfId = id, status = MonitorUi.Status.Running) }
            follow(profile, id)
        }
    }

    /** Watch a workflow that is already there. */
    fun attach(profile: ServerProfile, wfId: String, name: String, fallbackTitle: String) {
        begin(profile, MonitorUi(title = name.ifEmpty { fallbackTitle }, wfId = wfId, status = MonitorUi.Status.Running))
        resume()
    }

    private fun begin(profile: ServerProfile, first: MonitorUi) {
        leave()
        this.profile = profile
        settings = profile.turnSettings(deviceId)
        _ui.value = first
    }

    /** The page is in view again: pick the same workflow back up. Never starts one a second time. */
    fun resume() {
        val profile = profile ?: return
        val id = _ui.value.wfId ?: return
        if (job?.isActive == true) return
        job = viewModelScope.launch { follow(profile, id) }
    }

    /** Stop watching. */
    fun leave() { job?.cancel(); job = null }

    private suspend fun follow(profile: ServerProfile, id: String) {
        if (_ui.value.spec == null) viewModelScope.launch { readSpec(profile, id) }
        try {
            link.connection(profile).lines(Workflows.tail(settings, id)).collect { line -> Workflows.ledger(line)?.let(::take) }
            // The stream ends when the workflow does; one more read, in case the last write landed after the last line.
            val last = Workflows.ledger(link.run(profile, Workflows.status(settings, id)))
            if (last != null) take(last) else if (_ui.value.ledger?.isRunning != false) poll(profile, id)
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            Log.w(TAG, "the workflow's stream dropped", t)
            _ui.update { it.copy(status = MonitorUi.Status.Reconnecting) }
            poll(profile, id)
        }
    }

    /**
     * The stream is gone and the workflow may still be running: ask until it is over, or the page is left —
     * or until the computer has said three times over that it has no such workflow (a notification naming one
     * long gone, or a name made up by something else that opened the app). Three: one just started may not
     * have written its record yet. Then it is said, and the asking stops; it does not go on every three seconds.
     */
    private suspend fun poll(profile: ServerProfile, id: String) {
        var missing = 0
        while (true) {
            try {
                val answer = link.result(profile, Workflows.status(settings, id))
                val ledger = Workflows.ledger(answer.stdout)
                if (ledger != null) {
                    missing = 0
                    take(ledger)
                    _ui.update { it.copy(error = null) }
                    if (ledger.isOver) return
                } else if (Workflows.isMissing(answer) && ++missing >= 3) {
                    _ui.update { it.copy(status = MonitorUi.Status.Error, error = "This workflow isn't on the computer.") }
                    return
                }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                _ui.update { it.copy(status = MonitorUi.Status.Reconnecting) }
            }
            delay(3_000)
        }
    }

    private fun take(ledger: WorkflowLedger) = _ui.update {
        it.copy(ledger = ledger, finished = it.finished || ledger.isOver, status = when (ledger.status) {
            "done" -> MonitorUi.Status.Done
            "failed" -> MonitorUi.Status.Failed
            else -> MonitorUi.Status.Running
        })
    }

    private suspend fun readSpec(profile: ServerProfile, id: String) {
        val spec = try {
            Workflows.specOf(link.run(profile, Workflows.spec(settings, id)))
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            null
        }
        // Until it is read the report is simply shown unfolded and without buttons.
        if (spec != null && _ui.value.wfId == id) _ui.update { it.copy(spec = spec) }
    }

    /** The spec this run was started from, read now: what "Run again" opens the editor with. */
    fun spec(onRead: (WorkflowSpec) -> Unit) {
        val profile = profile ?: return
        val id = _ui.value.wfId ?: return
        _ui.value.spec?.let { return onRead(it) }
        viewModelScope.launch { readSpec(profile, id); _ui.value.spec?.let(onRead) }
    }

    /** A report button was pressed: run its command on the computer and say what came of it. */
    fun runAction(command: String, done: String) {
        val profile = profile ?: return
        viewModelScope.launch {
            try {
                val out = Workflows.adhocResult(link.run(profile, Workflows.adhoc(command)))
                val line = app.pervio.core.workflow.ActionCommand.feedbackLine(out, done)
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

    override fun onCleared() = leave()

    private companion object {
        const val TAG = "PervioWorkflow"
    }
}

/** Publications a schedule prints into, by the schedule's id — used where a page must say "this one prints a home card". */
internal fun List<ArchivePublication>.bySchedule(): Map<String, ArchivePublication> =
    mapNotNull { p -> p.scheduleId?.takeIf { it.isNotEmpty() }?.let { it to p } }.toMap()

/**
 * One workflow command, with its refusal: the computer's scripts end badly
 * and say why on their second output, and that — not an empty answer read as
 * "nothing there" — is what the page is told.
 */
internal suspend fun app.pervio.net.ComputerLink.asked(profile: ServerProfile, command: String): String {
    val r = result(profile, command)
    if (r.exitStatus != null && r.exitStatus != 0) throw WorkflowRefused(r.stderr.ifBlank { r.stdout })
    return r.stdout
}
