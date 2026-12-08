package app.pervio.core.chat

import app.pervio.core.bool
import app.pervio.core.events.ToolCall
import app.pervio.core.int
import app.pervio.core.long
import app.pervio.core.objects
import app.pervio.core.parseJsonOrNull
import app.pervio.core.sessions.AgentBackend
import app.pervio.core.sessions.SessionService
import app.pervio.core.str
import app.pervio.core.strings
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

// What the scripts answer with, read one field at a time: a row with a field
// of the wrong kind keeps its other fields, and one bad row never empties the
// list (a list read as empty means "nothing is running", and the app acts on
// that).

/** One piece of a saved reply, in the order it happened. Mirrors a block of `pervio-sessions transcript`. */
data class TranscriptBlock(
    /** "text", "thinking" or "tool". */
    val t: String,
    /** The text, or the tool row's label. */
    val v: String,
    val id: String? = null,
    val name: String? = null,
    val filePath: String? = null,
    val oldString: String? = null,
    val newString: String? = null,
    val content: String? = null,
    val command: String? = null,
) {
    val toolCall: ToolCall
        get() = ToolCall(name = name ?: "", label = v, filePath = filePath, oldString = oldString,
            newString = newString, content = content, command = command, toolUseId = id)
}

/** One turn of a saved conversation. */
data class TranscriptTurn(
    /** "user" or "assistant". */
    val role: String,
    val text: String,
    val tools: List<String> = emptyList(),
    val thinking: String? = null,
    val blocks: List<TranscriptBlock>? = null,
    /** A turn a group delivered rather than the person: "human", "synth" or "relay". */
    val via: String? = null,
    /** Said while the agent was still answering, and taken into that reply. */
    val mid: Boolean? = null,
)

/** A task in a run's background, as the run list reports it. */
data class RunBackgroundTask(
    val taskId: String,
    val description: String,
    val startedAt: Long,
    val taskType: String,
    val agentType: String,
    val parent: String,
    val ambient: Boolean,
    val tokens: Int?,
    val toolUses: Int?,
    val activity: String,
)

/** One run the computer knows about. Mirrors a row of `pervio-run list`. */
data class RunInfo(
    val runId: String,
    /** The conversation the run belongs to. */
    val sessionId: String,
    val dir: String,
    /** The first line of what was asked. */
    val preview: String,
    /** Unix seconds. */
    val started: Long,
    /** "running", "done" or "failed". */
    val state: String,
    val bytes: Long,
    val backend: String?,
    val origin: String?,
    /** It has answered and its process is still alive: not working. */
    val replied: Boolean,
    /** It is stopped on the phone's Allow or Deny. */
    val waiting: Boolean,
    val approveSid: String?,
    /** A further message can be fed into it. */
    val accepting: Boolean,
    val background: List<RunBackgroundTask>,
    /** Where its current turn starts in its output. */
    val turnFrom: Long,
    /** The fed message the replay starts after. */
    val lastTaken: String,
) {
    val isRunning: Boolean get() = state == "running" && !replied
    val isFailed: Boolean get() = state == "failed"
    val shownBackground: List<RunBackgroundTask> get() = background.filter { !it.ambient }
}

/** Which command-line tools the computer has (the path of each, empty when missing). */
data class Engines(
    val claude: String, val codex: String, val cursor: String, val tmux: String,
    /** The third-party endpoints the computer knows, never with a key's value. */
    val providers: List<ProviderInfo> = emptyList(),
    /** The computer's table of vendors, to start a new provider from. */
    val presets: List<ProviderPreset> = emptyList(),
    /** Why the two lists above could not be read, when they could not. */
    val probeError: String = "",
    /** A Cursor API key is in the computer's credentials file. */
    val cursorKey: Boolean = false,
    /** Cursor's agent is logged in to the store a login over SSH can read. */
    val cursorLogin: Boolean = false,
    /** Where `agy` (Antigravity) is; empty on a computer without it, and from scripts older than 2026-12-07. */
    val antigravity: String = "",
) {
    val any: Boolean get() = claude.isNotEmpty() || codex.isNotEmpty() || cursor.isNotEmpty() || antigravity.isNotEmpty()

    /** The providers one agent can use (Cursor: none). */
    fun providers(agent: AgentBackend): List<ProviderInfo> = providers.filter { it.agent == agent && agent.supportsProviders }

    fun provider(name: String): ProviderInfo? = if (name.isEmpty()) null else providers.firstOrNull { it.name == name }
}

/** The script printed something that is not what was asked for. */
class UnreadableAnswer(val output: String) : Exception("unreadable answer: ${output.take(200)}")

object ChatDecoding {
    private fun array(output: String): JsonArray =
        parseJsonOrNull(SessionService.extractJson(output)) as? JsonArray ?: throw UnreadableAnswer(output)

    private fun obj(output: String): JsonObject =
        parseJsonOrNull(SessionService.extractJson(output)) as? JsonObject ?: throw UnreadableAnswer(output)

