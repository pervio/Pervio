package app.pervio.core.sessions

import kotlinx.serialization.builtins.ListSerializer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Reads the same frozen samples the iOS decoding tests read: each file under
 * ios/Tests/Fixtures is what a real script printed (server/tests/export_fixtures.py
 * writes them and its --check keeps them honest). A change to a script that this
 * app cannot read turns this red, the same day it turns the iOS one red.
 */
class SessionDecodingTest {
    private fun fixture(name: String) = File("../../ios/Tests/Fixtures/$name").also {
        assertTrue("fixture missing: ${it.path}", it.isFile)
    }.readText()

    @Test fun projects() {
        val got = PervioJson.decodeFromString(ListSerializer(ProjectInfo.serializer()), fixture("projects.json"))
        assertEquals(listOf("/home/pervio/app", "/home/pervio/notes", "/home/pervio"), got.map { it.path })
        assertEquals(listOf(3, 1, 1), got.map { it.sessions })
        assertEquals(1785549600L, got[0].modified)
    }

    @Test fun conversationsThatMentionWhatWasSearchedFor() {
        val got = PervioJson.decodeFromString(ListSerializer(SessionSearchHit.serializer()), fixture("search.json"))
        assertEquals(3, got.size)
        assertEquals("/home/pervio/app", got[0].project)
        assertEquals("app", got[0].projectName)
        assertEquals("帮我把 Pervio 的登录流程理一遍", got[0].snippet)
        assertEquals(listOf(AgentBackend.Claude, AgentBackend.Claude, AgentBackend.Codex), got.map { it.agent })
        // A hit is handed over as the conversation it is.
        assertEquals(SessionSummary(id = got[2].id, preview = got[2].preview, modified = 1785544200, backend = AgentBackend.Codex), got[2].summary)
    }

    @Test fun theFilesAFoldersAgentsReadOnTheirOwn() {
        val got = PervioJson.decodeFromString(ListSerializer(ProjectDoc.serializer()), """[
            {"path": "/w/app/CLAUDE.md", "kind": "claude-md", "name": "CLAUDE.md", "bytes": 1200},
            {"path": "/w/app/AGENTS.md", "kind": "agents-md", "name": "AGENTS.md", "bytes": 80},
            {"path": "/w/app/.cursor/rules/a.mdc", "kind": "cursor-rules", "name": "a.mdc", "bytes": 5},
            {"path": "/h/.claude/projects/-w-app/memory/MEMORY.md", "kind": "memory", "name": "MEMORY.md", "bytes": 300},
            {"path": "/w/app/x", "kind": "something-new", "name": "x", "bytes": 1}]""")
        assertEquals(listOf(false, false, false, true, false), got.map { it.isMemory })
        assertEquals(listOf(AgentBackend.Claude), got[0].readBy)
        assertEquals(listOf(AgentBackend.Codex, AgentBackend.Cursor), got[1].readBy)
        assertEquals(listOf(AgentBackend.Cursor), got[2].readBy)
        assertEquals(listOf(AgentBackend.Claude), got[3].readBy)
        assertEquals("a kind this build does not know is still listed", emptyList<AgentBackend>(), got[4].readBy)
    }

    @Test fun theCommandsAreTheIosAppsOwn() {
        assertEquals("~/.pervio/bin/pervio-sessions projects", SessionService.projectsCommand("~/.pervio/bin"))
        assertEquals("~/.pervio/bin/pervio-sessions projects --under '~/work'", SessionService.projectsCommand("~/.pervio/bin", "~/work"))
        assertEquals("~/.pervio/bin/pervio-sessions project-docs --dir '/w/it'\\''s'", SessionService.projectDocsCommand("~/.pervio/bin", "/w/it's"))
        assertEquals("~/.pervio/bin/pervio-sessions search --query 'a.*b' --limit 30", SessionService.searchCommand("~/.pervio/bin", "a.*b"))
        assertEquals("~/.pervio/bin/pervio-sessions search --query 'x' --limit 5 --under '/w'", SessionService.searchCommand("~/.pervio/bin", "x", 5, "/w"))
    }

