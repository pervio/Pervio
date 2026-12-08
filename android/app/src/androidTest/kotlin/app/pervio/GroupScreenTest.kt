package app.pervio

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.pervio.core.chat.ChatGroup
import app.pervio.core.chat.Conversation
import app.pervio.core.chat.GroupRefused
import app.pervio.core.chat.ModelMenu
import app.pervio.core.chat.TranscriptTurn
import app.pervio.core.events.AgentEvent
import app.pervio.core.events.ToolCall
import app.pervio.core.sessions.AgentBackend
import app.pervio.core.sessions.SessionSummary
import app.pervio.ui.ChatActions
import app.pervio.ui.ChatScreen
import app.pervio.ui.ChatUi
import app.pervio.ui.GroupActions
import app.pervio.ui.GroupCreateSheet
import app.pervio.ui.GroupCreateSource
import app.pervio.ui.GroupProblem
import app.pervio.ui.GroupRow
import app.pervio.ui.GroupScreen
import app.pervio.ui.GroupUi
import app.pervio.ui.PervioTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A group as pages: the page with its chips, panes and one message strip in
 * each of the three ways of working, the sheet that makes one, its row in a
 * list, and what a member's own conversation page says about it. The states
 * are handed in; the real rounds are run in GroupsTest and SandboxSmokeTest.
 */
@RunWith(AndroidJUnit4::class)
class GroupScreenTest {
    @get:Rule val compose = createComposeRule()

    private val events = mutableListOf<String>()
    private fun words(id: Int, vararg args: Any): String = InstrumentationRegistry.getInstrumentation().targetContext.getString(id, *args)
    private fun settle() { androidx.test.espresso.Espresso.closeSoftKeyboard(); compose.waitForIdle() }

    private fun member(session: String, backend: String, perm: String? = null, sandbox: String? = null) = ChatGroup.Member(session, backend, perm = perm, sandbox = sandbox)
    private fun brainstorm(round: ChatGroup.Round = ChatGroup.Round(), partnerSession: String = "s-m") = ChatGroup(id = "g1", dir = "/w/app", mode = "parallel",
        primary = member("s-p", "claude", perm = "plan"), members = listOf(member(partnerSession, "codex", sandbox = "read-only")), round = round, rev = 1)
    private fun watch(task: ChatGroup.WatchTask?) = ChatGroup(id = "g2", dir = "/w/app", mode = "watch", autoSynth = false,
        primary = member("s-p", "claude", perm = "acceptEdits"), members = listOf(member("s-w", "codex", sandbox = "read-only")), watch = ChatGroup.Watch(task), rev = 1)
    private fun duo(live: Map<String, String> = emptyMap(), last: Map<String, String> = emptyMap()) = ChatGroup(id = "g3", dir = "/w/app", mode = "duo",
        primary = member("s-p", "claude", perm = "default"), members = listOf(member("s-m", "claude", perm = "plan")), duo = ChatGroup.Duo(live, last), rev = 1)

    private fun pane(session: String, agent: AgentBackend, vararg turns: TranscriptTurn) = ChatUi(conversation = Conversation(sessionId = session).loaded(turns.toList()), agent = agent)
    private val bothPanes = mapOf(
        "p" to pane("s-p", AgentBackend.Claude, TranscriptTurn("user", "which first?", via = "human"), TranscriptTurn("assistant", "The parser, I think."),
            TranscriptTurn("user", "Write the round up: where the two of you disagree, then a conclusion.", via = "synth"), TranscriptTurn("assistant", "Both say the parser.")),
        "m0" to pane("s-m", AgentBackend.Codex, TranscriptTurn("user", "which first?", via = "human"), TranscriptTurn("assistant", "Parser first; the cache can wait.")))

    private var shown by mutableStateOf(GroupUi())
    private fun show(ui: GroupUi, panes: Map<String, ChatUi?> = bothPanes, composer: ChatUi = ChatUi(), focus: String? = null) {
        shown = ui
        compose.setContent {
            PervioTheme {
                GroupScreen(shown, panes,
                    paneActions = { key -> ChatActions({}, {}, {}, { events += "pane-stop:$key" }, { _, allow -> events += "answer:$key:$allow" }, {}, {}, {}, {}, {}) },
                    composer = composer, composerOn = ChatActions({}, {}, {}, {}, { _, _ -> }, {}, {}, {}, {}, {}, removeAttachment = { events += "remove:${it.name}" }),
                    on = GroupActions(back = { events += "back" }, draft = { shown = shown.copy(draft = it) }, send = { events += "send:$it:${shown.draft}" },
                        critique = { by, of -> events += "critique:$by:$of" }, stop = { events += "stop" }, setMember = { key, fields -> events += "set:$key:$fields" },
                        disband = { events += "disband" }, again = { events += "again" }, openPrimary = { events += "primary" }),
                    menu = ModelMenu(), focus = focus)
            }
        }
    }

