package app.pervio.net

import android.content.Context
import app.pervio.core.Commander
import app.pervio.core.ssh.SshConnection
import app.pervio.core.ssh.run
import app.pervio.data.SecretStore
import app.pervio.data.ServerProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The one connection the app keeps to the computer in use. Every page asks
 * here: the connection is made on first need, shared by all of them (a turn's
 * stream and a one-line command travel side by side on it), and made again
 * when it has dropped or the person switched to another computer.
 */
class ComputerLink(context: Context) {
    private val secrets = SecretStore(context)
    private val lock = Mutex()
    private var connection: SshConnection? = null
    private var madeFor: ServerProfile? = null

    /** A live connection to [profile]; connects if there is none. Throws what the transport throws. */
    suspend fun connection(profile: ServerProfile): SshConnection = withContext(Dispatchers.IO) {
        lock.withLock {
            connection?.takeIf { it.isConnected && sameComputer(madeFor, profile) }?.let { return@withLock it }
            runCatching { connection?.close() }
            connection = null
            profile.connect(secrets.get(profile.id).orEmpty()) { hop -> secrets.get(profile.hopSecretKey(hop)) }.also {
                connection = it
                madeFor = profile
            }
        }
    }

    /** Run one command there and hand back what it printed. */
    suspend fun run(profile: ServerProfile, command: String): String =
        connection(profile).let { c -> withContext(Dispatchers.IO) { c.run(command).stdout } }

    /** Run one command there and hand back all of it: what it printed, what it complained of, and how it ended. */
    suspend fun result(profile: ServerProfile, command: String): app.pervio.core.CommandResult =
        connection(profile).let { c -> withContext(Dispatchers.IO) { c.run(command) } }

    suspend fun commander(profile: ServerProfile): Commander = connection(profile).let { c -> Commander { c.run(it) } }

    /**
     * A connection of its own to [profile], not the shared one: for traffic
     * that must not ride with a conversation's (a web page's many requests).
     * Whoever asks for it closes it.
     */
    suspend fun separate(profile: ServerProfile): SshConnection = withContext(Dispatchers.IO) {
        profile.connect(secrets.get(profile.id).orEmpty()) { hop -> secrets.get(profile.hopSecretKey(hop)) }
    }

    /** Hang up; the next need connects again. */
    suspend fun drop() = withContext(Dispatchers.IO) {
        lock.withLock {
            runCatching { connection?.close() }
            connection = null
            madeFor = null
        }
    }

    private fun sameComputer(a: ServerProfile?, b: ServerProfile): Boolean =
        a != null && a.id == b.id && a.host == b.host && a.port == b.port && a.username == b.username &&
            a.authKind == b.authKind && a.pinnedHostKey == b.pinnedHostKey && a.route == b.route
}
