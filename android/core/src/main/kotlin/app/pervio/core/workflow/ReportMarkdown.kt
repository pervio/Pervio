package app.pervio.core.workflow

import app.pervio.core.parseJsonOrNull
import app.pervio.core.str
import kotlinx.serialization.json.JsonObject
import java.net.URI
import java.util.regex.Pattern
import java.util.regex.PatternSyntaxException

/**
 * A workflow's report — the text its last step wrote, a publication's dated
 * issue — as the blocks it is laid out in. This is the iOS app's own reading
 * of one (RichMessageText.swift: `parseSegments`, `MarkdownBlock.parseBlocks`),
 * line for line, and not the reading a conversation's replies get: the
 * buttons a report offers hang off these blocks, the computer's own reader
 * (`pervio-view`) hangs them off the same places, and a file both are held to
 * (ios/Tests/Fixtures/reports/actions-contract.json) says where. A reader
 * that split a report differently would move a paper's buttons to another
 * line on one screen only.
 */
sealed interface ReportBlock {
    data class Heading(val level: Int, val text: String) : ReportBlock
    data class Paragraph(val text: String) : ReportBlock
    data class Quote(val text: String) : ReportBlock
    /** A list; a numbered one keeps the number its first item was written with. */
    data class Items(val ordered: Boolean, val start: Int, val items: List<String>) : ReportBlock
    data class Table(val headers: List<String>, val rows: List<List<String>>) : ReportBlock
    /** A picture on a line of its own. Only ever one from arxiv.org: anything else stays words. */
    data class Image(val alt: String, val url: String) : ReportBlock
    /** A part folded away behind one line. */
    data class Details(val summary: String, val blocks: List<ReportBlock>) : ReportBlock
    data object Rule : ReportBlock
}

/** A report cut at its fenced code and its formulas; what lies between is read into blocks. */
sealed interface ReportSegment {
    data class Prose(val text: String) : ReportSegment
    data class Code(val language: String, val content: String) : ReportSegment
    /** A formula on lines of its own, its marks taken off. */
    data class Math(val latex: String) : ReportSegment
}

/** One run of a report paragraph's lines, by what kind of line they are. */
sealed interface ReportPiece {
    data class Text(val text: String) : ReportPiece
    /** A line that was nothing but an address: shown as a small key named for where it leads. */
    data class Link(val url: String, val label: String) : ReportPiece
    /** A short line of figures ("Rust · ⭐9,336 · +2,524 today"): shown small. */
    data class Data(val text: String) : ReportPiece
}

object ReportMarkdown {
    // ---- cutting

    fun segments(text: String): List<ReportSegment> {
        val out = ArrayList<ReportSegment>()
        val prose = ArrayList<String>()
        val code = ArrayList<String>()
        var math = ArrayList<String>()   // the lines as written, opening mark included: put back as prose if it never closes
        var inCode = false
        var inMath = false
        var language = ""
        fun flushProse() {
            val joined = prose.joinToString("\n")
            if (joined.isNotBlank()) out += ReportSegment.Prose(joined)
            prose.clear()
        }
        for (line in text.split("\n")) {
            val t = line.trimBlank()
            if (inMath) {
                if (t == "\\]" || t == "$$") {
                    val latex = math.drop(1).joinToString("\n").trim()
                    if (latex.isEmpty()) { prose += math; prose += line } else { flushProse(); out += ReportSegment.Math(latex) }
                    math = ArrayList(); inMath = false
                } else math += line
                continue
            }
            if (t.startsWith("```")) {
                if (inCode) { out += ReportSegment.Code(language, code.joinToString("\n")); code.clear(); language = ""; inCode = false }
                else { flushProse(); inCode = true; language = t.drop(3).trimBlank() }
            } else if (inCode) code += line
            else {
                val formula = displayFormula(t)
                if (formula != null) { flushProse(); out += ReportSegment.Math(formula) }
                else if (t == "\\[" || t == "$$") { math = arrayListOf(line); inMath = true }
                else prose += line
            }
        }
        // A fence still open is code to its end; a formula still open is shown as it was written.
        if (inCode) out += ReportSegment.Code(language, code.joinToString("\n")) else { if (inMath) prose += math; flushProse() }
        return out
    }

