package app.pervio.ui

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.pervio.core.LocalNetwork
import app.pervio.core.ssh.HostKeyLine
import app.pervio.core.ssh.Ssh
import app.pervio.core.ssh.SshAuthException
import app.pervio.core.ssh.SshConnectException
import app.pervio.core.ssh.SshCredential
import app.pervio.core.ssh.SshEndpoint
import app.pervio.data.AuthKind
import app.pervio.data.HopAuth
import app.pervio.data.JumpHop
import app.pervio.data.ProfileStore
import app.pervio.data.SecretStore
import app.pervio.data.ServerProfile
import app.pervio.net.endpoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.InetAddress

/**
 * One machine on the way, as the form holds it. What is typed for its own key
 * or password stays here and in SecretStore: it is never part of the saved
 * computer, which is written to plain storage.
 */
data class HopForm(
    val id: String = java.util.UUID.randomUUID().toString(),
    val host: String = "",
    val port: String = "22",
    val username: String = "",
    val pinnedHostKey: String = "",
    val auth: HopAuth = HopAuth.Profile,
    /** Typed now; empty keeps what is stored, when something is. */
    val secret: String = "",
    /** A key or password is already stored for this hop, for the sign-in method it has now. */
    val saved: Boolean = false,
    /** The key this machine showed, waiting for the person to say it is theirs. */
    val probed: String = "",
    val probing: Boolean = false,
    val probeProblem: ProbeProblem? = null,
    /** The row is opened out to its fields. */
    val open: Boolean = true,
) {
    enum class ProbeProblem { NeedsSecret, Unreachable }

    val portNumber: Int get() = port.trim().toIntOrNull()?.takeIf { it in 1..65535 } ?: 22
    val endpoint: String get() = "${host.trim()}:$portNumber"
    val isPinned: Boolean get() = pinnedHostKey.isNotBlank()
    val hasOwnCredential: Boolean get() = auth != HopAuth.Profile
    val fingerprint: String get() = HostKeyLine.fingerprint(probed) ?: probed

    fun toHop() = JumpHop(id, host.trim(), portNumber, username.trim(), pinnedHostKey, auth)
}

data class AddComputerUi(
    val name: String = "",
    val host: String = "",
    val port: String = "22",
    val username: String = "",
    val projectDir: String = "~",
    val authKind: AuthKind = AuthKind.PrivateKey,
    val secret: String = "",
    val step: Step = Step.Editing,
    val problem: Problem? = null,
    /** The host key the computer showed, waiting for the person to say it is theirs. */
    val hostKey: String = "",
    val saved: Boolean = false,
    /** A saved computer being changed, not a new one being added. Its key or password is kept unless another is typed. */
    val editing: Boolean = false,
    /** The machines passed through on the way, the first dialed first. Empty connects straight to the computer. */
    val route: List<HopForm> = emptyList(),
    /** Which machine a failed login was refused or lost at, when it was one on the way ("host:port"). */
    val problemAt: String = "",
) {
    enum class Step { Editing, NeedsLocalNetwork, Checking, Confirm, LoggingIn }
    enum class Problem { Missing, Unreachable, Login, BadKey, Other, RouteBlank, RouteNoCredential, RouteSharedPassword, RouteUnpinned }

    /** Every row has an address: a blank row is not a hop, and saving one would show a way in longer than the one that is used. */
    val routeIsWellFormed: Boolean get() = route.all { it.host.isNotBlank() }

    /** Every hop that is to use a key or password of its own has one: typed now, or stored before for the same sign-in method. */
    val routeCredentialsFilled: Boolean get() = route.all { !it.hasOwnCredential || it.secret.isNotEmpty() || it.saved }

    /** A hop on "same as the server" while the computer is logged in to with a password: that hop would be handed the computer's password. */
    val routeSharesThePassword: Boolean get() = authKind == AuthKind.Password && route.any { it.auth == HopAuth.Profile }

    /**
     * The first hop before [index] that has an address and no pinned key, if
     * any. A key fetched for hop [index] travels through it, and a key handed
     * over by a machine that is not known proves nothing about the one it is
     * said to come from.
     */
    fun firstUnpinnedAbove(index: Int): Int? = route.take(index).indexOfFirst { it.host.isNotBlank() && !it.isPinned }.takeIf { it >= 0 }

    /** What stands in the way of using the route as it is written, said before anything is dialed. */
    val routeProblem: Problem? get() = when {
        route.isEmpty() -> null
        !routeIsWellFormed -> Problem.RouteBlank
        routeSharesThePassword -> Problem.RouteSharedPassword
        !routeCredentialsFilled -> Problem.RouteNoCredential
        route.any { !it.isPinned } -> Problem.RouteUnpinned
        else -> null
    }

    /**
     * The form after the person changed something in it. What was wrong is no
     * longer said once they have changed a field — but only then: a keyboard
     * may report a field's text again after the fact (a word it was still
     * composing, a focus that moved), unchanged, and that must not take down a
     * message that has only just appeared.
     */
    fun edited(change: (AddComputerUi) -> AddComputerUi): AddComputerUi {
        val next = change(this)
        return if (next == this) this else next.copy(problem = null, problemAt = "")
    }

    val fingerprint: String get() = HostKeyLine.fingerprint(hostKey) ?: ""
    val portNumber: Int get() = port.trim().toIntOrNull()?.takeIf { it in 1..65535 } ?: 22
}

