package app.pervio.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.clickable
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.size
import app.pervio.R
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.runtime.staticCompositionLocalOf
import app.pervio.core.chat.ServerFiles
import app.pervio.core.chat.WebPreview
import app.pervio.core.workflow.ReportMarkdown
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** A piece of a reply as it is laid out. */
sealed interface TextBlock {
    data class Paragraph(val text: String) : TextBlock
    data class Heading(val level: Int, val text: String) : TextBlock
    /** [language]: the word after the opening fence ("kotlin", "sh"), or nothing. */
    data class Code(val text: String, val language: String = "") : TextBlock
    /** A list. An item under another item sits one step in ([Item.depth]); a numbered one keeps its own number. */
    data class Items(val ordered: Boolean, val items: List<Item>) : TextBlock
    data class Item(val text: String, val depth: Int = 0, val number: Int? = null)
    data class Quote(val text: String) : TextBlock
    data object Rule : TextBlock
    data class Table(val headers: List<String>, val rows: List<List<String>>) : TextBlock
    /** A formula set off on lines of its own. Shown as written until the app can draw it. */
    data class Math(val latex: String) : TextBlock
    /** A picture on a line of its own. Only ever one from arxiv.org (a paper's own figure): any other address stays words. */
    data class Image(val alt: String, val url: String) : TextBlock
    /** A part folded away behind one line (`<details>`), closed until it is tapped. */
    data class Details(val summary: String, val blocks: List<TextBlock>) : TextBlock
}

/**
 * The Markdown an agent's reply is made of, the blocks the iOS app draws
 * (RichMessageText.swift, MarkdownBlock): headings, lists, quotes, rules,
 * tables, fenced code, formulas on their own lines — and within a line bold,
 * italic, struck-through, inline code and links. What is none of these is
 * shown as written. A fence still open (the reply is being written) is code
 * to its end.
 */
object ReplyMarkdown {
    private val HEADING = Regex("^(#{1,4})\\s+(.+)$")
    private val RULE = Regex("^ {0,3}([-*_])( *\\1){2,} *$")
    private val ITEM = Regex("^(\\s*)([-*+]|\\d{1,9}[.)])\\s+(.*)$")
    private val DIVIDER = Regex("^\\s*\\|?\\s*:?-{3,}:?\\s*(\\|\\s*:?-{3,}:?\\s*)*\\|?\\s*$")

