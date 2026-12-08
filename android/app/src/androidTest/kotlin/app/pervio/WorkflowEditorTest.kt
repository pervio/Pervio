package app.pervio

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.pervio.core.chat.ModelMenu
import app.pervio.core.sessions.AgentBackend
import app.pervio.core.workflow.WorkflowAction
import app.pervio.core.workflow.WorkflowDraft
import app.pervio.core.workflow.WorkflowSpec
import app.pervio.core.workflow.WorkflowStep
import app.pervio.core.workflow.Workflows
import app.pervio.ui.EditorActions
import app.pervio.ui.EditorUi
import app.pervio.ui.PervioTheme
import app.pervio.ui.WorkflowEditorScreen
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The workflow editor as a page: stages and their steps, one step's own page,
 * what stands in the way of running, and what Save and Run are handed. The
 * draft's own rules are held in WorkflowDraftTest; the real save and run in
 * SandboxSmokeTest.
 */
@RunWith(AndroidJUnit4::class)
class WorkflowEditorTest {
    @get:Rule val compose = createComposeRule()

    private val events = mutableListOf<String>()
    private fun words(id: Int, vararg args: Any): String = InstrumentationRegistry.getInstrumentation().targetContext.getString(id, *args)
    private fun settle() { androidx.test.espresso.Espresso.closeSoftKeyboard(); compose.waitForIdle() }

    private var ui by mutableStateOf(EditorUi())
    private fun show(first: EditorUi) {
        ui = first
        compose.setContent {
            PervioTheme {
                WorkflowEditorScreen(ui, EditorActions(back = { events += "back" }, edit = { change -> ui = ui.copy(draft = change(ui.draft)) },
                    editStep = { key, change -> ui = ui.copy(draft = ui.draft.update(key, change)) }, schedule = { ui = ui.copy(schedOn = it) }, scheduleTime = { ui = ui.copy(schedTime = it) },
                    run = { events += "run" }, save = { events += "save" }, dismissSaved = { ui = ui.copy(saved = false) }), menu = ModelMenu())
            }
        }
    }

    @Test fun aNewWorkflowIsOneStepThatCannotRunUntilItSaysWhatToDo() {
        show(EditorUi(WorkflowDraft.fresh("~/app", AgentBackend.Claude)))
        compose.onNodeWithTag("page-title").assertTextEquals("New workflow")
        compose.onNodeWithTag("wf-dir").assertTextEquals("~/app")
        compose.onAllNodesWithTag("wf-step").assertCountEquals(1)
        compose.onNodeWithTag("wf-step-preview", useUnmergedTree = true).assertTextEquals("No prompt yet")
        compose.onNodeWithTag("wf-problem").performScrollTo().assertTextEquals("Step “step1” needs a prompt.")
        compose.onNodeWithTag("wf-run").assertIsNotEnabled()
        compose.onNodeWithTag("wf-save").assertIsNotEnabled()
        // It prints no home card, and the page says where the switch for that is.
        compose.onNode(hasText(words(R.string.wf_publish_off_label))).assertExists()

        // The step's own page: told what to do, it can run.
        compose.onNodeWithTag("wf-step").performScrollTo().performClick()
        compose.onNodeWithTag("step-editor").assertIsDisplayed()
        compose.onNodeWithTag("step-type-claude").assertIsSelected()
        compose.onNodeWithTag("step-prompt").performTextInput("List the open issues.")
        settle()
        compose.onNodeWithTag("step-editor-back").performClick()
        compose.onNodeWithTag("wf-step-preview", useUnmergedTree = true).assertTextEquals("List the open issues.")
        compose.onAllNodesWithTag("wf-problem").assertCountEquals(0)
        compose.onNodeWithTag("wf-run").assertIsEnabled().performClick()
        compose.onNodeWithTag("wf-save").performClick()
        assertEquals(listOf("run", "save"), events)
    }