private const val TAG = "Pervio"

/**
 * Adding a computer, in the order that keeps the person safe: the computer's
 * host key is fetched without logging in and shown as a fingerprint; only once
 * the person says it is theirs is it pinned and the login tried; only a login
 * that worked is saved.
 */
class AddComputerViewModel(app: Application) : AndroidViewModel(app) {
    private val profiles = ProfileStore(app)
    private val secrets = SecretStore(app)

    private val _ui = MutableStateFlow(AddComputerUi())
    val ui: StateFlow<AddComputerUi> = _ui

    /** The computer being edited, as it was saved; null while adding. */
    private var original: ServerProfile? = null

    fun begin() { original = null; _ui.value = AddComputerUi() }

    /**
     * Change a saved computer. Its stored key or password is never read back
     * into the field (it cannot then be read off the screen): the field is
     * empty, and what is stored is used unless something is typed over it.
     */
    fun beginEdit(profile: ServerProfile) {
        original = profile
        _ui.value = AddComputerUi(name = profile.name, host = profile.host, port = profile.port.toString(), username = profile.username,
            projectDir = profile.projectDir, authKind = profile.authKind, editing = true,
            // A hop's own key or password is not read back either: the row only says that one is stored.
            route = profile.route.map { hop ->
                HopForm(hop.id, hop.host, hop.port.toString(), hop.username, hop.pinnedHostKey, hop.auth,
                    saved = hop.hasOwnCredential && secrets.get(profile.hopSecretKey(hop)) != null, open = false)
            })
    }

    // ---- the machines on the way

    private fun hop(id: String, change: (HopForm) -> HopForm) = _ui.update { form ->
        form.edited { f -> f.copy(route = f.route.map { if (it.id == id) change(it) else it }) }
    }

    /** One more machine to pass through, after the ones there. Under a password login a hop never rides the computer's own. */
    fun addHop() = _ui.update { it.edited { f -> f.copy(route = f.route + HopForm(auth = if (f.authKind == AuthKind.Password) HopAuth.Password else HopAuth.Profile)) } }

    fun removeHop(id: String) = _ui.update { it.edited { f -> f.copy(route = f.route.filter { h -> h.id != id }) } }

