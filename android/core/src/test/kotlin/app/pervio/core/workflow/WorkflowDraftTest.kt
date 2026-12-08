package app.pervio.core.workflow

import app.pervio.core.sessions.AgentBackend
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** A workflow being written: stages into a spec and a spec back into stages, what stands in the way of running it, and what it carries untouched. */
class WorkflowDraftTest {
    private fun draft(vararg stages: List<DraftStep>): WorkflowDraft {
        var key = 100L
        return WorkflowDraft(name = "n", dir = "/w", stages = stages.map { DraftStage(key++, it) })
    }
    private fun step(id: String, prompt: String = "do it", key: Long = id.hashCode().toLong()) = DraftStep(key, id, prompt = prompt)

    @Test fun stagesBecomeASpecInWhichEachStepWaitsForTheWholeStageBefore() {
        val spec = draft(listOf(step("plan")), listOf(step("a", "use {{plan.output}}"), step("b")), listOf(step("merge", "{{a.output}} {{b.output}}"))).build()
        assertEquals(listOf("plan", "a", "b", "merge"), spec.steps.map { it.id })
        assertEquals(listOf(emptyList(), listOf("plan"), listOf("plan"), listOf("a", "b")), spec.steps.map { it.dependsOn })
        assertEquals("n", spec.name); assertEquals("/w", spec.dir)
        // A new workflow: one step, for the agent in use, in the folder in use.
        WorkflowDraft.fresh("~/app", AgentBackend.Codex).let { d ->
            assertEquals(listOf("step1"), d.steps.map { it.stepId }); assertEquals(AgentBackend.Codex, d.steps.single().backend); assertEquals("~/app", d.dir)
            assertEquals("a step with nothing to say cannot run", "Step “step1” needs a prompt.", d.problem)
        }
        assertEquals("no folder named means the home folder", "~", draft(listOf(step("a"))).copy(dir = "  ").build().dir)
    }

    @Test fun eachAgentKeepsItsOwnSettings_andOnlyTheChosenOnesAreWritten() {
        val d = DraftStep(1, "s", prompt = "p", perm = "acceptEdits", claudeModel = "claude-fable-5-2", claudeEffort = "high", sandbox = "read-only", codexModel = "gpt-6.1-sol", codexEffort = "low",
            cursorModel = "composer-3", allowNetwork = true, allowDispatch = true)
        d.toStep(emptyList()).let { assertEquals(listOf("acceptEdits", null, "claude-fable-5-2", "high", true, true), listOf(it.perm, it.sandbox, it.model, it.effort, it.allowNetwork, it.allowDispatch)) }
        // Changed to Codex: its own model and level, its sandbox, and nothing of Claude's — not the model, not the permission, not the network switch.
        d.copy(backend = AgentBackend.Codex).toStep(emptyList()).let { assertEquals(listOf(null, "read-only", "gpt-6.1-sol", "low", null, null), listOf(it.perm, it.sandbox, it.model, it.effort, it.allowNetwork, it.allowDispatch)) }
        // Cursor: its own model, how it runs, no level.
        d.copy(backend = AgentBackend.Cursor).toStep(emptyList()).let { assertEquals(listOf("acceptEdits", null, "composer-3", null), listOf(it.perm, it.sandbox, it.model, it.effort)) }
        // What is left empty is not written at all.
        assertEquals("""{"id":"s","backend":"claude","prompt":"p","dependsOn":[],"perm":"default"}""", DraftStep(1, "s", prompt = "p").toStep(emptyList()).toJson().toString())
    }

