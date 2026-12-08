package app.pervio.core.events

import app.pervio.core.sessions.AgentBackend
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Real turns with sub-agents and background commands (ios/Tests/Fixtures/tasks,
 * recorded by server/tests/capture_tasks.py), replayed into the board and held
 * to what the iOS app's BackgroundBoardTests holds them to.
 */
class BackgroundBoardTest {
    private val t0 = 1_000_000L

    private fun lines(name: String): List<String> {
        val f = File("../../ios/Tests/Fixtures/tasks/$name.jsonl")
        assertTrue("task recording missing: ${f.path}", f.isFile)
        return f.readText().split("\n").filter { it.isNotEmpty() }
    }

    private class Replay(val states: List<BackgroundBoard>, val events: List<AgentEvent>)

    private fun replay(name: String, backend: AgentBackend = AgentBackend.Claude): Replay {
        var board = BackgroundBoard()
        val states = mutableListOf<BackgroundBoard>()
        val events = mutableListOf<AgentEvent>()
        for (l in lines(name)) for (e in AgentEvent.parse(l, backend, t0)) {
            events += e
            board = board.apply(e, t0)
            if (board != states.lastOrNull()) states += board
        }
        return Replay(states, events)
    }

    private fun parse(json: String) = AgentEvent.parse(json, AgentBackend.Claude, t0)
    private fun BackgroundBoard.after(vararg json: String, at: Long = t0) =
        json.fold(this) { b, j -> AgentEvent.parse(j, AgentBackend.Claude, at).fold(b) { x, e -> x.apply(e, at) } }

    @Test fun theRealStreamReadsAsTwoSubagentsACommandAndWhatOneOfThemStarted() {
        val r = replay("claude-subagents-background")
        val listFolder = "ab6e8b369f30be903"; val helper = "a91373d644fc3d54a"; val sleep = "bsx66lxmd"; val helpersOwn = "b4xddh5cd"

        val launched = r.states.first { it.running.size == 3 }
        assertEquals(listOf("List the folder", "Slow background helper", "Background sleep"), launched.running.map { it.description })
        assertEquals(listOf(TaskKind.Agent, TaskKind.Agent, TaskKind.Command), launched.running.map { it.kind })
        assertEquals(listOf("general-purpose", "general-purpose", null), launched.running.map { it.agentType })

        val peak = r.states.first { it.running.size == 4 }
        assertEquals(helper, peak.running.first { it.id == helpersOwn }.parentId)

        assertEquals(setOf(listFolder, helper, sleep, helpersOwn), r.states.flatMap { s -> s.running.map { it.id } + s.done.map { it.id } }.toSet())
        assertEquals(4, r.states.maxOf { it.running.size })

        val helperTokens = r.states.mapNotNull { s -> s.running.firstOrNull { it.id == helper }?.tokens }
        assertEquals(listOf(9866, 10796, 10924, 11909, 12045, 12501),
            helperTokens.fold(listOf<Int>()) { acc, n -> if (acc.lastOrNull() == n) acc else acc + n })
        assertEquals("Running sleep 8", r.states.mapNotNull { s -> s.running.firstOrNull { it.id == listFolder }?.activity }.last())
        assertEquals(6, r.states.mapNotNull { s -> s.running.firstOrNull { it.id == helper }?.toolUses }.max())

        val end = r.states.last()
        assertTrue(end.running.isEmpty())
        assertEquals(listOf(listFolder, helpersOwn, helper, sleep), end.done.map { it.id })
        assertEquals(List(4) { "completed" }, end.done.map { it.status })
        assertEquals(listOf(TaskKind.Agent, TaskKind.Command, TaskKind.Agent, TaskKind.Command), end.done.map { it.kind })
        val first = end.done[0]
        assertEquals(10811, first.tokens); assertEquals(2, first.toolUses)
        assertEquals("the agent's own figure, not the phone's clock", 12.09, first.durationSeconds, 0.001)
        assertTrue(first.summary ?: "null", first.summary?.startsWith("There are 3 entries") ?: false)
        assertEquals(helper, end.done[1].parentId)
        assertEquals("Background command \"sleep 25; echo helper-done\" completed (exit code 0)", end.done[1].summary)
        assertNull("a command has no totals", end.done[1].tokens)
        assertEquals(13165, end.done[2].tokens); assertEquals(6, end.done[2].toolUses)
        assertEquals(29.473, end.done[2].durationSeconds, 0.001)
        assertTrue(end.done[2].summary?.startsWith("helper-done") ?: false)

        assertEquals(3, r.events.count { it is AgentEvent.ToolUse })
        assertEquals(4, r.events.count { it is AgentEvent.Result })
    }

