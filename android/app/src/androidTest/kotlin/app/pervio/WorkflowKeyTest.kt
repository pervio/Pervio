package app.pervio

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.pervio.core.chat.Attachments
import app.pervio.core.chat.BuilderWords
import app.pervio.core.chat.Conversation
import app.pervio.core.events.AgentEvent
import app.pervio.core.provision.ProvisionOutcome
import app.pervio.core.sessions.SessionSummary
import app.pervio.core.workflow.BuilderPrompt
import app.pervio.core.workflow.ServerTemplate
import app.pervio.data.ServerProfile
import app.pervio.ui.BuildSource
import app.pervio.ui.ChatActions
import app.pervio.ui.ChatScreen
import app.pervio.ui.ChatUi
import app.pervio.ui.HomeScreen
import app.pervio.ui.HomeState
import app.pervio.ui.PervioTheme
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Building a workflow in a conversation: the key beside the message field with
 * the switch and the picks it opens, the chip a pick becomes, how a message
 * that carried one is shown, and the home page's two keys about workflows.
 * What reaches the agent is held in BuilderPromptTest and, for real, in
 * SandboxSmokeTest.
 */
@RunWith(AndroidJUnit4::class)
class WorkflowKeyTest {
    @get:Rule val compose = createComposeRule()

    private val events = mutableListOf<String>()
    private fun words(id: Int, vararg args: Any): String = InstrumentationRegistry.getInstrumentation().targetContext.getString(id, *args)
    private val builderWords get() = BuilderWords(words(R.string.chip_build_workflow)) { words(R.string.chip_revise_workflow, it) }

    private val digest = ServerTemplate("paper-digest.json", "论文晨报", ok = true, steps = 20, summary = "每天一期论文精读")
    private val nameless = ServerTemplate("untitled.json", "", ok = true, steps = 1)
    private val broken = ServerTemplate("broken.json", "broken", ok = false, error = "not JSON")

    private var ui by mutableStateOf(ChatUi())
    private fun show(first: ChatUi) {
        ui = first
        compose.setContent {
            PervioTheme {
                ChatScreen(ui, on = ChatActions(back = {}, draft = {}, send = { events += "send" }, stop = {}, answer = { _, _ -> }, runMode = {}, permissionMode = {}, agent = {}, reconnect = {},
                    dismissNotice = {}, removeAttachment = { a -> ui = ui.copy(attachments = ui.attachments - a) },
                    toggleWorkflows = { events += "toggle"; ui = ui.copy(workflows = !ui.workflows) }, loadWfTemplates = { events += "load" },
                    attachBuilder = { t ->
                        events += "build ${t?.file}"
                        val chip = if (t == null) Attachments.workflowBuilder(false, builderWords) else Attachments.workflowRevise(t.name.ifEmpty { t.file }, t.file, false, builderWords)
                        ui = ui.copy(attachments = ui.attachments.filter { it.inlinePrompt == null } + chip)
                    }))
            }
        }
    }

    private fun under(tag: String, text: String): SemanticsMatcher = hasText(text) and hasAnyAncestor(hasTestTag(tag))

