package app.pervio.core.events

import app.pervio.core.asObjects
import app.pervio.core.bool
import app.pervio.core.double
import app.pervio.core.int
import app.pervio.core.obj
import app.pervio.core.objects
import app.pervio.core.parseJsonOrNull
import app.pervio.core.sessions.AgentBackend
import app.pervio.core.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * What one line of an agent's output means to the conversation. Claude Code
 * (`--output-format stream-json`) and Codex (`exec --json`) each print their
 * own format; both are read into this one set, and Cursor's is turned into
 * Claude Code's on the computer (`pervio-cursor-stream`) before it gets here.
 *
 * This is the iOS app's `AgentEvent`, case for case, and it is held to the
 * same recorded outputs (`ios/Tests/Fixtures/events`, `…/tasks`): the two apps
 * must show the same conversation for the same bytes. Fields this build does
 * not know are skipped, so a newer agent does not break it.
 */
sealed interface AgentEvent {
    data class Initialized(val sessionId: String, val model: String?) : AgentEvent
    /** A piece of the reply as it is written. */
    data class TextDelta(val text: String) : AgentEvent
    /** A piece of the agent's reasoning. */
    data class ThinkingDelta(val text: String) : AgentEvent
    data class ToolUse(val call: ToolCall) : AgentEvent
    data class ToolResult(val toolUseId: String, val text: String) : AgentEvent
    /** The turn ended. */
    data class Result(
        val text: String,
        val sessionId: String?,
        val costUsd: Double?,
        val isError: Boolean,
        val contextWindow: Int?,
    ) : AgentEvent
    /** The size of the latest request: how full the context is. */
    data class ContextUsage(val tokens: Int) : AgentEvent
    /** `/compact`: true when it starts, false when it ends. */
    data class Compacting(val started: Boolean) : AgentEvent
    data class StreamError(val message: String) : AgentEvent
    /** A tool is stopped, waiting for Allow or Deny. */
    data class PermissionRequest(val requestId: String, val call: ToolCall) : AgentEvent
    /** …and it was answered, by this phone or before. */
    data class PermissionResolved(val requestId: String) : AgentEvent
    /** The whole set of tasks pending in the agent's background. */
    data class BackgroundTasks(val tasks: List<BackgroundTask>) : AgentEvent
    data class BackgroundTaskStarted(val task: BackgroundTask) : AgentEvent
    data class BackgroundTaskProgress(val taskId: String, val activity: String?, val usage: BackgroundTaskUsage?) : AgentEvent
    data class BackgroundTaskUpdate(val taskId: String, val status: String?, val description: String?, val backgrounded: Boolean?) : AgentEvent
    data class BackgroundTaskDone(val taskId: String, val status: String, val summary: String? = null, val usage: BackgroundTaskUsage? = null) : AgentEvent
    /** The computer has taken a message fed into a run (`pervio-run say`) … */
    data class TurnSent(val text: String) : AgentEvent
    /** … and the agent has made it part of the turn. */
    data class TurnTaken(val text: String) : AgentEvent
    data object Ignored : AgentEvent

    companion object {
        /**
         * Read one line. A line can carry several events (two tool calls in
         * one message). A blank line, half a line, or anything that is not a
         * JSON object gives none.
         */
        fun parse(line: String, backend: AgentBackend = AgentBackend.Claude, nowMs: Long = System.currentTimeMillis()): List<AgentEvent> {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) return emptyList()
            val obj = parseJsonOrNull(trimmed) as? JsonObject ?: return emptyList()

            // Pervio's own marks on the stream, the same for every agent.
            if (obj.str("type") == "pervio") {
                val text = obj.str("text")?.takeIf { it.isNotEmpty() } ?: return listOf(Ignored)
                return when (obj.str("subtype")) {
                    "turn_sent" -> listOf(TurnSent(text))
                    "turn_taken" -> listOf(TurnTaken(text))
                    else -> listOf(Ignored)
                }
            }
            return when (backend) {
                AgentBackend.Claude, AgentBackend.Cursor, AgentBackend.Antigravity -> claude(obj, nowMs)
                AgentBackend.Codex -> codex(obj, nowMs)
            }
        }

        // ---- Claude Code: `--output-format stream-json`

