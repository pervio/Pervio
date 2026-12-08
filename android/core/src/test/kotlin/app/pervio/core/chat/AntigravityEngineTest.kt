package app.pervio.core.chat

import app.pervio.core.events.AgentEvent
import app.pervio.core.sessions.AgentBackend
import app.pervio.core.workflow.DraftStep
import app.pervio.core.workflow.agentOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The fourth agent, Google's Antigravity CLI (`agy`), as this app meets it —
 * held to what the iOS app's AntigravityEngineTests holds its own to.
 *
 * The live lines are not written by hand: ios/Tests/Fixtures/events/antigravity-*.jsonl
 * is what the computer's translator (pervio-antigravity-stream) prints for turns
 * recorded from a real agy 1.5.25, exported by server/tests/export_fixtures.py
 * and kept fresh by its --check.
 */
class AntigravityEngineTest {
    private val base = TurnSettings(projectDir = "~/my proj", permissionMode = "plan", deviceId = "dev-1", origin = "ORIGIN-1")

    private fun events(name: String): List<AgentEvent> {
        val f = File("../../ios/Tests/Fixtures/events/$name.jsonl")
        assertTrue("missing: ${f.path} — python3 server/tests/export_fixtures.py", f.isFile)
        return f.readText().split("\n").filter { it.isNotEmpty() }.flatMap { AgentEvent.parse(it, AgentBackend.Antigravity) }
    }
    private fun List<AgentEvent>.text() = filterIsInstance<AgentEvent.TextDelta>().joinToString("") { it.text }
    private fun List<AgentEvent>.tools() = filterIsInstance<AgentEvent.ToolUse>().map { it.call }
    private fun List<AgentEvent>.result() = filterIsInstance<AgentEvent.Result>().single()

    // ---- the live channel

    @Test fun aPlainAnswerArrivesAndTheWaitSaysWhy() {
        val evs = events("antigravity-text")
        assertEquals("hello from agy\n", evs.text())
        assertEquals("hello from agy", evs.result().text)
        assertFalse(evs.result().isError)
        assertEquals("the conversation's id is what the next turn resumes", "00000001-0000-4000-8000-000000000001", evs.result().sessionId)
        // Six refusals by the model service before it answered — 100 silent seconds on a real turn. Each is a line of thinking text.
        val waits = evs.filterIsInstance<AgentEvent.ThinkingDelta>().map { it.text }
        assertEquals(6, waits.size)
        assertTrue(waits.first(), waits.all { "No capacity available" in it && "trying again" in it })
    }

    @Test fun toolRowsCarryWhatTheRowsRead() {
        val calls = events("antigravity-tools").tools()
        assertEquals(listOf("TodoWrite", "Read", "TodoWrite", "Bash", "TodoWrite", "Write", "TodoWrite", "Edit", "TodoWrite", "Bash", "TodoWrite"), calls.map { it.name })
        assertEquals("Read  .../proj/notes.txt", calls[1].label)
        assertEquals("ls -la .", calls[3].command)
        assertEquals("/home/pervio/probe/proj/out.txt", calls[5].filePath)
        assertEquals("agy's step number: the same id a reloaded conversation has", "agy-10", calls[5].toolUseId)
        val res = events("antigravity-tools").result()
        assertTrue("the turn's answer is its last step, not every step's narration joined: ${res.text.take(80)}", res.text.startsWith("The second line of [notes.txt]"))
    }

    @Test fun aRefusedTurnIsAnErrorThatSaysWhatToDo() {
        val evs = events("antigravity-denied")
        val res = evs.result()
        assertTrue("agy ends such a turn with an empty answer and exit 0 — an empty bubble would read as a hang", res.isError)
        assertTrue(res.text, "Bash (command)" in res.text && "no way to ask" in res.text)
        assertEquals("nothing was answered", "", evs.text())
    }

    @Test fun aPlanIsThePlanTheSheetOpensFrom() {
        val calls = events("antigravity-plan").tools()
        assertEquals("agy's plan file reaches the phone as the plan it is, and not also as a Write of a file the phone cannot open", listOf("ExitPlanMode"), calls.map { it.name })
        assertEquals("Plan ready · tap to review", calls[0].label)
        assertTrue(calls[0].content.orEmpty().take(40), calls[0].content.orEmpty().startsWith("# Implementation Plan"))
    }

