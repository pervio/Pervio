package app.pervio.data

import app.pervio.core.chat.ModelMenu
import app.pervio.core.chat.TurnSettings
import app.pervio.core.sessions.AgentBackend
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.util.UUID

@Serializable
enum class AuthKind {
    @SerialName("privateKey") PrivateKey,
    @SerialName("password") Password,
}

/** Whose key or password opens one machine on the way. */
@Serializable
enum class HopAuth {
    /** The computer's own: one key opens every machine on the way, the usual set-up. */
    @SerialName("profile") Profile,
    /** A private key of this machine's own, kept in SecretStore. */
    @SerialName("privateKey") PrivateKey,
    /** A password of this machine's own, kept in SecretStore. */
    @SerialName("password") Password,
}

/**
 * One machine on the way to a computer. It is passed THROUGH: it has an
 * address and a login and nothing else — the folder, the agent and the rest
 * belong to the computer at the end. It must show its own pinned key like any
 * other machine: a way in is only as trustworthy as its least-known step.
 *
 * A key or password of its own is never kept here (this is written to plain
 * storage): [auth] only says where to look, and the secret is in SecretStore
 * under [ServerProfile.hopSecretKey].
 */
@Serializable
data class JumpHop(
    /** Stays the same for good: the row's identity, and half of where its secret is kept. */
    val id: String = UUID.randomUUID().toString(),
    val host: String = "",
    val port: Int = 22,
    /** Empty is the computer's own username. */
    val username: String = "",
    val pinnedHostKey: String = "",
    val auth: HopAuth = HopAuth.Profile,
) {
    val endpoint: String get() = "${host.trim()}:$port"
    val isPinned: Boolean get() = pinnedHostKey.isNotBlank()
    val hasOwnCredential: Boolean get() = auth != HopAuth.Profile

    /** How this machine is logged in to, given how the computer is. */
    fun authKind(under: AuthKind): AuthKind = when (auth) {
        HopAuth.Profile -> under
        HopAuth.PrivateKey -> AuthKind.PrivateKey
        HopAuth.Password -> AuthKind.Password
    }
}

/**
 * One computer the phone knows: where it is, who to log in as, the host key it
 * must show, and how the person likes turns run there. The secret (key or
 * password) is not here — it lives in SecretStore under [id].
 */