        private fun claude(obj: JsonObject, nowMs: Long): List<AgentEvent> {
            val type = obj.str("type") ?: return emptyList()

            // Before the sub-agent drop below, so that a sub-agent's request
            // still reaches the person.
            if (type == "permission_request") return permissionRequest(obj)
            if (type == "permission_resolved") return permissionResolved(obj)

            // What a sub-agent does carries the id of the call that spawned it.
            // It is left out so its reads and commands do not pour into the
            // conversation; the call itself has no parent and still shows.
            if (obj.str("parent_tool_use_id") != null) return emptyList()

            when (type) {
                "system" -> {
                    val subtype = obj.str("subtype")
                    if (subtype == "init") {
                        val sid = obj.str("session_id")
                        if (sid != null) return listOf(Initialized(sid, obj.str("model")))
                    }
                    if (subtype == "status") {
                        if (obj.str("status") == "compacting") return listOf(Compacting(true))
                        if (obj.containsKey("compact_result")) return listOf(Compacting(false))
                    }
                    return taskEvents(obj, nowMs) ?: listOf(Ignored)
                }

                "stream_event" -> {
                    val event = obj.obj("event") ?: return emptyList()
                    if (event.str("type") != "content_block_delta") return emptyList()
                    val delta = event.obj("delta") ?: return emptyList()
                    if (delta.str("type") == "text_delta") delta.str("text")?.let { return listOf(TextDelta(it)) }
                    if (delta.str("type") == "thinking_delta") delta.str("thinking")?.let { return listOf(ThinkingDelta(it)) }
                    return emptyList()
                }

                "assistant" -> {
                    val message = obj.obj("message") ?: return emptyList()
                    val events = mutableListOf<AgentEvent>()
                    // How full the context is = the latest single request's
                    // input. The `result` line's usage is summed over every
                    // request of the turn and would overcount many times over.
                    message.obj("usage")?.let { usage ->
                        val ctx = (usage.int("input_tokens") ?: 0) +
                            (usage.int("cache_creation_input_tokens") ?: 0) +
                            (usage.int("cache_read_input_tokens") ?: 0)
                        if (ctx > 0) events += ContextUsage(ctx)
                    }
                    // Tool calls; the text has already arrived piece by piece.
                    message.objects("content")?.forEach { block ->
                        if (block.str("type") != "tool_use") return@forEach
                        val name = block.str("name") ?: return@forEach
                        events += ToolUse(toolCall(name, block["input"], block.str("id")))
                    }
                    return events
                }

                "user" -> {
                    // Tool answers come back as lines in the person's voice.
                    val content = obj.obj("message")?.objects("content") ?: return emptyList()
                    return content.mapNotNull { block ->
                        if (block.str("type") != "tool_result") return@mapNotNull null
                        val id = block.str("tool_use_id")?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                        ToolResult(id, toolResultText(block["content"]))
                    }
                }

                "result" -> {
                    val isError = obj.bool("is_error") ?: (obj.str("subtype") != "success")
                    var contextWindow: Int? = null
                    obj.obj("modelUsage")?.values?.forEach { value ->
                        val cw = (value as? JsonObject)?.int("contextWindow") ?: return@forEach
                        contextWindow = maxOf(contextWindow ?: 0, cw)
                    }
                    return listOf(Result(
                        text = obj.str("result") ?: "",
                        sessionId = obj.str("session_id"),
                        costUsd = obj.double("total_cost_usd"),
                        isError = isError,
                        contextWindow = contextWindow,
                    ))
                }

                else -> return listOf(Ignored)
            }
        }

        // ---- Codex: `exec --json` (thread / turn / item). Codex does not
        // write its reply piece by piece: a whole message arrives at once.

