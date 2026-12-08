package app.pervio.core.provision

import app.pervio.core.CommandResult
import app.pervio.core.provision.ConnectDoctor.Finding
import app.pervio.core.provision.ConnectDoctor.Verdict
import app.pervio.core.shq
import app.pervio.core.ssh.Sandbox
import app.pervio.core.ssh.Ssh
import app.pervio.core.ssh.SshAuthException
import app.pervio.core.ssh.SshConnectException
import app.pervio.core.ssh.SshCredential
import app.pervio.core.ssh.run
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.UUID

/**
 * The check-up's verdicts, held to the iOS app's own tests (ConnectDoctorTests,
 * DoctorProbeTransportTests): the same probe, the same rules, and the probe
 * run for real in the sandbox.
 */
class ConnectDoctorTest {
    private fun kv(claude: String, creds: String, python: String, scripts: String = "yes", codex: String = "", cursor: String = "", antigravity: String = "") =
        "CLAUDE=$claude\nCREDS=$creds\nCODEX=$codex\nCURSOR=$cursor\nANTIGRAVITY=$antigravity\nPYTHON=$python\nSCRIPTS=$scripts\n"

    @Test fun aHealthyMachinePassesEverything() {
        val checks = ConnectDoctor.judge(kv("/opt/homebrew/bin/claude", "yes", "/usr/bin/python3", codex = "/opt/homebrew/bin/codex", cursor = "/Users/me/.local/bin/agent", antigravity = "/opt/homebrew/bin/agy"))
        assertEquals(listOf("claude", "creds", "codex", "cursor", "antigravity", "python"), checks.map { it.id })
        assertEquals(Finding.AntigravityFound to "/opt/homebrew/bin/agy", checks[4].finding to checks[4].text)
        assertTrue(checks.all { it.verdict == Verdict.Pass })
        assertEquals("what is shown for a pass is where it was found: evidence", "/opt/homebrew/bin/claude", checks[0].text)
        assertEquals(Finding.CodexFound to "/opt/homebrew/bin/codex", checks[2].finding to checks[2].text)
        assertEquals(Finding.CursorFound to "/Users/me/.local/bin/agent", checks[3].finding to checks[3].text)
        assertEquals("/usr/bin/python3", checks[5].text)
    }

    /**
     * The person's report (2026-11-29): a computer with Codex alone read a red
     * "Claude Code not installed", though every conversation on it worked. One
     * agent is enough; the others are grey, and there is no login row for a
     * Claude that is not there.
     */
    @Test fun codexAloneIsNotAFault() {
        val checks = ConnectDoctor.judge(kv("", "yes", "/usr/bin/python3", codex = "/Users/me/.local/bin/codex"))
        assertEquals(listOf("claude", "codex", "cursor", "antigravity", "python"), checks.map { it.id })
        assertTrue("$checks", checks.none { it.verdict == Verdict.Fail })
        assertEquals(Verdict.Note to Finding.AgentAbsent, checks[0].verdict to checks[0].finding)
        assertEquals(Verdict.Pass to "/Users/me/.local/bin/codex", checks[1].verdict to checks[1].text)
        assertEquals(Verdict.Note to Finding.AgentAbsent, checks[2].verdict to checks[2].finding)
    }

    @Test fun noAgentAtAllIsRedOnEveryAgentRow() {
        val checks = ConnectDoctor.judge(kv("", "no", "/usr/bin/python3"))
        assertEquals(listOf("claude", "codex", "cursor", "antigravity", "python"), checks.map { it.id })
        assertEquals(listOf(Finding.ClaudeMissing, Finding.CodexMissing, Finding.CursorMissing, Finding.AntigravityMissing), checks.take(4).map { it.finding })
        assertTrue(checks.take(4).all { it.verdict == Verdict.Fail })
    }

