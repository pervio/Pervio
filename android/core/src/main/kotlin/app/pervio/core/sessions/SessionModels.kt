package app.pervio.core.sessions

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Which agent a conversation belongs to. An older computer that says nothing means Claude. */
@Serializable
enum class AgentBackend {
    @SerialName("claude") Claude,
    @SerialName("codex") Codex,
    @SerialName("cursor") Cursor,
    /** Google's Antigravity CLI, `agy` (2026-12-07). Its output is turned into Claude Code's on the computer, like Cursor's. */
    @SerialName("antigravity") Antigravity,
}

/** A folder that has conversations in it. Mirrors a row of `pervio-sessions projects`. */
@Serializable
data class ProjectInfo(
    val path: String = "",
    val sessions: Int = 0,
    /** Unix seconds. */
    val modified: Long = 0,
)

/** A folder on the home page: [ProjectInfo] with its newest conversations. */
@Serializable
data class HomeProject(
    val path: String = "",
    val sessions: Int = 0,
    val modified: Long = 0,
    val recent: List<SessionSummary> = emptyList(),
) {
    val name: String get() = path.trimEnd('/').substringAfterLast('/').ifEmpty { path }
}

/**
 * The home page in one answer (`pervio-sessions home`): the folders worked in
 * most recently, each with its newest conversations, and the conversations
 * held directly in the default folder — the ones started from the home page
 * without choosing a project. The default folder never lists itself among the
 * folders; its pinned conversations ride along past the limit.
 */
@Serializable
data class HomeFeed(
    /** The default folder as the computer spells it (whole, not from home). */
    val dir: String = "",
    val projects: List<HomeProject> = emptyList(),
    val recent: List<SessionSummary> = emptyList(),
)

/** One past conversation. Mirrors a row of `pervio-sessions list`. */
@Serializable
data class SessionSummary(
    val id: String,
    /** The first thing the person said in it; shown as its title. */
    val preview: String = "",
    val modified: Long = 0,
    val bytes: Long = 0,
    val backend: AgentBackend? = null,
    val pinned: Boolean? = null,
    val pinnedAt: Long? = null,
    val group: String? = null,
    /** The name the person gave it; the list calls this field `title`. */
    @SerialName("title") val customTitle: String? = null,
    val dirs: List<String>? = null,
) {
    val agent: AgentBackend get() = backend ?: AgentBackend.Claude
    val title: String get() = customTitle?.takeIf { it.isNotEmpty() } ?: preview.ifEmpty { "(no preview)" }
}

/**
 * A file a folder's agents read on their own — CLAUDE.md, AGENTS.md, a rules
 * file, Claude's memory for the folder. Mirrors a row of `pervio-sessions project-docs`.
 */
@Serializable
data class ProjectDoc(
    val path: String = "",
    /** claude-md | agents-md | rules | cursor-rules | memory */
    val kind: String = "",
    val name: String = "",
    val bytes: Long = 0,
) {
    val isMemory: Boolean get() = kind == "memory"

    /** Which agents read a file of this kind by themselves. */
    val readBy: List<AgentBackend>
        get() = when (kind) {
            "claude-md", "rules", "memory" -> listOf(AgentBackend.Claude)
            "agents-md" -> listOf(AgentBackend.Codex, AgentBackend.Cursor)
            "cursor-rules" -> listOf(AgentBackend.Cursor)
            else -> emptyList()
        }
}

/** A conversation that mentions what was searched for. Mirrors a row of `pervio-sessions search`. */
@Serializable
data class SessionSearchHit(
    /** The folder it was held in. */
    val project: String = "",
    val id: String = "",
    val backend: AgentBackend? = null,
    val modified: Long = 0,
    /** The words around the first place it is mentioned. */
    val snippet: String = "",
    val preview: String = "",
) {
    val agent: AgentBackend get() = backend ?: AgentBackend.Claude
    val projectName: String get() = project.trimEnd('/').substringAfterLast('/')

    /** The same conversation as a row of a list, so a hit is handed over the way a browsed one is. */
    val summary: SessionSummary get() = SessionSummary(id = id, preview = preview, modified = modified, backend = backend)
}

/**
 * The rows as a list shows them: the pinned ones first, the latest pinned on
 * top, then the rest newest first. A member of a group is not listed by
 * itself — the group is its row.
 */
fun List<SessionSummary>.forListing(): List<SessionSummary> {
    val loose = filter { it.group == null }
    val (pinned, rest) = loose.partition { it.pinned == true }
    return pinned.sortedByDescending { it.pinnedAt ?: 0 } + rest.sortedByDescending { it.modified }
}

/** How everything the scripts print is read: a field this build does not know is skipped, not an error. */
val PervioJson: Json = Json {
    ignoreUnknownKeys = true
    isLenient = true
    coerceInputValues = true
    explicitNulls = false
}
