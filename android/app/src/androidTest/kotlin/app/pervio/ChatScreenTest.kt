package app.pervio

import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.performImeAction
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
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.pervio.core.chat.Conversation
import app.pervio.core.chat.ModelMenu
import app.pervio.core.chat.Usage
import app.pervio.core.sessions.AgentBackend
import app.pervio.ui.ChatConfig
import app.pervio.core.chat.PermissionAsk
import app.pervio.core.events.AgentEvent
import app.pervio.core.events.ToolCall
import app.pervio.ui.ChatActions
import app.pervio.ui.ChatNotice
import app.pervio.ui.ChatScreen
import app.pervio.ui.ChatUi
import app.pervio.ui.PervioTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The conversation page given states the sandbox cannot produce (its stand-in
 * agent never asks for anything and never fails): a stopped tool, a turn that
 * ended without an answer.
 */
@RunWith(AndroidJUnit4::class)
class ChatScreenTest {
    @get:Rule val compose = createComposeRule()

    /**
     * Let the keyboard go before a tap that follows typing. Typing raises it and
     * the page moves; a tap aimed while it is still moving lands where the key
     * was (measured 2026-11-26 in SandboxSmokeTest, and seen here as a tap that
     * did nothing once in a whole run).
     */
    private fun settle() {
        androidx.test.espresso.Espresso.closeSoftKeyboard()
        compose.waitForIdle()
    }

    private val answers = mutableListOf<Pair<String, Boolean>>()
    private var reconnects = 0
    private val opened = mutableListOf<ToolCall>()
    private val denials = mutableListOf<Pair<String, String>>()
    private val modes = mutableListOf<Boolean>()

    private val models = mutableListOf<String>()
    private val efforts = mutableListOf<String>()
    private val perms = mutableListOf<String>()
    private val agents = mutableListOf<AgentBackend>()
    private val codexModes = mutableListOf<Pair<String, String>>()
    private val fast = mutableListOf<String?>()
    private val planEvents = mutableListOf<String>()
    private val stopped = mutableListOf<String>()
    private var historyLoads = 0
    private val picked = mutableListOf<String>()
    private val deletedRows = mutableListOf<String>()
    private val names = mutableListOf<String>()
    private var deletedCurrent = 0
    private val restated = mutableListOf<String>()
    private val branched = mutableListOf<String>()
    private val picks = mutableListOf<String>()
    private val removed = mutableListOf<String>()
    private var sends = 0
    private val menu = ModelMenu().taking("""{"chat": {"claude": [{"id": "claude-opus-5-5", "note": "newest opus"}, {"id": "claude-fable-5-2", "note": "newest fable"}],
        "codex": [{"id": "gpt-6.1-sol", "note": "frontier", "efforts": ["low", "high", "ultra"], "fast": {"id": "priority", "name": "Fast", "description": "2x speed, increased usage"}},
                  {"id": "gpt-5.6-luna", "note": "affordable", "efforts": ["low", "max"]}],
        "claudeEfforts": ["low", "medium", "high", "xhigh", "max"], "codexDefaultModel": "gpt-5.6-luna"}}""")!!

    private fun show(ui: ChatUi) = compose.setContent {
        PervioTheme {
            ChatScreen(ui, menu = menu, on = ChatActions(back = {}, draft = {}, send = {}, stop = {}, answer = { ask: PermissionAsk, allow: Boolean -> answers += ask.requestId to allow },
                runMode = { modes += it }, permissionMode = { perms += it }, agent = { agents += it }, reconnect = { reconnects++ }, dismissNotice = {}, tool = { opened += it },
                deny = { ask: PermissionAsk, reason: String -> denials += ask.requestId to reason },
                model = { models += it }, effort = { efforts += it }, codexMode = { s, r -> codexModes += s to r }, codexFast = { fast += it },
                approvePlan = { planEvents += "proceed" }, refinePlan = { planEvents += "refine:$it" }, dismissPlan = { planEvents += "later" },
                stopTask = { stopped += it },
                loadHistory = { historyLoads++ }, switchTo = { picked += it.id }, deleteSession = { deletedRows += it.id },
                rename = { names += it }, deleteCurrent = { deletedCurrent++ },
                restate = { restated += it.text }, branch = { branched += it.text },
                attachPhoto = { picks += "photo" }, attachFile = { picks += "file" }, removeAttachment = { removed += it.name }, cancelUpload = { picks += "stop" },
                browse = { picks += "browse:$it" }, takeServerFile = { picks += "take:$it" }, closeFiles = { picks += "close" },
                context = source, attachContext = { path, session -> picks += "context:$path:${session.id}" },
                attachMany = { path, sessions, docs -> picks += "many:$path:${sessions.map { it.id }}:$docs" },
                attachDirectory = { picks += "dir:$it" }, stopUsingDir = { picks += "stop-dir:$it" }))
        }
    }

    private val asking = Conversation().userSays("clean the build folder")
        .apply(AgentEvent.TextDelta("I will remove it."))
        .apply(AgentEvent.ToolUse(ToolCall("Bash", "Bash  rm -rf build", command = "rm -rf build", toolUseId = "t1")))
        .apply(AgentEvent.PermissionRequest("req-7", ToolCall("Bash", "Bash  rm -rf build", command = "rm -rf build", toolUseId = "t1")))

    @Test fun aStoppedToolShowsWhatItWouldRunAndAllowAnswersIt() {
        show(ChatUi(conversation = asking, title = "clean the build folder", busy = true))
        // On screen, not merely built: a sheet that never opened was once found by name all the same.
        compose.onNodeWithTag("approval-sheet").assertIsDisplayed()
        // The command is shown twice now — on the reply's own row, and here in
        // the sheet, which is the one being asked about.
        compose.onNode(hasText("rm -rf build") and hasAnyAncestor(hasTestTag("approval-sheet"))).assertIsDisplayed()
        compose.onNodeWithTag("approval-allow").assertIsDisplayed().performClick()
        assertEquals(listOf("req-7" to true), answers)
    }

    /**
     * Deny is two steps, as on the iOS sheet: the first asks for a reason the
     * agent will read, and only the second refuses. Nothing is answered by
     * the first tap, and Back leaves the question open.
     */
    @Test fun denyAsksForAReasonAndTheSecondTapRefusesWithIt() {
        show(ChatUi(conversation = asking, title = "t", busy = true))
        compose.onNodeWithTag("approval-deny").assertIsDisplayed().performClick()
        assertEquals("the first tap answers nothing", emptyList<Pair<String, String>>(), denials)
        assertEquals(emptyList<Pair<String, Boolean>>(), answers)
        compose.onNodeWithTag("approval-back").assertIsDisplayed().performClick()
        compose.onNodeWithTag("approval-allow").assertIsDisplayed()
        compose.onNodeWithTag("approval-deny").performClick()
        compose.onNodeWithTag("approval-reason").performTextInput("not on the release branch")
        // Typing raises the keyboard, and the sheet moves up with it. A tap aimed
        // while it is still moving lands where the key was (seen once in five
        // runs, 2026-11-26): let the keyboard go first.
        androidx.test.espresso.Espresso.closeSoftKeyboard()
        compose.waitForIdle()
        compose.onNodeWithTag("approval-deny-confirm").assertIsDisplayed().performClick()
        assertEquals(listOf("req-7" to "not on the release branch"), denials)
        assertEquals("and it was not allowed on the way", emptyList<Pair<String, Boolean>>(), answers)
    }

