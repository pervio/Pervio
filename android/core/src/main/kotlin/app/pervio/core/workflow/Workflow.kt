package app.pervio.core.workflow

import app.pervio.core.bool
import app.pervio.core.double
import app.pervio.core.int
import app.pervio.core.long
import app.pervio.core.obj
import app.pervio.core.objects
import app.pervio.core.sessions.AgentBackend
import app.pervio.core.chat.wire
import app.pervio.core.str
import app.pervio.core.strings
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject

// A multi-step workflow as `pervio-orchestrate` takes it (`start --spec-b64`)
// and reports it (`status` / `tail`: the ledger). The iOS app's Workflow.swift,
// field for field. Everything is read one field at a time: a field of the
// wrong kind is as good as missing and never takes the record down with it.
//
// One thing is done differently from the iOS app, on purpose: a key this app
// has no field for is KEPT and written back ([WorkflowStep.extra],
// [WorkflowSpec.extra]). The computer's scripts grow keys faster than the
// phones learn them, and a phone that opens a workflow and saves it must not
// be how a key is lost.

internal fun agentOf(wire: String?): AgentBackend = when (wire) {
    "codex" -> AgentBackend.Codex
    "cursor" -> AgentBackend.Cursor
    "antigravity" -> AgentBackend.Antigravity
    else -> AgentBackend.Claude
}

/** A step that fans out: the list [over] names is split and one child turn is run per item, `{{item}}` in the prompt standing for it. */
data class WorkflowFanout(
    /** "{{producerStep.output}}" */
    val over: String = "",
    /** numbered | lines | json (the computer's default: numbered) */
    val split: String? = null,
    /** The per-item placeholder's name (default "item"); the key is `as`. */
    val asVar: String? = null,
    val max: Int? = null,
    val maxParallel: Int? = null,
    val minSuccessRate: Double? = null,
    val timeoutSec: Int? = null,
    val tolerateAllFail: Boolean? = null,
) {
    fun toJson(): JsonObject = buildJsonObject {
        put("over", JsonPrimitive(over))
        split?.let { put("split", JsonPrimitive(it)) }
        max?.let { put("max", JsonPrimitive(it)) }
        maxParallel?.let { put("maxParallel", JsonPrimitive(it)) }
        minSuccessRate?.let { put("minSuccessRate", JsonPrimitive(it)) }
        timeoutSec?.let { put("timeoutSec", JsonPrimitive(it)) }
        tolerateAllFail?.let { put("tolerateAllFail", JsonPrimitive(it)) }
        asVar?.let { put("as", JsonPrimitive(it)) }
    }

    companion object {
        fun from(o: JsonObject) = WorkflowFanout(o.str("over").orEmpty(), o.str("split"), o.str("as"), o.int("max"), o.int("maxParallel"),
            o.double("minSuccessRate"), o.int("timeoutSec"), o.bool("tolerateAllFail"))
    }
}

/**
 * One step: which agent runs it, its prompt (which may take an earlier step's
 * output as `{{stepId.output}}`), what it waits for, and an optional command
 * that must pass for the step to count as done.
 */
