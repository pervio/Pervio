package app.pervio

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.pervio.core.chat.RemoteRead
import app.pervio.core.chat.ServerFs
import app.pervio.core.sessions.ProjectInfo
import app.pervio.core.sessions.SessionSummary
import app.pervio.data.ServerProfile
import app.pervio.ui.ChatActions
import app.pervio.ui.ChatScreen
import app.pervio.ui.ChatUi
import app.pervio.ui.ContextSource
import app.pervio.ui.LinkQuestion
import app.pervio.ui.PervioTheme
import app.pervio.ui.TransferStage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Picking on another of the person's computers, as the page shows it: the row
 * that says whose files or conversations are listed, what changes when it is
 * another computer's, what the strip says while a pick is on its way, and the
 * question asked about a link. The reading itself is held in RemoteReadTest;
 * a real pick, carried between two logins, in SandboxSmokeTest.
 */
@RunWith(AndroidJUnit4::class)
class RemoteSourceTest {
    @get:Rule val compose = createComposeRule()

    private val events = mutableListOf<String>()
    private fun words(id: Int, vararg args: Any): String = InstrumentationRegistry.getInstrumentation().targetContext.getString(id, *args)
    private val now = System.currentTimeMillis() / 1000

    private val mini = ServerProfile(id = "p1", name = "mini", host = "mini.local", username = "me", projectDir = "~", pinnedHostKey = "ssh-ed25519 AAAA")
    private val studio = ServerProfile(id = "p2", name = "studio", host = "10.0.0.7", username = "dev", projectDir = "~/code", pinnedHostKey = "ssh-ed25519 BBBB")
    private val twin = ServerProfile(id = "p3", name = "mini", host = "mini.vpn", username = "me", projectDir = "~", pinnedHostKey = "ssh-ed25519 AAAA")

    private fun source(tag: String) = ContextSource(
        projects = { events += "$tag projects"; listOf(ProjectInfo("/srv/$tag/app", 2, now - 60)) },
        sessions = { dir -> listOf(SessionSummary("s-$tag", preview = "said on $tag", modified = now - 120)) },
        docs = { emptyList() }, search = { emptyList() })

    private var ui by mutableStateOf(ChatUi())
    private fun show(first: ChatUi, withOthers: Boolean = true) {
        ui = first
        compose.setContent {
            PervioTheme {
                ChatScreen(ui, on = ChatActions(back = {}, draft = {}, send = {}, stop = {}, answer = { _, _ -> }, runMode = {}, permissionMode = {}, agent = {}, reconnect = {}, dismissNotice = {},
                    context = source("here"), contextFrom = if (withOthers) ({ p -> events += "source ${p.id}"; source(p.name) }) else null,
                    attachContext = { path, s -> events += "here $path ${s.id}" }, attachMany = { path, ss, docs -> events += "here $path ${ss.map { it.id }} $docs" },
                    attachFrom = { p, path, ss, notes, files -> events += "from ${p.id} path=$path sessions=${ss.map { it.id }} notes=$notes files=$files" },
                    browse = { events += "browse $it"; ui = ui.copy(files = ServerFs.Listing("/home/me", listOf(ServerFs.Entry("a.txt", isDir = false, size = 10)), 1), filesFrom = null) },
                    browseFrom = { p, path -> events += "browse ${p.id} $path" }, closeFiles = { events += "close"; ui = ui.copy(files = null, filesFrom = null) },
                    takeServerFile = { events += "take $it" }, attachDirectory = { events += "handoff $it" },
                    answerLink = { events += "link $it"; ui = ui.copy(linkQuestion = null) }, doneWithSource = { events += "done" }, cancelUpload = { events += "stop" }))
            }
        }
    }

