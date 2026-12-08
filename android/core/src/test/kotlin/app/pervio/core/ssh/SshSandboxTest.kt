package app.pervio.core.ssh

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/**
 * What the app needs of an SSH library, asked of the real thing: a sandbox
 * sshd with a pinned host key, an ed25519 client key, a ForceCommand, and
 * three more daemons to hop through. Nothing here is a fake.
 */
class SshSandboxTest {
    private lateinit var box: Sandbox

    @Before fun sandbox() { box = Sandbox.require() }

    private fun String.q() = "'" + replace("'", "'\\''") + "'"
    private fun SshExec.text(): String = stdout.bufferedReader().readText()

    // MARK: one machine

    @Test fun connectsWithThePinnedKeyAndRunsACommand() {
        Ssh.connect(box.target).use { c ->
            assertTrue(c.isConnected)
            c.exec("echo hello-pervio-7391").use { e ->
                assertEquals("hello-pervio-7391\n", e.text())
                assertEquals(0, e.awaitExit(5000))
            }
        }
    }

    @Test fun exitStatusAndStderrComeBackSeparately() {
        Ssh.connect(box.target).use { c ->
            c.exec("sh -c " + "echo out; echo err 1>&2; exit 3".q()).use { e ->
                val err = thread(start = true) { }.let { e.stderr.bufferedReader() }
                assertEquals("out\n", e.text())
                assertEquals("err\n", err.readText())
                assertEquals(3, e.awaitExit(5000))
            }
        }
    }

    @Test fun aKeyOtherThanThePinnedOneIsRefusedAndNamed() {
        val wrong = box.target.copy(pinnedHostKey = box.jump.pinnedHostKey)
        try {
            Ssh.connect(wrong).close()
            fail("connected to a machine showing a key that was not pinned")
        } catch (e: HostKeyMismatchException) {
            assertEquals(box.port, e.port)
            assertTrue("it must say what was shown: ${e.presented}", HostKeyLine.same(e.presented, box.pinnedHostKey))
            assertTrue(HostKeyLine.same(e.pinned, box.jump.pinnedHostKey))
        }
    }

    @Test fun theHostKeyCanBeReadWithoutTrustingItOrLoggingIn() {
        val shown = Ssh.fetchHostKey(box.host, box.port)
        assertTrue("got: $shown", HostKeyLine.same(shown, box.pinnedHostKey))
        assertFalse(HostKeyLine.same(shown, box.jump.pinnedHostKey))
    }

    @Test fun aKeyTheMachineDoesNotKnowIsAnAuthFailureThere() {
        // The target authorizes the first client key only.
        val stranger = box.target.copy(credential = SshCredential.PrivateKey(box.privateKey2))
        try {
            Ssh.connect(stranger).close()
            fail("logged in with a key the machine does not authorize")
        } catch (e: SshAuthException) {
            assertEquals(box.port, e.port)
        }
    }

    @Test fun textThatIsNotAKeyIsAnAuthFailureNotACrash() {
        val junk = box.target.copy(credential = SshCredential.PrivateKey("-----BEGIN OPENSSH PRIVATE KEY-----\nAAAA\n-----END OPENSSH PRIVATE KEY-----\n"))
        try {
            Ssh.connect(junk).close()
            fail("logged in with a key that is not one")
        } catch (e: SshAuthException) {
            assertEquals(box.port, e.port)
        }
    }

    @Test fun nothingListeningIsAConnectFailure() {
        try {
            Ssh.connect(box.target.copy(port = 1), connectTimeoutMs = 3000).close()
            fail("connected to a closed port")
        } catch (e: SshConnectException) {
            assertEquals(1, e.port)
        }
    }

    // MARK: a command that runs for a while

    @Test fun outputArrivesWhileTheCommandIsStillRunning() {
        Ssh.connect(box.target).use { c ->
            c.exec("sh -c " + "for i in 1 2 3; do echo tick \$i; sleep 0.5; done".q()).use { e ->
                val at = ArrayList<Long>()
                val lines = ArrayList<String>()
                BufferedReader(InputStreamReader(e.stdout)).forEachLine { lines += it; at += System.nanoTime() }
                assertEquals(listOf("tick 1", "tick 2", "tick 3"), lines)
                val spreadMs = (at.last() - at.first()) / 1_000_000
                assertTrue("the three lines came ${spreadMs} ms apart in all: not streamed", spreadMs >= 700)
            }
        }
    }

    @Test fun whatIsWrittenReachesTheCommand() {
        Ssh.connect(box.target).use { c ->
            c.exec("cat").use { e ->
                e.stdin.write("first line\nsecond\n".toByteArray())
                e.stdin.close()
                assertEquals("first line\nsecond\n", e.text())
                assertEquals(0, e.awaitExit(5000))
            }
        }
    }

