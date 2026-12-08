package app.pervio.core.workflow

import app.pervio.core.CommandResult
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** "No such workflow" is told apart from everything else a status read can answer, so a page stops asking about one that is not there. */
class WorkflowMissingTest {
    @Test fun theComputersNoSuchWorkflowIsMissing_andNothingElseIs() {
        assertTrue(Workflows.isMissing(CommandResult("", "pervio-orchestrate: no such workflow\n", 3)))
        assertFalse("a ledger", Workflows.isMissing(CommandResult("{\"wf_id\":\"w1\"}", "", 0)))
        assertFalse("a failure of another kind", Workflows.isMissing(CommandResult("", "pervio-orchestrate: bad spec\n", 2)))
        assertFalse("a dropped command", Workflows.isMissing(CommandResult("", "", null)))
        assertFalse("the words with another exit", Workflows.isMissing(CommandResult("", "no such workflow", 1)))
    }
}
