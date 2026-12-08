package app.pervio.core.events

import app.pervio.core.sessions.AgentBackend
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The recorded outputs of the real Claude Code and Codex command-line tools
 * (ios/Tests/Fixtures/events, written by server/tests/capture_corpus.py), read
 * here and held to what the iOS app's EventCorpusTests holds them to: the two
 * apps must make the same conversation out of the same bytes.
 */
class AgentEventCorpusTest {
    private val sid = "00000000-0000-4000-8000-000000000001"   // every capture's redacted id

    private fun lines(name: String): List<String> {
        val f = File("../../ios/Tests/Fixtures/events/$name.jsonl")
        assertTrue("event corpus missing: ${f.path}", f.isFile)
        return f.readText().split("\n").filter { it.isNotEmpty() }
    }

    private fun events(name: String, backend: AgentBackend): List<AgentEvent> =
        lines(name).flatMap { AgentEvent.parse(it, backend) }

    private fun List<AgentEvent>.text() = filterIsInstance<AgentEvent.TextDelta>().map { it.text }
    private fun List<AgentEvent>.thinking() = filterIsInstance<AgentEvent.ThinkingDelta>().map { it.text }
    private fun List<AgentEvent>.tools() = filterIsInstance<AgentEvent.ToolUse>().map { it.call }
    private fun List<AgentEvent>.results() = filterIsInstance<AgentEvent.Result>()
    private fun List<AgentEvent>.context() = filterIsInstance<AgentEvent.ContextUsage>().map { it.tokens }
    private fun List<AgentEvent>.onlyIgnored() = all { it is AgentEvent.Ignored }

    // ---- Claude Code: a plain turn, end to end

    @Test fun claudeTextStreamParsesInitTextAndResult() {
        val evs = events("claude-text", AgentBackend.Claude)

        val ini = evs.filterIsInstance<AgentEvent.Initialized>().firstOrNull()
        assertNotNull("system/init must open the stream", ini)
        assertEquals(sid, ini!!.sessionId)
        assertEquals("claude-haiku-4-5-20251001", ini.model)

        // The reply arrives in pieces; put together they are the answer.
        val deltas = evs.text()
        assertTrue("no text_delta reached the parser", deltas.isNotEmpty())
        assertTrue(deltas.joinToString(""), deltas.joinToString("").contains("The corpus is alive."))

        // How full the context is comes from each request's own usage.
        val ctx = evs.context()
        assertTrue(ctx.isNotEmpty())
        assertTrue(ctx.all { it > 0 })

        val res = evs.results()
        assertEquals("exactly one terminal result", 1, res.size)
        assertEquals("The corpus is alive.", res[0].text)
        assertEquals(sid, res[0].sessionId)
        assertFalse(res[0].isError)
        assertTrue(res[0].costUsd!! > 0)
        assertTrue(res[0].contextWindow!! > 0)
    }

    @Test fun claudeUnknownEventTypesAreIgnoredNotInvented() {
        val unknown = lines("claude-text").filter { it.contains("\"rate_limit_event\"") || it.contains("thinking_tokens") }
        assertTrue("the corpus should still contain the unknown types", unknown.isNotEmpty())
        for (line in unknown) {
            assertTrue("an unrecognised claude event produced a real event: ${line.take(80)}",
                AgentEvent.parse(line, AgentBackend.Claude).onlyIgnored())
        }
    }

    @Test fun claudeThinkingStreamProducesThinkingPiecesOnly() {
        val evs = events("claude-think", AgentBackend.Claude)
        val think = evs.thinking()
        assertTrue("no thinking_delta reached the parser", think.isNotEmpty())
        assertTrue(think.joinToString("").length > 20)
        // signature_delta rides the same envelope and is not reasoning text.
        assertFalse(think.joinToString("").contains("signature"))
        assertTrue(evs.text().joinToString("").contains("28"))
    }