data class WorkflowStep(
    val id: String,
    val backend: AgentBackend = AgentBackend.Claude,
    val prompt: String = "",
    val dependsOn: List<String> = emptyList(),
    /** Claude Code: its permission mode. */
    val perm: String? = null,
    /** Codex: its sandbox. */
    val sandbox: String? = null,
    val model: String? = null,
    val effort: String? = null,
    /** A shell line that must exit 0 for the step to pass. */
    val verify: String? = null,
    /** Claude Code: may fetch from the network without full permissions. */
    val allowNetwork: Boolean? = null,
    val fanout: WorkflowFanout? = null,
    /** Claude Code: may start child agent turns, within the computer's own limits. */
    val allowDispatch: Boolean? = null,
    /** Runs this shell line INSTEAD of an agent turn; what it prints is the step's output. */
    val command: String? = null,
    /** A working folder for this step alone. */
    val dir: String? = null,
    /**
     * The step's final output is kept as a dated issue: the workflow is a
     * publication. The key (`publish`) is `true` — the computer's own shelf —
     * or a folder; here it is these two fields.
     */
    val publishEnabled: Boolean = false,
    val publishDir: String? = null,
    /** Its failure does not hold up what depends on it. The key is `optional`. */
    val isOptional: Boolean? = null,
    /** How many times it is run again after a failure (0–5). */
    val retry: Int? = null,
    /** Command steps: what the command is fed on its input. */
    val stdin: String? = null,
    /** The shape the step's output must have. Carried as it is: there is no page for it. */
    val outputSchema: JsonElement? = null,
    /** Keys this app has no field for, kept so that saving a step does not lose them. */
    val extra: Map<String, JsonElement> = emptyMap(),
) {
    val isFanout: Boolean get() = fanout != null
    val isCommand: Boolean get() = !command.isNullOrEmpty()

    /** As the iOS app writes it: what is not set is not written. */
    fun toJson(): JsonObject = buildJsonObject {
        put("id", JsonPrimitive(id))
        put("backend", JsonPrimitive(backend.wire))
        put("prompt", JsonPrimitive(prompt))
        put("dependsOn", buildJsonArray { dependsOn.forEach { add(JsonPrimitive(it)) } })
        perm?.let { put("perm", JsonPrimitive(it)) }
        sandbox?.let { put("sandbox", JsonPrimitive(it)) }
        model?.let { put("model", JsonPrimitive(it)) }
        effort?.let { put("effort", JsonPrimitive(it)) }
        verify?.let { put("verify", JsonPrimitive(it)) }
        allowNetwork?.let { put("allowNetwork", JsonPrimitive(it)) }
        fanout?.let { put("fanout", it.toJson()) }
        allowDispatch?.let { put("allowDispatch", JsonPrimitive(it)) }
        command?.let { put("command", JsonPrimitive(it)) }
        dir?.let { put("dir", JsonPrimitive(it)) }
        if (publishEnabled) put("publish", publishDir?.let { JsonPrimitive(it) } ?: JsonPrimitive(true))
        isOptional?.let { put("optional", JsonPrimitive(it)) }
        retry?.let { put("retry", JsonPrimitive(it)) }
        stdin?.let { put("stdin", JsonPrimitive(it)) }
        outputSchema?.let { put("outputSchema", it) }
        for ((k, v) in extra) if (k !in KNOWN) put(k, v)
    }

    companion object {
        private val KNOWN = setOf("id", "backend", "prompt", "dependsOn", "perm", "sandbox", "model", "effort", "verify", "allowNetwork", "fanout",
            "allowDispatch", "command", "dir", "publish", "optional", "retry", "stdin", "outputSchema")

        fun from(o: JsonObject): WorkflowStep {
            // `publish`: true or false, or a folder. Anything else is "not published".
            val publish = o["publish"]
            val asFlag = o.bool("publish")
            val asDir = o.str("publish")
            return WorkflowStep(
                id = o.str("id") ?: java.util.UUID.randomUUID().toString(),
                backend = agentOf(o.str("backend")), prompt = o.str("prompt").orEmpty(), dependsOn = o.strings("dependsOn") ?: emptyList(),
                perm = o.str("perm"), sandbox = o.str("sandbox"), model = o.str("model"), effort = o.str("effort"), verify = o.str("verify"),
                allowNetwork = o.bool("allowNetwork"), fanout = o.obj("fanout")?.let(WorkflowFanout::from), allowDispatch = o.bool("allowDispatch"),
                command = o.str("command"), dir = o.str("dir"),
                publishEnabled = if (publish == null) false else asFlag ?: (asDir != null), publishDir = asDir,
                isOptional = o.bool("optional"), retry = o.int("retry"), stdin = o.str("stdin"), outputSchema = o["outputSchema"],
                extra = o.filterKeys { it !in KNOWN },
            )
        }
    }
}

