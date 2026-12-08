package app.pervio.core.workflow

import app.pervio.core.asObjects
import app.pervio.core.bool
import app.pervio.core.events.ToolCall
import app.pervio.core.parseJsonOrNull
import app.pervio.core.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import java.util.Base64

/**
 * The words the approval sheet uses for a call to one of the computer's own
 * workflow tools. The app supplies them in the person's language; nothing
 * here decides how a thing is said, only what is said.
 */
class ApprovalWords(
    val startWorkflow: String, val rerunWorkflow: String, val editSubscription: String, val recordFeedback: String,
    val labelTemplate: String, val labelDir: String, val labelSourceRun: String, val labelSubscription: String, val labelAction: String,
    val labelTime: String, val labelDays: String, val labelKeepRuns: String, val labelStatus: String, val labelPaper: String, val labelVerdict: String, val labelNote: String,
    val actionUpdate: String, val actionPause: String, val actionResume: String, val actionDelete: String, val actionCreate: String,
    val statusEnabled: String, val statusPaused: String,
    /** Monday first: the names of the seven days. */
    val weekdays: List<String>,
    /** "Custom workflow "%s"": one the agent wrote itself. */
    val specNamed: (String) -> String,
    /** "Workflow "%s"": a saved one the computer looked up. */
    val specSaved: (String) -> String,
    /** "Custom spec (%d chars)": one with no name to read. */
    val specSize: (Int) -> String,
    val specStep: (String) -> String,
    /** "Runs on the computer: %s" */
    val specRuns: (String) -> String,
    val specBefore: String, val specMenu: String,
    /** "The computer writes its result to: %s" */
    val specPublishes: (String) -> String,
    val specShelf: String,
    val specUnreadable: String, val specTooLong: String, val specTooMany: String,
    val tierRead: String, val tierAsk: String, val tierWrite: String, val tierAuto: String, val tierFull: String,
)

/**
 * What a workflow would DO — the rows the Allow/Deny sheet shows before one
 * is started from a conversation (the iOS app's WorkflowSpecDigest; security
 * reviews 2026-11-18 #2 and 2026-11-22 #2).
 *
 * A workflow's name is whatever the agent chose to call it: someone allowing
 * "tidy my notes" could not see that a step held full permissions, that it
 * ran in another folder, or that the computer's shell would run a line of the
 * agent's own writing. So the sheet lists it: every step, the permission each
 * holds, where it runs, every shell line.
 *
 * What is read here is the computer's copy where it sent one: its approval
 * tool resolves the call — a template looked up, its parameters filled in —
 * and sends the workflow as it would run ([ToolCall.shownSpec]); the start
 * then goes ahead only if what it is about to run is exactly that. Nothing the
 * agent says ABOUT a workflow is taken on trust.
 *
 * One rule keeps it honest: what cannot be shown whole cannot be allowed. A
 * spec the phone cannot read, a shell line too long to put on the sheet, a
 * workflow with more rows than a person would read — [Digest.readable] is
 * false, the sheet says why, and Allow is off.
 */
object WorkflowSpecDigest {
    /** The most characters of ONE shell line the sheet will show — all of them, or the workflow cannot be allowed. */
    const val LINE_CAP = 6000
    /** The most rows; past it the workflow cannot be allowed. */
    const val ROW_CAP = 400

    data class Digest(
        val rows: List<Pair<String, String>> = emptyList(),
        /** Everything the workflow would do is on the sheet. */
        val readable: Boolean = true,
        /** Why not, in the person's language. */
        val problem: String? = null,
    )

