package app.pervio.core.ssh

import java.io.Closeable
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Collections

/**
 * The web preview's pipe: a listener on the PHONE's own loopback whose every
 * connection is carried through the SSH connection to ONE port on the
 * computer's loopback. Only 127.0.0.1 on the computer is ever reached — what
 * is chosen is a port, never a host — and only this phone can reach the
 * listener. Of the apps on this phone, only the preview's own page is carried:
 * a connection must show [token] ([PreviewGate]) before a stream to the
 * computer is opened for it, and any other is answered 403 and closed. It
 * lives while the preview is on screen; [close] ends the listener and every
 * stream through it, so nothing stays open behind the person's back.
 */
class LocalForward(val token: String, private val open: () -> SshTunnel) : Closeable {
    private var server: ServerSocket? = null
    private val streams: MutableSet<Closeable> = Collections.synchronizedSet(HashSet())
    @Volatile private var closed = false
    /** Connections still being asked who they are. Capped: an app opening them by the hundred and saying nothing must not cost a thread each for half a minute. */
    private val asking = java.util.concurrent.atomic.AtomicInteger(0)

    /** The port on the phone the page is served on; 0 until started. */
    var localPort: Int = 0
        private set

    /**
     * Listen on the phone's 127.0.0.1 — on [preferred] when that port is free
     * (a page's own links to localhost:3000 then keep working), else on any
     * free one — and return the port.
     */
    fun start(preferred: Int? = null): Int {
        val loopback = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
        val socket = preferred?.takeIf { it in 1024..65535 }?.let { runCatching { ServerSocket(it, 50, loopback) }.getOrNull() } ?: ServerSocket(0, 50, loopback)
        server = socket
        localPort = socket.localPort
        Thread({
            while (!closed) {
                val client = try { socket.accept() } catch (t: Throwable) { break }
                if (asking.incrementAndGet() > MAX_ASKING) { asking.decrementAndGet(); runCatching { client.close() }; continue }
                Thread({ carry(client) }, "pervio-forward").apply { isDaemon = true }.start()
            }
        }, "pervio-forward-accept").apply { isDaemon = true }.start()
        return localPort
    }

    /**
     * One connection: asked who it is first. The preview's own page — its bytes to the computer, the computer's
     * back, until either side ends. Anything else on the phone — told no and closed, with no stream to the
     * computer opened for it.
     */
    private fun carry(client: Socket) {
        streams += client   // closed with the listener, even while it is still being asked
        val (verdict, first) = try {
            client.soTimeout = PreviewGate.HEAD_TIMEOUT_MS
            PreviewGate.read(client.getInputStream(), token)
        } catch (t: Throwable) {
            PreviewGate.Verdict.Refuse to ByteArray(0)   // it sent nothing in time, or went away
        } finally {
            asking.decrementAndGet()
        }
        if (verdict != PreviewGate.Verdict.Admit) {
            // Told so only if it spoke like a browser; then closed either way.
            if (first.isNotEmpty() && first[0] in 'A'.code.toByte()..'Z'.code.toByte()) runCatching { client.getOutputStream().apply { write(PreviewGate.REFUSAL); flush() } }
            runCatching { client.close() }; streams -= client
            return
        }
        runCatching { client.soTimeout = 0 }
        val tunnel = try { open() } catch (t: Throwable) { runCatching { client.close() }; streams -= client; return }   // no far end: the page's connection ends
        streams += tunnel
        val end = { runCatching { client.close() }; runCatching { tunnel.close() }; streams -= client; streams -= tunnel; Unit }
        // What was read while asking is the start of what is carried.
        try { tunnel.output.write(first); tunnel.output.flush() } catch (t: Throwable) { end(); return }
        val up = Thread({ try { pump({ client.getInputStream() }, { tunnel.output }) } finally { end() } }, "pervio-forward-up").apply { isDaemon = true }
        up.start()
        try { pump({ tunnel.input }, { client.getOutputStream() }) } finally { end() }
    }

    internal companion object {
        const val MAX_ASKING = 32

        /**
         * One direction of a carried connection, until either side ends. The two
         * streams are asked for HERE, inside the guard, and not by the caller: a
         * side that is already closed — the other direction finished first and
         * ended both — answers `getInputStream()` with "Socket is closed", and
         * on a thread of its own an exception nobody catches ends the whole app
         * (seen 2026-12-08: the far end answered and closed before the thread
         * for the phone's side had asked for its stream).
         */
        internal fun pump(from: () -> InputStream, to: () -> OutputStream) {
            val buffer = ByteArray(16 * 1024)
            try {
                val input = from()
                val output = to()
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    output.write(buffer, 0, n)
                    output.flush()
                }
            } catch (t: Throwable) {
                // Either side went away: the other is ended by the caller.
            }
        }
    }

    override fun close() {
        closed = true
        runCatching { server?.close() }
        server = null
        localPort = 0
        synchronized(streams) { streams.toList() }.forEach { runCatching { it.close() } }
        streams.clear()
    }
}