    /**
     * [detailsWord]: what a fold says when it gives no `<summary>` of its own.
     * A fold inside a fold is not one ([allowDetails] off): it comes out as
     * words, as on the iOS page.
     */
    fun blocks(text: String, detailsWord: String = "Details", allowDetails: Boolean = true): List<TextBlock> {
        val lines = text.split('\n')
        val out = mutableListOf<TextBlock>()
        val paragraph = StringBuilder()
        fun endParagraph() {
            val p = paragraph.toString().trim('\n')
            if (p.isNotBlank()) out += TextBlock.Paragraph(p)
            paragraph.setLength(0)
        }
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            val trimmed = line.trim()
            // Fenced code, to its closing fence or the end of what has arrived.
            if (line.trimStart().startsWith("```")) {
                endParagraph()
                val language = line.trimStart().removePrefix("```").trim()
                val code = StringBuilder()
                i++
                while (i < lines.size && !lines[i].trimStart().startsWith("```")) { code.append(lines[i]).append('\n'); i++ }
                out += TextBlock.Code(code.toString().trimEnd('\n'), language)
                i++
                continue
            }
            // A formula on lines of its own: $$ … $$ or \[ … \].
            val (opens, closes) = when {
                trimmed.startsWith("$$") -> "$$" to "$$"
                trimmed.startsWith("\\[") -> "\\[" to "\\]"
                else -> "" to ""
            }
            if (opens.isNotEmpty()) {
                val first = trimmed.removePrefix(opens)
                if (first.endsWith(closes) && first.length >= closes.length && (first.isNotBlank() && first != closes || opens != "$$")) {
                    // All on one line.
                    val body = first.removeSuffix(closes).trim()
                    if (body.isNotEmpty()) { endParagraph(); out += TextBlock.Math(body); i++; continue }
                }
                val end = (i + 1 until lines.size).firstOrNull { lines[it].trim().endsWith(closes) }
                if (end != null) {
                    endParagraph()
                    val body = (listOf(first) + lines.subList(i + 1, end) + lines[end].trim().removeSuffix(closes)).joinToString("\n").trim()
                    if (body.isNotEmpty()) out += TextBlock.Math(body)
                    i = end + 1
                    continue
                }
            }
            // A paper's figure: `![caption](https://arxiv.org/…)` filling the whole line.
            val image = ReportMarkdown.imageLine(trimmed)
            if (image != null) { endParagraph(); out += TextBlock.Image(image.first, image.second); i++; continue }
            // A folded part: `<details>` alone on its line, an optional one-line `<summary>…</summary>`, the body, `</details>`.
            // One never closed (the reply is still being written) runs to the end and is shown folded.
            if (allowDetails && trimmed == "<details>") {
                endParagraph()
                var j = i + 1
                while (j < lines.size && lines[j].isBlank()) j++
                var summary = detailsWord
                val s = lines.getOrNull(j)?.trim()
                if (s != null && s.startsWith("<summary>") && s.endsWith("</summary>") && s.length >= "<summary></summary>".length) {
                    s.removePrefix("<summary>").removeSuffix("</summary>").trim().takeIf { it.isNotEmpty() }?.let { summary = it }
                    j++
                }
                // The fold ends at its own closing line, never at one inside a piece of code it holds.
                val inner = mutableListOf<String>()
                var fenced = false
                while (j < lines.size && (fenced || lines[j].trim() != "</details>")) {
                    if (lines[j].trimStart().startsWith("```")) fenced = !fenced
                    inner += lines[j]; j++
                }
                if (j < lines.size) j++
                out += TextBlock.Details(summary, blocks(inner.joinToString("\n"), detailsWord, allowDetails = false))
                i = j
                continue
            }
            val heading = HEADING.matchEntire(line)
            if (heading != null) {
                endParagraph()
                out += TextBlock.Heading(heading.groupValues[1].length, heading.groupValues[2].trim())
                i++
                continue
            }
            if (RULE.matches(line)) { endParagraph(); out += TextBlock.Rule; i++; continue }
            // A table: a row of cells, then the line of dashes that makes it one.
            if (line.contains('|') && i + 1 < lines.size && DIVIDER.matches(lines[i + 1]) && lines[i + 1].contains('-')) {
                val headers = cells(line)
                if (headers.isNotEmpty()) {
                    endParagraph()
                    val rows = mutableListOf<List<String>>()
                    i += 2
                    while (i < lines.size && lines[i].contains('|') && lines[i].isNotBlank()) { rows += cells(lines[i]); i++ }
                    out += TextBlock.Table(headers, rows)
                    continue
                }
            }
            if (line.trimStart().startsWith(">")) {
                endParagraph()
                val quoted = mutableListOf<String>()
                while (i < lines.size && lines[i].trimStart().startsWith(">")) { quoted += lines[i].trimStart().removePrefix(">").removePrefix(" "); i++ }
                out += TextBlock.Quote(quoted.joinToString("\n").trim('\n'))
                continue
            }
            val item = ITEM.matchEntire(line)
            if (item != null) {
                endParagraph()
                val items = mutableListOf<TextBlock.Item>()
                // How far in each open level starts. An item is one level under
                // the nearest item above it that starts further left — whether
                // that is two spaces further (under a bullet) or three (under "2.").
                val levels = ArrayDeque<Int>()
                var ordered = false
                while (i < lines.size) {
                    val m = ITEM.matchEntire(lines[i])
                    if (m != null) {
                        val marker = m.groupValues[2]
                        val number = marker.dropLast(1).toIntOrNull()
                        if (items.isEmpty()) ordered = number != null
                        val indent = m.groupValues[1].length
                        while (levels.isNotEmpty() && levels.last() >= indent) levels.removeLast()
                        items += TextBlock.Item(m.groupValues[3], levels.size, number)
                        levels.addLast(indent)
                        i++
                    } else if (lines[i].isNotBlank() && lines[i].startsWith(" ") && items.isNotEmpty()) {
                        // A line set in under an item is more of that item.
                        items[items.lastIndex] = items.last().copy(text = items.last().text + "\n" + lines[i].trim())
                        i++
                    } else if (lines[i].isBlank() && i + 1 < lines.size && ITEM.matches(lines[i + 1])) {
                        i++   // a list written with a gap between its items is still one list
                    } else break
                }
                out += TextBlock.Items(ordered, items)
                continue
            }
            if (line.isBlank()) endParagraph() else paragraph.append(line).append('\n')
            i++
        }
        endParagraph()
        return out
    }

    /** The cells of one table row: split at each `|` that is not escaped, the outer pair dropped. */
    private fun cells(row: String): List<String> {
        val parts = mutableListOf<String>()
        val cell = StringBuilder()
        var k = 0
        val s = row.trim()
        while (k < s.length) {
            if (s[k] == '\\' && k + 1 < s.length && s[k + 1] == '|') { cell.append('|'); k += 2; continue }
            if (s[k] == '|') { parts += cell.toString(); cell.setLength(0) } else cell.append(s[k])
            k++
        }
        parts += cell.toString()
        val inner = parts.toMutableList()
        if (s.startsWith("|") && inner.isNotEmpty()) inner.removeAt(0)
        if (s.endsWith("|") && !s.endsWith("\\|") && inner.isNotEmpty()) inner.removeAt(inner.lastIndex)
        return inner.map { it.trim() }
    }

    /** What stands before an item: its own number as it was written, or a bullet. */
    fun marker(item: TextBlock.Item): String = item.number?.let { "$it." } ?: "•"

    private fun boundary(c: Char?): Boolean = c == null || c.isWhitespace() || (!c.isLetterOrDigit() && c != '_')

    /**
     * One run of text with its marks applied and removed: `**bold**`,
     * `*italic*` / `_italic_`, `~~struck~~`, `` `code` ``, `[words](address)`
     * and a bare https:// address. A mark left open is just its characters;
     * an underscore inside a word (snake_case) is never a mark.
     */
    fun inline(text: String, codeColor: Color, linkColor: Color = codeColor, links: ReplyLinks? = null, math: ((String) -> Boolean)? = null): AnnotatedString = buildAnnotatedString {
        val link = TextLinkStyles(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline))
        // Inline formulas that can be typeset ([math] says which) take a place of their own, the source as its alternate text; one that cannot stays its characters.
        val formulas = if (math == null) emptyMap() else MathText.inlineSpans(text).associateBy { it.start }
        var i = 0
        while (i < text.length) {
            val c = text[i]
            formulas[i]?.let { f ->
                if (math!!(f.latex)) { appendInlineContent(MATH_ID + f.latex, text.substring(f.start, f.end)); i = f.end; return@let true } else false
            }?.let { if (it) continue }
            if (c == '`') {
                val end = text.indexOf('`', i + 1)
                if (end > i + 1 && !text.substring(i + 1, end).contains('\n')) {
                    withStyle(SpanStyle(fontFamily = FontFamily.Monospace, color = codeColor)) { append(text, i + 1, end) }
                    i = end + 1
                    continue
                }
            }
            if (text.startsWith("**", i)) {
                val end = text.indexOf("**", i + 2)
                if (end > i + 2 && !text.substring(i + 2, end).contains('\n')) {
                    withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(inline(text.substring(i + 2, end), codeColor, linkColor, links, math)) }
                    i = end + 2
                    continue
                }
            }
            if (text.startsWith("~~", i)) {
                val end = text.indexOf("~~", i + 2)
                if (end > i + 2 && !text.substring(i + 2, end).contains('\n')) {
                    withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) { append(inline(text.substring(i + 2, end), codeColor, linkColor, links, math)) }
                    i = end + 2
                    continue
                }
            }
            if ((c == '*' || c == '_') && !text.startsWith("**", i) && i + 1 < text.length && !text[i + 1].isWhitespace() &&
                (c == '*' || boundary(text.getOrNull(i - 1)))) {
                var end = text.indexOf(c, i + 1)
                // The closing mark follows a character, and (for an underscore) is not inside a word.
                while (end > 0 && (text[end - 1].isWhitespace() || (c == '_' && !boundary(text.getOrNull(end + 1))) || (c == '*' && text.startsWith("**", end)))) {
                    end = text.indexOf(c, end + 1 + if (c == '*' && text.startsWith("**", end)) 1 else 0)
                }
                if (end > i + 1 && !text.substring(i + 1, end).contains('\n')) {
                    withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(inline(text.substring(i + 1, end), codeColor, linkColor, links, math)) }
                    i = end + 1
                    continue
                }
            }
            if (c == '[') {
                val close = text.indexOf("](", i + 1)
                val end = if (close > i) text.indexOf(')', close + 2) else -1
                if (close > i + 1 && end > close + 2 && !text.substring(i, end).contains('\n')) {
                    val address = text.substring(close + 2, end).trim()
                    if (address.startsWith("http://") || address.startsWith("https://")) {
                        // A page on the computer itself is shown through the connection; any other address is the browser's.
                        val local = links?.local?.takeIf { WebPreview.isLocal(address) }
                        withLink(if (local != null) LinkAnnotation.Clickable("local-page", link) { local(address) } else LinkAnnotation.Url(address, link)) {
                            append(inline(text.substring(i + 1, close), codeColor, linkColor, links, math))
                        }
                        i = end + 1
                        continue
                    }
                    // A path on the computer: opened on the phone, when the page can fetch it. Anywhere else it is words, as before.
                    val file = links?.file
                    if (file != null && ServerFiles.isServerPath(address)) {
                        withLink(LinkAnnotation.Clickable("server-file", link) { file(address) }) { append(inline(text.substring(i + 1, close), codeColor, linkColor, links, math)) }
                        i = end + 1
                        continue
                    }
                }
            }
            if (text.startsWith("https://", i) || text.startsWith("http://", i)) {
                var end = i
                while (end < text.length && !text[end].isWhitespace() && text[end] !in "<>\"）】」，。；") end++
                while (end > i && text[end - 1] in ".,;:!?)]'") end--
                if (end > i + 8) {
                    val address = text.substring(i, end)
                    val local = links?.local?.takeIf { WebPreview.isLocal(address) }
                    withLink(if (local != null) LinkAnnotation.Clickable("local-page", link) { local(address) } else LinkAnnotation.Url(address, link)) { append(address) }
                    i = end
                    continue
                }
            }
            append(c)
            i++
        }
    }
}

