package app.pervio.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString

/**
 * Colour for code in a reply, as the iOS app does it (RichMessageText's
 * SyntaxHighlighter): no parser and no language — strings, comments, numbers
 * and a broad set of keywords, in the same palette and painted in the same
 * order, so that the same answer looks the same on both phones. A later pass
 * paints over an earlier one inside its own range: a keyword inside a string
 * is the string's colour, a string inside a comment the comment's.
 */
object SyntaxHighlight {
    val base = Color(0xFFC0CAF5)
    val keyword = Color(0xFFBB9AF7)
    val string = Color(0xFF9ECE6A)
    val comment = Color(0xFF565F89)
    val number = Color(0xFFFF9E64)

    private const val KEYWORDS =
        "func|let|var|const|if|else|elif|for|while|return|class|struct|enum|protocol|extension|" +
        "import|from|def|lambda|self|super|public|private|internal|fileprivate|static|final|guard|" +
        "switch|case|default|break|continue|in|is|as|do|try|catch|throw|throws|rethrows|async|await|" +
        "new|delete|function|typeof|interface|type|namespace|void|int|float|double|bool|boolean|" +
        "string|char|long|short|true|false|nil|null|None|True|False|undefined|and|or|not|with|yield|" +
        "assert|pass|raise|except|finally|then|begin|end|fn|use|impl|trait|where|match|mut|pub|unsafe"

    /** In the order they are painted. */
    internal val passes: List<Pair<Regex, Color>> = listOf(
        Regex("\\b($KEYWORDS)\\b") to keyword,
        Regex("\\b\\d[\\d_]*(\\.\\d+)?([eE][+-]?\\d+)?\\b") to number,
        Regex("\"(?:\\\\.|[^\"\\\\])*\"|'(?:\\\\.|[^'\\\\])*'|`(?:\\\\.|[^`\\\\])*`") to string,
        Regex("//[^\\n]*") to comment,
        Regex("/\\*[\\s\\S]*?\\*/") to comment,
        // A `#` comment only where a line begins with "# ", "#!" or a lone "#": `#include`, `#selector` and `#fff` are not comments.
        Regex("^[ \\t]*#(?= |!|$)[^\\n]*", RegexOption.MULTILINE) to comment,
    )

    /** The colour each character ends up with: what the passes leave, in order. Kept apart from the drawing so that it can be held to the iOS rules by a plain test. */
    internal fun colours(code: String): List<Color> {
        val out = MutableList(code.length) { base }
        for ((pattern, colour) in passes) for (m in pattern.findAll(code)) for (i in m.range) out[i] = colour
        return out
    }

    fun highlight(code: String): AnnotatedString = buildAnnotatedString {
        append(code)
        val colours = colours(code)
        var start = 0
        while (start < colours.size) {
            var end = start
            while (end < colours.size && colours[end] == colours[start]) end++
            addStyle(SpanStyle(color = colours[start]), start, end)
            start = end
        }
    }
}