    @Test fun whereBackgroundTasksAreOffTheSubagentsStillShow() {
        val r = replay("claude-subagents-foreground")
        assertFalse("this stream never sends a pending set", r.events.any { it is AgentEvent.BackgroundTasks })
        val both = r.states.first { it.running.size == 2 }
        assertEquals(listOf("Count the entries", "Read the note"), both.running.map { it.description })
        assertEquals(listOf(TaskKind.Agent, TaskKind.Agent), both.running.map { it.kind })
        assertEquals(listOf(true, true), both.running.map { it.foreground })
        assertEquals(setOf("Reading note.txt", "Running sleep 4"),
            r.states.mapNotNull { s -> s.running.firstOrNull { it.description == "Read the note" }?.activity }.toSet())

        val end = r.states.last()
        assertTrue(end.running.isEmpty())
        assertEquals("in the order they ended", listOf("Read the note", "Count the entries"), end.done.map { it.description })
        assertEquals("hello", end.done[0].summary)
        assertEquals(11544, end.done[0].tokens); assertEquals(2, end.done[0].toolUses)
        assertEquals(6.716, end.done[0].durationSeconds, 0.001)
        assertEquals(listOf("completed", "completed"), end.done.map { it.status })
    }

    @Test fun aCodexTurnsSubagentsReadTheSameWay() {
        val r = replay("codex-subagents", AgentBackend.Codex)
        val both = r.states.first { it.running.size == 2 }
        assertEquals(listOf(TaskKind.Agent, TaskKind.Agent), both.running.map { it.kind })
        assertTrue(both.running.all { it.description.isNotEmpty() && !it.foreground })
        assertTrue("a Codex sub-agent's badge is the model it runs on", both.running.all { it.agentType?.contains("gpt-") ?: false })
        assertTrue("what a sub-agent runs and how much context it holds reach its row",
            r.states.any { s -> s.running.any { (it.activity ?: "").startsWith("Running ") && (it.tokens ?: 0) > 10_000 } })

        val end = r.states.last()
        assertTrue(end.running.isEmpty())
        assertEquals(both.running.map { it.id }.toSet(), end.done.map { it.id }.toSet())
        assertEquals(listOf("completed", "completed"), end.done.map { it.status })
        assertTrue(end.done.all { !it.summary.isNullOrEmpty() && (it.tokens ?: 0) > 10_000 && it.durationSeconds > 1 })

        val said = r.events.filterIsInstance<AgentEvent.TextDelta>().map { it.text }
        assertTrue(said.isNotEmpty())
        for (back in end.done.mapNotNull { it.summary }) assertFalse("a sub-agent's words stood in for the reply", back in said)
        assertEquals("one turn, ended once", 1, r.events.count { it is AgentEvent.Result })
        assertFalse("the sub-agents' commands are not rows of this conversation", r.events.any { it is AgentEvent.ToolUse })
    }

    @Test fun aPendingSetDoesNotRemoveASubagentItsToolCallWaitsFor() {
        var b = BackgroundBoard().after(
            """{"type":"system","subtype":"task_started","task_id":"fg","task_type":"local_agent","description":"fg","is_backgrounded":false}""",
            """{"type":"system","subtype":"background_tasks_changed","tasks":[{"task_id":"bg","task_type":"local_bash","description":"bg"}]}""",
        )
        assertEquals("the set speaks for background tasks only", listOf("bg", "fg"), b.running.map { it.id })
        b = b.after("""{"type":"system","subtype":"background_tasks_changed","tasks":[]}""")
        assertEquals(listOf("fg"), b.running.map { it.id })
        b = b.after("""{"type":"system","subtype":"background_tasks_changed","tasks":[{"task_id":"fg","task_type":"local_agent","description":"fg"}]}""")
        assertEquals(false, b.running.first().foreground)
        b = b.after("""{"type":"system","subtype":"background_tasks_changed","tasks":[]}""")
        assertTrue(b.running.isEmpty())
    }

    @Test fun onlyAForegroundSubagentIsTakenFromTaskStarted() {
        var b = BackgroundBoard().after(
            """{"type":"system","subtype":"task_started","task_id":"bg-agent","task_type":"local_agent","description":"x","is_backgrounded":true}""",
            """{"type":"system","subtype":"task_started","task_id":"fg-cmd","task_type":"local_bash","description":"x","is_backgrounded":false}""",
        )
        assertTrue(b.running.isEmpty())
        b = b.after("""{"type":"system","subtype":"task_started","task_id":"fg-agent","task_type":"local_agent","description":"x","is_backgrounded":false}""")
        assertEquals(listOf("fg-agent"), b.running.map { it.id })
    }