    /** Swap a hop with the one before it ([up]) or after: on a route the order is the meaning. */
    fun moveHop(id: String, up: Boolean) = _ui.update { form ->
        form.edited { f ->
            val i = f.route.indexOfFirst { it.id == id }
            val j = if (up) i - 1 else i + 1
            if (i < 0 || j !in f.route.indices) f else f.copy(route = f.route.toMutableList().apply { val a = this[i]; this[i] = this[j]; this[j] = a })
        }
    }

    /** A field of one hop. A sign-in method changed drops what was typed for the other one, and what is stored no longer counts. */
    fun editHop(id: String, change: (HopForm) -> HopForm) = hop(id) { before ->
        val after = change(before)
        if (after.auth != before.auth) after.copy(secret = "", saved = original?.route?.firstOrNull { it.id == id }?.let { was ->
            was.auth == after.auth && was.hasOwnCredential && secrets.get(original!!.hopSecretKey(was)) != null } == true)
        else after
    }

    /** The key or password hop [h] is logged in to with while the form is being filled: typed, else stored for the same method. */
    private fun hopSecret(form: AddComputerUi, h: HopForm): String? = when {
        !h.hasOwnCredential -> secretFor(form)
        h.secret.isNotEmpty() -> if (h.auth == HopAuth.PrivateKey) h.secret.trim() + "\n" else h.secret
        h.saved -> original?.let { was -> was.route.firstOrNull { it.id == h.id }?.let { secrets.get(was.hopSecretKey(it)) } }
        else -> null
    }

    /** The first [count] hops as the transport wants them, or null when one of them cannot be used as written. */
    private fun routeEndpoints(form: AddComputerUi, count: Int = form.route.size): List<SshEndpoint>? {
        val out = ArrayList<SshEndpoint>()
        for (h in form.route.take(count)) {
            if (h.host.isBlank() || !h.isPinned) return null
            if (h.auth == HopAuth.Profile && form.authKind == AuthKind.Password) return null
            val own = hopSecret(form, h) ?: return null
            val kind = h.toHop().authKind(form.authKind)
            out += SshEndpoint(h.host.trim(), h.portNumber, h.username.trim().ifEmpty { form.username.trim() },
                if (kind == AuthKind.PrivateKey) SshCredential.PrivateKey(own) else SshCredential.Password(own), h.pinnedHostKey)
        }
        return out
    }

    /**
     * Read the key one hop shows, to be looked at before it is trusted. It is
     * reached THROUGH the hops before it, each already pinned and logged in to
     * on the way; the hop itself is not logged in to.
     */
    fun fetchHopKey(id: String) {
        val form = _ui.value
        val index = form.route.indexOfFirst { it.id == id }
        val h = form.route.getOrNull(index) ?: return
        if (h.host.isBlank() || form.firstUnpinnedAbove(index) != null || form.route.any { it.probing }) return
        val above = routeEndpoints(form, index) ?: run { hop(id) { it.copy(probeProblem = HopForm.ProbeProblem.NeedsSecret, probed = "") }; return }
        hop(id) { it.copy(probing = true, probeProblem = null, probed = "") }
        viewModelScope.launch {
            val shown = withContext(Dispatchers.IO) {
                try {
                    Ssh.fetchHostKey(h.host.trim(), h.portNumber, above)
                } catch (t: Throwable) {
                    Log.w(TAG, "could not read the hop's host key", t)
                    null
                }
            }
            _ui.update { f -> f.copy(route = f.route.map { if (it.id == id) it.copy(probing = false, probed = shown.orEmpty(), probeProblem = if (shown == null) HopForm.ProbeProblem.Unreachable else null) else it }) }
        }
    }

    /** The person says the key shown is that machine's: it is pinned for this hop. */
    fun trustHop(id: String) = hop(id) { if (it.probed.isBlank()) it else it.copy(pinnedHostKey = it.probed, probed = "") }

    /** The key or password a login is tried with: the one typed, else — for the same sign-in method — the one stored. */
    private fun secretFor(form: AddComputerUi): String? {
        if (form.secret.isNotBlank()) return if (form.authKind == AuthKind.PrivateKey) form.secret.trim() + "\n" else form.secret
        val was = original ?: return null
        return if (was.authKind == form.authKind) secrets.get(was.id) else null
    }

