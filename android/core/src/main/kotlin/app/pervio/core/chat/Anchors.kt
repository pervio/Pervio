package app.pervio.core.chat

import app.pervio.core.asObjects
import app.pervio.core.obj
import app.pervio.core.parseJsonOrNull
import app.pervio.core.sessions.AgentBackend
import app.pervio.core.sessions.SessionService
import app.pervio.core.shq
import app.pervio.core.str
import kotlinx.serialization.json.JsonObject
import java.util.Base64

/**
 * One message the person typed, as the conversation's file on the computer
 * holds it: the id a fork is addressed by, and the text, so the phone can tell
 * which of its own rows it is.
 */
data class Anchor(val uuid: String, val text: String)

/**
 * Going back in a conversation. A conversation is never cut: it is FORKED on
 * the computer — the lines up to a point copied into a new conversation — and
 * the original stays in the list. Two uses:
 *
 *  * "Restate from here": fork BEFORE a message the person typed, so that
 *    message and everything after it are gone from the branch and it can be
 *    said again, differently;
 *  * "Branch in new chat": fork AFTER the turn a message started, its answer
 *    kept, to take the conversation another way from there.
 *
 * A fork is addressed by the file's own id for the message, which neither the
 * live stream nor the saved transcript carries. So the ids are read from the
 * file ([userTurns]) and matched to the rows on screen by their text, from
 * the end ([align]): a row gets an id only when every row after it matched
 * too. A row left without one simply offers no going back — never the wrong
 * place to go back to.
 */
object Anchors {
    private val CLAUDE_ID = Regex("^[0-9A-Fa-f-]{8,64}$")
    private val CODEX_ID = Regex("^[0-9A-Za-z_-]{4,80}$")
    private const val CAP = 2000

    /** Cursor's and Antigravity's conversations cannot be forked. */
    fun canFork(backend: AgentBackend): Boolean = backend == AgentBackend.Claude || backend == AgentBackend.Codex

    /**
     * The command that lists the typed messages of [session] with their ids,
     * or null for an agent that cannot fork or an id that is not one. Codex's
     * come from `pervio-sessions`; Claude Code's from a short script sent with
     * the command (the iOS app's, byte for byte), which reads the file with
     * the same filter the transcript is read with.
     */
    fun userTurns(s: TurnSettings, session: String): String? = when (s.backend) {
        AgentBackend.Claude -> if (!CLAUDE_ID.matches(session)) null else
            "printf '%s' ${Base64.getEncoder().encodeToString(USER_UUID_SCRIPT.toByteArray())} | base64 -d | python3 - ${shq(session)}"
        AgentBackend.Codex -> if (!CODEX_ID.matches(session)) null else
            "${s.safeLauncherDir}/pervio-sessions user-turns --session ${shq(session)} --backend codex"
        AgentBackend.Cursor, AgentBackend.Antigravity -> null
    }

    /**
     * Fork [session]: [before] a typed message (it and what follows are left
     * out), or [after] the turn one started (its answer kept). The branch is
     * named after its source on the computer, in Chinese when [chinese].
     * Prints `{"session": "<the new id>"}`.
     */
    fun fork(s: TurnSettings, session: String, before: String? = null, after: String? = null, chinese: Boolean = false): String {
        require((before == null) != (after == null)) { "a fork is before one message or after one, not both and not neither" }
        val backend = if (s.backend == AgentBackend.Codex) " --backend codex" else ""
        val lang = if (chinese) " --lang zh" else ""
        val cut = if (before != null) "--before ${shq(before)}" else "--after ${shq(after!!)}"
        return "${s.safeLauncherDir}/pervio-sessions fork --dir ${shq(s.projectDir)} --session ${shq(session)}$backend$lang $cut"
    }

    fun read(output: String): List<Anchor> {
        val rows = asObjects(parseJsonOrNull(SessionService.extractJson(output))) ?: return emptyList()
        return rows.mapNotNull { o -> o.str("uuid")?.takeIf { it.isNotEmpty() }?.let { Anchor(it, o.str("text") ?: "") } }
    }

    /** The new conversation's id, or null when the fork did not happen. */
    fun forked(output: String): String? =
        (parseJsonOrNull(SessionService.extractJson(output)) as? JsonObject)?.str("session")?.takeIf { it.isNotEmpty() }

    /** A message's text as the file's listing has it: trimmed, and cut at the same length. */
    private fun shape(text: String): String {
        val t = text.trim()
        return if (t.codePointCount(0, t.length) <= CAP) t else t.substring(0, t.offsetByCodePoints(0, CAP))
    }

    /**
     * Give the person's rows their ids, from the END: the last typed message
     * on screen against the last in the file, and so on back, stopping at the
     * first pair whose text differs. The page may show fewer messages than
     * the file holds (it loads the latest turns), never others — so the ends
     * line up when they line up at all.
     */
    fun align(messages: List<ChatMessage>, anchors: List<Anchor>): Map<Long, String> {
        val out = HashMap<Long, String>()
        var e = anchors.lastIndex
        for (m in messages.asReversed()) {
            if (m.role != Role.User) continue
            // By what was SENT: a message with attachments is longer in the file than on screen.
            if (e < 0 || shape(m.sent) != anchors[e].text.trim()) break
            out[m.id] = anchors[e].uuid
            e--
        }
        return out
    }

    /**
     * The typed message whose turn [message] belongs to: itself, or for a
     * reply the nearest one above it. That is where "branch" forks after.
     */
    fun turnStart(messages: List<ChatMessage>, message: ChatMessage): ChatMessage? {
        val i = messages.indexOfFirst { it.id == message.id }
        if (i < 0) return null
        return messages.subList(0, i + 1).lastOrNull { it.role == Role.User }
    }

    // The iOS app's script (SSHService.userUuidScript), unchanged: the filter
    // is `pervio-sessions transcript`'s own, line for line, and a difference
    // would shift every row by one.
    internal val USER_UUID_SCRIPT = """
import glob, json, os, sys
sid = sys.argv[1]
cands = glob.glob(os.path.join(os.path.expanduser("~"), ".claude", "projects", "*", sid + ".jsonl"))
out = []
if cands:
    fp = max(cands, key=os.path.getmtime)
    with open(fp, "r", errors="replace") as f:
        for line in f:
            s = line.strip()
            if not s:
                continue
            try:
                o = json.loads(s)
            except ValueError:
                continue
            if not isinstance(o, dict) or o.get("type") != "user":
                continue
            if o.get("parent_tool_use_id") or o.get("isSidechain"):
                continue
            m = o.get("message")
            c = m.get("content") if isinstance(m, dict) else None
            if isinstance(c, list):
                if c and all(isinstance(b, dict) and b.get("type") == "tool_result" for b in c):
                    continue
                text = "".join(b.get("text", "") for b in c if isinstance(b, dict) and b.get("type") == "text")
            elif isinstance(c, str):
                text = c
            else:
                continue
            text = text.strip()
            if not text or text.startswith("<"):
                continue
            u = o.get("uuid")
            if isinstance(u, str) and u:
                out.append({"uuid": u, "text": text[:2000]})
print(json.dumps(out))
""".trimStart('\n')
}
