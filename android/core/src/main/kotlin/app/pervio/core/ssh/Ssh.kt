package app.pervio.core.ssh

import net.schmizz.keepalive.KeepAliveProvider
import net.schmizz.sshj.Config
import net.schmizz.sshj.DefaultConfig
import net.schmizz.sshj.SSHClient
import net.schmizz.sshj.common.Buffer
import net.schmizz.sshj.common.KeyType
import net.schmizz.sshj.connection.channel.direct.DirectConnection
import net.schmizz.sshj.connection.channel.direct.Session
import net.schmizz.sshj.connection.channel.direct.SessionChannel
import net.schmizz.sshj.transport.verification.HostKeyVerifier
import net.schmizz.sshj.userauth.UserAuthException
import net.schmizz.sshj.userauth.password.PasswordUtils
import java.io.Closeable
import java.io.InputStream
import java.io.OutputStream
import java.security.PublicKey
import java.util.Base64
import java.util.concurrent.TimeUnit

/** One machine on the way: where it is, who we are there, and the key it must show. */
data class SshEndpoint(
    val host: String,
    val port: Int = 22,
    val username: String,
    val credential: SshCredential,
    /** `ssh-ed25519 AAAA…` as `ssh-keyscan` prints it; anything after the key is ignored. */
    val pinnedHostKey: String,
)

sealed interface SshCredential {
    /** An OpenSSH private key, as the text of the file. */
    data class PrivateKey(val openssh: String, val passphrase: String? = null) : SshCredential
    data class Password(val value: String) : SshCredential
}

/** The machine showed a key other than the one pinned for it. Refused, never asked about. */
class HostKeyMismatchException(val host: String, val port: Int, val presented: String, val pinned: String) :
    Exception("the host key at $host:$port is not the pinned one")

/** The machine is the right one and would not let us in. */
class SshAuthException(val host: String, val port: Int, cause: Throwable?) :
    Exception("authentication failed at $host:$port", cause)

/** The machine could not be reached, or the conversation with it broke before login. */
class SshConnectException(val host: String, val port: Int, cause: Throwable?) :
    Exception("cannot reach $host:$port", cause)

/** A host key as one line of text, the form it is pinned and shown in. */
object HostKeyLine {
    fun of(key: PublicKey): String {
        val blob = Buffer.PlainBuffer().putPublicKey(key).compactData
        return KeyType.fromKey(key).toString() + " " + Base64.getEncoder().encodeToString(blob)
    }

    /** Type and key must match; a trailing comment does not count. */
    fun same(a: String, b: String): Boolean = fields(a) == fields(b) && fields(a).size == 2

    /**
     * The key's fingerprint the way OpenSSH prints it (`ssh-keygen -lf`):
     * `SHA256:` and the unpadded base64 of the hash of the key. What the
     * person compares before trusting a computer. null for a line that is not a key.
     */
    fun fingerprint(line: String): String? {
        val blob = runCatching { Base64.getDecoder().decode(fields(line).getOrNull(1) ?: return null) }.getOrNull() ?: return null
        if (blob.isEmpty()) return null
        val hash = java.security.MessageDigest.getInstance("SHA-256").digest(blob)
        return "SHA256:" + Base64.getEncoder().withoutPadding().encodeToString(hash)
    }

    private fun fields(line: String) = line.trim().split(Regex("\\s+")).take(2)
}

/**
 * A logged-in connection to the target, through however many hops it took. Every
 * call here blocks; the app calls them off the main thread.
 */
class SshConnection internal constructor(internal val clients: List<SSHClient>) : Closeable {
    private val target get() = clients.last()

    val isConnected: Boolean get() = clients.all { it.isConnected } && target.isAuthenticated

    /** Starts [command] and returns at once; its output is read from the handle as it comes. */
    fun exec(command: String): SshExec {
        val session = target.startSession()
        return try {
            SshExec(session, session.exec(command))
        } catch (t: Throwable) {
            runCatching { session.close() }
            throw t
        }
    }

    /** Starts [command] on a terminal of the given size (what the in-app terminal runs on). */
    fun execOnTerminal(command: String, cols: Int, rows: Int, term: String = "xterm-256color"): SshExec {
        val session = target.startSession()
        return try {
            session.allocatePTY(term, cols, rows, 0, 0, emptyMap())
            SshExec(session, session.exec(command))
        } catch (t: Throwable) {
            runCatching { session.close() }
            throw t
        }
    }

    /** A byte stream to [host]:[port] as seen from the target (what the web preview rides on). */
    fun openTunnel(host: String, port: Int): SshTunnel = SshTunnel(target.newDirectConnection(host, port))

