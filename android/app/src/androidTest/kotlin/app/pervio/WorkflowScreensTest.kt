package app.pervio

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.pervio.core.sessions.AgentBackend
import app.pervio.core.workflow.WorkflowAction
import app.pervio.core.workflow.WorkflowDisplay
import app.pervio.core.workflow.WorkflowGitState
import app.pervio.core.workflow.WorkflowLedger
import app.pervio.core.workflow.WorkflowSchedule
import app.pervio.core.workflow.WorkflowSpec
import app.pervio.core.workflow.WorkflowStepState
import app.pervio.core.workflow.WorkflowSummary
import app.pervio.ui.MonitorActions
import app.pervio.ui.MonitorUi
import app.pervio.ui.PervioTheme
import app.pervio.ui.ReportText
import app.pervio.ui.WorkflowMonitorScreen
import app.pervio.ui.WorkflowsActions
import app.pervio.ui.WorkflowsScreen
import app.pervio.ui.WorkflowsUi
import app.pervio.ui.scheduleSubtitle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A computer's workflows as pages: the list with its schedules, one run while
 * it goes and once it is over, a step, and a report with its folds and its
 * buttons. The states are handed in; the real runs are in WorkflowsTest and
 * SandboxSmokeTest, and where a report's buttons sit is held in ReportContractTest.
 */
@RunWith(AndroidJUnit4::class)
class WorkflowScreensTest {
    @get:Rule val compose = createComposeRule()

    private val events = mutableListOf<String>()
    private fun words(id: Int, vararg args: Any): String = InstrumentationRegistry.getInstrumentation().targetContext.getString(id, *args)
    private val now = System.currentTimeMillis() / 1000

    // ---- the list

    private val brief = WorkflowSchedule("s1", "每日晨报", "06:30", enabled = true, nextDue = now + 3 * 3600, lastFiredAt = now - 21 * 3600, lastWfId = "wf-9", lastStatus = "done", tz = "+0000")
    private val nightly = WorkflowSchedule("s2", "", "23:00", enabled = false, lastStatus = "failed", lastError = "step build failed: exit 2")
    private val runs = listOf(WorkflowSummary("wf-1", "release notes", "running", now - 60), WorkflowSummary("wf-9", "每日晨报", "done", now - 21 * 3600, scheduleId = "s1"),
        WorkflowSummary("wf-3", "", "failed", now - 2 * 86400))

    private var listUi by mutableStateOf(WorkflowsUi())
    private fun showList(ui: WorkflowsUi) {
        listUi = ui
        compose.setContent {
            PervioTheme {
                WorkflowsScreen(listUi, WorkflowsActions(back = { events += "back" }, newWorkflow = { events += "new" }, market = { events += "market" },
                    open = { events += "open:${it.wfId}" }, openRun = { id, name -> events += "run:$id:$name" }, runAgain = { events += "again:$it" }, copySpec = { events += "copy:$it" },
                    delete = { events += "delete:$it" }, runNow = { events += "now:${it.id}" }, setEnabled = { id, on -> events += "enabled:$id:$on" },
                    setTime = { id, t -> events += "time:$id:$t" }, removeSchedule = { events += "remove:$it" }, retry = { events += "retry" }))
            }
        }
    }

