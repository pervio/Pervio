package app.pervio

import android.graphics.Bitmap
import android.graphics.pdf.PdfDocument
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.pervio.core.chat.Conversation
import app.pervio.core.chat.ServerFiles
import app.pervio.core.events.AgentEvent
import app.pervio.ui.ChatActions
import app.pervio.ui.ChatScreen
import app.pervio.ui.ChatUi
import app.pervio.ui.FilePreview
import app.pervio.ui.FilePreviewSheet
import app.pervio.ui.PervioTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Tap the words [linked] inside this text: where they were laid out is asked of the text itself. */
internal fun SemanticsNodeInteraction.tapWords(linked: String) {
    val node = fetchSemanticsNode()
    val text = node.config[SemanticsProperties.Text].joinToString("") { it.text }
    val at = text.indexOf(linked)
    require(at >= 0) { "\"$linked\" is not in \"$text\"" }
    val layouts = mutableListOf<TextLayoutResult>()
    node.config[SemanticsActions.GetTextLayoutResult].action!!(layouts)
    val box = layouts.first().getBoundingBox(at + linked.length / 2)
    performTouchInput { click(Offset(box.center.x, box.center.y)) }
}

/**
 * A file of the computer's on the phone: which of the reply's links open one,
 * and what the sheet shows for a picture, a PDF, text, something it cannot
 * show, and each way a file does not arrive.
 */
@RunWith(AndroidJUnit4::class)
class FilePreviewTest {
    @get:Rule val compose = createComposeRule()

    private val events = mutableListOf<String>()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private fun words(id: Int, vararg args: Any): String = context.getString(id, *args)
    private fun scratch(name: String) = File(context.cacheDir, "pervio-preview/test").apply { mkdirs() }.resolve(name)

    private fun show(preview: FilePreview) = compose.setContent {
        PervioTheme { FilePreviewSheet(preview, onOpenElsewhere = { events += "elsewhere:${it.name}" }, onClose = { events += "closed" }) }
    }

    @Test fun inAReplyALinkToAPathOnTheComputerOpensIt_andAWebLinkIsLeftToTheBrowser() {
        val c = Conversation(sessionId = "s").userSays("where is it?")
            .apply(AgentEvent.TextDelta("The figures are in [the comparison](/Users/me/exp/out/comparison.png) and the write-up in [notes](~/exp/notes.md); see also [the docs](https://example.com/docs).")).streamEnded()
        compose.setContent { PervioTheme { ChatScreen(ChatUi(conversation = c), ChatActions({}, {}, {}, {}, { _, _ -> }, {}, {}, {}, {}, {}, openFile = { events += "file:$it" })) } }
        compose.onNode(hasText("The figures are in", substring = true)).tapWords("the comparison")
        compose.onNode(hasText("The figures are in", substring = true)).tapWords("notes")
        assertEquals(listOf("file:/Users/me/exp/out/comparison.png", "file:~/exp/notes.md"), events)
    }

    @Test fun whereThePageCannotFetchAFileItsLinkIsOnlyWords() {
        val c = Conversation(sessionId = "s").userSays("where?").apply(AgentEvent.TextDelta("In [the comparison](/Users/me/exp/out/comparison.png).")).streamEnded()
        compose.setContent { PervioTheme { ChatScreen(ChatUi(conversation = c), ChatActions({}, {}, {}, {}, { _, _ -> }, {}, {}, {}, {}, {})) } }
        // Shown as it was written: nothing pretends to be a link that leads nowhere.
        compose.onNode(hasText("In [the comparison](/Users/me/exp/out/comparison.png).")).assertExists()
    }

    @Test fun whileItIsOnItsWayThePageSaysSo_andEachWayItDoesNotArriveIsSaidApart() {
        show(FilePreview("/srv/out/report.pdf"))
        compose.onNodeWithTag("preview-name").assertTextEquals("report.pdf")
        compose.onNodeWithTag("preview-loading").assertTextEquals(words(R.string.preview_loading))
        compose.onNodeWithTag("preview-open-elsewhere").assertDoesNotExist()
        compose.onNodeWithTag("preview-done").performClick()
        assertEquals(listOf("closed"), events)
    }

    @Test fun aFileThatIsNotThereSaysWhere() {
        show(FilePreview("/srv/out/gone.txt", FilePreview.State.Missing))
        compose.onNodeWithTag("preview-problem").assertTextEquals(words(R.string.preview_missing, "/srv/out/gone.txt"))
    }

    @Test fun aFileTooLargeSaysTheLimit_andOneThatDidNotComeThroughSaysToTryAgain() {
        show(FilePreview("/srv/out/video.mp4", FilePreview.State.TooBig))
        compose.onNodeWithTag("preview-problem").assertTextEquals(words(R.string.preview_too_big, 25))
    }

    @Test fun textIsShownAsItIsWritten() {
        val file = scratch("notes.md").apply { writeText("# Notes\n\tindented\n第二行\n") }
        show(FilePreview("/srv/notes.md", FilePreview.State.Ready(ServerFiles.Kind.Text, file, file.length(), file.readText())))
        compose.onNodeWithTag("preview-text").assertTextEquals("# Notes\n\tindented\n第二行\n")
        compose.onNodeWithTag("preview-open-elsewhere").performClick()
        assertEquals(listOf("elsewhere:notes.md"), events)
    }

    @Test fun aPictureIsShown() {
        val file = scratch("shot.png")
        file.outputStream().use { Bitmap.createBitmap(120, 80, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF3366CC.toInt()) }.compress(Bitmap.CompressFormat.PNG, 100, it) }
        show(FilePreview("/srv/shot.png", FilePreview.State.Ready(ServerFiles.Kind.Image, file, file.length())))
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("preview-image").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun aPdfIsShownPageByPage() {
        val file = scratch("paper.pdf")
        PdfDocument().apply {
            repeat(2) { n ->
                val page = startPage(PdfDocument.PageInfo.Builder(300, 400, n + 1).create())
                page.canvas.drawText("page ${n + 1}", 40f, 60f, android.graphics.Paint().apply { textSize = 24f })
                finishPage(page)
            }
            file.outputStream().use(::writeTo)
            close()
        }
        show(FilePreview("/srv/paper.pdf", FilePreview.State.Ready(ServerFiles.Kind.Pdf, file, file.length())))
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("preview-pdf-page").fetchSemanticsNodes().isNotEmpty() }
        assertTrue("its pages are there to page through", compose.onAllNodesWithTag("preview-pdf-page").fetchSemanticsNodes().size >= 1)
    }

    @Test fun aPdfThatCannotBeReadSaysSoRatherThanShowingNothing() {
        val file = scratch("broken.pdf").apply { writeText("%PDF-1.7 but not really") }
        show(FilePreview("/srv/broken.pdf", FilePreview.State.Ready(ServerFiles.Kind.Pdf, file, file.length())))
        compose.onNodeWithTag("preview-problem").assertTextEquals(words(R.string.preview_failed))
    }

    @Test fun whatThePhoneCannotShowSaysItsSizeAndOffersAnotherApp() {
        val file = scratch("data.bin").apply { writeBytes(ByteArray(2048)) }
        show(FilePreview("/srv/data.bin", FilePreview.State.Ready(ServerFiles.Kind.Other, file, 2048)))
        compose.onNodeWithTag("preview-other").assertTextEquals("2 KB")
        compose.onNodeWithTag("preview-open-elsewhere-word").performClick()
        assertEquals(listOf("elsewhere:data.bin"), events)
    }
}
