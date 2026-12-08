package app.pervio.core.provision

import app.pervio.core.CommandResult
import app.pervio.core.Commander
import app.pervio.core.sessions.SessionService
import app.pervio.core.ssh.Sandbox
import app.pervio.core.ssh.Ssh
import app.pervio.core.ssh.run
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ProvisionerTest {
    private val bin = File("../../server/bin")
    private val templatesDir = File("../../server/templates")

    // MARK: the stamp

    /**
     * The stamp this app computes over server/bin is the one install.sh writes:
     * the same pipeline as its "Revision stamp" section, run here in a shell —
     * names in C order, "name NUL content NUL", shasum, sixteen characters.
     */
    @Test fun theStampIsTheOneInstallShComputes() {
        val files = Provisioning.files(bin)
        assertTrue("no scripts found in ${bin.path}", files.size > 10)
        val pipeline = "for name in $(ls -A | grep -v -e '^\\.' -e '^__pycache__$' | LC_ALL=C sort); do " +
            "printf '%s' \"\$name\"; printf '\\0'; cat \"\$name\"; printf '\\0'; done | shasum -a 256 | cut -c1-16"
        val p = ProcessBuilder("bash", "-c", pipeline).directory(bin).redirectErrorStream(true).start()
        val shell = p.inputStream.bufferedReader().readText().trim()
        assertEquals(0, p.waitFor())
        assertEquals(shell, Provisioning.rev(files))
        assertEquals(16, shell.length)
    }

    @Test fun whatShipsIsEverythingButDotfilesAndThePythonCache() {
        val names = Provisioning.files(bin).map { it.name }
        assertEquals(names.sorted(), names)
        assertTrue(names.none { it.startsWith(".") || it == "__pycache__" })
        assertTrue("pervio-run" in names && "_pervio_lib.py" in names)
    }

    // MARK: the commands, as the iOS app sends them

    @Test fun aFileGoesOverInChunksAndIsMadeRunnableOnlyIfItIsOne() {
        val big = ByteArray(Provisioning.chunkBytes + 10) { (it % 251).toByte() }
        val cmds = Provisioning.chunkCommands("pervio-run", big)
        assertEquals(3, cmds.size)
        assertTrue(cmds[0].startsWith("printf '%s' '") && cmds[0].endsWith(" >> ~/.pervio/bin/.stage/'pervio-run'.b64"))
        assertEquals(
            "base64 --decode < ~/.pervio/bin/.stage/'pervio-run'.b64 > ~/.pervio/bin/.stage/'pervio-run' " +
                "&& rm ~/.pervio/bin/.stage/'pervio-run'.b64 && chmod 755 ~/.pervio/bin/.stage/'pervio-run'",
            cmds[2],
        )
        assertTrue("data files are not made runnable", "chmod" !in Provisioning.chunkCommands("_pervio_lib.py", ByteArray(3)).last())
        assertTrue("chmod" !in Provisioning.chunkCommands("pervio-brief.md", ByteArray(3)).last())
    }

    @Test fun publishMovesEverythingThenStampsThenSweeps() {
        val cmd = Provisioning.publishCommand(listOf("a", "b c"), "0123456789abcdef")
        assertEquals(
            "mv -f ~/.pervio/bin/.stage/'a' ~/.pervio/bin/'a' && mv -f ~/.pervio/bin/.stage/'b c' ~/.pervio/bin/'b c' " +
                "&& printf '%s' '0123456789abcdef' > ~/.pervio/bin/.pervio-rev && rm -rf ~/.pervio/bin/.stage && echo PERVIO-PAVE-OK",
            cmd,
        )
        assertEquals(
            "rm -rf ~/.pervio/bin.prev && mkdir -p ~/.pervio/bin.prev && find ~/.pervio/bin -maxdepth 1 -type f " +
                "-exec cp -p {} ~/.pervio/bin.prev/ \\; && echo PERVIO-BACKUP-OK",
            Provisioning.backupCommand,
        )
    }

    // MARK: the order of a pass, against a computer that only records

    private class Recorder(val answer: (String) -> String) : Commander {
        val sent = ArrayList<String>()
        override fun run(command: String): CommandResult { sent += command; return CommandResult(answer(command), "", 0) }
    }
    private val two = listOf(ScriptFile("pervio-run", "#!/bin/sh\n".toByteArray()), ScriptFile("_pervio_lib.py", "x = 1\n".toByteArray()))

    @Test fun aCurrentComputerIsOnlyAskedItsStamp() {
        val c = Recorder { Provisioning.rev(two) + "\n" }
        assertEquals(ProvisionOutcome.UpToDate, Provisioner(c, two).ensureCurrent())
        assertEquals(listOf(Provisioning.probeCommand), c.sent)
    }

    @Test fun aStaleComputerIsPavedInOrder() {
        val c = Recorder { cmd ->
            when {
                cmd == Provisioning.probeCommand -> "PERVIO-NO-REV"
                "PERVIO-BACKUP-OK" in cmd -> "PERVIO-BACKUP-OK"
                "PERVIO-PAVE-OK" in cmd -> "PERVIO-PAVE-OK"
                "PERVIO-SMOKE-OK" in cmd -> "PERVIO-SMOKE-OK"
                else -> ""
            }
        }
        assertEquals(ProvisionOutcome.Paved(Provisioning.rev(two)), Provisioner(c, two).ensureCurrent())
        fun at(needle: String) = c.sent.indexOfFirst { needle in it }.also { assertTrue("never sent: $needle", it >= 0) }
        assertTrue(at(".stage && mkdir") < at(">> ~/.pervio/bin/.stage/"))
        assertTrue("the backup is taken only once everything has landed", at("base64 --decode") < at("PERVIO-BACKUP-OK"))
        assertTrue("never published without a copy to go back to", at("PERVIO-BACKUP-OK") < at("PERVIO-PAVE-OK"))
        assertTrue(at("PERVIO-PAVE-OK") < at("pervio-run list"))
        assertTrue("nothing is restored when the smoke test passes", c.sent.none { "bin.prev/*" in it })
    }

    @Test fun aFailedSmokeTestPutsThePreviousSetBack() {
        val c = Recorder { cmd ->
            when {
                cmd == Provisioning.probeCommand -> "0000000000000000"
                "PERVIO-BACKUP-OK" in cmd -> "PERVIO-BACKUP-OK"
                "PERVIO-PAVE-OK" in cmd -> "PERVIO-PAVE-OK"
                "PERVIO-SMOKE-OK" in cmd -> "PERVIO-SMOKE-BAD"
                "PERVIO-RESTORED" in cmd -> "PERVIO-RESTORED"
                else -> ""
            }
        }
        assertEquals(ProvisionOutcome.Restored(Provisioning.rev(two)), Provisioner(c, two).ensureCurrent())
        assertEquals(Provisioning.restoreCommand, c.sent.last())
    }

    @Test fun aRefusedBackupStopsBeforeAnythingIsReplaced() {
        val c = Recorder { cmd -> if (cmd == Provisioning.probeCommand) "PERVIO-NO-REV" else "" }
        assertTrue(Provisioner(c, two).ensureCurrent() is ProvisionOutcome.Failed)
        assertTrue(c.sent.none { "mv -f" in it })
    }

    @Test fun onlyTheSeedsTheComputerLacksAreSent() {
        val seeds = listOf(ScriptFile("have.json", "{}".toByteArray()), ScriptFile("lack.json", "{\"a\":1}".toByteArray()), ScriptFile("notes.txt", "x".toByteArray()))
        val c = Recorder { cmd -> if (cmd == Provisioning.probeCommand) Provisioning.rev(two) else if (cmd.startsWith("mkdir -p ~/.pervio/templates &&")) "lack.json\n" else "" }
        assertEquals(ProvisionOutcome.UpToDate, Provisioner(c, two, seeds).ensureCurrent())
        assertTrue(c.sent.any { ".seed/'lack.json'" in it })
        assertTrue("a template already there is never written", c.sent.none { ".seed/'have.json'" in it })
        assertTrue("only .json files are seeds", c.sent.none { "notes.txt" in it })
        assertEquals(Provisioning.seedCleanupCommand, c.sent.last())
    }

    // MARK: the real thing

    /**
     * A real pave of the sandbox, over real SSH: the stamp it ends with is this
     * build's, the scripts run, a second pass finds nothing to do, and the
     * folders the sandbox has conversations in can be listed with them.
     */
    @Test fun theSandboxIsPavedAndThenCurrentAndItsScriptsAnswer() {
        val box = Sandbox.require()
        val scripts = Provisioning.files(bin)
        val seeds = Provisioning.files(templatesDir)
        val want = Provisioning.rev(scripts)
        Ssh.connect(box.target).use { c ->
            val computer = Commander { c.run(it) }
            // Whatever an earlier run left: take the stamp away, so that this run paves.
            c.run("rm -f ~/.pervio/bin/.pervio-rev")
            val log = ArrayList<String>()
            assertEquals(ProvisionOutcome.Paved(want), Provisioner(computer, scripts, seeds) { log += it }.ensureCurrent())
            assertEquals(want, c.run("cat ~/.pervio/bin/.pervio-rev").stdout)
            assertEquals("nothing left in the stage", "", c.run("ls ~/.pervio/bin/.stage 2>/dev/null").stdout)
            val listed = c.run("ls ~/.pervio/bin").stdout.lines().filter { it.isNotBlank() }.toSet()
            assertTrue("missing on the computer: ${scripts.map { it.name } - listed}", listed.containsAll(scripts.map { it.name }))
            assertEquals("a launcher is runnable", "yes", c.run("[ -x ~/.pervio/bin/pervio-run ] && echo yes").stdout.trim())
            assertEquals("a data file is not", "no", c.run("[ -x ~/.pervio/bin/_pervio_lib.py ] && echo yes || echo no").stdout.trim())
            assertEquals("what landed is byte for byte what was sent",
                Provisioning.rev(scripts.filter { it.name == "pervio-sessions" }),
                Provisioning.rev(listOf(ScriptFile("pervio-sessions", c.run("cat ~/.pervio/bin/pervio-sessions").stdout.toByteArray()))))
            assertEquals(seeds.filter { it.name.endsWith(".json") }.map { it.name }.sorted(),
                c.run("ls ~/.pervio/templates").stdout.lines().filter { it.endsWith(".json") }.sorted())

            assertEquals("a second pass has nothing to do", ProvisionOutcome.UpToDate, Provisioner(computer, scripts, seeds).ensureCurrent())

            val projects = SessionService(computer, box.launcherDir).projects()
            assertTrue("the paved scripts answer with JSON this app reads: $projects", projects.all { it.path.startsWith("/") })
        }
    }
}