/**
 * What a page does with the two kinds of link that lead to the computer
 * rather than to the web: a file linked by its path there ([file]), and a
 * page served on its own loopback ([local] — "http://localhost:3000"). Where
 * a page gives neither (a plan being reviewed, a picture taken for looking
 * at), a path is words and a localhost address is the browser's, as before.
 */
class ReplyLinks(val file: ((String) -> Unit)? = null, val local: ((String) -> Unit)? = null)

val LocalReplyLinks = staticCompositionLocalOf<ReplyLinks?> { null }

@Composable
fun MessageText(text: String, color: Color, modifier: Modifier = Modifier, highlight: Boolean = true) {
    val detailsWord = stringResource(R.string.report_details)
    val blocks = remember(text, detailsWord) { ReplyMarkdown.blocks(text, detailsWord) }
    MessageBlocks(blocks, color, modifier, highlight)
}

@Composable
private fun MessageBlocks(blocks: List<TextBlock>, color: Color, modifier: Modifier, highlight: Boolean) {
    // Inline code is set in the fixed-width face and nothing else: the same
    // colour as the words around it, as the iOS page shows it.
    val links = LocalReplyLinks.current
    val context = LocalContext.current
    val px = with(LocalDensity.current) { 16.sp.toPx() }
    val typesets: (String) -> Boolean = remember(context, px, color) { { latex -> MathText.image(context, latex, px, display = false, color = color.toArgb()) != null } }
    @Composable fun words(s: String) = remember(s, color, links) { ReplyMarkdown.inline(s, color, Palette.accent, links, typesets) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (block in blocks) when (block) {
            is TextBlock.Paragraph -> MText(words(block.text), color = color, fontSize = 16.sp, lineHeight = 23.sp)
            is TextBlock.Heading ->
                MText(words(block.text), color = color, fontSize = if (block.level <= 2) 19.sp else 17.sp, fontWeight = FontWeight.SemiBold,
                    lineHeight = 25.sp, modifier = Modifier.padding(top = 2.dp))
            is TextBlock.Code -> CodeBlock(block, highlight)
            is TextBlock.Math -> MathBlock(block.latex, color) { CodeBox(block.latex, tag = "math-block") }
            is TextBlock.Items -> Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.testTag("list-block")) {
                for (item in block.items) {
                    Row(Modifier.padding(start = (item.depth * 18).dp)) {
                        // Each item wears its own mark: a bullet set in under a numbered item is still a bullet.
                        Text(ReplyMarkdown.marker(item), color = Palette.secondary, fontSize = 16.sp, lineHeight = 23.sp,
                            modifier = Modifier.width(if (item.number != null) 26.dp else 16.dp))
                        MText(words(item.text), color = color, fontSize = 16.sp, lineHeight = 23.sp)
                    }
                }
            }
            is TextBlock.Quote -> Row(Modifier.height(IntrinsicSize.Min).testTag("quote-block")) {
                Box(Modifier.width(3.dp).fillMaxHeight().clip(RoundedCornerShape(2.dp)).background(Palette.hairline))
                MText(words(block.text), color = Palette.secondary, fontSize = 16.sp, lineHeight = 23.sp, modifier = Modifier.padding(start = 10.dp))
            }
            TextBlock.Rule -> Box(Modifier.fillMaxWidth().padding(vertical = 4.dp).height(1.dp).background(Palette.hairline))
            is TextBlock.Table -> TableBox(block, color)
            is TextBlock.Image -> ReportFigure(block.alt, block.url)
            is TextBlock.Details -> ReplyFold(block, color, highlight) { words(it) }
        }
    }
}