    @Test fun stagesStackAndStepsSitSideBySide_withTheShapeDrawnOnceThereIsOne() {
        show(EditorUi(WorkflowDraft.fresh("~", AgentBackend.Claude)))
        compose.onAllNodesWithTag("workflow-graph").assertCountEquals(0)
        compose.onNodeWithTag("wf-add-step").performScrollTo().performClick()
        compose.onNodeWithTag("wf-add-stage").performScrollTo().performClick()
        assertEquals(listOf(listOf("step1", "step2"), listOf("step3")), ui.draft.stages.map { st -> st.steps.map { it.stepId } })
        compose.onAllNodesWithTag("wf-step").assertCountEquals(3)
        compose.onAllNodesWithTag("wf-stage-hint")[0].assertTextEquals("2 parallel · runs first")
        compose.onAllNodesWithTag("wf-stage-hint")[1].assertTextEquals("after stage 1")
        compose.onNode(hasText("These 2 steps run in parallel.")).assertExists()
        // Three steps: the diagram of them is on the page.
        compose.onNodeWithTag("workflow-graph").assertExists()
        compose.onAllNodesWithTag("graph-node").assertCountEquals(3)
        // Built, the step of the second stage waits for both of the first.
        assertEquals(listOf("step1", "step2"), ui.draft.build().steps[2].dependsOn)
        // A step taken out; the stage it was alone in goes with it.
        compose.onAllNodesWithTag("wf-step-delete")[2].performScrollTo().performClick()
        assertEquals(1, ui.draft.stages.size)
        compose.onAllNodesWithTag("wf-step").assertCountEquals(2)
    }

    @Test fun aStepIsAnAgentsTurnOrAShellLine_andEachShowsOnlyWhatItUses() {
        var draft = WorkflowDraft.fresh("~", AgentBackend.Claude)
        draft = draft.update(draft.steps[0].key) { it.copy(stepId = "list", prompt = "list files") }.addStage(AgentBackend.Claude)
        show(EditorUi(draft))
        compose.onAllNodesWithTag("wf-step")[1].performScrollTo().performClick()
        // An agent's step in the second stage may take what the first wrote: offered by name, put on a line of its own.
        compose.onNodeWithTag("step-prompt").performTextInput("Read each of these:")
        settle()
        compose.onNodeWithTag("step-insert").performScrollTo().performClick()
        compose.onNodeWithTag("step-insert-choice").assert(hasText("{{list.output}}")).performClick()
        assertEquals("Read each of these:\n{{list.output}}", ui.draft.steps[1].prompt)
        compose.onNodeWithTag("step-input", useUnmergedTree = true).assertTextEquals("list")
        compose.onNode(hasText("This step pulls in: list.")).assertExists()
        // Fanned out over that step's list: how to split it, how many, and the placeholder for the item in hand.
        compose.onNodeWithTag("step-fanout-pick").performScrollTo().performClick()
        compose.onAllNodesWithTag("step-fanout-pick-choice")[0].performClick()
        assertEquals("{{list.output}}", ui.draft.steps[1].fanoutOver)
        compose.onNodeWithTag("step-fanout-max").performScrollTo().performTextInput("12x")
        settle()
        assertEquals("only digits are taken", "12", ui.draft.steps[1].fanoutMax)
        compose.onNodeWithTag("step-fanout-insert").performScrollTo().performClick()
        assertTrue(ui.draft.steps[1].prompt.endsWith("\n{{item}}"))
        // Claude's own settings: its run mode, the network switch.
        compose.onNodeWithTag("step-perm-plan").performScrollTo().performClick()
        compose.onNodeWithTag("step-network").performScrollTo().performClick()
        ui.draft.build().steps[1].let { assertEquals("plan", it.perm); assertEquals(true, it.allowNetwork); assertEquals(12, it.fanout?.max); assertNull(it.command) }

        // Made a shell step: a line to run and what to feed it — and nothing of an agent's is on the page or in what is built.
        compose.onNodeWithTag("step-type-shell").performScrollTo().performClick()
        compose.onAllNodesWithTag("step-prompt").assertCountEquals(0)
        compose.onAllNodesWithTag("step-perm-plan").assertCountEquals(0)
        compose.onAllNodesWithTag("step-fanout").assertCountEquals(0)
        compose.onNodeWithTag("step-command").performScrollTo().performTextInput("wc -l")
        settle()
        compose.onNodeWithTag("step-stdin-pick").performScrollTo().performClick()
        compose.onAllNodesWithTag("step-stdin-pick-choice")[0].assert(hasText("{{list.output}} — its text")).performClick()
        ui.draft.build().steps[1].let { assertEquals("wc -l", it.command); assertEquals("{{list.output}}", it.stdin); assertNull(it.fanout); assertNull(it.allowNetwork) }
        compose.onNodeWithTag("step-editor-back").performClick()
        compose.onAllNodesWithTag("wf-step-preview", useUnmergedTree = true)[1].assertTextEquals("$ wc -l")
    }

