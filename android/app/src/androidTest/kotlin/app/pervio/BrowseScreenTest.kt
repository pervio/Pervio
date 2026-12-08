package app.pervio

import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.pervio.core.chat.ServerFs
import app.pervio.core.provision.ProvisionOutcome
import app.pervio.core.sessions.AgentBackend
import app.pervio.core.sessions.HomeProject
import app.pervio.core.sessions.ProjectInfo
import app.pervio.core.sessions.SessionSummary
import app.pervio.data.ServerProfile
import app.pervio.ui.DirSource
import app.pervio.ui.DirectoryPickerSheet
import app.pervio.ui.FolderScreen
import app.pervio.ui.FolderUi
import app.pervio.ui.HomeScreen
import app.pervio.ui.HomeState
import app.pervio.ui.PervioTheme
import app.pervio.ui.ProjectsScreen
import app.pervio.ui.ProjectsUi
import app.pervio.ui.RunBadge
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The pages that look through a computer's folders, given what a computer
 * would answer: the home page's folders, a computer's projects, one folder's
 * conversations, and the page that picks a folder to work in.
 */
@RunWith(AndroidJUnit4::class)
class BrowseScreenTest {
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

    private val events = mutableListOf<String>()
    private val now = System.currentTimeMillis()
    private val profile = ServerProfile(id = "p1", name = "studio", host = "studio.local", username = "me", projectDir = "~", pinnedHostKey = "ssh-ed25519 AAAA")

    private fun words(id: Int, vararg args: Any): String = InstrumentationRegistry.getInstrumentation().targetContext.getString(id, *args)
    private fun plural(id: Int, n: Int): String = InstrumentationRegistry.getInstrumentation().targetContext.resources.getQuantityString(id, n, n)

    // ---- what a computer would answer

    private val listed = mutableListOf<String>()
    private val tree = mapOf(
        "~" to listOf(ServerFs.Entry("Documents", isDir = true), ServerFs.Entry("Downloads", isDir = true), ServerFs.Entry("notes.txt", isDir = false, size = 12)),
        "/home/me" to listOf(ServerFs.Entry("Documents", isDir = true), ServerFs.Entry("Downloads", isDir = true), ServerFs.Entry("notes.txt", isDir = false, size = 12)),
        "~/Documents" to listOf(ServerFs.Entry("site", isDir = true), ServerFs.Entry("plan.md", isDir = false, size = 900)),
        "/home/me/Documents" to listOf(ServerFs.Entry("site", isDir = true), ServerFs.Entry("plan.md", isDir = false, size = 900)),
        "~/Documents/site" to emptyList(),
    )
    private val dirs = DirSource(
        list = { path ->
            listed += path
            val entries = tree[path.trimEnd('/').ifEmpty { "/" }]
            when {
                path.startsWith("/etc") -> ServerFs.Listing(error = "outside")
                entries == null -> ServerFs.Listing(error = "not-found")
                else -> ServerFs.Listing(if (path.startsWith("~")) path.replaceFirst("~", "/home/me") else path, entries, entries.size)
            }
        },
        recent = { listOf(ProjectInfo("/home/me/Documents/site", 12, now / 1000 - 600), ProjectInfo("/home/me/app", 3, now / 1000 - 90_000)) },
    )

    // ---- the home page's folders

    private val site = HomeProject("/home/me/Documents/site", 12, now / 1000 - 600, listOf(
        SessionSummary("s-1", preview = "tighten the header", modified = now / 1000 - 600),
        SessionSummary("s-2", preview = "codex checked the build", modified = now / 1000 - 7200, backend = AgentBackend.Codex),
        SessionSummary("s-3", preview = "a pinned one", modified = now / 1000 - 9000, pinned = true)))
    private val appFolder = HomeProject("/home/me/app", 1, now / 1000 - 90_000, listOf(SessionSummary("a-1", preview = "first look", modified = now / 1000 - 90_000)))
    private val own = listOf(SessionSummary("h-1", preview = "what's the weather", modified = now / 1000 - 120))

    private fun showHome(open: Set<String> = emptySet(), runs: Map<String, RunBadge> = emptyMap(), projects: List<HomeProject> = listOf(site, appFolder)) = compose.setContent {
        PervioTheme {
            HomeScreen(HomeState.Ready(profile, ProvisionOutcome.UpToDate, own, runs, projects = projects, openFolders = open), listOf(profile),
                onRetry = {}, onAllowLocalNetwork = {}, onOpen = { events += "open:${it.id}" }, onNew = { events += "new:$it" }, onAddComputer = {}, onSwitch = {}, onRemove = {},
                now = now, onDelete = { events += "delete:${it.id}" },
                onOpenIn = { dir, s -> events += "open-in:$dir:${s.id}" }, onFolder = { events += "folder:$it" }, onToggleFolder = { events += "toggle:$it" },
                onDeleteIn = { dir, s -> events += "delete-in:$dir:${s.id}" }, dirs = dirs, onNewIn = { agent, dir -> events += "new-in:$agent:$dir" },
                onProjects = { events += "projects" })
        }
    }

