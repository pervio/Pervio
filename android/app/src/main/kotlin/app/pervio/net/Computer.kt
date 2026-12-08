package app.pervio.net

import android.content.res.AssetManager
import app.pervio.core.provision.ScriptFile
import app.pervio.core.ssh.Ssh
import app.pervio.core.ssh.SshConnection
import app.pervio.core.ssh.SshCredential
import app.pervio.core.ssh.SshEndpoint
import app.pervio.data.AuthKind
import app.pervio.data.HopAuth
import app.pervio.data.JumpHop
import app.pervio.data.ServerProfile

/** A saved computer as the transport wants it. */
fun ServerProfile.endpoint(secret: String) = SshEndpoint(
    host = host,
    port = port,
    username = username,
    credential = when (authKind) {
        AuthKind.PrivateKey -> SshCredential.PrivateKey(secret)
        AuthKind.Password -> SshCredential.Password(secret)
    },
    pinnedHostKey = pinnedHostKey,
)

/**
 * A route that is not dialed, and why: nothing was sent anywhere. [hop] counts
 * from 1, as the rows of the form do.
 */
class RouteRefused(val why: Why, val hop: Int, val at: String) : Exception("hop $hop ($at): $why") {
    enum class Why {
        /** This machine has no pinned key: it cannot be told from any other. */
        Unpinned,
        /** It would be sent the computer's own password — the machine in the middle would then hold the password to the one at the end. */
        SharedPassword,
        /** It is to use a key or password of its own, and this phone holds none (a new phone, or the app installed again). */
        MissingSecret,
    }
}

/**
 * The machines on the way, each as the transport wants it: its own pinned
 * key, and the key or password that opens IT. [hopSecret] reads one hop's own
 * secret. Refused before anything is dialed: a hop with no pin; a hop that
 * would be handed the computer's password (a key is another matter — proving
 * a key does not hand it over); a hop that is to use its own secret and has none.
 */
fun ServerProfile.routeEndpoints(secret: String, hopSecret: (JumpHop) -> String?): List<SshEndpoint> =
    routeHops.mapIndexed { i, hop ->
        if (!hop.isPinned) throw RouteRefused(RouteRefused.Why.Unpinned, i + 1, hop.endpoint)
        if (hop.auth == HopAuth.Profile && authKind == AuthKind.Password) throw RouteRefused(RouteRefused.Why.SharedPassword, i + 1, hop.endpoint)
        val own = if (hop.auth == HopAuth.Profile) secret else hopSecret(hop).orEmpty()
        if (hop.hasOwnCredential && own.isEmpty()) throw RouteRefused(RouteRefused.Why.MissingSecret, i + 1, hop.endpoint)
        SshEndpoint(
            host = hop.host, port = hop.port, username = hop.username.trim().ifEmpty { username },
            credential = when (hop.authKind(authKind)) {
                AuthKind.PrivateKey -> SshCredential.PrivateKey(own)
                AuthKind.Password -> SshCredential.Password(own)
            },
            pinnedHostKey = hop.pinnedHostKey,
        )
    }

fun ServerProfile.connect(secret: String, hopSecret: (JumpHop) -> String? = { null }): SshConnection =
    Ssh.connect(endpoint(secret), routeEndpoints(secret, hopSecret))

/**
 * The files the app carries under one folder of its assets (`bin`, `templates`):
 * the same set, under the same rule, that the stamp is computed over.
 */
fun AssetManager.scripts(folder: String): List<ScriptFile> =
    (list(folder) ?: emptyArray())
        .filter { !it.startsWith(".") && it != "__pycache__" }
        .sorted()
        .map { name -> ScriptFile(name, open("$folder/$name").use { it.readBytes() }) }
