package app.pervio.core.chat

import app.pervio.core.shq
import app.pervio.core.ssh.Sandbox
import app.pervio.core.ssh.Ssh
import app.pervio.core.ssh.SshExec
import app.pervio.core.ssh.run
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Test
import java.io.File
import java.util.UUID

/**
 * The in-app terminal's side of the contract with `pervio-term`: which tmux
 * session a folder gets, what the channel runs, and — in the sandbox, with a
 * real tmux — that what is typed runs, that the screen is still there when
 * the terminal is opened again, and that it takes a new size.
 */
class TerminalsTest {
    private val settings = TurnSettings(launcherDir = "~/.pervio/bin", projectDir = "~/my app")

    @Test fun aFoldersTerminalIsNamedAfterTheFolder() {
        assertEquals("Users-me-my-app", Terminals.sessionName("/Users/me/my app"))
        assertEquals("work-site-v2", Terminals.sessionName("~/work/site.v2/"))
        assertEquals("项目-一", Terminals.sessionName("/项目/一"))   // letters of any script are kept, as on the other phone
        assertEquals("main", Terminals.sessionName("~"))
        assertEquals("main", Terminals.sessionName(""))
        assertEquals("exec ~/.pervio/bin/pervio-term --session 'my-app' --dir '~/my app'", Terminals.command(settings))
        assertEquals("exec ~/.pervio/bin/pervio-term --session 'srv-it-s' --dir '/srv/it'\\''s'", Terminals.command(settings, "/srv/it's"))
        // Held to the iOS source: the same command, the same rule for the name.
        val ios = File("../../ios/Sources/Views/TerminalScreen.swift").readText()
        assertTrue(ios.contains("\"exec \\(profile.termLauncher) --session \\(shq(session)) --dir \\(shq(dir))\""))
        assertTrue(ios.contains("CharacterSet.alphanumerics.contains(\$0) ? Character(\$0) : \"-\"") && ios.contains("trimmed.isEmpty ? \"main\" : trimmed"))
    }

    @Test fun theRowOfKeysIsTheIosAppsRow() {
        assertEquals("1234567890", Terminals.digits.joinToString("") { it.title })
        assertEquals(listOf("esc", "tab", "←", "↓", "↑", "→", "^C", "^D", "^Z", "^R", "^L", "/", "-", "_", ".", ",", "|", "~", "Home", "End", "PgUp", "PgDn"), Terminals.shortcuts.map { it.title })
        fun bytes(title: String) = Terminals.shortcuts.first { it.title == title }.bytes!!.map { it.toInt() }
        assertEquals(listOf(0x1b), bytes("esc")); assertEquals(listOf(0x09), bytes("tab"))
        assertEquals(listOf(0x03), bytes("^C")); assertEquals(listOf(0x04), bytes("^D")); assertEquals(listOf(0x1a), bytes("^Z"))
        assertEquals(listOf(0x12), bytes("^R")); assertEquals(listOf(0x0c), bytes("^L")); assertEquals(listOf('|'.code), bytes("|"))
        // The arrows and the paging keys are named, not bytes: which bytes they are depends on what is on the screen.
        assertEquals(listOf(Terminals.Named.Left, Terminals.Named.Down, Terminals.Named.Up, Terminals.Named.Right, Terminals.Named.Home, Terminals.Named.End, Terminals.Named.PageUp, Terminals.Named.PageDown),
            Terminals.shortcuts.mapNotNull { it.named })
    }

    @Test fun anAnswerAboutTheWindowsSizeIsNeverSentOn() {
        fun b(s: String) = s.toByteArray(Charsets.ISO_8859_1)
        assertTrue(Terminals.isSizeReport(b("\u001b[8;25;52t")))
        assertTrue(Terminals.isSizeReport(b("\u001b[4;800;600t")))
        assertTrue(Terminals.isSizeReport(b("\u001b[6;16;8t")))
        assertFalse("a key is a key", Terminals.isSizeReport(b("\u001b[A")))
        assertFalse(Terminals.isSizeReport(b("ls -l\r")))
        assertFalse("only the whole of it", Terminals.isSizeReport(b("\u001b[8;25;52tx")))
    }

    // ---- for real

    /** Read what the terminal prints until [marker] has appeared (or [seconds] have passed), and hand back all of it. */
    private fun SshExec.readUntil(marker: String, seconds: Int = 20): String {
        val seen = StringBuilder()
        val deadline = System.currentTimeMillis() + seconds * 1000
        val buffer = ByteArray(8192)
        while (System.currentTimeMillis() < deadline && !seen.contains(marker)) {
            if (stdout.available() > 0) seen.append(String(buffer, 0, stdout.read(buffer), Charsets.UTF_8)) else Thread.sleep(50)
        }
        return seen.toString()
    }

    @Test fun inTheSandboxWhatIsTypedRuns_andTheScreenIsStillThereWhenTheTerminalIsOpenedAgain() {
        val box = Sandbox.require()
        val s = TurnSettings(launcherDir = box.launcherDir, projectDir = box.projectDir)
        Ssh.connect(box.target).use { conn ->
            val dir = conn.run("mkdir -p ${shq(box.projectDir + "/term-" + UUID.randomUUID().toString().take(6))} && cd ${shq(box.projectDir)}/term-* && pwd -P").stdout.trim().lines().last()
            Assume.assumeTrue("the sandbox computer has no tmux", conn.run("${box.launcherDir}/pervio-term --list 2>&1; true").stdout.let { !it.contains("tmux not found") })
            val mark = "mark" + UUID.randomUUID().toString().take(6)
            try {
                // Attached at one size; told another; a command typed like keys runs in the folder.
                conn.execOnTerminal(Terminals.command(s, dir), cols = 90, rows = 28).use { term ->
                    term.readUntil("\$", 15)
                    term.resize(cols = 120, rows = 40)
                    // The new size reaches the shell a moment after tmux hears of it (it redraws the screen first):
                    // a command typed in that moment still sees the old one — measured, it printed 90x28.
                    term.readUntil("never printed", 1)
                    term.stdin.write("echo $mark-\$(basename \"\$PWD\")-\$(tput cols)x\$(tput lines)\r".toByteArray()); term.stdin.flush()
                    val screen = term.readUntil("$mark-${dir.substringAfterLast('/')}-120x40")
                    assertTrue("it ran in the folder, at the new size: ${screen.takeLast(400)}", screen.contains("$mark-${dir.substringAfterLast('/')}-120x40"))
                    assertFalse("no answer about the window's size was typed into the shell", screen.contains("t: command not found") || Regex(";\\d+;\\d+t").containsMatchIn(screen.substringAfter(mark)))
                }
                // The session is the folder's, by name, and outlives the channel.
                assertTrue(conn.run(Terminals.list(s)).stdout.lines().any { it.startsWith(Terminals.sessionName(dir) + ":") })
                // Opened again: the same live screen, with what was printed before still on it.
                conn.execOnTerminal(Terminals.command(s, dir), cols = 120, rows = 40).use { again ->
                    val screen = again.readUntil("$mark-${dir.substringAfterLast('/')}-120x40", 15)
                    assertTrue("what happened before is still there: ${screen.takeLast(400)}", screen.contains("$mark-${dir.substringAfterLast('/')}-120x40"))
                }
            } finally {
                conn.run(Terminals.kill(s, dir) + " 2>/dev/null; true")
                conn.run("rmdir ${shq(dir)}")
            }
            assertFalse("ended when told to", conn.run(Terminals.list(s) + " 2>/dev/null; true").stdout.lines().any { it.startsWith(Terminals.sessionName(dir) + ":") })
        }
    }
}
