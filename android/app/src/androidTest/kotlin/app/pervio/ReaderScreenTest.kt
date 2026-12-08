package app.pervio

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.pervio.core.workflow.ArchiveFile
import app.pervio.core.workflow.ArchivePublication
import app.pervio.core.workflow.WorkflowAction
import app.pervio.core.workflow.WorkflowDisplay
import app.pervio.ui.PervioTheme
import app.pervio.ui.PublicationCard
import app.pervio.ui.PublicationItem
import app.pervio.ui.ReaderActions
import app.pervio.ui.ReaderScreen
import app.pervio.ui.ReaderUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate

/** A publication: its card on the home page, and its reader turning through dated issues. The real reads are in SandboxSmokeTest. */
@RunWith(AndroidJUnit4::class)
class ReaderScreenTest {
    @get:Rule val compose = createComposeRule()

    private val events = mutableListOf<String>()
    private fun words(id: Int, vararg args: Any): String = InstrumentationRegistry.getInstrumentation().targetContext.getString(id, *args)
    private val today = LocalDate.now().toString()
    private val now = System.currentTimeMillis() / 1000

    private val digest = ArchivePublication("论文晨报", "~/.pervio/papers/archive", WorkflowDisplay(collapseSections = listOf("扫过")),
        listOf(WorkflowAction("https://arxiv\\.org/abs/(\\d{4}\\.\\d{4,5})", listOf("👍", "👎"), "pervio-feedback --id {1} --verdict {choice}")),
        listOf(ArchiveFile("2026-08-06.md", 3), ArchiveFile("2026-08-05.md", 2), ArchiveFile("2026-08-04.md", 1)), scheduleId = "s1", scheduleEnabled = true, lastStatus = "done")
    private val issue = "# 论文晨报 · 2026-08-06\n\n> 今日一句：减法\n\n## 必读\n\n### [A paper](https://arxiv.org/abs/2608.04962)\n\nWhy.\n\n## 扫过\n\n- [one](https://arxiv.org/abs/2608.04828)\n- [two](https://arxiv.org/abs/2608.04761)"

    private var ui by mutableStateOf(ReaderUi())
    private fun show(first: ReaderUi) {
        ui = first
        compose.setContent {
            PervioTheme {
                ReaderScreen(ui, ReaderActions(back = { events += "back" }, older = { events += "older" }, newer = { events += "newer" }, action = { events += "action:$it" },
                    dismissActionError = { events += "dismiss" }, desktop = { events += "desktop" }, closeDesktop = { events += "close-desktop" }, discuss = { events += "discuss" }))
            }
        }
    }

    @Test fun theNewestIssueIsInView_andTheBarTurnsToTheOnesBefore() {
        show(ReaderUi(digest, index = 0, content = issue))
        compose.onNodeWithTag("page-title").assertTextEquals("论文晨报")
        compose.onNodeWithTag("reader-date").assertTextEquals("2026-08-06")
        // On the newest there is nothing newer to turn to.
        compose.onNodeWithTag("reader-newer").assertIsNotEnabled()
        compose.onNodeWithTag("reader-older").assertIsEnabled().performClick()
        compose.runOnUiThread { ui = ui.copy(index = 2, content = "# 2026-08-04\n\nthe oldest") }
        compose.onNodeWithTag("reader-date").assertTextEquals("2026-08-04")
        compose.onNodeWithTag("reader-older").assertIsNotEnabled()
        compose.onNodeWithTag("reader-newer").performClick()
        // A sideways flick turns the page too: to the right goes back in time, to the left comes forward.
        compose.runOnUiThread { ui = ui.copy(index = 1, content = "# middle") }
        compose.onNodeWithTag("reader-issue").performTouchInput { swipeRight() }
        compose.onNodeWithTag("reader-issue").performTouchInput { swipeLeft() }
        assertEquals(listOf("older", "newer", "older", "newer"), events)
    }

    @Test fun anIssueIsReadAsAResultIs_foldedWhereTheSpecSays_withItsButtons() {
        show(ReaderUi(digest, content = issue))
        compose.onNode(hasTestTag("report-heading") and hasText("论文晨报 · 2026-08-06"), useUnmergedTree = true).assertIsDisplayed()
        compose.onNode(hasText(words(R.string.report_expand_entries, 2)) and hasAnyAncestor(hasTestTag("report-fold")), useUnmergedTree = true).assertExists()
        compose.onAllNodesWithTag("report-action").assertCountEquals(1)
        compose.onNodeWithTag("report-fold").performScrollTo().performClick()
        compose.onAllNodesWithTag("report-action").assertCountEquals(3)
        compose.onAllNodesWithTag("report-action")[0].performScrollTo().performClick()
        compose.onAllNodesWithTag("report-action-choice")[0].performClick()
        assertEquals(listOf("action:pervio-feedback --id '2608.04962' --verdict '👍'"), events)
        compose.runOnUiThread { ui = ui.copy(toast = "2608.04962 👍") }
        compose.onNodeWithTag("action-toast").assertTextEquals("2608.04962 👍")
    }

