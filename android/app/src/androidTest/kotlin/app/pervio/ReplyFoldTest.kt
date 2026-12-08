package app.pervio

import android.graphics.Bitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.pervio.ui.MessageText
import app.pervio.ui.PervioTheme
import app.pervio.ui.ReportText
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * A reply's folded parts and a paper's figures, on the screen: a fold is
 * closed until tapped and opens onto the rest of the reply laid out as
 * usual; a figure is shown under its caption, and tapped it fills the screen
 * to be zoomed, until it is closed — in a reply as in a report, as on the
 * iOS page. The figure is laid down where the phone keeps them first, so no
 * test reaches arxiv.
 */
@RunWith(AndroidJUnit4::class)
class ReplyFoldTest {
    @get:Rule val compose = createComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val paper = "2411.01234"
    private val url = "https://arxiv.org/html/${paper}v1/x1.png"
    private val kept get() = File(File(context.cacheDir, "report-figures"), paper)

    @Before fun layDownTheFigure() {
        kept.parentFile!!.mkdirs()
        val blue = Bitmap.createBitmap(400, 200, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.rgb(30, 110, 220)) }
        kept.outputStream().use { blue.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @After fun tidy() { kept.delete() }

    private fun fold() = compose.onNodeWithTag("reply-fold")
    private fun openBodies() = compose.onAllNodesWithTag("reply-fold-body")

    @Test fun aFoldedPartOfAReplyIsClosedUntilTapped_andOpensOntoTheReplyLaidOutAsUsual() {
        compose.setContent { PervioTheme { MessageText("Done.\n\n<details>\n<summary>The full log</summary>\n\n- **first** step\n\n```sh\nmake all\n```\n</details>\n\nAfter.", Color.White) } }
        compose.onNode(hasText("The full log") and hasAnyAncestor(hasTestTag("reply-fold")), useUnmergedTree = true).assertExists()
        // The tags are nowhere on the page, and what is folded is not shown.
        compose.onAllNodesWithText("<details>", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("<summary>", substring = true).assertCountEquals(0)
        openBodies().assertCountEquals(0)
        compose.onAllNodesWithTag("code-block").assertCountEquals(0)
        compose.onAllNodesWithText("After.").assertCountEquals(1)

        fold().performClick()
        openBodies().assertCountEquals(1)
        compose.onAllNodesWithTag("code-block").assertCountEquals(1)
        compose.onAllNodesWithTag("list-block").assertCountEquals(1)

        fold().performClick()
        openBodies().assertCountEquals(0)
    }

    @Test fun aFoldThatGivesNoLineSaysDetailsInThePhonesLanguage() {
        compose.setContent { PervioTheme { MessageText("<details>\nbody\n</details>", Color.White) } }
        compose.onNode(hasText(context.getString(R.string.report_details)) and hasAnyAncestor(hasTestTag("reply-fold")), useUnmergedTree = true).assertExists()
        compose.onAllNodesWithText("body").assertCountEquals(0)
    }

    /** How much of what is on [tag] is the figure's blue. */
    private fun blue(tag: String): Int {
        val b = compose.onNodeWithTag(tag).captureToImage().asAndroidBitmap()
        var n = 0
        for (y in 0 until b.height step 4) for (x in 0 until b.width step 4) {
            val p = b.getPixel(x, y)
            if (android.graphics.Color.blue(p) > 180 && android.graphics.Color.red(p) < 80) n++
        }
        return n
    }

    private fun aFigureFillsTheScreenWhenTapped_andTwoTapsZoomIt() {
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("figure-image").fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithText("Figure 1: the model").assertCountEquals(1)
        compose.onAllNodesWithTag("figure-viewer").assertCountEquals(0)

        compose.onNodeWithTag("figure-image").performClick()
        compose.onAllNodesWithTag("figure-viewer").assertCountEquals(1)
        compose.onAllNodesWithText("Figure 1: the model").assertCountEquals(2)   // its caption at the foot of the screen too

        val fitted = blue("figure-viewer-image")
        assertTrue("the figure is drawn on the screen: $fitted", fitted > 1000)
        compose.onNodeWithTag("figure-viewer-image").performTouchInput { doubleClick() }
        compose.waitForIdle()
        val zoomed = blue("figure-viewer-image")
        assertTrue("two taps zoom it in: $fitted, then $zoomed", zoomed > fitted * 2)
        compose.onNodeWithTag("figure-viewer-image").performTouchInput { doubleClick() }
        compose.waitForIdle()
        val back = blue("figure-viewer-image")
        assertTrue("two more go back to it fitted: $fitted, then $back", back in (fitted * 9 / 10)..(fitted * 11 / 10))

        compose.onNodeWithTag("figure-viewer-close").performClick()
        compose.onAllNodesWithTag("figure-viewer").assertCountEquals(0)
        compose.onAllNodesWithText("Figure 1: the model").assertCountEquals(1)
    }

    @Test fun aPapersFigureInAReplyIsShown_andOpensFullScreen() {
        compose.setContent { PervioTheme { MessageText("Method:\n![Figure 1: the model]($url)\nText.", Color.White) } }
        aFigureFillsTheScreenWhenTapped_andTwoTapsZoomIt()
    }

    @Test fun aPapersFigureInAReportOpensFullScreenToo() {
        compose.setContent { PervioTheme { ReportText("## Paper\n\n![Figure 1: the model]($url)\n\nWhy it matters.") } }
        aFigureFillsTheScreenWhenTapped_andTwoTapsZoomIt()
    }

    @Test fun aPictureFromAnywhereButArxivIsLeftAsWords() {
        compose.setContent { PervioTheme { MessageText("![tracker](https://example.com/pixel.png)", Color.White) } }
        compose.onAllNodesWithTag("report-figure").assertCountEquals(0)
        compose.onAllNodesWithText("tracker", substring = true).assertCountEquals(1)
    }
}