    @Test fun aShellStepRunsItsLine_andCarriesNothingOfAnAgents() {
        val d = DraftStep(1, "fetch", isShell = true, command = "  fetch --since 1d \n", stdinText = " {{rank.json}} ", prompt = "ignored", fanoutOver = "{{x.output}}", retryText = "2", isOptional = true,
            verify = " test -s out ", dirOverride = " ~/.pervio/papers ")
        val s = d.toStep(listOf("rank"))
        assertEquals("fetch --since 1d", s.command); assertEquals("{{rank.json}}", s.stdin); assertNull("a shell step does not fan out", s.fanout)
        assertEquals(2, s.retry); assertEquals(true, s.isOptional); assertEquals("test -s out", s.verify); assertEquals("~/.pervio/papers", s.dir)
        // A shell step carries nothing of an agent's: no permission, no model, no switch only a turn reads — whatever it was before it became one.
        DraftStep(2, "x", isShell = true, command = "ls", perm = "bypassPermissions", claudeModel = "claude-fable-5-2", claudeEffort = "high", allowNetwork = true, allowDispatch = true).toStep(emptyList()).let {
            assertEquals("""{"id":"x","backend":"claude","prompt":"","dependsOn":[],"command":"ls"}""", it.toJson().toString())
        }
        // Turned back into an agent's step, the line and what was fed to it are not sent.
        d.copy(isShell = false).toStep(emptyList()).let { assertNull(it.command); assertNull(it.stdin); assertEquals("{{x.output}}", it.fanout?.over) }
        assertEquals("a retry count that is not one is not sent", null, d.copy(retryText = "many").toStep(emptyList()).retry)
        assertEquals(null, d.copy(retryText = "0").toStep(emptyList()).retry)
    }

    @Test fun aFanOutSendsHowToSplitOnlyWhenThereIsSomethingToSplit() {
        val base = DraftStep(1, "each", prompt = "read {{item}}", fanoutOver = "{{list.output}}", fanoutMax = "20", fanoutMaxParallel = " 3 ")
        base.toStep(emptyList()).fanout!!.let { assertNull("numbered is the computer's own default", it.split); assertEquals(20, it.max); assertEquals(3, it.maxParallel) }
        assertEquals("lines", base.copy(fanoutSplit = "lines").toStep(emptyList()).fanout!!.split)
        // A parsed array is already items: no way of splitting is sent, whatever the picker was left on.
        assertNull(base.copy(fanoutOver = "{{list.json}}", fanoutSplit = "lines").toStep(emptyList()).fanout!!.split)
        assertEquals("item", base.fanoutVar); assertEquals("paper", base.copy(fanoutAs = "paper").fanoutVar)
    }

    @Test fun whatStandsInTheWayIsSaidInTheIosAppsWords() {
        assertEquals("Add at least one step.", WorkflowDraft().problem)
        assertEquals("Every step needs an id.", draft(listOf(step(" "))).problem)
        assertEquals("Step id “my step” — use only letters, numbers, _ and -.", draft(listOf(step("my step"))).problem)
        assertEquals("“item” is reserved (the fan-out per-item variable).", draft(listOf(step("item"))).problem)
        assertEquals("Duplicate step id “a”.", draft(listOf(step("a", key = 1), step("a", key = 2))).problem)
        assertEquals("Step “a” needs a prompt.", draft(listOf(step("a", prompt = "  "))).problem)
        assertEquals("Step “a” is a shell step but has no command.", draft(listOf(step("a").copy(isShell = true))).problem)
        // A fan-out takes from a step of an earlier stage, and its numbers are numbers.
        assertEquals("Step “b” fan-out source must be a {{id.output}} reference.", draft(listOf(step("a")), listOf(step("b").copy(fanoutOver = "the list"))).problem)
        assertEquals("Step “b” fans out over “b2”, which isn't in an earlier stage.", draft(listOf(step("a")), listOf(step("b").copy(fanoutOver = "{{b2.output}}"), step("b2"))).problem)
        assertEquals("Step “b” — Max items must be a number ≥ 1 (or empty for the default).", draft(listOf(step("a")), listOf(step("b").copy(fanoutOver = "{{a.output}}", fanoutMax = "0"))).problem)
        assertEquals("Step “b” — Parallel children must be a number ≥ 1 (or empty for the default).", draft(listOf(step("a")), listOf(step("b").copy(fanoutOver = "{{a.output}}", fanoutMaxParallel = "x"))).problem)
        assertNull(draft(listOf(step("a")), listOf(step("b").copy(fanoutOver = "{{a.output}}", fanoutMax = "5"))).problem)
        val ios = File("../../ios/Sources/Views/WorkflowEditorView.swift").readText()
        for (piece in listOf("return \"Add at least one step.\"", "return \"Every step needs an id.\"", "return \"Step id “\\(id)” — use only letters, numbers, _ and -.\"",
            "return \"“item” is reserved (the fan-out per-item variable).\"", "return \"Duplicate step id “\\(id)”.\"", "return \"Step “\\(id)” is a shell step but has no command.\"",
            "return \"Step “\\(id)” needs a prompt.\"", "return \"Step “\\(id)” fan-out source must be a {{id.output}} reference.\"",
            "return \"Step “\\(id)” fans out over “\\(bad)”, which isn't in an earlier stage.\"", "return \"Step “\\(id)” — \\(label) must be a number ≥ 1 (or empty for the default).\""))
            assertTrue("the iOS app says: $piece", ios.contains(piece))
    }