    // ---- a brainstorm

    @Test fun aBrainstormShowsBothAnswersAtOnce_theRoundsConclusion_andOneFieldForEveryone() {
        show(GroupUi(brainstorm(ChatGroup.Round(1, "done", "which first?", mapOf("p" to "r1", "m0" to "r2"), mapOf("p" to "a", "m0" to "b"), "r3", "Both say the parser; they differ on when to cache."))))
        compose.onNodeWithTag("group-title").assertTextEquals(words(R.string.group_title))
        // Every member has a chip; the one in view is the primary's.
        compose.onNodeWithTag("group-chip-p").assertIsSelected().assert(hasText(words(R.string.group_primary))).assert(hasText("claude"))
        compose.onNodeWithTag("group-chip-m0").assert(hasText(words(R.string.group_partner))).assert(hasText("codex"))
        // Both conversations are on the page, each under its name.
        compose.onNodeWithTag("group-split").assertIsDisplayed()
        compose.onNode(hasText(words(R.string.group_primary) + " · claude") and hasAnyAncestor(hasTestTag("group-pane-p"))).assertIsDisplayed()
        compose.onNode(hasText(words(R.string.group_partner) + " · codex") and hasAnyAncestor(hasTestTag("group-pane-m0"))).assertIsDisplayed()
        compose.onNode(hasText("Parser first; the cache can wait.") and hasAnyAncestor(hasTestTag("group-pane-m0"))).assertIsDisplayed()
        compose.onNode(hasText("Both say the parser.") and hasAnyAncestor(hasTestTag("group-pane-p"))).assertIsDisplayed()
        // Where the round stands, in words and on the rail; and its conclusion in a box of its own.
        compose.onNodeWithTag("group-status").assertTextEquals(words(R.string.group_round, 1) + " · " + words(R.string.group_state_done))
        compose.onNodeWithTag("group-rail").assertIsDisplayed()
        compose.onNodeWithTag("group-synth-title").assertTextEquals(words(R.string.group_synth_title, 1))
        compose.onNodeWithTag("group-synth-text", useUnmergedTree = true).assertTextEquals("Both say the parser; they differ on when to cache.")
        compose.onNodeWithTag("group-hand").performClick()
        assertEquals(listOf("primary"), events)
        // One place to type, and it goes to everyone.
        compose.onNodeWithTag("group-target").assert(hasText(words(R.string.group_to_all)))
        compose.onNodeWithTag("group-prompt", useUnmergedTree = true).assertTextEquals(words(R.string.group_ask_all))
        compose.onNodeWithTag("group-input").performTextInput("and the cache?")
        settle()
        compose.onNodeWithTag("group-send").performClick()
        assertEquals("send:all:and the cache?", events.last())
        // The conclusion can be put away; the next round's will be shown again.
        compose.onNodeWithTag("group-synth-close").performClick()
        compose.onAllNodesWithTag("group-synth").assertCountEquals(0)
    }

    @Test fun whatTheGroupDeliveredIsMarked_andWhatItComposedItselfIsOneQuietLine() {
        show(GroupUi(brainstorm(ChatGroup.Round(1, "done", "which first?", synth = "x"))))
        // The person's words reached each member through the group, and say so.
        compose.onNode(hasText("which first?") and hasAnyAncestor(hasTestTag("group-pane-m0"))).assertIsDisplayed()
        compose.onAllNodesWithTag("via-label", useUnmergedTree = true).assertCountEquals(2)
        // The request to write the round up was the group's, not the person's: a line, with the text behind a tap.
        val line = words(R.string.group_injected_line, words(R.string.group_via_synth))
        compose.onNodeWithTag("group-injected").assert(hasText(line))
        compose.onAllNodesWithTag("group-injected-text").assertCountEquals(0)
        compose.onNodeWithTag("group-injected").performClick()
        compose.onNodeWithTag("group-injected-text").assertTextEquals("Write the round up: where the two of you disagree, then a conclusion.")
    }