    private fun displayFormula(t: String): String? {
        for ((open, close) in listOf("\\[" to "\\]", "$$" to "$$")) {
            if (t.startsWith(open) && t.endsWith(close) && t.length > open.length + close.length) {
                val inner = t.drop(open.length).dropLast(close.length).trimBlank()
                if (inner.isNotEmpty()) return inner
            }
        }
        return null
    }

    /** Every block of [markdown], in order: what a report's buttons are hung off. Code and formulas are not blocks and offer nothing. */
    fun blocks(markdown: String, detailsWord: String = "Details"): List<ReportBlock> =
        segments(markdown).flatMap { if (it is ReportSegment.Prose) parse(it.text, detailsWord) else emptyList() }

    // ---- reading one stretch of prose

    fun parse(raw: String, detailsWord: String = "Details", allowDetails: Boolean = true): List<ReportBlock> {
        val blocks = ArrayList<ReportBlock>()
        val para = ArrayList<String>()
        val bullets = ArrayList<String>()
        val numbers = ArrayList<String>()
        var numbersStart = 1
        val quotes = ArrayList<String>()
        fun flushPara() { if (para.isNotEmpty()) { blocks += ReportBlock.Paragraph(para.joinToString("\n")); para.clear() } }
        fun flushBullets() { if (bullets.isNotEmpty()) { blocks += ReportBlock.Items(false, 1, bullets.toList()); bullets.clear() } }
        fun flushNumbers() { if (numbers.isNotEmpty()) { blocks += ReportBlock.Items(true, numbersStart, numbers.toList()); numbers.clear(); numbersStart = 1 } }
        fun flushQuotes() { if (quotes.isNotEmpty()) { blocks += ReportBlock.Quote(quotes.joinToString("\n")); quotes.clear() } }
        fun flushAll() { flushPara(); flushBullets(); flushNumbers(); flushQuotes() }

        val lines = raw.split("\n")
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            val trimmed = line.trimBlank()

            // A table: a row with '|', and under it a line of dashes with as many cells.
            if (trimmed.contains("|") && i + 1 < lines.size && isTableSeparator(lines[i + 1]) && tableCells(trimmed).size == tableCells(lines[i + 1]).size) {
                val headers = tableCells(trimmed)
                val rows = ArrayList<List<String>>()
                var j = i + 2
                while (j < lines.size) {
                    val t = lines[j].trimBlank()
                    if (t.isEmpty() || !t.contains("|")) break
                    rows += tableCells(t); j++
                }
                flushAll(); blocks += ReportBlock.Table(headers, rows)
                i = j; continue
            }
            // A picture on a line of its own.
            val image = imageLine(trimmed)
            if (image != null) { flushAll(); blocks += ReportBlock.Image(image.first, image.second); i++; continue }
            // A folded part: `<details>` alone on its line, an optional one-line summary, the body, `</details>`.
            // One never closed runs to the end. One inside another is not a fold: it comes out as words.
            if (allowDetails && trimmed == "<details>") {
                flushAll()
                var j = i + 1
                while (j < lines.size && lines[j].trimBlank().isEmpty()) j++
                var summary = detailsWord
                if (j < lines.size) summaryText(lines[j].trimBlank())?.let { s -> if (s.isNotEmpty()) summary = s; j++ }
                val inner = ArrayList<String>()
                while (j < lines.size && lines[j].trimBlank() != "</details>") { inner += lines[j]; j++ }
                if (j < lines.size) j++
                blocks += ReportBlock.Details(summary, parse(inner.joinToString("\n"), detailsWord, allowDetails = false))
                i = j; continue
            }
            if (trimmed.isEmpty()) { flushAll(); i++; continue }
            // A rule: three or more of one of - * _
            if (trimmed.length >= 3 && trimmed.toSet().size == 1 && trimmed[0] in "-*_") { flushAll(); blocks += ReportBlock.Rule; i++; continue }
            val heading = heading(trimmed)
            if (heading != null) { flushAll(); blocks += ReportBlock.Heading(heading.first, heading.second); i++; continue }
            val bullet = listOf("- ", "* ", "+ ").firstOrNull { trimmed.startsWith(it) }
            if (bullet != null) { flushPara(); flushNumbers(); flushQuotes(); bullets += trimmed.drop(bullet.length); i++; continue }
            val numbered = numberedItem(trimmed)
            if (numbered != null) {
                flushPara(); flushBullets(); flushQuotes()
                if (numbers.isEmpty()) numbersStart = numbered.first
                numbers += numbered.second; i++; continue
            }
            if (trimmed.startsWith(">")) { flushPara(); flushBullets(); flushNumbers(); quotes += trimmed.drop(1).trimBlank(); i++; continue }
            flushBullets(); flushNumbers(); flushQuotes(); para += line; i++
        }
        flushAll()
        return blocks
    }

    fun tableCells(line: String): List<String> {
        var s = line.trimBlank()
        if (s.startsWith("|")) s = s.drop(1)
        if (s.endsWith("|")) s = s.dropLast(1)
        return s.split("|").map { it.trimBlank() }
    }

    fun isTableSeparator(line: String): Boolean {
        if (!line.contains("|")) return false
        val cells = tableCells(line)
        return cells.isNotEmpty() && cells.all { c -> c.isNotEmpty() && c.contains("-") && c.all { it == '-' || it == ':' } }
    }

    private fun heading(s: String): Pair<Int, String>? {
        val level = s.takeWhile { it == '#' }.length
        if (level !in 1..6 || s.length <= level || s[level] != ' ') return null
        return level to s.drop(level).trimBlank()
    }

    private fun numberedItem(s: String): Pair<Int, String>? {
        val digits = s.takeWhile { it.isDigit() }
        // Only the plain digits make a number here, as on the iOS page: "１." (a full-width one) is words.
        val n = digits.takeIf { d -> d.isNotEmpty() && d.all { it in '0'..'9' } }?.toIntOrNull() ?: return null
        val rest = s.drop(digits.length)
        if (rest.isEmpty() || (rest[0] != '.' && rest[0] != ')')) return null
        if (rest.length < 2 || rest[1] != ' ') return null
        return n to rest.drop(2)
    }

    private fun summaryText(s: String): String? =
        if (s.startsWith("<summary>") && s.endsWith("</summary>") && s.length >= "<summary></summary>".length) s.removePrefix("<summary>").removeSuffix("</summary>").trimBlank() else null

    /** `![alt](address)` filling the whole line, the address on arxiv.org. Anything else is not a picture. */
    fun imageLine(trimmed: String): Pair<String, String>? {
        if (!trimmed.startsWith("![") || !trimmed.endsWith(")")) return null
        val mid = trimmed.indexOf("](")
        if (mid < 2) return null
        val alt = trimmed.substring(2, mid)
        val url = trimmed.substring(mid + 2, trimmed.length - 1)
        if (!url.startsWith("https://arxiv.org/") || alt.contains("]")) return null
        return if (runCatching { URI(url) }.isSuccess) alt to url else null
    }

    // ---- folding

    /**
     * Each level-2 section whose heading is in [sections] is folded behind one
     * line that says how many entries it holds ([expandWord]). A section with
     * no list in it is left alone, and so is one that already folds part of
     * itself — a fold inside a fold helps nobody.
     */
    fun collapsed(blocks: List<ReportBlock>, sections: List<String>, expandWord: (Int) -> String): List<ReportBlock> {
        if (sections.isEmpty()) return blocks
        val out = ArrayList<ReportBlock>()
        var i = 0
        while (i < blocks.size) {
            val block = blocks[i]
            out += block
            if (block !is ReportBlock.Heading || block.level != 2 || block.text.trimBlank() !in sections) { i++; continue }
            var end = blocks.size
            for (j in i + 1 until blocks.size) { val b = blocks[j]; if (b is ReportBlock.Heading && b.level <= 2) { end = j; break } }
            val inner = blocks.subList(i + 1, end)
            if (inner.any { it is ReportBlock.Details }) { i++; continue }
            val count = inner.sumOf { if (it is ReportBlock.Items) it.items.size else 0 }
            if (count <= 0) { i++; continue }
            out += ReportBlock.Details(expandWord(count), inner.toList())
            i = end
        }
        return out
    }

    // ---- sections: a `##` and what follows it sit on a card

    data class Section(val card: Boolean, val blocks: List<ReportBlock>)

    fun sections(blocks: List<ReportBlock>): List<Section> {
        val out = ArrayList<Section>()
        var run = ArrayList<ReportBlock>()
        var card = false
        fun flush() {
            // A rule at a section's edge said what the gap between cards now says.
            while (run.firstOrNull() == ReportBlock.Rule) run.removeAt(0)
            while (run.lastOrNull() == ReportBlock.Rule) run.removeAt(run.lastIndex)
            if (run.isNotEmpty()) out += Section(card, run.toList())
            run = ArrayList()
        }
        for (block in blocks) {
            if (block is ReportBlock.Heading && block.level <= 2) { flush(); card = block.level == 2 }
            // A rule and then a fold at the end of a `##` section is an appendix to the whole report, not part of the entry above it.
            else if (block is ReportBlock.Details && card && run.lastOrNull() == ReportBlock.Rule) { flush(); card = false }
            run += block
        }
        flush()
        return out
    }

    // ---- a paragraph's lines

    fun pieces(text: String): List<ReportPiece> {
        val out = ArrayList<ReportPiece>()
        val run = ArrayList<String>()
        fun flushRun() { if (run.isNotEmpty()) { out += ReportPiece.Text(run.joinToString("\n")); run.clear() } }
        for (line in text.split("\n")) {
            val t = line.trimBlank()
            if (t.startsWith("<!--") && t.endsWith("-->")) continue   // a template's own mark: not for reading
            val url = bareUrl(t)
            if (url != null) { flushRun(); out += ReportPiece.Link(url, linkLabel(url)) }
            else if (isDataLine(t)) { flushRun(); out += ReportPiece.Data(t) }
            else run += line
        }
        flushRun()
        return out
    }

    /** The line is one address and nothing else. */
    fun bareUrl(trimmed: String): String? {
        if (!(trimmed.startsWith("http://") || trimmed.startsWith("https://")) || trimmed.contains(' ') || trimmed.contains('\t')) return null
        return if (runCatching { URI(trimmed).host }.getOrNull() != null) trimmed else null
    }

    /** What a link's key is named: `owner/name` for a GitHub repository, the site otherwise. */
    fun linkLabel(url: String): String {
        val uri = runCatching { URI(url) }.getOrNull() ?: return url
        val host = uri.host.orEmpty().removePrefix("www.")
        if (host == "github.com") {
            val parts = uri.path.orEmpty().split("/").filter { it.isNotEmpty() }.take(2)
            if (parts.size == 2) return parts.joinToString("/")
        }
        return host.ifEmpty { url }
    }

    /** Short, cut by " · ", with a figure in it, and not a sentence or a link. A miss is shown as ordinary words. */
    fun isDataLine(trimmed: String): Boolean =
        trimmed.contains(" · ") && trimmed.length <= 64 && trimmed.any { it in '0'..'9' } && !trimmed.contains("http") && !trimmed.contains("](") && !trimmed.contains("。")

    // ---- where a button can hang

    enum class TargetKind(val wire: String) { Heading("heading"), ListItem("listItem"), Quote("quote"), Paragraph("paragraph"), Table("table") }

    /** One place a report's buttons can hang: the very text handed to the actions' patterns, and what kind of block it is. */
    data class ActionTarget(val kind: TargetKind, val text: String)

    fun tableText(headers: List<String>, rows: List<List<String>>): String = (headers + rows.flatten()).joinToString(" ")

    /** Every text these blocks offer, in the order of the page: a list's items one by one, a fold's inside too, a rule and a picture never. */
    fun actionTargets(blocks: List<ReportBlock>): List<ActionTarget> = blocks.flatMap { b ->
        when (b) {
            is ReportBlock.Heading -> listOf(ActionTarget(TargetKind.Heading, b.text))
            is ReportBlock.Paragraph -> listOf(ActionTarget(TargetKind.Paragraph, b.text))
            is ReportBlock.Quote -> listOf(ActionTarget(TargetKind.Quote, b.text))
            is ReportBlock.Items -> b.items.map { ActionTarget(TargetKind.ListItem, it) }
            is ReportBlock.Table -> listOf(ActionTarget(TargetKind.Table, tableText(b.headers, b.rows)))
            is ReportBlock.Image -> emptyList()
            is ReportBlock.Details -> actionTargets(b.blocks)
            ReportBlock.Rule -> emptyList()
        }
    }

    /** Each place that gets a button group, with the action that fired there and what its pattern caught. */
    fun actionHits(blocks: List<ReportBlock>, actions: List<CompiledAction>): List<Pair<ActionTarget, CompiledAction.Hit>> =
        if (actions.isEmpty()) emptyList() else actionTargets(blocks).mapNotNull { t -> CompiledAction.firstHit(t.text, actions)?.let { t to it } }
}