    @Test fun codexAndCursorStepsAreSetByTheirOwnMeans() {
        val draft = WorkflowDraft.fresh("~", AgentBackend.Codex).let { d -> d.update(d.steps[0].key) { it.copy(prompt = "review") } }
        show(EditorUi(draft, agent = AgentBackend.Codex))
        compose.onNodeWithTag("wf-step").performScrollTo().performClick()
        compose.onNodeWithTag("step-type-codex").assertIsSelected()
        // Codex is held by its sandbox; the one that waits for an answer is not offered to a step nobody watches.
        compose.onAllNodesWithTag("step-sandbox-workspace-write+ask").assertCountEquals(0)
        compose.onNodeWithTag("step-sandbox-read-only").performScrollTo().performClick()
        compose.onAllNodesWithTag("step-network").assertCountEquals(0)
        ui.draft.build().steps[0].let { assertEquals("read-only", it.sandbox); assertNull(it.perm) }
        // Changed to Cursor: its three ways to run, no reasoning level.
        compose.onNodeWithTag("step-type-cursor").performScrollTo().performClick()
        compose.onNodeWithTag("step-perm-bypassPermissions").performScrollTo().performClick()
        compose.onAllNodesWithTag("step-effort-default").assertCountEquals(0)
        ui.draft.build().steps[0].let { assertEquals(AgentBackend.Cursor, it.backend); assertEquals("bypassPermissions", it.perm); assertNull(it.sandbox); assertNull(it.effort) }
    }

    @Test fun theStepThatPrintsTheHomeCardIsMarked_andThePageSaysWhereItsIssuesGo() {
        val draft = WorkflowDraft.fresh("~", AgentBackend.Claude).let { d -> d.copy(name = "论文晨报").update(d.steps[0].key) { it.copy(stepId = "digest", prompt = "write it") } }
        show(EditorUi(draft))
        compose.onAllNodesWithTag("publication-notice").assertCountEquals(0)
        compose.onNodeWithTag("wf-step").performScrollTo().performClick()
        compose.onNodeWithTag("step-publish").performScrollTo().performClick()
        compose.onNodeWithTag("step-publish-dir").assertExists()
        compose.onNodeWithTag("step-editor-back").performClick()
        // In the list the step wears the word; under the steps the page names it and the folder — worked out the way the computer names it.
        compose.onAllNodesWithTag("publication-chip", useUnmergedTree = true).assertCountEquals(1)
        compose.onNodeWithTag("publication-notice-dir", useUnmergedTree = true).performScrollTo().assertTextEquals("~/.pervio/archives/论文晨报")
        compose.onNode(hasText(words(R.string.wf_publication_card_step, "digest") + words(R.string.wf_publication_card_where))).assertExists()
        assertTrue(ui.draft.build().steps[0].publishEnabled)
    }

