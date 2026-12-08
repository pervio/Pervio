package app.pervio.core.chat

/**
 * Completing a path as it is typed, over the computer's real folders (the iOS
 * app's DirAutocomplete, the same rules and the same tests). What is typed so
 * far ("~/Doc", "/srv/", "") splits into the folder to list — everything up
 * to the last "/" — and the beginning of a name to match in it, whatever the
 * case. Files never complete: this picks a folder to work in.
 */
object DirAutocomplete {
    data class Split(val parent: String, val prefix: String)

    /** The folder to list and what the name must begin with. Nothing typed lists home. */
    fun split(typed: String): Split {
        val t = typed.trim()
        if (t.isEmpty()) return Split("~", "")
        if (t.endsWith("/")) return Split(if (t.length > 1) t.dropLast(1) else t, "")
        val slash = t.lastIndexOf('/')
        if (slash >= 0) return Split(t.substring(0, slash).ifEmpty { "/" }, t.substring(slash + 1))
        return Split("~", if (t == "~") "" else t)   // a bare word completes under home
    }

    /**
     * Completions spelled the way the person is typing ("~/Documents/"), one
     * level deeper: folders only, none whose name begins with a dot, in the
     * order they were listed.
     */
    fun completions(typed: String, entries: List<ServerFs.Entry>, limit: Int = 8): List<String> {
        val (parent, prefix) = split(typed)
        val base = if (parent == "/") "" else parent
        return entries.asSequence()
            .filter { it.isDir && !it.name.startsWith(".") && (prefix.isEmpty() || it.name.lowercase().startsWith(prefix.lowercase())) }
            .take(limit).map { "$base/${it.name}/" }.toList()
    }
}
