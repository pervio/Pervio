package app.pervio.push

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Where a tapped notification lands: the iOS app's rules, read off the same threads the computer stamps. */
class NotificationRouteTest {
    @Test fun aThreadSaysWhatTheNoticeWasAbout() {
        assertEquals(NotificationRoute.Run("0123456789ab"), NotificationRoute.parse("pervio-run-0123456789ab"))
        assertEquals(NotificationRoute.Workflow("wf1a2b3c"), NotificationRoute.parse("pervio-wf-wf1a2b3c"))
        for (home in listOf("pervio-digest", "pervio-approve", "pervio-deploy")) assertEquals(home, NotificationRoute.Home, NotificationRoute.parse(home))
        // What it does not know, it does not guess at: the app opens where it was.
        for (other in listOf(null, "", "pervio-run-", "pervio-wf-", "pervio-group-9aa7eacf05c9", "something", "pervio-run-a/../b", "pervio-run-" + "a".repeat(65)))
            assertNull(other, NotificationRoute.parse(other))
    }

    @Test fun theThreadsAreTheOnesTheComputerAndTheIosAppUse() {
        val ios = File("../../ios/Sources/Models/NotificationRoute.swift").readText()
        for (piece in listOf("thread.hasPrefix(\"pervio-run-\")", "thread.hasPrefix(\"pervio-wf-\")", "case \"pervio-digest\", \"pervio-approve\", \"pervio-deploy\": return .home"))
            assertTrue("the iOS app has: $piece", ios.contains(piece))
        val run = File("../../server/bin/pervio-run").readText()
        assertTrue(run.contains("\"--thread\", \"pervio-run-\" + run_id"))
        // What the computer sends a thread under, and what it lets through, are what this reads.
        val push = File("../../server/bin/pervio-push").readText()
        assertTrue(push.contains("FCM_THREAD_RE = re.compile(r\"pervio-[a-z]{2,16}(-[A-Za-z0-9_-]{1,64})?\\Z\")"))
        val relay = File("../../server/gateway/pervio_fcm.py").readText()
        assertTrue(relay.contains("out[\"data\"] = {\"thread\": thread}"))
        assertEquals("thread", PervioMessagingService.THREAD)
    }
}