    @Test fun whileARoundIsGoing_theChipsSayWhoHasAnswered_andOnlyAPrivateWordCanBeSent() {
        // The partner is new to the group: it has no conversation until its first run ends.
        show(GroupUi(brainstorm(ChatGroup.Round(1, "answering", "which first?", runs = mapOf("p" to "r1", "m0" to "r2"), answers = mapOf("p" to "a")), partnerSession = ""), draft = "one more thing"),
            panes = mapOf("p" to bothPanes.getValue("p"), "m0" to null))
        compose.onNodeWithTag("group-status").assertTextEquals(words(R.string.group_round, 1) + " · " + words(R.string.group_state_answering, 1, 2))
        compose.onNodeWithTag("group-busy").assertIsDisplayed()
        compose.onNode(hasTestTag("group-pane-answering") and hasAnyAncestor(hasTestTag("group-pane-m0"))).assertTextEquals(words(R.string.group_pane_answering))
        // To everyone, nothing goes while the round is still going.
        compose.onNodeWithTag("group-send").assertIsNotEnabled()
        // To one member it does: a private word opens no round.
        compose.onNodeWithTag("group-target").performClick()
        compose.onNodeWithTag("group-target-m0").assert(hasText(words(R.string.group_to_one, words(R.string.group_partner) + " codex"))).performClick()
        compose.onNodeWithTag("group-target").assert(hasText(words(R.string.group_partner)))
        compose.onNodeWithTag("group-send").performClick()
        assertEquals(listOf("send:m0:one more thing"), events)
    }

    @Test fun whileThePrimaryWritesTheRoundUp_aLineSaysSo() {
        show(GroupUi(brainstorm(ChatGroup.Round(1, "synthesizing", "which first?", mapOf("p" to "r1", "m0" to "r2"), mapOf("p" to "a", "m0" to "b"), "r3"))))
        compose.onNode(hasText(words(R.string.group_synth_running)) and hasAnyAncestor(hasTestTag("group-synth-running"))).assertIsDisplayed()
        compose.onNodeWithTag("group-status").assertTextEquals(words(R.string.group_round, 1) + " · " + words(R.string.group_state_synth))
        compose.onAllNodesWithTag("group-synth").assertCountEquals(0)
    }

    @Test fun twoMembersThatCanBothWriteAreWarnedAbout_notPrevented() {
        show(GroupUi(brainstorm().copy(primary = member("s-p", "claude", perm = "acceptEdits"), members = listOf(member("s-m", "codex", sandbox = "workspace-write")))))
        compose.onNode(hasText(words(R.string.group_writable_warn)) and hasAnyAncestor(hasTestTag("group-writers-warn"))).assertIsDisplayed()
        compose.onNodeWithTag("group-status").assertTextEquals(words(R.string.group_state_idle))
    }

    // ---- a supervised task

    @Test fun aSupervisedTaskIsReadOnePaneAtATime_andMidwayOnlyStopWorks() {
        val task = ChatGroup.WatchTask(n = 1, goal = "make the tests pass", round = 2, state = "working",
            rounds = listOf(ChatGroup.WatchRound(1, "r1", "r2", "继续", "one test still fails"), ChatGroup.WatchRound(2, "r3")))
        show(GroupUi(watch(task), draft = "wait"), panes = mapOf("p" to bothPanes.getValue("p"), "m0" to pane("s-w", AgentBackend.Codex, TranscriptTurn("assistant", "One test still fails."))))
        compose.onNodeWithTag("group-pager").assertIsDisplayed()
        compose.onAllNodesWithTag("group-split").assertCountEquals(0)
        compose.onNodeWithTag("group-chip-m0").assert(hasText(words(R.string.group_watcher)))
        compose.onNodeWithTag("group-status").assertTextEquals(words(R.string.group_task_n, 1) + " · " + words(R.string.group_watch_rounds, 2, 3) + " · " + words(R.string.group_watch_working))
        // Three cells, one per round a task may take: the first went on, the second is being worked.
        compose.onNode(hasTestTag("group-rail-word") and hasAnyAncestor(hasTestTag("group-rail-1")), useUnmergedTree = true).assertTextEquals(words(R.string.group_verdict_go))
        compose.onNode(hasTestTag("group-rail-word") and hasAnyAncestor(hasTestTag("group-rail-2")), useUnmergedTree = true).assertTextEquals(words(R.string.group_watch_working))
        compose.onNodeWithTag("group-rail-3").assertIsDisplayed()
        // The field is closed while the loop runs, and says how to get a word in.
        compose.onNodeWithTag("group-input").assertIsNotEnabled()
        compose.onNodeWithTag("group-send").assertIsNotEnabled()
        compose.onNodeWithTag("group-stop").assert(hasText(words(R.string.group_stop))).performClick()
        assertEquals(listOf("stop"), events)
        // Under watch a message is a task for the primary: there is no "everyone".
        compose.onNodeWithTag("group-target").assert(hasText(words(R.string.group_primary))).performClick()
        compose.onAllNodesWithTag("group-target-all").assertCountEquals(0)
        compose.onNodeWithTag("group-target-p").assertIsDisplayed()
    }

