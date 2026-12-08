package app.pervio.ui

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.pervio.PervioApp
import app.pervio.core.chat.Engines
import app.pervio.core.chat.TurnSettings
import app.pervio.core.sessions.AgentBackend
import app.pervio.core.workflow.Market
import app.pervio.core.workflow.MarketItem
import app.pervio.core.workflow.ScheduleFirstIssue
import app.pervio.core.workflow.ServerTemplate
import app.pervio.core.workflow.SubscribeBlock
import app.pervio.core.workflow.SubscriptionState
import app.pervio.core.workflow.WorkflowRefused
import app.pervio.core.workflow.WorkflowSchedule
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
import java.util.Calendar

internal fun Engines.has(agent: AgentBackend): Boolean = when (agent) {
    AgentBackend.Claude -> claude.isNotEmpty()
    AgentBackend.Codex -> codex.isNotEmpty()
    AgentBackend.Cursor -> cursor.isNotEmpty()
    AgentBackend.Antigravity -> antigravity.isNotEmpty()
}

/**
 * The market's view of ONE computer (the iOS app's WorkflowMarketServerState):
 * its schedules — which decide "Subscribed" — and its template library, which
 * is what stands on the shelves. The list page and every page opened from it
 * read this one value, so that subscribing on a workflow's own page greys the
 * key on its row on the way back.
 */
data class MarketUi(
    val computer: String = "",
    val projectDir: String = "",
    val templates: List<ServerTemplate> = emptyList(),
    val schedules: List<WorkflowSchedule> = emptyList(),
    val loading: Boolean = false,
    val loadError: String? = null,
    /** Items with a subscribe, an install or an issue on its way: their keys are off. */
    val busy: Set<String> = emptySet(),
    /** What a key's press did not do, until it is read. */
    val actionError: String? = null,
    val toast: String? = null,
    /** Subscribed from this page, by item id — never by schedule name, which two templates may share. Kept until a read of the computer says the same. */
    val made: Set<String> = emptySet(),
    /** Installed from this page, by file. */
    val installed: Set<String> = emptySet(),
    /** What the computer has, when that is known. Nothing known never blocks. */
    val engines: Engines? = null,
    /** The workflow on the page of its own: one pasted in. */
    val item: MarketItem? = null,
    /** The playbook on the page of its own. */
    val playbook: ServerTemplate? = null,
) {
    private val has: ((AgentBackend) -> Boolean)? get() = engines?.let { e -> { b -> e.has(b) } }
    fun hasAgent(agent: AgentBackend): Boolean = engines?.has(agent) != false

    fun state(item: MarketItem): SubscriptionState = Market.subscriptionState(item, schedules, Market.subscribable(templates), made)
    fun isSubscribed(item: MarketItem): Boolean = state(item) == SubscriptionState.Subscribed
    /** What stands in the way of subscribing, for the word on the key and the sentence under it. */
    fun block(item: MarketItem): SubscribeBlock? = Market.block(state(item), item, has)
    fun isInstalled(item: MarketItem): Boolean = item.templateFile in installed || templates.any { it.file == item.templateFile }
    /** "Subscribed" cannot be judged until the first read has come back, or after it failed: subscribing blind could make a second daily schedule. */
    val unjudged: Boolean get() = loading || loadError != null
}

class MarketViewModel(app: Application) : AndroidViewModel(app) {
    private val link = (app as PervioApp).link
    private val engineStore = (app as PervioApp).engines
    private val deviceId = DeviceId.get(app)
    private var profile: ServerProfile? = null
    private var settings = TurnSettings()
    private var loadJob: Job? = null
    private var toastJob: Job? = null
    /**
     * Counts the subscribes, installs and deletes that reached the computer. A
     * read answers for the moment it ASKED: one that was out while a key was
     * pressed is older than that press, and must not take back what the press did.
     */
    private var mutations = 0
    /** Template files removed from here: kept out of any read that was already on its way, which would otherwise put a deleted row back until the next one. */
    private val removed = HashSet<String>()

    private val _ui = MutableStateFlow(MarketUi())
    val ui: StateFlow<MarketUi> = _ui

    fun show(profile: ServerProfile) {
        this.profile = profile
        settings = profile.turnSettings(deviceId)
        loadJob?.cancel()
        mutations = 0
        _ui.value = MarketUi(computer = profile.name, projectDir = profile.projectDir, engines = engineStore.of(profile.id))
        refresh()
    }

    /** Read the library and the schedules again. One read at a time. */
    fun refresh() {
        val profile = profile ?: return
        if (loadJob?.isActive == true) return
        _ui.update { it.copy(loading = true, engines = engineStore.of(profile.id) ?: it.engines) }
        loadJob = viewModelScope.launch {
            val asked = mutations
            val hidden = removed.toSet()
            try {
                val templates = Workflows.templates(link.asked(profile, Workflows.templatesList(settings))).filter { it.file !in removed }
                val schedules = Workflows.schedules(link.asked(profile, Workflows.scheduleList(settings)))
                // A read that overlapped nothing IS the truth: what this page remembered doing is in it.
                val whole = mutations == asked
                _ui.update { it.copy(templates = templates, schedules = schedules, loading = false, loadError = null,
                    made = if (whole) emptySet() else it.made, installed = if (whole) emptySet() else it.installed) }
                // What was already being hidden when this read set out has been read past; a removal made since is still to come.
                if (whole) removed -= hidden
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                Log.w(TAG, "could not read the market", t)
                _ui.update { it.copy(loading = false, loadError = words(t, "Couldn't load your templates.")) }
            }
        }
    }