/** How a workflow's report is shown: which of its sections start folded, and where its dated issues are kept (which makes it a publication). */
data class WorkflowDisplay(val collapseSections: List<String>? = null, val archiveDir: String? = null) {
    fun toJson(): JsonObject = buildJsonObject {
        collapseSections?.let { list -> put("collapseSections", buildJsonArray { list.forEach { add(JsonPrimitive(it)) } }) }
        archiveDir?.let { put("archiveDir", JsonPrimitive(it)) }
    }

    companion object {
        fun from(o: JsonObject) = WorkflowDisplay(o.strings("collapseSections"), o.str("archiveDir"))
    }
}

/**
 * One thing a report's text can be held down for: text matching [match] offers
 * [menu]; the item picked runs [run] on the computer, with `{N}` the N-th
 * group of the match and `{choice}` the item (each quoted by the app).
 */
data class WorkflowAction(val match: String = "", val menu: List<String> = emptyList(), val run: String = "") {
    fun toJson(): JsonObject = buildJsonObject {
        put("match", JsonPrimitive(match))
        put("menu", buildJsonArray { menu.forEach { add(JsonPrimitive(it)) } })
        put("run", JsonPrimitive(run))
    }

    companion object {
        fun from(o: JsonObject) = WorkflowAction(o.str("match").orEmpty(), o.strings("menu") ?: emptyList(), o.str("run").orEmpty())
    }
}

/** What is handed to `pervio-orchestrate start`. */
data class WorkflowSpec(
    val name: String = "",
    val dir: String = "~",
    val steps: List<WorkflowStep> = emptyList(),
    val display: WorkflowDisplay? = null,
    val actions: List<WorkflowAction>? = null,
    /** Keys this app has no field for (a `setup` line, say), kept so that saving a workflow does not lose them. */
    val extra: Map<String, JsonElement> = emptyMap(),
) {
    /**
     * The name a daily schedule made from THIS spec carries. A pure function
     * of the spec, because a schedule carries nothing else to be recognised
     * by: the editor's Save and the market's one-tap subscribe both ask here,
     * and so cannot answer differently — and make two schedules of one workflow.
     */
    val scheduleName: String get() = name.ifEmpty { UNNAMED_SCHEDULE }

    fun toJson(): JsonObject = buildJsonObject {
        put("name", JsonPrimitive(name))
        put("dir", JsonPrimitive(dir))
        put("steps", buildJsonArray { steps.forEach { add(it.toJson()) } })
        display?.let { put("display", it.toJson()) }
        actions?.let { list -> put("actions", buildJsonArray { list.forEach { add(it.toJson()) } }) }
        for ((k, v) in extra) if (k !in KNOWN) put(k, v)
    }

    companion object {
        /** Kept word for word: schedules under it are already on people's computers. */
        const val UNNAMED_SCHEDULE = "Scheduled workflow"
        private val KNOWN = setOf("name", "dir", "steps", "display", "actions")

        fun from(o: JsonObject) = WorkflowSpec(
            name = o.str("name").orEmpty(), dir = o.str("dir") ?: "~",
            steps = (o["steps"] as? JsonArray)?.mapNotNull { (it as? JsonObject)?.let(WorkflowStep::from) } ?: emptyList(),
            display = o.obj("display")?.let(WorkflowDisplay::from),
            actions = (o["actions"] as? JsonArray)?.mapNotNull { (it as? JsonObject)?.let(WorkflowAction::from) },
            extra = o.filterKeys { it !in KNOWN },
        )
    }
}

