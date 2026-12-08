package app.pervio

import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.pervio.core.provision.ConnectDoctor
import app.pervio.core.provision.ConnectDoctor.Check
import app.pervio.core.provision.ConnectDoctor.Finding
import app.pervio.core.provision.ConnectDoctor.Verdict
import app.pervio.core.provision.ProvisionOutcome
import app.pervio.data.ServerProfile
import app.pervio.net.RouteRefused
import app.pervio.ui.DoctorSheet
import app.pervio.ui.DoctorUi
import app.pervio.ui.HomeScreen
import app.pervio.ui.HomeState
import app.pervio.ui.PervioTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The check-up's page given findings, and the home page's ways out of a connection that failed. */
@RunWith(AndroidJUnit4::class)
class DoctorSheetTest {
    @get:Rule val compose = createComposeRule()
    private val events = mutableListOf<String>()
    private fun words(id: Int, vararg args: Any): String = InstrumentationRegistry.getInstrumentation().targetContext.getString(id, *args)
    private fun show(ui: DoctorUi) = compose.setContent { PervioTheme { DoctorSheet(ui, onRerun = { events += "rerun" }, onClose = { events += "close" }) } }

    @Test fun eachThingLookedAtIsARowWithHowItWentAndWhatWasFound() {
        show(DoctorUi(ConnectDoctor.judge("CLAUDE=/opt/homebrew/bin/claude\nCREDS=no\nPYTHON=\nSCRIPTS=no\n").let { listOf(Check("ssh", Verdict.Pass, Finding.SshPass)) + it }))
        val rows = compose.onAllNodesWithTag("doctor-check")
        assertEquals(8, rows.fetchSemanticsNodes().size)
        rows[0].assert(hasText(words(R.string.doctor_ssh_title)) and hasText(words(R.string.doctor_ssh_pass)))
        rows[1].assert(hasText(words(R.string.doctor_claude_title)) and hasText("/opt/homebrew/bin/claude"))   // a pass shows where it was found
        rows[2].assert(hasText(words(R.string.doctor_creds_title)) and hasText(words(R.string.doctor_creds_missing)))   // Claude is the one agent: red
        rows[3].assert(hasText(words(R.string.doctor_codex_title)) and hasText(words(R.string.doctor_agent_absent)))
        rows[4].assert(hasText(words(R.string.doctor_cursor_title)) and hasText(words(R.string.doctor_agent_absent)))
        rows[5].assert(hasText(words(R.string.doctor_antigravity_title)) and hasText(words(R.string.doctor_agent_absent)))
        rows[6].assert(hasText(words(R.string.doctor_python_title)) and hasText(words(R.string.doctor_python_missing)))
        rows[7].assert(hasText(words(R.string.doctor_scripts_title)) and hasText(words(R.string.doctor_scripts_will_pave)))
        assertEquals("ssh, claude and the scripts forecast", 3, compose.onAllNodesWithTag("doctor-pass", useUnmergedTree = true).fetchSemanticsNodes().size)
        assertEquals("the login and python", 2, compose.onAllNodesWithTag("doctor-fail", useUnmergedTree = true).fetchSemanticsNodes().size)
        assertEquals("codex, cursor and antigravity, not installed and not needed", 3, compose.onAllNodesWithTag("doctor-note", useUnmergedTree = true).fetchSemanticsNodes().size)
        compose.onNodeWithTag("doctor-rerun").performClick()
        compose.onNodeWithTag("doctor-done").performClick()
        assertEquals(listOf("rerun", "close"), events)
    }

    @Test fun aComputerThatCannotBeReachedSaysWhyAndTheRestIsNotGuessedAt() {
        show(DoctorUi(ConnectDoctor.run { throw app.pervio.core.ssh.SshConnectException("10.0.0.5", 22, java.net.ConnectException("Connection refused")) }))
        compose.onAllNodesWithTag("doctor-check")[0].assert(hasText(words(R.string.doctor_ssh_refused)))
        assertEquals(5, compose.onAllNodesWithTag("doctor-skipped", useUnmergedTree = true).fetchSemanticsNodes().size)
        assertEquals(5, compose.onAllNodes(hasText(words(R.string.doctor_skipped), substring = true)).fetchSemanticsNodes().size)
    }

    /** The person's report (2026-11-29): Codex alone is not a fault. Nothing red; Claude and Cursor grey, saying so. */
    @Test fun aComputerWithCodexAloneShowsNoRed() {
        show(DoctorUi(listOf(Check("ssh", Verdict.Pass, Finding.SshPass)) + ConnectDoctor.judge("CLAUDE=\nCREDS=no\nCODEX=/Users/me/.local/bin/codex\nCURSOR=\nPYTHON=/usr/bin/python3\nSCRIPTS=yes\n")))
        assertEquals(6, compose.onAllNodesWithTag("doctor-check").fetchSemanticsNodes().size)
        assertEquals(0, compose.onAllNodesWithTag("doctor-fail", useUnmergedTree = true).fetchSemanticsNodes().size)
        assertEquals(3, compose.onAllNodesWithTag("doctor-note", useUnmergedTree = true).fetchSemanticsNodes().size)
        compose.onAllNodesWithTag("doctor-check")[1].assert(hasText(words(R.string.doctor_claude_title)) and hasText(words(R.string.doctor_agent_absent)))
        compose.onAllNodesWithTag("doctor-check")[2].assert(hasText(words(R.string.doctor_codex_title)) and hasText("/Users/me/.local/bin/codex"))
    }

