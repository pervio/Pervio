package app.pervio

import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.pervio.core.chat.WebPreview.ListeningPort
import app.pervio.ui.PervioTheme
import app.pervio.ui.WebPortsSheet
import app.pervio.ui.WebPreviewScreen
import app.pervio.ui.WebPreviewUi
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The web preview's two faces given states: the menu of what is listening on
 * the computer, and the page's frame while the pipe is being made, up, or
 * down. A real page through a real pipe is held in SandboxSmokeTest.
 */
@RunWith(AndroidJUnit4::class)
class WebPreviewScreenTest {
    @get:Rule val compose = createComposeRule()
    private val events = mutableListOf<String>()
    private fun words(id: Int, vararg args: Any): String = InstrumentationRegistry.getInstrumentation().targetContext.getString(id, *args)

    private fun showPorts(ports: List<ListeningPort>?) = compose.setContent { PervioTheme { WebPortsSheet(ports, onOpen = { events += "open:$it" }) { events += "closed" } } }

    @Test fun whatIsListeningIsListedWithTheProgramBehindIt_andATapOpensIt() {
        showPorts(listOf(ListeningPort(5173, "loopback", "node", 812, System.currentTimeMillis() / 1000 - 3600), ListeningPort(8000, "all", "python3.12", 77, 0)))
        val rows = compose.onAllNodesWithTag("web-port")
        assertEquals(2, rows.fetchSemanticsNodes().size)
        rows[0].assert(hasText(":5173") and hasText("node", substring = true) and hasText(words(R.string.web_only_computer), substring = true))
        rows[1].assert(hasText(":8000") and hasText("python3.12"))   // reachable from elsewhere, started nobody knows when: only what is known is said
        rows[1].performClick()
        assertEquals(listOf("open:8000"), events)
    }

    @Test fun aPortCanBeTypedByHand_andOnlyOneThatIsAPortOpens() {
        showPorts(emptyList())
        compose.onNodeWithTag("web-ports-none").assertTextEquals(words(R.string.web_none))
        compose.onNodeWithTag("web-port-open").performClick()
        compose.onNodeWithTag("web-port-typed").performTextInput("0")
        compose.onNodeWithTag("web-port-open").performClick()
        assertEquals("neither nothing nor zero is a port", emptyList<String>(), events)
        compose.onNodeWithTag("web-port-typed").performTextInput("3000x")   // only its digits are taken
        androidx.test.espresso.Espresso.closeSoftKeyboard(); compose.waitForIdle()
        compose.onNodeWithTag("web-port-open").performClick()
        assertEquals(listOf("open:3000"), events)
    }

    private fun showPage(ui: WebPreviewUi, canShoot: Boolean = true) = compose.setContent {
        PervioTheme {
            WebPreviewScreen(ui, onReconnect = { events += "reconnect" }, onRetarget = { p, path -> events += "retarget:$p$path" }, onOpenBrowser = { events += "browser:$it" },
                onShot = if (canShoot) ({ _, port -> events += "shot:$port" }) else null, onClose = { events += "close" })
        }
    }

    @Test fun whileThePipeIsBeingMadeThePageSaysSo_andNoPictureCanBeTaken() {
        showPage(WebPreviewUi(port = 5173))
        compose.onNodeWithTag("web-address").assertTextEquals("localhost:5173")
        compose.onNode(hasText(words(R.string.web_connecting)) and hasAnyAncestor(hasTestTag("web-status"))).assertExists()   // the line at the foot says it too
        compose.onNodeWithTag("web-shot").performClick()
        compose.onNodeWithTag("web-back").performClick()
        assertEquals("nothing to picture, nowhere to go back to", emptyList<String>(), events)
        compose.onNodeWithTag("web-close").performClick()
        assertEquals(listOf("close"), events)
    }

    @Test fun aComputerThatWillNotCarryConnectionsSaysThat_andRetryTriesAgain() {
        showPage(WebPreviewUi(port = 5173, phase = WebPreviewUi.Phase.Down(WebPreviewUi.Why.ForwardRefused)))
        compose.onNodeWithTag("web-down").assertTextEquals(words(R.string.web_forward_refused))
        compose.onNodeWithTag("web-retry").performClick()
        compose.onNodeWithTag("web-reconnect").assert(hasText(words(R.string.web_tunnel_off))).performClick()
        assertEquals(listOf("reconnect", "reconnect"), events)
    }

    @Test fun anotherReasonIsGivenAsItCame_andAClosedPreviewSaysNothingMoreThanThatItIsDown() {
        showPage(WebPreviewUi(port = 5173, phase = WebPreviewUi.Phase.Down(WebPreviewUi.Why.Other, "Opening `direct-tcpip` channel failed: Connection refused")))
        compose.onNodeWithTag("web-down").assertTextEquals("Opening `direct-tcpip` channel failed: Connection refused")
    }

    @Test fun thePausedLineSaysItIsComingBack_andWithNoConversationThereIsNoPictureKey() {
        showPage(WebPreviewUi(port = 5173, phase = WebPreviewUi.Phase.Paused), canShoot = false)
        compose.onNode(hasText(words(R.string.web_paused)) and hasAnyAncestor(hasTestTag("web-status"))).assertExists()
        compose.onNodeWithTag("web-shot").assertDoesNotExist()
    }
}
