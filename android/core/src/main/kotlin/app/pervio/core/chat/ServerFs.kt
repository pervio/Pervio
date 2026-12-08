package app.pervio.core.chat

import app.pervio.core.bool
import app.pervio.core.int
import app.pervio.core.long
import app.pervio.core.objects
import app.pervio.core.parseJsonOrNull
import app.pervio.core.sessions.SessionService
import app.pervio.core.shq
import app.pervio.core.str
import kotlinx.serialization.json.JsonObject
import java.util.Base64

/**
 * Looking at the computer's own files from the phone, to hand one to the
 * agent. Nothing is installed on the computer for this: a short script rides
 * each command (the iOS app's, the same bytes — see EmbeddedScriptsTest) and
 * answers with one JSON value, never text to be picked apart.
 *
 *  * `ls <path>` lists one folder: folders first, hidden names last, 500 at most;
 *  * `file <path>` takes a TEXT file (the first 8 KB must be UTF-8 with no
 *    NUL), copies it on the computer itself into the uploads folder with a
 *    header saying where it came from, and answers with that copy's path —
 *    the file is never brought down to the phone and sent back up.
 *
 * A listing can be fenced to a folder ([under]): outside it the computer
 * answers `outside`, and at it says so, so the phone offers no way further up.
 */
object ServerFs {
    private val script: String by lazy {
        ServerFs::class.java.getResource("/app/pervio/core/serverfs.py")?.readText() ?: error("the file-browsing script was not packaged")
    }

    fun command(sub: String, path: String, chinese: Boolean = false, under: String? = null): String =
        "printf '%s' ${Base64.getEncoder().encodeToString(script.toByteArray())} | base64 -d | python3 - $sub ${shq(path)} ${if (chinese) "zh" else "en"} ${shq(under ?: "")}"

    data class Entry(
        val name: String, val isDir: Boolean, val size: Long = 0, val mtime: Long = 0,
        /** The entry is a link: where it really leads. */
        val link: String? = null,
    ) {
        val isHidden: Boolean get() = name.startsWith(".")
    }

    data class Listing(
        val path: String = "", val entries: List<Entry> = emptyList(), val total: Int = 0,
        /** More than could be listed. */
        val truncated: Boolean = false,
        /** This is the fence itself: there is no going further up. */
        val atRoot: Boolean = false,
        /** The computer's word for why it could not: not-found, not-dir, permission, outside… */
        val error: String? = null,
    )

    data class Taken(val path: String = "", val name: String = "", val size: Long = 0, val truncated: Boolean = false, val error: String? = null)

    private fun obj(output: String): JsonObject? = parseJsonOrNull(SessionService.extractJson(output)) as? JsonObject

    fun listing(output: String): Listing {
        val o = obj(output) ?: return Listing(error = "unreadable")
        o.str("error")?.let { return Listing(error = it) }
        return Listing(
            path = o.str("path") ?: "",
            entries = o.objects("entries")?.mapNotNull { e -> e.str("name")?.let { Entry(it, e.str("type") == "dir", e.long("size") ?: 0, e.long("mtime") ?: 0, e.str("link")?.takeIf { l -> l.isNotEmpty() }) } } ?: emptyList(),
            total = o.int("total") ?: 0, truncated = o.bool("truncated") == true, atRoot = o.bool("atRoot") == true,
        )
    }

    fun taken(output: String): Taken {
        val o = obj(output) ?: return Taken(error = "unreadable")
        o.str("error")?.let { return Taken(error = it) }
        val path = o.str("path")?.takeIf { it.isNotEmpty() } ?: return Taken(error = "unreadable")
        return Taken(path, o.str("name") ?: "", o.long("size") ?: 0, o.bool("truncated") == true)
    }

    /** The folder above [path], or null at the top. */
    fun parent(path: String): String? {
        val p = path.trimEnd('/')
        val up = p.substringBeforeLast('/', "")
        return if (p.isEmpty()) null else up.ifEmpty { "/" }.takeIf { it != p }
    }
}