    @Test fun theListShowsWhatTheComputerFiresByItself_andTheRunsSoFar() {
        showList(WorkflowsUi("mini", runs, listOf(brief, nightly), publishing = setOf("s1")))
        // A schedule: its name, when it runs and how the last one went, and — for the one that prints a home card — the word that says so.
        compose.onAllNodesWithTag("schedule-row").assertCountEquals(2)
        compose.onAllNodesWithTag("schedule-open")[0].assert(hasText("每日晨报")).assert(hasText(scheduleSubtitle(brief)))
        compose.onAllNodesWithTag("publication-chip", useUnmergedTree = true).assertCountEquals(1)
        assertTrue(scheduleSubtitle(brief), scheduleSubtitle(brief).startsWith("Daily 06:30 · next ") && scheduleSubtitle(brief).contains(" · last ✓ "))
        assertEquals("Daily 23:00 · paused · last ✗ failed", scheduleSubtitle(nightly))
        compose.onAllNodesWithTag("schedule-open")[1].assert(hasText("Scheduled workflow")).assert(hasText("step build failed: exit 2"))
        compose.onAllNodesWithTag("schedule-enabled")[0].assertIsOn()
        compose.onAllNodesWithTag("schedule-enabled")[1].assertIsOff()
        // The runs, newest first as the computer lists them; one a schedule fired is marked.
        compose.onAllNodesWithTag("workflow-row").assertCountEquals(3)
        compose.onAllNodesWithTag("workflow-row")[0].assert(hasText("release notes")).assert(hasText("RUNNING"))
        compose.onAllNodesWithTag("workflow-row")[2].assert(hasText("Untitled workflow")).assert(hasText("FAILED"))
        compose.onAllNodesWithTag("workflow-row")[1].performClick()
        // A schedule's name opens its latest run; its keys are keys.
        compose.onAllNodesWithTag("schedule-open")[0].performClick()
        compose.onAllNodesWithTag("schedule-run-now")[1].performClick()
        compose.onAllNodesWithTag("schedule-enabled")[0].performClick()
        compose.onNodeWithTag("workflows-new").performClick()
        compose.onNodeWithTag("workflows-market").performClick()
        assertEquals(listOf("open:wf-9", "run:wf-9:每日晨报", "now:s2", "enabled:s1:false", "new", "market"), events)
    }

    @Test fun everyDeleteIsAskedAboutFirst_inWordsThatSayWhatEnds() {
        showList(WorkflowsUi("mini", runs, listOf(brief, nightly), publishing = setOf("s1")))
        // A schedule that prints a home card: deleting it ends the card too, and the question says so.
        compose.onAllNodesWithTag("schedule-delete")[0].assert(hasText(words(R.string.wf_delete_subscription_confirm))).performClick()
        compose.onNodeWithTag("workflows-delete-prompt").assertTextEquals(words(R.string.wf_delete_subscription_title))
        assertTrue("nothing is deleted before the answer", events.isEmpty())
        compose.onNodeWithTag("workflows-delete-cancel").performClick()
        assertTrue(events.isEmpty())
        compose.onAllNodesWithTag("schedule-delete")[0].performClick()
        compose.onNodeWithTag("workflows-delete-confirm").assert(hasText(words(R.string.wf_delete_subscription_confirm))).performClick()
        // One that only runs: a plainer question.
        compose.onAllNodesWithTag("schedule-delete")[1].assert(hasText(words(R.string.wf_delete_schedule_confirm))).performClick()
        compose.onNodeWithTag("workflows-delete-prompt").assertTextEquals(words(R.string.wf_delete_schedule_title))
        compose.onNodeWithTag("workflows-delete-confirm").performClick()
        // A run: held down, it offers to be run again, copied, deleted — and deleting says it cannot be undone.
        compose.onAllNodesWithTag("workflow-row")[2].performTouchInput { longClick() }
        compose.onNodeWithTag("workflow-run-again").assertIsDisplayed()
        compose.onNodeWithTag("workflow-copy-spec").performClick()
        compose.onAllNodesWithTag("workflow-row")[2].performTouchInput { longClick() }
        compose.onNodeWithTag("workflow-delete").performClick()
        compose.onNodeWithTag("workflows-delete-prompt").assertTextEquals(words(R.string.wf_delete_run_title))
        compose.onNodeWithTag("workflows-delete-confirm").assert(hasText(words(R.string.wf_delete_run_confirm))).performClick()
        assertEquals(listOf("remove:s1", "remove:s2", "copy:wf-3", "delete:wf-3"), events)
    }

