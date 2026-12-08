package app.pervio

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.pervio.core.chat.Conversation
import app.pervio.core.chat.Engines
import app.pervio.core.chat.ModelMenu
import app.pervio.core.chat.ProviderInfo
import app.pervio.core.chat.ProviderPreset
import app.pervio.core.sessions.AgentBackend
import app.pervio.ui.ChatActions
import app.pervio.ui.ChatConfig
import app.pervio.ui.ChatScreen
import app.pervio.ui.ChatUi
import app.pervio.ui.CredentialSections
import app.pervio.ui.PervioTheme
import app.pervio.ui.ProviderActions
import app.pervio.ui.ProviderFormSheet
import app.pervio.ui.ProvidersSection
import app.pervio.ui.ProvidersUi
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Third-party providers and the computer's sign-ins, as pages: picking a
 * provider for a conversation, the form that adds or changes one, the
 * computer's own list, and the two secrets written there. Nothing is sent
 * anywhere here; the real writes are held in ProvidersTest and SandboxSmokeTest.
 */
@RunWith(AndroidJUnit4::class)
class ProviderViewsTest {
    @get:Rule val compose = createComposeRule()

    private val events = mutableListOf<String>()
    private val sent = mutableListOf<String>()
    private fun words(id: Int, vararg args: Any): String = InstrumentationRegistry.getInstrumentation().targetContext.getString(id, *args)
    private fun settle() { androidx.test.espresso.Espresso.closeSoftKeyboard(); compose.waitForIdle() }

    private val glm = ProviderInfo("glm", "claude", "智谱 GLM", "https://open.example/api/anthropic", listOf("glm-5", "glm-5-air"), "glm-5", hasKey = true, modelsSource = "live")
    private val bare = ProviderInfo("bare", "claude", "Bare", "https://bare.example/anthropic", emptyList(), "", hasKey = false)
    private val theirs = ProviderInfo("claude-settings", "claude", "From settings", "https://corp.example/anthropic", listOf("corp-1"), "corp-1", hasKey = true, source = "claude-settings")
    private val kimi = ProviderPreset("kimi", "Kimi", note = "Moonshot's coding plan.", models = listOf("k2", "k2-turbo"), defaultModel = "k2", regions = listOf(
        ProviderPreset.Region("cn", "China", "https://cn.example/anthropic", "https://cn.example/v1", "https://cn.example/v1/models"),
        ProviderPreset.Region("intl", "International", "https://intl.example/anthropic", "https://intl.example/v1", "")))
    private val engines = Engines("/c", "/x", "", "", providers = listOf(glm, bare, theirs), presets = listOf(kimi))

    private fun actions(ui: ProvidersUi = ProvidersUi(engines)) = ProviderActions(ui,
        save = { payload, done -> sent += payload; done() }, refresh = { events += "refresh:$it" }, remove = { events += "remove:$it" },
        refreshRoster = { events += "roster" }, claudeToken = { events += "claude:$it" }, cursorKey = { events += "cursor:$it" }, cursorLogin = { events += "login" })

    // ---- a conversation's provider

    private val menu = ModelMenu()
    private fun showChat(ui: ChatUi, withForm: Boolean = true) = compose.setContent {
        PervioTheme {
            ChatScreen(ui, menu = menu, on = ChatActions({}, {}, {}, {}, { _, _ -> }, {}, {}, {}, {}, {}, model = { events += "model:$it" },
                provider = { events += "provider:$it" }, providers = if (withForm) actions() else null, providerSaved = { name, isNew -> events += "saved:$name:$isNew" }))
        }
    }
    private fun openSettings() {
        compose.onNodeWithTag("chat-agent").performClick()
        compose.onNodeWithTag("chat-settings").performClick()
        compose.onNodeWithTag("config-sheet").assertIsDisplayed()
    }

    @Test fun theSettingsOfferTheAccountAndTheComputersProvidersForThisAgent() {
        showChat(ChatUi(providers = listOf(glm, bare)))
        openSettings()
        compose.onNodeWithTag("config-provider").performScrollTo().assert(hasText(words(R.string.provider_account_default))).performClick()
        compose.onNodeWithTag("config-provider-account").assertIsDisplayed()
        compose.onNodeWithTag("config-provider-bare").assert(hasText("Bare · " + words(R.string.provider_no_key)))   // said before it is picked, not after a turn fails
        compose.onNodeWithTag("config-provider-glm").performClick()
        assertEquals(listOf("provider:glm"), events)
    }