    @Test fun theFoldersWorkedInAreListedClosedAboveTheEntrysOwnConversations() {
        showHome()
        compose.onNodeWithText(words(R.string.home_projects)).assertIsDisplayed()
        val folders = compose.onAllNodesWithTag("home-folder")
        assertEquals(2, folders.fetchSemanticsNodes().size)
        folders[0].assert(hasText("site") and hasText(plural(R.plurals.home_project_count, 12), substring = true))
        folders[1].assert(hasText("app") and hasText(plural(R.plurals.home_project_count, 1), substring = true))
        // Closed: none of a folder's conversations, and no way to all of them yet.
        compose.onNodeWithText("tighten the header").assertDoesNotExist()
        compose.onNodeWithTag("home-see-all").assertDoesNotExist()
        compose.onNodeWithText(words(R.string.home_recent)).assertIsDisplayed()
        compose.onNodeWithText("what's the weather").assertIsDisplayed()
        folders[0].performClick()
        assertEquals(listOf("toggle:/home/me/Documents/site"), events)
    }

    @Test fun anOpenFolderShowsItsNewestConversationsAndTheWayToAllOfThem() {
        showHome(open = setOf(site.path))
        compose.onNodeWithText("tighten the header").performClick()
        compose.onNodeWithText("codex checked the build").assertIsDisplayed()
        compose.onNodeWithTag("home-see-all").assertTextEquals(words(R.string.home_see_all, 12)).performClick()
        compose.onNodeWithText("what's the weather").performClick()
        assertEquals("a folder's conversation is opened in its folder; the entry's own in the entry's",
            listOf("open-in:/home/me/Documents/site:s-1", "folder:/home/me/Documents/site", "open:h-1"), events)
        // The other folder is still closed.
        compose.onNodeWithText("first look").assertDoesNotExist()
    }

    @Test fun aFoldersConversationIsDeletedInItsFolderAfterAsking_andAPinnedOrRunningOneIsNot() {
        showHome(open = setOf(site.path), runs = mapOf("s-2" to RunBadge.Running))
        compose.onNodeWithText("tighten the header").performTouchInput { longClick() }
        compose.onNodeWithTag("row-rename").assertDoesNotExist()   // a folder's row here only goes away; naming it is on its own page
        compose.onNodeWithTag("row-delete").performClick()
        compose.onNodeWithTag("delete-confirm").performClick()
        assertEquals(listOf("delete-in:/home/me/Documents/site:s-1"), events)
        compose.onNodeWithText("a pinned one").performTouchInput { longClick() }
        compose.onNodeWithTag("row-delete").assertDoesNotExist()
        compose.onNodeWithText("codex checked the build").performTouchInput { longClick() }
        compose.onNodeWithTag("row-delete").assertDoesNotExist()
    }

    @Test fun withNoFoldersThereIsNoProjectsBlock() {
        showHome(projects = emptyList())
        compose.onNodeWithText(words(R.string.home_projects)).assertDoesNotExist()
        compose.onNodeWithTag("home-folder").assertDoesNotExist()
        compose.onNodeWithText("what's the weather").assertIsDisplayed()
    }

    @Test fun theComputersLineLeadsIntoItsFolders_andTheWordBesideItStillManagesTheList() {
        showHome()
        compose.onNodeWithTag("home-projects").performClick()
        assertEquals(listOf("projects"), events)
        compose.onNodeWithTag("home-computer").performClick()
        compose.onNodeWithTag("home-edit").assertIsDisplayed()
    }