    @Test fun aSpecOpenedAndBuiltAgainIsTheSameSpec_withEverythingItCarried() {
        val text = """{"name":"digest","dir":"~","setup":"make deps","steps":[
            {"id":"fetch","backend":"claude","prompt":"","dependsOn":[],"command":"fetch --since 1d","retry":2,"optional":true,"timeoutSec":90},
            {"id":"profile","backend":"claude","prompt":"","dependsOn":[],"command":"cat profile.md"},
            {"id":"each","backend":"codex","prompt":"read {{paper}}","dependsOn":["fetch","profile"],"sandbox":"read-only","model":"gpt-6.1-sol","effort":"high",
             "fanout":{"over":"{{fetch.output}}","split":"lines","as":"paper","max":20,"maxParallel":3,"minSuccessRate":0.5,"timeoutSec":300,"tolerateAllFail":true}},
            {"id":"write","backend":"claude","prompt":"write {{each.output}}","dependsOn":["each"],"perm":"acceptEdits","verify":"test -s out.md","allowNetwork":true,
             "dir":"~/.pervio/papers","publish":true,"outputSchema":{"type":"object"}}],
            "display":{"collapseSections":["Raw"]},"actions":[{"match":"#(\\d+)","menu":["open"],"run":"gh issue view {1}"}]}"""
        val spec = Workflows.specOf(text)!!
        val draft = WorkflowDraft.from(spec, projectDir = "~/app")
        // Stages by how far down each step has to wait: two side by side, then one, then one.
        assertEquals(listOf(listOf("fetch", "profile"), listOf("each"), listOf("write")), draft.stages.map { st -> st.steps.map { it.stepId } })
        assertEquals("a template's ~ means: put mine here", "~/app", draft.dir)
        assertTrue(draft.stages[0].steps[0].isShell); assertEquals("paper", draft.stages[1].steps[0].fanoutVar); assertNull(draft.problem)
        assertEquals(PublicationNotice("write", "~/.pervio/archives/digest", false), draft.publicationNotice)
        // Built again with nothing changed: every step as it came — settings, the fan-out's every number, the keys this app has never heard of.
        // (One thing is added, as the iOS editor adds it: an agent's step that named no permission is written with the one it would run under anyway.)
        val built = draft.build()
        assertEquals(spec.steps.map { it.toJson() }, built.steps.map { it.toJson() })
        assertEquals("default", WorkflowDraft.from(WorkflowSpec("n", steps = listOf(WorkflowStep("a", prompt = "p"))), "~").build().steps.single().perm)
        assertEquals("workspace-write", WorkflowDraft.from(WorkflowSpec("n", steps = listOf(WorkflowStep("a", AgentBackend.Codex, "p"))), "~").build().steps.single().sandbox)
        assertEquals(spec.display, built.display); assertEquals(spec.actions, built.actions)
        assertEquals("make deps", built.toJson()["setup"]!!.jsonPrimitive.content)
        // A run's own folder is kept when its spec is opened again.
        assertEquals("/Users/me/code", WorkflowDraft.from(spec.copy(dir = "/Users/me/code"), "~/app").dir)
        // An empty `display` says nothing and is not carried as if it did; a spec with no steps opens on one empty step.
        assertNull(WorkflowDraft.from(spec.copy(display = WorkflowDisplay()), "~").legacyDisplay)
        assertEquals(listOf("step1"), WorkflowDraft.from(WorkflowSpec(), "~").steps.map { it.stepId })
        // Keys are all different: a row is known by its key while its name is being typed.
        assertEquals(draft.steps.size + draft.stages.size, (draft.steps.map { it.key } + draft.stages.map { it.key }).toSet().size)
    }

