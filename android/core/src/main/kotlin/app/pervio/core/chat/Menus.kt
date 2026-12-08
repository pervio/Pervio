package app.pervio.core.chat

import app.pervio.core.bool
import app.pervio.core.double
import app.pervio.core.obj
import app.pervio.core.objects
import app.pervio.core.parseJsonOrNull
import app.pervio.core.sessions.AgentBackend
import app.pervio.core.sessions.SessionService
import app.pervio.core.str
import app.pervio.core.strings
import kotlinx.serialization.json.JsonObject

/** One model a conversation can be run on: what is passed to the agent, and how the row reads. */
data class ModelChoice(val value: String, val label: String)

/** A Codex model with what Codex's own table says of it: its reasoning levels, its default, its faster tier. */
data class CodexModelChoice(
    val value: String, val label: String,
    val efforts: List<String> = emptyList(), val defaultEffort: String = "",
    val fast: FastTier? = null,
)

data class FastTier(val id: String, val name: String, val description: String)

data class EffortChoice(val value: String, val label: String)

/**
 * One of Antigravity's models as the phone shows it. `agy models` lists a
 * model once for each effort it runs at ("gemini-4-neon-high", "Gemini 4 Neon
 * (High)"); the computer groups those rows (`_pervio_agy.families`) and the
 * phone offers two choices, the model and its effort, as for the other
 * agents. What is asked of agy is always one of the ids it printed: a family
 * with [efforts] stands for those ids, a family without is a row of its own
 * ([key] is then its id). Mirrors the iOS app's AntigravityFamily; the cases
 * both apps are held to are in AntigravityFamiliesCases.json.
 */
data class AntigravityFamily(val key: String, val name: String, val first: String, val efforts: List<Effort>) {
    data class Effort(val level: String, val id: String)

    /**
     * The id to ask for when this family is picked while [current] is in use:
     * the effort in use is kept where this model has it, else the one agy
     * lists first; a row of its own is its own id.
     */
    fun pick(current: String, families: List<AntigravityFamily>): String {
        if (efforts.isEmpty()) return key
        val level = locate(current, families)?.second.orEmpty()
        return (efforts.firstOrNull { it.level == level } ?: efforts.firstOrNull { it.level == first } ?: efforts[0]).id
    }

    companion object {
        /** agy's own `--effort` values, weakest first — what can be asked for when no model is picked. */
        val LEVELS = listOf("low", "medium", "high", "xhigh", "max")

        /** Which family [model] belongs to, and at which effort ("" for a row of its own). Null for "" and for an id typed by hand. */
        fun locate(model: String, families: List<AntigravityFamily>): Pair<AntigravityFamily, String>? {
            if (model.isEmpty()) return null
            for (f in families) {
                if (f.efforts.isEmpty()) { if (f.key == model) return f to "" }
                else f.efforts.firstOrNull { it.id == model }?.let { return f to it.level }
            }
            return null
        }

        /** The efforts that can be chosen for [model]: its family's; every level for "" (no model picked); none for a row of its own or an unknown id. */
        fun levels(model: String, families: List<AntigravityFamily>): List<String> =
            if (model.isEmpty()) LEVELS else locate(model, families)?.first?.efforts?.map { it.level }.orEmpty()

        /** The id for the same model at another effort; unchanged when the model has no such effort (or is in no family). */
        fun model(current: String, level: String, families: List<AntigravityFamily>): String =
            locate(current, families)?.first?.efforts?.firstOrNull { it.level == level }?.id ?: current
    }
}

/**
 * The menus a conversation's settings offer, as the computer lists them
 * (`pervio-orchestrate models`): its Claude's own model table, Codex's, the
 * Cursor account's, the Antigravity account's, and the reasoning levels. Mirrors the iOS app's
 * ModelMenuStore, built-in lists included — what is shown before any computer
 * has answered, and by one whose scripts are too old to.
 */