    @Test fun theContextPageListsThisComputer_orAnotherOneWhosePicksAreCarriedHere() {
        show(ChatUi(here = mini, others = listOf(studio), projectDir = "/srv/here/app"))
        compose.onNodeWithTag("chat-plus").performClick()
        compose.onNodeWithTag("attach-context").performClick()
        // This conversation's own computer first, with nothing said about carrying.
        compose.onNodeWithTag("source-switcher").assert(hasText("mini"))
        compose.onAllNodesWithTag("source-note").assertCountEquals(0)
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("context-project").fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasTestTag("context-project") and hasText("/srv/here/app")).assertExists()
        compose.onNode(hasText(words(R.string.context_projects_footer))).assertExists()
        // The other computer: its own list, the line saying how a pick gets here, and none of the lines that only hold for a pick made here.
        compose.onNodeWithTag("source-switcher").performClick()
        compose.onNodeWithTag("source-here").assert(hasText(words(R.string.source_here, "mini")))
        compose.onNodeWithTag("source-other").assert(hasText("studio")).performClick()
        compose.waitUntil(5_000) { compose.onAllNodes(hasTestTag("context-project") and hasText("/srv/studio/app")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("source-switcher").assert(hasText("studio"))
        compose.onNodeWithTag("source-note").assertTextEquals(words(R.string.remote_context_note, "mini"))
        compose.onAllNodes(hasText(words(R.string.context_projects_footer))).assertCountEquals(0)
        compose.onAllNodes(hasTestTag("context-project") and hasText("/srv/here/app")).assertCountEquals(0)
        assertTrue(events.containsAll(listOf("here projects", "source p2", "studio projects")))
        // A conversation ticked there is brought from there.
        compose.onNode(hasTestTag("context-project") and hasText("/srv/studio/app")).performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("context-row").fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(hasText(words(R.string.context_session_footer))).assertCountEquals(0)
        compose.onNode(hasTestTag("context-row") and hasText("said on studio")).performClick()
        compose.onNodeWithTag("context-attach").performClick()
        assertEquals("from p2 path=/srv/studio/app sessions=[s-studio] notes=[] files=[]", events.last())
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("context-sheet").fetchSemanticsNodes().isEmpty() }
    }

    @Test fun withOneComputerSavedThereIsNoRowAboutWhose_andTwoOfOneNameAreToldApartByAddress() {
        show(ChatUi(here = mini, others = emptyList()))
        compose.onNodeWithTag("chat-plus").performClick()
        compose.onNodeWithTag("attach-context").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("context-project").fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithTag("source-switcher").assertCountEquals(0)
    }

    @Test fun twoComputersOfOneNameAreToldApartByTheirAddress() {
        show(ChatUi(here = mini, others = listOf(twin, studio)))
        compose.onNodeWithTag("chat-plus").performClick()
        compose.onNodeWithTag("attach-context").performClick()
        compose.onNodeWithTag("source-switcher").assert(hasText("mini · mini.local")).performClick()
        compose.onNodeWithTag("source-here").assert(hasText(words(R.string.source_here, "mini · mini.local")))
        compose.onNode(hasTestTag("source-other") and hasText("mini · mini.vpn")).assertExists()
        compose.onNode(hasTestTag("source-other") and hasText("studio")).assertExists()
    }

