package app.pervio.core.chat

import app.pervio.core.sessions.AgentBackend
import app.pervio.core.sessions.PervioJson
import app.pervio.core.sessions.SessionService
import app.pervio.core.shq
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import java.util.Base64

/**
 * A project's "group": one PRIMARY conversation and partners (usually another
 * agent) working beside it, in one of three ways.
 *
 *  * `parallel` (brainstorm): everyone takes the same message at once; the
 *    primary then writes up the round — where they disagree first — and that
 *    write-up rides into the partners' next round.
 *  * `watch` (supervise): one message is one TASK. The primary works, the
 *    first partner reviews and ends with a verdict — passed, go on, or "needs
 *    you" — for three rounds at most.
 *  * `duo` (two windows): two conversations side by side, each answering on
 *    its own; the one thing that crosses is a critique the person asks for.
 *
 * The computer owns all of it (`pervio-group`, state in `~/.pervio/groups`):
 * the phone says and watches, so a round finishes whether or not the phone
 * stays awake. What crosses between conversations is each turn's reply text,
 * never a transcript. Mirrors the iOS app's ChatGroup, field for field.
 */
@Serializable
data class ChatGroup(
    val id: String = "",
    val dir: String = "",
    val mode: String = "parallel",
    val autoSynth: Boolean = true,
    val maxRounds: Int = 0,
    val primary: Member = Member(),
    val members: List<Member> = emptyList(),
    val createdAt: Long = 0,
    val round: Round = Round(),
    /** Moves on every change (a round opened, an answer in, the write-up, a private word): the panes look again when it does. */
    val rev: Int? = null,
    val lastSynth: String? = null,
    val watch: Watch? = null,
    val duo: Duo? = null,
) {
    @Serializable
    data class Member(
        /** Empty until its first run has made the conversation. */
        val session: String = "",
        val backend: String = "claude",
        val model: String? = null,
        val effort: String? = null,
        val perm: String? = null,
        val sandbox: String? = null,
        val provider: String? = null,
    ) {
        val agent: AgentBackend get() = when (backend) {
            "codex" -> AgentBackend.Codex; "cursor" -> AgentBackend.Cursor; "antigravity" -> AgentBackend.Antigravity; else -> AgentBackend.Claude
        }

        /** Can it change files? Claude: any mode but plan. Codex: any sandbox but read-only. Nothing said is the agent's own default, which writes. */
        val canWrite: Boolean get() = if (agent == AgentBackend.Codex) (sandbox ?: "workspace-write") != "read-only" else (perm ?: "default") != "plan"
    }

    @Serializable
    data class Round(
        val n: Int = 0,
        /** idle | answering | synthesizing | relaying | done */
        val state: String = "idle",
        val text: String = "",
        val runs: Map<String, String> = emptyMap(),
        val answers: Map<String, String> = emptyMap(),
        val synthRun: String = "",
        val synth: String = "",
        val relayRuns: Map<String, String> = emptyMap(),
    ) {
        val isBusy: Boolean get() = state in setOf("answering", "synthesizing", "relaying")
    }

    @Serializable
    data class WatchRound(val round: Int = 0, val p: String = "", val w: String = "", /** "" | 通过 | 继续 | 需要你 */ val verdict: String = "", val text: String = "")

    @Serializable
    data class WatchDecision(val question: String = "", val answer: String = "")

    @Serializable
    data class WatchTask(
        val n: Int = 0,
        val goal: String = "",
        val round: Int = 0,
        /** working | reviewing | passed | waiting | capped | failed | stopped */
        val state: String = "",
        val rounds: List<WatchRound> = emptyList(),
        /** What the watcher needs the person to decide. */
        val question: String = "",
        val decision: WatchDecision? = null,
        /** The watcher's summary of a task that passed. */
        val summary: String = "",
        val error: String = "",
    ) {
        val isBusy: Boolean get() = state == "working" || state == "reviewing"
    }

    @Serializable
    data class Watch(val task: WatchTask? = null, val history: List<WatchTask>? = null)

    /** Two windows: which is answering now ([live]) and each one's last finished run ([last], what a critique quotes). */
    @Serializable
    data class Duo(val live: Map<String, String> = emptyMap(), val last: Map<String, String> = emptyMap())

    val isWatch: Boolean get() = mode == "watch"
    val isDuo: Boolean get() = mode == "duo"
    val isBrainstorm: Boolean get() = mode == "parallel"
    val task: WatchTask? get() = watch?.task
    val watchActive: Boolean get() = isWatch && task?.isBusy == true
    val duoActive: Boolean get() = isDuo && !duo?.live.isNullOrEmpty()

    /** Something of the group's is going on the computer: the page keeps looking. */
    val isActive: Boolean get() = round.isBusy || watchActive || duoActive

    fun isLive(key: String): Boolean = duo?.live?.containsKey(key) == true
    fun hasReply(key: String): Boolean = duo?.last?.containsKey(key) == true

    /** The members as the computer addresses them: "p", then "m0", "m1"… */
    val keyed: List<Pair<String, Member>> get() = listOf("p" to primary) + members.mapIndexed { i, m -> "m$i" to m }

    /** The members that can change files: two or more of them share one folder. */
    val writers: List<String> get() = keyed.filter { it.second.canWrite }.map { it.first }

    companion object {
        /** Rounds per task under watch, as the computer counts them. */
        const val ROUNDS_CAP = 3
    }
}

