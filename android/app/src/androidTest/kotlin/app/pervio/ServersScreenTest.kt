package app.pervio

import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.pervio.core.chat.Engines
import app.pervio.core.provision.ProvisionOutcome
import app.pervio.data.ServerProfile
import app.pervio.ui.ChatActions
import app.pervio.ui.ChatScreen
import app.pervio.ui.ChatUi
import app.pervio.ui.DirSource
import app.pervio.ui.HomeScreen
import app.pervio.ui.HomeState
import app.pervio.ui.PervioTheme
import app.pervio.ui.ServersActions
import app.pervio.ui.ServersScreen
import app.pervio.core.chat.Conversation
import app.pervio.core.chat.ServerFs
import app.pervio.core.events.AgentEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The saved computers as a page of their own, with the one thing that cannot
 * be undone — forgetting a computer and the key saved for it — always asked
 * about first; and the conversation page's way to a new conversation in
 * another folder.
 */
@RunWith(AndroidJUnit4::class)
class ServersScreenTest {
    @get:Rule val compose = createComposeRule()

    private val events = mutableListOf<String>()
    private fun words(id: Int, vararg args: Any): String = InstrumentationRegistry.getInstrumentation().targetContext.getString(id, *args)

    private val mini = ServerProfile(id = "p1", name = "mini", host = "mini.local", port = 2222, username = "me", projectDir = "~", pinnedHostKey = "ssh-ed25519 AAAA")
    private val studio = ServerProfile(id = "p2", name = "studio", host = "10.0.0.7", username = "dev", projectDir = "~/code", pinnedHostKey = "ssh-ed25519 BBBB")

    private fun show(computers: List<ServerProfile>) = compose.setContent {
        PervioTheme {
            ServersScreen(computers, homeId = "p1", engines = { if (it == "p1") Engines(claude = "/opt/claude", codex = "", cursor = "", tmux = "/usr/bin/tmux") else null },
                on = ServersActions(back = { events += "back" }, add = { events += "add" }, open = { events += "open ${it.id}" }, setHome = { events += "home ${it.id}" },
                    edit = { events += "edit ${it.id}" }, delete = { events += "delete ${it.id}" }))
        }
    }

    private fun row(name: String) = hasTestTag("server-row") and hasText(name)

    @Test fun everyComputerIsListedWithItsAddressAndWhatItHas_andTheHomeOneIsMarked() {
        show(listOf(mini, studio))
        compose.onNodeWithTag("page-title").assertTextEquals(words(R.string.home_servers))
        // The port is an address, written as it is — never "2,222".
        compose.onNode(row("mini")).assert(hasText("me@mini.local:2222")).assert(hasText("claude ✓ · codex ✗ · cursor ✗ · tmux ✓")).assert(hasText(words(R.string.servers_home_badge)))
        compose.onNode(row("studio")).assert(hasText("dev@10.0.0.7:22"))
        compose.onAllNodesWithTag("server-home", useUnmergedTree = true).assertCountEquals(1)
        compose.onNode(row("studio")).performClick()
        compose.onNodeWithTag("servers-add").performClick()
        compose.onNodeWithTag("servers-back").performClick()
        assertEquals(listOf("open p2", "add", "back"), events)
    }

    @Test fun heldDownAComputerCanBeMadeHomeEditedOrDeleted_andDeletingIsAskedAboutFirst() {
        show(listOf(mini, studio))
        // The one already leading the home page cannot be picked for it again.
        compose.onNode(row("mini")).performTouchInput { longClick() }
        compose.onNodeWithTag("server-set-home").assertIsNotEnabled()
        compose.onNodeWithTag("server-edit").performClick()
        compose.onNode(row("studio")).performTouchInput { longClick() }
        compose.onNodeWithTag("server-set-home").performClick()
        assertEquals(listOf("edit p1", "home p2"), events)
        // Deleting throws away what was typed in to reach it: nothing happens until the question is answered.
        compose.onNode(row("studio")).performTouchInput { longClick() }
        compose.onNodeWithTag("server-delete").performClick()
        compose.onNodeWithTag("server-delete-prompt").assertTextEquals(words(R.string.servers_delete_ask))
        assertTrue(events.none { it.startsWith("delete") })
        compose.onNodeWithTag("server-delete-cancel").performClick()
        compose.onAllNodesWithTag("server-delete-prompt").assertCountEquals(0)
        assertTrue(events.none { it.startsWith("delete") })
        compose.onNode(row("studio")).performTouchInput { longClick() }
        compose.onNodeWithTag("server-delete").performClick()
        compose.onNodeWithTag("server-delete-confirm").performClick()
        assertEquals("delete p2", events.last())
    }

    @Test fun withNoComputerThePageSaysHowToBegin() {
        show(emptyList())
        compose.onNode(hasText(words(R.string.servers_none_title)) and hasAnyAncestor(hasTestTag("servers-empty")), useUnmergedTree = true).assertExists()
        compose.onAllNodesWithTag("server-row").assertCountEquals(0)
        compose.onNodeWithTag("servers-add").performClick()
        assertEquals(listOf("add"), events)
    }