    /** [own]: the agent wrote this spec itself; false for a saved template, a named tool or a past run the computer looked up. */
    fun read(b64: String, words: ApprovalWords, own: Boolean = true): Digest {
        // Strict, as the computer's own reading of a spec is: no stray space, no line break, no missing padding.
        // Two readers that disagreed were how a sheet came to show a size while the computer ran the workflow.
        val spec = strictBase64(b64)?.let { parseJsonOrNull(it) as? JsonObject }
            ?: return Digest(listOf("Spec" to words.specSize(b64.length)), readable = false, problem = words.specUnreadable)

        val rows = ArrayList<Pair<String, String>>()
        var readable = true
        var problem: String? = null
        fun runs(line: String): String {
            if (line.length > LINE_CAP) {
                readable = false
                problem = words.specTooLong
                return words.specRuns(line.take(LINE_CAP) + " …(+${line.length - LINE_CAP})")
            }
            return words.specRuns(line)
        }

        val name = spec.str("name").orEmpty()
        rows += "Spec" to (if (name.isEmpty()) words.specSize(b64.length) else if (own) words.specNamed(name) else words.specSaved(name))
        // No folder named: it runs in the home folder.
        rows += words.labelDir to (spec.text("dir") ?: "~")
        spec.text("setup")?.let { rows += words.specBefore to runs(it) }

        // Every entry that is a step, each on its own: one that is not an object is passed over, as the computer passes it over.
        val steps = (spec["steps"] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList()
        for (s in steps) {
            val label = words.specStep(s.str("id") ?: "?")
            val dir = s.text("dir")?.let { " · $it" }.orEmpty()
            val command = s.text("command")
            if (command != null) {
                rows += label to (runs(command) + dir)
            } else {
                val backend = s.str("backend") ?: "claude"
                val tier = if (backend == "codex") s.str("sandbox") ?: "workspace-write" else s.str("perm") ?: "default"
                rows += label to ("$backend · ${tierWords(tier, words)}$dir")
            }
            for (key in listOf("setup", "verify")) s.text(key)?.let { rows += label to (runs(it) + " ($key)") }
            // A published step's output is a file the computer itself writes.
            val target = s.text("publish")
            if (target != null) rows += label to words.specPublishes(target)
            else if (s.bool("publish") == true) rows += label to words.specPublishes(words.specShelf)
        }
        for (a in (spec["actions"] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList()) {
            a.text("run")?.let { rows += words.specMenu to runs(it) }
        }
        if (rows.size > ROW_CAP) return Digest(rows.take(ROW_CAP), readable = false, problem = words.specTooMany)
        return Digest(rows, readable, problem)
    }

    /**
     * The workflow [call] would run, whatever tool it is a call to: the
     * computer's resolved copy when it sent one, else the spec in the call's
     * own arguments. Null when the call carries no workflow.
     */
    fun of(call: ToolCall, words: ApprovalWords): Digest? =
        (call.shownSpec ?: call.mcpInput?.get("spec_b64"))?.let { read(it, words, own = call.mcpInput?.get("spec_b64") != null) }

    /** Whether the sheet may offer Allow for [call]: not for a workflow it could not show whole. A call with no workflow in it is not held back. */
    fun canAllow(call: ToolCall, words: ApprovalWords): Boolean = of(call, words)?.readable ?: true

    /** A step's permission in plain words, with the agent's own word kept so it can be looked up. A word not known is shown as it is. */
    fun tierWords(tier: String, words: ApprovalWords): String = when (tier) {
        "plan", "read-only" -> "${words.tierRead} ($tier)"
        "default" -> "${words.tierAsk} ($tier)"
        "acceptEdits", "dontAsk", "workspace-write" -> "${words.tierWrite} ($tier)"
        "auto" -> "${words.tierAuto} ($tier)"
        "bypassPermissions", "danger-full-access" -> "${words.tierFull} ($tier)"
        else -> tier
    }

    /** The scale the computer holds a spec to; a word neither knows counts as the most. */
    fun power(tier: String): Int = when (tier) {
        "plan", "default", "read-only" -> 0
        "acceptEdits", "dontAsk", "auto", "workspace-write" -> 1
        else -> 2
    }

    private fun JsonObject.text(key: String): String? = str(key)?.takeIf { it.isNotBlank() }

    /** The text [b64] stands for, or null unless it is base64 with nothing else in it and its padding whole. */
    private fun strictBase64(b64: String): String? {
        if (b64.length % 4 != 0) return null
        return try {
            String(Base64.getDecoder().decode(b64), Charsets.UTF_8)
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}

/**
 * A call to one of the computer's own workflow tools (`mcp__perviotools__…`),
 * as the approval sheet shows it: in plain words, argument by argument, with
 * what the workflow would do — never a tool's raw name and a blob.
 */
class PervioToolCall private constructor(val call: ToolCall, /** "pervio_start", "pervio_run_nightly" … */ val tool: String, private val words: ApprovalWords) {
    /** What the sheet leads with ("Start workflow"). Null for a tool this app does not know: it is shown by its own name instead of a guess. */
    val verb: String? = when {
        tool == "pervio_start" -> words.startWorkflow
        tool == "pervio_rerun" -> words.rerunWorkflow
        tool == "pervio_schedule" -> words.editSubscription
        tool == "pervio_feedback" -> words.recordFeedback
        // A template's own named tool starts a workflow too.
        tool.startsWith("pervio_run_") -> words.startWorkflow
        else -> null
    }

    /** The workflow this call would run, read for the sheet. */
    val digest: WorkflowSpecDigest.Digest? = WorkflowSpecDigest.of(call, words)

    /** Starting, running again and making a schedule use the plan's allowance: said before it is allowed. */
    val spendsQuota: Boolean get() = when {
        tool == "pervio_start" || tool == "pervio_rerun" -> true
        tool == "pervio_schedule" -> call.mcpInput?.get("action") == "create"
        else -> tool.startsWith("pervio_run_")
    }

    /**
     * The call, row by row. Known arguments get plain labels and values;
     * anything else is still shown (cut at 200), so nobody allows arguments
     * they could not see. The spec is broken down into what the workflow
     * would do, never shown raw.
     */
    val rows: List<Pair<String, String>> get() {
        val rest = LinkedHashMap(call.mcpInput ?: emptyMap())
        val rows = ArrayList<Pair<String, String>>()
        fun take(key: String, label: String, map: (String) -> String = { it }) {
            val v = rest.remove(key)?.takeIf { it.isNotEmpty() } ?: return
            rows += label to map(v)
        }
        take("template", words.labelTemplate)
        take("dir", words.labelDir)
        take("runId", words.labelSourceRun)
        take("id", words.labelSubscription)
        take("action", words.labelAction) { mapOf("update" to words.actionUpdate, "pause" to words.actionPause, "resume" to words.actionResume,
            "delete" to words.actionDelete, "create" to words.actionCreate)[it] ?: it }
        take("time", words.labelTime)
        take("days", words.labelDays, ::weekdayList)
        take("keepRuns", words.labelKeepRuns)
        take("enabled", words.labelStatus) { if (it == "true") words.statusEnabled else words.statusPaused }
        take("arxiv_id", words.labelPaper)
        take("verdict", words.labelVerdict)
        take("note", words.labelNote)
        rest.remove("spec_b64")
        // A named tool's own arguments, before what they turn into.
        for (key in rest.keys.sorted()) rest[key]?.takeIf { it.isNotEmpty() }?.let { rows += key to it.take(200) }
        digest?.let { rows += it.rows }
        return rows
    }

    /** "1, 3, 5" (Monday is 1) as the days' names; anything that is not that stays as it was written. */
    private fun weekdayList(s: String): String {
        val parts = s.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        val named = parts.mapNotNull { it.toIntOrNull()?.let { n -> words.weekdays.getOrNull(n - 1) } }
        return if (named.isNotEmpty() && named.size == parts.size) named.joinToString(" ") else s
    }

    companion object {
        private const val PREFIX = "mcp__perviotools__"

        /** [call] as one of the computer's workflow tools, or null when it is any other tool. */
        fun of(call: ToolCall, words: ApprovalWords): PervioToolCall? =
            if (call.name.startsWith(PREFIX)) PervioToolCall(call, call.name.removePrefix(PREFIX), words) else null
    }
}
