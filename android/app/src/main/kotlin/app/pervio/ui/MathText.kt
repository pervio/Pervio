package app.pervio.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.agog.mathdisplay.MTFontManager
import com.agog.mathdisplay.parse.MTLineStyle
import com.agog.mathdisplay.parse.MTMathListBuilder
import com.agog.mathdisplay.render.MTTypesetter
import kotlin.math.ceil

/**
 * LaTeX in replies and reports, typeset — never transliterated (the iOS app's
 * MathText.swift, rule for rule). The message keeps its characters; only the
 * drawing changes. Display formulas are `\[ … \]` and `$$ … $$` on lines of
 * their own; inline ones are `\( … \)` always, and `$ … $` only when the body
 * looks like math, so that "咖啡 $5 和 $8" is never eaten. Anything the
 * typesetter cannot parse is shown as the source: a wrong formula degrades to
 * what the model said, never to a blank.
 *
 * The typesetter is AndroidMath, the Android port of iosMath — the library
 * the iOS app's SwiftMath also comes from: the same parser, the same commands
 * known and unknown, so the same bridging serves both.
 */
object MathText {
    // ---- detection (pure, tested on the JVM)

    /** The whole (trimmed) line is one display formula: `\[ … \]` or `$$ … $$`. The inner LaTeX, or null. */
    fun displayFormula(line: String): String? {
        val t = line.trim()
        for ((open, close) in listOf("\\[" to "\\]", "$$" to "$$")) {
            if (t.startsWith(open) && t.endsWith(close) && t.length > open.length + close.length) {
                val inner = t.substring(open.length, t.length - close.length).trim()
                if (inner.isNotEmpty()) return inner
            }
        }
        return null
    }

    fun opensDisplay(line: String): Boolean = line.trim().let { it == "\\[" || it == "$$" }
    fun closesDisplay(line: String): Boolean = line.trim().let { it == "\\]" || it == "$$" }

    /** One inline formula in prose: [start, end) covers the delimiters too. */
    data class InlineSpan(val start: Int, val end: Int, val latex: String)

    /**
     * The inline formulas of one run of prose. A `code span` is jumped over —
     * its `$` and `\(` are literal — and a span never crosses a line.
     */
    fun inlineSpans(s: String): List<InlineSpan> {
        val out = ArrayList<InlineSpan>()
        var i = 0
        while (i < s.length) {
            if (s[i] == '`') {
                val close = s.indexOf('`', i + 1)
                if (close > i) { i = close + 1; continue }
            }
            val span = delimited(s, i, "\\(", "\\)", mathy = false) ?: delimited(s, i, "$", "$", mathy = true)
            if (span != null) { out += span; i = span.end } else i++
        }
        return out
    }

    private fun delimited(s: String, from: Int, open: String, close: String, mathy: Boolean): InlineSpan? {
        if (!s.startsWith(open, from)) return null
        val bodyStart = from + open.length
        // `$$` is a display fence, not an inline span: a doubled dollar on either side of the opening one.
        if (open == "$") {
            if (bodyStart < s.length && s[bodyStart] == '$') return null
            if (from > 0 && s[from - 1] == '$') return null
        }
        val closeAt = s.indexOf(close, bodyStart).takeIf { it >= 0 } ?: return null
        val body = s.substring(bodyStart, closeAt)
        if (body.isEmpty() || body.contains('\n') || body.codePointCount(0, body.length) > 120) return null
        if (mathy) {
            // Edges must not be space ("$ 5 和 8 $" is prose), and a bare number is money ("$100"): a letter, a command, or an operator only math carries.
            if (body.first().isWhitespace() || body.last().isWhitespace()) return null
            val looks = body.contains('\\') || body.contains('^') || body.contains('_') || body.contains('=') || body.any { it.isLetter() }
            if (!looks) return null
        }
        return InlineSpan(from, closeAt + close.length, body)
    }

    /**
     * Model LaTeX → the dialect the typesetter parses: amsmath habits it lacks
     * (`\bigl(…\bigr)`, `\operatorname{}`, `\dfrac`) each failed the WHOLE
     * formula into source. A textual mapping only; the message is not touched.
     */
    fun normalized(latex: String): String {
        var s = latex
        for ((a, b) in listOf("\\Biggl" to "\\left", "\\biggl" to "\\left", "\\Bigl" to "\\left", "\\bigl" to "\\left",
            "\\Biggr" to "\\right", "\\biggr" to "\\right", "\\Bigr" to "\\right", "\\bigr" to "\\right",
            "\\Bigg" to "", "\\bigg" to "", "\\Big" to "", "\\big" to "",
            "\\operatorname*{" to "\\mathrm{", "\\operatorname{" to "\\mathrm{",
            "\\dfrac" to "\\frac", "\\tfrac" to "\\frac",
            "\\displaystyle" to "", "\\textstyle" to "",
            "\\boldsymbol{" to "\\mathbf{", "\\textbf{" to "\\mathbf{", "\\textit{" to "\\mathit{")) s = s.replace(a, b)
        return s
    }