@Serializable
data class ServerProfile(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "My Server",
    val host: String = "",
    val port: Int = 22,
    val username: String = "",
    val projectDir: String = "~",
    val authKind: AuthKind = AuthKind.PrivateKey,
    val pinnedHostKey: String = "",
    val launcherDir: String = "~/.pervio/bin",
    /** The agent a new conversation starts with. */
    val backend: AgentBackend = AgentBackend.Claude,
    /** Claude Code's permission tier: auto, default (ask), acceptEdits, plan, bypassPermissions. */
    val permissionMode: String = "auto",
    /**
     * Run mode: a turn goes on after the phone leaves. Kept per computer, not per conversation.
     * Run is what a conversation starts in, as in the iOS app (its ServerProfile.runMode, true since
     * 2026-08-22); this said Chat until 2026-11-30, which nobody had decided. Computers saved before that:
     * see ProfileStore.
     */
    val runMode: Boolean = true,
    /** Codex's own permission axis. */
    val codexSandbox: String = "danger-full-access",
    /** Who settles what reaches beyond Codex's sandbox: "auto" (its own reviewer) or "user" (this phone). */
    val codexReviewer: String = "auto",
    /** Codex's speed tier for this computer's conversations; empty follows the computer's own config. */
    val codexServiceTier: String = "",
    /** Claude Code's model (empty is the account's default) and reasoning level (empty is the session's). */
    val model: String = ModelMenu.RECOMMENDED,
    val effort: String = "",
    /** Codex's model (empty is its config's) and reasoning level (empty is the model's own default). */
    val codexModel: String = "",
    val codexEffort: String = "",
    /** Cursor's model; empty lets Cursor pick. Its reasoning level is part of the model's name. */
    val cursorModel: String = "",
    /** Antigravity's model (an id from `agy models`); empty is its own default. Its reasoning level is part of the id. */
    val antigravityModel: String = "",
    /**
     * Antigravity's effort when NO model is picked (agy then runs its default model at it: low | medium | high |
     * xhigh | max; empty is its own). With a model picked the effort is part of the model's id and this is not sent.
     */
    val antigravityEffort: String = "",
    /** The machines passed through on the way, the first one dialed first. Empty connects straight to the computer. */
    val route: List<JumpHop> = emptyList(),
    /** A third-party provider from the computer's own list, by name; empty is the agent's own account. Claude Code and Codex only. */
    val provider: String = "",
) {
    /** The machines that are really dialed: a row with no address is one not filled in yet (and is refused at save, not skipped in silence). */
    val routeHops: List<JumpHop> get() = route.filter { it.host.isNotBlank() }.map { it.copy(host = it.host.trim()) }

    /** Where one hop's own key or password is kept. An id never holds a "/", so this can never be another computer's own entry. */
    fun hopSecretKey(hop: JumpHop): String = "$id/hop/${hop.id}"

    val endpoint: String get() = "$host:$port"

    /**
     * What the phone is shown of this computer: its folder is the fence ("~"
     * shows everything, "~/a" only a and below). Two entries for one computer
     * are two windows onto it. Empty reads as home.
     */
    val scopeDir: String get() = projectDir.trim().ifEmpty { "~" }

    /**
     * Two saved entries for ONE account on ONE machine, reached the same way
     * (the "~" entry and the "~/a" entry of a computer). Such a twin is not
     * another computer: what it can see, this one can see, and carrying its
     * files through the phone would only copy a disk onto itself. Addresses
     * are compared as written — one machine saved once by its LAN address and
     * once by its VPN name still counts as two.
     */
    fun reachesSameMachine(other: ServerProfile): Boolean {
        fun key(host: String, port: Int, user: String) = host.trim().lowercase() + ":$port:" + user.trim()
        fun path(p: ServerProfile) = p.routeHops.map { key(it.host, it.port, it.username) } + key(p.host, p.port, p.username)
        return path(this) == path(other)
    }

    /** The model a turn by [agent] is run on. Each agent has its own: a Claude model means nothing to Codex. */
    fun modelFor(agent: AgentBackend): String = when (agent) {
        AgentBackend.Claude -> model
        AgentBackend.Codex -> codexModel
        AgentBackend.Cursor -> cursorModel
        AgentBackend.Antigravity -> antigravityModel
    }

    fun effortFor(agent: AgentBackend): String = when (agent) {
        AgentBackend.Claude -> effort
        AgentBackend.Codex -> codexEffort
        AgentBackend.Cursor -> ""
        AgentBackend.Antigravity -> if (antigravityModel.isBlank()) antigravityEffort else ""
    }
    val isComplete: Boolean get() = host.isNotBlank() && username.isNotBlank() && pinnedHostKey.isNotBlank()

    /** How a turn is run from this entry, by [agent], on behalf of this phone. */
    fun turnSettings(deviceId: String, agent: AgentBackend = backend) = TurnSettings(
        launcherDir = launcherDir,
        projectDir = projectDir,
        backend = agent,
        permissionMode = permissionMode,
        model = modelFor(agent),
        effort = effortFor(agent),
        codexSandbox = codexSandbox,
        codexReviewer = codexReviewer,
        codexServiceTier = codexServiceTier,
        // Cursor and Antigravity only speak to their own account: a provider chosen for another agent is not sent with their turns.
        provider = if (agent == AgentBackend.Claude || agent == AgentBackend.Codex) provider else "",
        deviceId = deviceId,
        origin = id,
    )
}
