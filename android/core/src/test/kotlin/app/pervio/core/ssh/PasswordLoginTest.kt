package app.pervio.core.ssh

import org.apache.sshd.server.Environment
import org.apache.sshd.server.ExitCallback
import org.apache.sshd.server.SshServer
import org.apache.sshd.server.auth.password.PasswordAuthenticator
import org.apache.sshd.server.channel.ChannelSession
import org.apache.sshd.server.command.Command
import org.apache.sshd.server.command.CommandFactory
import org.apache.sshd.server.keyprovider.SimpleGeneratorHostKeyProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.InputStream
import java.io.OutputStream

/**
 * Logging in with a password. The sandbox sshd takes keys only (a password
 * there would have to be a real account's), so the other end here is a small
 * SSH server in the test's own process, with one user and one password, that
 * answers any command with the command itself.
 */
class PasswordLoginTest {
    private lateinit var server: SshServer
    private lateinit var hostKey: String

    @Before fun start() {
        server = SshServer.setUpDefaultServer().apply {
            host = "127.0.0.1"
            port = 0
            keyPairProvider = SimpleGeneratorHostKeyProvider()
            passwordAuthenticator = PasswordAuthenticator { user, password, _ -> user == "tester" && password == "correct horse battery" }
            commandFactory = CommandFactory { _, command -> Echo(command) }
        }
        server.start()
        // The way the app learns a computer's key: asked for without logging in.
        hostKey = Ssh.fetchHostKey("127.0.0.1", server.port)
    }

    @After fun stop() {
        if (::server.isInitialized) server.stop(true)
    }

    private fun endpoint(password: String, pin: String = hostKey) =
        SshEndpoint("127.0.0.1", server.port, "tester", SshCredential.Password(password), pin)

    @Test fun theRightPasswordLogsInAndRunsACommand() {
        assertNotNull("a key that can be shown as a fingerprint", HostKeyLine.fingerprint(hostKey))
        Ssh.connect(endpoint("correct horse battery")).use { c ->
            assertTrue(c.isConnected)
            val got = c.run("echo 'it works'")
            assertEquals("ran: echo 'it works'\n", got.stdout)
            assertEquals(0, got.exitStatus)
        }
    }

    @Test fun aWrongPasswordIsRefusedAsALoginNotAsAnUnreachableComputer() {
        try {
            Ssh.connect(endpoint("wrong")).close()
            fail("logged in with a wrong password")
        } catch (e: SshAuthException) {
            assertEquals(server.port, e.port)
        }
    }

    @Test fun thePasswordIsNotOfferedToAComputerShowingAnotherKey() {
        val other = SshServer.setUpDefaultServer().apply {
            host = "127.0.0.1"; port = 0
            keyPairProvider = SimpleGeneratorHostKeyProvider()
            passwordAuthenticator = PasswordAuthenticator { _, _, _ -> fail("a password reached a computer whose key was not the pinned one"); false }
        }
        other.start()
        try {
            Ssh.connect(SshEndpoint("127.0.0.1", other.port, "tester", SshCredential.Password("correct horse battery"), hostKey)).close()
            fail("connected to a computer showing a key that was not pinned")
        } catch (e: HostKeyMismatchException) {
            assertTrue(HostKeyLine.same(e.pinned, hostKey))
        } finally {
            other.stop(true)
        }
    }

    private class Echo(private val command: String) : Command {
        private lateinit var out: OutputStream
        private lateinit var exit: ExitCallback
        override fun setInputStream(input: InputStream) = Unit
        override fun setOutputStream(output: OutputStream) { out = output }
        override fun setErrorStream(err: OutputStream) = Unit
        override fun setExitCallback(callback: ExitCallback) { exit = callback }
        override fun start(channel: ChannelSession, env: Environment) {
            out.write("ran: $command\n".toByteArray())
            out.flush()
            exit.onExit(0)
        }
        override fun destroy(channel: ChannelSession) = Unit
    }
}
