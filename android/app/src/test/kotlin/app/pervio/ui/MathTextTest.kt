package app.pervio.ui

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Which characters are a formula and which stay prose — the iOS app's
 * MathTextTests, case for case. The typesetting itself is held on the device
 * (MathRenderTest).
 */
class MathTextTest {
    private fun spans(s: String) = MathText.inlineSpans(s).map { it.latex }

    @Test fun displayFormulasOnALineOfTheirOwn() {
        assertEquals("E=mc^2", MathText.displayFormula("\\[ E=mc^2 \\]"))
        assertEquals("E=mc^2", MathText.displayFormula("\$\$E=mc^2\$\$"))
        assertNull(MathText.displayFormula("$$"))
        assertNull(MathText.displayFormula("\\[\\]"))
        assertTrue(MathText.opensDisplay(" \\[ ")); assertTrue(MathText.closesDisplay("$$"))
        // As blocks of a reply: one formula between prose, its characters kept as they were.
        val msg = "它大致为:\n\\[\n\\text{mean}\\pm1.96\\frac{\\text{SD}}{\\sqrt n}\n\\]\n所以样本越多。"
        val blocks = ReplyMarkdown.blocks(msg)
        assertEquals(TextBlock.Math("\\text{mean}\\pm1.96\\frac{\\text{SD}}{\\sqrt n}"), blocks[1])
        // A formula still arriving is words, never swallowed; one inside a code fence is code.
        assertTrue(ReplyMarkdown.blocks("它大致为:\n\\[\n\\text{mean}\\pm1.96").none { it is TextBlock.Math })
        assertTrue(ReplyMarkdown.blocks("```latex\n\\[\nx^2\n\\]\n```").single() is TextBlock.Code)
    }

    @Test fun inlineFormulasAreTheOnesTheIosAppFinds() {
        assertEquals(listOf("n", "\\sqrt n"), spans("样本量 \\(n\\) 增大后 \\(\\sqrt n\\) 变大"))
        assertEquals(listOf("x^2", "\\sigma"), spans("误差是 \$x^2\$ 和 \$\\sigma\$"))
        assertEquals(listOf("a_i", "b_j"), spans("\$a_i\$ 与 \$b_j\$"))
        // Money is never eaten.
        assertEquals(emptyList<String>(), spans("咖啡 \$5 和 \$8 一杯"))
        assertEquals(emptyList<String>(), spans("总价 \$100"))
        assertEquals(emptyList<String>(), spans("\$100 加 \$200"))
        // `code` keeps its dollars; $$ belongs to the display parser.
        assertEquals(emptyList<String>(), spans("用 `\$PATH\$` 变量"))
        assertEquals(emptyList<String>(), spans("\$\$x\$\$"))
        // Where it is: the delimiters are inside the span.
        val s = "a \\(x\\) b"
        val f = MathText.inlineSpans(s).single()
        assertEquals("\\(x\\)", s.substring(f.start, f.end))
    }

    @Test fun modelLatexIsBridgedToWhatTheTypesetterKnows_andChineseTextIsCutOut() {
        assertEquals("\\left(x\\right)", MathText.normalized("\\bigl(x\\bigr)"))
        assertEquals("\\frac{a}{b}\\,\\mathrm{argmax}_x", MathText.normalized("\\dfrac{a}{b}\\,\\operatorname*{argmax}_x"))
        val f = "V^*=\\arg\\max_{V} P\\left(\\text{读者理解 }I\\mid \\mathrm{render}(D,V),C\\right)"
        val parts = MathText.chunks(f)!!
        assertEquals(listOf(false, true, false), parts.map { it.isText })
        assertEquals("读者理解 ", parts[1].text)
        assertEquals(listOf(false), MathText.chunks("x + \\text{SD}")!!.map { it.isText })
        assertNull("a nested Chinese \\text cannot be cut cleanly: the source is shown", MathText.chunks("\\max_{\\text{中文}} x"))
        // The bridging table is the iOS app's, pair for pair.
        val ios = File("../../ios/Sources/Views/MathText.swift").readText()
        for (pair in listOf("(\"\\\\bigl\", \"\\\\left\")", "(\"\\\\operatorname*{\", \"\\\\mathrm{\")", "(\"\\\\dfrac\", \"\\\\frac\")", "(\"\\\\boldsymbol{\", \"\\\\mathbf{\")", "(\"\\\\Bigg\", \"\")"))
            assertTrue("the iOS app maps $pair", ios.contains(pair))
    }

    @Test fun aReplyGivesAFormulaThatTypesetsAPlaceOfItsOwn_andOneThatDoesNotStaysWords() {
        val all = ReplyMarkdown.inline("面积 \$\\pi r^2\$ 和 \$\\frac{a}{\$ 以及 \\(x\\)", Color.White, math = { it != "\\frac{a}{" })
        // Two places (π r² and x); the one that does not parse is its characters.
        assertEquals(2, all.getStringAnnotations("androidx.compose.foundation.text.inlineContent", 0, all.length).size)
        assertTrue(all.text.contains("\$\\frac{a}{\$"))
        // Without a typesetter (a page that has none), nothing changes.
        assertEquals("面积 \$\\pi r^2\$", ReplyMarkdown.inline("面积 \$\\pi r^2\$", Color.White).text)
    }
}