/** One step's state in the ledger the computer keeps. */
data class WorkflowStepState(
    val id: String = "",
    val backend: AgentBackend = AgentBackend.Claude,
    /** pending | running | done | failed | skipped */
    val status: String = "pending",
    val output: String = "",
    val error: String = "",
    val bytes: Long = 0,
    /** The steps this one waits for: the order things run in. */
    val dependsOn: List<String> = emptyList(),
    /** The steps whose output this one takes in: what flows where. */
    val inputs: List<String> = emptyList(),
    /** A fan-out step's children: succeeded, failed, and how many ran. */
    val fanoutOk: Int? = null,
    val fanoutFail: Int? = null,
    val fanoutTotal: Int? = null,
    /** A shell line ran instead of an agent turn. */
    val isCommand: Boolean = false,
) {
    val isRunning: Boolean get() = status == "running"
    val isDone: Boolean get() = status == "done"
    val isFailed: Boolean get() = status == "failed" || status == "skipped"
    val isFanout: Boolean get() = fanoutTotal != null

    companion object {
        fun from(o: JsonObject) = WorkflowStepState(o.str("id").orEmpty(), agentOf(o.str("backend")), o.str("status") ?: "pending", o.str("output").orEmpty(),
            o.str("error").orEmpty(), o.long("bytes") ?: 0, o.strings("dependsOn") ?: emptyList(), o.strings("inputs") ?: emptyList(),
            o.int("fanoutOk"), o.int("fanoutFail"), o.int("fanoutTotal"), o.bool("command") ?: false)
    }
}

/** One row of `pervio-orchestrate list`: a run, without its folder or steps. */
data class WorkflowSummary(
    val wfId: String = "",
    val name: String = "",
    /** running | done | failed */
    val status: String = "",
    val startedAt: Long = 0,
    /** Set when a schedule fired this run. */
    val scheduleId: String = "",
) {
    val isRunning: Boolean get() = status == "running"
    val isScheduled: Boolean get() = scheduleId.isNotEmpty()

    companion object {
        fun from(o: JsonObject) = WorkflowSummary(o.str("wfId").orEmpty(), o.str("name").orEmpty(), o.str("status").orEmpty(), o.long("startedAt") ?: 0, o.str("scheduleId").orEmpty())
    }
}

/** A saved schedule: a spec the COMPUTER starts on its own clock. The phone only keeps the entries and reads what came of them. */
data class WorkflowSchedule(
    val id: String = "",
    val name: String = "",
    /** "HH:MM", in the computer's own time. */
    val time: String = "",
    val enabled: Boolean = true,
    val keepRuns: Int = 7,
    /** When it is next due, in Unix seconds (0: not known). */
    val nextDue: Long = 0,
    val lastFiredAt: Long = 0,
    val lastWfId: String = "",
    /** "" | running | done | failed */
    val lastStatus: String = "",
    val lastError: String = "",
    /** The computer's offset from UTC, like "+0800": a phone elsewhere is told when "06:30" is. */
    val tz: String = "",
) {
    companion object {
        fun from(o: JsonObject) = WorkflowSchedule(o.str("id").orEmpty(), o.str("name").orEmpty(), o.str("time").orEmpty(), o.bool("enabled") ?: true, o.int("keepRuns") ?: 7,
            o.long("nextDue") ?: 0, o.long("lastFiredAt") ?: 0, o.str("lastWfId").orEmpty(), o.str("lastStatus").orEmpty(), o.str("lastError").orEmpty(), o.str("tz").orEmpty())
    }
}

/**
 * One saved template in the computer's library (`templates list`, over the
 * `.json` files of `~/.pervio/templates`). [ok] false: the file did not parse — the row
 * shows [error] and opens nothing.
 */