        private fun codex(obj: JsonObject, nowMs: Long): List<AgentEvent> {
            val type = obj.str("type") ?: return listOf(Ignored)
            when (type) {
                // Through `pervio-codex-app` Codex asks the way Claude does.
                "permission_request" -> return permissionRequest(obj)
                "permission_resolved" -> return permissionResolved(obj)

                // thread_id is what Codex resumes a conversation by.
                "thread.started" -> return listOf(Initialized(obj.str("thread_id") ?: "", null))

                "turn.started" -> return listOf(Ignored)

                // A Codex sub-agent is a thread of its own; it is reported as a task.
                "system" -> return taskEvents(obj, nowMs) ?: listOf(Ignored)

                "item.started", "item.completed" -> {
                    // One id for started and completed: only the second counts,
                    // or every row would be drawn twice.
                    if (type != "item.completed") return listOf(Ignored)
                    val item = obj.obj("item") ?: return listOf(Ignored)
                    when (item.str("type") ?: return listOf(Ignored)) {
                        "agent_message" -> {
                            val text = item.str("text")?.takeIf { it.isNotEmpty() } ?: return listOf(Ignored)
                            return listOf(TextDelta(text))
                        }
                        "command_execution" -> {
                            val cmd = item.str("command") ?: ""
                            return listOf(ToolUse(ToolCall(
                                name = "Bash", label = "Bash  " + cmd.takeCodePoints(80),
                                command = cmd, toolUseId = item.str("id"),
                            )))
                        }
                        "file_change" -> {
                            val changes = item.objects("changes") ?: emptyList()
                            val first = changes.firstOrNull()?.str("path")
                            val name = when (changes.firstOrNull()?.str("kind") ?: "edit") {
                                "add" -> "Write"
                                "delete" -> "Delete"
                                else -> "Edit"
                            }
                            val detail = first?.let(::shorten) ?: "${changes.size} file(s)"
                            return listOf(ToolUse(ToolCall(
                                name = name, label = "$name  $detail",
                                filePath = first, toolUseId = item.str("id"),
                            )))
                        }
                        else -> return listOf(Ignored)
                    }
                }

                "turn.completed" -> {
                    val events = mutableListOf<AgentEvent>()
                    // Codex says how much it read only when the turn ends, and
                    // its input_tokens already includes the cached part (adding
                    // cached_input_tokens counted it twice: a real long
                    // conversation showed 304017 on a 258400 window).
                    val ctx = obj.obj("usage")?.int("input_tokens") ?: 0
                    if (ctx > 0) events += ContextUsage(ctx)
                    // The text has already arrived, so the result carries none;
                    // `codex exec` does not report a cost.
                    events += Result("", null, null, false, null)
                    return events
                }

                "error" -> return listOf(StreamError(obj.str("message") ?: "Codex error"))

                "turn.failed" -> return listOf(Result(obj.obj("error")?.str("message") ?: "", null, null, true, null))

                else -> return listOf(Ignored)
            }
        }

        // ---- what both share

        /** A stopped tool, in the one shape both agents' computer side writes: {request_id, tool_use_id, tool_name, input}. */
        private fun permissionRequest(obj: JsonObject): List<AgentEvent> {
            val rid = obj.str("request_id") ?: obj.str("tool_use_id") ?: ""
            if (rid.isEmpty()) return listOf(Ignored)
            val call = toolCall(obj.str("tool_name") ?: "tool", obj["input"], obj.str("tool_use_id"))
            return listOf(PermissionRequest(rid, call.copy(shownSpec = obj.obj("shown")?.str("spec_b64"))))
        }

        /** The answer to a request. A reopened run replays both lines, which is how an old request is told from one still waiting. */
        private fun permissionResolved(obj: JsonObject): List<AgentEvent> {
            val rid = obj.str("request_id") ?: ""
            return if (rid.isEmpty()) listOf(Ignored) else listOf(PermissionResolved(rid))
        }

        private fun toolCall(name: String, input: JsonElement?, id: String?): ToolCall {
            val inp = input as? JsonObject ?: JsonObject(emptyMap())
            return ToolCall(
                name = name,
                label = toolSummary(name, input),
                filePath = inp.str("file_path"),
                oldString = inp.str("old_string"),
                newString = inp.str("new_string"),
                content = when (name) {
                    "Write" -> inp.str("content")
                    "ExitPlanMode" -> inp.str("plan")
                    else -> null
                },
                command = if (name == "Bash") inp.str("command") else null,
                toolUseId = id,
                mcpInput = if (name.startsWith("mcp__") && inp.isNotEmpty()) inp.mapValues { stringify(it.value) } else null,
            )
        }

        private fun stringify(v: JsonElement): String = when (v) {
            is JsonNull -> "null"
            is JsonPrimitive -> v.content
            is JsonArray -> v.joinToString(", ") { stringify(it) }
            is JsonObject -> v.toString()
        }

        /** What a tool answered: plain text, or its text blocks joined. */
        private fun toolResultText(content: JsonElement?): String {
            (content as? JsonPrimitive)?.takeIf { it.isString }?.let { return it.content }
            val blocks = asObjects(content) ?: return ""
            return blocks.mapNotNull { if (it.str("type") == "text") it.str("text") else null }.joinToString("\n")
        }