    @Test fun theProviderInUseIsShownWithItsMakersMark() {
        // (a provider with no preset of ours — an endpoint of one's own — gets a disc with its first letter)
        showChat(ChatUi(providers = listOf(glm.copy(preset = "glm"), bare), config = ChatConfig(model = "glm-5", provider = "glm")))
        compose.onNodeWithTag("chat-provider", useUnmergedTree = true).assertTextEquals("智谱 GLM")
        openSettings()
        compose.onNodeWithTag("config-provider-mark", useUnmergedTree = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("config-provider-url", useUnmergedTree = true).assertTextEquals("https://open.example/api/anthropic")
    }

    @Test fun onAProviderTheModelsAreThatProvidersOwn() {
        showChat(ChatUi(providers = listOf(glm, bare), config = ChatConfig(model = "glm-5", provider = "glm")))
        openSettings()
        compose.onNodeWithTag("config-provider").performScrollTo().assert(hasText("智谱 GLM"))
        compose.onNodeWithTag("config-provider-url").assertTextEquals("https://open.example/api/anthropic")
        compose.onNodeWithTag("config-model-pick").performScrollTo().performClick()
        compose.onNodeWithTag("config-model-glm-5-air").performClick()
        assertEquals(listOf("model:glm-5-air"), events)
        compose.onNodeWithText("Models 智谱 GLM offers (from its provider file on the computer).").assertExists()
        // Back to the account from the same menu.
        compose.onNodeWithTag("config-provider").performScrollTo().performClick()
        compose.onNodeWithTag("config-provider-account").performClick()
        assertEquals("provider:", events.last())
    }

    @Test fun aProviderTheComputerNoLongerListsIsNotShownAsChosen() {
        showChat(ChatUi(providers = listOf(bare), config = ChatConfig(provider = "gone")))
        openSettings()
        compose.onNodeWithTag("config-provider").performScrollTo().assert(hasText(words(R.string.provider_account_default)))
        compose.onNodeWithTag("config-provider-url").assertDoesNotExist()
    }

    @Test fun cursorHasNoProviders_andWithNoneOnTheComputerThePageSaysHowToAddOne() {
        showChat(ChatUi(agent = AgentBackend.Cursor, providers = emptyList(), cursorNeedsLogin = true))
        openSettings()
        compose.onNodeWithTag("config-provider").assertDoesNotExist()
        compose.onNodeWithTag("config-cursor-login-hint").performScrollTo().assert(hasText(words(R.string.cursor_login_hint), substring = true))
    }

    @Test fun withNoProvidersYetTheSettingsSayWhereOneIsAdded_andAddingOpensTheForm() {
        showChat(ChatUi(conversation = Conversation(), providers = emptyList()))
        openSettings()
        compose.onNodeWithText(words(R.string.provider_none_hint)).assertExists()
        compose.onNodeWithTag("config-provider-add").performScrollTo().performClick()
        compose.onNodeWithTag("provider-form").assertIsDisplayed()
    }

    // ---- the form

    private fun showForm(editing: ProviderInfo? = null, ui: ProvidersUi = ProvidersUi(engines), agent: AgentBackend = AgentBackend.Claude) = compose.setContent {
        PervioTheme { ProviderFormSheet(actions(ui), editing, agent, onSaved = { events += "saved:$it" }) { events += "closed" } }
    }
    private fun payload() = JSONObject(sent.single())

    @Test fun aProviderTypedByHandIsSentAsTyped_andOnlyOnceItCanBe() {
        showForm()
        compose.onNodeWithTag("provider-save").performClick()
        assertTrue("nothing typed, nothing sent", sent.isEmpty())
        compose.onNodeWithTag("provider-name").performScrollTo().performTextInput("Local")
        compose.onNodeWithTag("provider-url").performScrollTo().performTextInput("https://local.example/anthropic")
        settle()
        compose.onNodeWithTag("provider-save").performClick()
        assertTrue("a new provider needs its key", sent.isEmpty())
        compose.onNodeWithTag("provider-key").performScrollTo().performTextInput("sk-typed-once")
        compose.onNodeWithTag("provider-models").performScrollTo().performTextInput("m1, m2")
        settle()
        compose.onNodeWithTag("provider-save").performClick()
        val p = payload()
        assertEquals(listOf("local", "claude", "https://local.example/anthropic", "sk-typed-once", "chat"), listOf("name", "engine", "baseUrl", "apiKey", "wireApi").map { p.getString(it) })
        assertEquals("""["m1","m2"]""", p.getJSONArray("models").toString())
        assertFalse("typed by hand: no vendor is asked for anything", p.has("fetchModels") || p.has("preset"))
        assertEquals(listOf("saved:local"), events)
    }

    @Test fun aVendorFillsInTheRestOnceItsRegionIsPicked() {
        showForm(agent = AgentBackend.Codex)
        compose.onNodeWithTag("provider-vendor").performClick()
        compose.onNodeWithTag("provider-vendor-1").assert(hasText("Kimi")).performClick()
        compose.onNodeWithTag("provider-name").performScrollTo().assert(hasText("kimi"))
        compose.onNodeWithTag("provider-models").performScrollTo().assert(hasText("k2, k2-turbo"))
        compose.onNodeWithTag("provider-url").performScrollTo().assertTextEquals("")   // two regions: nothing is assumed
        compose.onNodeWithTag("provider-key").performScrollTo().performTextInput("sk-k")
        settle()
        compose.onNodeWithTag("provider-save").performClick()
        assertTrue("no region, no save", sent.isEmpty())
        compose.onNodeWithTag("provider-region").performScrollTo().assert(hasText(words(R.string.provider_region_pick))).performClick()
        compose.onNodeWithTag("provider-region-0").performClick()
        compose.onNodeWithTag("provider-url").performScrollTo().assertTextEquals("https://cn.example/v1")   // the address for THIS agent
        compose.onNodeWithTag("provider-save").performClick()
        val p = payload()
        assertEquals(listOf("kimi", "codex", "kimi", "cn", "https://cn.example/v1/models"), listOf("name", "engine", "preset", "region", "modelsUrl").map { p.getString(it) })
        assertTrue("the vendor's own list is asked for on save", p.getBoolean("fetchModels"))
        // The other agent gets the vendor's other address.
        compose.onNodeWithTag("provider-engine-Claude").performScrollTo().performClick()
        compose.onNodeWithTag("provider-url").performScrollTo().assertTextEquals("https://cn.example/anthropic")
    }

    @Test fun anAddressThatDoesNotSuitTheAgentIsSaidAndLeftAsTyped() {
        showForm()
        compose.onNodeWithTag("provider-url").performScrollTo().performTextInput("https://api.example.com/v1")
        compose.onNodeWithTag("provider-url-hint").assert(hasText(words(R.string.provider_url_looks_openai), substring = true))
        compose.onNodeWithTag("provider-url").assertTextEquals("https://api.example.com/v1")
        compose.onNodeWithTag("provider-engine-Codex").performScrollTo().performClick()
        compose.onNodeWithTag("provider-url-hint").assertDoesNotExist()
        compose.onNodeWithTag("provider-wire-responses").performScrollTo().assertExists()   // Codex alone has a wire to choose
    }

    @Test fun changingOneKeepsItsNameAndItsKeyUnlessAnotherIsTyped() {
        showForm(editing = glm)
        // The file's name on the computer: shown, and not a field that takes typing.
        compose.onNodeWithTag("provider-name").performScrollTo().assert(hasText("glm")).assertIsNotEnabled()
        compose.onNodeWithText(words(R.string.provider_key_keep)).assertExists()
        compose.onNodeWithTag("provider-save").performClick()
        val p = payload()
        assertEquals("glm", p.getString("name"))
        assertFalse("no key typed: none is sent, and the computer keeps its own", p.has("apiKey"))
        assertEquals("""["glm-5","glm-5-air"]""", p.getJSONArray("models").toString())
    }

    @Test fun withNoVendorTableThePageSaysSoAndCanAskAgain_andARefusalIsShownInTheComputersWords() {
        showForm(ui = ProvidersUi(Engines("/c", "", "", "", probeError = "pervio-provider is missing"), formError = "add: name must be [a-z0-9][a-z0-9_-]{0,31}"))
        compose.onNodeWithTag("provider-presets-missing").assert(hasText("pervio-provider is missing", substring = true))
        compose.onNodeWithTag("provider-presets-refresh").performClick()
        assertEquals(listOf("roster"), events)
        compose.onNodeWithTag("provider-error").performScrollTo().assertTextEquals("add: name must be [a-z0-9][a-z0-9_-]{0,31}")
    }

    // ---- the computer's own list, and its sign-ins

    private fun showComputer(ui: ProvidersUi = ProvidersUi(engines)) = compose.setContent {
        PervioTheme { Column(Modifier.verticalScroll(rememberScrollState())) { ProvidersSection(actions(ui)) { events += "form:${it?.name}" }; CredentialSections(actions(ui)) } }
    }

    @Test fun theComputersProvidersAreListed_oursChangedRefreshedAndDeleted_theirsLeftAlone() {
        showComputer()
        val rows = compose.onAllNodesWithTag("provider-row")
        assertEquals(3, rows.fetchSemanticsNodes().size)
        rows[0].assert(hasText("智谱 GLM") and hasText("https://open.example/api/anthropic · glm-5") and hasText(words(R.string.provider_models_live)))
        rows[1].assert(hasText("· no key"))
        rows[2].assert(hasText("settings.json"))
        rows[0].performClick()
        rows[0].performTouchInput { longClick() }
        compose.onNodeWithTag("provider-refresh").performClick()
        rows[0].performTouchInput { longClick() }
        compose.onNodeWithTag("provider-delete").performClick()
        // One found in the agent's own settings is the agent's: neither opened nor offered a menu.
        rows[2].performClick()
        rows[2].performTouchInput { longClick() }
        compose.onNodeWithTag("provider-delete").assertDoesNotExist()
        compose.onNodeWithTag("provider-add").performScrollTo().performClick()
        assertEquals(listOf("form:glm", "refresh:glm", "remove:glm", "form:null"), events)
    }

    @Test fun withNoProvidersTheSectionSaysWhatOneIs() {
        showComputer(ProvidersUi(Engines("/c", "", "", ""), note = "The vendor did not answer."))
        compose.onNodeWithTag("providers-none").assertIsDisplayed()
        compose.onNodeWithTag("providers-note").assertTextEquals("The vendor did not answer.")
    }

    @Test fun claudesTokenIsSentOnceAndTheFieldForgetsIt() {
        showComputer(ProvidersUi(engines, claudeNote = ProvidersUi.Outcome(true)))
        compose.onNodeWithTag("claude-token-save").performScrollTo().performClick()
        assertTrue("nothing typed, nothing sent", events.isEmpty())
        compose.onNodeWithTag("claude-token-field").performScrollTo().performTextInput("tok-123")
        settle()
        compose.onNodeWithTag("claude-token-save").performScrollTo().performClick()
        compose.onNodeWithTag("claude-token-field").assertTextEquals("")
        compose.onNodeWithTag("claude-token-clear").performClick()
        assertEquals(listOf("claude:tok-123", "claude:"), events)
        compose.onNodeWithTag("claude-token-note").performScrollTo().assertTextEquals(words(R.string.credential_saved))
    }

    @Test fun cursorIsSignedInThroughALink_orGivenAKeyInstead() {
        showComputer(ProvidersUi(engines.copy(cursorKey = true), cursorLoginError = "timed out waiting for the sign-in", cursorNote = ProvidersUi.Outcome(null, "")))
        compose.onNodeWithTag("cursor-status").performScrollTo().assertTextEquals(words(R.string.cursor_login_status))
        compose.onNodeWithTag("cursor-login").performScrollTo().assert(hasText(words(R.string.cursor_login_button))).performClick()
        compose.onNodeWithTag("cursor-login-error").assert(hasText(words(R.string.cursor_login_failed, "timed out waiting for the sign-in")))
        // The key is the other way, folded away until asked for.
        compose.onNodeWithTag("cursor-key-field").assertDoesNotExist()
        compose.onNodeWithTag("cursor-key-toggle").performScrollTo().performClick()
        compose.onNodeWithTag("cursor-key-on-file").performScrollTo().assertTextEquals(words(R.string.cursor_key_on_file))
        compose.onNodeWithTag("cursor-key-note").assertTextEquals(words(R.string.credential_write_failed))
        compose.onNodeWithTag("cursor-key-field").performScrollTo().performTextInput("key-9")
        settle()
        compose.onNodeWithTag("cursor-key-save").performScrollTo().performClick()
        assertEquals(listOf("login", "cursor:key-9"), events)
    }

    @Test fun aCursorAlreadySignedInOnTheComputerSaysNoKeyIsNeeded_andWhileSigningInThePageWaits() {
        showComputer(ProvidersUi(engines.copy(cursorLogin = true), cursorLoginBusy = true))
        compose.onNodeWithTag("cursor-status").performScrollTo().assertTextEquals(words(R.string.cursor_file_login))
        compose.onNodeWithTag("cursor-login").assert(hasText(words(R.string.cursor_login_waiting))).performClick()
        assertTrue("one sign-in at a time", events.isEmpty())
    }
}