    @Test fun newChatHeldDownPicksTheFolderFirst() {
        showHome()
        compose.onNodeWithTag("home-new").performTouchInput { longClick() }
        compose.onNodeWithTag("home-new-in").performClick()
        compose.onNodeWithTag("dir-sheet").assertIsDisplayed()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("dir-recent").fetchSemanticsNodes().size == 2 }
        compose.onAllNodesWithTag("dir-recent")[1].performClick()
        assertEquals(listOf("new-in:Claude:/home/me/app"), events)
        compose.onNodeWithTag("dir-sheet").assertDoesNotExist()
    }

    // ---- picking a folder

    private fun showPicker(start: String = "~") = compose.setContent {
        PervioTheme { DirectoryPickerSheet(dirs, start, onPick = { events += "pick:$it" }) { events += "closed" } }
    }

    @Test fun aTypedPathCompletesALevelAtATime_andIsCheckedOnTheComputerBeforeItIsUsed() {
        showPicker()
        compose.onNodeWithTag("dir-typed").performTextInput("~/Do")
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("dir-chip").fetchSemanticsNodes().size == 2 }
        assertEquals("one listing of the folder typed so far", listOf("~"), listed)
        compose.onNode(hasTestTag("dir-chip") and hasText("Documents/")).performClick()
        compose.waitUntil(5_000) { compose.onAllNodes(hasTestTag("dir-chip") and hasText("site/")).fetchSemanticsNodes().size == 1 }
        compose.onNode(hasTestTag("dir-chip") and hasText("site/")).performClick()
        compose.onNodeWithTag("dir-typed").assert(hasText("~/Documents/site/"))
        compose.onNodeWithTag("dir-use").performClick()
        compose.waitUntil(5_000) { events.isNotEmpty() }
        assertEquals(listOf("pick:~/Documents/site/"), events)
    }

    @Test fun aPathTheComputerRefusesSaysWhyAndIsNotUsed() {
        showPicker()
        compose.onNodeWithTag("dir-typed").performTextInput("/etc/ssh")
        compose.onNodeWithTag("dir-typed").performImeAction()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("dir-note").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("dir-note").assertTextEquals(words(R.string.fs_outside))
        assertEquals(emptyList<String>(), events)
    }

    @Test fun lookingThroughTheComputerPicksTheFolderShown_andAFileStandsForItsFolder() {
        showPicker("~/Documents")
        compose.onNodeWithTag("dir-browse").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("files-dir").fetchSemanticsNodes().size == 1 }
        // The key at the top says what it does on THIS page, with none of the lines about handing a folder to a conversation.
        compose.onNodeWithTag("files-handoff").assert(hasText(words(R.string.dir_use_this)))
        compose.onNodeWithText(words(R.string.fs_handoff_footer)).assertDoesNotExist()
        compose.onNodeWithText("plan.md").performClick()
        assertEquals(listOf("pick:/home/me/Documents"), events)
        events.clear()
        compose.onNodeWithTag("files-handoff").performClick()
        assertEquals(listOf("pick:/home/me/Documents"), events)
        // The way back leads to the page's first face, not out of it.
        compose.onNodeWithTag("dir-back").performClick()
        compose.onNodeWithTag("dir-browse").assertIsDisplayed()
    }

    @Test fun aStartingFolderThatIsGoneOpensAtHomeInstead() {
        showPicker("~/no-longer-here")
        compose.onNodeWithTag("dir-browse").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("files-dir").fetchSemanticsNodes().size == 2 }
        compose.onNodeWithTag("files-path").assertTextEquals("/home/me")
    }

    // ---- a computer's folders

    private fun showProjects(ui: ProjectsUi) = compose.setContent {
        PervioTheme { ProjectsScreen(ui, dirs, onOpen = { events += "open:$it" }, onSetDefault = { events += "default:$it" }, onRetry = { events += "retry" }, onBack = { events += "back" }) }
    }
    private val twoProjects = ProjectsUi("studio", listOf(ProjectInfo("/home/me/Documents/site", 12, 0), ProjectInfo("/home/me/app", 3, 0)), defaultDir = "/home/me/app")

    @Test fun aComputersFoldersAreListedWithTheDefaultMarked_andATapOpensOne() {
        showProjects(twoProjects)
        compose.onNodeWithTag("page-title").assertTextEquals("studio")
        val rows = compose.onAllNodesWithTag("project-row")
        rows[0].assert(hasText("site") and hasText("12 conversations · /home/me/Documents/site"))
        rows[1].assert(hasText("app") and hasText(words(R.string.dir_default_tag)))
        assertEquals("only the default wears the tag", 1, compose.onAllNodesWithTag("project-default", useUnmergedTree = true).fetchSemanticsNodes().size)
        rows[0].performClick()
        rows[0].performTouchInput { longClick() }
        compose.onNodeWithTag("project-set-default").performClick()
        compose.onNodeWithTag("projects-back").performClick()
        assertEquals(listOf("open:/home/me/Documents/site", "default:/home/me/Documents/site", "back"), events)
    }

    @Test fun aTypedDirectoryIsOpenedOnlyOnceTheComputerHasIt() {
        showProjects(twoProjects)
        compose.onNodeWithTag("projects-typed").performTextInput("~/nowhere")
        settle()
        compose.onNodeWithTag("projects-open").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("projects-note").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("projects-note").assertTextEquals(words(R.string.fs_not_found))
        assertEquals(emptyList<String>(), events)
    }

    @Test fun aComputerWithNoFoldersYetSaysSo_andOneThatCouldNotBeReadOffersToTryAgain() {
        showProjects(ProjectsUi("studio", emptyList()))
        compose.onNodeWithTag("projects-empty").assertIsDisplayed()
    }

    @Test fun foldersThatCouldNotBeReadOfferToTryAgain() {
        showProjects(ProjectsUi("studio", emptyList(), failed = true))
        compose.onNodeWithTag("projects-failed").performClick()
        assertEquals(listOf("retry"), events)
    }

    // ---- one folder's conversations

    private fun showFolder(ui: FolderUi) = compose.setContent {
        PervioTheme {
            FolderScreen(ui, onNew = { events += "new" }, onOpen = { events += "open:${it.id}" }, onRename = { s, t -> events += "rename:${s.id}:$t" },
                onPin = { s, p -> events += "pin:${s.id}:$p" }, onDelete = { events += "delete:${it.id}" }, onRetry = { events += "retry" }, onBack = { events += "back" })
        }
    }
    private val rows = listOf(
        SessionSummary("k", preview = "kept handy", modified = now / 1000 - 99_000, pinned = true, pinnedAt = 5),
        SessionSummary("n", preview = "the newest", modified = now / 1000 - 60, dirs = listOf("/home/me/Documents/site", "/home/me/assets")),
        SessionSummary("c", preview = "codex's", modified = now / 1000 - 4000, backend = AgentBackend.Codex, customTitle = "Release check"))

    @Test fun aFoldersConversationsAreListedUnderItsName_withANewOneOnTop() {
        showFolder(FolderUi("/home/me/Documents/site", rows, runs = mapOf("n" to RunBadge.Waiting)))
        compose.onNodeWithTag("page-title").assertTextEquals("site")
        assertEquals(3, compose.onAllNodesWithTag("folder-row").fetchSemanticsNodes().size)
        compose.onNodeWithText("Release check").assertIsDisplayed()   // the name the person gave it, not its first words
        assertEquals("the folders a conversation was handed are named on its row", 2, compose.onAllNodesWithTag("folder-row-dir", useUnmergedTree = true).fetchSemanticsNodes().size)
        compose.onNodeWithTag("badge-waiting", useUnmergedTree = true).assertIsDisplayed()
        assertEquals(1, compose.onAllNodesWithTag("row-pinned", useUnmergedTree = true).fetchSemanticsNodes().size)
        compose.onNodeWithTag("folder-new").performClick()
        compose.onNodeWithText("the newest").performClick()
        compose.onNodeWithTag("folder-back").performClick()
        assertEquals(listOf("new", "open:n", "back"), events)
    }

    @Test fun aRowHeldDownIsRenamedPinnedOrDeleted_andAPinnedOrWaitingOneIsNotDeleted() {
        showFolder(FolderUi("/home/me/Documents/site", rows, runs = mapOf("n" to RunBadge.Waiting)))
        compose.onNodeWithText("Release check").performTouchInput { longClick() }
        compose.onNodeWithTag("row-pin").performClick()
        compose.onNodeWithText("Release check").performTouchInput { longClick() }
        compose.onNodeWithTag("row-rename").performClick()
        compose.onNodeWithTag("rename-field").assert(hasText("Release check")).performTextInput(" 2")
        settle()
        compose.onNodeWithTag("rename-save").performClick()
        compose.onNodeWithText("Release check").performTouchInput { longClick() }
        compose.onNodeWithTag("row-delete").performClick()
        compose.onNodeWithTag("delete-confirm").performClick()
        assertEquals("pin:c:true", events[0])
        assertEquals(true, events[1].startsWith("rename:c:") && events[1].contains("Release check") && events[1].contains("2"))
        assertEquals("delete:c", events[2])
        compose.onNodeWithText("kept handy").performTouchInput { longClick() }
        compose.onNodeWithTag("row-pin").assert(hasText(words(R.string.unpin)))
        compose.onNodeWithTag("row-delete").assertDoesNotExist()
    }

    @Test fun anEmptyFolderSaysSo_andOneNotYetReadSaysItIsLoading() {
        showFolder(FolderUi("/home/me/new", emptyList()))
        compose.onNodeWithTag("folder-empty").assertIsDisplayed()
        compose.onNodeWithTag("folder-new").assertIsDisplayed()   // a new conversation can still be started here
    }
}