    fun edit(change: (AddComputerUi) -> AddComputerUi) = _ui.update { it.edited(change) }

    /** Reach the computer and read the key it shows. */
    fun check() {
        val form = _ui.value
        if (form.host.isBlank() || form.username.isBlank() || secretFor(form) == null) {
            _ui.update { it.copy(problem = AddComputerUi.Problem.Missing) }
            return
        }
        // A route that cannot work as written is said so here, before anything is dialed.
        form.routeProblem?.let { why -> _ui.update { it.copy(problem = why) }; return }
        val route = routeEndpoints(form) ?: run { _ui.update { it.copy(problem = AddComputerUi.Problem.RouteNoCredential) }; return }
        val host = form.host.trim()
        val was = original
        // Only its name or its folder changed: nothing about reaching it or
        // logging in did, so there is nothing to check and nothing to confirm.
        if (was != null && host == was.host && form.portNumber == was.port && form.username.trim() == was.username &&
            form.authKind == was.authKind && form.secret.isBlank() && form.route.map { it.toHop() } == was.route && form.route.all { it.secret.isEmpty() }) {
            save(was.copy(name = form.name.trim().ifEmpty { host }, projectDir = form.projectDir.trim().ifEmpty { "~" }), secret = null, form)
            return
        }
        _ui.update { it.copy(step = AddComputerUi.Step.Checking, problem = null) }
        viewModelScope.launch {
            _ui.value = withContext(Dispatchers.IO) {
                // Without the permission a connection to a local address hangs
                // until it times out: ask first.
                val local = LocalNetwork.isLocalName(host) || runCatching { InetAddress.getAllByName(host).any(LocalNetwork::isLocal) }.getOrDefault(false)
                if (local && !LocalNetworkAccess.granted(getApplication())) return@withContext form.copy(step = AddComputerUi.Step.NeedsLocalNetwork)
                try {
                    // Through the route when there is one: its hops are pinned and logged in to on the way.
                    val shown = Ssh.fetchHostKey(host, form.portNumber, route)
                    // The same computer as before (its key is the one already trusted):
                    // the person has answered this question once and is not asked again.
                    if (was != null && shown == was.pinnedHostKey) form.copy(step = AddComputerUi.Step.LoggingIn, hostKey = shown, problem = null)
                    else form.copy(step = AddComputerUi.Step.Confirm, hostKey = shown, problem = null)
                } catch (t: Throwable) {
                    Log.w(TAG, "could not read the host key", t)
                    form.copy(step = AddComputerUi.Step.Editing, problem = if (t is SshAuthException) AddComputerUi.Problem.Login else AddComputerUi.Problem.Unreachable,
                        problemAt = at(t, form))
                }
            }
            if (_ui.value.step == AddComputerUi.Step.LoggingIn) logIn()
        }
    }

    fun backToForm() = _ui.update { it.copy(step = AddComputerUi.Step.Editing, hostKey = "") }

    /** The person says the key is their computer's: pin it, log in, and keep the computer if that worked. */
    fun trust() {
        val form = _ui.value
        if (form.step != AddComputerUi.Step.Confirm || form.hostKey.isBlank()) return
        _ui.update { it.copy(step = AddComputerUi.Step.LoggingIn, problem = null) }
        logIn()
    }