    @Test fun aSubAgentIsCountedWhileItWorksAndListedWithItsReport() {
        val evs = events("antigravity-subagent")
        assertEquals(listOf("WebSearch", "Task"), evs.tools().map { it.name })
        val started = evs.filterIsInstance<AgentEvent.BackgroundTaskStarted>().single().task
        assertEquals("agy-6-0", started.id)
        assertEquals("File Reader", started.description)
        assertEquals("research", started.agentType)
        assertTrue("the turn waits for it", started.foreground)
        val done = evs.filterIsInstance<AgentEvent.BackgroundTaskDone>().single()
        assertEquals("agy-6-0" to "completed", done.taskId to done.status)
        assertTrue(done.summary.orEmpty(), done.summary.orEmpty().endsWith("notes.txt is: alpha"))
    }

    // ---- the engine on the phone

    @Test fun aTurnNamesTheEngineItsOwnModelAndNothingItDoesNotTake() {
        // No effort (agy refuses one beside a model that names its own), no provider, no approval channel to arm.
        val s = base.copy(backend = AgentBackend.Antigravity, model = "gemini-4-neon-low", effort = "high", provider = "glm")
        assertEquals("~/.pervio/bin/pervio-chat --text --dir '~/my proj' --perm 'plan' --device 'dev-1' --backend antigravity" +
            " --resume 'c-1' --model 'gemini-4-neon-low' --prompt-b64 aGk=",
            ChatCommands.chat(s, "hi", resume = "c-1", approveSid = "S-1"))
        assertEquals("antigravity", AgentBackend.Antigravity.wire)
        assertFalse(AgentBackend.Antigravity.supportsProviders)
        assertFalse(AgentBackend.Antigravity.hasEffort)
        assertFalse(AgentBackend.Antigravity.asksThePhone)
        assertFalse(Anchors.canFork(AgentBackend.Antigravity))
        assertNull(Anchors.userTurns(s, "0f6f107f-c720-4c9a-8e12-7d4b1f9a2c08"))
        // Cursor's are as they were; the two that can ask still can.
        assertFalse(AgentBackend.Cursor.supportsProviders || AgentBackend.Cursor.hasEffort || AgentBackend.Cursor.asksThePhone)
        assertTrue(AgentBackend.Claude.asksThePhone && AgentBackend.Codex.asksThePhone && AgentBackend.Codex.hasEffort && AgentBackend.Claude.supportsProviders)
    }

    @Test fun theComputerSaysWhetherItHasAntigravity() {
        val with = ChatDecoding.engines("""{"claude": "", "codex": "", "cursor": "", "antigravity": "/opt/homebrew/bin/agy", "tmux": ""}""")
        assertEquals("/opt/homebrew/bin/agy", with.antigravity)
        assertTrue("one agent is enough, this one too", with.any)
        val older = ChatDecoding.engines("""{"claude": "/x/claude", "codex": "", "cursor": "", "tmux": ""}""")
        assertEquals("scripts from before the fourth agent do not name it: not there", "", older.antigravity)
    }

    @Test fun theMenuIsTheAccountsOwnListAndAnEmptyListIsAnAnswer() {
        assertEquals("before any computer has answered: its own default, nothing invented", listOf(""), ModelMenu().antigravity.map { it.value })
        val first = ModelMenu().taking("""{"v":1,"chat":{"antigravity":[{"id":"gemini-4-neon-high","note":"Gemini 4 Neon (High)"},{"id":"claude-opus-5-5-low","note":"Claude Opus 5.5 (Low)"}]}}""")!!
        assertEquals(listOf("", "gemini-4-neon-high", "claude-opus-5-5-low"), first.antigravity.map { it.value })
        assertTrue(first.antigravity[1].label, "Gemini 4 Neon (High)" in first.antigravity[1].label)
        // Another computer: not signed in, or no agy at all. Its answer is an empty list, and the menu must not keep the first one's models.
        val second = first.taking("""{"v":1,"chat":{"antigravity":[]}}""")!!
        assertEquals(listOf(""), second.antigravity.map { it.value })
        // A computer whose scripts are older says nothing of it: no change.
        val third = first.taking("""{"v":1,"chat":{"recommended":"claude-opus-5"}}""") ?: first
        assertEquals(listOf("", "gemini-4-neon-high", "claude-opus-5-5-low"), third.antigravity.map { it.value })
        assertNull("no quota to show", Usage().poolsFor(AgentBackend.Antigravity))
    }