data class ModelMenu(
    val claude: List<ModelChoice> = BUILTIN_CLAUDE,
    val codex: List<CodexModelChoice> = BUILTIN_CODEX,
    val cursor: List<ModelChoice> = BUILTIN_CURSOR,
    /** The account's own list from `agy models`; with none listed, Antigravity's own default is all there is to pick. */
    val antigravity: List<ModelChoice> = BUILTIN_ANTIGRAVITY,
    /** The same list as families (a model, then its effort); empty when the computer's scripts do not say, and the flat list is then what is shown. */
    val antigravityFamilies: List<AntigravityFamily> = emptyList(),
    val claudeEfforts: List<EffortChoice> = ALL_EFFORTS,
    /**
     * For a workflow's steps only: names the computer turns into a model when
     * the workflow runs ("flagship", "fast"), so a workflow kept for months
     * follows the models as they change. A conversation is never offered these.
     */
    val tiers: List<ModelChoice> = BUILTIN_TIERS,
    val recommended: String = RECOMMENDED,
    /** The computer's own Codex speed setting ("priority" is Fast) and config model: what a conversation that chose nothing runs with. */
    val codexServiceTier: String = "",
    val codexDefaultModel: String = "",
) {
    /** The reasoning levels Codex lists for [model] — the model's own, or every known one when it lists none. */
    fun codexEfforts(model: String): List<EffortChoice> {
        val own = codex.firstOrNull { it.value == model }?.efforts.orEmpty()
        val levels = own.ifEmpty { CODEX_EFFORTS }
        return listOf(EffortChoice("", "Default")) + levels.filter { it.isNotEmpty() }.map { EffortChoice(it, effortLabel(it)) }
    }

    /**
     * This menu with what [output] says taken over it, or null when it says
     * nothing usable. A section the answer leaves out (or leaves empty) keeps
     * what it had.
     */
    fun taking(output: String): ModelMenu? {
        val root = parseJsonOrNull(SessionService.extractJson(output)) as? JsonObject ?: return null
        val chat = root.obj("chat") ?: return null
        var touched = false
        var next = this
        chat.objects("claude")?.takeIf { it.isNotEmpty() }?.let { rows ->
            next = next.copy(claude = rows.mapNotNull(::choice) + ModelChoice("", "Account default (empty)")); touched = true
        }
        chat.objects("codex")?.takeIf { it.isNotEmpty() }?.let { rows ->
            next = next.copy(codex = listOf(CodexModelChoice("", "Codex config default (empty)")) + rows.mapNotNull { o ->
                val c = choice(o) ?: return@mapNotNull null
                val fast = o.obj("fast")?.let { f -> f.str("id")?.let { FastTier(it, f.str("name") ?: "Fast", f.str("description") ?: "") } }
                CodexModelChoice(c.value, c.label, o.strings("efforts") ?: emptyList(), o.str("defaultEffort") ?: "", fast)
            }); touched = true
        }
        chat.objects("cursor")?.takeIf { it.isNotEmpty() }?.let { rows ->
            next = next.copy(cursor = listOf(ModelChoice("", "Cursor auto (empty)")) + rows.mapNotNull(::choice).filter { it.value != "auto" }); touched = true
        }
        // An empty list is an answer too (not signed in, or no agy on this computer): the menu goes back to the
        // default alone, it does not keep another computer's models.
        chat.objects("antigravity")?.let { rows ->
            // The families go with the list they were made from: a computer that sends the list without them
            // (older scripts) clears them too.
            next = next.copy(antigravity = BUILTIN_ANTIGRAVITY + rows.mapNotNull(::choice).filter { it.value.isNotEmpty() },
                antigravityFamilies = chat.objects("antigravityFamilies").orEmpty().mapNotNull(::family)); touched = true
        }
        chat.strings("claudeEfforts")?.takeIf { it.isNotEmpty() }?.let { levels ->
            next = next.copy(claudeEfforts = effortMenu(levels)); touched = true
        }
        chat.str("codexServiceTier")?.let { next = next.copy(codexServiceTier = it); touched = true }
        chat.str("codexDefaultModel")?.let { next = next.copy(codexDefaultModel = it); touched = true }
        chat.str("recommended")?.takeIf { it.isNotEmpty() }?.let { next = next.copy(recommended = it); touched = true }
        // What each tier stands for today, as the computer's own table has it.
        root.obj("tiers")?.takeIf { it.isNotEmpty() }?.let { t ->
            val order = listOf("frontier", "flagship", "balanced", "fast")
            val names = order.filter { it in t } + t.keys.filter { it !in order }.sorted()
            next = next.copy(tiers = names.map { ModelChoice(it, "$it — today: ${t.str(it).orEmpty()}") }); touched = true
        }
        return if (touched) next else null
    }

    companion object {
        val BUILTIN_TIERS = listOf(
            ModelChoice("frontier", "frontier — the hardest calls only (own quota, top price)"),
            ModelChoice("flagship", "flagship — deep judgement (server picks today's best)"),
            ModelChoice("balanced", "balanced — bulk reading & scoring"),
            ModelChoice("fast", "fast — cheap mechanical turns"),
        )
        const val RECOMMENDED = "claude-opus-5"

        val ALL_EFFORTS = listOf(
            EffortChoice("", "Default"), EffortChoice("low", "Low"), EffortChoice("medium", "Medium"), EffortChoice("high", "High"),
            EffortChoice("xhigh", "Extra high"), EffortChoice("max", "Max"), EffortChoice("ultracode", "Ultracode (xhigh + workflows)"),
        )
        /** Codex's whole enum; what a model really supports comes from its own table. */
        val CODEX_EFFORTS = listOf("none", "minimal", "low", "medium", "high", "xhigh", "max", "ultra")

        val BUILTIN_CLAUDE = listOf(
            ModelChoice("claude-opus-5", "claude-opus-5 — recommended"),
            ModelChoice("claude-fable-5-1", "claude-fable-5-1 — most capable, own quota"),
            ModelChoice("claude-sonnet-5", "claude-sonnet-5"),
            ModelChoice("claude-haiku-4-5-20251001", "claude-haiku-4-5-20251001"),
            ModelChoice("opus", "opus / sonnet / haiku (server alias)"),
            ModelChoice("", "Account default (empty)"),
        )
        val BUILTIN_CODEX = listOf(
            CodexModelChoice("", "Codex config default (empty)"),
            CodexModelChoice("gpt-5.6-sol", "gpt-5.6-sol — frontier"),
            CodexModelChoice("gpt-6-astra", "gpt-6-astra — new (Sep 2026), pick per conversation"),
            CodexModelChoice("gpt-5.6-terra", "gpt-5.6-terra — balanced everyday"),
            CodexModelChoice("gpt-5.6-luna", "gpt-5.6-luna — fast, affordable"),
        )
        /** Nothing is built in: which models an account has is the account's business. */
        val BUILTIN_ANTIGRAVITY = listOf(ModelChoice("", "Antigravity default (empty)"))
        val BUILTIN_CURSOR = listOf(
            ModelChoice("", "Cursor auto (empty)"),
            ModelChoice("gpt-5.3-codex", "gpt-5.3-codex — Codex 5.3"),
            ModelChoice("composer-2.5", "composer-2.5 — Composer 2.5"),
            ModelChoice("claude-opus-5-thinking-high", "claude-opus-5-thinking-high"),
            ModelChoice("gpt-5.6-sol-high", "gpt-5.6-sol-high"),
        )

        /** One family as the computer sends it; a row that does not say what it is (no key, an effort without an id) is left out. */
        private fun family(o: JsonObject): AntigravityFamily? {
            val key = o.str("key")?.takeIf { it.isNotEmpty() } ?: return null
            val efforts = o.objects("efforts").orEmpty().mapNotNull { e ->
                val level = e.str("level")?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                val id = e.str("id")?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                AntigravityFamily.Effort(level, id)
            }
            return AntigravityFamily(key, o.str("name")?.takeIf { it.isNotEmpty() } ?: key, o.str("first").orEmpty(), efforts)
        }

        private fun choice(o: JsonObject): ModelChoice? {
            val id = o.str("id") ?: return null
            val note = (o.str("note") ?: "").trim()
            return ModelChoice(id, if (note.isEmpty()) id else "$id — $note")
        }

        fun effortLabel(value: String): String =
            ALL_EFFORTS.firstOrNull { it.value == value }?.label ?: value.replaceFirstChar { it.uppercase() }

        /** Default first, Pervio's own ultracode last, a level the tool added and nobody named yet shown capitalised. */
        fun effortMenu(levels: List<String>): List<EffortChoice> =
            listOf(ALL_EFFORTS[0]) + levels.filter { it.isNotEmpty() && it != "ultracode" }.map { EffortChoice(it, effortLabel(it)) } +
                ALL_EFFORTS.filter { it.value == "ultracode" }

        /**
         * A model's id as a title: "claude-fable-5-2" reads "Fable 5.2", and a
         * 1M-context variant says so.
         */
        fun prettyModel(raw: String): String {
            val oneM = raw.contains("[1m]")
            val parts = raw.replace("[1m]", "").replace("claude-", "").split('-').filter { it.isNotEmpty() }
            val name = parts.firstOrNull()?.lowercase()?.replaceFirstChar { it.uppercase() } ?: "Claude"
            val version = parts.drop(1).take(2).joinToString(".")
            return (if (version.isEmpty()) name else "$name $version") + if (oneM) " · 1M" else ""
        }
    }
}

