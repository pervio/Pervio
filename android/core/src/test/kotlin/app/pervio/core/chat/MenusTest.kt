package app.pervio.core.chat

import app.pervio.core.sessions.AgentBackend
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The menus a conversation's settings offer and the usage line under its
 * title. Both are read from what the computer prints, and both have to be
 * right in a way a person cannot check by looking: a model id that is not
 * exactly the agent's own is a turn that fails, and a percentage under the
 * wrong agent's name is a lie about someone's quota.
 */
class MenusTest {
    // The same frozen sample the iOS decoding tests read (ios/Tests/Fixtures).
    private val usageSample = File("../../ios/Tests/Fixtures/usage.json").readText()

    // As a login shell hands it over: something said before it, the answer on a line of its own.
    private val paper = """Last login: Thu Nov 26 on ttys004
{"v": 1, "tiers": {"flagship": "claude-opus-5"}, "chat": {
        "claude": [{"id": "claude-opus-5-5", "note": "Opus 5.5 · newest opus"}, {"id": "claude-sonnet-5", "note": ""}, {"note": "no id"}],
        "codex": [{"id": "gpt-6.1-sol", "note": "frontier", "efforts": ["low", "medium", "high", "ultra"], "defaultEffort": "medium",
                   "fast": {"id": "priority", "name": "Fast", "description": "2x speed, increased usage"}},
                  {"id": "gpt-5.6-luna", "note": "fast, affordable", "efforts": ["low", "max"]}],
        "cursor": [{"id": "auto"}, {"id": "composer-2.5", "note": "Composer 2.5"}],
        "claudeEfforts": ["low", "medium", "high", "xhigh", "max", "turbo"],
        "recommended": "claude-opus-5-5", "codexServiceTier": "priority", "codexDefaultModel": "gpt-6.1-sol"}}"""

    @Test fun theComputersListReplacesTheBuiltInOne() {
        val menu = ModelMenu().taking(paper)
        assertNotNull(menu); menu!!
        assertEquals(listOf("claude-opus-5-5", "claude-sonnet-5", ""), menu.claude.map { it.value })
        assertEquals("the note is part of the row; a row without one is its id",
            listOf("claude-opus-5-5 — Opus 5.5 · newest opus", "claude-sonnet-5", "Account default (empty)"), menu.claude.map { it.label })
        assertEquals("the empty choice — the config's own model — comes first", listOf("", "gpt-6.1-sol", "gpt-5.6-luna"), menu.codex.map { it.value })
        assertEquals(FastTier("priority", "Fast", "2x speed, increased usage"), menu.codex[1].fast)
        assertNull(menu.codex[2].fast)
        assertEquals("Cursor's own 'auto' is the empty choice already", listOf("", "composer-2.5"), menu.cursor.map { it.value })
        assertEquals("claude-opus-5-5", menu.recommended)
        assertEquals("priority", menu.codexServiceTier)
        assertEquals("gpt-6.1-sol", menu.codexDefaultModel)
    }

    @Test fun effortLevelsAreTheToolsOwnWithDefaultFirstAndUltracodeLast() {
        val menu = ModelMenu().taking(paper)!!
        assertEquals(listOf("", "low", "medium", "high", "xhigh", "max", "turbo", "ultracode"), menu.claudeEfforts.map { it.value })
        assertEquals("a level nobody named yet is shown capitalised", "Turbo", menu.claudeEfforts.first { it.value == "turbo" }.label)
        assertEquals("Extra high", menu.claudeEfforts.first { it.value == "xhigh" }.label)
        // Codex's levels are per model, from its own table.
        assertEquals(listOf("", "low", "medium", "high", "ultra"), menu.codexEfforts("gpt-6.1-sol").map { it.value })
        assertEquals(listOf("", "low", "max"), menu.codexEfforts("gpt-5.6-luna").map { it.value })
        assertEquals("a model the table does not list is offered every level",
            listOf("") + ModelMenu.CODEX_EFFORTS, menu.codexEfforts("something-else").map { it.value })
    }

