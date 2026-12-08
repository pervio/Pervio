package app.pervio.core.events

/**
 * One thing the agent did with a tool: enough to draw its row in the
 * conversation and, when tapped, to show what it changed or ran. Built from
 * the live stream here and from the saved conversation by `pervio-sessions`,
 * whose row text ([label]) is produced the same way so the two look alike.
 */
data class ToolCall(
    /** "Edit", "Write", "Bash", "Read" … as the agent names it. */
    val name: String,
    /** The row's text, e.g. `Edit  .../Foo.kt`. */
    val label: String,
    val filePath: String? = null,
    val oldString: String? = null,
    val newString: String? = null,
    /** What a Write wrote, or the plan an ExitPlanMode carries. */
    val content: String? = null,
    val command: String? = null,
    /** The agent's id for the call: what an answer or a later look-up refers to. */
    val toolUseId: String? = null,
    /** The arguments of an MCP tool (`mcp__…`), each as text. Other tools leave it empty. */
    val mcpInput: Map<String, String>? = null,
    /** For a call that would start a workflow: the workflow as the computer says it would run, base64 JSON. */
    val shownSpec: String? = null,
) {
    /** The detail is already here (a live turn carries it). */
    val hasDetail: Boolean
        get() = (oldString != null && newString != null) || content != null || command != null

    /** The row can be opened: the detail is here, or it can be fetched by [toolUseId]. */
    val canShowDetail: Boolean
        get() = hasDetail || (toolUseId != null && name in FETCHABLE)

    private companion object {
        val FETCHABLE = setOf("Edit", "NotebookEdit", "Write", "Bash", "ExitPlanMode")
    }
}
