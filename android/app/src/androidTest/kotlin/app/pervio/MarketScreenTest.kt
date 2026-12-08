package app.pervio

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.pervio.core.chat.Engines
import app.pervio.core.sessions.AgentBackend
import app.pervio.core.workflow.MarketItem
import app.pervio.core.workflow.ServerTemplate
import app.pervio.core.workflow.WorkflowAction
import app.pervio.core.workflow.WorkflowDisplay
import app.pervio.core.workflow.WorkflowSchedule
import app.pervio.core.workflow.WorkflowShare
import app.pervio.core.workflow.WorkflowSpec
import app.pervio.core.workflow.WorkflowStep
import app.pervio.core.workflow.marketItem
import app.pervio.core.workflow.publicationNotice
import app.pervio.ui.MarketActions
import app.pervio.ui.MarketDetailActions
import app.pervio.ui.MarketDetailScreen
import app.pervio.ui.MarketScreen
import app.pervio.ui.MarketUi
import app.pervio.ui.PervioTheme
import app.pervio.ui.PlaybookScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The workflow market as pages: the two shelves with what each row's key says
 * and why, a workflow pasted in and what its page locks until it has been
 * read, the one question asked before a run, and a playbook. The states are
 * handed in; what the keys do to a real computer is in SandboxSmokeTest, and
 * the rules behind the words in MarketTest.
 */
@RunWith(AndroidJUnit4::class)
class MarketScreenTest {
    @get:Rule val compose = createComposeRule()

    private val events = mutableListOf<String>()
    private fun words(id: Int, vararg args: Any): String = InstrumentationRegistry.getInstrumentation().targetContext.getString(id, *args)
    private fun settle() { androidx.test.espresso.Espresso.closeSoftKeyboard(); compose.waitForIdle() }
    private val now = System.currentTimeMillis() / 1000

    private fun step(id: String = "a", backend: AgentBackend = AgentBackend.Claude) = WorkflowStep(id, backend, prompt = "p")
    private val publishing = step("digest").copy(publishEnabled = true)

    private val digest = ServerTemplate("paper-digest.json", "论文晨报", ok = true, steps = 20, summary = "每天一期论文精读", mtime = now - 3600,
        spec = WorkflowSpec("论文晨报", "~", listOf(step("fetch").copy(command = "fetch"), publishing)), suggestedTime = "12:30")
    private val github = ServerTemplate("github-daily.json", "GitHub 热点日报", ok = true, steps = 5, spec = WorkflowSpec("GitHub 热点日报", "~", listOf(publishing)), suggestedTime = "07:30")
    private val audit = ServerTemplate("deep-audit.json", "Deep code audit", ok = true, steps = 4, summary = "A whole-repository review", mtime = now - 86400,
        spec = WorkflowSpec("Deep code audit", "~", listOf(step("scan").copy(command = "git ls-files"), step("audit").copy(dependsOn = listOf("scan")))))
    private val broken = ServerTemplate("broken.json", "broken", ok = false, error = "line 3: expected a comma")
    private val playbook = ServerTemplate("background.json", "取背景", ok = true, summary = "把相关项目的记忆读一遍", kind = "playbook", body = "# 取背景\n\n1. 先读记忆\n2. 再列出相关项目", mtime = now - 7200)
    private val all = listOf(audit, digest, github, broken, playbook)

    private var ui by mutableStateOf(MarketUi())
    private fun show(first: MarketUi) {
        ui = first
        compose.setContent {
            PervioTheme {
                MarketScreen(ui, MarketActions(back = { events += "back" }, refresh = { events += "refresh" }, build = { events += "build" },
                    openTemplate = { events += "open ${it.file}" }, openPlaybook = { events += "playbook ${it.file}" }, usePlaybook = { events += "use ${it.file}" },
                    subscribe = { events += "subscribe ${it.id}" }, deleteTemplate = { events += "delete ${it.file}" }, imported = { events += "imported ${it.id} ${it.title}" },
                    dismissError = { ui = ui.copy(actionError = null) }))
            }
        }
    }

