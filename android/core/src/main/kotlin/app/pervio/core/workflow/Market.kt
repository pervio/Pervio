package app.pervio.core.workflow

import app.pervio.core.int
import app.pervio.core.obj
import app.pervio.core.parseJsonOrNull
import app.pervio.core.sessions.AgentBackend
import app.pervio.core.str
import app.pervio.core.strings
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject

/**
 * A workflow on the market's shelves (the iOS app's WorkflowMarketItem): a
 * spec with a title, who it is from and a line about it. What the person is
 * told about it — what it may do, whether it prints a home card — is worked
 * out from the spec by the same rules every time, so a workflow pasted in from
 * somewhere is judged exactly as one of the person's own is.
 */
data class MarketItem(
    val id: String,
    val title: String,
    val author: String = "",
    val summary: String = "",
    val tags: List<String> = emptyList(),
    val spec: WorkflowSpec,
    /** "HH:MM" on a template that is MEANT to run daily. */
    val suggestedTime: String? = null,
    val category: String = "",
    val version: Int = 1,
) {
    /** The agents it uses, each once, in the order they first appear. */
    val backends: List<AgentBackend> get() = spec.steps.map { it.backend }.distinct()

    /**
     * What it may do, in sentences. Judged by how each step would really run,
     * not by what is written: a Codex step that names no sandbox runs able to
     * write the folder, and a Claude step that names no permission asks before
     * each edit — which, unwatched, means it edits nothing.
     */
    val warnings: List<String> get() {
        val steps = spec.steps
        fun sandbox(s: WorkflowStep) = s.sandbox ?: "workspace-write"
        fun perm(s: WorkflowStep) = s.perm ?: "default"
        val w = ArrayList<String>()
        if (steps.any { it.backend == AgentBackend.Claude && perm(it) == "bypassPermissions" }) w += "A step runs Claude in Bypass (yolo) mode — it can run anything without asking."
        if (steps.any { it.backend == AgentBackend.Codex && sandbox(it) == "danger-full-access" }) w += "A step runs Codex with full access (no sandbox)."
        if (steps.any { !it.verify.isNullOrBlank() }) w += "A step has a verify command that runs in your server's shell — read it before running."
        if (steps.any { it.isCommand }) w += "A step runs a shell command on your server (no agent) — read it before running."
        if (steps.any { it.allowNetwork == true }) w += "A step reaches the internet (WebFetch) to fetch a URL / API."
        if (steps.any { it.fanout != null }) w += "A step fans out — one child agent turn per list item, so cost scales with the list."
        if (steps.any { it.allowDispatch == true }) w += "A step may spawn helper agents (pervio-dispatch) — extra agent turns, budget-capped."
        if (steps.any { s -> if (s.backend == AgentBackend.Codex) sandbox(s) != "read-only" else perm(s) == "acceptEdits" || perm(s) == "bypassPermissions" })
            w += "Some steps can edit files and run commands in the working directory."
        return w
    }

    /** Nothing above applies: every step only reads. */
    val isReadOnly: Boolean get() = warnings.isEmpty()

    /** It keeps dated issues: subscribed to once, read on the home page. Everything else is something to run when it is wanted. */
    val isPublication: Boolean get() = spec.publishes

    /** The time a one-tap subscribe is set for: the template's own, or the shared default — one answer for the row, the page and the schedule. */
    val subscribeTime: String get() = suggestedTime ?: PublicationTarget.DEFAULT_DAILY_TIME

    /** A step runs with no limits at all: nothing about this workflow unlocks until the person has said they read every step. */
    val needsAcknowledgement: Boolean get() = spec.steps.any { it.perm == "bypassPermissions" || it.sandbox == "danger-full-access" }

    val scheduleName: String get() = spec.scheduleName

    /**
     * The library file an installed copy is kept in. Made from the item's id,
     * never from its workflow's name: most names are Chinese, which all come
     * out as "workflow" — every install would land on the one file.
     */
    val templateFile: String get() = Workflows.templateSlug(id) + ".json"

    /** That file's text: the wrapper the library knows — a name, a line about it, the spec. */
    val templateJson: String get() = WorkflowTemplates.json(spec, summary)

    /** The shape drawn on its page: each step, what it waits for, whose output its words take in. */
    val graphNodes: List<GraphNode> get() = spec.steps.map {
        GraphNode(it.id, it.backend, "", it.dependsOn, WorkflowGraph.outputRefs(it.prompt + " " + it.fanout?.over.orEmpty()), it.isCommand)
    }

    fun toJson(): JsonObject = buildJsonObject {
        put("id", JsonPrimitive(id)); put("title", JsonPrimitive(title)); put("author", JsonPrimitive(author)); put("summary", JsonPrimitive(summary))
        put("tags", buildJsonArray { tags.forEach { add(JsonPrimitive(it)) } }); put("spec", spec.toJson())
        suggestedTime?.let { put("suggestedTime", JsonPrimitive(it)) }
        put("category", JsonPrimitive(category)); put("version", JsonPrimitive(version))
    }

    sealed interface Imported {
        data class Ok(val item: MarketItem) : Imported
        data class Refused(val why: String) : Imported
    }

    companion object {
        private val STEP_ID = Regex("^[A-Za-z0-9_-]+$")

        /**
         * A workflow pasted in as text: a whole market item, or a bare spec
         * (given a title and marked as imported). Checked only for what would
         * make it nonsense — the computer and the editor check again. What
         * matters is that it comes out as an item: its page then says what it
         * may do, before anything about it can be run.
         */
        fun import(text: String, newId: () -> String = { "shared-" + java.util.UUID.randomUUID().toString().take(8).lowercase() }): Imported {
            val o = parseJsonOrNull(text.trim()) as? JsonObject
            val asItem = o?.obj("spec")?.let(WorkflowSpec::from)?.takeIf { it.steps.isNotEmpty() }
            val asSpec = if (asItem == null && o != null && o["steps"] is JsonArray) WorkflowSpec.from(o).takeIf { it.steps.isNotEmpty() } else null
            val item = when {
                asItem != null && o != null -> MarketItem(o.str("id") ?: newId(), o.str("title") ?: asItem.name.ifEmpty { "Shared workflow" },
                    o.str("author").orEmpty().ifEmpty { "imported" }, o.str("summary").orEmpty(), o.strings("tags") ?: emptyList(), asItem, o.str("suggestedTime"),
                    o.str("category").orEmpty(), o.int("version") ?: 1)
                asSpec != null -> MarketItem(newId(), asSpec.name.ifEmpty { "Shared workflow" }, "imported", "Imported from JSON.", listOf("imported"), asSpec)
                else -> return Imported.Refused("Couldn't read a workflow from that JSON — expected a market item or a spec with steps.")
            }
            val ids = item.spec.steps.map { it.id }
            if (ids.toSet().size != ids.size) return Imported.Refused("Duplicate step ids.")
            if (!ids.all { STEP_ID.matches(it) }) return Imported.Refused("A step id contains invalid characters.")
            if ("item" in ids) return Imported.Refused("“item” is a reserved step id.")
            if (!item.spec.steps.all { s -> s.dependsOn.all { it in ids } }) return Imported.Refused("A step depends on an id that doesn't exist.")
            return Imported.Ok(item)
        }
    }
}

