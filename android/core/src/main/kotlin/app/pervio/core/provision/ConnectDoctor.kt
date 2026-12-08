package app.pervio.core.provision

import app.pervio.core.Commander
import app.pervio.core.ssh.SshAuthException
import app.pervio.core.ssh.SshConnectException

/**
 * A check-up of the way to a computer (the iOS app's ConnectDoctor). Someone
 * connecting to their own machine for the first time is nearly always stuck
 * on one of four things: SSH is not reachable, no agent is installed
 * (Claude Code, Codex, Cursor or Antigravity — any one will do; until
 * 2026-11-29 only Claude was looked for, and a computer with Codex alone was
 * marked red; Antigravity is the fourth since 2026-12-07),
 * Claude is not signed in, or there is no python3. "Cannot connect" says none of
 * that. The check-up looks at each in turn and says, for each, what it found
 * and how to fix it — the ones that passed are listed too, so it is seen what
 * was looked at.
 *
 * What is on the computer is asked with ONE command (a round trip is the
 * expensive part), in plain shell: on a machine that is not set up there are
 * no scripts of ours to lean on. It answers KEY=VALUE lines, and a key that
 * is absent is itself a finding — the probe never ran.
 */
object ConnectDoctor {
    /** [Note]: looked at, missing, and not a problem — an agent that is not installed while another one is. */
    enum class Verdict { Pass, Fail, Skipped, Note }

    /** What was found, for the page to put into words. [text] is evidence: a path, or the error as it was given. */
    enum class Finding {
        SshPass, SshRefused, SshTimeout, SshAuth, SshOther, ExecFailed,
        ClaudeFound, ClaudeMissing, CodexFound, CodexMissing, CursorFound, CursorMissing,
        AntigravityFound, AntigravityMissing, AgentAbsent,
        CredsPass, CredsMissing, CredsOptional, PythonFound, PythonMissing, ScriptsWillPave, Skipped,
    }

    data class Check(val id: String, val verdict: Verdict, val finding: Finding, val text: String = "")

    /** The probe, the same bytes the iOS app sends (held to its source by ConnectDoctorTest). */
    val probeCommand: String by lazy {
        ConnectDoctor::class.java.getResource("/app/pervio/core/doctor-probe.sh")?.readText() ?: error("the check-up's probe was not packaged")
    }

    private fun skipped(id: String) = Check(id, Verdict.Skipped, Finding.Skipped)

    /**
     * The whole check-up. [connect] logs in and hands back something to run a
     * command with; whatever it throws is the first finding, and the rest
     * cannot be looked at.
     */
    fun run(connect: () -> Commander): List<Check> {
        val computer = try {
            connect()
        } catch (t: Throwable) {
            return listOf(sshFailure(t), skipped("claude"), skipped("codex"), skipped("cursor"), skipped("antigravity"), skipped("python"))
        }
        val out = try {
            computer.run(probeCommand).stdout
        } catch (t: Throwable) {
            // Logged in, and the command could not be run: rare, and said as it is.
            return listOf(Check("ssh", Verdict.Fail, Finding.ExecFailed, t.message.orEmpty()))
        }
        return listOf(Check("ssh", Verdict.Pass, Finding.SshPass)) + judge(out)
    }

    /** What the probe's answer means, key by key. Anything that is not an answer fails loudly: it must never read as a healthy machine. */
    fun judge(probeOutput: String): List<Check> {
        val kv = probeOutput.lineSequence().mapNotNull { line ->
            val eq = line.indexOf('=')
            if (eq < 0) null else line.substring(0, eq).trim() to line.substring(eq + 1).trim()
        }.toMap()
        // One agent is enough: Claude Code, Codex, Cursor and Antigravity each hold a conversation on their own.
        // A missing one is red only when there is none at all — then every row says how to install it,
        // the first one saying that any one will do. (A probe from before Antigravity sends no
        // ANTIGRAVITY line: read as not there.)
        val claude = kv["CLAUDE"].orEmpty()
        val codex = kv["CODEX"].orEmpty()
        val cursor = kv["CURSOR"].orEmpty()
        val antigravity = kv["ANTIGRAVITY"].orEmpty()
        val python = kv["PYTHON"].orEmpty()
        val anyAgent = claude.isNotEmpty() || codex.isNotEmpty() || cursor.isNotEmpty() || antigravity.isNotEmpty()
        fun agent(id: String, path: String, found: Finding, missing: Finding) = when {
            path.isNotEmpty() -> Check(id, Verdict.Pass, found, path)
            anyAgent -> Check(id, Verdict.Note, Finding.AgentAbsent)
            else -> Check(id, Verdict.Fail, missing)
        }
        val out = mutableListOf(agent("claude", claude, Finding.ClaudeFound, Finding.ClaudeMissing))
        // Whether it is signed in is judged from the files it keeps: a "looks like", said as one. Asked only of an
        // installed Claude; not signed in is red only when Claude is the one agent there.
        if (claude.isNotEmpty()) out += when {
            kv["CREDS"] == "yes" -> Check("creds", Verdict.Pass, Finding.CredsPass)
            codex.isEmpty() && cursor.isEmpty() && antigravity.isEmpty() -> Check("creds", Verdict.Fail, Finding.CredsMissing)
            else -> Check("creds", Verdict.Note, Finding.CredsOptional)
        }
        out += agent("codex", codex, Finding.CodexFound, Finding.CodexMissing)
        out += agent("cursor", cursor, Finding.CursorFound, Finding.CursorMissing)
        out += agent("antigravity", antigravity, Finding.AntigravityFound, Finding.AntigravityMissing)
        out += if (python.isEmpty()) Check("python", Verdict.Fail, Finding.PythonMissing) else Check("python", Verdict.Pass, Finding.PythonFound, python)
        // The scripts are laid down on the next connection that works: "not yet" is a forecast, not a failure.
        if (kv["SCRIPTS"] == "no") out += Check("scripts", Verdict.Pass, Finding.ScriptsWillPave)
        return out
    }

    /**
     * Why the login did not happen, as one of the three usual reasons — the
     * computer refused the connection, it never answered, or it answered and
     * would not take the login. What is none of those is given as it came:
     * naming the wrong reason is worse than naming none.
     */
    fun sshFailure(error: Throwable): Check {
        if (error is SshAuthException) return Check("ssh", Verdict.Fail, Finding.SshAuth)
        val said = generateSequence(error) { it.cause }.take(6).joinToString(" | ") { it.message ?: it.javaClass.simpleName }
        val raw = if (error is SshConnectException) generateSequence(error.cause) { it.cause }.take(5).joinToString(" | ") { it.message ?: it.javaClass.simpleName }.ifEmpty { said } else said
        return Check("ssh", Verdict.Fail, classify(said), raw)
    }

    internal fun classify(message: String): Finding {
        val lower = message.lowercase()
        return when {
            "refused" in lower -> Finding.SshRefused
            "timed out" in lower || "timeout" in lower -> Finding.SshTimeout
            "auth" in lower || "password" in lower -> Finding.SshAuth
            else -> Finding.SshOther
        }
    }
}
