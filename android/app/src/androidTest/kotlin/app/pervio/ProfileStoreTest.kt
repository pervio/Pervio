package app.pervio

import android.content.Context
import androidx.core.content.edit
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.pervio.data.ProfileStore
import app.pervio.data.ServerProfile
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/**
 * Run became what a conversation starts in (2026-11-30). A computer saved
 * before that carries "Chat" written out, though nobody chose it: it is turned
 * to Run once, and whatever the person chooses afterwards stays. Held here
 * against the saved form itself, in a place of this test's own — never the
 * app's saved computers.
 */
@RunWith(AndroidJUnit4::class)
class ProfileStoreTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val place = "pervio-test-${UUID.randomUUID().toString().take(8)}"
    private fun raw() = context.getSharedPreferences(place, Context.MODE_PRIVATE)

    @After fun forget() {
        context.deleteSharedPreferences(place)
    }

    /** What an earlier build wrote for a computer nobody had switched: every field, "runMode":false among them, and no mark. */
    private fun savedByAnEarlierBuild(vararg names: String) {
        val list = names.joinToString(",") { """{"id":"id-$it","name":"$it","host":"h","username":"u","runMode":false,"permissionMode":"plan"}""" }
        raw().edit(commit = true) { putString("pervio.profiles.v1", "[$list]").putString("pervio.homeProfileId.v1", "id-${names.first()}") }
    }

    @Test fun computersSavedBeforeTheChangeAreTurnedToRun_once() {
        savedByAnEarlierBuild("mini", "laptop")
        val store = ProfileStore(context, place)
        assertEquals(listOf(true, true), store.profiles.map { it.runMode })
        assertEquals("nothing else about them is touched", listOf("plan", "plan"), store.profiles.map { it.permissionMode })
        assertEquals("id-mini", store.home?.id)

        // The person switches one to Chat: that is theirs, and the next launch leaves it.
        store.upsert(store.profiles[0].copy(runMode = false))
        assertEquals(listOf(false, true), ProfileStore(context, place).profiles.map { it.runMode })
        assertEquals(listOf(false, true), ProfileStore(context, place).profiles.map { it.runMode })
    }

    @Test fun aNewInstallHasNothingToTurn_andAChoiceMadeLaterStays() {
        val store = ProfileStore(context, place)
        assertTrue(store.profiles.isEmpty())
        store.upsert(ServerProfile(id = "a", host = "h", username = "u"))
        assertTrue("a computer added now starts in Run", ProfileStore(context, place).profiles.single().runMode)
        store.upsert(store.profiles.single().copy(runMode = false))
        assertFalse(ProfileStore(context, place).profiles.single().runMode)
    }

    /** Forgetting every computer does not bring the turning back: one remembered afterwards with Chat chosen keeps it. */
    @Test fun afterEverythingIsForgottenAChoiceStillStays() {
        savedByAnEarlierBuild("mini")
        val store = ProfileStore(context, place)
        store.clear()
        assertTrue(store.profiles.isEmpty())
        store.upsert(ServerProfile(id = "b", host = "h", username = "u", runMode = false))
        assertFalse(ProfileStore(context, place).profiles.single().runMode)
    }
}
