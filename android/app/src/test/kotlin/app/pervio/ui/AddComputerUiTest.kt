package app.pervio.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/**
 * A message about what went wrong stays until the person changes something —
 * and a keyboard telling the form the SAME text again is not a change.
 */
class AddComputerUiTest {
    private val refused = AddComputerUi(host = "mini.local", username = "me", secret = "k", problem = AddComputerUi.Problem.Login)

    @Test fun aFieldReportedAgainUnchangedLeavesTheMessageUp() {
        val after = refused.edited { it.copy(username = "me") }
        assertEquals(AddComputerUi.Problem.Login, after.problem)
        assertSame("nothing changed, so nothing is rebuilt", refused, after)
    }

    @Test fun aFieldReallyChangedTakesTheMessageDown() {
        val after = refused.edited { it.copy(username = "you") }
        assertNull(after.problem)
        assertEquals("you", after.username)
    }
}
