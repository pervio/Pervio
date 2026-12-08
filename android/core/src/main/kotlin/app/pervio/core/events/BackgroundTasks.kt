package app.pervio.core.events

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * What an agent runs beside the conversation's own thread: the sub-agents it
 * spawned and the commands it put in its background. The fields are Claude
 * Code's own (`system/background_tasks_changed`, `task_started`,
 * `task_progress`, `task_updated`, `task_notification`); `pervio-codex-app`
 * reports a Codex sub-agent in the same words.
 */
@Serializable
enum class TaskKind {
    @SerialName("agent") Agent,
    @SerialName("command") Command,
    @SerialName("other") Other;

    companion object {
        fun of(taskType: String): TaskKind = when (taskType) {
            "local_agent", "remote_agent", "in_process_teammate" -> Agent
            "local_bash" -> Command
            else -> Other
        }
    }
}

/** One task still running. [startedAtMs] is the phone's clock when it first heard of it. */
data class BackgroundTask(
    val id: String,
    val description: String,
    val startedAtMs: Long,
    val kind: TaskKind = TaskKind.Other,
    val agentType: String? = null,
    val parentId: String? = null,
    /** The tool call that spawned it is waiting for it; the pending set never lists these. */
    val foreground: Boolean = false,
    val tokens: Int? = null,
    val toolUses: Int? = null,
    val activity: String? = null,
)

/** One task that ended. */
@Serializable
data class BackgroundTaskRecord(
    val id: String,
    val description: String,
    val durationSeconds: Double,
    val status: String,
    val kind: TaskKind = TaskKind.Other,
    val agentType: String? = null,
    val parentId: String? = null,
    val tokens: Int? = null,
    val toolUses: Int? = null,
    val summary: String? = null,
)

data class BackgroundTaskUsage(val tokens: Int, val toolUses: Int, val durationMs: Int)

/**
 * The running and the ended tasks of one conversation, as the events add up.
 * The words and the counts are an agent's, so each has a ceiling.
 */
data class BackgroundBoard(
    val running: List<BackgroundTask> = emptyList(),
    val done: List<BackgroundTaskRecord> = emptyList(),
) {
    fun apply(event: AgentEvent, nowMs: Long = System.currentTimeMillis()): BackgroundBoard = when (event) {
        is AgentEvent.BackgroundTasks -> {
            // The pending BACKGROUND set, whole. What is already known of a
            // task stays (its start, its totals); a sub-agent its tool call
            // waits for is not this set's to remove.
            val set = event.tasks
            val next = set.map { row ->
                val known = running.firstOrNull { it.id == row.id } ?: return@map row
                known.copy(
                    foreground = false,
                    kind = if (known.kind == TaskKind.Other) row.kind else known.kind,
                    agentType = known.agentType ?: row.agentType,
                    parentId = known.parentId ?: row.parentId,
                    description = known.description.ifEmpty { row.description },
                )
            } + running.filter { t -> t.foreground && set.none { it.id == t.id } }
            // A sub-agent sent a further message runs again under the id it ended with.
            copy(running = next, done = done.filter { d -> set.none { it.id == d.id } })
        }

        is AgentEvent.BackgroundTaskStarted -> {
            // Only what the pending set will not announce: a sub-agent in the
            // foreground. (A command in the foreground is the turn's own tool row.)
            val task = event.task
            if (!task.foreground || task.kind != TaskKind.Agent || running.size >= ROW_CAP ||
                running.any { it.id == task.id }
            ) this
            else copy(running = running + task, done = done.filter { it.id != task.id })
        }

        is AgentEvent.BackgroundTaskProgress -> copy(running = running.map { t ->
            if (t.id != event.taskId) t
            else t.copy(
                activity = event.activity?.takeIf { it.isNotEmpty() }?.takeCodePoints(TEXT_CAP) ?: t.activity,
                tokens = event.usage?.tokens ?: t.tokens,
                toolUses = event.usage?.toolUses ?: t.toolUses,
            )
        })

        is AgentEvent.BackgroundTaskUpdate -> {
            val patched = copy(running = running.map { t ->
                if (t.id != event.taskId) t
                else t.copy(
                    description = event.description?.takeIf { it.isNotEmpty() }?.takeCodePoints(TEXT_CAP) ?: t.description,
                    foreground = event.backgrounded?.let { !it } ?: t.foreground,
                )
            })
            val ended = endedStatus(event.status)
            if (ended == null) patched else patched.finish(event.taskId, ended, null, null, nowMs)
        }

        is AgentEvent.BackgroundTaskDone ->
            finish(event.taskId, endedStatus(event.status) ?: event.status, event.summary, event.usage, nowMs)

        // The turn is answered: every tool call it waited for has returned, so
        // a foreground sub-agent still listed is one whose ending was missed.
        is AgentEvent.Result -> copy(running = running.filter { !it.foreground })

        else -> this
    }

    private fun finish(id: String, status: String, summary: String?, usage: BackgroundTaskUsage?, nowMs: Long): BackgroundBoard {
        val said = summary?.trim()?.takeIf { it.isNotEmpty() }?.takeCodePoints(SUMMARY_CAP)
        val t = running.firstOrNull { it.id == id }
        if (t != null) {
            // The agent's own figure when it gives one: ours is the phone's
            // clock since it first heard of the task, wrong after a reopen.
            val took = usage?.let { it.durationMs / 1000.0 } ?: ((nowMs - t.startedAtMs) / 1000.0)
            val record = BackgroundTaskRecord(
                id = id, description = t.description, durationSeconds = maxOf(0.0, took), status = status,
                kind = t.kind, agentType = t.agentType, parentId = t.parentId,
                tokens = usage?.tokens ?: t.tokens, toolUses = usage?.toolUses ?: t.toolUses, summary = said,
            )
            return copy(running = running.filter { it.id != id }, done = (done.filter { it.id != id } + record).takeLast(DONE_CAP))
        }
        // Already ended by its task_updated; the notification that follows
        // brings what it came back with.
        return copy(done = done.map { d ->
            if (d.id != id) d
            else d.copy(
                status = status,
                summary = said ?: d.summary,
                tokens = usage?.tokens ?: d.tokens,
                toolUses = usage?.toolUses ?: d.toolUses,
                durationSeconds = usage?.let { it.durationMs / 1000.0 } ?: d.durationSeconds,
            )
        })
    }

    companion object {
        const val ROW_CAP = 300        // running tasks listed
        const val DONE_CAP = 200       // ended ones kept (the latest)
        const val TEXT_CAP = 300       // a description, what it is doing
        const val SUMMARY_CAP = 2_000  // what it came back with

        /**
         * `task_updated` says completed | failed | killed (and pending,
         * running, paused, which end nothing); `task_notification` says
         * completed | failed | stopped. One vocabulary for the list.
         */
        fun endedStatus(status: String?): String? = when (status) {
            "completed" -> "completed"
            "failed" -> "failed"
            "killed", "stopped" -> "stopped"
            else -> null
        }
    }
}

/** The first [n] characters, never cutting one in half (an emoji is two UTF-16 units). */
internal fun String.takeCodePoints(n: Int): String {
    if (length <= n) return this
    if (codePointCount(0, length) <= n) return this
    return substring(0, offsetByCodePoints(0, n))
}
