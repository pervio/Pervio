package app.pervio.core.chat

import app.pervio.core.sessions.PervioJson
import app.pervio.core.sessions.SessionService
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import java.net.URI

/**
 * The web preview: a page served on the computer's own loopback — a dev
 * server, a docs site, a dashboard — shown on the phone through the SSH
 * connection. These decide which links mean that, and which port.
 */
object WebPreview {
    val LOCAL_HOSTS = setOf("localhost", "127.0.0.1", "::1", "[::1]", "0.0.0.0")

    private fun parse(url: String): URI? = runCatching { URI(url.trim()) }.getOrNull()

    /** A link to a page on the computer itself: http or https, to one of the names a machine has for itself. */
    fun isLocal(url: String): Boolean {
        val u = parse(url) ?: return false
        val scheme = u.scheme?.lowercase() ?: return false
        if (scheme != "http" && scheme != "https") return false
        return u.host?.lowercase() in LOCAL_HOSTS
    }

    /** The port a local link means: its own, or the scheme's when it names none. */
    fun port(url: String): Int {
        val u = parse(url) ?: return 80
        return if (u.port > 0) u.port else if (u.scheme?.lowercase() == "https") 443 else 80
    }

    /** The path and what follows it, "/" when there is none. */
    fun path(url: String): String {
        val u = parse(url) ?: return "/"
        return u.rawPath.orEmpty().ifEmpty { "/" } + (u.rawQuery?.takeIf { it.isNotEmpty() }?.let { "?$it" } ?: "")
    }

    /** Where the phone's end of the pipe serves [path] of the computer's port. */
    fun localAddress(localPort: Int, path: String = "/"): String = "http://127.0.0.1:$localPort" + (if (path.startsWith("/")) path else "/$path")

    /** One service listening on the computer, as `pervio-ports list` reports it. */
    @Serializable
    data class ListeningPort(
        val port: Int = 0,
        /** "loopback" (only the computer itself can reach it) or "all". */
        val bind: String = "",
        val process: String = "",
        val pid: Int = 0,
        /** Unix seconds the process started; 0 when the computer could not say. */
        val since: Long = 0,
    ) {
        val isLoopback: Boolean get() = bind == "loopback"
    }

    fun listCommand(s: TurnSettings): String = "${s.safeLauncherDir}/pervio-ports list"

    /** What is listening, newest first; rows with no usable port are dropped. */
    fun listening(output: String): List<ListeningPort> =
        PervioJson.decodeFromString(ListSerializer(ListeningPort.serializer()), SessionService.extractJson(output)).filter { it.port > 0 }

    /** The computer does not let a connection be carried to one of its ports (sshd's AllowTcpForwarding is off): said as that, not as "cannot connect". */
    fun forwardRefused(error: Throwable): Boolean {
        val said = generateSequence(error) { it.cause }.take(6).joinToString(" ") { (it.message ?: "") + " " + it.javaClass.simpleName }.lowercase()
        return "administratively prohibited" in said || "open failed" in said || "channel open" in said || "openfailexception" in said
    }
}