    @Test fun theChipsAndASwipeMoveBetweenThePanes_andTheChipYouAreOnOpensItsSettings() {
        show(GroupUi(watch(null)), panes = mapOf("p" to bothPanes.getValue("p"), "m0" to pane("s-w", AgentBackend.Codex, TranscriptTurn("assistant", "Nothing to review yet."))))
        compose.onNodeWithTag("group-status").assertTextEquals(words(R.string.group_mode_watch) + " · " + words(R.string.group_watch_no_task))
        compose.onNodeWithTag("group-prompt", useUnmergedTree = true).assertTextEquals(words(R.string.group_ask_worker))
        compose.onNodeWithTag("group-pane-p").assertIsDisplayed()
        compose.onNodeWithTag("group-chip-m0").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("group-pane-m0").fetchSemanticsNodes().isNotEmpty() && compose.onAllNodesWithTag("group-pane-p").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithTag("group-chip-m0").assertIsSelected()
        compose.onNode(hasText("Nothing to review yet.")).assertIsDisplayed()
        // The chip already chosen opens that member's settings.
        compose.onNodeWithTag("group-chip-m0").performClick()
        compose.onNodeWithTag("config-sheet").assertIsDisplayed()
        compose.onNodeWithTag("config-member-hint").performScrollTo().assertTextEquals(words(R.string.group_member_settings_hint))
    }

    @Test fun aTaskThatNeedsThePersonAsksItsQuestion_andWhatIsTypedIsTheAnswer() {
        show(GroupUi(watch(ChatGroup.WatchTask(n = 2, goal = "ship it", round = 1, state = "waiting", rounds = listOf(ChatGroup.WatchRound(1, "r1", "r2", "需要你", "…")),
            question = "Drop the old column, or keep it for one more release?"))))
        compose.onNodeWithTag("group-task-banner-title", useUnmergedTree = true).assertTextEquals(words(R.string.group_needs_you))
        compose.onNodeWithTag("group-task-banner-text", useUnmergedTree = true).assertTextEquals("Drop the old column, or keep it for one more release?")
        // A question stays until it is answered: it cannot be put away.
        compose.onAllNodesWithTag("group-task-banner-close").assertCountEquals(0)
        compose.onNodeWithTag("group-status").assertTextEquals(words(R.string.group_task_n, 2) + " · " + words(R.string.group_watch_waiting))
        compose.onNodeWithTag("group-prompt", useUnmergedTree = true).assertTextEquals(words(R.string.group_answer_it))
        compose.onNode(hasTestTag("group-rail-word") and hasAnyAncestor(hasTestTag("group-rail-1")), useUnmergedTree = true).assertTextEquals(words(R.string.group_verdict_ask))
        compose.onAllNodesWithTag("group-stop").assertCountEquals(0)
    }

    @Test fun aTaskThatPassedShowsTheWatchersSummary_andCanBePutAway() {
        show(GroupUi(watch(ChatGroup.WatchTask(n = 1, goal = "tidy", round = 2, state = "passed",
            rounds = listOf(ChatGroup.WatchRound(1, "a", "b", "继续", "x"), ChatGroup.WatchRound(2, "c", "d", "通过", "y")), summary = "Tests pass; nothing left over."))))
        compose.onNodeWithTag("group-task-banner-title", useUnmergedTree = true).assertTextEquals(words(R.string.group_passed_title))
        compose.onNodeWithTag("group-task-banner-text", useUnmergedTree = true).assertTextEquals("Tests pass; nothing left over.")
        compose.onNodeWithTag("group-status").assertTextEquals(words(R.string.group_task_n, 1) + " · " + words(R.string.group_watch_passed, 2))
        compose.onNodeWithTag("group-task-banner-close").performClick()
        compose.onAllNodesWithTag("group-task-banner").assertCountEquals(0)
    }