    @Test fun stepsAreAddedTakenOutAndChanged_andANewOneGetsANameNoStepHas() {
        var d = WorkflowDraft.fresh("~", AgentBackend.Claude)
        d = d.addStep(d.stages[0].key, AgentBackend.Codex)
        d = d.addStage(AgentBackend.Claude)
        assertEquals(listOf(listOf("step1", "step2"), listOf("step3")), d.stages.map { st -> st.steps.map { it.stepId } })
        assertEquals(AgentBackend.Codex, d.steps[1].backend)
        // A name is never handed out twice, even after one was renamed onto the next number.
        d = d.update(d.steps[2].key) { it.copy(stepId = "step4") }
        assertEquals("step5", d.freshStepId())
        // What a step may take from: every step of the stages above its own.
        assertEquals(listOf("step1", "step2"), d.refsBefore(d.stageIndexOf(d.steps[2].key))); assertTrue(d.refsBefore(0).isEmpty())
        // A stage left with no step goes with its last step.
        d = d.removeStep(d.steps[2].key)
        assertEquals(1, d.stages.size)
        d = d.removeStep(d.steps[0].key).removeStep(d.steps[1].key)
        assertTrue(d.stages.isEmpty()); assertEquals("Add at least one step.", d.problem)
    }

    @Test fun theDiagramOfADraftFollowsItsStagesAndItsPrompts() {
        val d = draft(listOf(step("plan"), step("notes")), listOf(step("a", "use {{plan.output}}").copy(fanoutOver = "{{notes.output}}"), step(" ", key = 9), step("a", key = 10)))
        val nodes = d.graphNodes
        assertEquals("a step with no name, or a second with the same one, is not drawn", listOf("plan", "notes", "a"), nodes.map { it.id })
        assertEquals(listOf("plan", "notes"), nodes[2].dependsOn)
        assertEquals("the lines are what it takes in: from its prompt and from what it fans out over", listOf("plan", "notes"), nodes[2].inputs)
        assertEquals("", nodes[0].status)
    }

    @Test fun aTemplateIsSavedInTheWrapperTheLibraryKnows_andAScheduleSaysWhenItFirstRuns() {
        val json = WorkflowTemplates.json(WorkflowSpec("夜间 build", steps = listOf(WorkflowStep("a", prompt = "p"))))
        val o = Json.parseToJsonElement(json).jsonObject
        assertEquals(listOf("name", "spec", "summary"), o.keys.toList()); assertEquals("夜间 build", o["name"]!!.jsonPrimitive.content)
        assertEquals(listOf("dir", "name", "steps"), o["spec"]!!.jsonObject.keys.toList())
        assertTrue("written out over lines, to be read", json.lines().size > 5)
        // When a new schedule first runs is said by the computer's clock: 06:30 there may not be 06:30 here.
        assertEquals(6 to 29, ScheduleFirstIssue.clock("Last login: Fri Nov 27\n06:29\n")); assertEquals(23 to 59, ScheduleFirstIssue.clock("23:59"))
        for (junk in listOf("", "soon", "25:00", "06:61", "6")) assertNull(junk, ScheduleFirstIssue.clock(junk))
        assertTrue(ScheduleFirstIssue.stillAheadToday("06:30", 6 to 29)); assertTrue(ScheduleFirstIssue.stillAheadToday("07:00", 6 to 59))
        assertFalse("at the very minute it has already gone", ScheduleFirstIssue.stillAheadToday("06:30", 6 to 30)); assertFalse(ScheduleFirstIssue.stillAheadToday("06:30", 12 to 0))
        assertFalse(ScheduleFirstIssue.stillAheadToday("soon", 0 to 0))
        val ios = File("../../ios/Sources/Views/WorkflowEditorView.swift").readText()
        assertTrue(ios.contains("try? await ssh.runCommand(\"date +%H:%M\")")); assertEquals("date +%H:%M", ScheduleFirstIssue.CLOCK_COMMAND)
        assertTrue(ios.contains("let stillAheadToday = parts.count == 2 && (parts[0], parts[1]) > now"))
    }
}