    override fun close() {
        clients.asReversed().forEach { runCatching { it.disconnect() } }
    }
}

/** A command that is running, or has run, on the other side. */
class SshExec internal constructor(private val session: Session, private val command: Session.Command) : Closeable {
    val stdout: InputStream get() = command.inputStream
    val stderr: InputStream get() = command.errorStream
    val stdin: OutputStream get() = command.outputStream

    /** Waits for the command to end; null when it has not within [timeoutMs], or left no status. */
    fun awaitExit(timeoutMs: Long? = null): Int? {
        try {
            if (timeoutMs == null) command.join() else command.join(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (e: net.schmizz.sshj.connection.ConnectionException) {
            if (timeoutMs != null && command.isOpen) return null
            throw e
        }
        return command.exitStatus
    }

    /** Tells the terminal on the other side its new size. Only for [SshConnection.execOnTerminal]. */
    fun resize(cols: Int, rows: Int) {
        (session as SessionChannel).changeWindowDimensions(cols, rows, 0, 0)
    }

    /**
     * Lets go of the command and returns at once. The library's own close waits
     * for the server to confirm, and sshd confirms only when the remote process
     * has ended — half a minute for a `sleep 30`, measured — so the wait is done
     * on a thread of its own. Closing the connection ends whatever is still waiting.
     *
     * Letting go does not stop the remote process. An SSH signal request does
     * not either, not reliably: behind a ForceCommand it reaches the wrapper and
     * leaves the command running (tried against the sandbox). What stops a
     * remote command is its own next write to the closed channel, or the stop
     * command the scripts provide.
     */
    override fun close() {
        // A reader waiting for bytes is told there are no more, now: the
        // library ends its streams only once the close below has finished,
        // which is when the remote process has (half a minute, measured).
        for (stream in listOf(command.inputStream, command.errorStream)) {
            runCatching { (stream as? net.schmizz.sshj.connection.channel.ChannelInputStream)?.eof() }
        }
        Detach.run {
            runCatching { command.close() }
            runCatching { session.close() }
        }
    }
}

/** Where the waits that nobody needs to sit through are sat through. */
private object Detach {
    private val pool = java.util.concurrent.Executors.newCachedThreadPool { r ->
        Thread(r, "pervio-ssh-detach").apply { isDaemon = true }
    }
    fun run(block: () -> Unit) { pool.execute(block) }
}

class SshTunnel internal constructor(private val channel: DirectConnection) : Closeable {
    val input: InputStream get() = channel.inputStream
    val output: OutputStream get() = channel.outputStream
    override fun close() {
        runCatching { channel.close() }
    }
}

object Ssh {
    /**
     * How the library is set up. The JVM default here; the app swaps in the
     * Android one before the first connection.
     */
    @Volatile
    var configFactory: () -> Config = { DefaultConfig() }

    /**
     * Connects to [target], through [route] when there is one (outermost hop
     * first). Each machine must show its own pinned key and is logged into with
     * its own credential. On any failure everything opened so far is closed, and
     * the exception names the machine that failed.
     */
    fun connect(
        target: SshEndpoint,
        route: List<SshEndpoint> = emptyList(),
        connectTimeoutMs: Int = 15_000,
        keepAliveSeconds: Int = 20,
    ): SshConnection {
        val opened = ArrayList<SSHClient>()
        try {
            var via: DirectConnection? = null
            val hops = route + target
            for ((i, hop) in hops.withIndex()) {
                val pin = PinnedKey(hop)
                val client = newClient(pin, connectTimeoutMs)
                opened += client
                open(client, hop, via, pin)
                client.connection.keepAlive.keepAliveInterval = keepAliveSeconds
                authenticate(client, hop)
                if (i < hops.lastIndex) {
                    val next = hops[i + 1]
                    via = try {
                        client.newDirectConnection(next.host, next.port)
                    } catch (t: Throwable) {
                        throw SshConnectException(next.host, next.port, t)
                    }
                }
            }
            return SshConnection(opened)
        } catch (t: Throwable) {
            opened.asReversed().forEach { runCatching { it.disconnect() } }
            throw t
        }
    }

    /**
     * The key the machine at [host]:[port] shows, without trusting it and without
     * logging in: what the person is shown before they pin it. With a [route],
     * the hops are connected normally and the key is read through them.
     */
    fun fetchHostKey(host: String, port: Int, route: List<SshEndpoint> = emptyList(), connectTimeoutMs: Int = 15_000): String {
        val recorder = RecordingKey()
        val probe = SSHClient(configFactory()).apply {
            connectTimeout = connectTimeoutMs
            addHostKeyVerifier(recorder)
        }
        val outer = if (route.isEmpty()) null else connect(route.last(), route.dropLast(1), connectTimeoutMs)
        try {
            try {
                if (outer == null) probe.connect(host, port) else probe.connectVia(outer.clients.last().newDirectConnection(host, port))
            } catch (t: Throwable) {
                recorder.seen?.let { return it }
                throw SshConnectException(host, port, t)
            }
            return recorder.seen ?: throw SshConnectException(host, port, null)
        } finally {
            runCatching { probe.disconnect() }
            runCatching { outer?.close() }
        }
    }

    private fun newClient(verifier: HostKeyVerifier, connectTimeoutMs: Int): SSHClient {
        val config = configFactory().apply { keepAliveProvider = KeepAliveProvider.KEEP_ALIVE }
        return SSHClient(config).apply {
            connectTimeout = connectTimeoutMs
            addHostKeyVerifier(verifier)
        }
    }

    private fun open(client: SSHClient, hop: SshEndpoint, via: DirectConnection?, pin: PinnedKey) {
        try {
            if (via == null) client.connect(hop.host, hop.port) else client.connectVia(via)
        } catch (t: Throwable) {
            pin.refused?.let { throw HostKeyMismatchException(hop.host, hop.port, it, hop.pinnedHostKey) }
            throw SshConnectException(hop.host, hop.port, t)
        }
    }

    private fun authenticate(client: SSHClient, hop: SshEndpoint) {
        try {
            when (val c = hop.credential) {
                is SshCredential.Password -> client.authPassword(hop.username, c.value)
                is SshCredential.PrivateKey -> {
                    val finder = c.passphrase?.let { PasswordUtils.createOneOff(it.toCharArray()) }
                    client.authPublickey(hop.username, client.loadKeys(c.openssh, null, finder))
                }
            }
        } catch (e: UserAuthException) {
            throw SshAuthException(hop.host, hop.port, e)
        } catch (e: java.io.IOException) {
            // A key that cannot be read is the person's key being wrong, not the network.
            throw SshAuthException(hop.host, hop.port, e)
        }
    }

    /** Accepts exactly the pinned key; remembers what it turned away. */
    private class PinnedKey(private val hop: SshEndpoint) : HostKeyVerifier {
        @Volatile var refused: String? = null
        override fun verify(hostname: String, port: Int, key: PublicKey): Boolean {
            val shown = HostKeyLine.of(key)
            if (HostKeyLine.same(shown, hop.pinnedHostKey)) return true
            refused = shown
            return false
        }
        override fun findExistingAlgorithms(hostname: String, port: Int): List<String> =
            hop.pinnedHostKey.trim().split(Regex("\\s+")).take(1).filter { it.isNotEmpty() }
    }

    /** Trusts nothing; writes down what was shown. */
    private class RecordingKey : HostKeyVerifier {
        @Volatile var seen: String? = null
        override fun verify(hostname: String, port: Int, key: PublicKey): Boolean {
            seen = HostKeyLine.of(key)
            return false
        }
        override fun findExistingAlgorithms(hostname: String, port: Int): List<String> = emptyList()
    }
}

/**
 * Runs [command] to its end and returns everything it printed. For commands
 * that answer and finish; a stream is read from [SshConnection.exec] instead.
 */
fun SshConnection.run(command: String): app.pervio.core.CommandResult =
    exec(command).use { e ->
        // stderr is read on its own thread: a command that fills it while we
        // wait on stdout would otherwise stop, and so would we.
        var err = ""
        val errReader = Thread { err = runCatching { e.stderr.bufferedReader().readText() }.getOrDefault("") }
            .apply { isDaemon = true; start() }
        val out = e.stdout.bufferedReader().readText()
        errReader.join(10_000)
        app.pervio.core.CommandResult(out, err, e.awaitExit(10_000))
    }

/**
 * What Android needs before the first connection. The platform ships a cut-down
 * provider under BouncyCastle's own name, without the algorithms an ed25519 key
 * needs; it is replaced by the whole one, added last so that nothing else in the
 * app changes which provider it gets. And the library is told to use its Android
 * configuration.
 */
object SshOnAndroid {
    @Volatile private var done = false

    @Synchronized
    fun prepare() {
        if (done) return
        val bc = org.bouncycastle.jce.provider.BouncyCastleProvider()
        java.security.Security.removeProvider(bc.name)
        java.security.Security.addProvider(bc)
        Ssh.configFactory = { net.schmizz.sshj.AndroidConfig() }
        done = true
    }
}