    @Test fun aTaskOutOfRoundsOffersThreeMore_andOneThatFailedSaysWhy() {
        val rounds = (1..3).map { ChatGroup.WatchRound(it, "p$it", "w$it", "继续", "still failing: step $it") }
        show(GroupUi(watch(ChatGroup.WatchTask(n = 1, goal = "fix", round = 3, state = "capped", rounds = rounds))))
        compose.onNodeWithTag("group-task-banner-title", useUnmergedTree = true).assertTextEquals(words(R.string.group_capped_title, 3))
        compose.onNodeWithTag("group-task-banner-text", useUnmergedTree = true).assertTextEquals(words(R.string.group_capped_last_line, "still failing: step 3"))
        compose.onNodeWithTag("group-status").assertTextEquals(words(R.string.group_task_n, 1) + " · " + words(R.string.group_watch_capped, 3))
        compose.onNodeWithTag("group-again").assertTextEquals(words(R.string.group_again, 3)).performClick()
        assertEquals(listOf("again"), events)
        compose.onAllNodesWithTag("group-task-banner").assertCountEquals(0)

        compose.runOnUiThread { shown = GroupUi(watch(ChatGroup.WatchTask(n = 2, goal = "fix", round = 1, state = "failed", rounds = listOf(ChatGroup.WatchRound(1, "p1")), error = "the agent exited: not logged in"))) }
        compose.onNodeWithTag("group-task-banner-title", useUnmergedTree = true).assertTextEquals(words(R.string.group_watch_failed))
        compose.onNodeWithTag("group-task-banner-text", useUnmergedTree = true).assertTextEquals("the agent exited: not logged in")
        compose.onNode(hasTestTag("group-rail-word") and hasAnyAncestor(hasTestTag("group-rail-1")), useUnmergedTree = true).assertTextEquals(words(R.string.group_watch_failed))
    }

    // ---- two windows

    @Test fun twoWindowsAreEqual_eachSaysWhatItIsDoing_andOneCanBeHandedTheOthersReply() {
        show(GroupUi(duo(live = mapOf("m0" to "r9"), last = mapOf("m0" to "r3")), draft = "be strict"))
        compose.onNodeWithTag("group-chip-p").assert(hasText(words(R.string.group_partner_n, 1)))
        compose.onNodeWithTag("group-chip-m0").assert(hasText(words(R.string.group_partner_n, 2)))
        compose.onNodeWithTag("group-status").assertTextEquals(
            words(R.string.group_duo_idle, words(R.string.group_partner_n, 1)) + " · " + words(R.string.group_duo_answering, words(R.string.group_partner_n, 2)))
        compose.onNode(hasText(words(R.string.group_duo_answering_word)) and hasAnyAncestor(hasTestTag("group-pane-m0"))).assertIsDisplayed()
        compose.onNodeWithTag("group-target").assert(hasText(words(R.string.group_to_both)))
        // Both at once is not possible while one is answering; the free one can be spoken to.
        compose.onNodeWithTag("group-send").assertIsNotEnabled()
        // The first window may judge the second's last reply — the second has replied, and the first is free.
        compose.onNodeWithTag("group-critique-p").assert(hasText(words(R.string.group_critique, words(R.string.group_partner_n, 1), words(R.string.group_partner_n, 2)))).performClick()
        assertEquals(listOf("critique:p:m0"), events)
        // The other way round there is nothing to judge yet, and that window is busy.
        compose.onNodeWithTag("group-critique-m0").assertIsNotEnabled()
        compose.onNodeWithTag("group-stop").performClick()
        assertEquals("stop", events.last())
    }

    @Test fun twoIdleWindowsTakeAMessageEach_orBoth() {
        show(GroupUi(duo(), draft = "hello"))
        compose.onAllNodesWithTag("group-prompt", useUnmergedTree = true).assertCountEquals(0)
        compose.onAllNodesWithTag("group-stop").assertCountEquals(0)
        compose.onAllNodesWithTag("group-rail").assertCountEquals(0)
        compose.onNodeWithTag("group-critique-p").assertIsNotEnabled()
        compose.onNodeWithTag("group-send").performClick()
        compose.onNodeWithTag("group-target").performClick()
        compose.onNodeWithTag("group-target-all").assert(hasText(words(R.string.group_to_both)))
        compose.onNodeWithTag("group-target-p").assert(hasText(words(R.string.group_to_one, words(R.string.group_partner_n, 1) + " claude"))).performClick()
        compose.onNodeWithTag("group-send").performClick()
        assertEquals(listOf("send:all:hello", "send:p:hello"), events)
    }

    // ---- what went wrong, the menu, a member's settings