    @Test fun aTemplateOpenedForEditingKeepsItsButtonsAndItsSchedule_andSavingSaysWhatWasDone() {
        val spec = WorkflowSpec("digest", "~", listOf(WorkflowStep("a", prompt = "p")), actions = listOf(WorkflowAction("#(\\d+)", listOf("open", "close"), "gh issue view {1}")))
        show(EditorUi(WorkflowDraft.from(spec, "~/app"), schedOn = true, schedTime = "07:15"))
        // Its buttons are shown to be read: what they catch, how many words, what they run.
        for (text in listOf("#(\\d+)", "2 items", "gh issue view {1}")) compose.onNode(hasText(text) and hasAnyAncestor(hasTestTag("wf-action"))).assertExists()
        compose.onNodeWithTag("wf-daily").assertExists()
        // The time is SHOWN in its row; nothing on the page has taken the keyboard by being opened (a time typed in the row itself did).
        compose.onNodeWithTag("wf-daily-time", useUnmergedTree = true).assertTextEquals("07:15")
        compose.onAllNodes(androidx.compose.ui.test.isFocused()).assertCountEquals(0)
        // Tapped, it opens to be set — under the workflow's name — and Cancel leaves it as it was.
        compose.onNodeWithTag("wf-daily-time", useUnmergedTree = true).performScrollTo().performClick()
        compose.onNode(hasText("digest") and hasAnyAncestor(hasTestTag("schedule-time-sheet"))).assertExists()
        // The sheet comes up with the keyboard for its hour: a tap aimed while both are still moving lands where the key was
        // (it missed one run in three, 2026-11-27). So the keyboard is let go and the page left to settle first.
        settle()
        compose.onNodeWithTag("schedule-time-cancel").performClick()
        // A sheet is a window of its own and takes a moment to go: waited for, not assumed gone on the next line.
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("schedule-time-sheet").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithTag("wf-daily-time", useUnmergedTree = true).performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("schedule-time-save").fetchSemanticsNodes().isNotEmpty() }
        settle()
        compose.onNodeWithTag("schedule-time-save").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("schedule-time-sheet").fetchSemanticsNodes().isEmpty() }
        assertEquals("07:15", ui.schedTime)
        assertEquals(spec.actions, ui.draft.build().actions)
        // Saving: the key says so while it goes, and a second tap does nothing.
        compose.runOnUiThread { ui = ui.copy(saving = true) }
        compose.onNodeWithTag("wf-save").assertTextEquals("Saving…").assertIsNotEnabled()
        compose.runOnUiThread { ui = ui.copy(toast = words(R.string.wf_first_issue_tomorrow, "07:15")) }
        compose.onNodeWithTag("action-toast").assertTextEquals(words(R.string.wf_first_issue_tomorrow, "07:15"))
        // The schedule is made: the page closes by itself.
        compose.runOnUiThread { ui = ui.copy(saving = false, toast = null, done = true) }
        compose.waitUntil(5_000) { events.contains("back") }
        // Without a schedule, saving a template says where to find it.
        compose.runOnUiThread { ui = ui.copy(done = false, schedOn = false, saved = true) }
        compose.onNodeWithTag("wf-saved").assertTextEquals(words(R.string.wf_template_saved))
        compose.onNodeWithTag("wf-saved-ok").performClick()
        compose.onAllNodesWithTag("wf-saved").assertCountEquals(0)
        // And one that failed says why, on the page.
        compose.runOnUiThread { ui = ui.copy(error = "Couldn't save the template.") }
        compose.onNodeWithTag("wf-save-error").performScrollTo().assertTextEquals("Couldn't save the template.")
    }

    @Test fun theSpecIsCopiedInTheFormAnotherPhonesMarketTakesIn() {
        val draft = WorkflowDraft.fresh("/Users/me/code", AgentBackend.Claude).let { d -> d.copy(name = "nightly").update(d.steps[0].key) { it.copy(prompt = "build", dirOverride = "/Users/me/secret") } }
        show(EditorUi(draft))
        compose.onNodeWithTag("wf-more").performClick()
        compose.onNode(hasText(words(R.string.wf_template_menu_hint))).assertExists()
        compose.onNodeWithTag("wf-copy").performClick()
        val clip = InstrumentationRegistry.getInstrumentation().targetContext.getSystemService(android.content.ClipboardManager::class.java)
        var copied = ""
        compose.runOnUiThread { copied = clip.primaryClip?.getItemAt(0)?.text?.toString().orEmpty() }
        val item = JSONObject(copied)
        assertEquals("nightly", item.getString("title")); assertEquals("me", item.getString("author"))
        // What leaves the phone names no folder of this computer: the workflow's is made the home folder, a step's own absolute one is dropped.
        assertEquals("~", item.getJSONObject("spec").getString("dir"))
        assertTrue(!item.getJSONObject("spec").getJSONArray("steps").getJSONObject(0).has("dir"))
        assertTrue(Workflows.specOf(item.getJSONObject("spec").toString())!!.steps.single().prompt == "build")
    }

    @Test fun aNameThatIsNotOneStopsTheRun_inWords() {
        val draft = WorkflowDraft.fresh("~", AgentBackend.Claude).let { d -> d.update(d.steps[0].key) { it.copy(prompt = "p") } }
        show(EditorUi(draft))
        compose.onNodeWithTag("wf-step").performScrollTo().performClick()
        compose.onNodeWithTag("step-id").performTextReplacement("my step")
        settle()
        compose.onNodeWithTag("step-editor-back").performClick()
        compose.onNodeWithTag("wf-problem").performScrollTo().assertTextEquals("Step id “my step” — use only letters, numbers, _ and -.")
        compose.onNodeWithTag("wf-run").assertIsNotEnabled()
        compose.onNodeWithText("my step").assertExists()
    }
}