/** The computer's side said no, in its own words ("say: this round is still in progress"). */
class GroupRefused(val why: Why, val said: String) : Exception(said) {
    enum class Why { RoundBusy, MemberBusy, NothingToCritique, Other }
}

/** What a turn delivered by the group was, by the header's `from`: the person's own words, or text the GROUP composed (shown folded to one line). */
object GroupVia {
    fun isInjected(via: String?): Boolean = via != null && via != "human"
}

object Groups {
    private fun launcher(s: TurnSettings) = "${s.safeLauncherDir}/pervio-group"
    private fun b64(text: String) = Base64.getEncoder().encodeToString(text.toByteArray(Charsets.UTF_8))

    /** What is sent to make a group in a folder: its mode, its primary, its partners, and the phone its notifications are for. */
    fun createPayload(mode: String, primary: ChatGroup.Member, partners: List<ChatGroup.Member>, device: String, autoSynth: Boolean = true): String {
        fun member(m: ChatGroup.Member) = buildJsonObject {
            put("session", JsonPrimitive(m.session)); put("backend", JsonPrimitive(m.backend))
            m.model?.takeIf { it.isNotEmpty() }?.let { put("model", JsonPrimitive(it)) }
            m.effort?.takeIf { it.isNotEmpty() }?.let { put("effort", JsonPrimitive(it)) }
            m.perm?.takeIf { it.isNotEmpty() }?.let { put("perm", JsonPrimitive(it)) }
            m.sandbox?.takeIf { it.isNotEmpty() }?.let { put("sandbox", JsonPrimitive(it)) }
            m.provider?.takeIf { it.isNotEmpty() }?.let { put("provider", JsonPrimitive(it)) }
        }
        return buildJsonObject {
            put("mode", JsonPrimitive(mode))
            // A supervised task has no write-up of its own: the watcher's word is its ending.
            put("autoSynth", JsonPrimitive(mode != "watch" && autoSynth))
            put("primary", member(primary))
            put("members", buildJsonArray { partners.forEach { add(member(it)) } })
            put("device", JsonPrimitive(device))
        }.toString()
    }

    /**
     * The group a conversation becomes the primary of, by the iOS app's rules
     * (GroupCreateSheet.payload): the primary as the conversation is set up now
     * ([s]); a NEW partner starts read-only, since two agents writing one
     * folder collide, while an existing conversation joins as it is. A
     * brainstorm is for thinking, so its primary starts read-only too. A
     * supervised task runs with nobody watching and cannot ask, so a primary
     * set to ask before edits starts accepting them.
     */
    fun payload(s: TurnSettings, primarySession: String, autoSynth: Boolean, partner: AgentBackend, partnerSession: String, mode: String = "parallel"): String {
        val codex = s.backend == AgentBackend.Codex
        var primary = ChatGroup.Member(session = primarySession, backend = s.backend.wire, model = s.model.ifEmpty { null },
            // Codex has no reasoning level here and no permission mode; Cursor has no level.
            effort = s.effort.takeIf { s.backend == AgentBackend.Claude && it.isNotEmpty() },
            perm = if (codex) null else if (mode == "watch" && s.permissionMode == "default") "acceptEdits" else s.permissionMode,
            sandbox = if (codex) s.codexSandbox else null)
        if (mode == "parallel") primary = if (codex) primary.copy(sandbox = "read-only") else primary.copy(perm = "plan")
        var member = ChatGroup.Member(session = partnerSession, backend = partner.wire)
        if (partnerSession.isEmpty()) member = if (partner == AgentBackend.Codex) member.copy(sandbox = "read-only") else member.copy(perm = "plan")
        return createPayload(mode, primary, listOf(member), s.deviceId, autoSynth)
    }

