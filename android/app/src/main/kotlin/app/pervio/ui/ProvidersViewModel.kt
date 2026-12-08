package app.pervio.ui

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.pervio.PervioApp
import app.pervio.core.chat.ChatCommands
import app.pervio.core.chat.ChatDecoding
import app.pervio.core.chat.CursorLoginFlow
import app.pervio.core.chat.CursorLoginState
import app.pervio.core.chat.Engines
import app.pervio.core.chat.ProviderRefused
import app.pervio.core.chat.Providers
import app.pervio.core.chat.TurnSettings
import app.pervio.data.DeviceId
import app.pervio.data.ServerProfile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What a page about a computer's providers and sign-ins shows besides the lists themselves. */
data class ProvidersUi(
    val engines: Engines? = null,
    /** Something is being written to the computer, or read from it. */
    val busy: Boolean = false,
    /** Under the list: why the last thing asked of the computer did not happen. */
    val note: String? = null,
    /** In the form: why the provider was not saved, in the computer's own words when it gave any. */
    val formError: String? = null,
    /** Claude's token: the last write's outcome (true saved, false cleared), or why it failed. */
    val claudeNote: Outcome? = null,
    val cursorNote: Outcome? = null,
    /** Cursor's sign-in under way: waiting on the person in the browser. */
    val cursorLoginBusy: Boolean = false,
    val cursorLoginError: String? = null,
) {
    data class Outcome(val onFile: Boolean?, val error: String? = null)
}

/**
 * A computer's third-party providers and the two sign-ins a login over SSH
 * needs (Claude's token, Cursor's key or file login). Everything typed here
 * goes to the computer in one command and is kept nowhere on the phone: the
 * field it was typed in is cleared when the page is.
 */
class ProvidersViewModel(app: Application) : AndroidViewModel(app) {
    private val link = (app as PervioApp).link
    private val store = (app as PervioApp).engines
    private val deviceId = DeviceId.get(app)

    private var profile: ServerProfile? = null
    private var loginJob: Job? = null
    private val _ui = MutableStateFlow(ProvidersUi())
    val ui: StateFlow<ProvidersUi> = _ui

    private val settings: TurnSettings? get() = profile?.turnSettings(deviceId)

    /** Look at [profile]'s computer: what is known of it is shown at once, and asked again when the vendor table is not there yet. */
    fun bind(profile: ServerProfile) {
        if (this.profile?.id != profile.id) { loginJob?.cancel(); _ui.value = ProvidersUi() }
        this.profile = profile
        _ui.update { it.copy(engines = store.of(profile.id)) }
        if (store.of(profile.id)?.presets.isNullOrEmpty()) refreshRoster()
    }

    private fun show() = _ui.update { it.copy(engines = profile?.let { p -> store.of(p.id) }) }

    /** Ask the computer again what it has. */
    fun refreshRoster() {
        val profile = profile ?: return
        val s = settings ?: return
        viewModelScope.launch {
            try {
                store.take(profile.id, ChatDecoding.engines(link.run(profile, ChatCommands.engines(s))))
                show()
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                Log.w(TAG, "could not ask what the computer has", t)
            }
        }
    }

    /** One verb that answers with the roster. [say] is where a failure is said; nothing of the command is ever logged — it may carry a key. */
    private fun rosterVerb(verb: String, command: (TurnSettings) -> String, fallback: String, inForm: Boolean = false, then: () -> Unit = {}) {
        val profile = profile ?: return
        val s = settings ?: return
        if (_ui.value.busy) return
        _ui.update { it.copy(busy = true, note = null, formError = null) }
        viewModelScope.launch {
            val why = try {
                store.setProviders(profile.id, Providers.roster(link.run(profile, command(s)), verb))
                null
            } catch (c: CancellationException) {
                throw c
            } catch (e: ProviderRefused) {
                e.why
            } catch (t: Throwable) {
                Log.w(TAG, "the provider's $verb did not go through: ${t.javaClass.simpleName}")
                fallback
            }
            _ui.update { it.copy(busy = false, engines = store.of(profile.id), note = if (inForm) null else why, formError = if (inForm) why else null) }
            if (why == null) then()
        }
    }

    /** Add a provider, or change one of ours; [onSaved] runs only once the computer has it. */
    fun save(payload: String, onSaved: () -> Unit) = rosterVerb("add", { Providers.add(it, payload) }, "Could not save it to the computer.", inForm = true, then = onSaved)

    fun refresh(name: String) = rosterVerb("refresh", { Providers.refresh(it, name) }, "The vendor did not answer.")

    fun remove(name: String) = rosterVerb("remove", { Providers.remove(it, name) }, "Could not remove it.")

    fun clearFormError() = _ui.update { it.copy(formError = null) }

    private fun credential(verb: String, field: String, command: (TurnSettings) -> String, done: (ProvidersUi, ProvidersUi.Outcome) -> ProvidersUi) {
        val profile = profile ?: return
        val s = settings ?: return
        if (_ui.value.busy) return
        _ui.update { it.copy(busy = true) }
        viewModelScope.launch {
            val outcome = try {
                ProvidersUi.Outcome(Providers.credentialOnFile(link.run(profile, command(s)), verb, field))
            } catch (c: CancellationException) {
                throw c
            } catch (e: ProviderRefused) {
                ProvidersUi.Outcome(null, e.why)
            } catch (t: Throwable) {
                Log.w(TAG, "the $verb write did not go through: ${t.javaClass.simpleName}")
                ProvidersUi.Outcome(null, "")
            }
            _ui.update { done(it.copy(busy = false), outcome) }
            // Whether a key is on the computer, and Cursor's models now that it can be asked, follow from the next answer.
            if (outcome.error == null) refreshRoster()
        }
    }

    /** The output of `claude setup-token`, for the computer's credentials file; empty clears it. */
    fun sendClaudeToken(token: String) = credential("claude-token", "claudeToken", { Providers.claudeToken(it, token.trim()) }) { ui, o -> ui.copy(claudeNote = o) }

    /** A Cursor API key for the same file; empty clears it. */
    fun sendCursorKey(key: String) = credential("cursor-key", "cursorKey", { Providers.cursorKey(it, key.trim()) }) { ui, o -> ui.copy(cursorNote = o) }

    /** Sign Cursor's agent in on the computer: [open] is handed the link to open in the browser; the page then waits for the person. */
    fun cursorLogin(open: (String) -> Unit) {
        val profile = profile ?: return
        val s = settings ?: return
        if (_ui.value.cursorLoginBusy) return
        _ui.update { it.copy(cursorLoginBusy = true, cursorLoginError = null) }
        loginJob = viewModelScope.launch {
            val end = CursorLoginFlow.run(run = { action -> link.run(profile, Providers.cursorLogin(s, action)) }, open = open)
            _ui.update { it.copy(cursorLoginBusy = false, cursorLoginError = if (end.phase == CursorLoginState.Phase.Done) null else end.error.ifEmpty { "…" }) }
            if (end.phase == CursorLoginState.Phase.Done) refreshRoster()
        }
    }

    private companion object { const val TAG = "Pervio" }
}