    /** No agent at all: four red rows, each saying how to install its agent, the first that any one will do. */
    @Test fun aComputerWithNoAgentSaysHowToInstallEach() {
        show(DoctorUi(listOf(Check("ssh", Verdict.Pass, Finding.SshPass)) + ConnectDoctor.judge("CLAUDE=\nCREDS=no\nCODEX=\nCURSOR=\nPYTHON=/usr/bin/python3\nSCRIPTS=yes\n")))
        assertEquals(4, compose.onAllNodesWithTag("doctor-fail", useUnmergedTree = true).fetchSemanticsNodes().size)
        val rows = compose.onAllNodesWithTag("doctor-check")
        rows[1].assert(hasText(words(R.string.doctor_claude_missing)))
        rows[2].assert(hasText(words(R.string.doctor_codex_missing)))
        rows[3].assert(hasText(words(R.string.doctor_cursor_missing)))
        rows[4].assert(hasText(words(R.string.doctor_antigravity_missing)))
        // Each install command is a line of its own, in both languages: nothing before or after it to be copied along with it.
        for (id in listOf(R.string.doctor_claude_missing, R.string.doctor_codex_missing, R.string.doctor_cursor_missing, R.string.doctor_antigravity_missing)) {
            val zh = words(id).split('\n'); val en = english(id).split('\n')
            for (cmd in listOf("npm install -g @anthropic-ai/claude-code", "npm install -g @openai/codex", "brew install --cask codex", "curl https://cursor.com/install -fsS | bash",
                "brew install --cask antigravity-cli", "curl -fsSL https://antigravity.google/cli/install.sh | bash"))
                if (words(id).contains(cmd)) { assertTrue("$cmd alone on its line: $zh", cmd in zh); assertTrue("$cmd alone on its line: $en", cmd in en) }
        }
        assertEquals("curl https://cursor.com/install -fsS | bash", words(R.string.doctor_cursor_missing).split('\n').last())
    }

    private fun english(id: Int): String {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val config = android.content.res.Configuration(base.resources.configuration).apply { setLocale(java.util.Locale.ENGLISH) }
        return base.createConfigurationContext(config).getString(id)
    }

    @Test fun whatIsNotOneOfTheUsualReasonsIsGivenAsItCame() {
        show(DoctorUi(listOf(Check("ssh", Verdict.Fail, Finding.SshOther, "flux capacitor misaligned"))))
        compose.onNodeWithTag("doctor-check").assert(hasText("flux capacitor misaligned\n" + words(R.string.doctor_ssh_generic)))
    }

    @Test fun whileItIsLookingItSaysSoAndCannotBeStartedAgain() {
        show(DoctorUi(running = true))
        compose.onNodeWithText(words(R.string.doctor_running)).assertExists()
        compose.onNodeWithTag("doctor-rerun").performClick()
        assertEquals(emptyList<String>(), events)
    }

    // ---- the home page's ways out

    private val profile = ServerProfile(id = "p1", name = "studio", host = "studio.local", username = "me", pinnedHostKey = "k")
    private fun showHome(state: HomeState) = compose.setContent {
        PervioTheme {
            HomeScreen(state, listOf(profile), onRetry = { events += "retry" }, onAllowLocalNetwork = {}, onOpen = {}, onNew = {}, onAddComputer = {}, onSwitch = {}, onRemove = {},
                onEditComputer = { events += "edit:${it.id}" }, onCheckup = { events += "checkup" })
        }
    }

    @Test fun aComputerThatCannotBeReachedOffersTheCheckUp() {
        showHome(HomeState.Failed(profile, HomeState.Why.Unreachable, "studio.local:22"))
        compose.onNodeWithTag("home-open-settings").assertDoesNotExist()
        compose.onNodeWithTag("home-checkup").assert(hasText(words(R.string.doctor_open))).performClick()
        assertEquals(listOf("checkup"), events)
    }

    @Test fun aLoginTheComputerRefusedLeadsToItsSettings() {
        showHome(HomeState.Failed(profile, HomeState.Why.Login, "studio.local:22"))
        compose.onNodeWithTag("home-checkup").assertDoesNotExist()
        compose.onNodeWithTag("home-open-settings").performClick()
        assertEquals(listOf("edit:p1"), events)
    }

    @Test fun aRouteThatWasNotDialedSaysWhichHopAndWhy() {
        showHome(HomeState.Failed(profile, HomeState.Why.Route, "10.0.0.7:22", RouteRefused(RouteRefused.Why.MissingSecret, 2, "10.0.0.7:22")))
        compose.onNodeWithTag("status-failed").assert(hasText(words(R.string.home_failed_route_missing_secret, 2, "10.0.0.7:22")))
        compose.onNodeWithTag("home-open-settings").assertExists()
    }
}