    @Test fun eachRefusalIsSaidInItsOwnWords() {
        show(GroupUi(brainstorm(), problem = GroupProblem.RoundBusy))
        for ((problem, text) in listOf(GroupProblem.RoundBusy to words(R.string.group_round_busy), GroupProblem.MemberBusy to words(R.string.group_member_busy),
            GroupProblem.LoopRunning to words(R.string.group_loop_running), GroupProblem.NothingToCritique to words(R.string.group_nothing_to_critique),
            GroupProblem.NotSent to words(R.string.group_send_failed), GroupProblem.Unreachable to words(R.string.home_failed_unreachable),
            GroupProblem.Said("no such member: m9") to "no such member: m9")) {
            compose.runOnUiThread { shown = shown.copy(problem = problem) }
            compose.onNodeWithTag("group-problem").assertTextEquals(text)
        }
    }

    @Test fun theMenuSwitchesBetweenBothPanesAndOne_andDisbandingIsAskedAboutFirst() {
        show(GroupUi(brainstorm()))
        compose.onNodeWithTag("group-split").assertIsDisplayed()
        compose.onNodeWithTag("group-menu").performClick()
        compose.onNodeWithTag("group-menu-split").assert(hasText(words(R.string.group_pager))).performClick()
        compose.onNodeWithTag("group-pager").assertIsDisplayed()
        compose.onNodeWithTag("group-menu").performClick()
        compose.onNodeWithTag("group-menu-split").assert(hasText(words(R.string.group_split)))
        compose.onNodeWithTag("group-menu-settings-m0").assert(hasText(words(R.string.group_member_settings, words(R.string.group_partner) + " codex")))
        compose.onNodeWithTag("group-menu-disband").performClick()
        compose.onNode(hasText(words(R.string.group_close_confirm))).assertIsDisplayed()
        assertTrue("nothing is disbanded before the answer", events.isEmpty())
        compose.onNodeWithTag("group-disband-cancel").performClick()
        assertTrue(events.isEmpty())
        compose.onNodeWithTag("group-menu").performClick()
        compose.onNodeWithTag("group-menu-disband").performClick()
        compose.onNodeWithTag("group-disband-confirm").performClick()
        assertEquals(listOf("disband"), events)
    }

    @Test fun aMembersSettingsSendOnlyWhatWasChanged() {
        show(GroupUi(brainstorm()))
        compose.onNodeWithTag("group-menu").performClick()
        compose.onNodeWithTag("group-menu-settings-p").performClick()
        // The member's agent is its conversation's: it is not among the things to set.
        compose.onAllNodesWithTag("config-agent-claude").assertCountEquals(0)
        compose.onNodeWithTag("config-perm-plan").performScrollTo().assert(hasText("Plan"))
        compose.onNodeWithTag("config-perm-acceptEdits").performScrollTo().performClick()
        compose.onNodeWithTag("config-done").performScrollTo().performClick()
        assertEquals(listOf("set:p:{perm=acceptEdits}"), events)
        // Opened and closed with nothing touched, nothing is sent.
        compose.onNodeWithTag("group-menu").performClick()
        compose.onNodeWithTag("group-menu-settings-p").performClick()
        compose.onNodeWithTag("config-done").performScrollTo().performClick()
        assertEquals(1, events.size)
        // Codex is held by its sandbox; the mode that waits for an answer is not offered, since a member's run has nobody to ask.
        compose.onNodeWithTag("group-menu").performClick()
        compose.onNodeWithTag("group-menu-settings-m0").performClick()
        compose.onAllNodesWithTag("config-codex-workspace-write+ask").assertCountEquals(0)
        compose.onNodeWithTag("config-codex-workspace-write").performScrollTo().performClick()
        compose.onNodeWithTag("config-done").performScrollTo().performClick()
        assertEquals("set:m0:{sandbox=workspace-write}", events.last())
    }

    @Test fun aStoppedToolInAPaneIsAnsweredThere() {
        val asking = Conversation(sessionId = "s-p").loaded(listOf(TranscriptTurn("user", "tidy", via = "human")))
            .apply(AgentEvent.PermissionRequest("req-1", ToolCall("Bash", "Bash  rm -rf build", command = "rm -rf build", toolUseId = "t1")))
        show(GroupUi(duo(live = mapOf("p" to "r1"))), panes = mapOf("p" to ChatUi(conversation = asking, agent = AgentBackend.Claude), "m0" to bothPanes.getValue("m0")))
        compose.onNodeWithTag("approval-sheet").assertIsDisplayed()
        compose.onNodeWithTag("approval-allow").performClick()
        assertEquals(listOf("answer:p:true"), events)
    }

    // ---- making one

    private val made = mutableListOf<String>()
    private fun source(sessions: List<SessionSummary> = emptyList(), cursor: Boolean = false, refuse: String? = null) = GroupCreateSource(
        sessions = { sessions },
        create = { mode, autoSynth, partner, session -> made += "$mode:$autoSynth:${partner.name}:$session"; if (refuse != null) throw GroupRefused(GroupRefused.Why.Other, refuse) else brainstorm() },
        hasCursor = { cursor })

