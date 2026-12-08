package app.pervio.core.workflow

import app.pervio.core.sessions.AgentBackend
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

/**
 * One step as the editor holds it while it is being written (the iOS app's
 * DraftStep). Each agent's settings are kept on fields of their own, so that
 * changing a step from one agent to another never hands the first one's model
 * to the second. It becomes a [WorkflowStep] when the workflow is built.
 */
data class DraftStep(
    /** Stable for as long as the editor is open; the id the person types is [stepId]. */
    val key: Long,
    val stepId: String,
    val backend: AgentBackend = AgentBackend.Claude,
    val prompt: String = "",
    // Claude Code
    val perm: String = "default",
    val claudeModel: String = "",
    val claudeEffort: String = "",
    // Codex
    val sandbox: String = "workspace-write",
    val codexModel: String = "",
    val codexEffort: String = "",
    // Cursor: its own models; how it runs rides [perm]; no reasoning level
    val cursorModel: String = "",
    // Antigravity: the same shape — its own model ids, how it runs on [perm], no reasoning level
    val antigravityModel: String = "",
    /** A shell line that must exit 0 for the step to pass. */
    val verify: String = "",
    val allowNetwork: Boolean = false,
    /** A shell line runs instead of an agent turn. */
    val isShell: Boolean = false,
    val command: String = "",
    /** A working folder for this step alone; empty is the workflow's. */
    val dirOverride: String = "",
    // Fan-out: run this step once per item of an earlier step's list. The numbers are typed; empty is the computer's default.
    val fanoutOver: String = "",
    val fanoutSplit: String = "numbered",
    val fanoutMax: String = "",
    val fanoutMaxParallel: String = "",
    // Carried through untouched: there is nothing on the page to set them with.
    val fanoutAs: String? = null,
    val fanoutMinRate: Double? = null,
    val fanoutTimeoutSec: Int? = null,
    val fanoutTolerateAllFail: Boolean? = null,
    val allowDispatch: Boolean = false,
    val isOptional: Boolean = false,
    val retryText: String = "",
    val stdinText: String = "",
    val outputSchema: JsonElement? = null,
    val publishEnabled: Boolean = false,
    val publishDir: String = "",
    /** Keys of the step this app has no field for, carried through. */
    val extra: Map<String, JsonElement> = emptyMap(),
) {
    /** The placeholder a fanned-out step's prompt uses for the item in hand. */
    val fanoutVar: String get() = fanoutAs?.takeIf { it.isNotEmpty() } ?: "item"

    fun toStep(dependsOn: List<String>): WorkflowStep {
        val id = stepId.trim()
        val cmd = if (isShell) command.trim() else ""
        val over = if (isShell) "" else fanoutOver.trim()
        // A `{{id.json}}` source is already cut into items: the computer refuses a way of splitting it, so none is sent.
        val structured = over.contains(".json")
        // A shell step runs a line and no agent: it is written with nothing of an agent's — no permission, no model, no switch that
        // only an agent's turn reads. (The iOS editor writes those along; they do nothing there, and a workflow that says a
        // shell step "reaches the internet" because it was once an agent's step says something untrue.)
        val agent = cmd.isEmpty()
        return WorkflowStep(
            id = id, backend = backend, prompt = prompt, dependsOn = dependsOn,
            perm = if (!agent || backend == AgentBackend.Codex) null else perm,
            sandbox = if (agent && backend == AgentBackend.Codex) sandbox else null,
            model = if (!agent) null else when (backend) { AgentBackend.Codex -> codexModel; AgentBackend.Cursor -> cursorModel; AgentBackend.Antigravity -> antigravityModel; AgentBackend.Claude -> claudeModel }.trim().ifEmpty { null },
            effort = if (!agent) null else when (backend) { AgentBackend.Codex -> codexEffort; AgentBackend.Cursor, AgentBackend.Antigravity -> ""; AgentBackend.Claude -> claudeEffort }.ifEmpty { null },
            verify = verify.trim().ifEmpty { null },
            allowNetwork = if (agent && allowNetwork && backend == AgentBackend.Claude) true else null,
            fanout = if (over.isEmpty()) null else WorkflowFanout(over, if (structured || fanoutSplit == "numbered") null else fanoutSplit, fanoutAs,
                fanoutMax.trim().toIntOrNull(), fanoutMaxParallel.trim().toIntOrNull(), fanoutMinRate, fanoutTimeoutSec, fanoutTolerateAllFail),
            allowDispatch = if (agent && allowDispatch && backend == AgentBackend.Claude) true else null,
            command = cmd.ifEmpty { null },
            dir = dirOverride.trim().ifEmpty { null },
            publishEnabled = publishEnabled, publishDir = if (publishEnabled) publishDir.trim().ifEmpty { null } else null,
            isOptional = if (isOptional) true else null,
            retry = retryText.trim().toIntOrNull()?.takeIf { it > 0 },
            stdin = if (cmd.isNotEmpty()) stdinText.trim().ifEmpty { null } else null,
            outputSchema = outputSchema, extra = extra,
        )
    }

    companion object {
        /** A step of a spec, opened for editing. */
        fun importing(key: Long, s: WorkflowStep) = DraftStep(
            key = key, stepId = s.id, backend = s.backend, prompt = s.prompt,
            perm = s.perm ?: "default", sandbox = s.sandbox ?: "workspace-write",
            claudeModel = if (s.backend == AgentBackend.Claude) s.model.orEmpty() else "", claudeEffort = if (s.backend == AgentBackend.Claude) s.effort.orEmpty() else "",
            codexModel = if (s.backend == AgentBackend.Codex) s.model.orEmpty() else "", codexEffort = if (s.backend == AgentBackend.Codex) s.effort.orEmpty() else "",
            cursorModel = if (s.backend == AgentBackend.Cursor) s.model.orEmpty() else "",
            antigravityModel = if (s.backend == AgentBackend.Antigravity) s.model.orEmpty() else "",
            verify = s.verify.orEmpty(), allowNetwork = s.allowNetwork ?: false, isShell = !s.command.isNullOrEmpty(), command = s.command.orEmpty(), dirOverride = s.dir.orEmpty(),
            fanoutOver = s.fanout?.over.orEmpty(), fanoutSplit = s.fanout?.split ?: "numbered", fanoutMax = s.fanout?.max?.toString().orEmpty(),
            fanoutMaxParallel = s.fanout?.maxParallel?.toString().orEmpty(), fanoutAs = s.fanout?.asVar, fanoutMinRate = s.fanout?.minSuccessRate,
            fanoutTimeoutSec = s.fanout?.timeoutSec, fanoutTolerateAllFail = s.fanout?.tolerateAllFail,
            allowDispatch = s.allowDispatch ?: false, isOptional = s.isOptional ?: false, retryText = s.retry?.toString().orEmpty(), stdinText = s.stdin.orEmpty(),
            outputSchema = s.outputSchema, publishEnabled = s.publishEnabled, publishDir = s.publishDir.orEmpty(), extra = s.extra,
        )
    }
}