    /** Log in with the key that was shown and (now) trusted; keep the computer only if that worked. */
    private fun logIn() {
        val form = _ui.value
        if (form.hostKey.isBlank()) return
        val name = form.name.trim().ifEmpty { form.host.trim() }
        val dir = form.projectDir.trim().ifEmpty { "~" }
        // An edited computer keeps its id and every setting made on it (its
        // agent, its models, Chat or Run): only where it is and how to log in change.
        val hops = form.route.map { it.toHop() }
        val profile = original?.copy(name = name, host = form.host.trim(), port = form.portNumber, username = form.username.trim(),
            projectDir = dir, authKind = form.authKind, pinnedHostKey = form.hostKey, route = hops)
            ?: ServerProfile(name = name, host = form.host.trim(), port = form.portNumber, username = form.username.trim(),
                projectDir = dir, authKind = form.authKind, pinnedHostKey = form.hostKey, route = hops)
        // A pasted key often arrives without its last newline, which the parser wants.
        val secret = secretFor(form) ?: return
        val route = routeEndpoints(form) ?: return
        viewModelScope.launch {
            var where = ""
            val problem = withContext(Dispatchers.IO) {
                try {
                    Ssh.connect(profile.endpoint(secret), route).close()
                    null
                } catch (e: SshAuthException) {
                    Log.w(TAG, "login refused", e)
                    where = at(e, form)
                    if (form.authKind == AuthKind.PrivateKey && where.isEmpty() && looksUnreadable(e)) AddComputerUi.Problem.BadKey else AddComputerUi.Problem.Login
                } catch (e: SshConnectException) {
                    Log.w(TAG, "cannot connect", e)
                    where = at(e, form)
                    AddComputerUi.Problem.Unreachable
                } catch (t: Throwable) {
                    Log.w(TAG, "could not log in", t)
                    where = at(t, form)
                    AddComputerUi.Problem.Other
                }
            }
            if (problem != null) {
                _ui.update { it.copy(step = AddComputerUi.Step.Editing, problem = problem, problemAt = where, hostKey = "") }
                return@launch
            }
            save(profile, secret.takeIf { form.secret.isNotBlank() || original == null }, form)
        }
    }

    /**
     * Which machine an error is about, when it is one on the way and not the
     * computer itself: "host:port", as its row names it. Empty for the
     * computer at the end (and for a form with no route, where there is only one machine).
     */
    private fun at(t: Throwable, form: AddComputerUi): String {
        if (form.route.isEmpty()) return ""
        val (host, port) = when (t) {
            is SshAuthException -> t.host to t.port
            is SshConnectException -> t.host to t.port
            is app.pervio.core.ssh.HostKeyMismatchException -> t.host to t.port
            else -> return ""
        }
        return form.route.firstOrNull { it.host.trim() == host && it.portNumber == port }?.endpoint.orEmpty()
    }

    /** Keep the computer. [secret] is null when the stored one stands. Each hop's own key or password typed in [form] is kept under that hop. */
    private fun save(profile: ServerProfile, secret: String?, form: AddComputerUi) {
        viewModelScope.launch {
            if (secret != null) secrets.set(profile.id, secret)
            // A hop's own secret: what was typed replaces what was stored; a hop that is gone, or
            // that went back to the computer's own key, takes its stored one with it.
            val before = original
            for (h in form.route) if (h.hasOwnCredential && h.secret.isNotEmpty()) {
                secrets.set(profile.hopSecretKey(h.toHop()), if (h.auth == HopAuth.PrivateKey) h.secret.trim() + "\n" else h.secret)
            }
            for (was in before?.route.orEmpty()) {
                val now = profile.route.firstOrNull { it.id == was.id }
                if (now == null || !now.hasOwnCredential) secrets.remove(before!!.hopSecretKey(was))
            }
            profiles.upsert(profile)
            if (original == null) profiles.homeProfileId = profile.id
            // The connection in use was made with the old settings.
            (getApplication<Application>() as app.pervio.PervioApp).link.drop()
            _ui.update { it.copy(saved = true) }
        }
    }

    private fun looksUnreadable(e: Throwable): Boolean =
        generateSequence(e) { it.cause }.any { c ->
            val said = (c.message ?: "") + c.javaClass.name
            listOf("key file", "KeyFormat", "decod", "parse", "Unknown key", "PEM", "invalid").any { said.contains(it, ignoreCase = true) }
        }
}