    private fun showCreate(source: GroupCreateSource, primary: AgentBackend = AgentBackend.Claude, permission: String = "default", session: String = "s-1") = compose.setContent {
        PervioTheme { GroupCreateSheet(source, primary, permission, session, onMade = { events += "made:${it.id}" }) { events += "closed" } }
    }

    @Test fun theSheetExplainsEachWayOfWorking_andStartsABrainstormWithTheOtherAgent() {
        showCreate(source())
        compose.onNodeWithTag("group-mode-parallel").assertIsSelected()
        compose.onNodeWithTag("group-hint").assertTextEquals(words(R.string.group_brainstorm_hint))
        compose.onNodeWithTag("group-diagram").assertExists()
        compose.onNodeWithTag("group-auto-synth").assertIsDisplayed()
        // Cursor is offered only where the computer has it.
        compose.onAllNodesWithTag("group-partner-newcursor").assertCountEquals(0)
        compose.onNodeWithTag("group-partner-newcodex").assert(hasText(words(R.string.group_partner_new, "codex")))
        // A supervised task cannot ask anyone: a primary set to ask is told it will start accepting edits.
        compose.onNodeWithTag("group-mode-watch").performClick()
        compose.onNodeWithTag("group-hint").assertTextEquals(words(R.string.group_watch_hint))
        compose.onNodeWithTag("group-perm-warn").assertTextEquals(words(R.string.group_perm_warn))
        compose.onAllNodesWithTag("group-auto-synth").assertCountEquals(0)
        compose.onNodeWithTag("group-mode-duo").performClick()
        compose.onNodeWithTag("group-hint").assertTextEquals(words(R.string.group_duo_hint))
        compose.onAllNodesWithTag("group-perm-warn").assertCountEquals(0)
        compose.onNodeWithTag("group-mode-parallel").performClick()
        compose.onNodeWithTag("group-auto-synth").performClick()
        compose.onNodeWithTag("group-create-start").performClick()
        compose.waitUntil(5_000) { events.isNotEmpty() }
        assertEquals(listOf("parallel:false:Codex:"), made)
        assertEquals(listOf("made:g1"), events)
    }

    @Test fun aCodexConversationIsPairedWithClaude_andAPrimaryThatDoesNotAskIsNotWarned() {
        showCreate(source(cursor = true), primary = AgentBackend.Codex, permission = "default")
        compose.onNodeWithTag("group-partner-newcursor").assert(hasText(words(R.string.group_partner_new, "cursor")))
        compose.onNodeWithTag("group-mode-watch").performClick()
        compose.onAllNodesWithTag("group-perm-warn").assertCountEquals(0)
        compose.onNodeWithTag("group-create-start").performClick()
        compose.waitUntil(5_000) { made.isNotEmpty() }
        assertEquals(listOf("watch:true:Claude:"), made)
    }

    @Test fun anExistingConversationCanBeTheSecondMember_butNotTheConversationItselfNorOneAlreadyInAGroup() {
        val sessions = listOf(SessionSummary("s-1", "this very conversation", 30, 10), SessionSummary("s-2", "the cache design", 20, 10, backend = AgentBackend.Codex),
            SessionSummary("s-3", "already paired", 10, 10, group = "g9"))
        showCreate(source(sessions))
        compose.onNodeWithTag("group-mode-duo").performClick()
        compose.onNodeWithTag("group-partner-existing").performScrollTo().performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("group-existing").fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithTag("group-existing").assertCountEquals(1)
        // Until one is picked there is nothing to start with.
        compose.onNodeWithTag("group-create-start").assertIsNotEnabled()
        compose.onNodeWithTag("group-existing").assert(hasText("the cache design")).performScrollTo().performClick()
        compose.onNodeWithTag("group-create-start").performClick()
        compose.waitUntil(5_000) { made.isNotEmpty() }
        assertEquals(listOf("duo:true:Codex:s-2"), made)
    }

    @Test fun aConversationWithNothingSaidCannotBePaired_andARefusalIsShown() {
        showCreate(source(), session = "")
        compose.onNodeWithTag("group-needs-turn").performScrollTo().assertTextEquals(words(R.string.group_primary_needs_turn))
        compose.onNodeWithTag("group-create-start").assertIsNotEnabled()
    }