    @Test fun anAnsweredTurnLeavesNoForegroundSubagentBehind() {
        val b = BackgroundBoard().after(
            """{"type":"system","subtype":"background_tasks_changed","tasks":[{"task_id":"bg","task_type":"local_bash","description":"bg"}]}""",
            """{"type":"system","subtype":"task_started","task_id":"fg","task_type":"local_agent","description":"fg","is_backgrounded":false}""",
            """{"type":"result","subtype":"success","is_error":false,"result":"done"}""",
        )
        assertEquals("a background task goes on", listOf("bg"), b.running.map { it.id })
        assertTrue("an ending never heard of is not reported as one", b.done.isEmpty())
    }

    @Test fun endingsKeepWhatWasKnownAndSayHowItEnded() {
        var b = BackgroundBoard().after(
            """{"type":"system","subtype":"background_tasks_changed","tasks":[{"task_id":"c","task_type":"local_agent","description":"task c","subagent_type":"Explore"}]}""",
            """{"type":"system","subtype":"task_progress","task_id":"c","description":"Running npm test","usage":{"total_tokens":9000,"tool_uses":3,"duration_ms":10}}""",
        )
        assertEquals(9000, b.running[0].tokens); assertEquals("Running npm test", b.running[0].activity)
        b = b.after("""{"type":"system","subtype":"task_progress","task_id":"c","description":""}""")
        assertEquals("an empty report changes nothing", "Running npm test", b.running[0].activity)

        // No figure from the agent: the phone's own clock since it first heard of the task.
        b = b.after("""{"type":"system","subtype":"task_updated","task_id":"c","patch":{"status":"failed"}}""", at = t0 + 42_000)
        assertEquals(BackgroundTaskRecord(id = "c", description = "task c", durationSeconds = 42.0, status = "failed",
            kind = TaskKind.Agent, agentType = "Explore", tokens = 9000, toolUses = 3), b.done.last())
        assertTrue(b.running.isEmpty())

        // The notification after a task_updated adds to its record, not a second one.
        b = b.after("""{"type":"system","subtype":"task_notification","task_id":"c","status":"failed","summary":"  it broke  ","usage":{"total_tokens":9500,"tool_uses":4,"duration_ms":2500}}""")
        assertEquals(1, b.done.size)
        assertEquals("it broke", b.done[0].summary); assertEquals(2.5, b.done[0].durationSeconds, 0.0)
        assertEquals(9500, b.done[0].tokens)

        // killed and stopped are one word in the list.
        b = b.after(
            """{"type":"system","subtype":"background_tasks_changed","tasks":[{"task_id":"k","task_type":"local_bash","description":"k"}]}""",
            """{"type":"system","subtype":"task_updated","task_id":"k","patch":{"status":"killed"}}""",
        )
        assertEquals("stopped", b.done.last().status)
        // A patch that ends nothing only renames.
        b = b.after(
            """{"type":"system","subtype":"background_tasks_changed","tasks":[{"task_id":"r","task_type":"local_bash","description":"r"}]}""",
            """{"type":"system","subtype":"task_updated","task_id":"r","patch":{"status":"running","description":"renamed"}}""",
        )
        assertEquals(listOf("renamed"), b.running.map { it.description })
    }

    @Test fun aSubagentSentAFurtherMessageRunsAgainUnderItsId() {
        val set = """{"type":"system","subtype":"background_tasks_changed","tasks":[{"task_id":"a","task_type":"local_agent","description":"a"}]}"""
        var b = BackgroundBoard().after(set, """{"type":"system","subtype":"task_notification","task_id":"a","status":"completed","summary":"first answer"}""")
        assertEquals(listOf("a"), b.done.map { it.id })
        b = b.after(set)
        assertEquals(listOf("a"), b.running.map { it.id }); assertTrue("running again: not also listed as ended", b.done.isEmpty())
        b = b.after("""{"type":"system","subtype":"task_notification","task_id":"a","status":"completed","summary":"second answer"}""")
        assertEquals(listOf("second answer"), b.done.map { it.summary })
    }

    @Test fun whatTheAgentCallsHousekeepingIsNotATask() {
        val rows = (parse("""{"type":"system","subtype":"background_tasks_changed","tasks":[
            {"task_id":"d1","task_type":"dream","description":"d"},{"task_id":"d2","task_type":"local_bash","ambient":true},
            {"task_id":"d3","task_type":"local_bash","skip_transcript":true},{"task_type":"local_bash"},{"task_id":""}]}""".replace("\n", " "))
            .single() as AgentEvent.BackgroundTasks).tasks
        assertEquals(listOf("d1"), rows.map { it.id })
        assertEquals("neither a sub-agent nor a command: counted as other, not guessed", TaskKind.Other, rows.first().kind)
        assertEquals(listOf(AgentEvent.Ignored), parse("""{"type":"system","subtype":"task_started","task_id":"q","ambient":true}"""))
    }