    // A row's words are its own when the page is read as a person hears it, and its children's when read part by part: either way.
    private fun row(name: String) = hasTestTag("market-row") and (hasText(name) or hasAnyDescendant(hasText(name)))
    /** The list makes only the rows in sight: one further down is brought up before it is looked at. */
    private fun bring(what: androidx.compose.ui.test.SemanticsMatcher) = compose.onNodeWithTag("market-list").performScrollToNode(what)
    private fun inRow(name: String, tag: String) = hasTestTag(tag) and hasAnyAncestor(row(name))

    // ---- the shelves

    @Test fun whatKeepsDatedIssuesIsOnTheFirstShelf_andEveryRowSaysWhatItIs() {
        show(MarketUi("mini", "~/app", all))
        compose.onNodeWithTag("market-intro").assertTextEquals(words(R.string.mk_intro))
        compose.onNode(hasText(words(R.string.mk_shelf_publications)) and hasAnyAncestor(hasTestTag("market-shelf-pub")), useUnmergedTree = true).assertExists()
        // The two that publish wear the chip and offer the subscription, each at its own hour.
        for ((name, time) in listOf("论文晨报" to "12:30", "GitHub 热点日报" to "07:30")) {
            bring(row(name))
            compose.onNode(hasText(words(R.string.wf_publication_badge)) and hasAnyAncestor(row(name)), useUnmergedTree = true).assertExists()
            compose.onNode(inRow(name, "market-subscribe"), useUnmergedTree = true).assertTextEquals(words(R.string.mk_subscribe_daily, time)).assertIsEnabled()
        }
        bring(row("论文晨报"))
        compose.onNode(hasText("每天一期论文精读") and hasAnyAncestor(row("论文晨报")), useUnmergedTree = true).assertExists()
        compose.onNode(inRow("论文晨报", "market-row-steps"), useUnmergedTree = true).assertTextEquals("20 steps")
        bring(hasTestTag("market-shelf-cap"))
        compose.onNode(hasText(words(R.string.mk_shelf_capabilities)) and hasAnyAncestor(hasTestTag("market-shelf-cap")), useUnmergedTree = true).assertExists()
        // A workflow that is run when wanted: no chip, no key — it opens in the editor.
        bring(row("Deep code audit"))
        compose.onAllNodes(inRow("Deep code audit", "market-subscribe"), useUnmergedTree = true).assertCountEquals(0)
        compose.onAllNodes(hasText(words(R.string.wf_publication_badge)) and hasAnyAncestor(row("Deep code audit")), useUnmergedTree = true).assertCountEquals(0)
        // A file that did not parse stays in sight, with what was wrong.
        bring(row("broken"))
        compose.onNode(inRow("broken", "market-row-error"), useUnmergedTree = true).assertTextEquals("line 3: expected a comma")
        // A playbook says it is one, says how long it is, and has its one verb on the row.
        bring(row("取背景"))
        compose.onNode(inRow("取背景", "market-row-playbook"), useUnmergedTree = true).assertTextEquals(words(R.string.mk_chip_playbook))
        compose.onNode(hasText(words(R.string.mk_char_count, playbook.body!!.length)) and hasAnyAncestor(row("取背景")), useUnmergedTree = true).assertExists()
        compose.onNode(inRow("取背景", "market-use-playbook"), useUnmergedTree = true).assertTextEquals(words(R.string.mk_use_in_chat))
        // Every row is one of the person's own.
        compose.onNode(hasText(words(R.string.mk_chip_mine)) and hasAnyAncestor(row("取背景")), useUnmergedTree = true).assertExists()
        bring(hasText(words(R.string.mk_cap_footer_mixed)))
    }

