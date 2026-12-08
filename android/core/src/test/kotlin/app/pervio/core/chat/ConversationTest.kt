package app.pervio.core.chat

import app.pervio.core.events.AgentEvent
import app.pervio.core.events.ToolCall
import app.pervio.core.sessions.AgentBackend
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The conversation the screen shows, made from the recorded outputs of the
 * real tools (ios/Tests/Fixtures/events) and from small hand-written streams
 * for what no recording holds.
 */
class ConversationTest {
    private val sid = "00000000-0000-4000-8000-000000000001"

    private fun events(name: String, backend: AgentBackend): List<AgentEvent> =
        File("../../ios/Tests/Fixtures/events/$name.jsonl").readText().split("\n").filter { it.isNotEmpty() }
            .flatMap { AgentEvent.parse(it, backend, 0) }

    private fun Conversation.after(events: List<AgentEvent>, announced: Boolean = false) =
        events.fold(this) { c, e -> c.apply(e, 0, announced) }

    private fun ChatMessage.texts() = segments.filterIsInstance<Segment.Text>().map { it.text }
    private fun ChatMessage.tools() = segments.filterIsInstance<Segment.Tool>().map { it.call.name }
    private fun text(s: String) = AgentEvent.TextDelta(s)
    private fun result(s: String = "", error: Boolean = false) = AgentEvent.Result(s, null, null, error, null)

    // ---- the recorded turns

    @Test fun aPlainClaudeTurnBecomesTheWordsAndOneReply() {
        val c = Conversation().userSays("say it").after(events("claude-text", AgentBackend.Claude))
        assertEquals(listOf(Role.User, Role.Assistant), c.messages.map { it.role })
        val reply = c.messages[1]
        assertEquals("The corpus is alive.", reply.text)
        assertEquals("the pieces are one run of text, not one row each", listOf("The corpus is alive."), reply.texts())
        assertFalse(reply.streaming); assertFalse(reply.isError)
        assertTrue(reply.costUsd!! > 0)
        assertEquals(sid, c.sessionId)
        assertEquals("claude-haiku-4-5-20251001", c.model)
        assertTrue(c.contextTokens > 0); assertTrue(c.contextWindow > 0)
        assertFalse("the turn is over", c.isAnswering)
    }

    @Test fun toolRowsAndTextKeepTheOrderTheyHappenedIn() {
        val c = Conversation().userSays("write then read").after(events("claude-tools", AgentBackend.Claude))
        val reply = c.messages.last()
        assertEquals(listOf("Write", "Read"), reply.tools())
        assertTrue("the answer comes after the tools it used", reply.segments.last() is Segment.Text)
        assertEquals("done", reply.text)
        assertEquals("Write  .../work/note.txt", (reply.segments.first { it is Segment.Tool } as Segment.Tool).call.label)
    }

    @Test fun thinkingIsKeptApartFromTheAnswer() {
        val reply = Conversation().userSays("think").after(events("claude-think", AgentBackend.Claude)).messages.last()
        val thinking = reply.segments.filterIsInstance<Segment.Thinking>()
        assertEquals(1, thinking.size)
        assertTrue(thinking[0].text.length > 20)
        assertFalse("reasoning is not part of the reply's text", reply.text.contains(thinking[0].text))
        assertTrue(reply.text.contains("28"))
    }

    @Test fun aStoppedToolWaitsUntilItIsAnsweredAndNeverOutlivesTheTurn() {
        val all = events("claude-approval", AgentBackend.Claude)
        val ask = all.indexOfFirst { it is AgentEvent.PermissionRequest }
        val resolved = all.indexOfFirst { it is AgentEvent.PermissionResolved }
        assertTrue(ask in 0 until resolved)

        val waiting = Conversation().userSays("write it").after(all.take(ask + 1))
        assertEquals(1, waiting.asks.size)
        assertEquals("Write", waiting.asks[0].call.name)
        assertEquals("/home/pervio/work/approved.txt", waiting.asks[0].call.filePath)
        assertTrue(waiting.isAnswering)

        assertTrue("answered: nothing waits", waiting.after(all.subList(ask + 1, resolved + 1)).asks.isEmpty())
        val end = waiting.after(all.drop(ask + 1))
        assertTrue(end.asks.isEmpty()); assertFalse(end.isAnswering)
        assertFalse(end.messages.last().isError)
    }