    /** The fourth agent (2026-12-07): a computer with Antigravity alone is not a faulty one. */
    @Test fun antigravityAloneIsNotAFault() {
        val checks = ConnectDoctor.judge(kv("", "no", "/usr/bin/python3", antigravity = "/opt/homebrew/bin/agy"))
        assertEquals(listOf("claude", "codex", "cursor", "antigravity", "python"), checks.map { it.id })
        assertTrue("$checks", checks.none { it.verdict == Verdict.Fail })
        assertEquals(Verdict.Pass to "/opt/homebrew/bin/agy", checks[3].verdict to checks[3].text)
        assertTrue(ConnectDoctor.probeCommand.contains("echo \"ANTIGRAVITY=\$(find_cli agy)\""))
    }

    @Test fun aClaudeThatIsNotSignedInIsToldToSignIn_redOnlyWhenItIsTheOneAgent() {
        val alone = ConnectDoctor.judge(kv("/usr/local/bin/claude", "no", "/usr/bin/python3"))
        assertEquals(Triple("creds", Verdict.Fail, Finding.CredsMissing), Triple(alone[1].id, alone[1].verdict, alone[1].finding))
        for ((codex, cursor) in listOf("/opt/homebrew/bin/codex" to "", "" to "/Users/me/.local/bin/agent")) {
            val checks = ConnectDoctor.judge(kv("/usr/local/bin/claude", "no", "/usr/bin/python3", codex = codex, cursor = cursor))
            assertEquals(Verdict.Note to Finding.CredsOptional, checks[1].verdict to checks[1].finding)
            assertTrue("$checks", checks.none { it.verdict == Verdict.Fail })
        }
    }

    @Test fun noPythonFails() {
        val python = ConnectDoctor.judge(kv("/usr/local/bin/claude", "yes", "")).first { it.id == "python" }
        assertEquals(Verdict.Fail to Finding.PythonMissing, python.verdict to python.finding)
    }

    /**
     * The cases both apps are held to — the same file the iOS app's
     * ConnectDoctorTests reads (ios/Tests/Store/ConnectDoctorCases.json): the
     * same answer from a computer makes the same rows, in the same order.
     */
    @Test fun theSharedCasesJudgeAsTheIosAppJudgesThem() {
        val doc = app.pervio.core.parseJsonOrNull(File("../../ios/Tests/Store/ConnectDoctorCases.json").readText()) as kotlinx.serialization.json.JsonObject
        val cases = doc["cases"] as kotlinx.serialization.json.JsonArray
        assertTrue(cases.size >= 13)
        for (c in cases) {
            c as kotlinx.serialization.json.JsonObject
            val name = (c["name"] as kotlinx.serialization.json.JsonPrimitive).content
            val probe = (c["probe"] as kotlinx.serialization.json.JsonPrimitive).content
            val expect = (c["expect"] as kotlinx.serialization.json.JsonArray).map { row -> (row as kotlinx.serialization.json.JsonArray).map { (it as kotlinx.serialization.json.JsonPrimitive).content } }
            assertEquals(name, expect, ConnectDoctor.judge(probe).map { listOf(it.id, it.verdict.name.lowercase()) })
        }
    }

    @Test fun scriptsNotYetLaidDownAreAForecastNotAFailure() {
        val scripts = ConnectDoctor.judge(kv("/usr/local/bin/claude", "yes", "/usr/bin/python3", scripts = "no")).first { it.id == "scripts" }
        assertEquals(Verdict.Pass to Finding.ScriptsWillPave, scripts.verdict to scripts.finding)
        assertTrue("laid down already, they are not mentioned", ConnectDoctor.judge(kv("/c", "yes", "/p")).none { it.id == "scripts" })
    }

    @Test fun whatIsNotAnAnswerFailsLoudly() {
        // A command that died, or output from somewhere else, must not read as a healthy machine.
        val checks = ConnectDoctor.judge("segfault nonsense")
        assertEquals(Verdict.Fail, checks.first { it.id == "claude" }.verdict)
        assertEquals(Verdict.Fail, checks.first { it.id == "codex" }.verdict)
        assertEquals(Verdict.Fail, checks.first { it.id == "cursor" }.verdict)
        assertEquals(Verdict.Fail, checks.first { it.id == "python" }.verdict)
    }