/** It keeps dated issues: a step that publishes, or the older `display.archiveDir`. */
val WorkflowSpec.publishes: Boolean get() = steps.any { it.publishEnabled } || !display?.archiveDir.isNullOrEmpty()

/** One of the person's own templates prints a home card. A playbook has no spec, and a file that did not parse has none to judge. */
val ServerTemplate.isPublication: Boolean get() = ok && !isPlaybook && spec?.publishes == true

/**
 * A template of the computer's library as a market item, so that it gets the
 * same keys as any other — above all Subscribe, and the check for "already
 * subscribed" that goes with it. Known by its FILE, never by its workflow's
 * name: two templates may share a name.
 */
val ServerTemplate.marketItem: MarketItem? get() {
    val spec = spec?.takeIf { ok && !isPlaybook } ?: return null
    return MarketItem("tpl-$file", name.ifEmpty { file }, "me", summary.orEmpty(), emptyList(), spec, suggestedTime)
}

/** What the market can honestly say about ONE row's subscription. */
sealed interface SubscriptionState {
    /** Nothing on the computer runs under this row's schedule name. */
    data object None : SubscriptionState
    /** This row IS that subscription. */
    data object Subscribed : SubscriptionState
    /** A schedule runs under the name, but [sharedBy] rows want that same name: it cannot be said to be this one's. */
    data class NameTaken(val sharedBy: Int) : SubscriptionState
    /** The row's spec has no name, so its schedule would carry the name every nameless workflow carries: a match proves nothing. */
    data object UnnamedBucket : SubscriptionState
}