    @Test fun aReplayedRequestIsNotAskedTwice() {
        val ask = AgentEvent.PermissionRequest("r1", ToolCall("Bash", "Bash  ls", command = "ls"))
        val c = Conversation().userSays("x").after(listOf(ask, ask))
        assertEquals(1, c.asks.size)
        assertTrue(c.answered("r1").asks.isEmpty())
    }

    @Test fun aCodexTurnIsOneBlockOfTextAndItsContextIsInputAlone() {
        val c = Conversation().userSays("say it").after(events("codex-text", AgentBackend.Codex))
        assertEquals(1, c.messages.last().texts().size)
        assertTrue(c.messages.last().text.contains("The corpus is alive."))
        assertEquals(12080, c.contextTokens)
        assertEquals(sid, c.sessionId)
        assertNull("codex names no model when it starts", c.model)
    }

    @Test fun aFailedTurnSaysSoInEitherAgent() {
        val claude = Conversation().userSays("x").after(events("claude-error", AgentBackend.Claude)).messages.last()
        assertTrue(claude.isError); assertTrue(claude.text.contains("claude-nope-9"))

        val codex = Conversation().userSays("x").after(events("codex-error", AgentBackend.Codex)).messages.last()
        assertTrue(codex.isError)
        assertTrue(codex.segments.filterIsInstance<Segment.Problem>().single().text.contains("gpt-nope-9"))
    }

    // ---- what no recording holds

    @Test fun aTurnThatWroteNothingAsItWentCarriesItsAnswerInTheResult() {
        val c = Conversation().userSays("hi").after(listOf(AgentEvent.Initialized("s9", null), result("PERVIO_ECHO hi")))
        assertEquals("PERVIO_ECHO hi", c.messages.last().text)
        assertEquals("s9", c.sessionId)
        // …and one that did write is not overwritten by it.
        val d = Conversation().userSays("hi").after(listOf(text("abc"), result("abc and more")))
        assertEquals("abc", d.messages.last().text)
    }

    @Test fun whatTheProcessSaysAfterItsAnswerIsAReplyOfItsOwn() {
        val c = Conversation().userSays("start a build").after(listOf(text("started"), result()))
        assertEquals(2, c.messages.size)
        // Housekeeping between turns opens nothing.
        val quiet = c.after(listOf(AgentEvent.Initialized("s", null), AgentEvent.ContextUsage(5), result(), AgentEvent.Ignored))
        assertEquals(2, quiet.messages.size)
        val later = quiet.after(listOf(text("the build finished"), result()))
        assertEquals(listOf("started", "the build finished"), later.messages.filter { it.role == Role.Assistant }.map { it.text })
        assertTrue(later.messages.none { it.streaming })
    }

    @Test fun compactingShowsWhileItRunsAndLeavesItsMark() {
        val mid = Conversation().userSays("/compact").after(listOf(AgentEvent.Compacting(true)))
        assertTrue(mid.compacting)
        val end = mid.after(listOf(AgentEvent.Compacting(false), result()))
        assertFalse(end.compacting)
        assertTrue("the reply is not left blank", end.messages.last().compacted)
        assertFalse(end.messages.last().isBlank)
        assertFalse("the next turn is an ordinary one", end.userSays("x").after(listOf(text("y"), result())).messages.last().compacted)
    }

    @Test fun aStreamThatEndsWithoutAWordLeavesNoEmptyReply() {
        val c = Conversation().userSays("hi").streamEnded()
        assertEquals(listOf(Role.User), c.messages.map { it.role })
        assertFalse(c.isAnswering)
        val half = Conversation().userSays("hi").after(listOf(text("half an ans"))).streamEnded()
        assertEquals("half an ans", half.messages.last().text)
        assertFalse(half.messages.last().streaming)
    }

    // ---- words said into a running turn

    @Test fun withAnAgentThatDoesNotSayWhenItTakesThemTheRestLandsBelowTheWords() {
        var c = Conversation().userSays("refactor it").after(listOf(text("working on a.kt")))
        val (shown, id) = c.interjects("also the tests")
        assertEquals(Delivery.Sending, shown.messages.last().delivery)
        c = shown.fed(id, announced = false).after(listOf(AgentEvent.TurnSent("also the tests"), text("and the tests"), result()))
        assertEquals(listOf(Role.User, Role.Assistant, Role.User, Role.Assistant), c.messages.map { it.role })
        assertEquals(listOf("working on a.kt", "and the tests"), c.messages.filter { it.role == Role.Assistant }.map { it.text })
        assertNull(c.messages[2].delivery); assertTrue(c.messages[2].interjected)
        assertTrue(c.messages.none { it.streaming })
    }

