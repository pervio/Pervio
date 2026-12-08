package app.pervio.core.chat

import app.pervio.core.shq
import java.util.Base64

/**
 * A file on the computer that a reply linked by its path —
 * `[the comparison](/Users/me/exp/output/comparison.png)` — brought to the
 * phone once, to be looked at. Nothing on the computer is touched.
 */
object ServerFiles {
    /** The largest file brought over: one byte more and the computer says so instead of sending it. */
    const val MAX_BYTES = 25_000_000

    /**
     * A link's target that means "a path on the computer": written from the
     * root (`/Users/…`) or from home (`~/…`), with no scheme. Everything else
     * — an address on the web, a name beside the file — is not ours to open.
     */
    fun isServerPath(target: String): Boolean {
        val t = target.trim()
        return (t.startsWith("/") || t.startsWith("~/")) && !t.startsWith("//") && "://" !in t && '\n' !in t
    }

    /** [path] quoted for the shell, with a leading `~` left for the shell to expand and nothing else. */
    fun quoted(path: String): String = when {
        path == "~" -> "\"\$HOME\""
        path.startsWith("~/") -> "\"\$HOME\"" + shq(path.drop(1))
        else -> shq(path)
    }

    /**
     * Read one file as base64 (bytes survive a channel meant for text), or
     * one word in its place: the file is not there, or it is over [maxBytes]
     * — a 2 GB video linked in a reply is never sent. The iOS app's command.
     */
    fun readCommand(path: String, maxBytes: Int = MAX_BYTES): String =
        "f=${quoted(path)}; if [ ! -f \"\$f\" ]; then echo PERVIO-NOFILE; " +
            "elif [ \$(wc -c < \"\$f\") -gt $maxBytes ]; then echo PERVIO-TOOBIG; " +
            "else base64 < \"\$f\"; fi"

    sealed interface Read {
        class Bytes(val data: ByteArray) : Read
        data object Missing : Read
        data object TooBig : Read
        /** What came back was not the file. */
        data object Failed : Read
    }

    fun read(output: String): Read {
        val head = output.trimStart().take(16)
        if (head.startsWith("PERVIO-NOFILE")) return Read.Missing
        if (head.startsWith("PERVIO-TOOBIG")) return Read.TooBig
        return try {
            // Line breaks and whatever else a shell wraps base64 in are not part of it.
            Read.Bytes(Base64.getMimeDecoder().decode(output.trim()))
        } catch (e: IllegalArgumentException) {
            Read.Failed
        }
    }

    /** What a file is shown as. */
    enum class Kind { Image, Pdf, Text, Other }

    private val IMAGES = setOf("png", "jpg", "jpeg", "gif", "webp", "bmp", "heic", "heif")

    /**
     * By its name first; a name that says nothing is looked into: a PDF says
     * so in its first bytes, and text is what reads as UTF-8 with no NUL in
     * its first 8 KB — the same test the computer uses before it attaches one.
     */
    fun kind(name: String, data: ByteArray): Kind {
        val ext = name.substringAfterLast('.', "").lowercase()
        if (ext in IMAGES) return Kind.Image
        if (ext == "pdf" || (data.size >= 5 && String(data, 0, 5, Charsets.ISO_8859_1) == "%PDF-")) return Kind.Pdf
        return if (looksLikeText(data)) Kind.Text else Kind.Other
    }

    fun looksLikeText(data: ByteArray): Boolean {
        val head = if (data.size > 8192) data.copyOf(8192) else data
        if (head.any { it.toInt() == 0 }) return false
        val decoder = Charsets.UTF_8.newDecoder()
        return try {
            decoder.decode(java.nio.ByteBuffer.wrap(head)); true
        } catch (e: java.nio.charset.CharacterCodingException) {
            // A character cut in two by the 8 KB mark is still text: tried again without the last few bytes.
            data.size > 8192 && (1..3).any { cut -> runCatching { Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(head, 0, head.size - cut)) }.isSuccess }
        }
    }
}