    @Test fun whatCouldNotBeReadIsSaid_andAPublicationWithNothingPrintedSaysSo() {
        show(ReaderUi(digest, loading = true))
        compose.onNodeWithTag("reader-loading").assertIsDisplayed()
        compose.runOnUiThread { ui = ReaderUi(digest, error = "cat: /Users/me/.pervio/papers/archive/2026-08-06.md: No such file or directory") }
        compose.onNodeWithTag("reader-error").assertTextEquals("cat: /Users/me/.pervio/papers/archive/2026-08-06.md: No such file or directory")
        compose.runOnUiThread { ui = ReaderUi(digest.copy(files = emptyList())) }
        compose.onNodeWithTag("reader-empty").assertTextEquals("No issues yet.")
        compose.onNodeWithTag("reader-date").assertTextEquals("—")
        // With no issue in view there is nothing to show on the computer or to talk about.
        compose.onNodeWithTag("reader-desktop").assertIsNotEnabled()
        compose.onNodeWithTag("reader-discuss").assertIsNotEnabled()
    }

    @Test fun theIssueCanBeShownOnTheComputer_andTheAddressIsThereToRead() {
        show(ReaderUi(digest, content = issue))
        compose.onNodeWithTag("reader-desktop").performClick()
        compose.onNodeWithTag("reader-discuss").performClick()
        assertEquals(listOf("desktop", "discuss"), events)
        compose.runOnUiThread { ui = ui.copy(desktopUrl = "http://127.0.0.1:8431/2026-08-06") }
        compose.onNodeWithTag("desktop-url").assertTextEquals("http://127.0.0.1:8431/2026-08-06")
        compose.onNodeWithTag("desktop-copy").assert(hasText(words(R.string.pub_copy_address))).performClick()
        compose.onNodeWithTag("desktop-copy").assert(hasText(words(R.string.pub_copied)))
        val clip = InstrumentationRegistry.getInstrumentation().targetContext.getSystemService(android.content.ClipboardManager::class.java)
        compose.runOnUiThread { assertEquals("http://127.0.0.1:8431/2026-08-06", clip.primaryClip?.getItemAt(0)?.text?.toString()) }
        compose.onNodeWithTag("desktop-done").performClick()
        assertEquals("close-desktop", events.last())
    }

    // ---- the card

    @Test fun aCardSaysWhatIsNew_andOffersToPrintAgainWhatDidNotPrint() {
        val fresh = PublicationItem(digest.copy(files = listOf(ArchiveFile("$today.md", now))), "用减法把成功率从 73% 拉到 87%")
        val missed = PublicationItem(ArchivePublication("GitHub 热点", "~/g", files = listOf(ArchiveFile("2026-08-05.md", 1)), scheduleId = "s2", scheduleEnabled = true, lastStatus = "failed",
            lastError = "step fetch failed: rate limited", lastFiredAt = now), "昨天的一句")
        val plain = PublicationItem(ArchivePublication("", "~/p", files = listOf(ArchiveFile("2026-08-01.md", 1))), "")
        var printing by mutableStateOf(false)
        compose.setContent {
            PervioTheme {
                Column {
                    PublicationCard(fresh, reprinting = false, onOpen = { events += "open:fresh" }, onReprint = { events += "reprint:fresh" })
                    PublicationCard(missed, reprinting = printing, onOpen = { events += "open:missed" }, onReprint = { events += "reprint:missed" })
                    PublicationCard(plain, reprinting = false, onOpen = { events += "open:plain" }, onReprint = {})
                }
            }
        }
        val cards = compose.onAllNodesWithTag("publication-card")
        cards.assertCountEquals(3)
        // Today's issue is in: NEW, its date, one line of it.
        compose.onAllNodesWithTag("publication-new", useUnmergedTree = true).assertCountEquals(1)
        compose.onAllNodesWithTag("publication-date", useUnmergedTree = true)[0].assertTextEquals(today)
        compose.onAllNodesWithTag("publication-preview", useUnmergedTree = true)[0].assertTextEquals("用减法把成功率从 73% 拉到 87%")
        // Today's run failed: said, with why, and a key of its own that does not open the reader.
        compose.onNodeWithTag("publication-missed", useUnmergedTree = true).assertTextEquals(words(R.string.pub_missed_issue))
        compose.onNode(hasText("step fetch failed: rate limited"), useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("publication-reprint").performClick()
        assertEquals(listOf("reprint:missed"), events)
        compose.runOnUiThread { printing = true }
        compose.onAllNodesWithTag("publication-reprint").assertCountEquals(0)
        compose.onNode(hasText(words(R.string.pub_reprinting)) and hasAnyAncestor(hasTestTag("publication-reprinting")), useUnmergedTree = true).assertExists()
        // A publication with no name is called what it is; the card itself opens the reader.
        compose.onNode(hasText(words(R.string.wf_publication_badge)) and hasAnyAncestor(hasTestTag("publication-card")), useUnmergedTree = true).assertExists()
        cards[2].performClick(); cards[0].performClick()
        assertTrue(events.takeLast(2) == listOf("open:plain", "open:fresh"))
    }
}