    @Test fun withCodexTheWordsWaitUntilItTakesThem() {
        var c = Conversation().userSays("refactor it").after(listOf(text("working")), announced = true)
        val (shown, id) = c.interjects("also the tests")
        c = shown.fed(id, announced = true)
        assertEquals(Delivery.Awaiting, c.messages.last().delivery)
        // What it writes before taking them still belongs above.
        c = c.after(listOf(AgentEvent.TurnSent("also the tests"), text(" on a.kt")), announced = true)
        assertEquals("working on a.kt", c.messages[1].text)
        assertEquals(Delivery.Awaiting, c.messages[2].delivery)
        c = c.after(listOf(AgentEvent.TurnTaken("also the tests"), text("now the tests"), result()), announced = true)
        assertNull(c.messages[2].delivery)
        assertEquals(listOf("working on a.kt", "now the tests"), c.messages.filter { it.role == Role.Assistant }.map { it.text })
        // The marks can arrive before the answer to `say` does.
        val (early, eid) = Conversation().userSays("a").after(listOf(text("b")), announced = true).interjects("c")
        val raced = early.after(listOf(AgentEvent.TurnSent("c")), announced = true).fed(eid, announced = true)
        assertEquals(Delivery.Awaiting, raced.messages.last().delivery)
    }

    @Test fun wordsFedFromSomewhereElseAreShownWhenTheComputerSaysSo() {
        val c = Conversation().userSays("go").after(listOf(text("going"), AgentEvent.TurnSent("from the other phone")), announced = true)
        assertEquals("from the other phone", c.messages.last().text)
        assertEquals(Delivery.Awaiting, c.messages.last().delivery)
        assertEquals("said once, shown once", 3, c.after(listOf(AgentEvent.TurnSent("from the other phone")), announced = true).messages.size)
    }

    @Test fun wordsTheComputerWouldNotTakeAreHandedBack() {
        val (shown, id) = Conversation().userSays("go").after(listOf(text("going"))).interjects("more")
        assertEquals(2, shown.refused(id).messages.size)
    }

    // ---- the saved conversation, and a run picked back up

    private val history = listOf(
        TranscriptTurn("user", "list the files"),
        TranscriptTurn("assistant", "Three files.", blocks = listOf(
            TranscriptBlock("thinking", "let me look"),
            TranscriptBlock("tool", "Bash  ls", id = "t1", name = "Bash"),
            TranscriptBlock("text", "Three files."))),
    )

    @Test fun theSavedConversationReadsInOrderAndKeepsItsRowsOnReload() {
        val c = Conversation().loaded(history)
        assertEquals(listOf(Role.User, Role.Assistant), c.messages.map { it.role })
        val reply = c.messages[1]
        assertEquals(listOf(Segment.Thinking("let me look"), Segment.Tool(ToolCall("Bash", "Bash  ls", toolUseId = "t1")), Segment.Text("Three files.")), reply.segments)
        assertTrue("its detail can be fetched by id", (reply.segments[1] as Segment.Tool).call.canShowDetail)

        val again = c.loaded(history + TranscriptTurn("user", "and their sizes"))
        assertEquals(c.messages.map { it.id }, again.messages.take(2).map { it.id })
        assertEquals(3, again.messages.map { it.id }.toSet().size)
        val sent = again.userSays("next")
        assertEquals("a new row never takes an old row's id", 5, sent.messages.map { it.id }.toSet().size)
    }

    @Test fun anOlderComputersTurnsStillRead() {
        val c = Conversation().loaded(listOf(TranscriptTurn("assistant", "ok", tools = listOf("Read  .../a/b.txt"), thinking = "hm")))
        assertEquals(listOf(Segment.Thinking("hm"), Segment.Tool(ToolCall("Read", "Read  .../a/b.txt")), Segment.Text("ok")), c.messages[0].segments)
    }