data class ServerTemplate(
    val file: String = "",
    val name: String = "",
    val ok: Boolean = false,
    val steps: Int? = null,
    val summary: String? = null,
    val error: String? = null,
    val mtime: Long? = null,
    val spec: WorkflowSpec? = null,
    /** Null means a workflow. "playbook": a method written out, to be loaded into a conversation — never started or scheduled. */
    val kind: String? = null,
    /** A playbook's text, whole. */
    val body: String? = null,
    /** "HH:MM" the template's wrapper suggests for a daily schedule. Read off the wrapper only, never out of the spec. */
    val suggestedTime: String? = null,
) {
    val isPlaybook: Boolean get() = kind == "playbook"
    /** A playbook that can be loaded: listed as good, with a text. */
    val isUsablePlaybook: Boolean get() = isPlaybook && ok && !body.isNullOrEmpty()

    /** What "use in a conversation" puts in a new conversation's message field, or null when this is not a usable playbook. */
    fun playbookLoadText(chinese: Boolean): String? = if (isUsablePlaybook) playbookLoadText(name.ifEmpty { file }, body.orEmpty(), chinese) else null

    companion object {
        /** The opening line is a fixed contract — the computer's own refusal to START a playbook points people here. Not to be reworded. */
        fun playbookLoadText(name: String, body: String, chinese: Boolean): String =
            if (chinese) "【载入剧本:$name】以下是本对话要遵循的剧本,读完直接开始执行第一步,不要复述剧本内容:\n\n$body"
            else "[Load playbook: $name] The following is the playbook this conversation must follow. Read it, then start with step 1 right away; do not recite the playbook back:\n\n$body"

        fun from(o: JsonObject) = ServerTemplate(o.str("file").orEmpty(), o.str("name").orEmpty(), o.bool("ok") ?: false, o.int("steps"), o.str("summary"), o.str("error"),
            o.long("mtime"), o.obj("spec")?.let(WorkflowSpec::from), o.str("kind"), o.str("body"), o.str("suggestedTime"))
    }
}

/** One dated issue in a publication's folder. */
data class ArchiveFile(val file: String = "", val mtime: Long = 0) {
    companion object {
        fun from(o: JsonObject) = ArchiveFile(o.str("file").orEmpty(), o.long("mtime") ?: 0)
    }
}

/**
 * A publication (`archives list`): a schedule or template whose spec keeps
 * dated issues, newest first, with the spec's own word on how a report is
 * shown — so the reader shows an issue as the monitor shows a result.
 */
data class ArchivePublication(
    val name: String = "",
    val dir: String = "",
    val display: WorkflowDisplay? = null,
    val actions: List<WorkflowAction>? = null,
    val files: List<ArchiveFile> = emptyList(),
    /** The one schedule that publishes into this folder, when there is exactly one. */
    val scheduleId: String? = null,
    val scheduleEnabled: Boolean? = null,
    val lastStatus: String? = null,
    val lastError: String? = null,
    val lastFiredAt: Long? = null,
    val nextDue: Long? = null,
) {
    companion object {
        fun from(o: JsonObject) = ArchivePublication(o.str("name").orEmpty(), o.str("dir").orEmpty(), o.obj("display")?.let(WorkflowDisplay::from),
            (o["actions"] as? JsonArray)?.mapNotNull { (it as? JsonObject)?.let(WorkflowAction::from) }, o.objects("files")?.map(ArchiveFile::from) ?: emptyList(),
            o.str("scheduleId"), o.bool("scheduleEnabled"), o.str("lastStatus"), o.str("lastError"), o.long("lastFiredAt"), o.long("nextDue"))
    }
}

/** A run whose parallel writing steps worked in git worktrees: where the results are, and whether they were brought back onto the person's own branch. */
data class WorkflowGitState(val branch: String = "", val merged: Boolean = false, val note: String = "") {
    companion object {
        fun from(o: JsonObject) = WorkflowGitState(o.str("branch").orEmpty(), o.bool("merged") ?: false, o.str("note").orEmpty())
    }
}

/** The ledger `status` and `tail` answer with. */
data class WorkflowLedger(
    val wfId: String = "",
    val name: String = "",
    val dir: String = "~",
    /** running | done | failed */
    val status: String = "running",
    val startedAt: Long = 0,
    val steps: List<WorkflowStepState> = emptyList(),
    val git: WorkflowGitState? = null,
) {
    val isRunning: Boolean get() = status == "running"
    val isOver: Boolean get() = status == "done" || status == "failed"

    companion object {
        fun from(o: JsonObject) = WorkflowLedger(o.str("wfId").orEmpty(), o.str("name").orEmpty(), o.str("dir") ?: "~", o.str("status") ?: "running", o.long("startedAt") ?: 0,
            (o["steps"] as? JsonArray)?.mapNotNull { (it as? JsonObject)?.let(WorkflowStepState::from) } ?: emptyList(), o.obj("git")?.let(WorkflowGitState::from))
    }
}