    @Test fun twoCommandsRunOverOneConnectionAtTheSameTime() {
        Ssh.connect(box.target).use { c ->
            val order = CopyOnWriteArrayList<String>()
            val slow = thread { c.exec("sh -c " + "sleep 1; echo slow".q()).use { order += it.text().trim() } }
            Thread.sleep(150)
            c.exec("echo fast").use { order += it.text().trim() }
            slow.join(8000)
            assertEquals(listOf("fast", "slow"), order.toList())
        }
    }

    @Test fun closingARunningCommandDoesNotHang() {
        Ssh.connect(box.target).use { c ->
            val started = System.nanoTime()
            // A duration nothing else sleeps for, so that the test can clear it away afterwards.
            val e = c.exec("sleep 27.1828")
            Thread.sleep(300)
            e.close()
            c.exec("echo still-here").use { assertEquals("still-here\n", it.text()) }
            assertTrue("closing took ${(System.nanoTime() - started) / 1_000_000} ms", System.nanoTime() - started < 5_000_000_000)
            // Letting go does not stop the far side; this does.
            c.exec("pkill -f " + "[s]leep 27.1828".q() + " || true").use { it.text() }
        }
    }

    // MARK: terminal and tunnel

    @Test fun aTerminalHasTheSizeItWasGivenAndFollowsAResize() {
        Ssh.connect(box.target).use { c ->
            c.execOnTerminal("sh -c " + "stty size; read x; stty size".q(), cols = 100, rows = 30).use { e ->
                val out = BufferedReader(InputStreamReader(e.stdout))
                assertEquals("30 100", out.readLine().trim())
                e.resize(cols = 132, rows = 43)
                e.stdin.write("\n".toByteArray()); e.stdin.flush()
                var line = out.readLine().trim()
                if (line.isEmpty()) line = out.readLine().trim()   // the terminal echoes the newline we typed
                assertEquals("43 132", line)
            }
        }
    }

    @Test fun aTunnelCarriesBytesToAPortOnTheFarSide() {
        Ssh.connect(box.target).use { c ->
            c.openTunnel("127.0.0.1", Sandbox.pagePort()).use { t ->
                t.output.write("GET / HTTP/1.0\r\nHost: 127.0.0.1\r\n\r\n".toByteArray()); t.output.flush()
                val head = BufferedReader(InputStreamReader(t.input)).readLine()
                assertTrue("got: $head", head.startsWith("HTTP/1."))
            }
        }
    }

    // MARK: through other machines

    @Test fun oneHop() {
        Ssh.connect(box.target, route = listOf(box.jumpHop)).use { c ->
            c.exec("echo through-one").use { assertEquals("through-one\n", it.text()) }
        }
    }

    @Test fun twoHops() {
        Ssh.connect(box.target, route = listOf(box.entryHop, box.jumpHop)).use { c ->
            c.exec("echo through-two").use { assertEquals("through-two\n", it.text()) }
        }
    }

    @Test fun aHopThatTakesADifferentKeyThanTheTarget() {
        Ssh.connect(box.target, route = listOf(box.entryHop, box.keyedHop)).use { c ->
            c.exec("echo through-keyed").use { assertEquals("through-keyed\n", it.text()) }
        }
    }

    @Test fun theWrongKeyAtAHopNamesThatHop() {
        val keyedWithFirstKey = box.keyedHop.copy(credential = SshCredential.PrivateKey(box.privateKey))
        try {
            Ssh.connect(box.target, route = listOf(box.entryHop, keyedWithFirstKey)).close()
            fail("got through a hop with a key it does not take")
        } catch (e: SshAuthException) {
            assertEquals(box.keyed.port, e.port)
        }
    }

    @Test fun theWrongPinAtAHopNamesThatHop() {
        val jumpWrongPin = box.jumpHop.copy(pinnedHostKey = box.pinnedHostKey)
        try {
            Ssh.connect(box.target, route = listOf(jumpWrongPin)).close()
            fail("went through a hop showing a key that was not pinned for it")
        } catch (e: HostKeyMismatchException) {
            assertEquals(box.jump.port, e.port)
            assertTrue(HostKeyLine.same(e.presented, box.jump.pinnedHostKey))
        }
    }

    @Test fun theTargetsKeyIsReadThroughARoute() {
        val shown = Ssh.fetchHostKey(box.host, box.port, route = listOf(box.entryHop, box.jumpHop))
        assertTrue("got: $shown", HostKeyLine.same(shown, box.pinnedHostKey))
    }

    @Test fun aHostKeyLineIgnoresItsCommentButNotItsKey() {
        assertTrue(HostKeyLine.same("ssh-ed25519 AAAAkey me@box", "ssh-ed25519  AAAAkey"))
        assertFalse(HostKeyLine.same("ssh-ed25519 AAAAkey", "ssh-ed25519 AAAAother"))
        assertFalse(HostKeyLine.same("ssh-ed25519 AAAAkey", "ssh-rsa AAAAkey"))
        assertFalse("an empty pin matches nothing", HostKeyLine.same("", ""))
        assertNotEquals("", box.pinnedHostKey)
    }
}