/**
 * A part of a reply folded behind one line, as the iOS page folds it: the
 * line in small grey words with an arrow after it, what is inside shown
 * when it is tapped and laid out as the rest of the reply is.
 */
@Composable
private fun ReplyFold(block: TextBlock.Details, color: Color, highlight: Boolean, words: @Composable (String) -> AnnotatedString) {
    var open by rememberSaveable(block.summary) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { open = !open }.padding(vertical = 4.dp).testTag("reply-fold"),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            MText(words(block.summary), color = Palette.secondary, fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            Icon(if (open) Glyph.chevronDown else Glyph.chevronRight, contentDescription = null, tint = Palette.secondary, modifier = Modifier.size(12.dp))
        }
        if (open) MessageBlocks(block.blocks, color, Modifier.fillMaxWidth().padding(top = 4.dp).testTag("reply-fold-body"), highlight)
    }
}

/** A report's table: the same box a reply's table is drawn in. */
@Composable
internal fun ReportTable(table: TextBlock.Table) = TableBox(table, Palette.primary)

/**
 * Code in a reply, as the iOS page shows it: a line saying what language it is
 * (or just "code") with a key that copies all of it, then the code itself,
 * coloured, sliding sideways when a line is long. [highlight] is off while the
 * reply is still arriving — colouring the whole block again with every few
 * characters is work for nothing — and comes on when it has landed.
 */