    @Test fun theSmallMenuOnTheHomePageAsksBeforeRemovingToo() {
        compose.setContent {
            PervioTheme {
                HomeScreen(HomeState.Ready(mini, ProvisionOutcome.UpToDate, emptyList()), listOf(mini), onRetry = {}, onAllowLocalNetwork = {}, onOpen = {}, onNew = {}, onAddComputer = {},
                    onSwitch = {}, onRemove = { events += "remove $it" })
            }
        }
        compose.onNodeWithTag("home-computer").performClick()
        compose.onNodeWithTag("home-remove").performClick()
        compose.onNodeWithTag("home-remove-prompt").assertTextEquals(words(R.string.servers_delete_ask))
        assertTrue(events.isEmpty())
        compose.onNodeWithTag("home-remove-cancel").performClick()
        assertTrue(events.isEmpty())
        compose.onNodeWithTag("home-computer").performClick()
        compose.onNodeWithTag("home-remove").performClick()
        compose.onNodeWithTag("home-remove-confirm").performClick()
        assertEquals(listOf("remove p1"), events)
    }

    // ---- a new conversation in another folder

    private val dirs = DirSource(
        list = { path -> ServerFs.Listing(if (path.startsWith("~")) path.replaceFirst("~", "/home/me") else path, listOf(ServerFs.Entry("site", isDir = true)), 1) },
        recent = { listOf(app.pervio.core.sessions.ProjectInfo("/home/me/app", 4, 100), app.pervio.core.sessions.ProjectInfo("/home/me/site", 2, 90)) })

    private fun chat(ui: ChatUi, withDirs: Boolean = true) = compose.setContent {
        PervioTheme {
            ChatScreen(ui, on = ChatActions(back = {}, draft = {}, send = {}, stop = {}, answer = { _, _ -> }, runMode = {}, permissionMode = {}, agent = {}, reconnect = {}, dismissNotice = {},
                newChat = { events += "new here" }, dirs = if (withDirs) dirs else null, newIn = { dir, carry -> events += "new in $dir carry=$carry" }))
        }
    }

    @Test fun aConversationThatHasSaidSomethingOffersANewOneElsewhere_withOrWithoutItself() {
        chat(ChatUi(conversation = Conversation(sessionId = "s1").userSays("first words").apply(AgentEvent.TextDelta("ok")).streamEnded(), projectDir = "/home/me/app"))
        compose.onNodeWithTag("chat-new").performClick()
        compose.onNodeWithTag("chat-new-elsewhere").assert(hasText(words(R.string.new_elsewhere)))
        compose.onNodeWithTag("chat-new-carry").assert(hasText(words(R.string.new_elsewhere_carry))).performClick()
        // The folder is picked on the computer. Picking the one the conversation is already in changes nothing…
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("dir-recent").fetchSemanticsNodes().size == 2 }
        compose.onAllNodesWithTag("dir-recent")[0].performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("dir-sheet").fetchSemanticsNodes().isEmpty() }
        assertTrue(events.isEmpty())
        // …another one starts the new conversation there, with this one going along.
        compose.onNodeWithTag("chat-new").performClick()
        compose.onNodeWithTag("chat-new-carry").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("dir-recent").fetchSemanticsNodes().size == 2 }
        compose.onAllNodesWithTag("dir-recent")[1].performClick()
        compose.waitUntil(5_000) { events.isNotEmpty() }
        // And without it.
        compose.onNodeWithTag("chat-new").performClick()
        compose.onNodeWithTag("chat-new-elsewhere").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("dir-recent").fetchSemanticsNodes().size == 2 }
        compose.onAllNodesWithTag("dir-recent")[1].performClick()
        compose.waitUntil(5_000) { events.size == 2 }
        assertEquals(listOf("new in /home/me/site carry=true", "new in /home/me/site carry=false"), events)
    }

    @Test fun aConversationThatHasSaidNothingHasNothingToCarry_andWithoutAComputerToAskNeitherIsOffered() {
        chat(ChatUi(projectDir = "/home/me/app"))
        compose.onNodeWithTag("chat-new").performClick()
        compose.onNodeWithTag("chat-new-elsewhere").assertExists()
        compose.onAllNodesWithTag("chat-new-carry").assertCountEquals(0)
    }

    @Test fun withNothingToPickAFolderFromTheMenuIsAsItWas() {
        chat(ChatUi(conversation = Conversation(sessionId = "s1").userSays("first words").apply(AgentEvent.TextDelta("ok")).streamEnded()), withDirs = false)
        compose.onNodeWithTag("chat-new").performClick()
        compose.onNodeWithTag("chat-new-here").assertExists()
        compose.onAllNodesWithTag("chat-new-elsewhere").assertCountEquals(0)
        compose.onAllNodesWithTag("chat-new-carry").assertCountEquals(0)
    }
}