/** Steps that run side by side. Stages run one after another: each waits for the whole of the one above. */
data class DraftStage(val key: Long, val steps: List<DraftStep>)

/**
 * A workflow being written (the iOS app's WorkflowEditorView, without the
 * page): a stack of stages instead of hand-drawn dependencies. Built, every
 * step waits for all the steps of the stage before it.
 */
data class WorkflowDraft(
    val name: String = "",
    val dir: String = "~",
    val stages: List<DraftStage> = emptyList(),
    /** The older way of saying how a report is shown. Not edited here, never dropped. */
    val legacyDisplay: WorkflowDisplay? = null,
    /** A report's buttons: written in the template, carried through untouched. */
    val actions: List<WorkflowAction>? = null,
    /** The spec's keys this app has no field for, carried through. */
    val extra: Map<String, JsonElement> = emptyMap(),
    /** The next [DraftStep.key] / [DraftStage.key] to hand out. */
    val nextKey: Long = 1,
) {
    val steps: List<DraftStep> get() = stages.flatMap { it.steps }

    /** A name for a new step that no step has: "step3" on a workflow of two. */
    fun freshStepId(): String {
        val taken = steps.map { it.stepId }.toSet()
        var n = steps.size + 1
        while ("step$n" in taken) n++
        return "step$n"
    }

    fun addStep(stageKey: Long, backend: AgentBackend): WorkflowDraft =
        copy(stages = stages.map { if (it.key == stageKey) it.copy(steps = it.steps + DraftStep(nextKey, freshStepId(), backend)) else it }, nextKey = nextKey + 1)

    fun addStage(backend: AgentBackend): WorkflowDraft =
        copy(stages = stages + DraftStage(nextKey, listOf(DraftStep(nextKey + 1, freshStepId(), backend))), nextKey = nextKey + 2)

    /** Take a step out; a stage left with none goes with it. */
    fun removeStep(stepKey: Long): WorkflowDraft =
        copy(stages = stages.map { it.copy(steps = it.steps.filter { s -> s.key != stepKey }) }.filter { it.steps.isNotEmpty() })

    fun update(stepKey: Long, change: (DraftStep) -> DraftStep): WorkflowDraft =
        copy(stages = stages.map { it.copy(steps = it.steps.map { s -> if (s.key == stepKey) change(s) else s }) })

    fun step(stepKey: Long): DraftStep? = steps.firstOrNull { it.key == stepKey }

    /** The steps a step in the stage at [index] may take from: every step of the stages above it. */
    fun refsBefore(index: Int): List<String> = stages.take(index).flatMap { it.steps.map { s -> s.stepId.trim() } }.filter { it.isNotEmpty() }

    fun stageIndexOf(stepKey: Long): Int = stages.indexOfFirst { st -> st.steps.any { it.key == stepKey } }

    /** What stands in the way of running or saving it, in the iOS app's words; null when nothing does. */
    val problem: String? get() {
        val all = steps
        if (all.isEmpty()) return "Add at least one step."
        val seen = HashSet<String>()
        for (s in all) {
            val id = s.stepId.trim()
            if (id.isEmpty()) return "Every step needs an id."
            if (!ID.matches(id)) return "Step id “$id” — use only letters, numbers, _ and -."
            if (id == "item") return "“item” is reserved (the fan-out per-item variable)."
            if (!seen.add(id)) return "Duplicate step id “$id”."
            if (s.isShell) { if (s.command.isBlank()) return "Step “$id” is a shell step but has no command." }
            else if (s.prompt.isBlank()) return "Step “$id” needs a prompt."
        }
        // A fan-out takes from a step of an EARLIER stage — the only output sure to be ready — and its numbers must be numbers.
        val earlier = HashSet<String>()
        for (stage in stages) {
            for (s in stage.steps) {
                val id = s.stepId.trim()
                val over = s.fanoutOver.trim()
                if (over.isNotEmpty()) {
                    val refs = WorkflowGraph.outputRefs(over)
                    if (refs.isEmpty()) return "Step “$id” fan-out source must be a {{id.output}} reference."
                    refs.firstOrNull { it !in earlier }?.let { return "Step “$id” fans out over “$it”, which isn't in an earlier stage." }
                    for ((label, text) in listOf("Max items" to s.fanoutMax, "Parallel children" to s.fanoutMaxParallel)) {
                        val t = text.trim()
                        if (t.isNotEmpty() && (t.toIntOrNull() ?: 0) < 1) return "Step “$id” — $label must be a number ≥ 1 (or empty for the default)."
                    }
                }
            }
            earlier += stage.steps.map { it.stepId.trim() }
        }
        return null
    }

    /** The stages as a spec: each step waits for all of the stage before it. What the draft carried and has no page for goes along. */
    fun build(): WorkflowSpec {
        val allIds = steps.map { it.stepId.trim() }.toSet()
        var previous = emptyList<String>()
        val out = ArrayList<WorkflowStep>()
        for (stage in stages) {
            for (d in stage.steps) out += d.toStep(previous.filter { it in allIds })
            previous = stage.steps.map { it.stepId.trim() }.filter { it.isNotEmpty() }
        }
        return WorkflowSpec(name = name.trim(), dir = dir.trim().ifEmpty { "~" }, steps = out, display = legacyDisplay, actions = actions, extra = extra)
    }

    /** The draft as its diagram: rows by stage, lines by what each prompt takes in. Only steps with a name of their own. */
    val graphNodes: List<GraphNode> get() {
        val out = ArrayList<GraphNode>()
        var previous = emptyList<String>()
        val seen = HashSet<String>()
        for (stage in stages) {
            for (s in stage.steps) {
                val id = s.stepId.trim()
                if (id.isEmpty() || !seen.add(id)) continue
                out += GraphNode(id, s.backend, "", previous, WorkflowGraph.outputRefs(s.prompt + " " + s.fanoutOver), s.isShell)
            }
            previous = stage.steps.map { it.stepId.trim() }.filter { it.isNotEmpty() }
        }
        return out
    }

    /** Which step prints the home card and where — from the draft itself, so that it follows the switch the moment it is turned. */
    val publicationNotice: PublicationNotice? get() {
        steps.firstOrNull { it.publishEnabled }?.let { s ->
            val custom = s.publishDir.trim()
            return PublicationNotice(s.stepId.trim(), PublicationTarget.archiveDir(name.trim(), custom), custom.isNotEmpty())
        }
        val legacy = legacyDisplay?.archiveDir?.trim().orEmpty()
        return if (legacy.isNotEmpty()) PublicationNotice("", legacy, true) else null
    }

    companion object {
        private val ID = Regex("^[A-Za-z0-9_-]+$")

        /** A new workflow: one step, for [backend], in [dir]. */
        fun fresh(dir: String, backend: AgentBackend) = WorkflowDraft(dir = dir, stages = listOf(DraftStage(1, listOf(DraftStep(2, "step1", backend)))), nextKey = 3)

        /**
         * A spec opened for editing. Its steps are put into stages by how far
         * down each has to wait — exact for a workflow that was written in
         * stages, and the nearest stages for one that was not. A run's own
         * folder is kept; a template's "~" means "put mine here" ([projectDir]).
         */
        fun from(spec: WorkflowSpec, projectDir: String): WorkflowDraft {
            var key = 1L
            val steps = spec.steps
            val stages = if (steps.isEmpty()) listOf(DraftStage(key++, listOf(DraftStep(key++, "step1")))) else {
                val ids = steps.map { it.id }.toSet()
                val byId = HashMap<String, WorkflowStep>().apply { for (s in steps) putIfAbsent(s.id, s) }
                val memo = HashMap<String, Int>()
                val visiting = HashSet<String>()
                fun layer(id: String): Int {
                    memo[id]?.let { return it }
                    if (!visiting.add(id)) return 0
                    val deps = byId[id]?.dependsOn.orEmpty().filter { it in ids && it != id }
                    val l = if (deps.isEmpty()) 0 else 1 + deps.maxOf { layer(it) }
                    visiting.remove(id)
                    memo[id] = l
                    return l
                }
                for (s in steps) layer(s.id)
                val buckets = List(memo.values.max() + 1) { ArrayList<WorkflowStep>() }
                for (s in steps) buckets[memo.getValue(s.id)] += s
                buckets.filter { it.isNotEmpty() }.map { bucket -> DraftStage(key++, bucket.map { DraftStep.importing(key++, it) }) }
            }
            // An empty `display` says nothing and is not carried as if it did.
            val display = spec.display?.takeIf { !it.collapseSections.isNullOrEmpty() || !it.archiveDir.isNullOrEmpty() }
            return WorkflowDraft(spec.name, spec.dir.takeIf { it.isNotEmpty() && it != "~" } ?: projectDir, stages, display, spec.actions, spec.extra, key)
        }
    }
}