    @Test fun claudeToolStreamCarriesCallsAndResults() {
        val evs = events("claude-tools", AgentBackend.Claude)

        val tools = evs.tools()
        assertEquals(listOf("Write", "Read"), tools.map { it.name })

        val write = tools.first()
        assertEquals("/home/pervio/work/note.txt", write.filePath)
        assertEquals("corpus", write.content)
        assertEquals("Write  .../work/note.txt", write.label)
        assertTrue(write.hasDetail)
        assertTrue(write.toolUseId?.startsWith("toolu_") ?: false)

        // Each answer must find its call by id.
        val ids = tools.mapNotNull { it.toolUseId }.toSet()
        val answers = evs.filterIsInstance<AgentEvent.ToolResult>()
        assertTrue(answers.isNotEmpty())
        assertTrue("a tool_result referenced an id no tool_use ever announced", answers.all { it.toolUseId in ids })
        assertTrue("the Read result should echo the file's line", answers.any { it.text.contains("corpus") })

        assertEquals("done", evs.results().first().text)
    }

    @Test fun claudePlanStreamProducesTheExitPlanModeRow() {
        val evs = events("claude-plan", AgentBackend.Claude)
        val plan = evs.tools().firstOrNull { it.name == "ExitPlanMode" }
        assertNotNull("no ExitPlanMode call in a plan-mode turn", plan)
        // Byte for byte what pervio-sessions writes for the saved conversation.
        assertEquals("Plan ready · tap to review", plan!!.label)
        assertEquals("the plan text must ride on the call", false, plan.content?.isEmpty())
        assertTrue(plan.canShowDetail)
    }

    @Test fun claudeApprovalStreamSurfacesTheBlockedToolAndItsDenial() {
        val evs = events("claude-approval", AgentBackend.Claude)

        val reqs = evs.filterIsInstance<AgentEvent.PermissionRequest>()
        assertEquals("the blocked Write must reach the phone exactly once", 1, reqs.size)
        val call = reqs[0].call
        assertTrue(reqs[0].requestId.isNotEmpty())
        assertEquals("Write", call.name)
        assertEquals("/home/pervio/work/approved.txt", call.filePath)
        assertEquals("ok", call.content)

        // The resolution line and the heartbeat share the channel; neither is text.
        for (line in lines("claude-approval").filter { it.contains("permission_resolved") || it.contains("\"heartbeat\"") }) {
            assertTrue("channel bookkeeping leaked into the conversation: ${line.take(60)}",
                AgentEvent.parse(line, AgentBackend.Claude).all { it is AgentEvent.Ignored || it is AgentEvent.PermissionResolved })
        }
        assertEquals("the answer to the request is read as one", listOf(reqs[0].requestId),
            evs.filterIsInstance<AgentEvent.PermissionResolved>().map { it.requestId }.distinct())

        // The turn still ends normally: a denial is not a stream error.
        val res = evs.results().first()
        assertFalse(res.isError)
        assertTrue(res.text.isNotEmpty())
    }

    // ---- the failing turn, both agents

    @Test fun claudeErrorStreamMarksTheResultAsAnError() {
        val res = events("claude-error", AgentBackend.Claude).results().first()
        assertTrue("is_error must survive; subtype is still \"success\" here", res.isError)
        assertTrue(res.text, res.text.contains("claude-nope-9"))
        assertEquals(sid, res.sessionId)
    }

    @Test fun codexErrorStreamSurfacesBothTheErrorAndTheFailedTurn() {
        val evs = events("codex-error", AgentBackend.Codex)
        val errors = evs.filterIsInstance<AgentEvent.StreamError>().map { it.message }
        assertEquals(1, errors.size)
        assertTrue(errors[0], errors[0].contains("gpt-nope-9"))
        val res = evs.results().first()
        assertTrue("turn.failed must arrive as an error result", res.isError)
        assertNull("codex exec reports no cost", res.costUsd)
    }

    @Test fun codexItemLevelErrorIsCurrentlyDropped() {
        val line = lines("codex-error").firstOrNull { it.contains("\"type\":\"error\"") && it.contains("item") }
        assertNotNull("the corpus no longer contains an item-level codex error", line)
        assertTrue(AgentEvent.parse(line!!, AgentBackend.Codex).onlyIgnored())
    }

    // ---- Codex: thread / turn / item