    @Test fun aReplyAlreadyOnScreenNeverShrinksWhileItIsRebuilt() {
        val loaded = Conversation().loaded(history + listOf(
            TranscriptTurn("user", "now build"),
            TranscriptTurn("assistant", "Building… halfway", blocks = listOf(
                TranscriptBlock("tool", "Bash  make", id = "t2", name = "Bash"), TranscriptBlock("text", "Building… halfway")))))
        var c = loaded.reattached(landed = false)
        assertTrue(c.isAnswering); assertTrue(c.messages.last().streaming)
        assertEquals(4, c.messages.size)

        // The replay starts from the turn's first byte: the row holds.
        c = c.after(listOf(AgentEvent.ToolUse(ToolCall("Bash", "Bash  make", command = "make", toolUseId = "t2")), text("Build")))
        assertEquals("Building… halfway", c.messages.last().text)
        // …until the replay has caught up, and then follows it.
        c = c.after(listOf(text("ing… halfway there")))
        assertEquals("Building… halfway there", c.messages.last().text)
        assertEquals(loaded.messages.last().id, c.messages.last().id)
        assertEquals("the live row has the command itself", "make", (c.messages.last().segments[0] as Segment.Tool).call.command)
        c = c.after(listOf(text(", done"), result()))
        assertEquals("Building… halfway there, done", c.messages.last().text)
        assertFalse(c.isAnswering); assertFalse(c.messages.last().streaming)
        assertEquals(4, c.messages.size)
    }

    @Test fun aReplayThatNeverReachesWhatIsShownLeavesItAlone() {
        val loaded = Conversation().loaded(listOf(TranscriptTurn("user", "q"), TranscriptTurn("assistant", "a long answer already here")))
        val c = loaded.reattached(landed = false).after(listOf(text("a long"), result(error = true)))
        assertEquals("a long answer already here", c.messages.last().text)
        assertTrue("how the turn ended is still taken", c.messages.last().isError)
        assertFalse(c.messages.last().streaming)
    }

    @Test fun aRunWithNoReplyYetGetsOneUnderTheWords() {
        val c = Conversation().loaded(listOf(TranscriptTurn("user", "q"))).reattached(landed = false)
        assertEquals(listOf(Role.User, Role.Assistant), c.messages.map { it.role })
        assertEquals("answer", c.after(listOf(text("answer"), result())).messages.last().text)
    }

    @Test fun aRunThatHasAnsweredAndWaitsRebuildsNothing() {
        val loaded = Conversation().loaded(history)
        val c = loaded.reattached(landed = true)
        assertFalse(c.isAnswering)
        assertEquals(loaded.messages, c.messages)
        // What it says next is a reply of its own.
        assertEquals(3, c.after(listOf(text("your build is done"), result())).messages.size)
    }

    @Test fun aRunPickedBackUpBringsTheTasksItAlreadyHas() {
        val listed = ChatDecoding.runs("""[{"runId":"r1","state":"running","replied":true,"accepting":true,"background":[
            {"taskId":"a1","description":"Review the diff","startedAt":1790000000,"taskType":"local_agent","agentType":"general-purpose","tokens":9871,"toolUses":1,"activity":"Reading app.py"},
            {"taskId":"b1","description":"pytest -q","taskType":"local_bash","parent":"a1"},
            {"taskId":"h1","description":"housekeeping","taskType":"local_bash","ambient":true}]}]""").single()
        val c = Conversation().loaded(history).reattached(landed = true).withBackground(listed.background, nowMs = 5)
        assertEquals(listOf("a1", "b1"), c.board.running.map { it.id })
        val agent = c.board.running[0]
        assertEquals(app.pervio.core.events.TaskKind.Agent, agent.kind); assertEquals("general-purpose", agent.agentType)
        assertEquals(1_790_000_000_000L, agent.startedAtMs); assertEquals(9871, agent.tokens); assertEquals("Reading app.py", agent.activity)
        assertEquals("a1", c.board.running[1].parentId); assertEquals(5L, c.board.running[1].startedAtMs)
        // A run that is gone has nothing in its background any more; a dropped connection says nothing about that.
        assertEquals(2, c.streamEnded().board.running.size)
        assertTrue(c.runEnded().board.running.isEmpty())
        // What the run says from here on changes the same board.
        val later = c.apply(AgentEvent.BackgroundTaskDone("b1", "completed", "3 passed"), 6)
        assertEquals(listOf("a1"), later.board.running.map { it.id })
        assertEquals("3 passed", later.board.done.single().summary)
    }

    @Test fun rebuildingStartsOverAfterWordsTheSavedConversationAlreadyHolds() {
        val loaded = Conversation().loaded(listOf(
            TranscriptTurn("user", "go"), TranscriptTurn("assistant", "part one"),
            TranscriptTurn("user", "and this", mid = true), TranscriptTurn("assistant", "part two so far")))
        val c = loaded.reattached(landed = false).after(listOf(
            text("part one"), AgentEvent.TurnSent("and this"), text("part two so far and on"), result()))
        assertEquals(listOf("go", "part one", "and this", "part two so far and on"), c.messages.map { it.text })
    }
}