/**
 * How much of a plan's allowance is used — ONE agent's, never a mix
 * (`pervio-sessions usage`). Claude Code's are the five-hour and seven-day
 * windows and any pool a model has of its own; Codex's is its plan's week.
 */
data class Usage(
    val fiveHour: Window? = null, val sevenDay: Window? = null, val scoped: List<Pool> = emptyList(),
    val weekly: Window? = null, val plan: String? = null,
    /** The computer answered from an old cache: real numbers, an old clock. */
    val stale: Boolean = false,
) {
    data class Window(val percent: Double?, val resetsAt: String?)
    data class Pool(val name: String, val percent: Double?, val resetsAt: String?, val critical: Boolean)

    /**
     * Only the pools that are [backend]'s, or null when none are. A percentage
     * under a conversation reads as a fact about THAT conversation: an older
     * computer answers with Claude's numbers whoever asked, and those must not
     * sit under a Codex title.
     */
    fun poolsFor(backend: AgentBackend): Usage? = when (backend) {
        AgentBackend.Claude -> if (fiveHour != null || sevenDay != null || scoped.isNotEmpty()) copy(weekly = null, plan = null) else null
        AgentBackend.Codex -> if (weekly != null) Usage(weekly = weekly, plan = plan, stale = stale) else null
        AgentBackend.Cursor, AgentBackend.Antigravity -> null
    }

    companion object {
        fun read(output: String): Usage? {
            val o = parseJsonOrNull(SessionService.extractJson(output)) as? JsonObject ?: return null
            fun window(key: String) = o.obj(key)?.let { Window(it.double("utilization"), it.str("resets_at")) }
            val usage = Usage(
                fiveHour = window("five_hour"), sevenDay = window("seven_day"),
                scoped = o.objects("scoped")?.mapNotNull { p ->
                    p.str("name")?.let { Pool(it, p.double("percent"), p.str("resets_at"), p.str("severity") == "critical") }
                } ?: emptyList(),
                weekly = window("weekly"), plan = o.str("plan"), stale = o.bool("stale") == true,
            )
            return usage.takeIf { it.fiveHour != null || it.sevenDay != null || it.scoped.isNotEmpty() || it.weekly != null }
        }
    }
}
