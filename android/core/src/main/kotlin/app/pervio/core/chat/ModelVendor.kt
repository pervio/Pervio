package app.pervio.core.chat

/**
 * Whose model an id names. Cursor and Antigravity each run several makers'
 * models under one roof (`agent models` lists claude-…, gpt-…, gemini-…,
 * grok-…; `agy models` lists gemini-… and claude-…), and the page's title
 * shows the maker's mark beside the model's name so the pick reads at a
 * glance. Mirrors the iOS app's CursorModelVendor, row for row. Returns null
 * for "auto", for Cursor's own composer-… models, for an empty id and for a
 * name nobody here knows: no mark is better than a wrong one.
 */
object ModelVendor {
    /** [preset] names the mark (the provider presets' own ids, so one table of marks serves both); [label] is the maker's name, read out by a screen reader. */
    data class Mark(val preset: String, val label: String)

    private val table: List<Triple<List<String>, String, String>> = listOf(
        Triple(listOf("claude", "sonnet", "opus", "haiku", "fable", "mythos"), "anthropic", "Anthropic"),
        Triple(listOf("gpt", "o1", "o3", "o4", "codex", "chatgpt"), "openai", "OpenAI"),
        Triple(listOf("gemini"), "gemini", "Google"),
        Triple(listOf("grok"), "grok", "xAI"),
        Triple(listOf("deepseek"), "deepseek", "DeepSeek"),
        Triple(listOf("kimi", "moonshot"), "kimi", "Kimi"),
        Triple(listOf("qwen"), "qwen", "通义千问"),
        Triple(listOf("glm"), "glm", "智谱"),
        Triple(listOf("minimax"), "minimax", "MiniMax"),
    )

    fun of(modelId: String): Mark? {
        var id = modelId.trim().lowercase()
        if (id.startsWith("cursor-")) id = id.removePrefix("cursor-")        // Cursor's hosted copy of a maker's model
        if (id.isEmpty() || id == "auto" || id.startsWith("composer")) return null
        for ((prefixes, preset, label) in table) if (prefixes.any { id.startsWith(it) }) return Mark(preset, label)
        return null
    }
}