    @Test fun whyTheLoginDidNotHappenIsOneOfTheUsualReasonsOrGivenAsItCame() {
        assertEquals(Finding.SshRefused, ConnectDoctor.classify("Connection refused by peer"))
        assertEquals(Finding.SshTimeout, ConnectDoctor.classify("operation timed out"))
        assertEquals(Finding.SshAuth, ConnectDoctor.classify("all authentication methods failed"))
        assertEquals(Finding.SshOther, ConnectDoctor.classify("flux capacitor misaligned"))

        // As this app's own transport reports them.
        val refused = ConnectDoctor.sshFailure(SshConnectException("10.0.0.5", 22, java.net.ConnectException("Connection refused")))
        assertEquals(Verdict.Fail to Finding.SshRefused, refused.verdict to refused.finding)
        assertEquals(Finding.SshTimeout, ConnectDoctor.sshFailure(SshConnectException("10.0.0.5", 22, java.net.SocketTimeoutException("connect timed out"))).finding)
        assertEquals(Finding.SshAuth, ConnectDoctor.sshFailure(SshAuthException("10.0.0.5", 22, null)).finding)
        val weird = ConnectDoctor.sshFailure(SshConnectException("10.0.0.5", 22, IllegalStateException("flux capacitor misaligned")))
        assertEquals(Finding.SshOther, weird.finding)
        assertTrue("what was said survives: ${weird.text}", weird.text.contains("flux capacitor misaligned"))
    }

    @Test fun theWholeCheckUpStopsAtTheFirstThingItCannotGetPast() {
        val unreachable = ConnectDoctor.run { throw SshConnectException("h", 22, java.net.ConnectException("Connection refused")) }
        assertEquals(listOf("ssh", "claude", "codex", "cursor", "antigravity", "python"), unreachable.map { it.id })
        assertEquals(listOf(Verdict.Fail, Verdict.Skipped, Verdict.Skipped, Verdict.Skipped, Verdict.Skipped, Verdict.Skipped), unreachable.map { it.verdict })

        val dead = ConnectDoctor.run { app.pervio.core.Commander { throw java.io.IOException("channel closed") } }
        assertEquals(listOf(Verdict.Fail to Finding.ExecFailed), dead.map { it.verdict to it.finding })

        val healthy = ConnectDoctor.run { app.pervio.core.Commander { CommandResult(kv("/c", "yes", "/p", codex = "/x", cursor = "/a", antigravity = "/g"), "", 0) } }
        assertEquals(listOf("ssh", "claude", "creds", "codex", "cursor", "antigravity", "python"), healthy.map { it.id })
        assertTrue(healthy.all { it.verdict == Verdict.Pass })
        val codexOnly = ConnectDoctor.run { app.pervio.core.Commander { CommandResult(kv("", "no", "/p", codex = "/x"), "", 0) } }
        assertEquals(listOf(Verdict.Pass, Verdict.Note, Verdict.Pass, Verdict.Note, Verdict.Note, Verdict.Pass), codexOnly.map { it.verdict })
    }

    // ---- the probe itself

    @Test fun theProbeIsTheIosAppsOwnByteForByte() {
        val swift = File("../../ios/Sources/Services/ConnectDoctor.swift").readText()
        val start = swift.indexOf("static let probeCommand = #\"\"\"\n") + "static let probeCommand = #\"\"\"\n".length
        val end = swift.indexOf("\"\"\"#", start)
        // A Swift literal of several lines drops the indentation its closing mark stands at.
        val indent = swift.substring(swift.lastIndexOf('\n', end) + 1, end)
        val literal = swift.substring(start, swift.lastIndexOf('\n', end)).split('\n').joinToString("\n") { it.removePrefix(indent) }
        assertEquals(literal, ConnectDoctor.probeCommand)
    }