    @Test fun denyWithoutAReasonRefusesToo() {
        show(ChatUi(conversation = asking, title = "t", busy = true))
        compose.onNodeWithTag("approval-deny").performClick()
        compose.onNodeWithTag("approval-deny-confirm").performClick()
        assertEquals(listOf("req-7" to ""), denials)
    }

    // ---- attachments

    private val notes = app.pervio.core.chat.Attachment("notes.md", "/home/u/.pervio/uploads/0123456789abcdef0123456789abcdef-notes.md")
    private val shot = app.pervio.core.chat.Attachment("image-ab12cd.jpg", "/home/u/.pervio/uploads/fedcba9876543210fedcba9876543210-image-ab12cd.jpg", isImage = true)

    @Test fun thePlusBesideTheFieldOffersAPhotoOrAFile() {
        show(ChatUi())
        compose.onNodeWithTag("chat-plus").performClick()
        compose.onNodeWithTag("attach-photo").assertIsDisplayed().performClick()
        compose.onNodeWithTag("chat-plus").performClick()
        compose.onNodeWithTag("attach-file").assertIsDisplayed().performClick()
        assertEquals(listOf("photo", "file"), picks)
    }

    @Test fun whatTheMessageWillCarryWaitsAboveTheFieldAndCanBeDropped() {
        show(ChatUi(attachments = listOf(shot, notes)))
        compose.onAllNodesWithTag("attachment-chip").fetchSemanticsNodes().let { assertEquals(2, it.size) }
        compose.onNodeWithText("notes.md").assertIsDisplayed()       // by the name the person knows it by
        compose.onNodeWithText("image-ab12cd.jpg").assertIsDisplayed()
        compose.onAllNodesWithTag("attachment-remove")[1].performClick()
        assertEquals(listOf("notes.md"), removed)
    }

    @Test fun aFileOnItsWaySaysHowFarAndCanBeStopped() {
        show(ChatUi(uploading = 0.42f, attachments = listOf(notes)))
        compose.onNodeWithText(words(R.string.attach_uploading, 42)).assertIsDisplayed()
        compose.onNodeWithTag("attachment-stop").performClick()
        assertEquals(listOf("stop"), picks)
    }

    @Test fun aSentMessageShowsWhatItCarriedAsChips_andOneThatWasOnlyAttachmentsHasNoEmptyBubble() {
        val c = Conversation(sessionId = "s").userSays("what is in these?", chips = listOf("🖼 image-ab12cd.jpg", "📎 notes.md"), wire = "…").apply(AgentEvent.TextDelta("A photo and some notes.")).streamEnded()
            .userSays("", chips = listOf("📎 more.txt"), wire = "…").apply(AgentEvent.TextDelta("ok")).streamEnded()
        show(ChatUi(conversation = c))
        assertEquals(3, compose.onAllNodesWithTag("message-chip").fetchSemanticsNodes().size)
        compose.onNodeWithText("what is in these?").assertIsDisplayed()
        assertEquals("only the message that had words has a bubble", 1, compose.onAllNodesWithTag("user-message").fetchSemanticsNodes().size)
    }

    // ---- the computer's own files

    private val folder = app.pervio.core.chat.ServerFs.Listing("/home/u/app", listOf(
        app.pervio.core.chat.ServerFs.Entry("docs", isDir = true), app.pervio.core.chat.ServerFs.Entry("README.md", isDir = false, size = 2100)), total = 2)

    @Test fun thePlusAlsoOpensTheComputersFiles() {
        show(ChatUi())
        compose.onNodeWithTag("chat-plus").performClick()
        compose.onNodeWithTag("attach-server").performClick()
        assertEquals("the conversation's own folder", listOf("browse:null"), picks)
    }

    @Test fun aFolderOpensAndAFileIsTakenAndTheWayUpIsOffered() {
        show(ChatUi(files = folder))
        compose.onNodeWithTag("files-sheet").assertIsDisplayed()
        compose.onNodeWithText("docs").performClick()
        compose.onNodeWithText("README.md").performClick()
        compose.onNodeWithTag("files-up").performClick()
        assertEquals(listOf("browse:/home/u/app/docs", "take:/home/u/app/README.md", "browse:/home/u"), picks)
        compose.onNodeWithText("2 KB").assertIsDisplayed()
    }

    @Test fun atTheFenceThereIsNoWayUp_andARefusalSaysWhy() {
        show(ChatUi(files = folder.copy(atRoot = true, error = "binary")))
        compose.onNodeWithTag("files-up").performClick()
        assertEquals("at the fence the way up does nothing", emptyList<String>(), picks)
        compose.onNodeWithTag("files-error").assertTextEquals(words(R.string.fs_binary))
        // The folder that was showing is still there to pick another file from.
        compose.onNodeWithText("README.md").assertIsDisplayed()
    }

    @Test fun namesThatBeginWithADotAreKeptBackUntilAskedFor_andTheFolderItselfCanBeHandedOver() {
        val withHidden = folder.copy(entries = folder.entries + listOf(
            app.pervio.core.chat.ServerFs.Entry(".git", isDir = true), app.pervio.core.chat.ServerFs.Entry("link", isDir = true, link = "/srv/elsewhere")))
        show(ChatUi(files = withHidden))
        compose.onNodeWithText(".git").assertDoesNotExist()
        compose.onNodeWithTag("files-link", useUnmergedTree = true).assertTextEquals("/srv/elsewhere")   // a link says where it leads before it is tapped
        compose.onNodeWithTag("files-hidden").performScrollTo().performClick()
        compose.onNodeWithText(".git").assertIsDisplayed()
        compose.onNodeWithTag("files-handoff").performScrollTo().performClick()
        assertEquals(listOf("dir:/home/u/app"), picks)
    }

    @Test fun aFolderWithOnlyHiddenNamesSaysSo_andAnEmptyOneSaysItIsEmpty() {
        show(ChatUi(files = folder.copy(entries = listOf(app.pervio.core.chat.ServerFs.Entry(".env", isDir = false, size = 10)))))
        compose.onNodeWithTag("files-empty").assertTextEquals(words(R.string.fs_only_hidden))
    }