    @Test fun theHomePageInOneAnswer() {
        val feed = SessionService.readHome(fixture("home.json"))
        assertEquals("/home/pervio", feed.dir)
        assertEquals(listOf("app", "notes"), feed.projects.map { it.name })
        assertEquals(listOf(3, 1), feed.projects.map { it.sessions })
        assertEquals("each folder with its newest conversations", listOf(3, 1), feed.projects.map { it.recent.size })
        assertEquals(AgentBackend.Codex, feed.projects[0].recent[2].agent)
        assertEquals("the default folder's own", listOf("3c3c3c3c-0000-4000-8000-00000000eeee"), feed.recent.map { it.id })
        assertEquals("~/.pervio/bin/pervio-sessions home --dir '~' --top 3 --per 3 --limit 10", SessionService.homeCommand("~/.pervio/bin", "~"))
        // An older computer's answer, or one with nothing in it, is an empty page and not an error.
        assertEquals(HomeFeed(), SessionService.readHome("{}"))
    }

    @Test fun aListShowsPinnedOnesFirstThenTheNewest_andNoMemberOfAGroupByItself() {
        val rows = listOf(
            SessionSummary("old", modified = 10), SessionSummary("new", modified = 30),
            SessionSummary("pinned-early", modified = 5, pinned = true, pinnedAt = 100), SessionSummary("pinned-late", modified = 1, pinned = true, pinnedAt = 200),
            SessionSummary("member", modified = 99, group = "g1"), SessionSummary("mid", modified = 20, pinned = false))
        assertEquals(listOf("pinned-late", "pinned-early", "new", "mid", "old"), rows.forListing().map { it.id })
    }

    @Test fun sessionsOfOneFolder() {
        val got = PervioJson.decodeFromString(ListSerializer(SessionSummary.serializer()), fixture("sessions-list.json"))
        assertEquals(3, got.size)
        assertEquals("1a2b3c4d-0000-4000-8000-00000000aaaa", got[0].id)
        assertEquals("帮我把 Pervio 的登录流程理一遍", got[0].preview)
        assertEquals(got[0].preview, got[0].title)
        assertEquals(listOf(AgentBackend.Claude, AgentBackend.Claude, AgentBackend.Codex), got.map { it.agent })
        assertEquals(false, got[0].pinned)
        assertNull(got[0].customTitle)
    }

    @Test fun anOlderComputersRowsStillRead() {
        // No backend, no pin flag: what a computer running older scripts sends.
        val got = PervioJson.decodeFromString(SessionSummary.serializer(), """{"id":"x","preview":"","modified":1,"bytes":2}""")
        assertEquals(AgentBackend.Claude, got.agent)
        assertNull(got.pinned)
        assertEquals("(no preview)", got.title)
    }

    @Test fun aFieldThisBuildDoesNotKnowIsSkipped() {
        // `title` is the list's own word for the name a person gave a conversation
        // (pervio-sessions list; the iOS app reads the same key). This test once
        // spelled it `customTitle`, as the property is called here — a name the
        // script never sends — and so a renamed conversation kept showing its
        // first words. The real script's answer is held in ChatSandboxTest.
        val got = PervioJson.decodeFromString(SessionSummary.serializer(), """{"id":"x","preview":"first words","somethingNewer":{"a":[1,2]},"title":"mine"}""")
        assertEquals("mine", got.title)
        assertEquals("mine", got.customTitle)
        assertEquals("first words", got.preview)
    }

    @Test fun jsonIsFoundBehindWhatALoginShellSaysFirst() {
        assertEquals("[1,2]", SessionService.extractJson("Last login: yesterday\nnvm: using node\n[1,2]\n"))
        assertEquals("{\"a\":1}", SessionService.extractJson("{\"a\":1}"))
        assertEquals("[]", SessionService.extractJson("  []  "))
    }
}