    fun transcript(output: String): List<TranscriptTurn> = array(output).mapNotNull { e ->
        val o = e as? JsonObject ?: return@mapNotNull null
        TranscriptTurn(
            role = o.str("role") ?: "",
            text = o.str("text") ?: "",
            tools = o.strings("tools") ?: emptyList(),
            thinking = o.str("thinking"),
            blocks = o.objects("blocks")?.map { b ->
                TranscriptBlock(
                    t = b.str("t") ?: "", v = b.str("v") ?: "", id = b.str("id"), name = b.str("name"),
                    filePath = b.str("filePath"), oldString = b.str("oldString"), newString = b.str("newString"),
                    content = b.str("content"), command = b.str("command"),
                )
            },
            via = o.str("via"),
            mid = o.bool("mid"),
        )
    }

    /**
     * The run list. An answer that cannot be read is an error, never an empty
     * list; a row without an id is dropped.
     */
    fun runs(output: String): List<RunInfo> = array(output).mapNotNull { e ->
        val o = e as? JsonObject ?: return@mapNotNull null
        RunInfo(
            runId = o.str("runId") ?: "",
            sessionId = o.str("sessionId") ?: "",
            dir = o.str("dir") ?: "",
            preview = o.str("preview") ?: "",
            started = o.long("started") ?: 0,
            state = o.str("state") ?: "",
            bytes = o.long("bytes") ?: 0,
            backend = o.str("backend"),
            origin = o.str("origin")?.takeIf { it.isNotEmpty() },
            replied = o.bool("replied") ?: false,
            waiting = o.bool("waiting") ?: false,
            approveSid = o.str("approveSid")?.takeIf { it.isNotEmpty() },
            accepting = o.bool("accepting") ?: false,
            background = o.objects("background")?.map { b ->
                RunBackgroundTask(
                    taskId = b.str("taskId") ?: "", description = b.str("description") ?: "",
                    startedAt = b.long("startedAt") ?: 0, taskType = b.str("taskType") ?: "",
                    agentType = b.str("agentType") ?: "", parent = b.str("parent") ?: "",
                    ambient = b.bool("ambient") ?: false, tokens = b.int("tokens"), toolUses = b.int("toolUses"),
                    activity = b.str("activity") ?: "",
                )
            } ?: emptyList(),
            turnFrom = o.long("turnFrom") ?: 0,
            lastTaken = o.str("lastTaken") ?: "",
        )
    }.filter { it.runId.isNotEmpty() }

    /** The id `pervio-run start` answered with, or null when it did not start. */
    fun runId(output: String): String? =
        (parseJsonOrNull(SessionService.extractJson(output)) as? JsonObject)?.str("runId")?.takeIf { it.isNotEmpty() }

    /** A run's state ("running", "done", "failed"; empty when it cannot be told) and, for a failed one, why. */
    fun runState(output: String): Pair<String, String> {
        val o = parseJsonOrNull(SessionService.extractJson(output)) as? JsonObject ?: return "" to ""
        return (o.str("state") ?: "") to (o.str("error") ?: "")
    }

    /** Whether `pervio-run say` (or `stop-task`) took what it was handed. */
    fun accepted(output: String): Boolean = output.contains("\"accepted\": true")

    /** [call] with what `pervio-sessions tool-detail` answered filled in; unchanged when it answered nothing readable. */
    fun toolDetail(output: String, call: ToolCall): ToolCall {
        val o = parseJsonOrNull(SessionService.extractJson(output)) as? JsonObject ?: return call
        return call.copy(oldString = o.str("oldString") ?: call.oldString, newString = o.str("newString") ?: call.newString,
            content = o.str("content") ?: call.content, command = o.str("command") ?: call.command)
    }

    /** Whether a `delete` took: the computer says so, or it did not happen. */
    fun deleted(output: String): Boolean = runCatching { obj(output).bool("deleted") == true }.getOrDefault(false)

    /**
     * Why a `delete` did not take, in the computer's word: "pinned" (a pinned
     * conversation is kept until it is unpinned), "not-found", "rejected",
     * "failed" (still on disk). Empty when it took, or said nothing readable.
     */
    fun deleteRefusal(output: String): String =
        runCatching { obj(output).let { if (it.bool("deleted") == true) "" else it.str("reason") ?: "" } }.getOrDefault("")

    /** Whether a conversation is pinned after a `pin` or an `unpin`; null when the answer cannot be read. */
    fun pinned(output: String): Boolean? = runCatching { obj(output).bool("pinned") }.getOrNull()

    /** The name a `meta` left the conversation with (empty when it has none of its own); null when it did not take. */
    fun renamed(output: String): String? = runCatching { obj(output).let { o -> o.str("id")?.let { o.str("title") ?: "" } } }.getOrNull()

    fun engines(output: String): Engines = obj(output).let { o ->
        fun <T> list(key: String, of: kotlinx.serialization.KSerializer<T>): List<T> =
            runCatching { app.pervio.core.sessions.PervioJson.decodeFromJsonElement(kotlinx.serialization.builtins.ListSerializer(of), o[key]!!) }.getOrDefault(emptyList())
        Engines(o.str("claude") ?: "", o.str("codex") ?: "", o.str("cursor") ?: "", o.str("tmux") ?: "",
            providers = list("providers", ProviderInfo.serializer()), presets = list("presets", ProviderPreset.serializer()),
            probeError = o.str("probeError") ?: "", cursorKey = o.bool("cursorKey") == true, cursorLogin = o.bool("cursorLogin") == true,
            antigravity = o.str("antigravity") ?: "")
    }
}