/**
 * One of a spec's `actions`, its pattern made ready. An entry is kept only if
 * the computer's own reader would keep it (`pervio-view`, `_compile_actions`):
 * a pattern that compiles, a menu of words none of them empty, and a command
 * that reads as a command line. One that fails any of these is dropped whole.
 *
 * (Here this app is stricter than the iOS app, which keeps a blank command, a
 * blank menu word and an unclosed quote — three shapes its own tests record
 * as a known difference from the computer. Dropping them gives the phone and
 * the computer the same buttons.)
 */
class CompiledAction private constructor(val index: Int, private val pattern: Pattern, val menu: List<String>, val run: String) {
    class Hit(val action: CompiledAction, /** What the pattern's groups caught; one that caught nothing is "". */ val groups: List<String>)

    companion object {
        fun compile(actions: List<WorkflowAction>): List<CompiledAction> = actions.mapIndexedNotNull { i, a ->
            if (a.match.isEmpty() || a.run.isBlank() || a.menu.isEmpty() || a.menu.any { it.isEmpty() } || !readsAsACommandLine(a.run)) return@mapIndexedNotNull null
            val pattern = pattern(a.match) ?: return@mapIndexedNotNull null
            CompiledAction(i, pattern, a.menu, a.run)
        }

        /**
         * [match] made ready, or null when it is not a pattern. Letters and
         * digits of any script count as such, as they do for the computer's
         * reader. On a phone that is how patterns always read, and asking for
         * it by name is refused there (found on the emulator, 2026-11-27: the
         * page would have closed on the first report with buttons) — so it is
         * asked for where it can be, and nothing here is ever thrown.
         */
        private fun pattern(match: String): Pattern? =
            try { Pattern.compile(match, Pattern.UNICODE_CHARACTER_CLASS) }
            catch (_: PatternSyntaxException) { null }
            catch (_: IllegalArgumentException) { try { Pattern.compile(match) } catch (_: Exception) { null } }
            catch (_: Exception) { null }

        /** The first action whose pattern is found in [text]. */
        fun firstHit(text: String, actions: List<CompiledAction>): Hit? {
            if (text.isEmpty()) return null
            for (a in actions) {
                val m = a.pattern.matcher(text)
                if (m.find()) return Hit(a, (1..m.groupCount()).map { m.group(it).orEmpty() })
            }
            return null
        }

        /** Whether a shell would read [run] as words: every quote closed, no escape left hanging, at least one word. */
        internal fun readsAsACommandLine(run: String): Boolean {
            var i = 0
            var words = false
            while (i < run.length) {
                when (val c = run[i]) {
                    '\'' -> { val end = run.indexOf('\'', i + 1); if (end < 0) return false; words = true; i = end }
                    '"' -> {
                        var j = i + 1
                        while (j < run.length && run[j] != '"') { if (run[j] == '\\') j++; j++ }
                        if (j >= run.length) return false
                        words = true; i = j
                    }
                    '\\' -> { if (i + 1 >= run.length) return false; words = true; i++ }
                    else -> if (!c.isWhitespace()) words = true
                }
                i++
            }
            return words
        }
    }
}