    @Test fun theProbeIsPlainShellAndAsksForEveryKeyTheVerdictReads() {
        val cmd = ConnectDoctor.probeCommand
        for (key in listOf("CLAUDE=", "CREDS=", "CODEX=", "CURSOR=", "ANTIGRAVITY=", "PYTHON=", "SCRIPTS=")) assertTrue(key, cmd.contains(key))
        assertFalse("it must not need our scripts: it runs on a machine that has none", cmd.contains(".pervio/bin/pervio-"))
        assertTrue("run by sh, whatever the account's shell", cmd.startsWith("/bin/sh <<'"))
    }

    @Test fun claudeIsLookedForWhereTheLauncherLooksForIt() {
        // A computer the app is working on must never be told Claude is not installed:
        // the probe looks in every place the launcher itself does.
        val body = File("../../server/bin/pervio-chat").readText().substringAfter("find_cli() {").take(4000)
        val places = body.substringAfter("for c in ").substringBefore("; do").replace("\\\n", " ").split(' ', '\n').filter { it.isNotEmpty() }
        assertTrue("could not read the launcher's list: $places", places.size > 8)
        for (place in places) assertTrue("the launcher looks in $place; the check-up does not", ConnectDoctor.probeCommand.contains(place.replace("\$name", "\$1")))
        assertTrue(places.any { it.contains(".local/bin") })
    }

    /** Codex and Cursor are looked for by the names the launcher starts them by (pervio-chat `engines`): `codex`; `agent`, then Cursor's older name. */
    @Test fun codexAndCursorAreLookedForByTheLaunchersNames() {
        val launcher = File("../../server/bin/pervio-chat").readText()
        assertTrue(launcher.contains("\"\$(find_cli codex)\""))
        assertTrue(launcher.contains("cur=\"\$(find_cli agent)\"; [[ -z \"\$cur\" ]] && cur=\"\$(find_cli cursor-agent)\""))
        val probe = ConnectDoctor.probeCommand
        assertTrue(probe.contains("echo \"CODEX=\$(find_cli codex)\""))
        assertTrue(probe.contains("cur=\"\$(find_cli agent)\"; [ -n \"\$cur\" ] || cur=\"\$(find_cli cursor-agent)\""))
        assertTrue(probe.contains("echo \"CURSOR=\$cur\""))
    }

