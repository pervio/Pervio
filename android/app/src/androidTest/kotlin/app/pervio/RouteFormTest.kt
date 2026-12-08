package app.pervio

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.pervio.data.AuthKind
import app.pervio.data.HopAuth
import app.pervio.data.JumpHop
import app.pervio.data.ServerProfile
import app.pervio.ui.AddComputerScreen
import app.pervio.ui.AddComputerUi
import app.pervio.ui.AddComputerViewModel
import app.pervio.ui.PervioTheme
import app.pervio.ui.RouteActions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.Rule
import org.junit.runner.RunWith

/**
 * The route section of the add/edit page, driven through the page's own
 * logic: rows added, opened out, reordered and removed, and what stands in a
 * route's way said while it is being written. Nothing here dials anything —
 * fetching and trusting a hop's key is held against the real sandbox in
 * SandboxSmokeTest.
 */
@RunWith(AndroidJUnit4::class)
class RouteFormTest {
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

    private val vm = AddComputerViewModel(ApplicationProvider.getApplicationContext())
    private fun words(id: Int, vararg args: Any): String = InstrumentationRegistry.getInstrumentation().targetContext.getString(id, *args)

    private fun show() = compose.setContent {
        PervioTheme {
            val ui by vm.ui.collectAsState()
            AddComputerScreen(ui, onEdit = vm::edit, onCheck = vm::check, onTrust = vm::trust, onBackToForm = vm::backToForm, onAllowLocalNetwork = {}, onClose = {},
                route = RouteActions(vm::addHop, vm::removeHop, vm::moveHop, vm::editHop, vm::fetchHopKey, vm::trustHop))
        }
    }
    private val ui: AddComputerUi get() = vm.ui.value