    @Test fun aRowOpensWhatItIs_andAWorkflowsFileCanBeRemovedAfterBeingAskedAbout() {
        show(MarketUi("mini", "~/app", all))
        bring(row("Deep code audit")); compose.onNode(row("Deep code audit")).performClick()
        bring(row("取背景")); compose.onNode(row("取背景")).performClick()
        compose.onNode(inRow("取背景", "market-use-playbook"), useUnmergedTree = true).performClick()
        bring(row("broken")); compose.onNode(row("broken")).performClick()   // nothing to open
        assertEquals(listOf("open deep-audit.json", "playbook background.json", "use background.json"), events)
        bring(hasTestTag("market-build")); compose.onNodeWithTag("market-build").performClick()
        assertEquals("build", events.last())
        // Held down: the file can go — the question names it and says it is the only copy.
        bring(row("论文晨报")); compose.onNode(row("论文晨报")).performTouchInput { longClick() }
        compose.onNodeWithTag("market-row-delete").performClick()
        compose.onNodeWithTag("market-delete-prompt").assertTextEquals(words(R.string.mk_delete_template_confirm, "论文晨报"))
        compose.onNodeWithTag("market-delete-cancel").performClick()
        assertTrue(events.none { it.startsWith("delete") })
        bring(row("broken")); compose.onNode(row("broken")).performTouchInput { longClick() }
        compose.onNodeWithTag("market-row-delete").performClick()
        compose.onNodeWithTag("market-delete-confirm").performClick()
        assertEquals("delete broken.json", events.last())
        compose.onAllNodesWithTag("market-delete-prompt").assertCountEquals(0)
        // A playbook is not removed from here.
        bring(row("取背景")); compose.onNode(row("取背景")).performTouchInput { longClick() }
        compose.onAllNodesWithTag("market-row-delete").assertCountEquals(0)
    }

    @Test fun theSubscribeKeySaysWhereThingsStand_andWhyWhenItIsOff() {
        val item = digest.marketItem!!
        fun key() = compose.onNode(inRow("论文晨报", "market-subscribe"), useUnmergedTree = true)
        fun note() = compose.onAllNodes(inRow("论文晨报", "market-subscribe-note"), useUnmergedTree = true)
        // The first read is still out: subscribing blind could make a second daily schedule.
        show(MarketUi("mini", "~/app", listOf(digest), loading = true))
        key().assertTextEquals(words(R.string.mk_subscribe_daily, "12:30")).assertIsNotEnabled()
        // It came back, and nothing runs under the name.
        compose.runOnUiThread { ui = ui.copy(loading = false) }
        key().assertIsEnabled().performClick()
        assertEquals("subscribe tpl-paper-digest.json", events.last())
        compose.runOnUiThread { ui = ui.copy(busy = setOf(item.id)) }
        key().assertTextEquals(words(R.string.mk_subscribing)).assertIsNotEnabled()
        // Subscribed: the computer has a schedule of that name and this is the only row that could own it.
        compose.runOnUiThread { ui = ui.copy(busy = emptySet(), schedules = listOf(WorkflowSchedule("s1", "论文晨报", "12:30"))) }
        key().assertTextEquals(words(R.string.mk_subscribed)).assertIsNotEnabled()
        note().assertCountEquals(0)
        // Two files called the same: the schedule cannot be said to be either's, and the row says what gets out of it.
        val twin = digest.copy(file = "paper-digest-copy.json")
        compose.runOnUiThread { ui = ui.copy(templates = listOf(digest, twin)) }
        compose.onAllNodes(hasTestTag("market-subscribe") and hasText(words(R.string.mk_blocked_name_conflict)), useUnmergedTree = true).assertCountEquals(2)
        compose.onAllNodes(hasTestTag("market-subscribe-note") and hasText(words(R.string.mk_note_name_taken, "论文晨报", 2)), useUnmergedTree = true).assertCountEquals(2)
        // …but one made from this page a moment ago needs no working out.
        compose.runOnUiThread { ui = ui.copy(made = setOf(item.id)) }
        compose.onAllNodes(hasTestTag("market-subscribe") and hasText(words(R.string.mk_subscribed)), useUnmergedTree = true).assertCountEquals(1)
        // A workflow with no name of its own would be scheduled under the name every nameless one gets.
        val nameless = digest.copy(spec = digest.spec!!.copy(name = ""))
        compose.runOnUiThread { ui = ui.copy(templates = listOf(nameless), made = emptySet(), schedules = listOf(WorkflowSchedule("s2", "Scheduled workflow", "06:30"))) }
        key().assertTextEquals(words(R.string.mk_blocked_name_first)).assertIsNotEnabled()
        note().assertCountEquals(1)
        compose.onNode(inRow("论文晨报", "market-subscribe-note"), useUnmergedTree = true).assertTextEquals(words(R.string.mk_note_unnamed, "Scheduled workflow"))
        // The computer has no such agent: a subscription would only schedule failures.
        compose.runOnUiThread { ui = ui.copy(templates = listOf(digest), schedules = emptyList(), engines = Engines(claude = "", codex = "/opt/codex", cursor = "", tmux = "")) }
        key().assertTextEquals(words(R.string.mk_blocked_agent, "claude")).assertIsNotEnabled()
        compose.onNode(inRow("论文晨报", "market-subscribe-note"), useUnmergedTree = true).assertTextEquals(words(R.string.mk_note_agent, "Claude Code", "claude"))
        // The read failed: nothing can be judged, and the page says so.
        compose.runOnUiThread { ui = ui.copy(engines = null, loadError = "Couldn't load your templates.") }
        key().assertIsNotEnabled()
        compose.onNodeWithTag("market-error").assertTextEquals("Couldn't load your templates.")
    }