/** Why a row cannot be subscribed to, when it is not already: what its key says instead of "Subscribe". */
sealed interface SubscribeBlock {
    /** Several rows want the schedule's name: rename one. */
    data object NameConflict : SubscribeBlock
    /** It has no name of its own: give it one. */
    data object NameFirst : SubscribeBlock
    /** The computer has no such agent: a subscription would only schedule failures. */
    data class AgentMissing(val agent: AgentBackend) : SubscribeBlock
}

/** What a spec says about how its report is shown, for the line of chips on its page. Nothing set, nothing shown. */
data class Presentation(val publishDir: String?, val folds: List<String>, val actions: Int) {
    val isEmpty: Boolean get() = publishDir == null && folds.isEmpty() && actions == 0
}

/** The market's rules about subscriptions (the iOS app's WorkflowMarketServerState, the part that decides). */
object Market {
    /** The rows that could own a schedule: the person's own templates that keep dated issues. */
    fun subscribable(templates: List<ServerTemplate>): List<MarketItem> = templates.filter { it.isPublication }.mapNotNull { it.marketItem }

    /** The two shelves, by the one judgment the chip on a row reads too. A file that did not parse stays in sight, on the second. */
    fun publications(templates: List<ServerTemplate>): List<ServerTemplate> = templates.filter { it.isPublication }
    fun capabilities(templates: List<ServerTemplate>): List<ServerTemplate> = templates.filter { !it.isPublication }

    /** A template that cannot be used: a playbook with no text, a workflow whose file did not parse. */
    fun isBroken(t: ServerTemplate): Boolean = if (t.isPlaybook) !t.isUsablePlaybook else !(t.ok && t.spec != null)

    /** What stands in the way of subscribing to [item], or null. A row that IS the subscription is blocked by nothing: its key says so. */
    fun block(state: SubscriptionState, item: MarketItem, has: ((AgentBackend) -> Boolean)?): SubscribeBlock? = when (state) {
        is SubscriptionState.NameTaken -> SubscribeBlock.NameConflict
        SubscriptionState.UnnamedBucket -> SubscribeBlock.NameFirst
        SubscriptionState.None, SubscriptionState.Subscribed -> missingAgent(item, has)?.let { SubscribeBlock.AgentMissing(it) }
    }

    fun presentation(spec: WorkflowSpec): Presentation =
        Presentation(spec.publicationNotice?.archiveDir, spec.display?.collapseSections.orEmpty(), spec.actions?.size ?: 0)

    /** The word on a step's card for how it runs: a shell line, Codex's sandbox, or Claude's permission — the one it would really run under. */
    fun modeLabel(step: WorkflowStep): String = when {
        step.isCommand -> "shell"
        step.backend == AgentBackend.Codex -> step.sandbox ?: "workspace-write"
        else -> step.perm ?: "default"
    }

    /**
     * A schedule's name is not who it belongs to. With two templates both
     * called the same, subscribing one would answer "yes" for the other and
     * grey out its key for good — so a name shared by several rows is said to
     * be taken, not theirs; and a nameless row is told to get a name first.
     * [made]: the rows subscribed from this page, by id, which need no working out.
     */
    fun subscriptionState(item: MarketItem, schedules: List<WorkflowSchedule>, rows: List<MarketItem>, made: Set<String> = emptySet()): SubscriptionState {
        if (item.id in made) return SubscriptionState.Subscribed
        if (schedules.none { it.name == item.scheduleName }) return SubscriptionState.None
        if (item.spec.name.isBlank()) return SubscriptionState.UnnamedBucket
        val rivals = rows.count { it.isPublication && it.scheduleName == item.scheduleName && it.id != item.id }
        return if (rivals == 0) SubscriptionState.Subscribed else SubscriptionState.NameTaken(rivals + 1)
    }

    /** The spec a subscription or a run is made from: a template's "~" means the person's own folder on this computer, and a nameless one takes its schedule's name. */
    fun specFor(item: MarketItem, projectDir: String): WorkflowSpec =
        item.spec.copy(dir = item.spec.dir.takeIf { it.isNotEmpty() && it != "~" } ?: projectDir, name = item.spec.name.ifEmpty { item.scheduleName })

    /** The first agent this workflow needs that the computer does not have; null when all are there, or when nothing is known. */
    fun missingAgent(item: MarketItem, has: ((AgentBackend) -> Boolean)?): AgentBackend? = if (has == null) null else item.backends.firstOrNull { !has(it) }
}