    /** [profile]'s workflow templates, for a sheet that offers them to be revised; null when they could not be read. Playbooks are no workflows and are left out. */
    suspend fun workflowTemplates(profile: ServerProfile): List<ServerTemplate>? = try {
        Workflows.templates(link.asked(profile, Workflows.templatesList(profile.turnSettings(deviceId)))).filter { !it.isPlaybook }
    } catch (c: CancellationException) {
        throw c
    } catch (t: Throwable) {
        Log.w(TAG, "could not read the templates", t)
        null
    }

    fun openItem(item: MarketItem) = _ui.update { it.copy(item = item) }
    fun openPlaybook(t: ServerTemplate) = _ui.update { it.copy(playbook = t) }
    fun dismissError() = _ui.update { it.copy(actionError = null) }

    private fun words(t: Throwable, fallback: String): String = (t as? WorkflowRefused)?.message?.trim()?.takeIf { it.isNotEmpty() } ?: fallback

    private fun say(line: String) {
        toastJob?.cancel()
        _ui.update { it.copy(toast = line) }
        toastJob = viewModelScope.launch { delay(2_400); _ui.update { it.copy(toast = null) } }
    }

    /** One key's work on [item]: its keys are off until it is over; what goes wrong is said as [failed]. */
    private fun act(item: MarketItem, failed: String, work: suspend (ServerProfile) -> String?) {
        val profile = profile ?: return
        if (item.id in _ui.value.busy) return
        _ui.update { it.copy(busy = it.busy + item.id) }
        viewModelScope.launch {
            try {
                work(profile)?.let(::say)
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                Log.w(TAG, failed, t)
                _ui.update { it.copy(actionError = words(t, failed)) }
            } finally {
                _ui.update { it.copy(busy = it.busy - item.id) }
            }
        }
    }

    /**
     * Subscribe in one tap: a daily schedule at the item's own time, and a
     * line saying when the first issue comes — worked out the way the editor's
     * Save works it out. Nothing is run by subscribing. The computer never
     * refuses a second schedule of the same name, so it is asked again, on
     * this very press, whether one is already there.
     */
    fun subscribe(item: MarketItem, firstIssue: (today: Boolean, hhmm: String) -> String, already: String) = act(item, "Couldn't subscribe.") { profile ->
        val spec = Market.specFor(item, profile.projectDir)
        val time = item.subscribeTime
        val fresh = runCatching { Workflows.schedules(link.asked(profile, Workflows.scheduleList(settings))) }.getOrNull()
        if (fresh != null) {
            _ui.update { it.copy(schedules = fresh) }
            if (fresh.any { it.name == item.scheduleName }) return@act already
        }
        Workflows.scheduleId(link.asked(profile, Workflows.scheduleAdd(settings, spec, spec.scheduleName, time)))
        mutations++   // the computer changed: any read that was already out is older than this
        val now = runCatching { ScheduleFirstIssue.clock(link.run(profile, ScheduleFirstIssue.CLOCK_COMMAND)) }.getOrNull()
            ?: Calendar.getInstance().let { it.get(Calendar.HOUR_OF_DAY) to it.get(Calendar.MINUTE) }
        val after = runCatching { Workflows.schedules(link.asked(profile, Workflows.scheduleList(settings))) }.getOrNull()
        _ui.update { it.copy(made = it.made + item.id, schedules = after ?: it.schedules) }
        firstIssue(ScheduleFirstIssue.stillAheadToday(time, now), time)
    }

    /** One issue NOW, of a publication already subscribed to — which is also how an issue whose hour was missed is printed after all. */
    fun runIssueNow(item: MarketItem, printing: String) {
        // The key is only on a subscribed row, so the schedule is there; if a read took it away meanwhile, doing nothing beats firing some other workflow's.
        val schedule = _ui.value.schedules.firstOrNull { it.name == item.scheduleName } ?: return
        act(item, "Couldn't start the issue.") { profile ->
            link.asked(profile, Workflows.scheduleFire(settings, schedule.id))
            printing
        }
    }

    /** Put [item] into the computer's library, as a file of its own. */
    fun install(item: MarketItem, done: String) = act(item, "Couldn't install the template.") { profile ->
        link.asked(profile, Workflows.templateSave(item.templateFile, item.templateJson))
        mutations++
        val after = runCatching { Workflows.templates(link.asked(profile, Workflows.templatesList(settings))) }.getOrNull()
        _ui.update { it.copy(installed = it.installed + item.templateFile, templates = after ?: it.templates) }
        done
    }

    /** Remove one of the person's own template files: the file on the computer is the only copy, so this was asked about first. */
    fun deleteTemplate(t: ServerTemplate) {
        val profile = profile ?: return
        removed += t.file
        viewModelScope.launch {
            try {
                link.asked(profile, Workflows.templateRemove(settings, t.file))
                mutations++
                _ui.update { s -> s.copy(templates = s.templates.filter { it.file != t.file }) }
            } catch (c: CancellationException) {
                throw c
            } catch (e: Throwable) {
                Log.w(TAG, "could not delete the template", e)
                // It is still there: shown again by the next read, with why it could not go.
                removed -= t.file
                _ui.update { it.copy(actionError = words(e, "Couldn't delete the template.")) }
                refresh()
            }
        }
    }

    private companion object { const val TAG = "PervioMarket" }
}
