package app.pervio.keep

import app.pervio.push.NotifyMode
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The line in the shade while a turn goes on says what the task is only to
 * someone who chose notifications with content; to anyone else it is the
 * app's name (2026-11-29: it showed the task's first line whatever the setting).
 */
class KeepConnectedTitleTest {
    @Test fun onlyFullNotificationsPutTheTaskInTheShade() {
        val task = "把 X 客户合同里的违约金改成 5%"
        assertEquals(task, KeepConnected.shownTitle(NotifyMode.Full, task))
        assertEquals("", KeepConnected.shownTitle(NotifyMode.NoContent, task))
        assertEquals("", KeepConnected.shownTitle(NotifyMode.OnOpen, task))
    }
}
