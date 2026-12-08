package app.pervio.data

import app.pervio.core.chat.ChatCommands
import app.pervio.core.sessions.AgentBackend
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What a turn is run with comes from the computer's saved settings — and each
 * agent has its own model and reasoning level there. A Claude model handed to
 * Codex is a turn that fails at once, so which field goes to which agent is
 * pinned here, down to the command line.
 */
class ServerProfileTest {
    private val profile = ServerProfile(
        host = "h", username = "u", pinnedHostKey = "k", projectDir = "~/app",
        model = "claude-fable-5-2", effort = "high",
        codexModel = "gpt-6.1-sol", codexEffort = "low", codexSandbox = "workspace-write", codexReviewer = "user", codexServiceTier = "priority",
        cursorModel = "composer-2.5", antigravityModel = "gemini-4-neon-high", permissionMode = "plan", provider = "glm",
    )

    @Test fun eachAgentIsGivenItsOwnModelAndLevel() {
        val claude = profile.turnSettings("phone", AgentBackend.Claude)
        assertEquals("claude-fable-5-2", claude.model); assertEquals("high", claude.effort)
        val codex = profile.turnSettings("phone", AgentBackend.Codex)
        assertEquals("gpt-6.1-sol", codex.model); assertEquals("low", codex.effort)
        val cursor = profile.turnSettings("phone", AgentBackend.Cursor)
        assertEquals("composer-2.5", cursor.model); assertEquals("Cursor has no level of its own", "", cursor.effort)
        val agy = profile.turnSettings("phone", AgentBackend.Antigravity)
        assertEquals("gemini-4-neon-high", agy.model); assertEquals("nor has Antigravity: its models carry it in their name", "", agy.effort)
        // A provider is Claude's or Codex's: it is not sent with a turn of the two that only speak to their own account.
        assertEquals("" to "", agy.provider to cursor.provider)
        assertEquals("glm", claude.provider)
    }

    @Test fun theChoicesRideTheCommandThatStartsATurn() {
        val claude = ChatCommands.chat(profile.turnSettings("phone", AgentBackend.Claude), "hi", resume = null)
        assertTrue(claude, claude.contains(" --model 'claude-fable-5-2' --effort 'high' "))
        assertTrue(claude, claude.contains(" --perm 'plan' "))
        assertFalse("Claude is not told Codex's things", claude.contains("--sandbox") || claude.contains("gpt-6.1-sol"))

        val codex = ChatCommands.chat(profile.turnSettings("phone", AgentBackend.Codex), "hi", resume = null)
        assertTrue(codex, codex.contains(" --backend codex --sandbox 'workspace-write' --reviewer user --service-tier 'priority' "))
        assertTrue(codex, codex.contains(" --model 'gpt-6.1-sol' --effort 'low' "))
        assertFalse(codex, codex.contains("claude-fable"))

        val cursor = ChatCommands.runStart(profile.turnSettings("phone", AgentBackend.Cursor), "hi", resume = null)
        assertTrue(cursor, cursor.contains(" --backend cursor ") && cursor.contains(" --model 'composer-2.5' "))
        assertFalse("Cursor takes no --effort", cursor.contains("--effort"))

        val agy = ChatCommands.runStart(profile.turnSettings("phone", AgentBackend.Antigravity), "hi", resume = null)
        assertTrue(agy, agy.contains(" --backend antigravity ") && agy.contains(" --model 'gemini-4-neon-high' "))
        assertFalse("Antigravity takes no --effort beside a model, and no provider", agy.contains("--effort") || agy.contains("--provider"))
    }

