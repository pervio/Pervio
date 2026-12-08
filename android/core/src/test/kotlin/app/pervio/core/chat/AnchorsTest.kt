package app.pervio.core.chat

import app.pervio.core.sessions.AgentBackend
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Going back in a conversation forks it on the computer at a message's id.
 * Which id belongs to which row on screen is worked out by text, from the end —
 * and the one thing that must not happen is a row getting ANOTHER row's id:
 * that is a conversation cut somewhere the person did not point.
 */
class AnchorsTest {
    private fun talk(vararg words: String): Conversation =
        words.fold(Conversation()) { c, w -> c.userSays(w).apply(app.pervio.core.events.AgentEvent.TextDelta("re: $w")).streamEnded() }

    private fun ids(c: Conversation, aligned: Map<Long, String>) = c.messages.filter { it.role == Role.User }.map { aligned[it.id] }

    @Test fun eachTypedMessageGetsItsOwnId() {
        val c = talk("one", "two", "three")
        val got = Anchors.align(c.messages, listOf(Anchor("u1", "one"), Anchor("u2", "two"), Anchor("u3", "three")))
        assertEquals(listOf("u1", "u2", "u3"), ids(c, got))
        assertTrue("replies get none", c.messages.filter { it.role == Role.Assistant }.none { it.id in got })
    }

    @Test fun thePageMayShowOnlyTheLatestTurnsOfALongerFile() {
        val c = talk("two", "three")
        val got = Anchors.align(c.messages, listOf(Anchor("u0", "zero"), Anchor("u1", "one"), Anchor("u2", "two"), Anchor("u3", "three")))
        assertEquals(listOf("u2", "u3"), ids(c, got))
    }

    @Test fun whereTheTextsStopAgreeingNoEarlierRowGetsAnId() {
        // The file holds a message the page shows differently: everything from there back is left alone.
        val c = talk("one", "two", "three")
        val got = Anchors.align(c.messages, listOf(Anchor("u1", "one"), Anchor("uX", "something else"), Anchor("u3", "three")))
        assertEquals("never the wrong place to go back to", listOf(null, null, "u3"), ids(c, got))
    }

    @Test fun aMessageNotYetInTheFileLeavesEveryRowWithoutAnId() {
        // The words just sent are on screen and the agent has not written them down yet.
        val c = talk("one", "two").userSays("three")
        val got = Anchors.align(c.messages, listOf(Anchor("u1", "one"), Anchor("u2", "two")))
        assertEquals(listOf(null, null, null), ids(c, got))
    }

    @Test fun textsAreComparedTrimmedAndCutAtTheListingsLength() {
        val long = "长".repeat(2500)
        val c = talk("  padded  ", long)
        val got = Anchors.align(c.messages, listOf(Anchor("u1", "padded"), Anchor("u2", "长".repeat(2000))))
        assertEquals(listOf("u1", "u2"), ids(c, got))
    }

    @Test fun aMessageWithAttachmentsIsMatchedByWhatWasSentNotWhatIsShown() {
        val file = Attachment("notes.md", "/home/u/.pervio/uploads/0123456789abcdef0123456789abcdef-notes.md")
        val wire = Attachments.wireText("read this", listOf(file))
        val c = talk("one").userSays("read this", chips = listOf("📎 notes.md"), wire = wire).streamEnded()
        val got = Anchors.align(c.messages, listOf(Anchor("u1", "one"), Anchor("u2", wire)))
        assertEquals(listOf("u1", "u2"), ids(c, got))
        // And the same conversation read back from the computer lines up the same way.
        val back = Conversation().loaded(listOf(TranscriptTurn("user", "one"), TranscriptTurn("assistant", "re"), TranscriptTurn("user", wire), TranscriptTurn("assistant", "ok")))
        assertEquals(listOf("one", "read this"), back.messages.filter { it.role == Role.User }.map { it.text })
        assertEquals(listOf("📎 notes.md"), back.messages.first { it.text == "read this" }.chips)
        assertEquals(listOf("u1", "u2"), ids(back, Anchors.align(back.messages, listOf(Anchor("u1", "one"), Anchor("u2", wire)))))
    }

    @Test fun aReplysTurnStartsAtTheMessageAboveIt() {
        val c = talk("one", "two")
        val (one, reOne, two, reTwo) = c.messages
        assertEquals(one.id, Anchors.turnStart(c.messages, reOne)?.id)
        assertEquals(two.id, Anchors.turnStart(c.messages, reTwo)?.id)
        assertEquals("a typed message starts its own turn", two.id, Anchors.turnStart(c.messages, two)?.id)
    }

    @Test fun theCommandsAreTheOnesTheIosAppSends() {
        val s = TurnSettings(launcherDir = "~/.pervio/bin", projectDir = "~/my app")
        assertEquals("~/.pervio/bin/pervio-sessions fork --dir '~/my app' --session 'abcd1234' --before 'u-1'", Anchors.fork(s, "abcd1234", before = "u-1"))
        assertEquals("~/.pervio/bin/pervio-sessions fork --dir '~/my app' --session 'abcd1234' --lang zh --after 'u-1'", Anchors.fork(s, "abcd1234", after = "u-1", chinese = true))
        val codex = s.copy(backend = AgentBackend.Codex)
        assertEquals("~/.pervio/bin/pervio-sessions fork --dir '~/my app' --session 'abcd1234' --backend codex --after 'msg_1'", Anchors.fork(codex, "abcd1234", after = "msg_1"))
        assertEquals("~/.pervio/bin/pervio-sessions user-turns --session 'thread_1' --backend codex", Anchors.userTurns(codex, "thread_1"))
        val claude = Anchors.userTurns(s, "0123abcd-0000-4000-8000-000000000000")!!
        assertTrue(claude, claude.startsWith("printf '%s' ") && claude.endsWith(" | base64 -d | python3 - '0123abcd-0000-4000-8000-000000000000'"))
    }

    @Test fun anIdThatIsNotOneIsNeverPutInACommand() {
        val s = TurnSettings()
        assertNull(Anchors.userTurns(s, "x'; rm -rf ~; '"))
        assertNull(Anchors.userTurns(s, "short"))
        assertNull(Anchors.userTurns(s.copy(backend = AgentBackend.Codex), "a b"))
        assertNull("Cursor cannot fork", Anchors.userTurns(s.copy(backend = AgentBackend.Cursor), "0123abcd-0000"))
    }

    @Test fun answersAreReadAndJunkIsNothing() {
        assertEquals(listOf(Anchor("u1", "one"), Anchor("u2", "")), Anchors.read("""[{"uuid": "u1", "text": "one"}, {"uuid": "", "text": "no id"}, {"uuid": "u2"}]"""))
        assertEquals(emptyList<Anchor>(), Anchors.read("python3: command not found"))
        assertEquals("new-id", Anchors.forked("""{"session": "new-id"}"""))
        assertNull(Anchors.forked("session not found"))
        assertNull(Anchors.forked("""{"session": ""}"""))
    }
}
