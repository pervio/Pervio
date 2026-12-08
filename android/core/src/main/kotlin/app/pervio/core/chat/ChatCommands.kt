package app.pervio.core.chat

import app.pervio.core.sessions.AgentBackend
import app.pervio.core.shq
import java.util.Base64

/**
 * What a turn is run with: where, by which agent, under which permission tier.
 * [model] and [effort] are the active agent's own (each agent has its own
 * names for both); empty leaves the choice to the command-line tool.
 */
data class TurnSettings(
    val launcherDir: String = "~/.pervio/bin",
    val projectDir: String = "~",
    val backend: AgentBackend = AgentBackend.Claude,
    /** Claude Code's `--permission-mode`: auto, default (ask), acceptEdits, plan, bypassPermissions. */
    val permissionMode: String = "auto",
    val model: String = "",
    val effort: String = "",
    /** Codex's own permission axis: read-only, workspace-write, danger-full-access. */
    val codexSandbox: String = "danger-full-access",
    /** Who settles what Codex asks: "user" sends it to the phone. */
    val codexReviewer: String = "auto",
    val codexServiceTier: String = "",
    /** A third-party provider from the computer's own list; Claude Code and Codex only. */
    val provider: String = "",
    /** This phone, as the computer files it: whose turn it is and who gets the notification. */
    val deviceId: String = "unknown-device",
    /** The saved computer this was started from; a tapped notification reopens it. */
    val origin: String = "",
    /** The folder the computer's entry is kept to, when the conversation's own ([projectDir]) is another. */
    val scope: String? = null,
) {
    /**
     * Where the scripts are. It goes into the command unquoted (quoting would
     * stop the shell from expanding `~`), so anything but a plain path falls
     * back to the default and cannot carry a command in.
     */
    val safeLauncherDir: String
        get() = launcherDir.trim().takeIf { SAFE_PATH.matches(it) } ?: "~/.pervio/bin"

    /**
     * What the phone is shown of the computer: the folder the entry was added
     * with ("~" shows everything, "~/a" only a and below). A conversation may
     * be held in a folder below it ([projectDir]); with no [scope] given the
     * two are the same. Empty reads as home.
     */
    val scopeDir: String get() = (scope ?: projectDir).trim().ifEmpty { "~" }

    private companion object {
        val SAFE_PATH = Regex("^~?[A-Za-z0-9._/-]+$")
    }
}

/**
 * The commands the phone sends, word for word what the iOS app sends
 * (`SSHService.buildChatCommand` and its neighbours): the command line is the
 * contract with the scripts, and both apps talk to the same ones.
 */
object ChatCommands {
    private val TAG = Regex("^[A-Za-z0-9_-]{1,64}$")
    private val PLAIN_TAG = Regex("^[A-Za-z0-9]{1,64}$")

    private fun b64(text: String): String = Base64.getEncoder().encodeToString(text.toByteArray(Charsets.UTF_8))

    /** A filename-safe id for this phone: only `[A-Za-z0-9._-]`, never empty. */
    fun sanitizeDeviceId(raw: String): String =
        raw.filter { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it == '.' || it == '_' || it == '-' }
            .ifEmpty { "unknown-device" }

    /**
     * One turn in Chat mode: the reply streams back for as long as the
     * connection holds. [resume] is the conversation to continue; [approveSid]
     * names the channel a stopped tool asks over; [stopTag] is what a Stop
     * finds the turn by.
     */
    fun chat(
        s: TurnSettings, prompt: String, resume: String?, approveSid: String? = null,
        stopTag: String? = null, extraDirs: List<String> = emptyList(),
        pervioContext: Boolean = false, english: Boolean = false,
    ): String {
        val parts = mutableListOf("${s.safeLauncherDir}/pervio-chat", "--text",
            "--dir", shq(s.projectDir), "--perm", shq(s.permissionMode))
        if (pervioContext) {
            parts += "--pervio-context"
            if (english) parts += listOf("--lang", "en")
        }
        if (!stopTag.isNullOrEmpty() && TAG.matches(stopTag)) parts += listOf("--stop-tag", stopTag)
        parts += listOf("--device", shq(s.deviceId))
        parts += agentFlags(s)
        if (!resume.isNullOrEmpty()) parts += listOf("--resume", shq(resume))
        parts += modelFlags(s)
        // Cursor and Antigravity have no way to ask.
        if (s.backend.asksThePhone && !approveSid.isNullOrEmpty()) parts += listOf("--approve-sid", shq(approveSid))
        for (d in extraDirs) if (d.isNotEmpty()) parts += listOf("--extra-dir", shq(d))
        parts += listOf("--prompt-b64", b64(prompt))   // the base64 alphabet needs no quoting
        return parts.joinToString(" ")
    }