    @Test fun codexTextStreamParsesThreadAndTurn() {
        val evs = events("codex-text", AgentBackend.Codex)

        val ini = evs.filterIsInstance<AgentEvent.Initialized>().first()
        assertEquals("thread_id is what codex resumes by", sid, ini.sessionId)
        assertNull("codex reports no model on thread.started", ini.model)

        // Codex does not write piece by piece: the whole message is one delta.
        val deltas = evs.text()
        assertEquals(1, deltas.size)
        assertTrue(deltas[0], deltas[0].contains("The corpus is alive."))

        val ctx = evs.context()
        assertEquals(1, ctx.size)
        assertTrue(ctx[0] > 0)

        val res = evs.results().first()
        assertEquals("text already arrived as a delta; result must not blank it", "", res.text)
        assertFalse(res.isError)
        assertNull(res.costUsd)
    }

    @Test fun codexContextUsageIsInputTokensAloneNotInputPlusCached() {
        assertEquals("codex input_tokens includes cached_input_tokens; adding them counts the cached part twice",
            listOf(12080), events("codex-text", AgentBackend.Codex).context())
    }

    @Test fun codexToolStreamMapsCommandAndFileChangeOntoToolRows() {
        val tools = events("codex-tools", AgentBackend.Codex).tools()

        val bash = tools.firstOrNull { it.name == "Bash" }
        assertNotNull("command_execution must become a Bash row", bash)
        assertTrue(bash!!.command ?: "null", bash.command?.contains("note.txt") ?: false)
        assertTrue(bash.label.startsWith("Bash  "))

        val edit = tools.firstOrNull { it.name == "Write" || it.name == "Edit" }
        assertNotNull("file_change must become a Write/Edit row", edit)
        assertEquals(true, edit!!.filePath?.endsWith("note.txt"))
        assertTrue(edit.label.contains("note.txt"))

        // item.started and item.completed share one id: only the second may draw a row.
        val started = lines("codex-tools").filter { it.contains("\"item.started\"") }
        assertTrue("the corpus should contain item.started lines", started.isNotEmpty())
        for (line in started) assertTrue("item.started produced a second row", AgentEvent.parse(line, AgentBackend.Codex).onlyIgnored())
    }

    // ---- nothing in the corpus may break either reading

    @Test fun everyCorpusLineIsSafeUnderEitherParser() {
        val names = listOf("claude-text", "claude-think", "claude-tools", "claude-plan",
            "claude-approval", "claude-error", "codex-text", "codex-tools", "codex-error")
        for (name in names) {
            val all = lines(name)
            assertTrue("$name is empty", all.isNotEmpty())
            for (line in all) {
                AgentEvent.parse(line, AgentBackend.Claude)
                AgentEvent.parse(line, AgentBackend.Codex)
            }
            // A Claude stream read as Codex gives nothing real, except the
            // approval line, which is one shape for both on purpose.
            if (name.startsWith("claude")) {
                val crossed = all.flatMap { AgentEvent.parse(it, AgentBackend.Codex) }
                assertTrue("$name: the codex parser invented events from a claude stream",
                    crossed.all { it is AgentEvent.Ignored || it is AgentEvent.PermissionRequest || it is AgentEvent.PermissionResolved })
                if (name == "claude-approval") {
                    assertTrue("the approval line is the one thing both parsers must agree on",
                        crossed.any { it is AgentEvent.PermissionRequest })
                }
            }
        }
    }

    @Test fun truncatedAndBlankLinesProduceNoEvents() {
        val real = lines("claude-tools").first { it.contains("tool_use") }
        for (backend in listOf(AgentBackend.Claude, AgentBackend.Codex)) {
            assertTrue(AgentEvent.parse("", backend).isEmpty())
            assertTrue(AgentEvent.parse("   \t ", backend).isEmpty())
            assertTrue(AgentEvent.parse(real.take(real.length / 2), backend).isEmpty())
        }
    }

    // ---- Pervio's own lines, and Cursor