@Composable
private fun CodeBlock(block: TextBlock.Code, highlight: Boolean) {
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    var copied by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(copied) { if (copied) { kotlinx.coroutines.delay(2_000); copied = false } }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Palette.surface).testTag("code-block")) {
        Row(Modifier.fillMaxWidth().padding(start = 10.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(block.language.ifEmpty { "code" }, color = Palette.secondary, fontFamily = FontFamily.Monospace, fontSize = 11.sp, modifier = Modifier.weight(1f).testTag("code-language"))
            Text(if (copied) "Copied" else "Copy", color = Palette.accent, fontSize = 11.sp,
                modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable { clipboard.setText(androidx.compose.ui.text.AnnotatedString(block.text)); copied = true }
                    .padding(horizontal = 8.dp, vertical = 6.dp).testTag("code-copy"))
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.hairline))
        val shown = remember(block.text, highlight) { if (highlight) SyntaxHighlight.highlight(block.text) else androidx.compose.ui.text.AnnotatedString(block.text) }
        Text(shown, color = if (highlight) SyntaxHighlight.base else Palette.primary, fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 19.sp, softWrap = false,
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(10.dp).testTag("code-text"))
    }
}

@Composable
private fun CodeBox(text: String, tag: String = "") {
    Text(text, color = Palette.primary, fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 19.sp, softWrap = false,
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Palette.surface)
            .horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 10.dp)
            .then(if (tag.isEmpty()) Modifier else Modifier.testTag(tag)))
}