    /** A piece of a formula cut at its Chinese text: math, or words for the phone's own font. */
    data class Chunk(val text: String, val isText: Boolean)

    /**
     * The math fonts have no Chinese: `\text{读者理解}` would be drawn as a gap.
     * So a formula is cut at its top-level `\text{…}` groups that hold anything
     * beyond ASCII — math pieces to the typesetter, text pieces to the phone's
     * font, set on one baseline. Such a group nested in braces (a subscript, a
     * fraction) cannot be cut cleanly: null, and the source is shown.
     */
    fun chunks(latex: String): List<Chunk>? {
        val out = ArrayList<Chunk>()
        val math = StringBuilder()
        var depth = 0
        var i = 0
        fun flush() { val m = math.toString().trim(); if (m.isNotEmpty()) out += Chunk(m, false); math.setLength(0) }
        while (i < latex.length) {
            val c = latex[i]
            if (c == '\\') {
                if (latex.startsWith("\\text{", i)) {
                    val open = i + 6
                    val close = matchingBrace(latex, open) ?: return null
                    val body = latex.substring(open, close)
                    if (body.any { it.code > 0x7F }) {
                        if (depth != 0) return null
                        flush()
                        out += Chunk(body, true)
                    } else math.append(latex, i, close + 1)   // an ASCII \text stays math
                    i = close + 1
                    continue
                }
                if (i + 1 < latex.length) { math.append(c).append(latex[i + 1]); i += 2; continue }
            } else if (c == '{') depth++ else if (c == '}') depth--
            math.append(c)
            i++
        }
        flush()
        return out
    }

    /** Index of the `}` that closes the group opened just before [from]. */
    private fun matchingBrace(s: String, from: Int): Int? {
        var depth = 1
        var i = from
        while (i < s.length) {
            when (s[i]) {
                '\\' -> { i += 2; continue }
                '{' -> depth++
                '}' -> { depth--; if (depth == 0) return i }
            }
            i++
        }
        return null
    }

    // ---- typesetting

    /** A formula drawn: its pixels, and how far down from the top its baseline is. */
    class Image(val bitmap: Bitmap, val baseline: Int)

    private val memo = object : LruCache<String, Image>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Image) = value.bitmap.byteCount
    }

    /**
     * [raw] drawn [sizePx] high in [color]; [display] sets it as a formula on
     * its own line (larger limits and fractions). Null when it does not parse —
     * the caller shows the source. Remembered: a page is drawn again and again.
     */
    fun image(context: Context, raw: String, sizePx: Float, display: Boolean, color: Int): Image? {
        val latex = normalized(raw)
        val key = "${if (display) 'D' else 'T'}|$sizePx|$color|$latex"
        memo.get(key)?.let { return it }
        val image = try {
            MTFontManager.setContext(context.applicationContext)
            val parts = chunks(latex)
            if (parts != null && parts.any { it.isText }) composite(parts, sizePx, display, color) else pure(latex, sizePx, display, color)
        } catch (t: Throwable) {
            // Whatever the typesetter throws on, the formula is shown as written.
            android.util.Log.w("PervioMath", "could not typeset a formula", t)
            null
        }
        if (image != null) memo.put(key, image)
        return image
    }

    private class Piece(val width: Float, val ascent: Float, val descent: Float, val draw: (Canvas, Float, Float) -> Unit)

    /** One formula, whole: parsed, set on a line, drawn upright with its baseline [ascent] down from the top. */
    private fun piece(latex: String, sizePx: Float, display: Boolean, color: Int): Piece? {
        val builder = MTMathListBuilder(latex)
        val list = builder.build() ?: return null
        if (builder.errorActive()) return null
        val font = MTFontManager.latinModernFontWithSize(sizePx) ?: return null
        val line = MTTypesetter.createLineForMathList(list, font, if (display) MTLineStyle.KMTLineStyleDisplay else MTLineStyle.KMTLineStyleText)
        line.textColor = color
        if (line.width <= 0f) return null
        return Piece(line.width, line.ascent, line.descent) { canvas, x, baseline ->
            // The typesetter's world has y going up, as iOS's does: the library's own view draws it flipped, and so does this.
            canvas.save()
            canvas.translate(x, baseline)
            canvas.scale(1f, -1f)
            line.position.x = 0f
            line.position.y = 0f
            line.draw(canvas)
            canvas.restore()
        }
    }

    private fun pure(latex: String, sizePx: Float, display: Boolean, color: Int): Image? = compose(listOf(piece(latex, sizePx, display, color) ?: return null))

    private fun composite(parts: List<Chunk>, sizePx: Float, display: Boolean, color: Int): Image? {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = sizePx; this.color = color; typeface = Typeface.DEFAULT }
        val fm = paint.fontMetrics
        val pieces = parts.map { part ->
            if (part.isText) Piece(paint.measureText(part.text), -fm.ascent, fm.descent) { canvas, x, baseline -> canvas.drawText(part.text, x, baseline, paint) }
            // A cut formula cannot pair \left…\right across its pieces: plain delimiters.
            else piece(part.text.replace("\\left", "").replace("\\right", ""), sizePx, display, color) ?: return null
        }
        return compose(pieces)
    }

    private fun compose(pieces: List<Piece>): Image? {
        val ascent = pieces.maxOf { it.ascent }
        val descent = pieces.maxOf { it.descent }
        val width = pieces.sumOf { it.width.toDouble() }.toFloat()
        if (width <= 0f || ascent + descent <= 0f) return null
        // A pixel of room on each side: antialiased edges are not cut.
        val pad = 1
        val top = ceil(ascent).toInt()
        val bitmap = Bitmap.createBitmap(ceil(width).toInt() + 2 * pad, top + ceil(descent).toInt() + 2 * pad, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        var x = pad.toFloat()
        for (p in pieces) { p.draw(canvas, x, (top + pad).toFloat()); x += p.width }
        return Image(bitmap, top + pad)
    }
}