    @Test fun aDamagedTaskEventChangesNothing() {
        val start = BackgroundBoard().after("""{"type":"system","subtype":"background_tasks_changed","tasks":[
            {"task_id":"a","task_type":"local_bash","description":"a"},{"task_id":"c","task_type":"local_bash","description":"c"}]}""".replace("\n", " "))
        val b = start.after(
            """{"type":"system","subtype":"background_tasks_changed"}""",
            """{"type":"system","subtype":"background_tasks_changed","tasks":"none"}""",
            """{"type":"system","subtype":"task_notification","task_id":"a"}""",
            """{"type":"system","subtype":"task_notification","status":"completed"}""",
            """{"type":"system","subtype":"task_updated","patch":{"status":"completed"}}""",
            """{"type":"system","subtype":"task_progress"}""",
        )
        assertEquals(listOf("a", "c"), b.running.map { it.id }); assertTrue(b.done.isEmpty())
    }

    @Test fun wordsAndCountsHaveACeiling() {
        val long = "x".repeat(5000)
        val many = (0 until 400).joinToString(",") { """{"task_id":"t$it","task_type":"local_agent","description":"$long","subagent_type":"$long"}""" }
        val rows = (parse("""{"type":"system","subtype":"background_tasks_changed","tasks":[$many]}""").single() as AgentEvent.BackgroundTasks).tasks
        assertEquals(BackgroundBoard.ROW_CAP, rows.size)
        assertEquals(BackgroundBoard.TEXT_CAP, rows.first().description.length); assertEquals(80, rows.first().agentType?.length)

        var b = BackgroundBoard().after(
            """{"type":"system","subtype":"background_tasks_changed","tasks":[{"task_id":"a","task_type":"local_agent","description":"a"}]}""",
            """{"type":"system","subtype":"task_progress","task_id":"a","description":"$long"}""",
        )
        assertEquals(BackgroundBoard.TEXT_CAP, b.running.first().activity?.length)

        b = BackgroundBoard()
        for (i in 0 until BackgroundBoard.DONE_CAP + 25) b = b.after(
            """{"type":"system","subtype":"background_tasks_changed","tasks":[{"task_id":"t$i","task_type":"local_bash","description":"d"}]}""",
            """{"type":"system","subtype":"task_notification","task_id":"t$i","status":"completed","summary":"$long"}""",
        )
        assertEquals("the latest are kept", BackgroundBoard.DONE_CAP, b.done.size)
        assertEquals("t${BackgroundBoard.DONE_CAP + 24}", b.done.last().id); assertEquals("t25", b.done.first().id)
        assertEquals(BackgroundBoard.SUMMARY_CAP, b.done.last().summary?.length)
    }

    @Test fun theTaskEventsParseWithTheirFields() {
        val t = (parse("""{"type":"system","subtype":"task_started","task_id":"a7","task_type":"local_agent","subagent_type":"general-purpose","description":"List","is_backgrounded":false}""").single() as AgentEvent.BackgroundTaskStarted).task
        assertEquals("a7", t.id); assertEquals(TaskKind.Agent, t.kind); assertEquals("general-purpose", t.agentType)
        assertTrue(t.foreground); assertNull(t.parentId); assertEquals(t0, t.startedAtMs)

        val c = (parse("""{"type":"system","subtype":"task_started","task_id":"b1","task_type":"local_bash","parent_task_id":"a7","description":"sleep","is_backgrounded":true}""").single() as AgentEvent.BackgroundTaskStarted).task
        assertEquals(TaskKind.Command, c.kind); assertEquals("a7", c.parentId); assertFalse(c.foreground)

        assertEquals(AgentEvent.BackgroundTaskProgress("a7", "Running ls -la", BackgroundTaskUsage(9871, 1, 1651)),
            parse("""{"type":"system","subtype":"task_progress","task_id":"a7","description":"Running ls -la","usage":{"total_tokens":9871,"tool_uses":1,"duration_ms":1651}}""").single())
        assertEquals(AgentEvent.BackgroundTaskUpdate("a7", "completed", null, true),
            parse("""{"type":"system","subtype":"task_updated","task_id":"a7","patch":{"status":"completed","is_backgrounded":true}}""").single())
        val done = parse("""{"type":"system","subtype":"task_notification","task_id":"a7","status":"failed","summary":"it broke","usage":{"total_tokens":1,"duration_ms":12090}}""").single() as AgentEvent.BackgroundTaskDone
        assertEquals("failed", done.status); assertEquals("it broke", done.summary); assertEquals(12090, done.usage?.durationMs)
        assertEquals(listOf(TaskKind.Agent, TaskKind.Agent, TaskKind.Agent, TaskKind.Command, TaskKind.Other),
            listOf("local_agent", "remote_agent", "in_process_teammate", "local_bash", "dream").map(TaskKind::of))
    }
}