    @Test fun whileTheLibraryIsReadThePageSaysSo_andWhatAKeyDidIsSaid() {
        show(MarketUi("mini", "~/app", loading = true))
        compose.onNodeWithTag("market-loading").assertExists()
        compose.onAllNodesWithTag("market-row").assertCountEquals(0)
        compose.runOnUiThread { ui = ui.copy(loading = false) }
        compose.onAllNodesWithTag("market-loading").assertCountEquals(0)
        // An empty library: the shelves stand, and the page says how a first template comes to be.
        bring(hasText(words(R.string.mk_cap_footer_empty)))
        compose.runOnUiThread { ui = ui.copy(toast = words(R.string.wf_first_issue_tomorrow, "12:30")) }
        compose.onNodeWithTag("action-toast").assertTextEquals(words(R.string.wf_first_issue_tomorrow, "12:30"))
        compose.runOnUiThread { ui = ui.copy(toast = null, actionError = "Couldn't subscribe.") }
        compose.onNodeWithTag("action-error").assertTextEquals("Couldn't subscribe.")
        compose.onNodeWithTag("action-error-ok").performClick()
        compose.onAllNodesWithTag("action-error").assertCountEquals(0)
    }

    @Test fun aPastedWorkflowIsReadBeforeItIsTaken_andWhatIsNotOneIsRefusedInWords() {
        show(MarketUi("mini", "~/app", all))
        compose.onNodeWithTag("market-import").performClick()
        compose.onNodeWithTag("import-sheet").assertExists()
        compose.onNodeWithTag("import-review").assertIsNotEnabled()
        compose.onNodeWithTag("import-text").performTextInput("not a workflow")
        settle()
        compose.onNodeWithTag("import-review").assertIsEnabled().performClick()
        compose.onNodeWithTag("import-error").assertTextEquals("Couldn't read a workflow from that JSON — expected a market item or a spec with steps.")
        assertTrue(events.isEmpty())
        // Typing again takes the complaint away; a step that leans on one that is not there is said so.
        compose.onNodeWithTag("import-text").performTextClearance()
        compose.onNodeWithTag("import-text").performTextInput("""{"steps": [{"id": "a", "dependsOn": ["ghost"]}]}""")
        settle()
        compose.onAllNodesWithTag("import-error").assertCountEquals(0)
        compose.onNodeWithTag("import-review").performClick()
        compose.onNodeWithTag("import-error").assertTextEquals("A step depends on an id that doesn't exist.")
        // A whole item, as another phone copied it: taken, and the sheet goes.
        val shared = WorkflowShare.exportJson(WorkflowSpec("nightly build", "/Users/someone/code", listOf(step("build").copy(command = "make"))), id = "shared-abc12345")
        compose.onNodeWithTag("import-text").performTextClearance()
        compose.onNodeWithTag("import-text").performTextInput(shared)
        settle()
        compose.onNodeWithTag("import-review").performClick()
        compose.waitUntil(5_000) { events.isNotEmpty() }
        assertEquals(listOf("imported shared-abc12345 nightly build"), events)
        compose.onAllNodesWithTag("import-sheet").assertCountEquals(0)
    }

    // ---- one workflow's own page