// ---- on the page

/** What a formula's place in a run of text is called: the source rides as the alternate text, for copying and for TalkBack. */
internal const val MATH_ID = "pervio-math:"

private const val INLINE_TAG = "androidx.compose.foundation.text.inlineContent"

/**
 * The typeset images for the inline formulas [text] holds (put there by
 * ReplyMarkdown.inline when they could be typeset), each sitting on the
 * line's baseline: the placeholder is as tall as the formula's part above the
 * baseline and stands on it; the part below is drawn under it, as a word's
 * descender is.
 */
@Composable
internal fun inlineMath(text: AnnotatedString, fontSize: TextUnit, color: Color): Map<String, InlineTextContent> {
    val ids = remember(text) { text.getStringAnnotations(INLINE_TAG, 0, text.length).map { it.item }.filter { it.startsWith(MATH_ID) }.distinct() }
    if (ids.isEmpty()) return emptyMap()
    val context = LocalContext.current
    val density = LocalDensity.current
    val px = with(density) { fontSize.toPx() }
    val argb = color.toArgb()
    return remember(ids, px, argb) {
        ids.mapNotNull { id ->
            val image = MathText.image(context, id.removePrefix(MATH_ID), px, display = false, color = argb) ?: return@mapNotNull null
            val bitmap = image.bitmap.asImageBitmap()
            val (w, h) = with(density) { image.bitmap.width.toSp() to image.baseline.toSp() }
            id to InlineTextContent(Placeholder(w, h, PlaceholderVerticalAlign.AboveBaseline)) {
                androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                    // The baseline row of the image is the placeholder's bottom; what hangs below is drawn over the line's descent.
                    drawImage(bitmap, topLeft = Offset(0f, size.height - image.baseline))
                }
            }
        }.toMap()
    }
}

/** A run of text that may hold inline formulas: the platform's Text, given their images. */
@Composable
internal fun MText(
    text: AnnotatedString, color: Color, fontSize: TextUnit, modifier: Modifier = Modifier, lineHeight: TextUnit = TextUnit.Unspecified,
    fontWeight: FontWeight? = null, fontFamily: FontFamily? = null,
) = Text(text, modifier, color = color, fontSize = fontSize, fontWeight = fontWeight, fontFamily = fontFamily, lineHeight = lineHeight,
    inlineContent = inlineMath(text, fontSize, color))

/**
 * A formula on its own line: typeset, centred, sliding sideways when it is
 * wider than the page; [fallback] (the source, fixed-width) when it does not
 * parse.
 */
@Composable
internal fun MathBlock(latex: String, color: Color, fallback: @Composable () -> Unit) {
    val context = LocalContext.current
    val px = with(LocalDensity.current) { 19.sp.toPx() }
    val argb = color.toArgb()
    val image = remember(latex, px, argb) { MathText.image(context, latex, px, display = true, color = argb) }
    if (image == null) return fallback()
    val bitmap = remember(image) { image.bitmap.asImageBitmap() }
    Box(Modifier.fillMaxWidth().testTag("math-image"), contentAlignment = Alignment.Center) {
        Box(Modifier.horizontalScroll(rememberScrollState())) {
            Image(bitmap, contentDescription = latex, modifier = Modifier.padding(vertical = 2.dp))
        }
    }
}