    @Test fun anAnswerThatSaysNothingChangesNothing() {
        val before = ModelMenu()
        assertNull(before.taking("zsh: command not found: pervio-orchestrate"))
        assertNull(before.taking("""{"v": 1}"""))
        assertNull(before.taking("""{"chat": {"claude": [], "codex": []}}"""))
        // A section the answer leaves out keeps what it had.
        val partial = before.taking("""{"chat": {"claude": [{"id": "claude-next"}]}}""")!!
        assertEquals(listOf("claude-next", ""), partial.claude.map { it.value })
        assertEquals(before.codex, partial.codex)
        assertEquals(before.claudeEfforts, partial.claudeEfforts)
    }

    @Test fun aModelsIdReadsAsATitle() {
        assertEquals("Fable 5.2", ModelMenu.prettyModel("claude-fable-5-2"))
        assertEquals("Opus 5", ModelMenu.prettyModel("claude-opus-5"))
        assertEquals("Haiku 4.5", ModelMenu.prettyModel("claude-haiku-4-5-20251001"))
        assertEquals("Opus 5.5 · 1M", ModelMenu.prettyModel("claude-opus-5-5[1m]"))
        assertEquals("Opus", ModelMenu.prettyModel("opus"))
    }

    @Test fun usageIsReadFromTheSampleTheIosAppReads() {
        val u = Usage.read(usageSample)
        assertNotNull(u); u!!
        assertEquals(37.5, u.fiveHour!!.percent!!, 0.0)
        assertEquals("2026-08-01T12:00:00Z", u.fiveHour!!.resetsAt)
        assertEquals(51.0, u.sevenDay!!.percent!!, 0.0)
        assertEquals(listOf(Usage.Pool("Fable", 91.0, "2026-08-04T00:00:00Z", critical = true)), u.scoped)
        assertFalse(u.stale)
        assertNull(u.weekly)
    }

    @Test fun onlyTheAgentsOwnPoolsAreKept() {
        val claudes = Usage.read(usageSample)!!
        assertNotNull(claudes.poolsFor(AgentBackend.Claude))
        assertNull("Claude's week must never sit under a Codex title", claudes.poolsFor(AgentBackend.Codex))
        assertNull("Cursor has no quota to show", claudes.poolsFor(AgentBackend.Cursor))

        val codexs = Usage.read("""{"weekly": {"utilization": 12, "resets_at": "2026-08-09T00:00:00Z"}, "plan": "pro", "stale": true}""")!!
        val kept = codexs.poolsFor(AgentBackend.Codex)!!
        assertEquals(12.0, kept.weekly!!.percent!!, 0.0)
        assertEquals("pro", kept.plan)
        assertTrue("an old answer is marked as one", kept.stale)
        assertNull(codexs.poolsFor(AgentBackend.Claude))
    }

    @Test fun anAnswerWithNoUsageInItIsNoUsage() {
        assertNull(Usage.read("""{"error": "no credentials"}"""))
        assertNull(Usage.read("not json at all"))
        assertNull(Usage.read(""))
    }

    @Test fun theCommandsAreTheOnesTheIosAppSends() {
        val s = TurnSettings(launcherDir = "~/.pervio/bin")
        assertEquals("~/.pervio/bin/pervio-orchestrate models", ChatCommands.models(s))
        assertEquals("~/.pervio/bin/pervio-sessions usage", ChatCommands.usage(s))
        assertEquals("~/.pervio/bin/pervio-sessions usage --backend codex", ChatCommands.usage(s.copy(backend = AgentBackend.Codex)))
        assertEquals("~/.pervio/bin/pervio-sessions usage --backend cursor", ChatCommands.usage(s.copy(backend = AgentBackend.Cursor)))
    }
}