    @Test fun antigravitysEffortIsItsOwnAndGoesOnlyWhenNoModelIsPicked() {
        // With a model picked the effort is part of the model's id: nothing else is sent, whatever is saved.
        assertEquals("", profile.copy(antigravityEffort = "high").effortFor(AgentBackend.Antigravity))
        val none = profile.copy(antigravityModel = "", antigravityEffort = "high")
        assertEquals("high", none.effortFor(AgentBackend.Antigravity))
        val cmd = ChatCommands.runStart(none.turnSettings("phone", AgentBackend.Antigravity), "hi", resume = null)
        assertTrue(cmd, cmd.contains(" --backend antigravity ") && cmd.contains(" --effort 'high' "))
        assertFalse("Claude's and Codex's efforts stay theirs: $cmd", cmd.contains("--model") || cmd.contains("'low'"))
        assertEquals("the other agents' are as they were", listOf("high", "low", ""),
            listOf(AgentBackend.Claude, AgentBackend.Codex, AgentBackend.Cursor).map { none.effortFor(it) })
        // Saved and read back; a computer saved before the field existed has none.
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        assertEquals("high", json.decodeFromString(ServerProfile.serializer(), json.encodeToString(ServerProfile.serializer(), none)).antigravityEffort)
        assertEquals("", json.decodeFromString(ServerProfile.serializer(), """{"id":"x","name":"n","host":"h","username":"u","pinnedHostKey":"k"}""").antigravityEffort)
    }

    @Test fun aComputerSavedBeforeTheseSettingsExistedRunsAsTheIosAppsNewOnesDo() {
        // Read back from what an earlier version wrote: the new fields are absent.
        val old = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
            .decodeFromString(ServerProfile.serializer(), """{"id":"x","name":"n","host":"h","username":"u","pinnedHostKey":"k"}""")
        assertEquals("the recommended Claude model, as a new computer on iOS", "claude-opus-5", old.model)
        assertEquals("", old.effort); assertEquals("", old.codexModel); assertEquals("auto", old.codexReviewer)
        assertEquals("danger-full-access", old.codexSandbox)
    }

    @Test fun twoEntriesOfOneMachineAreNotTwoComputers_butAnotherAddressIs() {
        val home = ServerProfile(id = "a", name = "mini", host = "Mini.local ", port = 22, username = "me", projectDir = "~")
        // The same account on the same machine, added a second time for another folder: a window onto it, not another computer.
        assertTrue(home.reachesSameMachine(home.copy(id = "b", name = "mini code", projectDir = "~/code")))
        assertTrue("the address is compared as a name is: case and a stray space aside", home.reachesSameMachine(home.copy(id = "b", host = "mini.local")))
        // Another account, another port, another address — or the same address reached another way.
        assertFalse(home.reachesSameMachine(home.copy(id = "b", username = "dev")))
        assertFalse(home.reachesSameMachine(home.copy(id = "b", port = 2222)))
        assertFalse("one machine saved by two names counts as two: there is no telling from here", home.reachesSameMachine(home.copy(id = "b", host = "mini.vpn")))
        val through = home.copy(id = "b", route = listOf(JumpHop(host = "gate.example", port = 22, username = "me")))
        assertFalse(home.reachesSameMachine(through))
        assertTrue(through.reachesSameMachine(through.copy(id = "c", route = listOf(JumpHop(host = "gate.example", port = 22, username = "me")))))
        // A row of the route not filled in yet is not a machine on the way.
        assertTrue(home.reachesSameMachine(home.copy(id = "b", route = listOf(JumpHop(host = "  ")))))
    }

    /**
     * A conversation starts in Run, as in the iOS app (2026-11-30: this app had said Chat, which nobody
     * had decided). A saved computer that says nothing about it is read as a new one is; one that says
     * Chat keeps Chat.
     */
    @Test fun aComputerStartsItsConversationsInRun() {
        assertTrue(ServerProfile().runMode)
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        assertTrue(json.decodeFromString(ServerProfile.serializer(), """{"host":"h","username":"u"}""").runMode)
        assertFalse(json.decodeFromString(ServerProfile.serializer(), """{"host":"h","username":"u","runMode":false}""").runMode)
    }
}