    @Test fun aSchedulesTimeIsChangedOnASheetThatSaysWhoseClockItIs() {
        showList(WorkflowsUi("mini", emptyList(), listOf(brief.copy(tz = "+0800"))))
        compose.onNodeWithTag("schedule-change-time").assert(hasText(words(R.string.wf_change_time))).performClick()
        compose.onNodeWithTag("schedule-time-sheet").assertIsDisplayed()
        compose.onNodeWithTag("schedule-time-note").assertTextEquals(words(R.string.wf_change_time_note, words(R.string.wf_change_time_zone, "+0800")))
        // The sheet comes up with the keyboard for its hour; a tap aimed while they are still moving can miss (it did, one run in five).
        androidx.test.espresso.Espresso.closeSoftKeyboard(); compose.waitForIdle()
        compose.onNodeWithTag("schedule-time-save").performClick()
        // Saved as it stood: the computer's own spelling, two digits and two digits.
        assertEquals(listOf("time:s1:06:30"), events)
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("schedule-time-sheet").fetchSemanticsNodes().isEmpty() }
    }

    @Test fun anEmptyListSaysSo_aComputerThatCannotBeReachedOffersToTryAgain_andWhatDidNotHappenIsSaid() {
        showList(WorkflowsUi("mini", emptyList()))
        compose.onNodeWithTag("workflows-empty").assertTextEquals("No workflows yet.")
        compose.onAllNodesWithTag("schedule-row").assertCountEquals(0)
        compose.runOnUiThread { listUi = WorkflowsUi("mini", emptyList(), unreachable = true) }
        compose.onNodeWithTag("workflows-unreachable").performClick()
        assertEquals(listOf("retry"), events)
        compose.runOnUiThread { listUi = WorkflowsUi("mini", runs, error = "Couldn't delete the workflow.") }
        compose.onNodeWithTag("workflows-error").assertTextEquals("Couldn't delete the workflow.")
        compose.onAllNodesWithTag("workflow-row").assertCountEquals(3)
    }

    // ---- one run

    private fun step(id: String, status: String, output: String = "", error: String = "", deps: List<String> = emptyList(), inputs: List<String> = deps, command: Boolean = false,
                     backend: AgentBackend = AgentBackend.Claude, fan: Triple<Int, Int, Int>? = null) =
        WorkflowStepState(id, backend, status, output, error, dependsOn = deps, inputs = inputs, fanoutOk = fan?.first, fanoutFail = fan?.second, fanoutTotal = fan?.third, isCommand = command)

    private var runUi by mutableStateOf(MonitorUi())
    private fun showRun(ui: MonitorUi, offerAgain: Boolean = true) {
        runUi = ui
        compose.setContent {
            PervioTheme {
                WorkflowMonitorScreen(runUi, MonitorActions(back = { events += "back" }, discuss = { events += "discuss" }, runAgain = if (offerAgain) ({ events += "again" }) else null,
                    action = { events += "action:$it" }, dismissActionError = { events += "dismiss" }))
            }
        }
    }

    @Test fun whileItRunsThePageIsProgress_theDiagramTheListAStep() {
        val ledger = WorkflowLedger("wf-1", "digest", "/w", "running", now, listOf(step("fetch", "done", "12 papers", command = true),
            step("read", "running", deps = listOf("fetch"), backend = AgentBackend.Codex, fan = Triple(3, 1, 12)), step("write", "pending", deps = listOf("read"))))
        showRun(MonitorUi("digest", "wf-1", ledger, MonitorUi.Status.Running))
        compose.onNodeWithTag("page-title").assertTextEquals("digest")
        compose.onNodeWithTag("monitor-progress").assertTextEquals("1/3 done")
        compose.onNodeWithTag("monitor-status").assertTextEquals("Running…")
        compose.onNodeWithTag("monitor-id").assertTextEquals("wf-1")
        compose.onNodeWithTag("monitor-busy").assertIsDisplayed()
        // The diagram first: every step a card.
        compose.onNodeWithTag("monitor-tab-diagram").assertIsSelected()
        compose.onAllNodesWithTag("graph-node").assertCountEquals(3)
        compose.onAllNodesWithTag("graph-node")[1].assert(hasText("read")).assert(hasText("RUNNING"))
        // The list: each step's state in a line, and how far a fanned-out step has got.
        compose.onNodeWithTag("monitor-tab-list").performClick()
        compose.onAllNodesWithTag("step-row").assertCountEquals(3)
        compose.onAllNodesWithTag("step-row")[0].assert(hasText("12 papers")).assert(hasText("DONE"))
        compose.onAllNodesWithTag("step-row")[1].assert(hasText("Working…")).assert(hasText("4/12"))
        compose.onAllNodesWithTag("step-row")[2].assert(hasText("Waiting…")).assert(hasText("PENDING"))
        // A step opens: a shell step's output is shown as it came, not read as Markdown.
        compose.onAllNodesWithTag("step-row")[0].performClick()
        compose.onNodeWithTag("step-page").assertIsDisplayed()
        compose.onNodeWithTag("step-raw").assertTextEquals("12 papers")
        compose.onNode(hasText("Shell")).assertIsDisplayed()
        compose.onNodeWithTag("step-back").performClick()
        compose.onNodeWithTag("monitor-page").assertIsDisplayed()
        // One still waiting says what it waits for.
        compose.onAllNodesWithTag("step-row")[2].performClick()
        compose.onNodeWithTag("step-empty").assertTextEquals("Waiting for its dependencies to finish.")
        compose.onNodeWithTag("step-back").performClick()
        compose.onNodeWithTag("monitor-discuss").performClick()
        compose.onNodeWithTag("monitor-run-again").performClick()
        assertEquals(listOf("discuss", "again"), events)
    }

    @Test fun onceItIsOverThePageIsItsResult_theStepNobodyTookFrom_withItsFoldsAndButtons() {
        val report = "# Digest\n\n## 必读\n\n### [A paper](https://arxiv.org/abs/2608.04962)\n\nWhy it matters.\n\n## 扫过\n\n- [one](https://arxiv.org/abs/2608.04828)\n- [two](https://arxiv.org/abs/2608.04761)"
        val ledger = WorkflowLedger("wf-2", "digest", "/w", "done", now, listOf(step("fetch", "done", "raw", command = true), step("digest", "done", report, deps = listOf("fetch")),
            step("commit", "done", "", deps = listOf("digest"), inputs = emptyList(), command = true)))
        val spec = WorkflowSpec("digest", display = WorkflowDisplay(collapseSections = listOf("扫过")),
            actions = listOf(WorkflowAction("https://arxiv\\.org/abs/(\\d{4}\\.\\d{4,5})", listOf("👍", "👎"), "pervio-feedback --id {1} --verdict {choice}")))
        showRun(MonitorUi("digest", "wf-2", ledger, MonitorUi.Status.Done, finished = true, spec = spec))
        // Read, not watched: the result is what it opens on, and it is the digest — not the tidy-up step that ran after it.
        compose.onNodeWithTag("monitor-tab-result").assertIsSelected()
        compose.onAllNodesWithTag("result-step").assertCountEquals(1)
        compose.onNodeWithTag("result-step").assertTextEquals("digest")
        compose.onAllNodesWithTag("monitor-busy").assertCountEquals(0)
        compose.onAllNodesWithTag("monitor-status").assertCountEquals(0)
        compose.onNode(hasTestTag("report-heading") and hasText("A paper"), useUnmergedTree = true).assertIsDisplayed()
        // The section the spec names is folded behind one line that counts it; what is folded keeps its buttons.
        compose.onAllNodesWithTag("report-item", useUnmergedTree = true).assertCountEquals(0)
        compose.onNode(hasText(words(R.string.report_expand_entries, 2)) and hasAnyAncestor(hasTestTag("report-fold")), useUnmergedTree = true).performScrollTo()
        compose.onNodeWithTag("report-fold").performClick()
        compose.onAllNodesWithTag("report-item", useUnmergedTree = true).assertCountEquals(2)
        compose.onAllNodesWithTag("report-action").assertCountEquals(3)
        // A button's word becomes a command in which the paper and the word are each one quoted thing.
        compose.onAllNodesWithTag("report-action")[2].performScrollTo().performClick()
        compose.onAllNodesWithTag("report-action-choice").assertCountEquals(2)
        compose.onAllNodesWithTag("report-action-choice")[1].performClick()
        assertEquals(listOf("action:pervio-feedback --id '2608.04761' --verdict '👎'"), events)
        // What the command said is shown for a moment; what went wrong, until it is read.
        compose.runOnUiThread { runUi = runUi.copy(toast = "2608.04761 👎") }
        compose.onNodeWithTag("action-toast").assertTextEquals("2608.04761 👎")
        compose.runOnUiThread { runUi = runUi.copy(toast = null, actionError = "no such paper (exit 3)") }
        compose.onNodeWithTag("action-error").assertTextEquals("no such paper (exit 3)")
        compose.onNodeWithTag("action-error-ok").performClick()
        assertEquals("dismiss", events.last())
    }

    @Test fun aRunThatFailedSaysWhatFailedFirst_andWhereItsResultsWereLeft() {
        val ledger = WorkflowLedger("wf-3", "build", "/w", "failed", now, listOf(step("plan", "done", "two parts"), step("a", "failed", error = "tests failed: 3 of 40", deps = listOf("plan")),
            step("ship", "skipped", deps = listOf("a"))), git = WorkflowGitState("pervio/wf-3", merged = false, note = ""))
        showRun(MonitorUi("build", "wf-3", ledger, MonitorUi.Status.Failed, finished = true), offerAgain = false)
        compose.onNode(hasText("a failed") and hasAnyAncestor(hasTestTag("monitor-failed-step"))).assertIsDisplayed()
        compose.onNode(hasText("tests failed: 3 of 40") and hasAnyAncestor(hasTestTag("monitor-failed-step"))).assertIsDisplayed()
        // Its parallel steps worked on a branch of their own and were not brought back: the page says where the work is.
        compose.onNode(hasText("Results on branch pervio/wf-3") and hasAnyAncestor(hasTestTag("monitor-git"))).assertIsDisplayed()
        compose.onAllNodesWithTag("monitor-run-again").assertCountEquals(0)
        compose.onNodeWithTag("monitor-tab-list").performClick()
        compose.onAllNodesWithTag("step-row")[2].assert(hasText("Skipped")).assert(hasText("SKIPPED"))
        compose.onAllNodesWithTag("step-row")[1].assert(hasText("tests failed: 3 of 40"))
        compose.onAllNodesWithTag("step-row")[2].performClick()
        compose.onNodeWithTag("step-empty").assertTextEquals("Skipped because a dependency failed.")
    }

    @Test fun beforeAnythingIsKnownThePageSaysWhatItIsDoing_andAStartThatWasRefusedSaysWhy() {
        showRun(MonitorUi("nightly", status = MonitorUi.Status.Starting))
        compose.onNodeWithTag("monitor-status").assertTextEquals("Starting…")
        // Nothing was started: no id, so nothing to discuss or run again.
        compose.onAllNodesWithTag("monitor-discuss").assertCountEquals(0)
        compose.runOnUiThread { runUi = MonitorUi("nightly", status = MonitorUi.Status.Error, error = "pervio-orchestrate: spec needs at least one step") }
        compose.onNodeWithTag("monitor-error").assertTextEquals("pervio-orchestrate: spec needs at least one step")
        compose.onAllNodesWithTag("monitor-busy").assertCountEquals(0)
    }

    // ---- a report

    @Test fun aReportIsLaidOutInItsBlocks_withAButtonWhereverTheSpecsPatternCatches() {
        val sampler = InstrumentationRegistry.getInstrumentation().context.assets.open("kinds-sampler.md").use { it.readBytes().decodeToString() }
        val actions = listOf(WorkflowAction("https://arxiv\\.org/abs/(\\d{4}\\.\\d{4,5})", listOf("👍", "👎", "少看", "多看"), "~/.pervio/bin/pervio-feedback --id {1} --verdict {choice}"))
        compose.setContent { PervioTheme { Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) { ReportText(sampler, actions = actions, onAction = { events += it }) } } }
        // One of each kind of block that can carry a button — the five the computer's own reader draws for this report.
        compose.onAllNodesWithTag("report-action").assertCountEquals(5)
        compose.onAllNodesWithTag("report-card").assertCountEquals(1)
        // A line that is only an address is a key named for where it leads; a line of figures is set small.
        compose.onNode(hasTestTag("report-link") and hasText("arxiv.org"), useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("report-data", useUnmergedTree = true).assertTextEquals("Rust · ⭐9,336 · +2,524 今日")
        compose.onAllNodesWithTag("report-action").onFirst().performScrollTo().performClick()
        compose.onNodeWithText("少看").performClick()
        assertEquals(listOf("~/.pervio/bin/pervio-feedback --id '2608.04788' --verdict '少看'"), events)
    }

    @Test fun withNowhereToSendACommandAReportOffersNoButtons() {
        val actions = listOf(WorkflowAction("#(\\d+)", listOf("open"), "gh issue view {1}"))
        compose.setContent { PervioTheme { ReportText("## Issues\n\n- fix #12\n\n```sh\n# not a heading #99\n```", actions = actions, onAction = null) } }
        compose.onAllNodesWithTag("report-action").assertCountEquals(0)
        compose.onNodeWithTag("report-code").assertTextEquals("# not a heading #99")
    }
}