    @Test fun inTheSandboxTheProbeFindsClaudeWhereAnInstallerPutsItAndSaysSoWhereThereIsNone() {
        val box = Sandbox.require()
        Ssh.connect(box.target).use { conn ->
            // The whole check-up over a real login: it gets in, and the probe's other lines answer.
            val whole = ConnectDoctor.run { app.pervio.core.Commander { conn.run(it) } }
            assertEquals(Verdict.Pass to Finding.SshPass, whole[0].verdict to whole[0].finding)
            assertEquals(Verdict.Pass, whole.first { it.id == "python" }.verdict)
            // The sandbox has a stand-in for each agent (server/tests/shim: claude, codex, and Cursor's `agent`): all three found,
            // and its Claude is not signed in — grey, with two other agents there — so nothing is red.
            assertEquals("$whole", listOf(Verdict.Pass, Verdict.Pass, Verdict.Pass, Verdict.Pass), listOf("claude", "codex", "cursor", "antigravity").map { id -> whole.first { it.id == id }.verdict })
            assertTrue("$whole", whole.none { it.verdict == Verdict.Fail })

            val base = conn.run("printf %s \"\$HOME\"").stdout.trim() + "/doctor-probe-" + UUID.randomUUID().toString().take(8)
            fun probe(home: String) = ConnectDoctor.judge(conn.run(
                "env -i HOME=${shq(home)} PATH=/usr/bin:/bin:/usr/sbin:/sbin SHELL=/bin/sh \"\${SHELL:-/bin/zsh}\" -c ${shq(ConnectDoctor.probeCommand)}").stdout)
            try {
                for (place in listOf(".local/bin", ".nvm/versions/node/v22.1.0/bin", "Library/pnpm")) {
                    val home = base + "/" + place.replace("/", "_")
                    conn.run("mkdir -p ${shq("$home/$place")} && printf '#!/bin/sh\\n' > ${shq("$home/$place/claude")} && chmod +x ${shq("$home/$place/claude")}")
                    val claude = probe(home).first { it.id == "claude" }
                    assertEquals("claude sits in ~/$place: ${claude.text}", Verdict.Pass, claude.verdict)
                    assertEquals("$home/$place/claude", claude.text)
                }
                // Is Antigravity installed for the whole machine — in a place the probe looks whatever the home is? A scratch
                // home cannot hide that, and the computer these tests run on has one (/opt/homebrew/bin/agy, since 2026-12-07).
                val agyEverywhere = conn.run("for d in /opt/homebrew/bin /usr/local/bin /snap/bin /opt/local/bin; do [ -x \"\$d/agy\" ] && echo yes; done; true").stdout.contains("yes")
                // One agent is enough, whichever it is, wherever its installer put it: the others are grey, nothing is red.
                // (Antigravity alone in a home's own folder is tried where the machine has none: the probe's later places win.)
                for ((label, place, name, row) in listOf(
                    listOf("codex", ".local/bin", "codex", "codex"), listOf("codex-nvm", ".nvm/versions/node/v22.1.0/bin", "codex", "codex"),
                    listOf("cursor", ".local/bin", "agent", "cursor"), listOf("cursor-old-name", ".local/bin", "cursor-agent", "cursor")) +
                    (if (agyEverywhere) emptyList() else listOf(listOf("antigravity", ".local/bin", "agy", "antigravity")))) {
                    val home = "$base/$label"
                    conn.run("mkdir -p ${shq("$home/$place")} && printf '#!/bin/sh\\n' > ${shq("$home/$place/$name")} && chmod +x ${shq("$home/$place/$name")}")
                    val checks = probe(home)
                    // A home our scripts were never laid down in ends with the forecast that they will be.
                    assertEquals("$label: $checks", listOf("claude", "codex", "cursor", "antigravity", "python", "scripts"), checks.map { it.id })
                    assertTrue("$label: $checks", checks.none { it.verdict == Verdict.Fail })
                    assertEquals("$label", Verdict.Pass to "$home/$place/$name", checks.first { it.id == row }.let { it.verdict to it.text })
                    assertEquals("$label: the others are grey", if (agyEverywhere) 2 else 3, checks.count { it.verdict == Verdict.Note })
                }
                // A home with nothing in it: no agent at all, said so on every agent row, and the other lines still answer.
                conn.run("mkdir -p ${shq("$base/empty")}")
                val empty = probe("$base/empty")
                // No agent at all — unless the machine itself has Antigravity, which then is the one agent there.
                assertEquals(if (agyEverywhere) listOf(Verdict.Note, Verdict.Note, Verdict.Note, Verdict.Pass) else listOf(Verdict.Fail, Verdict.Fail, Verdict.Fail, Verdict.Fail),
                    empty.take(4).map { it.verdict })
                assertEquals(Verdict.Pass, empty.first { it.id == "python" }.verdict)
                assertEquals("its scripts were never laid down there", Finding.ScriptsWillPave, empty.first { it.id == "scripts" }.finding)
            } finally {
                conn.run("rm -rf ${shq(base)}")
                assertEquals("the test's homes were removed", "gone", conn.run("[ -e ${shq(base)} ] && echo left || echo gone").stdout.trim())
            }
        }
        // A wrong key is the third usual reason, from a real refusal.
        val refused = ConnectDoctor.run { Ssh.connect(box.target.copy(credential = SshCredential.PrivateKey(box.privateKey2))).let { c -> app.pervio.core.Commander { c.run(it) } } }
        assertEquals(Finding.SshAuth, refused[0].finding)
        // Nothing listening is the first.
        val nobody = ConnectDoctor.run { Ssh.connect(box.target.copy(port = 1)).let { c -> app.pervio.core.Commander { c.run(it) } } }
        assertEquals("nothing listens there: ${nobody[0].text}", Finding.SshRefused, nobody[0].finding)
    }
}
