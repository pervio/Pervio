package app.pervio

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.pervio.core.workflow.ActionCommand
import app.pervio.core.workflow.CompiledAction
import app.pervio.core.workflow.ReportMarkdown
import app.pervio.core.workflow.WorkflowAction
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Where a report's buttons sit, checked again ON THE PHONE. The reading is
 * held to the computer's reader in ReportContractTest, which runs on the
 * desktop — but a phone reads patterns with an engine of its own (it refused
 * outright a setting the desktop takes, 2026-11-27), so the same six issues
 * are read here with the phone's, against the same frozen file.
 */
@RunWith(AndroidJUnit4::class)
class ReportContractOnDeviceTest {
    private fun asset(name: String) = InstrumentationRegistry.getInstrumentation().context.assets.open(name).use { it.readBytes().decodeToString() }
    private fun strings(a: JSONArray) = (0 until a.length()).map { a.getString(it) }
    private fun actions(a: JSONArray) = (0 until a.length()).map { a.getJSONObject(it) }.map { WorkflowAction(it.getString("match"), strings(it.getJSONArray("menu")), it.getString("run")) }

    @Test fun onThePhoneEveryButtonGroupIsWhereTheComputersReaderPutsIt() {
        val contract = JSONObject(asset("actions-contract.json"))
        val shipped = actions(contract.getJSONArray("actions"))
        val compiled = CompiledAction.compile(shipped)
        assertEquals(contract.getInt("compiledActionCount"), compiled.size)
        val reports = contract.getJSONObject("reports")
        val counts = ArrayList<Int>()
        for (name in listOf("papers-2026-07-18", "papers-2026-08-04", "papers-2026-08-06", "github-2026-08-04", "hostile-injection", "kinds-sampler")) {
            val theirs = reports.getJSONObject("$name.md").getJSONArray("buttonGroups").let { g -> (0 until g.length()).map { g.getJSONObject(it) } }
            val blocks = ReportMarkdown.collapsed(ReportMarkdown.blocks(asset("$name.md")), listOf("扫过")) { "Expand $it entries" }
            val mine = ReportMarkdown.actionHits(blocks, compiled)
            assertEquals("$name: the papers offered, in the page's order", theirs.map { strings(it.getJSONArray("groups")) }, mine.map { it.second.groups })
            assertEquals("$name: the kind of block each hangs off", theirs.map { it.getString("kind") }, mine.map { it.first.kind.wire })
            assertEquals("$name: the words each offers", theirs.map { strings(it.getJSONArray("buttons")) }, mine.map { it.second.action.menu })
            counts += mine.size
        }
        assertEquals(listOf(66, 1, 20, 0, 2, 5), counts)
        // The broken shapes are dropped on the phone exactly as on the computer.
        val cases = contract.getJSONArray("compileCases").let { c -> (0 until c.length()).map { c.getJSONObject(it) } }
        assertEquals(cases.map { it.getInt("keptCount") }, cases.map { CompiledAction.compile(actions(it.getJSONArray("actions"))).size })
        // And the command a real paper's button builds names that paper.
        val first = ReportMarkdown.actionHits(ReportMarkdown.blocks(asset("papers-2026-08-06.md")), compiled).first().second
        assertEquals("~/.pervio/bin/pervio-feedback --id '2608.04788' --verdict '👍'", ActionCommand.build(first.action.run, first.groups, "👍"))
    }
}
