package app.pervio

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.pervio.ui.MathText
import app.pervio.ui.MessageText
import app.pervio.ui.PervioTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Formulas typeset for real on the phone: the iOS app's cases, and what a reply shows for each. */
@RunWith(AndroidJUnit4::class)
class MathRenderTest {
    @get:Rule val compose = createComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val white = android.graphics.Color.WHITE

    private fun ink(image: MathText.Image): Int {
        var n = 0
        val b = image.bitmap
        for (y in 0 until b.height) for (x in 0 until b.width) if (android.graphics.Color.alpha(b.getPixel(x, y)) > 128) n++
        return n
    }

    @Test fun theIosAppsFormulasAreTypeset_andOneThatDoesNotParseIsNot() {
        assertNotNull(MathText.image(context, "\\frac{a}{b}", 48f, display = true, color = white))
        assertNotNull(MathText.image(context, "x^2", 40f, display = false, color = white))
        // amsmath habits are bridged, not failed.
        assertNotNull(MathText.image(context, "V^*=\\arg\\max_{V\\in\\mathcal F(D)} P\\bigl(\\text{reader gets }I\\mid \\operatorname{render}(D,V),C\\bigr)", 50f, true, white))
        assertNotNull(MathText.image(context, "\\dfrac{a}{b}\\,\\operatorname*{argmax}_x f(x)", 45f, true, white))
        assertNull("the source is shown instead", MathText.image(context, "\\frac{a}{", 48f, true, white))
        assertNull(MathText.image(context, "\\notacommand{x}", 48f, true, white))
    }

    @Test fun chineseInsideTextIsDrawnInThePhonesFont_notLeftAsAGap() {
        val withChinese = MathText.image(context, "P\\left(\\text{读者正确理解目标 }I\\right)", 50f, true, white)!!
        val without = MathText.image(context, "P\\left(I\\right)", 50f, true, white)!!
        // Seven characters drawn: wider and with more ink than the same formula without them.
        assertTrue("${withChinese.bitmap.width} > ${without.bitmap.width}", withChinese.bitmap.width > without.bitmap.width + 150)
        assertTrue(ink(withChinese) > ink(without) * 2)
        // The baseline is inside the picture, with room above it for what stands on it.
        assertTrue(withChinese.baseline in 1 until withChinese.bitmap.height)
    }

    @Test fun aFormulaIsDrawnInTheColourAskedFor_andItsBaselineWhereItSays() {
        val x = MathText.image(context, "x", 60f, false, android.graphics.Color.RED)!!
        var red = 0
        for (yy in 0 until x.bitmap.height) for (xx in 0 until x.bitmap.width) {
            val p = x.bitmap.getPixel(xx, yy)
            if (android.graphics.Color.alpha(p) > 200) { assertEquals(255, android.graphics.Color.red(p)); red++ }
        }
        assertTrue(red > 20)
        // An x sits on the baseline: no ink below it (a pixel of antialiasing aside).
        val below = (x.baseline + 2 until x.bitmap.height).sumOf { yy -> (0 until x.bitmap.width).count { xx -> android.graphics.Color.alpha(x.bitmap.getPixel(xx, yy)) > 128 } }
        assertEquals(0, below)
        // A subscript hangs below it.
        val sub = MathText.image(context, "x_i", 60f, false, white)!!
        val hanging = (sub.baseline + 2 until sub.bitmap.height).sumOf { yy -> (0 until sub.bitmap.width).count { xx -> android.graphics.Color.alpha(sub.bitmap.getPixel(xx, yy)) > 128 } }
        assertTrue(hanging > 0)
    }

    @Test fun aReplyShowsTypesetFormulas_andTheSourceWhereTheyDoNotParse() {
        compose.setContent { PervioTheme { MessageText("它大致为:\n\\[\n\\frac{\\text{SD}}{\\sqrt n}\n\\]\n然后\n\$\$\\frac{a}{\$\$", androidx.compose.ui.graphics.Color.White) } }
        compose.onAllNodesWithTag("math-image").assertCountEquals(1)
        compose.onAllNodesWithTag("math-block").assertCountEquals(1)
    }
}