    // The commands, word for word what the iOS app sends (SSHService.groupCreate and its neighbours).
    fun create(s: TurnSettings, dir: String, payload: String): String = "${launcher(s)} create --dir ${shq(dir)} --b64 ${b64(payload)}"
    /** [dir] empty lists every group on the computer. */
    fun list(s: TurnSettings, dir: String): String = "${launcher(s)} list" + if (dir.isEmpty()) "" else " --dir ${shq(dir)}"
    fun get(s: TurnSettings, id: String): String = "${launcher(s)} get --id ${shq(id)}"
    /** One message: to "all" (a round, or both windows), or to one member by its key (a private word). */
    fun say(s: TurnSettings, id: String, text: String, to: String = "all", pervioContext: Boolean = false): String =
        "${launcher(s)} say --id ${shq(id)} --to ${shq(to)}${if (pervioContext) " --pervio-context" else ""} --text-b64 ${b64(text)} 2>&1; true"
    /** Two windows: hand [by] the other window's last reply to judge, with the person's own note. */
    fun critique(s: TurnSettings, id: String, by: String, of: String, extra: String = ""): String =
        "${launcher(s)} say --id ${shq(id)} --to ${shq(by)} --critique ${shq(of)} --text-b64 ${shq(b64(extra))} 2>&1; true"
    /** One member's model, level, permission or sandbox from its next run on; an empty value clears one. */
    fun set(s: TurnSettings, id: String, to: String, fields: Map<String, String>): String =
        "${launcher(s)} set --id ${shq(id)} --to ${shq(to)} --b64 ${b64(buildJsonObject { fields.forEach { (k, v) -> put(k, JsonPrimitive(v)) } }.toString())}"
    fun stop(s: TurnSettings, id: String): String = "${launcher(s)} stop --id ${shq(id)} 2>&1; true"
    fun tick(s: TurnSettings, id: String): String = "${launcher(s)} tick --id ${shq(id)}"
    fun delete(s: TurnSettings, id: String): String = "${launcher(s)} delete --id ${shq(id)}"

    /** The group as a verb answered it. A refusal is thrown, told apart by what the computer said. */
    fun group(output: String): ChatGroup {
        val why = when {
            "still in progress" in output -> GroupRefused.Why.RoundBusy
            "member busy" in output -> GroupRefused.Why.MemberBusy
            "nothing to critique" in output -> GroupRefused.Why.NothingToCritique
            listOf("no such member", "has no 'everyone'", "refused to start", "cannot critique").any { it in output } -> GroupRefused.Why.Other
            else -> null
        }
        if (why != null) throw GroupRefused(why, output.trim().lines().lastOrNull { it.isNotBlank() }.orEmpty())
        return try {
            PervioJson.decodeFromString(ChatGroup.serializer(), SessionService.extractJson(output)).also { require(it.id.isNotEmpty()) }
        } catch (t: Throwable) {
            throw GroupRefused(GroupRefused.Why.Other, output.trim().take(300))
        }
    }

    fun groups(output: String): List<ChatGroup> = PervioJson.decodeFromString(ListSerializer(ChatGroup.serializer()), SessionService.extractJson(output))

    /**
     * The groups a folder's list of conversations shows, newest first: those
     * made in the folder — under any of the ways its path is written ([dirs]:
     * the computer files a group under the path it was made with, and "~/site"
     * and "/Users/me/site" are one folder) — and any group one of the listed
     * conversations says it belongs to.
     */
    fun shownIn(all: List<ChatGroup>, dirs: Set<String>, groupIds: Set<String>): List<ChatGroup> =
        all.filter { it.dir in dirs || it.id in groupIds }.sortedByDescending { it.createdAt }
}