    @Test fun whatTheComputerRefusedIsSaidOnTheSheet() {
        showCreate(source(refuse = "pervio-group: create: that conversation is already in a group"))
        compose.onNodeWithTag("group-create-start").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("group-create-error").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("group-create-error").assertTextEquals("pervio-group: create: that conversation is already in a group")
        assertTrue("the sheet stays", events.isEmpty())
    }

    // ---- in a list, and on a member's own page

    @Test fun inAListAGroupIsOneRowThatSaysWhereItStands() {
        val asking = watch(ChatGroup.WatchTask(n = 1, goal = "g", round = 1, state = "waiting", question = "Keep the old column?"))
        compose.setContent {
            PervioTheme {
                Column {
                    GroupRow(brainstorm(ChatGroup.Round(2, "answering", "and the cache?", runs = mapOf("p" to "r")))) { events += "open:a" }
                    GroupRow(asking) { events += "open:b" }
                    GroupRow(duo()) { events += "open:c" }
                }
            }
        }
        val rows = compose.onAllNodesWithTag("group-row")
        rows.assertCountEquals(3)
        rows[0].assert(hasText(words(R.string.group_mode_parallel) + " · " + words(R.string.group_row_title, "claude × codex")))
            .assert(hasText(words(R.string.group_round, 2) + " · and the cache?"))
        rows[1].assert(hasText(words(R.string.group_needs_you) + " · Keep the old column?"))
        rows[2].assert(hasText(words(R.string.group_mode_duo) + " · " + words(R.string.group_row_title, "claude × claude")))
            .assert(hasText(words(R.string.group_duo_idle, words(R.string.group_partner_n, 1)) + " · " + words(R.string.group_duo_idle, words(R.string.group_partner_n, 2))))
        // Only the one with something running turns its wheel.
        compose.onAllNodesWithTag("group-row-busy", useUnmergedTree = true).assertCountEquals(1)
        rows[1].performClick()
        assertEquals(listOf("open:b"), events)
    }

    @Test fun aMembersOwnPageShowsTheWayBackToItsGroup_andSaysWhyAWordWasHeldBack() {
        val group = duo()
        val ui = ChatUi(conversation = Conversation(sessionId = "s-m").loaded(listOf(TranscriptTurn("user", "hello", via = "human"), TranscriptTurn("assistant", "hi"))),
            agent = AgentBackend.Claude, memberOf = group, groupGuard = true)
        compose.setContent {
            PervioTheme {
                ChatScreen(ui, on = ChatActions({}, {}, {}, {}, { _, _ -> }, {}, {}, {}, {}, {}, pairUp = source(), openGroup = { g, focus -> events += "group:${g.id}:$focus" }))
            }
        }
        compose.onNodeWithTag("group-back").assert(hasText(words(R.string.group_back_to))).performClick()
        // The group's page opens on this member's pane.
        assertEquals(listOf("group:g3:m0"), events)
        compose.onNode(hasText(words(R.string.group_in_group_running)) and hasAnyAncestor(hasTestTag("group-guard"))).assertIsDisplayed()
        compose.onNodeWithTag("via-label", useUnmergedTree = true).assertTextEquals(words(R.string.group_via_human))
        // A member of one group is not offered another.
        compose.onNodeWithTag("chat-plus").performClick()
        compose.onAllNodesWithTag("attach-group").assertCountEquals(0)
    }

    @Test fun aConversationsPlusMenuOffersToMakeAGroupOfIt() {
        val ui = ChatUi(conversation = Conversation(sessionId = "s-1").loaded(listOf(TranscriptTurn("user", "hello"), TranscriptTurn("assistant", "hi"))), agent = AgentBackend.Claude)
        compose.setContent {
            PervioTheme { ChatScreen(ui, on = ChatActions({}, {}, {}, {}, { _, _ -> }, {}, {}, {}, {}, {}, pairUp = source(), openGroup = { g, focus -> events += "group:${g.id}:$focus" })) }
        }
        compose.onAllNodesWithTag("group-back").assertCountEquals(0)
        compose.onAllNodesWithTag("via-label", useUnmergedTree = true).assertCountEquals(0)
        compose.onNodeWithTag("chat-plus").performClick()
        compose.onNodeWithTag("attach-group").assert(hasText(words(R.string.group_open))).performClick()
        compose.onNodeWithTag("group-create").assertIsDisplayed()
        compose.onNodeWithTag("group-partner-newclaude").performScrollTo().performClick()
        compose.onNodeWithTag("group-create-start").performClick()
        compose.waitUntil(5_000) { events.isNotEmpty() }
        assertEquals(listOf("parallel:true:Claude:"), made)
        // The page of the group just made is what follows.
        assertEquals(listOf("group:g1:null"), events)
    }
}
