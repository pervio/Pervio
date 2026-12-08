package app.pervio.core.ssh

import java.io.InputStream
import java.security.SecureRandom

/**
 * Who may come through the web preview's listener. The listener is on the
 * phone's own loopback, and so is open to every app on the phone: without
 * this, any of them could reach the page being previewed — a development
 * server on the person's computer that trusts whoever reaches it — for as
 * long as the preview is up (the review of 2026-11-29).
 *
 * The preview's own page carries a word nobody else has: made anew each time
 * the pipe is opened, given to the app's WebView as a cookie ([NAME]) the
 * page's scripts cannot read, and so sent with everything that page asks for —
 * its files, its requests, the socket its live reload holds. A connection is
 * carried to the computer only when the head of its first request has that
 * cookie; any other is answered 403 and closed, and no stream to the computer
 * is opened for it at all.
 *
 * The rules are the iOS app's `PreviewGate` case for case: both are held to
 * ios/Tests/Store/PreviewGateCases.json.
 */
object PreviewGate {
    const val NAME = "pervio_gate"

    /** A head larger than this is not waited for: no browser sends one, and an app that never ends its head must not hold memory. */
    const val MAX_HEAD = 64 * 1024

    /** How long a connection may take to send its head, in milliseconds, before it is let go. */
    const val HEAD_TIMEOUT_MS = 30_000

    enum class Verdict { Admit, Refuse, More }

    /** A word for one opening of the pipe: 128 bits from the system's source, as 32 hex digits. */
    fun newToken(): String = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }

    /** The cookie the app's WebView is given for the pipe's address: this session only, and not readable by the page's scripts. */
    fun cookie(token: String): String = "$NAME=$token; Path=/; HttpOnly"

    /**
     * What to make of the first [length] bytes a connection has sent.
     * A browser's request begins with its method in capitals and its head ends at the first empty line;
     * until that line has arrived there is nothing to decide ([Verdict.More]) — unless what has arrived
     * cannot be a request at all, or is already too much.
     */
    fun verdict(bytes: ByteArray, length: Int, token: String): Verdict {
        if (length == 0) return Verdict.More
        if (bytes[0] !in 'A'.code.toByte()..'Z'.code.toByte()) return Verdict.Refuse
        val end = headEnd(bytes, length)
        if (end < 0) return if (length >= MAX_HEAD) Verdict.Refuse else Verdict.More
        if (token.length < 32) return Verdict.Refuse   // never admit on a word too short to be one of ours
        val lines = String(bytes, 0, end, Charsets.ISO_8859_1).split("\r\n")
        for (line in lines.drop(1)) {
            val colon = line.indexOf(':')
            if (colon <= 0 || !line.substring(0, colon).trim().equals("cookie", ignoreCase = true)) continue
            for (pair in line.substring(colon + 1).split(';')) {
                val eq = pair.indexOf('=')
                if (eq > 0 && pair.substring(0, eq).trim() == NAME && pair.substring(eq + 1).trim() == token) return Verdict.Admit
            }
        }
        return Verdict.Refuse
    }

    /** Where the head ends — the index just before its closing empty line — or -1 while that line has not arrived. */
    private fun headEnd(bytes: ByteArray, length: Int): Int {
        var i = 0
        while (i + 3 < length) {
            if (bytes[i] == '\r'.code.toByte() && bytes[i + 1] == '\n'.code.toByte() && bytes[i + 2] == '\r'.code.toByte() && bytes[i + 3] == '\n'.code.toByte()) return i
            i++
        }
        return -1
    }

    /**
     * Read from [input] until there is a verdict. Returns it with every byte read so far — on [Verdict.Admit]
     * those are the start of what is carried to the computer, the head and whatever of the body came with it.
     * The stream ending first is a refusal.
     */
    fun read(input: InputStream, token: String): Pair<Verdict, ByteArray> {
        var buffer = ByteArray(4096)
        var length = 0
        while (true) {
            if (length == buffer.size) buffer = buffer.copyOf(minOf(buffer.size * 2, MAX_HEAD + 1))
            val n = input.read(buffer, length, buffer.size - length)
            if (n < 0) return Verdict.Refuse to buffer.copyOf(length)
            length += n
            val v = verdict(buffer, length, token)
            if (v != Verdict.More) return v to buffer.copyOf(length)
        }
    }

    /** What a connection that is not the preview's own is told, before it is closed. */
    val REFUSAL: ByteArray = ("HTTP/1.1 403 Forbidden\r\nContent-Type: text/plain; charset=utf-8\r\nContent-Length: 53\r\nConnection: close\r\n\r\n" +
        "Pervio web preview: this connection is not its page.\n").toByteArray(Charsets.ISO_8859_1)
}