    // ---- a model, then its effort

    /** The cases both apps are held to — the file the iOS app's AntigravityEngineTests reads; its `families` are what the computer makes of its `rows` (the server's own suite holds the file to that). */
    private fun shared() = app.pervio.core.parseJsonOrNull(File("../../ios/Tests/Store/AntigravityFamiliesCases.json").readText()) as kotlinx.serialization.json.JsonObject
    private fun word(o: kotlinx.serialization.json.JsonElement, key: String): String? =
        ((o as kotlinx.serialization.json.JsonObject)[key] as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content
    private fun rows(o: kotlinx.serialization.json.JsonElement?) = o as kotlinx.serialization.json.JsonArray

    @Test fun aModelAndItsEffortAreTwoChoicesOverTheIdsAgyPrinted() {
        val doc = shared()
        val menu = ModelMenu().taking("""{"v":1,"chat":{"antigravity":${doc["rows"]},"antigravityFamilies":${doc["families"]}}}""")!!
        val fams = menu.antigravityFamilies
        assertEquals(listOf("gemini-4-neon", "gemini-4-carbon", "gemini-pro-orchestrator-neon", "gemini-pro-orchestrator", "claude-opus-5-5"), fams.map { it.key })
        assertEquals(listOf("low", "medium", "high", "xhigh"), fams[0].efforts.map { it.level })
        assertEquals("high", fams[0].first)
        val cases = doc["cases"] as kotlinx.serialization.json.JsonObject
        assertTrue("the cases were read", rows(cases["locate"]).size >= 7 && rows(cases["pick"]).size >= 5 && rows(cases["level"]).size >= 3)
        for (c in rows(cases["locate"])) {
            val model = word(c, "model")!!
            val at = AntigravityFamily.locate(model, fams)
            assertEquals("the model of '$model'", word(c, "family"), at?.first?.key)
            assertEquals("the effort of '$model'", word(c, "level"), at?.second.orEmpty())
            assertEquals("the efforts to choose from for '$model'", rows((c as kotlinx.serialization.json.JsonObject)["levels"]).map { (it as kotlinx.serialization.json.JsonPrimitive).content },
                AntigravityFamily.levels(model, fams))
        }
        for (c in rows(cases["pick"])) {
            val family = fams.first { it.key == word(c, "family") }
            assertEquals("picking ${family.key} while '${word(c, "from")}' is in use", word(c, "model"), family.pick(word(c, "from")!!, fams))
        }
        for (c in rows(cases["level"])) {
            assertEquals("${word(c, "from")} at ${word(c, "level")}", word(c, "model"), AntigravityFamily.model(word(c, "from")!!, word(c, "level")!!, fams))
        }
        // Whatever is chosen, what is asked of agy is an id agy printed.
        val printed = rows(doc["rows"]).map { word(it, "id")!! }.toSet()
        for (f in fams) for (from in listOf("", "gemini-4-neon-xhigh", "gemini-pro-orchestrator")) assertTrue("${f.key} from '$from'", f.pick(from, fams) in printed)
    }

    @Test fun theFamiliesComeAndGoWithTheListTheyWereMadeFrom() {
        val doc = shared()
        assertTrue("before any computer has answered: none, and the flat list is what is shown", ModelMenu().antigravityFamilies.isEmpty())
        val first = ModelMenu().taking("""{"v":1,"chat":{"antigravity":${doc["rows"]},"antigravityFamilies":${doc["families"]}}}""")!!
        assertEquals(5, first.antigravityFamilies.size)
        assertEquals("the flat list is still there, for an id typed by hand and for older pages", rows(doc["rows"]).size + 1, first.antigravity.size)
        // A computer whose scripts list the models but do not group them: its list is taken, and the first one's families do not stay beside it.
        val older = first.taking("""{"v":1,"chat":{"antigravity":[{"id":"x-high","note":"X (High)"}]}}""")!!
        assertTrue(older.antigravityFamilies.isEmpty())
        assertEquals(listOf("", "x-high"), older.antigravity.map { it.value })
        // Not signed in there: both empty.
        assertTrue(first.taking("""{"v":1,"chat":{"antigravity":[],"antigravityFamilies":[]}}""")!!.antigravityFamilies.isEmpty())
        // A row that does not say what it is is left out, not guessed.
        val odd = ModelMenu().taking("""{"v":1,"chat":{"antigravity":[{"id":"a-low","note":"A (Low)"}],"antigravityFamilies":[{"name":"no key"},{"key":"a","name":"A","first":"low","efforts":[{"level":"low","id":"a-low"},{"level":"high"}]}]}}""")!!
        assertEquals(listOf(AntigravityFamily("a", "A", "low", listOf(AntigravityFamily.Effort("low", "a-low")))), odd.antigravityFamilies)
    }

    @Test fun anEffortGoesAloneAndOnlyWhenNoModelIsNamed() {
        val none = base.copy(backend = AgentBackend.Antigravity, model = "", effort = "high")
        for (cmd in listOf(ChatCommands.chat(none, "hi", resume = null, approveSid = null), ChatCommands.runStart(none, "hi", resume = null))) {
            assertTrue(cmd, cmd.contains(" --effort 'high' "))
            assertFalse("no model picked, none named: $cmd", cmd.contains("--model"))
        }
        // A named model says its own effort: agy refuses another beside it.
        val named = none.copy(model = "gemini-4-neon-low")
        assertFalse(ChatCommands.chat(named, "hi", resume = null, approveSid = null).contains("--effort"))
        assertFalse(ChatCommands.runStart(named, "hi", resume = null).contains("--effort"))
        // Cursor still sends none, whatever is set.
        assertFalse(ChatCommands.chat(none.copy(backend = AgentBackend.Cursor), "hi", resume = null, approveSid = null).contains("--effort"))
    }

    // ---- groups and workflows

    @Test fun aGroupMemberAndAWorkflowStepAreTheEngineTheySayTheyAre() {
        assertEquals(AgentBackend.Antigravity, ChatGroup.Member(session = "", backend = "antigravity").agent)
        assertEquals(AgentBackend.Claude, ChatGroup.Member(session = "", backend = "something-newer").agent)
        assertEquals(AgentBackend.Antigravity, agentOf("antigravity"))
        val step = DraftStep(key = 1, stepId = "draft", backend = AgentBackend.Antigravity, prompt = "p", perm = "bypassPermissions",
            antigravityModel = " gemini-4-neon-high ", claudeModel = "claude-opus-5", claudeEffort = "high").toStep(emptyList())
        assertEquals("its own model, trimmed — not Claude's", "gemini-4-neon-high", step.model)
        assertNull("no reasoning level of its own", step.effort)
        assertEquals("bypassPermissions", step.perm)
        val back = DraftStep.importing(2, step)
        assertEquals("gemini-4-neon-high" to "", back.antigravityModel to back.claudeModel)
    }

    @Test fun aGroupsPrimaryOnAntigravityCarriesNoEffort() {
        val s = base.copy(backend = AgentBackend.Antigravity, model = "gemini-4-neon-high", effort = "high", permissionMode = "acceptEdits")
        val payload = Groups.payload(s, "s1", autoSynth = true, partner = AgentBackend.Antigravity, partnerSession = "", mode = "duo")
        assertTrue(payload, "\"backend\":\"antigravity\"" in payload.replace(" ", ""))
        assertTrue(payload, "gemini-4-neon-high" in payload)
        assertFalse(payload, "\"effort\"" in payload)
    }
}