    @Test fun theKeyOpensThePanel_whichIsTheSwitchThenWhatCanBeBuilt() {
        show(ChatUi())
        compose.onNodeWithTag("chat-wf-key").assertIsNotSelected()
        compose.onAllNodesWithTag("wf-panel").assertCountEquals(0)
        compose.onNodeWithTag("chat-wf-key").performClick()
        // Open: the key is lit — so that the same tap plainly closes it — and the templates are asked for, once.
        compose.onNodeWithTag("chat-wf-key").assertIsSelected()
        compose.onNodeWithTag("wf-panel").assertExists()
        assertEquals(listOf("load"), events)
        compose.onNode(under("wf-panel", words(R.string.wf_ctx_toggle)), useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("wf-context").assertIsOff()
        // Before the computer has answered: a new one can already be begun.
        compose.onNodeWithTag("wf-pick-scratch").assert(hasText(words(R.string.build_pick_scratch))).assertIsEnabled()
        compose.onNode(under("wf-pick-loading", words(R.string.build_pick_loading)), useUnmergedTree = true).assertExists()
        compose.runOnUiThread { ui = ui.copy(wfTemplates = listOf(digest, nameless, broken), wfLoaded = true) }
        compose.onAllNodesWithTag("wf-pick-loading").assertCountEquals(0)
        compose.onAllNodesWithTag("wf-pick-template").assertCountEquals(3)
        // A template by its name and its line; one with no name by its file; one that did not parse, shown and not to be picked.
        compose.onNode(hasTestTag("wf-pick-template") and hasText("论文晨报")).assert(hasText("每天一期论文精读")).assertIsEnabled()
        compose.onNode(hasTestTag("wf-pick-template") and hasText("untitled.json")).assertIsEnabled()
        compose.onNode(hasTestTag("wf-pick-template") and hasText("broken")).assertIsNotEnabled().performClick()
        assertEquals(listOf("load"), events)
        // The switch: on, the key stays lit when the panel is shut.
        compose.onNodeWithTag("wf-context").performClick()
        compose.onNodeWithTag("wf-context").assertIsOn()
        compose.onNodeWithTag("chat-wf-key").performClick()
        compose.onAllNodesWithTag("wf-panel").assertCountEquals(0)
        compose.onNodeWithTag("chat-wf-key").assertIsSelected()
        assertEquals(listOf("load", "toggle"), events)
        // Off again, and shut: dark.
        compose.onNodeWithTag("chat-wf-key").performClick()
        compose.onNodeWithTag("wf-context").performClick()
        compose.onNodeWithTag("chat-wf-key").performClick()
        compose.onNodeWithTag("chat-wf-key").assertIsNotSelected()
    }

    @Test fun aPickIsAChipOnTheMessage_oneBuilderAtATime_andWhatIsTypedStays() {
        show(ChatUi(draft = "a digest of new issues", wfTemplates = listOf(digest), wfLoaded = true))
        compose.onNodeWithTag("chat-wf-key").performClick()
        compose.onNodeWithTag("wf-pick-scratch").performClick()
        // The panel shuts; the chip waits above the field; the words typed before are still there.
        compose.onAllNodesWithTag("wf-panel").assertCountEquals(0)
        compose.onNode(under("attachment-chip", "🧩 " + words(R.string.chip_build_workflow)), useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("chat-input").assert(hasText("a digest of new issues"))
        // None of the builder's own words are on the page: they ride the message.
        compose.onAllNodesWithText("You are Pervio's workflow-building assistant", substring = true).assertCountEquals(0)
        // A second pick takes the first one's place.
        compose.onNodeWithTag("chat-wf-key").performClick()
        compose.onNode(hasTestTag("wf-pick-template") and hasText("论文晨报")).performClick()
        compose.onAllNodesWithTag("attachment-chip").assertCountEquals(1)
        compose.onNode(under("attachment-chip", "🧩 " + words(R.string.chip_revise_workflow, "论文晨报")), useUnmergedTree = true).assertExists()
        assertEquals(listOf("load", "build null", "load", "build paper-digest.json"), events)
        assertEquals(BuilderPrompt.revise("论文晨报", "paper-digest.json", chinese = false), ui.attachments.single().inlinePrompt)
        // It can be dropped like anything else the message carries.
        compose.onNodeWithTag("attachment-remove").performClick()
        compose.onAllNodesWithTag("attachment-chip").assertCountEquals(0)
    }

    @Test fun aChipAloneCanBeSent_andAMessageThatCarriedOneShowsTheChipAndThePersonsWords() {
        val chip = Attachments.workflowBuilder(false, builderWords)
        val sent = Attachments.wireText("a digest of new issues", listOf(chip))
        show(ChatUi(conversation = Conversation(sessionId = "s").userSays("a digest of new issues", chips = listOf(chip.name), wire = sent)
            .apply(AgentEvent.TextDelta("What time should it run?")).streamEnded(), attachments = listOf(chip), workflows = true))
        // Born from a workflow entry: the key is lit from the start.
        compose.onNodeWithTag("chat-wf-key").assertIsSelected()
        compose.onNode(hasTestTag("message-chip") and hasText(chip.name), useUnmergedTree = true).assertExists()
        compose.onNodeWithText("a digest of new issues").assertExists()
        compose.onAllNodesWithText("workflow-building assistant", substring = true).assertCountEquals(0)
        // Nothing typed, a chip waiting: the message can go.
        compose.onNodeWithTag("chat-send").performClick()
        assertEquals(listOf("send"), events)
        // And read back from the computer, the same message folds to the same chip and words.
        val folded = Attachments.fold(sent, builder = builderWords)
        assertEquals(listOf(chip.name), folded.chips); assertEquals("a digest of new issues", folded.text)
    }

    // ---- the home page's two keys

    private val profile = ServerProfile(id = "p1", name = "studio", host = "studio.local", username = "me", projectDir = "~", pinnedHostKey = "ssh-ed25519 AAAA")
    private fun home(build: BuildSource?, workflows: (() -> Unit)? = { events += "workflows" }) = compose.setContent {
        PervioTheme {
            HomeScreen(HomeState.Ready(profile, ProvisionOutcome.UpToDate, listOf(SessionSummary("h-1", preview = "hello", modified = System.currentTimeMillis() / 1000 - 60))), listOf(profile),
                onRetry = {}, onAllowLocalNetwork = {}, onOpen = {}, onNew = { events += "new" }, onAddComputer = {}, onSwitch = {}, onRemove = {}, onWorkflows = workflows, build = build)
        }
    }

    @Test fun homeOpensTheWorkflows_andBuildAsksWhatToBuildFirst() {
        val answer = CompletableDeferred<List<ServerTemplate>?>()
        home(BuildSource(templates = { events += "read"; answer.await() }) { t -> events += "pick ${t?.file}" })
        compose.onNodeWithTag("home-workflows").assert(hasText(words(R.string.home_chip_workflows))).performClick()
        assertEquals(listOf("workflows"), events)
        compose.onNodeWithTag("home-build").assert(hasText(words(R.string.home_chip_build))).performClick()
        compose.onNodeWithTag("build-picker").assertExists()
        // While the computer's templates are read, a new one can already be begun.
        compose.onNode(under("build-loading", words(R.string.build_pick_loading)), useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("build-scratch").assert(hasText(words(R.string.build_pick_scratch)))
        answer.complete(listOf(digest, broken))
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("build-template").fetchSemanticsNodes().size == 2 }
        compose.onAllNodesWithTag("build-loading").assertCountEquals(0)
        compose.onNode(hasTestTag("build-template") and hasText("broken")).assertIsNotEnabled().performClick()
        assertTrue(events.none { it.startsWith("pick") })
        compose.onNode(hasTestTag("build-template") and hasText("论文晨报")).assert(hasText("每天一期论文精读")).performClick()
        assertEquals(listOf("workflows", "read", "pick paper-digest.json"), events)
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("build-picker").fetchSemanticsNodes().isEmpty() }
        // Again, from scratch.
        compose.onNodeWithTag("home-build").performClick()
        compose.onNodeWithTag("build-scratch").performClick()
        assertEquals("pick null", events.last())
    }

    @Test fun whenTheTemplatesCannotBeReadANewOneCanStillBeBegun() {
        home(BuildSource(templates = { null }) { t -> events += "pick ${t?.file}" })
        compose.onNodeWithTag("home-build").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("build-error", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasTestTag("build-error") and hasText(words(R.string.build_pick_error)), useUnmergedTree = true).assertExists()
        compose.onAllNodesWithTag("build-template").assertCountEquals(0)
        compose.onNodeWithTag("build-scratch").performClick()
        assertEquals(listOf("pick null"), events)
    }

    @Test fun aPageThatCannotReachWorkflowsOffersNeitherKey() {
        home(build = null, workflows = null)
        compose.onNodeWithTag("home-new").assertExists()
        compose.onAllNodesWithTag("home-workflows").assertCountEquals(0)
        compose.onAllNodesWithTag("home-build").assertCountEquals(0)
    }
}