    /** One turn in Run mode: started detached, it goes on after the phone is gone. Prints `{"runId": …}`. */
    fun runStart(
        s: TurnSettings, prompt: String, resume: String?, approveSid: String? = null,
        extraDirs: List<String> = emptyList(), pervioContext: Boolean = false, english: Boolean = false,
    ): String {
        val parts = mutableListOf("${s.safeLauncherDir}/pervio-run", "start",
            "--dir", shq(s.projectDir), "--perm", shq(s.permissionMode),
            "--device", shq(s.deviceId), "--origin", shq(s.origin))
        if (!approveSid.isNullOrEmpty() && TAG.matches(approveSid)) parts += listOf("--approve-sid", shq(approveSid))
        if (pervioContext) {
            parts += "--pervio-context"
            if (english) parts += listOf("--lang", "en")
        }
        parts += agentFlags(s)
        if (!resume.isNullOrEmpty()) parts += listOf("--resume", shq(resume))
        parts += modelFlags(s)
        for (d in extraDirs) if (d.isNotEmpty()) parts += listOf("--extra-dir", shq(d))
        parts += listOf("--prompt-b64", b64(prompt))
        return parts.joinToString(" ")
    }

    // Sent only for an agent other than Claude Code, so that a computer whose
    // scripts are older keeps working for the Claude path.
    private fun agentFlags(s: TurnSettings): List<String> {
        val parts = mutableListOf<String>()
        if (s.backend != AgentBackend.Claude) parts += listOf("--backend", s.backend.wire)
        if (s.backend == AgentBackend.Codex) {
            parts += listOf("--sandbox", shq(s.codexSandbox))
            if (s.codexReviewer == "user") parts += listOf("--reviewer", "user")
            if (s.codexServiceTier.isNotEmpty()) parts += listOf("--service-tier", shq(s.codexServiceTier))
        }
        if (s.backend.supportsProviders && s.provider.isNotEmpty()) parts += listOf("--provider", shq(s.provider))
        return parts
    }

    private fun modelFlags(s: TurnSettings): List<String> {
        val parts = mutableListOf<String>()
        if (s.model.isNotEmpty()) parts += listOf("--model", shq(s.model))
        // Each agent's own effort. Cursor has none. Antigravity's goes only when no model is named: a named model's
        // id already says its effort, and agy refuses an effort beside a model that names another.
        val sendsEffort = s.backend.hasEffort || (s.backend == AgentBackend.Antigravity && s.model.isEmpty())
        if (sendsEffort && s.effort.isNotEmpty()) parts += listOf("--effort", shq(s.effort))
        return parts
    }

    /** Follow a run's output from byte [from] until the run ends. */
    fun runTail(s: TurnSettings, runId: String, from: Long = 0): String =
        "${s.safeLauncherDir}/pervio-run tail --run ${shq(runId)} --from $from"

    /** Hand a running run its next message. The answer says `"accepted": true` when it took it. */
    fun runSay(s: TurnSettings, runId: String, prompt: String): String =
        "${s.safeLauncherDir}/pervio-run say --run ${shq(runId)} --prompt-b64 ${shq(b64(prompt))}; echo \"rc=\$?\""

    /** Stop one background task of a living run. */
    fun runStopTask(s: TurnSettings, runId: String, taskId: String): String =
        "${s.safeLauncherDir}/pervio-run stop-task --run ${shq(runId)} --task ${shq(taskId)}; echo \"rc=\$?\""

    /** This phone's runs (and those nobody owns): under one folder, or under everything this computer entry shows. */
    fun runList(s: TurnSettings, dir: String? = null): String {
        val scope = if (!dir.isNullOrEmpty()) " --dir ${shq(dir)}" else " --under ${shq(s.scopeDir)}"
        return "${s.safeLauncherDir}/pervio-run list --device ${shq(s.deviceId)}$scope"
    }

    fun runStatus(s: TurnSettings, runId: String): String =
        "${s.safeLauncherDir}/pervio-run status --run ${shq(runId)}"

    /** Stop a run: the whole of it, the tools it started included. */
    fun runStop(s: TurnSettings, runId: String): String =
        "${s.safeLauncherDir}/pervio-run stop --run ${shq(runId)}"

    /** The phone's Allow or Deny for a stopped tool. [behavior] is "allow" or "deny". */
    fun respond(s: TurnSettings, sid: String, requestId: String, behavior: String, message: String? = null): String {
        var cmd = "${s.safeLauncherDir}/pervio-chat respond --sid ${shq(sid)} --request-id ${shq(requestId)} --behavior ${shq(behavior)}"
        if (!message.isNullOrEmpty()) cmd += " --message ${shq(message)}"
        return cmd
    }

