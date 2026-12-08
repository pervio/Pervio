package app.pervio.core.sessions

import app.pervio.core.Commander
import app.pervio.core.shq
import kotlinx.serialization.builtins.ListSerializer

/** The script printed something that is not the JSON it was asked for. */
class ScriptOutputException(val command: String, val output: String, cause: Throwable?) :
    Exception("unreadable answer from: $command", cause)

/**
 * Reads what is on the computer through `pervio-sessions`, which only ever
 * reads. [launcherDir] is where the scripts live there (`~/.pervio/bin`).
 */
class SessionService(private val computer: Commander, private val launcherDir: String = "~/.pervio/bin") {
    private val sessions get() = "$launcherDir/pervio-sessions"

    /** The folders that have conversations in them; [under] keeps to one folder and what is below it. */
    fun projects(under: String? = null): List<ProjectInfo> =
        read(projectsCommand(launcherDir, under)) { PervioJson.decodeFromString(ListSerializer(ProjectInfo.serializer()), it) }

    /** The notes, rules and memory files a folder's agents read on their own. */
    fun projectDocs(dir: String): List<ProjectDoc> =
        read(projectDocsCommand(launcherDir, dir)) { PervioJson.decodeFromString(ListSerializer(ProjectDoc.serializer()), it) }

    /**
     * Conversations that mention [query], in any folder and from any agent:
     * the words as they are, whatever the case. The query travels as one quoted
     * word, so nothing in it is read as a pattern or by the shell.
     */
    fun search(query: String, limit: Int = 30, under: String? = null): List<SessionSearchHit> =
        read(searchCommand(launcherDir, query, limit, under)) { PervioJson.decodeFromString(ListSerializer(SessionSearchHit.serializer()), it) }

    fun sessions(dir: String): List<SessionSummary> =
        read(listCommand(launcherDir, dir)) { PervioJson.decodeFromString(ListSerializer(SessionSummary.serializer()), it) }

    private fun <T> read(command: String, decode: (String) -> T): T {
        val out = computer.run(command).stdout
        return try {
            decode(extractJson(out))
        } catch (t: Throwable) {
            throw ScriptOutputException(command, out.take(400), t)
        }
    }

    companion object {
        // The command lines, word for word what the iOS app sends (SessionService.swift).
        fun projectsCommand(launcherDir: String, under: String? = null): String =
            "$launcherDir/pervio-sessions projects" + (under?.let { " --under ${shq(it)}" } ?: "")

        /** The home page in one round trip: the [top] folders worked in most recently under [dir] with their newest [per] conversations, and [dir]'s own newest [limit]. */
        fun homeCommand(launcherDir: String, dir: String, top: Int = 3, per: Int = 3, limit: Int = 10): String =
            "$launcherDir/pervio-sessions home --dir ${shq(dir)} --top $top --per $per --limit $limit"

        fun readHome(output: String): HomeFeed = PervioJson.decodeFromString(HomeFeed.serializer(), extractJson(output))

        fun listCommand(launcherDir: String, dir: String): String = "$launcherDir/pervio-sessions list --dir ${shq(dir)}"

        // What each of them prints, read. Something else than the JSON asked for is thrown, not read as an empty list.
        fun readProjects(output: String): List<ProjectInfo> = PervioJson.decodeFromString(ListSerializer(ProjectInfo.serializer()), extractJson(output))
        fun readSessions(output: String): List<SessionSummary> = PervioJson.decodeFromString(ListSerializer(SessionSummary.serializer()), extractJson(output))
        fun readDocs(output: String): List<ProjectDoc> = PervioJson.decodeFromString(ListSerializer(ProjectDoc.serializer()), extractJson(output))
        fun readHits(output: String): List<SessionSearchHit> = PervioJson.decodeFromString(ListSerializer(SessionSearchHit.serializer()), extractJson(output))

        fun projectDocsCommand(launcherDir: String, dir: String): String = "$launcherDir/pervio-sessions project-docs --dir ${shq(dir)}"

        fun searchCommand(launcherDir: String, query: String, limit: Int = 30, under: String? = null): String =
            "$launcherDir/pervio-sessions search --query ${shq(query)} --limit $limit" + (under?.let { " --under ${shq(it)}" } ?: "")

        /**
         * The JSON in what a command printed. A login shell may say things
         * before it (a banner, a version manager's notice), so reading starts at
         * the first `[` or `{` that begins a line and ends at its closing mark.
         */
        fun extractJson(s: String): String {
            val text = s.trim()
            if (text.startsWith("[") || text.startsWith("{")) return text
            val start = Regex("(?m)^[\\[{]").find(text)?.range?.first ?: return text
            val close = if (text[start] == '[') ']' else '}'
            val end = text.lastIndexOf(close)
            return if (end > start) text.substring(start, end + 1) else text.substring(start)
        }
    }
}