/**
 * A table: each column as wide as its widest cell, up to a limit past which a
 * cell wraps; the whole thing slides sideways when it is wider than the page.
 */
@Composable
private fun TableBox(table: TextBlock.Table, color: Color) {
    val columns = maxOf(table.headers.size, table.rows.maxOfOrNull { it.size } ?: 0)
    if (columns == 0) return
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val style = TextStyle(fontSize = 14.sp, lineHeight = 20.sp)
    val widths: List<Dp> = remember(table, density) {
        (0 until columns).map { c ->
            val texts = listOf(table.headers.getOrNull(c).orEmpty()) + table.rows.map { it.getOrNull(c).orEmpty() }
            val widest = texts.maxOf { measurer.measure(ReplyMarkdown.inline(it, color), style.copy(fontWeight = FontWeight.SemiBold)).size.width }
            with(density) { widest.toDp() }.coerceIn(40.dp, 220.dp) + 20.dp
        }
    }
    val shape = RoundedCornerShape(8.dp)
    Column(Modifier.horizontalScroll(rememberScrollState()).clip(shape).border(1.dp, Palette.hairline, shape).testTag("table-block")) {
        @Composable fun line(cells: List<String>, head: Boolean) {
            Row(Modifier.height(IntrinsicSize.Min).background(if (head) Palette.surface else Color.Transparent)) {
                for (c in 0 until columns) {
                    if (c > 0) Box(Modifier.width(1.dp).fillMaxHeight().background(Palette.hairline))
                    Text(ReplyMarkdown.inline(cells.getOrNull(c).orEmpty(), color, Palette.accent, LocalReplyLinks.current), color = color, style = style,
                        fontWeight = if (head) FontWeight.SemiBold else FontWeight.Normal,
                        modifier = Modifier.width(widths[c]).padding(horizontal = 10.dp, vertical = 7.dp))
                }
            }
        }
        line(table.headers, head = true)
        for (row in table.rows) {
            Box(Modifier.width(widths.fold(0.dp) { a, b -> a + b } + (columns - 1).dp).height(1.dp).background(Palette.hairline))
            line(row, head = false)
        }
    }
}