    /**
     * Stop a Chat-mode turn. Hanging up does not stop it (the turn would run,
     * and bill, to its end): the process `pervio-chat` recorded under the
     * turn's tag is ended, as a group only when it leads its own. null when
     * the tag is not one this app could have made.
     */
    fun stopChat(tag: String): String? {
        if (!PLAIN_TAG.matches(tag)) return null
        return "t=\"\$HOME/.pervio/chat-live/$tag.pid\"; " +
            "if [ -f \"\$t\" ]; then pid=\$(cat \"\$t\"); " +
            "pg=\$(ps -o pgid= -p \"\$pid\" 2>/dev/null | tr -d \" \"); " +
            "if [ \"\$pg\" = \"\$pid\" ]; then kill -TERM -- -\"\$pg\" 2>/dev/null; " +
            "else pkill -TERM -P \"\$pid\" 2>/dev/null; kill -TERM \"\$pid\" 2>/dev/null; fi; " +
            "rm -f \"\$t\"; fi"
    }

    /** The saved conversation, its latest [limit] turns. */
    fun transcript(s: TurnSettings, session: String, limit: Int = 60): String {
        var cmd = "${s.safeLauncherDir}/pervio-sessions transcript --dir ${shq(s.projectDir)} --session ${shq(session)} --limit $limit"
        if (s.backend != AgentBackend.Claude) cmd += " --backend ${s.backend.wire}"
        return cmd
    }

    /**
     * What one past tool call did, by the agent's id for it: a saved
     * conversation carries only each call's row, and the rest (an edit's two
     * sides, what was written, the command) is fetched when the row is opened.
     */
    fun toolDetail(s: TurnSettings, session: String, toolId: String): String =
        "${s.safeLauncherDir}/pervio-sessions tool-detail --dir ${shq(s.projectDir)} --session ${shq(session)} --tool-id ${shq(toolId)}"

    // ---- a saved conversation: its name, its pin, its end

    /** Name a conversation; an empty name puts back the one it had (its first words). Prints `{"id", "title", "dirs"}`. */
    fun rename(s: TurnSettings, session: String, title: String): String {
        val t = title.trim()
        val arg = if (t.isEmpty()) "--clear-title" else "--title-b64 ${b64(t)}"
        return "${s.safeLauncherDir}/pervio-sessions meta --session ${shq(session)} $arg"
    }

    /**
     * Delete a conversation from the computer. [backend] is the conversation's
     * own agent: a Codex thread lives among Codex's files, and looked for
     * among Claude's it is not found. Prints `{"deleted": true}`.
     */
    fun delete(s: TurnSettings, session: String, backend: AgentBackend = s.backend): String {
        var cmd = "${s.safeLauncherDir}/pervio-sessions delete --dir ${shq(s.projectDir)} --session ${shq(session)}"
        if (backend != AgentBackend.Claude) cmd += " --backend ${backend.wire}"
        return cmd
    }

    /** Keep a conversation at the top of its list. [atSeconds] is when it was pinned; a second pin keeps the first's. */
    fun pin(s: TurnSettings, session: String, atSeconds: Long): String =
        "${s.safeLauncherDir}/pervio-sessions pin --dir ${shq(s.projectDir)} --session ${shq(session)} --at $atSeconds"

    fun unpin(s: TurnSettings, session: String): String = "${s.safeLauncherDir}/pervio-sessions unpin --session ${shq(session)}"

    /**
     * Tell the computer which folders a conversation was handed, so its lists
     * can show them. The list goes as base64 of a JSON array; the command
     * never fails the turn it follows.
     */
    fun noteDirs(s: TurnSettings, session: String, dirs: List<String>): String {
        val json = dirs.joinToString(",", "[", "]") { kotlinx.serialization.json.JsonPrimitive(it).toString() }
        return "${s.safeLauncherDir}/pervio-sessions meta --session ${shq(session)} --dirs-b64 ${b64(json)} 2>&1; true"
    }

    /** Which agents the computer has, found the way a turn finds them. */
    fun engines(s: TurnSettings): String = "${s.safeLauncherDir}/pervio-chat engines"

    /** The model and reasoning-level menus, as the computer's own tools list them (see ModelMenu). */
    fun models(s: TurnSettings): String = "${s.safeLauncherDir}/pervio-orchestrate models"

    /** How much of the plan is used, for the agent this conversation runs on (see Usage). */
    fun usage(s: TurnSettings): String {
        var cmd = "${s.safeLauncherDir}/pervio-sessions usage"
        if (s.backend != AgentBackend.Claude) cmd += " --backend ${s.backend.wire}"
        return cmd
    }
}

/** The agent's name as the scripts spell it. */
val AgentBackend.wire: String
    get() = when (this) {
        AgentBackend.Claude -> "claude"
        AgentBackend.Codex -> "codex"
        AgentBackend.Cursor -> "cursor"
        AgentBackend.Antigravity -> "antigravity"
    }
