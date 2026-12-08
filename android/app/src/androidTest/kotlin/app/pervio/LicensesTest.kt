package app.pervio

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.pervio.ui.LicensesScreen
import app.pervio.ui.OpenSource
import app.pervio.ui.PervioTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.zip.ZipFile

/**
 * The open-source licences page: every text it names is in the app and is
 * the licence it says, a row opens onto its text and back, and no native
 * library is shipped that the page does not account for.
 */
@RunWith(AndroidJUnit4::class)
class LicensesTest {
    @get:Rule val compose = createComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun text(path: String) = context.assets.open(path).use { it.readBytes().decodeToString() }

    @Test fun everyTextThePageNamesIsInTheApp_andIsTheLicenceItSays() {
        for (w in OpenSource.works) {
            assertTrue("${w.name} has a text or the place its terms are", w.texts.isNotEmpty() || w.terms != null)
            for (path in w.texts) {
                val t = text(path)
                assertTrue("$path is the whole of a licence: ${t.length}", t.length > 400)
                val says = when {
                    path.endsWith("apache-2.0.txt") -> "Apache License"
                    path.startsWith("licenses/notice-") -> "Copyright"
                    path.startsWith("licenses/mit-") || path.endsWith("bouncycastle.txt") -> "Permission is hereby granted, free of charge"
                    path.endsWith("freetype-ftl.txt") -> "The FreeType Project LICENSE"
                    path.endsWith("llvm-libcxx.txt") -> "LLVM Exceptions"
                    path.endsWith("bsd-protobuf.txt") -> "Redistribution and use in source and binary forms"
                    path.endsWith("GUST-FONT-LICENSE.txt") -> "GUST Font License"
                    path.endsWith("OFL.txt") -> "SIL OPEN FONT LICENSE"
                    else -> error("a text the test does not know: $path")
                }
                // Spaces as the text has them: one licence writes "free  of charge" with two.
                assertTrue("$path says \"$says\"", t.replace(Regex("\\s+"), " ").contains(says, ignoreCase = true))
            }
        }
        // FreeType's licence asks to be credited in the documentation, in these words.
        assertEquals("Portions of this software are copyright © 2024 The FreeType Project (www.freetype.org). All rights reserved.",
            OpenSource.works.single { it.name == "FreeType" }.credit)
        // Each MIT text carries its own copyright line.
        for ((path, holder) in listOf("licenses/mit-androidmath.txt" to "AndroidMath", "licenses/mit-libvterm.txt" to "Paul Evans",
                "licenses/mit-freetype-jni.txt" to "Martín Lombardo", "licenses/mit-slf4j.txt" to "QOS.ch", "licenses/bouncycastle.txt" to "Bouncy Castle",
                "licenses/mit-iosmath.txt" to "MathChat", "licenses/mit-lobe-icons.txt" to "LobeHub"))
            assertTrue("$path names $holder", text(path).lines().any { it.contains("Copyright", true) && it.contains(holder) })
    }

    /** What each native library in the app is, by the work on the page it comes from. A library not here is one the page has not been told about. */
    @Test fun everyNativeLibraryInTheAppIsOnThePage() {
        val from = mapOf("libmain.so" to listOf("AndroidMath, iosMath", "FreeType", "freetype-jni"), "libc++_shared.so" to listOf("libc++"), "libjni_cb_term.so" to listOf("termlib", "libvterm"),
            "libandroidx.graphics.path.so" to listOf("AndroidX, Jetpack Compose"), "libdatastore_shared_counter.so" to listOf("AndroidX, Jetpack Compose"))
        val shipped = ZipFile(context.applicationInfo.sourceDir).use { zip -> zip.entries().toList().map { it.name }.filter { it.startsWith("lib/") && it.endsWith(".so") }.map { it.substringAfterLast('/') }.toSet() }
        assertTrue("the app carries native code: $shipped", shipped.isNotEmpty())
        for (lib in shipped) {
            val works = from[lib] ?: error("$lib is in the app and on no row of the licences page")
            for (name in works) assertTrue("$name is on the page", OpenSource.works.any { it.name == name })
        }
    }

    /** The agents' marks in the app are lobe-icons' (via the iOS app): while they ship, so does their notice. */
    @Test fun theAgentMarksThatShipAreCredited() {
        val res = context.resources
        val marks = listOf("agent_claude", "agent_codex", "agent_cursor").filter { res.getIdentifier(it, "drawable", context.packageName) != 0 }
        assertTrue("the marks are in the app: $marks", marks.isNotEmpty())
        assertTrue(OpenSource.works.any { it.name == "lobe-icons" && "licenses/mit-lobe-icons.txt" in it.texts })
    }

    @Test fun aRowOpensOntoItsLicence_andBackComesToTheList() {
        compose.setContent { PervioTheme { LicensesScreen(onBack = {}) } }
        compose.onAllNodesWithTag("license-row").assertCountEquals(OpenSource.works.size)
        compose.onNode(hasTestTag("license-row") and hasText("FreeType", substring = false)).performScrollTo().performClick()
        compose.onNodeWithTag("license-page").assertExists()
        compose.onNodeWithTag("license-credit").assertExists()
        compose.waitUntil(3_000) { compose.onAllNodesWithTag("license-text").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("license-back").performClick()
        compose.onNodeWithTag("licenses-page").assertExists()
        compose.onAllNodesWithTag("license-page").assertCountEquals(0)

        // One whose terms are Google's to publish: where they are, and no text of ours.
        compose.onNode(hasTestTag("license-row") and hasText("Google Play services", substring = true)).performScrollTo().performClick()
        compose.onNodeWithTag("license-terms").assertExists()
        compose.onAllNodesWithTag("license-text").assertCountEquals(0)
    }

    @Test fun settingsLeadsToThePage() {
        var opened = 0
        compose.setContent { PervioTheme { app.pervio.ui.SettingsScreen("", app.pervio.data.AppSettings.TextSize.System, notifyMode = app.pervio.push.NotifyMode.Full,
            onLanguage = {}, onTextSize = {}, onNotifyMode = {}, onPrivacy = {}, onDone = {}, onLicenses = { opened++ }) } }
        compose.onNodeWithTag("settings-licenses").performScrollTo().performClick()
        assertEquals(1, opened)
    }
}