    @Test fun withNoHopsThePageSaysItConnectsStraightAndAHopIsOneTapAway() {
        vm.begin(); show()
        compose.onNodeWithTag("route-empty").performScrollTo().assertTextEquals(words(R.string.route_empty))
        compose.onNodeWithTag("route-add").performScrollTo().performClick()
        assertEquals(1, compose.onAllNodesWithTag("route-hop").fetchSemanticsNodes().size)
        compose.onNodeWithTag("route-empty").assertDoesNotExist()
        // A row just added has no address: said at once, and it is not pinned.
        compose.onNodeWithTag("route-blank").performScrollTo().assertTextEquals(words(R.string.route_blank_row))
        compose.onNodeWithTag("route-hop-unpinned", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("hop-host").performScrollTo().performTextInput("bastion.example")
        compose.onNodeWithTag("route-blank").assertDoesNotExist()
        assertEquals("bastion.example:22", ui.route.single().endpoint)
        assertEquals("the usual set-up: the computer's own key opens it", HopAuth.Profile, ui.route.single().auth)
    }

    @Test fun aHopWithAKeyOfItsOwnAsksForIt_andSaysSoWhenClosed() {
        vm.begin(); show()
        compose.onNodeWithTag("route-add").performScrollTo().performClick()
        compose.onNodeWithTag("hop-host").performScrollTo().performTextInput("10.0.0.7")
        // Typing raises the keyboard and the page moves with it: a tap aimed while it moves lands where the key was
        // (this test failed once in a whole run for it, 2026-11-27, and never alone).
        androidx.test.espresso.Espresso.closeSoftKeyboard(); compose.waitForIdle()
        compose.onNodeWithTag("hop-secret").assertDoesNotExist()
        compose.onNodeWithTag("hop-auth").performScrollTo().performClick()
        compose.onNodeWithTag("hop-auth-key").performClick()
        compose.onNodeWithTag("route-no-credential").performScrollTo().assertTextEquals(words(R.string.route_hop_no_credential))
        compose.onNodeWithTag("hop-secret").performScrollTo().performTextInput("-----BEGIN OPENSSH PRIVATE KEY-----")
        compose.onNodeWithTag("route-no-credential").assertDoesNotExist()
        // Closed, the row still names the machine and says it has a key of its own.
        compose.onNodeWithTag("route-hop-summary").performScrollTo().performClick()
        compose.onNodeWithTag("hop-host").assertDoesNotExist()
        compose.onNodeWithTag("route-hop-summary").assert(hasText("10.0.0.7:22") and hasText(words(R.string.route_hop_own_credential)) and hasText(words(R.string.route_hop_title, 1)))
        // A sign-in method changed drops what was typed for the other one.
        compose.onNodeWithTag("route-hop-summary").performClick()
        compose.onNodeWithTag("hop-auth").performScrollTo().performClick()
        compose.onNodeWithTag("hop-auth-password").performClick()
        assertEquals("", ui.route.single().secret)
    }

    @Test fun underAPasswordLoginAHopNeverRidesTheComputersOwn() {
        vm.begin(); show()
        compose.onNodeWithTag("add-auth-password").performScrollTo().performClick()
        compose.onNodeWithTag("route-add").performScrollTo().performClick()
        assertEquals("a hop added under a password login starts with a password of its own", HopAuth.Password, ui.route.single().auth)
        compose.onNodeWithTag("hop-auth").performScrollTo().performClick()
        compose.onNodeWithTag("hop-auth-key").assertExists()
        compose.onNodeWithTag("hop-auth-profile").assertDoesNotExist()
        compose.onNodeWithTag("route-shared-password").assertDoesNotExist()
    }

    @Test fun aRouteSavedEarlierThatSharesAPasswordIsShownAsItIsAndRefused() {
        // What a route written before the rule looks like: the computer by password, its hop on "same as the server".
        vm.beginEdit(ServerProfile(id = "old", host = "10.0.0.9", username = "me", authKind = AuthKind.Password, pinnedHostKey = "ssh-ed25519 AAAA",
            route = listOf(JumpHop(id = "h1", host = "bastion.example", pinnedHostKey = "ssh-ed25519 BBBB"))))
        show()
        compose.onNodeWithTag("route-shared-password").performScrollTo().assertTextEquals(words(R.string.route_hop_shared_password))
        compose.onNodeWithTag("route-hop-pinned", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("add-secret").performScrollTo().performTextInput("the-password")
        settle()
        compose.onNodeWithTag("add-check").performScrollTo().performClick()
        compose.onNodeWithTag("add-problem").performScrollTo().assertTextEquals(words(R.string.route_hop_shared_password))
        assertEquals("nothing was dialed", AddComputerUi.Step.Editing, ui.step)
        // Opened, the row shows the setting it has, so that it can be changed.
        compose.onNodeWithTag("route-hop-summary").performScrollTo().performClick()
        compose.onNodeWithTag("hop-auth").performScrollTo().assert(hasText(words(R.string.route_hop_auth_profile))).performClick()
        compose.onNodeWithTag("hop-auth-profile").assertExists()
        compose.onNodeWithTag("hop-auth-password").performClick()
        compose.onNodeWithTag("route-shared-password").assertDoesNotExist()
    }

    @Test fun aHopsKeyCannotBeFetchedThroughOneThatIsNotPinned_andHopsMoveAndGo() {
        vm.begin(); show()
        repeat(2) { compose.onNodeWithTag("route-add").performScrollTo().performClick() }
        compose.onAllNodesWithTag("hop-host")[0].performScrollTo().performTextInput("first.example")
        compose.onAllNodesWithTag("hop-host")[1].performScrollTo().performTextInput("second.example")
        // The second is reached through the first, which nobody has vouched for yet.
        compose.onNodeWithTag("hop-blocked").performScrollTo().assertTextEquals(words(R.string.route_hop_blocked, 1))
        val before = ui
        compose.onAllNodesWithTag("hop-fetch")[1].performScrollTo().performClick()
        assertTrue("nothing was asked of anyone", ui.route.none { it.probing } && ui == before)

        // Order is the meaning of a route: the second moved up is now the first.
        compose.onNodeWithTag("hop-up").performScrollTo().performClick()
        assertEquals(listOf("second.example", "first.example"), ui.route.map { it.host })
        compose.onNodeWithTag("hop-down").performScrollTo().performClick()
        assertEquals(listOf("first.example", "second.example"), ui.route.map { it.host })
        compose.onAllNodesWithTag("hop-remove")[0].performScrollTo().performClick()
        assertEquals(listOf("second.example"), ui.route.map { it.host })
        compose.onNodeWithTag("hop-blocked").assertDoesNotExist()
    }

    @Test fun savingWithAnUnpinnedHopSaysToPinItFirst() {
        vm.begin(); show()
        compose.onNodeWithTag("add-host").performTextInput("10.0.0.9")
        compose.onNodeWithTag("add-username").performTextInput("me")
        compose.onNodeWithTag("add-secret").performScrollTo().performTextInput("a-key")
        settle()
        compose.onNodeWithTag("route-add").performScrollTo().performClick()
        compose.onNodeWithTag("hop-host").performScrollTo().performTextInput("bastion.example")
        androidx.test.espresso.Espresso.closeSoftKeyboard()
        compose.onNodeWithTag("add-check").performScrollTo().performClick()
        compose.onNodeWithTag("add-problem").performScrollTo().assertTextEquals(words(R.string.route_unpinned))
        assertEquals(AddComputerUi.Step.Editing, ui.step)
    }
}
