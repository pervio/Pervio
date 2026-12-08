package app.pervio.core.workflow

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Base64

/** What the home page says about a publication's card today. */
enum class CardState {
    /** Its schedule ran today and that run failed: one tap prints it again. */
    MissedToday,
    /** Its latest issue is dated today. */
    FreshToday,
    Normal,
}

/** A publication as the home page and its reader hold it. The iOS app's rules (HomeDashboard.swift, ArchiveReaderView.swift). */
object Publications {
    /** "2026-07-30.md" as "2026-07-30". */
    fun issueTitle(file: String): String = file.removeSuffix(".md")

    /**
     * Today's verdict, by the PHONE's own day — "today" is a question about
     * where the person is. Missed wins over fresh: a reprint that failed after
     * a good morning issue still deserves saying.
     */
    fun cardState(pub: ArchivePublication, now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()): CardState {
        val today = LocalDate.ofInstant(now, zone)
        val fired = pub.lastFiredAt?.takeIf { it > 0 }?.let { LocalDate.ofInstant(Instant.ofEpochSecond(it), zone) }
        if (!pub.scheduleId.isNullOrEmpty() && pub.scheduleEnabled == true && pub.lastStatus == "failed" && fired == today) return CardState.MissedToday
        if (pub.files.firstOrNull()?.let { issueTitle(it.file) } == today.toString()) return CardState.FreshToday
        return CardState.Normal
    }

    /**
     * One line to put on the card: the issue's first quoted line (without its
     * "今日一句" label), else its first line that is not a heading, a rule or blank.
     */
    fun previewLine(head: String): String {
        var fallback: String? = null
        for (raw in head.split("\n")) {
            val line = raw.trimBlank()
            if (line.isEmpty()) continue
            if (line.startsWith(">")) {
                var t = line.drop(1).trimBlank()
                for (label in listOf("今日一句：", "今日一句:")) if (t.startsWith(label)) t = t.drop(label.length).trimBlank()
                if (t.isNotEmpty()) return t
            } else if (fallback == null && !line.startsWith("#") && !line.all { it in "-*_" }) fallback = line
        }
        return fallback.orEmpty()
    }

    /** What a conversation about an issue begins with: read it first, then wait for the question. */
    fun discussPrompt(dir: String, file: String, chinese: Boolean): String =
        if (chinese) "请先读 $dir/$file 这期报告,读完等我提问。我的问题:"
        else "Please read this issue of the report first: $dir/$file. When you have read it, wait for my questions. My question:"
}

/**
 * A paper's own figure in a digest. The issue names it by its arxiv.org
 * address; the computer fetched every one when it printed the issue and keeps
 * them (`~/.pervio/papers/figures/<id>.*`), seconds away over the connection
 * already open. So: the phone's own copy, else the computer's, else arxiv.
 */
object Figures {
    private val IN_TEXT = Regex("https://arxiv\\.org/html/(\\d{4}\\.\\d{4,5})v")
    private val ID = Regex("^[0-9.]{9,10}$")

    /** Every figure an issue shows, by its paper's id, each once, in the order they come. */
    fun ids(markdown: String): List<String> = IN_TEXT.findAll(markdown).map { it.groupValues[1] }.distinct().toList()

    /** The paper's id inside a figure's address; null for any other address. */
    fun paperId(url: String): String? = if (url.startsWith("https://arxiv.org/")) IN_TEXT.find(url)?.groupValues?.get(1) else null

    /**
     * Do these bytes end the way their kind of file must? A figure comes down
     * the connection as one command's output; a connection that drops hands
     * back a clean beginning, which opens as the top of the picture — and a
     * copy kept without this check would show half a figure for ever.
     */
    fun looksComplete(data: ByteArray): Boolean {
        if (data.size <= 64) return false
        fun at(i: Int) = data[i].toInt() and 0xff
        if (at(0) == 0x89 && at(1) == 0x50 && at(2) == 0x4e && at(3) == 0x47) {
            val tail = data.copyOfRange(data.size - 16, data.size)
            return (0..tail.size - 4).any { tail[it] == 0x49.toByte() && tail[it + 1] == 0x45.toByte() && tail[it + 2] == 0x4e.toByte() && tail[it + 3] == 0x44.toByte() }
        }
        if (at(0) == 0xff && at(1) == 0xd8) return at(data.size - 2) == 0xff && at(data.size - 1) == 0xd9
        return true
    }

    /**
     * Every figure of an issue in ONE command: a line each — the id, how many
     * bytes the file is, and the file. The count is the receipt: a line cut
     * short still reads as base64, and without the count half a figure would
     * pass for whole. Ids that are not ids are not sent.
     */
    fun bulkCommand(ids: List<String>): String? {
        val safe = ids.filter { ID.matches(it) }
        if (safe.isEmpty()) return null
        return "for i in " + safe.joinToString(" ") + "; do " +
            "f=\$(ls \"\$HOME/.pervio/papers/figures/\$i\".* 2>/dev/null | head -1); " +
            "[ -n \"\$f\" ] && printf '%s %s %s\\n' \"\$i\" \"\$(stat -f%z \"\$f\")\" \"\$(base64 < \"\$f\" | tr -d '\\n')\"; " +
            "done; true"
    }

    /** The figures a bulk command brought, by id. A line whose bytes are not as many as it says is left out. */
    fun bulk(output: String): Map<String, ByteArray> {
        val got = LinkedHashMap<String, ByteArray>()
        for (line in output.split("\n")) {
            val parts = line.split(" ", limit = 3)
            if (parts.size != 3) continue
            val stated = parts[1].toIntOrNull() ?: continue
            val data = runCatching { Base64.getMimeDecoder().decode(parts[2].trim()) }.getOrNull() ?: continue
            if (data.size == stated) got[parts[0]] = data
        }
        return got
    }
}