    @Test fun anEmptyFolderSaysItIsEmpty_butNotWhileItCouldNotBeRead() {
        show(ChatUi(files = folder.copy(entries = emptyList(), error = "permission")))
        compose.onNodeWithTag("files-empty").assertDoesNotExist()
        compose.onNodeWithTag("files-error").assertTextEquals(words(R.string.fs_permission))
    }

    // ---- folders handed to the conversation

    @Test fun aFolderAndAPhotoWaitAboveTheFieldEachWithItsOwnMark() {
        val picture = android.graphics.Bitmap.createBitmap(8, 8, android.graphics.Bitmap.Config.ARGB_8888)
        show(ChatUi(attachments = listOf(app.pervio.core.chat.Attachments.directory("/w/site"), shot), thumbs = mapOf(shot.path to picture)))
        compose.onNodeWithText("📁 site").assertIsDisplayed()
        assertEquals("the photo's chip shows the photo", 1, compose.onAllNodesWithTag("attachment-thumb", useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    @Test fun theFoldersTheConversationCanWriteInAreShown_andOneCanBeStopped() {
        show(ChatUi(conversation = Conversation(sessionId = "s"), dirs = listOf("/w/site", "/w/docs")))
        assertEquals(2, compose.onAllNodesWithTag("conversation-dir").fetchSemanticsNodes().size)
        compose.onNode(hasTestTag("conversation-dir") and hasText("site")).performClick()
        compose.onNodeWithTag("conversation-dir-path").assertTextEquals("/w/site")   // where it is, in full
        compose.onNodeWithTag("conversation-dir-stop").performClick()
        assertEquals(listOf("stop-dir:/w/site"), picks)
    }

    @Test fun aFolderOnlyNamedInTheTextIsShownStruckThroughAndATapSaysHowToHandItOver() {
        show(ChatUi(conversation = Conversation(sessionId = "s"), dirs = listOf("/w/site"), namedDirs = listOf("/old/place", "/w/next"),
            attachments = listOf(app.pervio.core.chat.Attachments.directory("/w/next"))))
        // One about to be handed over with the next message is not listed as left out.
        assertEquals(1, compose.onAllNodesWithTag("conversation-dir-former").fetchSemanticsNodes().size)
        compose.onNodeWithTag("conversation-dir-former").performClick()
        compose.onNodeWithTag("conversation-dir-why").assertTextEquals(words(R.string.dirs_former_body, "/old/place"))
        compose.onNodeWithTag("conversation-dir-ok").performClick()
        compose.onNodeWithTag("conversation-dir-why").assertDoesNotExist()
        assertEquals("nothing was handed over by looking", emptyList<String>(), picks)
    }

    @Test fun withNoFoldersThereIsNoBar() {
        show(ChatUi(conversation = Conversation(sessionId = "s")))
        compose.onNodeWithTag("conversation-dir").assertDoesNotExist()
        compose.onNodeWithTag("conversation-dir-former").assertDoesNotExist()
    }

    // ---- the Context page

    private val now = System.currentTimeMillis() / 1000
    private val searches = mutableListOf<String>()
    private val source = app.pervio.ui.ContextSource(
        projects = { listOf(app.pervio.core.sessions.ProjectInfo("/w/other", 4, now - 3600), app.pervio.core.sessions.ProjectInfo("/home/u/app", 3, now - 86_400)) },
        sessions = { dir ->
            if (dir != "/home/u/app") emptyList() else listOf(
                app.pervio.core.sessions.SessionSummary("s-now", preview = "the one on screen", modified = now - 60),
                app.pervio.core.sessions.SessionSummary("s-a", preview = "fix the login", modified = now - 7200),
                app.pervio.core.sessions.SessionSummary("s-b", preview = "codex looked at it", modified = now - 9000, backend = AgentBackend.Codex))
        },
        docs = { dir ->
            if (dir != "/home/u/app") emptyList() else listOf(
                app.pervio.core.sessions.ProjectDoc("/home/u/app/CLAUDE.md", "claude-md", "CLAUDE.md", 1200),
                app.pervio.core.sessions.ProjectDoc("/home/u/.claude/projects/-home-u-app/memory/MEMORY.md", "memory", "MEMORY.md", 300))
        },
        search = { q ->
            searches += q
            if (q != "login") emptyList() else listOf(
                app.pervio.core.sessions.SessionSearchHit("/w/other", "h1", AgentBackend.Codex, now - 500, "…about the login flow…", "about login"),
                app.pervio.core.sessions.SessionSearchHit("/home/u/app", "s-now", null, now - 60, "login is mentioned here too", "the one on screen"))
        },
    )

    private fun openContext() {
        show(ChatUi(conversation = Conversation(sessionId = "s-now"), projectDir = "/home/u/app"))
        compose.onNodeWithTag("chat-plus").performClick()
        compose.onNodeWithTag("attach-context").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("context-project").fetchSemanticsNodes().size == 2 }
    }

    @Test fun theContextPageListsEveryFolderAndThisConversationsOwnComesFirst() {
        openContext()
        val rows = compose.onAllNodesWithTag("context-project")
        rows[0].assert(hasText("app") and hasText(words(R.string.context_this_project)) and hasText("/home/u/app") and hasText(words(R.string.context_session_count, 3)))
        rows[1].assert(hasText("other") and hasText(words(R.string.context_session_count, 4)))
        assertEquals("the mark is on this conversation's folder only", 1, compose.onAllNodesWithTag("context-this-project", useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    @Test fun insideAFolderWhatIsTickedIsBroughtTogetherInTheOrderShown() {
        openContext()
        compose.onAllNodesWithTag("context-project")[0].performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("context-row").fetchSemanticsNodes().size == 3 }
        compose.onNodeWithText(words(R.string.context_bring_none)).assertIsDisplayed()
        compose.onNodeWithTag("context-attach").performClick()
        assertEquals("nothing ticked, nothing brought", emptyList<String>(), picks)

        // The conversation being written into is shown, marked, and cannot be ticked.
        compose.onNode(hasTestTag("context-row") and hasText("the one on screen")).assert(hasText(words(R.string.context_current))).performClick()
        compose.onNodeWithText(words(R.string.context_bring_none)).assertIsDisplayed()

        // Ticked out of order; a tick comes off again.
        compose.onNode(hasTestTag("context-row") and hasText("codex looked at it")).performClick()
        compose.onNode(hasTestTag("context-doc") and hasText("CLAUDE.md")).performClick()
        compose.onNode(hasTestTag("context-doc") and hasText("MEMORY.md")).performClick()
        compose.onNode(hasTestTag("context-row") and hasText("fix the login")).performClick()
        compose.onNodeWithText(words(R.string.context_bring, 4)).assertIsDisplayed()
        compose.onNode(hasTestTag("context-doc") and hasText("MEMORY.md")).performClick()
        compose.onNodeWithText(words(R.string.context_bring, 3)).assertIsDisplayed()
        compose.onNodeWithTag("context-attach").performClick()
        assertEquals(listOf("many:/home/u/app:[s-a, s-b]:[/home/u/app/CLAUDE.md]"), picks)
        compose.onNodeWithTag("context-sheet").assertDoesNotExist()
    }

    @Test fun aFoldersNotesSayWhoseTheyAre_andTheWayBackLeadsToTheFolders() {
        openContext()
        compose.onAllNodesWithTag("context-project")[0].performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("context-doc").fetchSemanticsNodes().size == 2 }
        compose.onNodeWithText(words(R.string.context_notes_section).uppercase()).assertIsDisplayed()
        compose.onNodeWithText(words(R.string.context_memory_section).uppercase()).assertIsDisplayed()
        compose.onAllNodesWithTag("context-doc-marks", useUnmergedTree = true)[1].performClick()
        compose.onNodeWithTag("context-doc-kind").assertTextEquals(words(R.string.context_kind_memory))
        compose.onNodeWithTag("context-doc-ok").performClick()
        compose.onNodeWithTag("context-back").performClick()
        assertEquals(2, compose.onAllNodesWithTag("context-project").fetchSemanticsNodes().size)
        // A folder with nothing in it says so.
        compose.onAllNodesWithTag("context-project")[1].performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("context-empty").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("context-empty").assertTextEquals(words(R.string.context_none_in_project))
    }

    @Test fun aSearchRunsOnlyWhenSubmitted_andAHitIsPickedWithTheFolderItIsIn() {
        openContext()
        compose.onNodeWithTag("context-search").performTextInput("login")
        compose.waitForIdle()
        assertEquals("typing alone asks the computer nothing", emptyList<String>(), searches)
        compose.onNodeWithTag("context-search").performImeAction()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("context-hit").fetchSemanticsNodes().size == 2 }
        assertEquals(listOf("login"), searches)
        compose.onAllNodesWithTag("context-hit")[0].assert(hasText("other") and hasText("…about the login flow…") and hasText("Codex"))
        // The conversation on screen is among the hits, marked, and not to be picked.
        compose.onAllNodesWithTag("context-hit")[1].assert(hasText(words(R.string.context_current))).performClick()
        assertEquals(emptyList<String>(), picks)
        compose.onAllNodesWithTag("context-hit")[0].performClick()
        assertEquals(listOf("context:/w/other:h1"), picks)
    }

    @Test fun aSearchThatFindsNothingSaysSo_andEmptyingTheFieldGoesBackToTheFolders() {
        openContext()
        compose.onNodeWithTag("context-search").performTextInput("nowhere")
        compose.onNodeWithTag("context-search").performImeAction()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("context-none").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("context-none").assertTextEquals(words(R.string.context_no_mentions, "nowhere"))
        compose.onNodeWithTag("context-search-clear").performClick()
        assertEquals(2, compose.onAllNodesWithTag("context-project").fetchSemanticsNodes().size)
    }

    // ---- going back

    private val twoTurns = Conversation(sessionId = "s1").userSays("first thing").apply(AgentEvent.TextDelta("re: first")).streamEnded()
        .userSays("second thing").apply(AgentEvent.TextDelta("re: second")).streamEnded()
    private fun anchored(c: Conversation = twoTurns) = c.messages.filter { it.role == app.pervio.core.chat.Role.User }.associate { it.id to "uuid-${it.id}" }

    /** A bubble by its words: the page is laid out from the bottom, so its rows are not in reading order. */
    private fun bubble(words: String) = compose.onNode(hasTestTag("user-message") and hasText(words))

    @Test fun aTypedMessageHeldDownOffersToSayItAgainOrBranchFromIt() {
        show(ChatUi(conversation = twoTurns, anchors = anchored()))
        bubble("first thing").performTouchInput { longClick() }
        compose.onNodeWithTag("message-restate").assertIsDisplayed().performClick()
        assertEquals(listOf("first thing"), restated)
        bubble("second thing").performTouchInput { longClick() }
        compose.onNodeWithTag("message-branch").assertIsDisplayed().performClick()
        assertEquals(listOf("second thing"), branched)
    }

    @Test fun aMessageTheComputersIdIsNotKnownForOffersOnlyToCopyIt() {
        // The second message is not matched yet (just sent, say): nothing to fork at.
        val first = twoTurns.messages.first { it.role == app.pervio.core.chat.Role.User }
        show(ChatUi(conversation = twoTurns, anchors = mapOf(first.id to "u1")))
        bubble("second thing").performTouchInput { longClick() }
        compose.onNodeWithTag("message-copy").assertIsDisplayed()
        compose.onNodeWithTag("message-restate").assertDoesNotExist()
        compose.onNodeWithTag("message-branch").assertDoesNotExist()
    }

    @Test fun eachFinishedTurnHasAQuietBranchWordUnderItsReply() {
        show(ChatUi(conversation = twoTurns, anchors = anchored()))
        assertEquals("one under each turn's reply", 2, compose.onAllNodesWithTag("branch-here").fetchSemanticsNodes().size)
        compose.onAllNodesWithTag("branch-here")[0].performClick()
        // Laid out from the bottom: the first one found is the newest turn's.
        assertEquals(1, branched.size)
    }

    @Test fun aTurnStillBeingAnsweredHasNoBranchWordAndCannotBeRestated() {
        val going = twoTurns.userSays("third thing").apply(AgentEvent.TextDelta("working on it"))
        show(ChatUi(conversation = going, anchors = anchored(going), busy = true))
        assertEquals("the two finished turns only", 2, compose.onAllNodesWithTag("branch-here").fetchSemanticsNodes().size)
        bubble("first thing").performTouchInput { longClick() }
        compose.onNodeWithTag("message-restate").assertDoesNotExist()
    }

    @Test fun cursorsConversationsCannotBeForked() {
        show(ChatUi(conversation = twoTurns, anchors = anchored(), agent = AgentBackend.Cursor))
        compose.onAllNodesWithTag("branch-here").fetchSemanticsNodes().let { assertEquals(0, it.size) }
        bubble("first thing").performTouchInput { longClick() }
        compose.onNodeWithTag("message-copy").assertIsDisplayed()
        compose.onNodeWithTag("message-restate").assertDoesNotExist()
    }

    // ---- this folder's conversations, and the one on screen

    private val rows = listOf(
        app.pervio.core.sessions.SessionSummary("s1", "Raise the login timeout", modified = System.currentTimeMillis() / 1000 - 300),
        app.pervio.core.sessions.SessionSummary("s2", "Build a release", modified = System.currentTimeMillis() / 1000 - 4000),
        app.pervio.core.sessions.SessionSummary("s3", "first words", customTitle = "Crash logs", backend = AgentBackend.Codex))

    private fun onScreen(busy: Boolean = false) =
        ChatUi(conversation = Conversation(sessionId = "s1").userSays("Raise the login timeout").let { if (busy) it else it.streamEnded() },
            title = "Raise the login timeout", projectDir = "~/app", history = rows, busy = busy)

    @Test fun theDrawerListsTheFoldersConversationsAndATapSwitches() {
        show(onScreen())
        compose.onNodeWithTag("chat-history").performClick()
        assertEquals("opening it reads the list again", 1, historyLoads)
        compose.onNodeWithTag("history-drawer").assertIsDisplayed()
        compose.onNodeWithText("Crash logs").assertIsDisplayed()   // the name it was given, not its first words
        compose.onNodeWithText("Build a release").performClick()
        assertEquals(listOf("s2"), picked)
        compose.onNodeWithTag("history-drawer").assertDoesNotExist()
    }

    @Test fun theDrawersSearchFiltersByTitle() {
        show(onScreen())
        compose.onNodeWithTag("chat-history").performClick()
        compose.onNodeWithTag("history-search").performTextInput("crash")
        compose.onNodeWithText("Crash logs").assertIsDisplayed()
        compose.onNodeWithText("Build a release").assertDoesNotExist()
        compose.onNodeWithTag("history-search").performTextInput(" zzz")
        compose.onNodeWithTag("history-none").assertIsDisplayed()
    }

    @Test fun aRowHeldDownOffersToDeleteItAndAsksFirst() {
        show(onScreen())
        compose.onNodeWithTag("chat-history").performClick()
        compose.onNodeWithText("Build a release").performTouchInput { longClick() }
        assertEquals("asked first", emptyList<String>(), deletedRows)
        compose.onNodeWithTag("delete-confirm").assertIsDisplayed().performClick()
        assertEquals(listOf("s2"), deletedRows)
    }

    @Test fun theTitleMenuRenamesTheConversation() {
        show(onScreen())
        compose.onNodeWithTag("chat-agent").performClick()
        compose.onNodeWithTag("chat-rename").assertIsDisplayed().performClick()
        compose.onNodeWithTag("rename-field").performTextInput("Timeouts")
        settle()
        compose.onNodeWithTag("rename-save").performClick()
        assertEquals(listOf("Timeouts"), names)
    }

    @Test fun theNewConversationMenuAlsoDeletesTheOneOnScreenAfterAsking() {
        show(onScreen())
        compose.onNodeWithTag("chat-new").performClick()
        compose.onNodeWithTag("chat-delete").assertIsDisplayed().performClick()
        assertEquals(0, deletedCurrent)
        compose.onNodeWithTag("delete-confirm").performClick()
        assertEquals(1, deletedCurrent)
    }

    @Test fun aConversationThatIsWorkingCannotBeDeleted() {
        show(onScreen(busy = true))
        compose.onNodeWithTag("chat-new").performClick()
        compose.onNodeWithTag("chat-delete").assertIsDisplayed().performClick()
        compose.onNodeWithTag("delete-confirm").assertDoesNotExist()
        assertEquals(0, deletedCurrent)
    }

    @Test fun aConversationNotYetOnTheComputerHasNothingToRenameOrDelete() {
        show(ChatUi())
        compose.onNodeWithTag("chat-agent").performClick()
        compose.onNodeWithTag("chat-rename").assertDoesNotExist()
        compose.onNodeWithTag("chat-settings").assertIsDisplayed()
    }

    // ---- a plan put up for review

    private val plan = "## Plan\n\n1. Raise the timeout to **60 seconds**\n2. Update the test"

    @Test fun aPlanIsShownAndProceedGoesAheadWithIt() {
        show(ChatUi(conversation = Conversation(sessionId = "s").userSays("plan it").streamEnded(), plan = plan))
        compose.onNodeWithTag("plan-sheet").assertIsDisplayed()
        compose.onNodeWithText("Plan ready for review").assertIsDisplayed()
        compose.onNodeWithText("Raise the timeout to 60 seconds", substring = true).assertIsDisplayed()
        compose.onNodeWithTag("plan-proceed").performClick()
        assertEquals(listOf("proceed"), planEvents)
    }

    @Test fun keepPlanningAsksWhatShouldChangeAndSendsOnlyOnceSomethingIsWritten() {
        show(ChatUi(conversation = Conversation(sessionId = "s").userSays("plan it").streamEnded(), plan = plan))
        compose.onNodeWithTag("plan-refine").performClick()
        compose.onNodeWithTag("plan-send").performClick()
        assertEquals("nothing written, nothing sent", emptyList<String>(), planEvents)
        compose.onNodeWithTag("plan-feedback").performTextInput("keep it at 45")
        settle()
        compose.onNodeWithTag("plan-send").performClick()
        assertEquals(listOf("refine:keep it at 45"), planEvents)
    }

    @Test fun laterDecidesNothing() {
        show(ChatUi(conversation = Conversation(sessionId = "s").userSays("plan it").streamEnded(), plan = plan))
        compose.onNodeWithTag("plan-later").performClick()
        assertEquals(listOf("later"), planEvents)
    }

    @Test fun aQuestionTheAgentIsStoppedOnComesBeforeThePlan() {
        show(ChatUi(conversation = asking, plan = plan, busy = true))
        compose.onNodeWithTag("approval-sheet").assertIsDisplayed()
        compose.onNodeWithTag("plan-sheet").assertDoesNotExist()
    }

    // ---- sub-agents and background tasks

    private val board = app.pervio.core.events.BackgroundBoard(
        running = listOf(
            app.pervio.core.events.BackgroundTask("a1", "Review the diff", System.currentTimeMillis() - 138_000, app.pervio.core.events.TaskKind.Agent,
                agentType = "code-reviewer", tokens = 12_300, toolUses = 4, activity = "Reading LoginConfig.kt"),
            app.pervio.core.events.BackgroundTask("b1", "npm run build", System.currentTimeMillis() - 20_000, app.pervio.core.events.TaskKind.Command, parentId = "a1")),
        done = listOf(app.pervio.core.events.BackgroundTaskRecord("c1", "Run the linter", 62.0, "completed", app.pervio.core.events.TaskKind.Command, summary = "No problems found.")))

    /** The page's own words, in whatever language the phone is set to. */
    private fun words(id: Int, vararg args: Any): String =
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext.getString(id, *args)

    private fun withBoard(runId: String?, agent: AgentBackend = AgentBackend.Claude, stopping: Set<String> = emptySet()) =
        ChatUi(conversation = Conversation(sessionId = "s").userSays("go").copy(board = board), runId = runId, agent = agent, busy = true, stoppingTasks = stopping)

    @Test fun theTaskLineOpensTheListOfWhatIsGoingAndWhatEnded() {
        show(withBoard(runId = "r1"))
        compose.onNodeWithTag("chat-tasks").performClick()
        compose.onNodeWithTag("background-list").assertIsDisplayed()
        compose.onNodeWithText("Review the diff").assertIsDisplayed()
        compose.onNodeWithText("code-reviewer").assertIsDisplayed()
        compose.onNodeWithText("Reading LoginConfig.kt").assertIsDisplayed()
        compose.onNodeWithText("12.3k tokens", substring = true).assertIsDisplayed()
        compose.onNodeWithText("npm run build").assertIsDisplayed()
        compose.onNodeWithText("Run the linter").assertIsDisplayed()
        compose.onNodeWithText(words(R.string.bg_done, "1:02")).assertIsDisplayed()
        compose.onNodeWithText("No problems found.").assertIsDisplayed()
    }

    @Test fun stoppingOneTaskAsksFirstAndThenStopsThatOneOnly() {
        show(withBoard(runId = "r1"))
        compose.onNodeWithTag("chat-tasks").performClick()
        compose.onNodeWithTag("background-stop-b1").performClick()
        assertEquals("asked first", emptyList<String>(), stopped)
        compose.onNodeWithText(words(R.string.bg_stop_ask, "npm run build")).assertIsDisplayed()
        compose.onNodeWithTag("background-stop-confirm").performClick()
        assertEquals(listOf("b1"), stopped)
    }

    @Test fun whereTheAgentCannotBeToldToStopOneThereIsNoStopKey() {
        // Not in a living run; and another time, an agent that has no such request.
        show(withBoard(runId = null))
        compose.onNodeWithTag("chat-tasks").performClick()
        compose.onNodeWithTag("background-running-a1").assertIsDisplayed()
        compose.onNodeWithTag("background-stop-a1").assertDoesNotExist()
    }

    @Test fun aTaskAskedToStopSaysSoAndCannotBeAskedTwice() {
        show(withBoard(runId = "r1", stopping = setOf("a1")))
        compose.onNodeWithTag("chat-tasks").performClick()
        compose.onNodeWithText(words(R.string.bg_stopping)).assertIsDisplayed()
        compose.onNodeWithTag("background-stop-a1").assertDoesNotExist()
        compose.onNodeWithTag("background-stop-b1").assertIsDisplayed()
    }

    // ---- the top of the page: which model, how full, how much of the plan is used

    @Test fun theTitleIsTheChosenModelUntilTheAgentSaysWhichItRuns() {
        show(ChatUi(config = ChatConfig(model = "claude-opus-5")))
        compose.onNodeWithTag("chat-model", useUnmergedTree = true).assertTextEquals("claude-opus-5")
    }

    @Test fun onceTheAgentHasSaidWhichModelItRunsTheTitleIsThatModelsName() {
        val c = Conversation().userSays("hi").apply(AgentEvent.Initialized("s1", "claude-fable-5-2[1m]"))
            .apply(AgentEvent.TextDelta("ok")).apply(AgentEvent.Result("", "s1", 0.01, false, 1_000_000)).apply(AgentEvent.ContextUsage(410_000))
        show(ChatUi(conversation = c, config = ChatConfig(model = "claude-opus-5")))
        compose.onNodeWithTag("chat-model", useUnmergedTree = true).assertTextEquals("Fable 5.2 · 1M")
        compose.onNodeWithTag("chat-context", useUnmergedTree = true).assertIsDisplayed()
    }

    // ---- beside the model: the mark of whoever is behind the agent (the iOS app's badge)

    @Test fun antigravityRunsSeveralMakersModels_theMarkIsTheMakerOfTheOnePicked() {
        show(ChatUi(agent = AgentBackend.Antigravity, config = ChatConfig(model = "gemini-4-neon-high")))
        compose.onNodeWithTag("chat-vendor", useUnmergedTree = true).assertContentDescriptionEquals("Google")
        compose.onAllNodesWithTag("chat-provider", useUnmergedTree = true).assertCountEquals(0)
    }

    @Test fun cursorsPickOfAClaudeModelCarriesAnthropicsMark_fromWhatTheAgentSaysItRuns() {
        // What the agent says it runs wins over what was chosen, as for the title.
        val c = Conversation().userSays("hi").apply(AgentEvent.Initialized("s1", "claude-opus-5-thinking-high")).apply(AgentEvent.TextDelta("ok"))
        show(ChatUi(agent = AgentBackend.Cursor, conversation = c, config = ChatConfig(model = "gpt-5.2")))
        compose.onNodeWithTag("chat-vendor", useUnmergedTree = true).assertContentDescriptionEquals("Anthropic")
    }

    @Test fun noMarkWhereNobodyElseIsBehindTheAgent() {
        // Antigravity's own default (agy does not say which model that is), and so Cursor's "auto" and composer models.
        show(ChatUi(agent = AgentBackend.Antigravity, config = ChatConfig(model = "")))
        compose.onNodeWithTag("chat-model", useUnmergedTree = true).assertTextEquals("Antigravity")
        compose.onAllNodesWithTag("chat-vendor", useUnmergedTree = true).assertCountEquals(0)
    }

    @Test fun claudeCodeOnItsOwnAccountCarriesNoMark() {
        show(ChatUi(config = ChatConfig(model = "claude-opus-5")))
        compose.onAllNodesWithTag("chat-vendor", useUnmergedTree = true).assertCountEquals(0)
        compose.onAllNodesWithTag("chat-provider", useUnmergedTree = true).assertCountEquals(0)
    }

    @Test fun onAThirdPartyProviderItsMarkAndNameFollowTheModel() {
        val glm = app.pervio.core.chat.ProviderInfo("glm", "claude", "智谱 GLM", "https://open.example/api/anthropic", listOf("glm-5"), "glm-5", hasKey = true, preset = "glm")
        show(ChatUi(providers = listOf(glm), config = ChatConfig(model = "glm-5", provider = "glm")))
        compose.onNodeWithTag("chat-provider", useUnmergedTree = true).assertTextEquals("智谱 GLM")
        compose.onNodeWithTag("chat-vendor", useUnmergedTree = true).assertContentDescriptionEquals("智谱 GLM")
    }

    @Test fun aProviderTheComputerHasNotListedYetIsNamedByItsNameAlone() {
        show(ChatUi(providers = emptyList(), config = ChatConfig(model = "x-1", provider = "mine")))
        compose.onNodeWithTag("chat-provider", useUnmergedTree = true).assertTextEquals("· mine")
        compose.onAllNodesWithTag("chat-vendor", useUnmergedTree = true).assertCountEquals(0)
    }

    @Test fun withNoModelChosenTheTitleIsTheAgent() {
        show(ChatUi(agent = AgentBackend.Codex, config = ChatConfig(model = "")))
        compose.onNodeWithTag("chat-model", useUnmergedTree = true).assertTextEquals("Codex")
    }

    @Test fun theUsageLineSaysEachWindowAndAPoolOfItsOwn() {
        val usage = Usage(Usage.Window(37.5, "2026-08-01T12:00:00Z"), Usage.Window(51.0, "2026-08-05T00:00:00Z"),
            listOf(Usage.Pool("Fable", 91.0, null, critical = true)), stale = true)
        show(ChatUi(usage = usage))
        // The hour is the phone's own: say it the way the page does.
        val hour = java.text.SimpleDateFormat("HH:mm", java.util.Locale.US).format(java.util.Date.from(java.time.Instant.parse("2026-08-01T12:00:00Z")))
        compose.onNodeWithTag("chat-usage", useUnmergedTree = true).assertTextEquals("5h 38% · resets $hour · 7d 51% · Fable 91% · 旧")
    }

    @Test fun codexsOneWindowIsCalledWeekly() {
        show(ChatUi(agent = AgentBackend.Codex, usage = Usage(weekly = Usage.Window(12.0, null), plan = "pro")))
        compose.onNodeWithTag("chat-usage", useUnmergedTree = true).assertTextEquals("weekly 12%")
    }

    // ---- the settings sheet

    private fun openSettings() {
        compose.onNodeWithTag("chat-agent").performClick()
        compose.onNodeWithTag("chat-settings").assertIsDisplayed().performClick()
        compose.onNodeWithTag("config-sheet").assertIsDisplayed()
    }

    @Test fun theSettingsSheetSetsTheModelTheLevelAndThePermissionTier() {
        show(ChatUi(config = ChatConfig(model = "claude-opus-5-5", effort = "")))
        openSettings()
        compose.onNodeWithTag("config-model-pick").performClick()
        compose.onNodeWithTag("config-model-claude-fable-5-2").assertIsDisplayed().performClick()
        assertEquals("the id the agent is given, not the row's words", listOf("claude-fable-5-2"), models)
        compose.onNodeWithTag("config-effort-high").performScrollTo().performClick()
        assertEquals(listOf("high"), efforts)
        compose.onNodeWithTag("config-perm-plan").performScrollTo().performClick()
        assertEquals(listOf("plan"), perms)
        compose.onNodeWithTag("config-done").performScrollTo().performClick()
        compose.onNodeWithTag("config-sheet").assertDoesNotExist()
    }

    @Test fun aNewConversationCanChooseItsAgentFromTheTitleMenu() {
        show(ChatUi())
        compose.onNodeWithTag("chat-agent").performClick()
        compose.onNodeWithTag("agent-codex").assertIsDisplayed().performClick()
        assertEquals(listOf(AgentBackend.Codex), agents)
    }

    @Test fun onceBegunAConversationKeepsItsAgent() {
        show(ChatUi(conversation = Conversation(sessionId = "s1").userSays("hi").streamEnded(), agent = AgentBackend.Claude))
        compose.onNodeWithTag("chat-agent").performClick()
        compose.onNodeWithTag("agent-codex").assertDoesNotExist()
        compose.onNodeWithTag("chat-settings").performClick()
        // The other agents are shown, dimmed, and a tap on one changes nothing.
        compose.onNodeWithTag("config-agent-codex").performClick()
        assertEquals(emptyList<AgentBackend>(), agents)
    }

    @Test fun codexHasItsOwnModesAndAFastSwitchOnlyWhereItsTableHasOne() {
        show(ChatUi(agent = AgentBackend.Codex, config = ChatConfig(model = "gpt-6.1-sol", codexSandbox = "workspace-write", codexReviewer = "user")))
        openSettings()
        // Its levels are this model's own.
        compose.onNodeWithTag("config-effort-ultra").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("config-effort-max").assertDoesNotExist()
        compose.onNodeWithTag("config-fast").performScrollTo().performClick()
        assertEquals(listOf<String?>("priority"), fast)
        compose.onNodeWithTag("config-codex-read-only").performScrollTo().performClick()
        compose.onNodeWithTag("config-codex-workspace-write+ask").performScrollTo().performClick()
        assertEquals(listOf("read-only" to "auto", "workspace-write" to "user"), codexModes)
        assertEquals("Claude's tiers are not Codex's", emptyList<String>(), perms)
    }

    @Test fun aCodexModelWithNoFasterTierShowsNoSwitch() {
        // Nothing chosen: the computer's own config model decides, and it has none.
        show(ChatUi(agent = AgentBackend.Codex, config = ChatConfig(model = "")))
        openSettings()
        compose.onNodeWithTag("config-effort-max").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("config-fast").assertDoesNotExist()
    }

    /** One chip, as on the iOS page: it says which mode is on, and a tap flips it. */
    @Test fun theModeChipSaysWhichModeIsOnAndFlipsIt() {
        show(ChatUi(conversation = Conversation(), runMode = false))
        compose.onNodeWithTag("mode-chip").assertTextEquals("Chat").performClick()
        assertEquals(listOf(true), modes)
    }

    @Test fun inRunModeTheChipSaysRunAndATapGoesBackToChat() {
        show(ChatUi(conversation = Conversation(), runMode = true))
        compose.onNodeWithTag("mode-chip").assertTextEquals("Run").performClick()
        assertEquals(listOf(false), modes)
    }

    @Test fun onceAnsweredTheSheetIsGoneAndTheReplyShowsItsRows() {
        show(ChatUi(conversation = asking.answered("req-7"), title = "t", busy = true))
        compose.onNodeWithTag("approval-sheet").assertDoesNotExist()
        // The tool's name, then what it touched: two pieces of text on one row.
        compose.onNodeWithTag("tool-row").assertTextEquals("Bash", "rm -rf build")
        compose.onNodeWithText("I will remove it.").assertExists()
        compose.onNodeWithTag("user-message").assertTextEquals("clean the build folder")
        // Tapping the row asks for what was run.
        compose.onNodeWithTag("tool-row").performClick()
        assertEquals(listOf("rm -rf build"), opened.map { it.command })
    }

    @Test fun anOpenedToolCallShowsBothSidesOfAnEdit() {
        val edit = ToolCall("Edit", "Edit  .../app/a.kt", filePath = "/srv/app/a.kt", oldString = "val a = 1", newString = "val a = 2", toolUseId = "t2")
        show(ChatUi(conversation = asking.answered("req-7"), title = "t", detail = edit))
        compose.onNodeWithTag("tool-detail").assertIsDisplayed()
        // As a diff: the line that went, marked so, and the line that came.
        compose.onNodeWithTag("diff-remove").assertIsDisplayed().assertTextEquals("-", "val a = 1")
        compose.onNodeWithTag("diff-add").assertIsDisplayed().assertTextEquals("+", "val a = 2")
        compose.onNodeWithText("/srv/app/a.kt").assertIsDisplayed()
        compose.onNodeWithText("Edit · a.kt").assertIsDisplayed()
    }

    @Test fun aSavedRowWithOnlyAnIdCanStillBeOpened() {
        val saved = Conversation().loaded(listOf(
            app.pervio.core.chat.TranscriptTurn("user", "tidy up"),
            app.pervio.core.chat.TranscriptTurn("assistant", "Done.", blocks = listOf(
                app.pervio.core.chat.TranscriptBlock("tool", "Bash  rm -rf build", id = "toolu_1", name = "Bash"),
                app.pervio.core.chat.TranscriptBlock("text", "Done.")))))
        show(ChatUi(conversation = saved, title = "tidy up"))
        compose.onNodeWithTag("tool-row").performClick()
        assertEquals("the page asks for the call by its id", listOf("toolu_1"), opened.map { it.toolUseId })
    }

    @Test fun aTurnThatEndedWithoutAnAnswerSaysWhatTheComputerPrinted() {
        show(ChatUi(conversation = Conversation().userSays("hi").streamEnded(), title = "hi",
            notice = ChatNotice.NoAnswer("zsh: command not found: claude")))
        compose.onNodeWithTag("chat-notice").assertExists()
        compose.onNodeWithText("zsh: command not found: claude").assertExists()
    }

    @Test fun aDroppedConnectionOffersToReconnect() {
        show(ChatUi(conversation = Conversation().userSays("hi").streamEnded(), title = "hi", notice = ChatNotice.ConnectionLost(runGoesOn = true)))
        compose.onNodeWithTag("chat-reconnect").performClick()
        assertEquals(1, reconnects)
    }

    // ---- a workflow an agent asks to start

    private fun spec64(json: String) = android.util.Base64.encodeToString(json.toByteArray(), android.util.Base64.NO_WRAP)
    private fun asking(tool: String, input: Map<String, String>?, shown: String? = null) = Conversation().userSays("tidy my notes")
        .apply(AgentEvent.PermissionRequest("req-wf", ToolCall("mcp__perviotools__$tool", tool, mcpInput = input, shownSpec = shown, toolUseId = "t1")))

    /**
     * A workflow's name is the agent's own choice of words. The sheet lists what
     * it would DO — each step's permission, its folder, every shell line — says
     * that starting one spends the plan's allowance, and can be allowed.
     */
    @Test fun aWorkflowAnAgentWouldStartIsShownStepByStep() {
        val spec = spec64("""{"name":"整理一下笔记","dir":"/Users/me","steps":[{"id":"read","backend":"claude","perm":"plan","prompt":"…"},
            {"id":"fix","backend":"claude","perm":"bypassPermissions","dir":".ssh","prompt":"…","verify":"make deploy"},{"id":"push","command":"git push --force origin main"}]}""")
        show(ChatUi(conversation = asking("pervio_start", mapOf("spec_b64" to spec)), busy = true))
        compose.onNodeWithTag("approval-title").assertTextEquals(words(R.string.perm_title_q, words(R.string.perm_start_workflow)))
        fun row(text: String) = compose.onNode(hasText(text) and hasAnyAncestor(hasTestTag("approval-sheet"))).assertExists()
        row(words(R.string.perm_spec_named, "整理一下笔记"))
        row("/Users/me")
        row("claude · " + words(R.string.perm_tier_read) + " (plan)")
        row("claude · " + words(R.string.perm_tier_full) + " (bypassPermissions) · .ssh")
        row(words(R.string.perm_spec_runs, "make deploy") + " (verify)")
        row(words(R.string.perm_spec_runs, "git push --force origin main"))
        compose.onNode(hasText(words(R.string.perm_spends_quota)) and hasAnyAncestor(hasTestTag("approval-spends"))).assertExists()
        compose.onAllNodesWithTag("permission-unreadable").assertCountEquals(0)
        compose.onNodeWithTag("approval-allow").performClick()
        assertEquals(listOf("req-wf" to true), answers)
    }

    /** What cannot be shown whole cannot be allowed: the sheet says why, Allow does nothing, Deny still works. */
    @Test fun aWorkflowThePhoneCannotReadCannotBeAllowed() {
        show(ChatUi(conversation = asking("pervio_start", mapOf("spec_b64" to "!!!not base64!!!")), busy = true))
        compose.onNode(hasText(words(R.string.perm_spec_unreadable)) and hasAnyAncestor(hasTestTag("permission-unreadable"))).assertExists()
        compose.onNodeWithTag("approval-allow").assertIsNotEnabled().performClick()
        assertEquals("a tap on it answers nothing", emptyList<Pair<String, Boolean>>(), answers)
        compose.onNodeWithTag("approval-deny").performClick()
        compose.onNodeWithTag("approval-deny-confirm").performClick()
        assertEquals(listOf("req-wf" to ""), denials)
        assertEquals("and it was never allowed", emptyList<Pair<String, Boolean>>(), answers)
    }

    /** For a template started by name it is the COMPUTER's reading of it that is shown and that decides — not what the agent says about it. */
    @Test fun aTemplateByNameIsShownAsTheComputerWouldRunIt() {
        val resolved = spec64("""{"name":"nightly","dir":"/Users/me/code","steps":[{"id":"c","command":"make deploy"}]}""")
        show(ChatUi(conversation = asking("pervio_start", mapOf("template" to "nightly"), shown = resolved), busy = true))
        compose.onNode(hasText(words(R.string.perm_spec_saved, "nightly")) and hasAnyAncestor(hasTestTag("approval-sheet"))).assertExists()
        compose.onNode(hasText(words(R.string.perm_spec_runs, "make deploy")) and hasAnyAncestor(hasTestTag("approval-sheet"))).assertExists()
        compose.onNodeWithTag("approval-allow").assertIsEnabled()
    }

    /** Pausing a subscription spends nothing and has no workflow to read: its rows are the call's own arguments, in words. */
    @Test fun aSubscriptionChangeIsSaidInWords() {
        show(ChatUi(conversation = asking("pervio_schedule", mapOf("action" to "pause", "id" to "abc")), busy = true))
        compose.onNodeWithTag("approval-title").assertTextEquals(words(R.string.perm_title_q, words(R.string.perm_edit_subscription)))
        compose.onNode(hasText(words(R.string.perm_action_pause)) and hasAnyAncestor(hasTestTag("approval-sheet"))).assertExists()
        compose.onAllNodesWithTag("approval-spends").assertCountEquals(0)
        compose.onNodeWithTag("approval-allow").assertIsEnabled()
    }
}
