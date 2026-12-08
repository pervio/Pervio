package app.pervio

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.pervio.data.AppSettings
import app.pervio.push.NotifyMode
import app.pervio.ui.PervioTheme
import app.pervio.ui.SettingsScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The three notification choices on the settings page, as the iOS page has them: what each costs is in the row. */
@RunWith(AndroidJUnit4::class)
class NotifySettingsTest {
    @get:Rule val compose = createComposeRule()
    private fun words(id: Int, vararg args: Any): String = InstrumentationRegistry.getInstrumentation().targetContext.getString(id, *args)

    private val picked = mutableListOf<NotifyMode>()
    private var mode by mutableStateOf(NotifyMode.NoContent)
    private var behind by mutableStateOf(emptyList<String>())

    private fun show(available: Boolean = true) = compose.setContent {
        PervioTheme {
            SettingsScreen("", AppSettings.TextSize.System, notifyMode = mode, onLanguage = {}, onTextSize = {}, onNotifyMode = { picked += it; mode = it },
                onPrivacy = {}, onDone = {}, notifyBehind = behind, notifyAvailable = available)
        }
    }

    @Test fun threeChoicesEachSayingWhatItCosts_andTheOneInForceIsMarked() {
        show()
        compose.onNodeWithTag("settings-notify-full").performScrollTo()
            .assert(hasText(words(R.string.notify_full_title))).assert(hasText(words(R.string.notify_full_what))).assertIsNotSelected()
        compose.onNodeWithTag("settings-notify-nocontent").assert(hasText(words(R.string.notify_nocontent_what))).assertIsSelected()
        compose.onNodeWithTag("settings-notify-onopen").assert(hasText(words(R.string.notify_onopen_what))).assertIsNotSelected()
        // The words say Google where the iOS app's say Apple: this phone's notices go through Google.
        assertTrue(words(R.string.notify_full_what).contains("Google"))
        compose.onNodeWithTag("settings-notify-full").performClick()
        compose.onNodeWithTag("settings-notify-full").assertIsSelected()
        compose.onNodeWithTag("settings-notify-nocontent").assertIsNotSelected()
        compose.onNodeWithTag("settings-notify-onopen").performScrollTo().performClick()
        assertEquals(listOf(NotifyMode.Full, NotifyMode.OnOpen), picked)
        compose.onAllNodesWithTag("settings-notify-behind").assertCountEquals(0)
    }

    @Test fun aComputerNotYetToldIsNamed() {
        behind = listOf("studio", "mini")
        show()
        compose.onNodeWithTag("settings-notify-behind").performScrollTo()
            .assertTextEquals(words(R.string.settings_notify_behind, "studio" + words(R.string.settings_notify_behind_join) + "mini"))
        compose.runOnUiThread { behind = emptyList() }
        compose.onAllNodesWithTag("settings-notify-behind").assertCountEquals(0)
    }

    @Test fun withoutGooglesPushServiceOnlyTheLastCanBeChosen() {
        mode = NotifyMode.OnOpen
        show(available = false)
        compose.onNodeWithTag("settings-notify-full").performScrollTo().assertIsNotEnabled().performClick()
        compose.onNodeWithTag("settings-notify-nocontent").assertIsNotEnabled().performClick()
        assertTrue(picked.isEmpty())
        compose.onNode(hasText(words(R.string.push_unavailable))).performScrollTo().assertExists()
    }
}