    @Test fun pervioMarksAreTheSameForEveryAgent() {
        for (backend in AgentBackend.entries) {
            assertEquals(listOf(AgentEvent.TurnSent("also check the tests")),
                AgentEvent.parse("""{"type":"pervio","subtype":"turn_sent","text":"also check the tests"}""", backend))
            assertEquals(listOf(AgentEvent.TurnTaken("also check the tests")),
                AgentEvent.parse("""{"type":"pervio","subtype":"turn_taken","text":"also check the tests"}""", backend))
            assertEquals(listOf(AgentEvent.Ignored), AgentEvent.parse("""{"type":"pervio","subtype":"turn_sent","text":""}""", backend))
            assertEquals(listOf(AgentEvent.Ignored), AgentEvent.parse("""{"type":"pervio","subtype":"new_thing","text":"x"}""", backend))
        }
    }

    @Test fun cursorIsReadAsClaudeBecauseTheComputerTranslatesIt() {
        assertEquals(events("claude-tools", AgentBackend.Claude).tools(), events("claude-tools", AgentBackend.Cursor).tools())
    }

    @Test fun aSubagentsOwnLinesStayOutButItsRequestComesThrough() {
        val inner = """{"type":"assistant","parent_tool_use_id":"toolu_1","message":{"content":[{"type":"tool_use","id":"t2","name":"Read","input":{"file_path":"/a/b/c.txt"}}]}}"""
        assertTrue(AgentEvent.parse(inner).isEmpty())
        val ask = """{"type":"permission_request","parent_tool_use_id":"toolu_1","request_id":"r1","tool_use_id":"t3","tool_name":"Bash","input":{"command":"rm -rf build"}}"""
        val got = AgentEvent.parse(ask).single() as AgentEvent.PermissionRequest
        assertEquals("r1", got.requestId)
        assertEquals("rm -rf build", got.call.command)
        assertEquals("Bash  rm -rf build", got.call.label)
    }

    @Test fun anMcpCallCarriesItsArgumentsAsText() {
        val line = """{"type":"permission_request","request_id":"r2","tool_name":"mcp__perviotools__pervio_start","input":{"template":"digest","keepRuns":1,"dry":false,"dirs":["a","b"]},"shown":{"spec_b64":"e30="}}"""
        val call = (AgentEvent.parse(line).single() as AgentEvent.PermissionRequest).call
        assertEquals(mapOf("template" to "digest", "keepRuns" to "1", "dry" to "false", "dirs" to "a, b"), call.mcpInput)
        assertEquals("e30=", call.shownSpec)
        assertNull("an ordinary tool keeps none", (AgentEvent.parse(
            """{"type":"permission_request","request_id":"r3","tool_name":"Bash","input":{"command":"ls"}}""").single() as AgentEvent.PermissionRequest).call.mcpInput)
    }

    @Test fun aLongCommandIsCutWithoutSplittingACharacter() {
        val cmd = "echo " + "😀".repeat(100)
        val line = """{"type":"assistant","message":{"content":[{"type":"tool_use","id":"t","name":"Bash","input":{"command":"$cmd"}}]}}"""
        val label = AgentEvent.parse(line).filterIsInstance<AgentEvent.ToolUse>().single().call.label
        assertEquals("Bash  " + "echo " + "😀".repeat(75), label)
    }

    // ---- lines out of bytes

    @Test fun aCharacterSplitAcrossTwoPiecesIsStillWhole() {
        val text = "{\"a\":\"手机上的 agent 😀\"}\n{\"b\":2}\r\nrest"
        val bytes = text.toByteArray()
        for (cut in 1 until bytes.size) {
            val a = LineAssembler()
            val got = a.feed(bytes, 0, cut) + a.feed(bytes, cut, bytes.size - cut) + a.flush()
            assertEquals("cut at byte $cut", listOf("{\"a\":\"手机上的 agent 😀\"}", "{\"b\":2}\r", "rest"), got)
        }
        // A CRLF line still parses: the carriage return is trimmed with the rest.
        assertEquals(listOf(AgentEvent.Ignored), AgentEvent.parse("{\"type\":\"turn.started\"}\r", AgentBackend.Codex))
        assertTrue(LineAssembler().flush().isEmpty())
    }
}