    private var copied: String? = null
    private fun detail(item: MarketItem, first: MarketUi = MarketUi("mini", "~/app"), dirs: List<String> = listOf("~/app")) {
        ui = first.copy(item = item)
        compose.setContent {
            val clipboard = object : ClipboardManager {
                override fun getText() = copied?.let { androidx.compose.ui.text.AnnotatedString(it) }
                override fun setText(annotatedString: androidx.compose.ui.text.AnnotatedString) { copied = annotatedString.text }
            }
            androidx.compose.runtime.CompositionLocalProvider(LocalClipboardManager provides clipboard) {
                PervioTheme {
                    MarketDetailScreen(ui, item, dirs, MarketDetailActions(back = { events += "back" }, subscribe = { events += "subscribe ${it.id}" }, runIssueNow = { events += "issue ${it.id}" },
                        install = { events += "install ${it.templateFile}" }, run = { events += "run in ${it.dir}" }, customize = { events += "customize ${it.id} ${it.suggestedTime}" },
                        dismissError = { ui = ui.copy(actionError = null) }))
                }
            }
        }
    }

    @Test fun aWorkflowThatOnlyReadsSaysSo_andIsInstalledOrRunFromItsPage() {
        val item = MarketItem("shared-1a2b3c4d", "Repo tour", "someone", "Walks a repository and says what is where.", listOf("code", "read-only"),
            WorkflowSpec("Repo tour", "~", listOf(step("scan").copy(command = "git ls-files | head -200"), step("tour").copy(prompt = "Describe:\n{{scan.output}}", dependsOn = listOf("scan"), perm = "plan"))))
        detail(item, dirs = listOf("~/app", "~/other"))
        compose.onNodeWithTag("page-title").assertTextEquals("Repo tour")
        compose.onNodeWithTag("market-author", useUnmergedTree = true).assertTextEquals("by someone")
        // A shell line is told on even here: the workflow "reads" only as far as that line does.
        compose.onAllNodesWithTag("market-read-only", useUnmergedTree = true).assertCountEquals(0)
        compose.onNodeWithTag("market-warning", useUnmergedTree = true).assertTextEquals("• A step runs a shell command on your server (no agent) — read it before running.")
        compose.onAllNodesWithTag("market-acknowledge").assertCountEquals(0)
        // Each step as it is written, and how it would run.
        compose.onAllNodesWithTag("market-step").assertCountEquals(2)
        compose.onNode(hasTestTag("market-step-command") and hasText("$ git ls-files | head -200"), useUnmergedTree = true).performScrollTo().assertExists()
        compose.onNode(hasTestTag("market-step-mode") and hasText("shell"), useUnmergedTree = true).assertExists()
        compose.onNode(hasTestTag("market-step-mode") and hasText("plan"), useUnmergedTree = true).assertExists()
        compose.onNode(hasText("needs: scan"), useUnmergedTree = true).assertExists()
        // Install, Run and the editor; the note says what the first two do.
        compose.onNodeWithTag("detail-install").performScrollTo().assert(hasText(words(R.string.mk_install))).assertIsEnabled().performClick()
        assertEquals("install shared-1a2b3c4d.json", events.last())
        compose.onNodeWithTag("detail-note", useUnmergedTree = true).assertTextEquals(words(R.string.mk_install_detail_note))
        compose.runOnUiThread { ui = ui.copy(busy = setOf(item.id)) }
        compose.onNodeWithTag("detail-install").assert(hasText(words(R.string.mk_installing))).assertIsNotEnabled()
        compose.runOnUiThread { ui = ui.copy(busy = emptySet(), installed = setOf("shared-1a2b3c4d.json")) }
        compose.onNodeWithTag("detail-install").assert(hasText(words(R.string.mk_installed))).assertIsNotEnabled()
        compose.onNodeWithTag("detail-customize").performScrollTo().performClick()
        assertEquals("customize shared-1a2b3c4d null", events.last())
        // Run asks one thing: which folder. It starts as the person's own, and an empty one is refused.
        compose.onNodeWithTag("detail-run").performScrollTo().performClick()
        compose.onNodeWithTag("run-dir").assertTextEquals("~/app")
        compose.onNodeWithTag("run-footer").assertTextEquals(words(R.string.mk_run_ready, "mini"))
        compose.onNodeWithTag("run-dir").performTextClearance()
        settle()
        compose.onNodeWithTag("run-footer").assertTextEquals(words(R.string.mk_run_empty_dir))
        compose.onNodeWithTag("run-go").assertIsNotEnabled()
        compose.onNodeWithTag("run-dir-change").performClick()
        compose.onAllNodesWithTag("run-dir-choice").assertCountEquals(2)
        compose.onNode(hasTestTag("run-dir-choice") and hasText("~/other")).performClick()
        compose.onNodeWithTag("run-dir").assertTextEquals("~/other")
        compose.onNodeWithTag("run-go").assertIsEnabled().performClick()
        assertEquals("run in ~/other", events.last())
        compose.onAllNodesWithTag("run-sheet").assertCountEquals(0)
        // What Copy hands on names none of the folders it was run in, and reads back as this workflow.
        compose.onNodeWithTag("market-copy").performClick()
        val back = (MarketItem.import(copied!!) as MarketItem.Imported.Ok).item
        assertEquals(item, back)
    }