/** A template of the person's own, as it is saved into the computer's library. */
object WorkflowTemplates {
    /** The file's text: the wrapper `templates list` knows — a name, a summary, the spec — keys in order, as the iOS app writes it. */
    fun json(spec: WorkflowSpec, summary: String = ""): String {
        val item = buildJsonObject { put("name", JsonPrimitive(spec.name)); put("summary", JsonPrimitive(summary)); put("spec", spec.toJson()) }
        return pretty.encodeToString(JsonElement.serializer(), sorted(item))
    }

    private val pretty = kotlinx.serialization.json.Json { prettyPrint = true; prettyPrintIndent = "  " }
    private fun sorted(e: JsonElement): JsonElement = when (e) {
        is JsonObject -> JsonObject(e.toSortedMap().mapValues { sorted(it.value) })
        is kotlinx.serialization.json.JsonArray -> kotlinx.serialization.json.JsonArray(e.map(::sorted))
        else -> e
    }
}

/**
 * When a schedule just made will first run — said by the COMPUTER's clock,
 * since "06:30" is its time and the phone is often somewhere else. Making a
 * schedule runs nothing: it registers, and the computer's own clock does every
 * printing.
 */
object ScheduleFirstIssue {
    /** Asks the computer the time. */
    const val CLOCK_COMMAND = "date +%H:%M"

    /** The clock a `date +%H:%M` answered with: the LAST line that reads as one (a greeting may come first). Null when none does. */
    fun clock(output: String): Pair<Int, Int>? {
        for (line in output.lines().asReversed()) {
            val p = line.trim().split(":").mapNotNull { it.toIntOrNull() }
            if (p.size == 2 && p[0] in 0..23 && p[1] in 0..59) return p[0] to p[1]
        }
        return null
    }

    /** Whether [hhmm] is still to come today by the clock [now]; if not, the first run is tomorrow's. */
    fun stillAheadToday(hhmm: String, now: Pair<Int, Int>): Boolean {
        val p = hhmm.split(":").mapNotNull { it.toIntOrNull() }
        return p.size == 2 && (p[0] > now.first || (p[0] == now.first && p[1] > now.second))
    }
}