    @Test fun anotherComputersFilesAreBroughtOneAtATime_notHandedOverAsAFolder_andOneTooLargeSaysSo() {
        val listing = ServerFs.Listing("/home/user/code", listOf(ServerFs.Entry("docs", isDir = true), ServerFs.Entry("notes.md", isDir = false, size = 2100),
            ServerFs.Entry("video.mov", isDir = false, size = RemoteRead.FILE_CAP + 1L)), total = 3)
        show(ChatUi(here = mini, others = listOf(studio), files = listing, filesFrom = "p2"))
        compose.onNodeWithTag("source-switcher").assert(hasText("studio"))
        compose.onNodeWithTag("source-note").assertTextEquals(words(R.string.remote_files_note, "mini"))
        // A folder on that computer cannot be handed to this conversation.
        compose.onAllNodesWithTag("files-handoff").assertCountEquals(0)
        // …and the line about what a tap attaches on THIS computer (its text, up to 60 KB) is not said of files that come whole.
        compose.onAllNodes(hasText(words(R.string.fs_footer))).assertCountEquals(0)
        // Over the limit: said on the row, and not to be tapped.
        compose.onNode(hasTestTag("files-file") and hasText("video.mov")).assert(hasText(words(R.string.remote_over_cap))).assertIsNotEnabled().performClick()
        assertTrue(events.isEmpty())
        compose.onNode(hasTestTag("files-dir") and hasText("docs")).performClick()
        compose.onNode(hasTestTag("files-file") and hasText("notes.md")).performClick()
        assertEquals(listOf("browse p2 /home/user/code/docs", "from p2 path= sessions=[] notes=[] files=[/home/user/code/notes.md]"), events)
        // Back to this conversation's own computer: its files, with the folder key again.
        compose.onNodeWithTag("source-switcher").performClick()
        compose.onNodeWithTag("source-here").performClick()
        assertEquals(listOf("close", "browse null"), events.takeLast(2))
        compose.onNodeWithTag("files-handoff").assertExists()
        compose.onAllNodesWithTag("source-note").assertCountEquals(0)
        compose.onNode(hasText(words(R.string.fs_footer))).assertExists()
        compose.onNode(hasTestTag("files-file") and hasText("a.txt")).performClick()
        assertEquals("take /home/me/a.txt", events.last())
    }

    @Test fun theStripSaysWhichLegAPickIsOn_andTheLinkQuestionHasTwoAnswers() {
        show(ChatUi(here = mini, others = listOf(studio), uploading = 0f, transfer = TransferStage.Connecting("studio")))
        fun stage() = compose.onNodeWithTag("attachment-stage", useUnmergedTree = true)
        stage().assertTextEquals(words(R.string.transfer_connecting, "studio"))
        compose.runOnUiThread { ui = ui.copy(transfer = TransferStage.Asking("studio")) }
        stage().assertTextEquals(words(R.string.transfer_asking, "studio"))
        compose.runOnUiThread { ui = ui.copy(transfer = TransferStage.Reading("studio"), uploading = 0.42f) }
        stage().assertTextEquals(words(R.string.transfer_reading, "studio", 42))
        compose.runOnUiThread { ui = ui.copy(transfer = TransferStage.Delivering("mini"), uploading = 0.07f) }
        stage().assertTextEquals(words(R.string.transfer_delivering, "mini", 7))
        // Anything else that travels says what it always said.
        compose.runOnUiThread { ui = ui.copy(transfer = null, uploading = 0.5f) }
        stage().assertTextEquals(words(R.string.attach_uploading, 50))
        compose.onNodeWithTag("attachment-stop").performClick()
        assertEquals(listOf("stop"), events)
        // A picked name that is a link out of its folder: where it leads, and the two answers.
        compose.runOnUiThread { ui = ui.copy(linkQuestion = LinkQuestion("notes.txt", "/Users/someone/.ssh/id_ed25519", "studio")) }
        compose.onNodeWithTag("link-title").assertTextEquals(words(R.string.remote_link_title, "notes.txt"))
        compose.onNodeWithTag("link-body").assertTextEquals(words(R.string.remote_link_body, "/Users/someone/.ssh/id_ed25519", "studio"))
        compose.onNodeWithTag("link-skip").performClick()
        compose.onAllNodesWithTag("link-title").assertCountEquals(0)
        compose.runOnUiThread { ui = ui.copy(linkQuestion = LinkQuestion("notes.txt", "/Users/someone/.ssh/id_ed25519", "studio")) }
        compose.onNodeWithTag("link-bring").performClick()
        assertEquals(listOf("stop", "link false", "link true"), events)
    }
}