/** The command sent to the computer when a button is pressed. */
object ActionCommand {
    /** [s] as ONE word to a shell, whatever is in it. */
    fun shellQuote(s: String): String = "'" + s.replace("'", "'\\''") + "'"

    /**
     * [run] with `{1}`…`{9}` (what the pattern caught) and `{choice}` (the
     * button's word) put in, each quoted. One pass over the template only:
     * what is put in is never read again, so text that happens to say
     * "{choice}" stays text.
     */
    fun build(run: String, groups: List<String>, choice: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < run.length) {
            if (run[i] == '{') {
                if (run.startsWith("{choice}", i)) { out.append(shellQuote(choice)); i += "{choice}".length; continue }
                val d = run.getOrNull(i + 1)
                if (d != null && d in '1'..'9' && run.getOrNull(i + 2) == '}') {
                    out.append(shellQuote(groups.getOrNull(d - '1').orEmpty())); i += 3; continue
                }
            }
            out.append(run[i]); i++
        }
        return out.toString()
    }

    /** What is shown for a moment once a button's command has run: the line it says it wrote, else what it printed (cut at 120), else [done]. */
    fun feedbackLine(output: String, done: String = "Done"): String {
        val t = output.trim()
        (parseJsonOrNull(t) as? JsonObject)?.str("line")?.takeIf { it.isNotEmpty() }?.let { return it }
        return if (t.isEmpty()) done else t.take(120)
    }
}

/** What a finished workflow's page opens on, and how a step reads in a list. */
object WorkflowResult {
    /**
     * The steps whose output IS the result. A step counts as used up only when
     * another takes its output in — running after it does not count, so a
     * tidy-up step at the end never hides the report before it. Among those
     * left, agents' steps outrank shell steps, and silent ones are dropped
     * while anything has something to show. Never empty: the last step at least.
     */
    fun terminalSteps(steps: List<WorkflowStepState>): List<WorkflowStepState> {
        if (steps.isEmpty()) return emptyList()
        val consumed = steps.flatMap { it.inputs }.toSet()
        var terms = steps.filter { it.id !in consumed }
        terms.filter { !it.isCommand }.takeIf { it.isNotEmpty() }?.let { terms = it }
        terms.filter { it.output.isNotBlank() }.takeIf { it.isNotEmpty() }?.let { terms = it }
        return terms.ifEmpty { steps.takeLast(1) }
    }
}

/**
 * Without the spaces at its ends — spaces of every kind (a tab, the wide
 * space of Chinese text), as the iOS reader and the computer's take them off.
 * A line break is not one of them.
 */
internal fun String.trimBlank(): String = trim { it == '\t' || Character.getType(it) == Character.SPACE_SEPARATOR.toInt() }