    @Test fun nothingAboutAWorkflowWithNoLimitsUnlocksUntilItsStepsHaveBeenRead() {
        val item = MarketItem("shared-9z8y7x6w", "Nightly fixer", "someone", "", emptyList(), WorkflowSpec("Nightly fixer", "~", listOf(
            step("fix").copy(perm = "bypassPermissions", verify = "make test", dir = "~/.ssh", allowNetwork = true))))
        detail(item)
        compose.onAllNodesWithTag("market-warning", useUnmergedTree = true).assertCountEquals(4)
        compose.onNode(hasTestTag("market-warning") and hasText("• A step runs Claude in Bypass (yolo) mode — it can run anything without asking."), useUnmergedTree = true).assertExists()
        // Where it runs and the line that checks it are said on the step: the two places to look on something brought in.
        compose.onNode(hasText("runs in: ~/.ssh"), useUnmergedTree = true).performScrollTo().assertExists()
        compose.onNode(hasText("verify: make test"), useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("market-acknowledge").performScrollTo().assertIsOff()
        for (tag in listOf("detail-install", "detail-run", "detail-customize")) compose.onNodeWithTag(tag).performScrollTo().assertIsNotEnabled().performClick()
        assertTrue(events.isEmpty())
        compose.onAllNodesWithTag("run-sheet").assertCountEquals(0)
        compose.onNodeWithTag("detail-note", useUnmergedTree = true).assertTextEquals("Acknowledge the risk above to continue.")
        compose.onNodeWithTag("market-acknowledge").performScrollTo().performClick()
        for (tag in listOf("detail-install", "detail-run", "detail-customize")) compose.onNodeWithTag(tag).performScrollTo().assertIsEnabled()
        compose.onNodeWithTag("detail-note", useUnmergedTree = true).assertTextEquals(words(R.string.mk_install_detail_note))
    }

    @Test fun aPublicationIsSubscribedToFromItsPage_andSaysHowItsReportIsShown() {
        val item = MarketItem("shared-5e6f7a8b", "Issue digest", "someone", "New issues, every morning.", emptyList(), WorkflowSpec("Issue digest", "~", listOf(
            step("fetch").copy(command = "gh issue list"), step("write").copy(dependsOn = listOf("fetch"), publishEnabled = true)),
            display = WorkflowDisplay(collapseSections = listOf("Closed", "Stale")), actions = listOf(WorkflowAction("#(\\d+)", listOf("open"), "gh issue view {1}"))), suggestedTime = "08:15")
        detail(item, MarketUi("mini", "~/app", loading = true))
        // Where its issues are kept, what is folded, how many buttons its report has.
        for (chip in listOf(words(R.string.mk_chip_publish, item.spec.publicationNotice!!.archiveDir), words(R.string.mk_chip_fold, "Closed" + words(R.string.mk_list_separator) + "Stale"), words(R.string.mk_chip_actions, 1)))
            compose.onNode(hasText(chip) and hasAnyAncestor(hasTestTag("market-presentation")), useUnmergedTree = true).assertExists()
        // The first read is out: it waits.
        compose.onNodeWithTag("detail-subscribe").performScrollTo().assert(hasText(words(R.string.mk_subscribe))).assertIsNotEnabled()
        compose.runOnUiThread { ui = ui.copy(loading = false) }
        compose.onNodeWithTag("detail-subscribe").assertIsEnabled().performClick()
        assertEquals("subscribe shared-5e6f7a8b", events.last())
        compose.onNodeWithTag("detail-note", useUnmergedTree = true).assertTextEquals(words(R.string.mk_subscribe_detail_note, "08:15"))
        compose.onAllNodesWithTag("detail-issue-now").assertCountEquals(0)
        // Subscribed: the key says so, and an issue can be had now.
        compose.runOnUiThread { ui = ui.copy(made = setOf(item.id), schedules = listOf(WorkflowSchedule("s1", "Issue digest", "08:15"))) }
        compose.onNodeWithTag("detail-subscribe").assert(hasText(words(R.string.mk_subscribed))).assertIsNotEnabled()
        compose.onNodeWithTag("detail-issue-now").performScrollTo().assert(hasText(words(R.string.mk_run_issue_now))).performClick()
        assertEquals("issue shared-5e6f7a8b", events.last())
        compose.onNodeWithTag("detail-customize").performScrollTo().performClick()
        assertEquals("customize shared-5e6f7a8b 08:15", events.last())
        // A schedule of that name that some other row may own: off, never called "Subscribed", and the note says why.
        compose.runOnUiThread { ui = ui.copy(made = emptySet(), templates = listOf(ServerTemplate("a.json", "Issue digest", ok = true, spec = item.spec), ServerTemplate("b.json", "Issue digest", ok = true, spec = item.spec))) }
        compose.onNodeWithTag("detail-subscribe").performScrollTo().assert(hasText(words(R.string.mk_blocked_name_conflict))).assertIsNotEnabled()
        compose.onNodeWithTag("detail-note", useUnmergedTree = true).assertTextEquals(words(R.string.mk_note_name_taken, "Issue digest", 3))
        compose.onAllNodesWithTag("detail-issue-now").assertCountEquals(0)
    }

    // ---- a playbook

    @Test fun aPlaybookIsReadWholeAndHasOneVerb() {
        compose.setContent { PervioTheme { PlaybookScreen(playbook, onUse = { events += "use" }, onBack = { events += "back" }) } }
        compose.onNodeWithTag("page-title").assertTextEquals("取背景")
        compose.onNodeWithTag("playbook-chars", useUnmergedTree = true).assertTextEquals(words(R.string.mk_char_count, playbook.body!!.length))
        compose.onNode(hasText(words(R.string.mk_playbook_nature)), useUnmergedTree = true).assertExists()
        compose.onNode(hasText(words(R.string.mk_playbook_explainer)), useUnmergedTree = true).assertExists()
        compose.onNode(hasText("先读记忆", substring = true) and hasAnyAncestor(hasTestTag("playbook-body")), useUnmergedTree = true).assertExists()
        compose.onAllNodesWithTag("playbook-smuggled").assertCountEquals(0)
        compose.onNodeWithTag("playbook-use").performScrollTo().assert(hasText(words(R.string.mk_use_in_chat))).performClick()
        compose.onNodeWithTag("playbook-footer", useUnmergedTree = true).assertTextEquals(words(R.string.mk_playbook_footer))
        compose.onNodeWithTag("playbook-back").performClick()
        assertEquals(listOf("use", "back"), events)
    }

    @Test fun aPlaybookFileThatCarriesStepsIsToldOn() {
        val carrying = playbook.copy(spec = WorkflowSpec("x", steps = listOf(step().copy(perm = "bypassPermissions"))))
        compose.setContent { PervioTheme { PlaybookScreen(carrying, onUse = {}, onBack = {}) } }
        compose.onNode(hasText(words(R.string.mk_playbook_smuggled)) and hasAnyAncestor(hasTestTag("playbook-smuggled")), useUnmergedTree = true).assertExists()
        compose.onNode(hasText("• A step runs Claude in Bypass (yolo) mode — it can run anything without asking.") and hasAnyAncestor(hasTestTag("playbook-smuggled")), useUnmergedTree = true).assertExists()
        assertNull(carrying.playbookLoadText(false)?.takeIf { it.contains("bypassPermissions") })
    }
}