        /**
         * The row's text for a tool call, e.g. `Write  .../src/Foo.kt`. Must be
         * what `pervio-sessions` writes (`_tool_label`), so that a turn looks
         * the same live and when the conversation is opened again.
         */
        private fun toolSummary(name: String, input: JsonElement?): String {
            // The plan's row says what tapping it does.
            if (name == "ExitPlanMode") return "Plan ready · tap to review"
            val inp = input as? JsonObject ?: return name
            val detail = when (name) {
                "Read", "Write", "Edit", "NotebookEdit" -> inp.str("file_path")?.let(::shorten)
                "Bash" -> inp.str("command")?.takeCodePoints(80)
                "Grep", "Glob" -> inp.str("pattern")
                "WebFetch", "WebSearch" -> inp.str("url") ?: inp.str("query")
                else -> null
            }
            return if (detail != null) "$name  $detail" else name
        }

        private fun shorten(path: String): String {
            val parts = path.split('/').filter { it.isNotEmpty() }
            return if (parts.size <= 2) path else ".../" + parts.takeLast(2).joinToString("/")
        }

        /** The task lines, in Claude Code's own shapes. null when the line is not about a task. */
        private fun taskEvents(obj: JsonObject, nowMs: Long): List<AgentEvent>? {
            if (obj.str("type") != "system") return null
            when (obj.str("subtype") ?: return null) {
                "background_tasks_changed" -> {
                    // A line with no task list is not a set: read as an empty
                    // one it would take every running task off the page.
                    val rows = obj.objects("tasks") ?: return listOf(Ignored)
                    return listOf(BackgroundTasks(rows.take(BackgroundBoard.ROW_CAP).mapNotNull { backgroundTask(it, false, nowMs) }))
                }
                "task_started" -> {
                    // is_backgrounded false = the tool call that spawned it is
                    // waiting for it; the pending set will never list it.
                    val task = backgroundTask(obj, obj.bool("is_backgrounded") == false, nowMs) ?: return listOf(Ignored)
                    return listOf(BackgroundTaskStarted(task))
                }
                "task_progress" -> {
                    val id = obj.str("task_id") ?: return listOf(Ignored)
                    return listOf(BackgroundTaskProgress(id, obj.str("description"), usage(obj["usage"])))
                }
                "task_updated" -> {
                    val id = obj.str("task_id") ?: return listOf(Ignored)
                    val patch = obj.obj("patch")
                    return listOf(BackgroundTaskUpdate(id, patch?.str("status"), patch?.str("description"), patch?.bool("is_backgrounded")))
                }
                "task_notification" -> {
                    // No status, no ending: "completed" is not a thing to assume.
                    val id = obj.str("task_id") ?: return listOf(Ignored)
                    val status = obj.str("status") ?: return listOf(Ignored)
                    return listOf(BackgroundTaskDone(id, status, obj.str("summary")?.takeCodePoints(BackgroundBoard.SUMMARY_CAP), usage(obj["usage"])))
                }
                else -> return null
            }
        }

        /** One task as Claude Code describes it. null for what the agent itself marks as housekeeping. */
        private fun backgroundTask(t: JsonObject, foreground: Boolean, nowMs: Long): BackgroundTask? {
            val id = t.str("task_id")?.takeIf { it.isNotEmpty() } ?: return null
            if (t.bool("ambient") == true || t.bool("skip_transcript") == true) return null
            val type = t.str("task_type") ?: ""
            return BackgroundTask(
                id = id,
                description = (t.str("description") ?: type).takeCodePoints(BackgroundBoard.TEXT_CAP),
                startedAtMs = nowMs,
                kind = TaskKind.of(type),
                agentType = t.str("subagent_type")?.takeIf { it.isNotEmpty() }?.takeCodePoints(80),
                parentId = t.str("parent_task_id")?.takeIf { it.isNotEmpty() },
                foreground = foreground,
            )
        }

        private fun usage(e: JsonElement?): BackgroundTaskUsage? {
            val u = e as? JsonObject ?: return null
            val tokens = u.int("total_tokens") ?: return null
            return BackgroundTaskUsage(tokens, u.int("tool_uses") ?: 0, u.int("duration_ms") ?: 0)
        }
    }
}
