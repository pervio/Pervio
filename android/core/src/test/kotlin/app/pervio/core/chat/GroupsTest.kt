package app.pervio.core.chat

import app.pervio.core.sessions.AgentBackend
import app.pervio.core.shq
import app.pervio.core.sessions.SessionService
import app.pervio.core.ssh.Sandbox
import app.pervio.core.ssh.Ssh
import app.pervio.core.ssh.SshConnection
import app.pervio.core.ssh.run
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Test
import java.io.File
import java.util.Base64
import java.util.UUID

/**
 * A group, as the computer keeps it: how one is read, what is sent to make
 * and drive one, and — in the sandbox, with its stand-in agent — a brainstorm
 * round, two windows, and a supervised task, each run to its end for real.
 */
class GroupsTest {
    private val settings = TurnSettings(launcherDir = "~/.pervio/bin")

    @Test fun aGroupIsReadAsTheComputerWritesIt() {
        val g = Groups.group("""{"id": "ab12cd34ef56", "dir": "/w/app", "mode": "watch", "autoSynth": false, "maxRounds": 3,
            "primary": {"session": "s-p", "backend": "claude", "perm": "plan"}, "members": [{"session": "", "backend": "codex", "sandbox": "read-only"}, {"session": "s-2", "backend": "codex"}],
            "createdAt": 1795000000, "round": {"n": 0, "state": "idle", "text": "", "runs": {}, "answers": {}, "synthRun": "", "synth": "", "relayRuns": {}}, "rev": 7, "lastSynth": "",
            "watch": {"task": {"n": 2, "goal": "tidy the tests", "round": 2, "state": "reviewing", "rounds": [{"round": 1, "p": "r1", "w": "r2", "verdict": "继续", "text": "one test still fails"}, {"round": 2, "p": "r3", "w": "", "verdict": "", "text": ""}],
              "question": "", "summary": "", "error": ""}, "history": []}, "somethingNew": 1}""")
        assertEquals(listOf("p", "m0", "m1"), g.keyed.map { it.first })
        assertEquals(listOf(AgentBackend.Claude, AgentBackend.Codex, AgentBackend.Codex), g.keyed.map { it.second.agent })
        assertTrue(g.isWatch && g.watchActive && g.isActive)
        assertEquals("继续", g.task!!.rounds[0].verdict)
        // Who can change files: a Claude in plan mode and a read-only Codex cannot; a Codex left to its default can.
        assertEquals(listOf("m1"), g.writers)
        assertEquals(7, g.rev)
    }

    @Test fun twoWindowsKnowWhichIsAnsweringAndWhichHasSomethingToJudge() {
        val g = Groups.group("""{"id": "x", "mode": "duo", "primary": {"backend": "claude"}, "members": [{"backend": "codex"}], "duo": {"live": {"m0": "run-9"}, "last": {"p": "run-3"}}}""")
        assertTrue(g.isDuo && g.duoActive)
        assertTrue(g.isLive("m0")); assertFalse(g.isLive("p"))
        assertTrue(g.hasReply("p")); assertFalse(g.hasReply("m0"))
        assertFalse(Groups.group("""{"id": "y", "mode": "duo", "duo": {"live": {}, "last": {}}}""").isActive)
    }

    @Test fun theCommandsAreTheIosAppsOwn() {
        val payload = Groups.createPayload("watch", ChatGroup.Member("s-1", "claude", model = "claude-fable-5-2", perm = "acceptEdits"), listOf(ChatGroup.Member("", "codex", sandbox = "read-only")), "phone-1")
        assertEquals("""{"mode":"watch","autoSynth":false,"primary":{"session":"s-1","backend":"claude","model":"claude-fable-5-2","perm":"acceptEdits"},"members":[{"session":"","backend":"codex","sandbox":"read-only"}],"device":"phone-1"}""", payload)
        assertEquals("~/.pervio/bin/pervio-group create --dir '/w/my app' --b64 ${Base64.getEncoder().encodeToString(payload.toByteArray())}", Groups.create(settings, "/w/my app", payload))
        assertEquals("~/.pervio/bin/pervio-group list --dir '/w'", Groups.list(settings, "/w"))
        assertEquals("every group on the computer", "~/.pervio/bin/pervio-group list", Groups.list(settings, ""))
        val words = Base64.getEncoder().encodeToString("看看这个".toByteArray())
        assertEquals("~/.pervio/bin/pervio-group say --id 'g1' --to 'all' --text-b64 $words 2>&1; true", Groups.say(settings, "g1", "看看这个"))
        assertEquals("~/.pervio/bin/pervio-group say --id 'g1' --to 'm0' --pervio-context --text-b64 $words 2>&1; true", Groups.say(settings, "g1", "看看这个", "m0", pervioContext = true))
        assertEquals("~/.pervio/bin/pervio-group say --id 'g1' --to 'p' --critique 'm0' --text-b64 '' 2>&1; true", Groups.critique(settings, "g1", "p", "m0"))
        assertEquals("~/.pervio/bin/pervio-group set --id 'g1' --to 'm0' --b64 ${Base64.getEncoder().encodeToString("""{"model":"gpt-6.1-sol","effort":""}""".toByteArray())}",
            Groups.set(settings, "g1", "m0", linkedMapOf("model" to "gpt-6.1-sol", "effort" to "")))
        assertEquals("~/.pervio/bin/pervio-group stop --id 'g1' 2>&1; true", Groups.stop(settings, "g1"))
        assertEquals("~/.pervio/bin/pervio-group tick --id 'g1'", Groups.tick(settings, "g1"))
        assertEquals("~/.pervio/bin/pervio-group delete --id 'g1'", Groups.delete(settings, "g1"))
        val ios = File("../../ios/Sources/Services/SSHService.swift").readText()
        for (piece in listOf("create --dir \\(shq(dir)) --b64 \\(payload.base64EncodedString())", "say --id \\(shq(id)) --to \\(shq(to))\\(ctx) --text-b64 \\(b64) 2>&1; true",
            "say --id \\(shq(id)) --to \\(shq(by)) --critique \\(shq(of)) --text-b64 \\(shq(b64)) 2>&1; true", "set --id \\(shq(id)) --to \\(shq(to)) --b64 \\(payload.base64EncodedString())",
            "stop --id \\(shq(id)) 2>&1; true", "tick --id \\(shq(id))", "delete --id \\(shq(id))")) assertTrue("the iOS app sends: $piece", ios.contains(piece))
    }

    @Test fun aGroupIsMadeByTheIosAppsRules() {
        fun made(s: TurnSettings, mode: String, partner: AgentBackend = AgentBackend.Codex, partnerSession: String = "", autoSynth: Boolean = true) =
            Json.parseToJsonElement(Groups.payload(s, "s-1", autoSynth, partner, partnerSession, mode)).jsonObject
        fun JsonObject.of(key: String) = (this[key] as JsonObject).mapValues { it.value.jsonPrimitive.content }
        val claude = TurnSettings(backend = AgentBackend.Claude, permissionMode = "default", model = "claude-fable-5-2", effort = "high", deviceId = "phone-1")
        // A brainstorm is for thinking: the primary reads only, and so does a partner new to the group.
        made(claude, "parallel").let { g ->
            assertEquals(mapOf("session" to "s-1", "backend" to "claude", "model" to "claude-fable-5-2", "effort" to "high", "perm" to "plan"), g.of("primary"))
            assertEquals(mapOf("session" to "", "backend" to "codex", "sandbox" to "read-only"), (g["members"] as JsonArray)[0].jsonObject.mapValues { it.value.jsonPrimitive.content })
            assertEquals("true", g["autoSynth"]!!.jsonPrimitive.content); assertEquals("phone-1", g["device"]!!.jsonPrimitive.content)
        }
        assertEquals("the write-up can be turned off", "false", made(claude, "parallel", autoSynth = false)["autoSynth"]!!.jsonPrimitive.content)
        // A supervised task cannot ask anyone: a primary set to ask starts accepting edits, and any other setting is kept.
        assertEquals("acceptEdits", made(claude, "watch").of("primary")["perm"])
        assertEquals("auto", made(claude.copy(permissionMode = "auto"), "watch").of("primary")["perm"])
        assertEquals("a supervised task has no write-up", "false", made(claude, "watch")["autoSynth"]!!.jsonPrimitive.content)
        // Two windows: the conversation keeps its own permissions; one that already exists joins as it is, with nothing overridden.
        assertEquals("default", made(claude, "duo").of("primary")["perm"])
        assertEquals(mapOf("session" to "s-9", "backend" to "claude"), (made(claude, "duo", AgentBackend.Claude, "s-9")["members"] as JsonArray)[0].jsonObject.mapValues { it.value.jsonPrimitive.content })
        assertEquals("a new Claude partner plans only", "plan", (made(claude, "duo", AgentBackend.Claude)["members"] as JsonArray)[0].jsonObject["perm"]!!.jsonPrimitive.content)
        // Codex is held by its sandbox, not by a permission mode.
        val codex = TurnSettings(backend = AgentBackend.Codex, model = "gpt-6.1-sol", codexSandbox = "workspace-write", permissionMode = "auto", deviceId = "phone-1")
        assertEquals(mapOf("session" to "s-1", "backend" to "codex", "model" to "gpt-6.1-sol", "sandbox" to "workspace-write"), made(codex, "duo", AgentBackend.Claude).of("primary"))
        assertEquals("read-only", made(codex, "parallel", AgentBackend.Claude).of("primary")["sandbox"])
        // The rules are the iOS app's, line for line.
        val ios = File("../../ios/Sources/Views/GroupView.swift").readText()
        for (piece in listOf("""primary["perm"] = (mode == "watch" && profile.permissionMode == "default") ? "acceptEdits" : profile.permissionMode""",
            """if profile.backend == .codex { primary["sandbox"] = "read-only" } else { primary["perm"] = "plan" }""",
            """if partnerBackend == .codex { member["sandbox"] = "read-only" } else { member["perm"] = "plan" }""",
            """"autoSynth": mode == "watch" ? false : autoSynth""")) assertTrue("the iOS app has: $piece", ios.contains(piece))
    }

    @Test fun aRefusalIsToldApartByWhatTheComputerSaid() {
        fun why(out: String) = try { Groups.group(out); fail("read a refusal as a group"); throw IllegalStateException() } catch (e: GroupRefused) { e.why }
        assertEquals(GroupRefused.Why.RoundBusy, why("pervio-group: say: this round is still in progress\n"))
        assertEquals(GroupRefused.Why.MemberBusy, why("pervio-group: member busy: m0"))
        assertEquals(GroupRefused.Why.NothingToCritique, why("pervio-group: nothing to critique yet"))
        assertEquals(GroupRefused.Why.Other, why("pervio-group: no such member: m9"))
        assertEquals("what is not a group at all", GroupRefused.Why.Other, why("command not found"))
    }

    // ---- for real

    private fun SshConnection.until(s: TurnSettings, id: String, what: String, seconds: Int = 90, done: (ChatGroup) -> Boolean): ChatGroup {
        val deadline = System.currentTimeMillis() + seconds * 1000
        var g = Groups.group(run(Groups.tick(s, id)).stdout)
        while (!done(g) && System.currentTimeMillis() < deadline) { Thread.sleep(700); g = Groups.group(run(Groups.tick(s, id)).stdout) }
        assertTrue("after $seconds s still not: $what — ${g.round} ${g.watch} ${g.duo}", done(g))
        return g
    }

    @Test fun inTheSandboxABrainstormRoundRunsToItsWriteUp_andASecondIsRefusedWhileOneIsGoing() {
        val box = Sandbox.require()
        val s = TurnSettings(launcherDir = box.launcherDir, projectDir = box.projectDir, permissionMode = "default", deviceId = "android-test-phone", origin = "android-test-origin")
        Ssh.connect(box.target).use { conn ->
            val made = Groups.group(conn.run(Groups.create(s, box.projectDir, Groups.createPayload("parallel", ChatGroup.Member("", "claude"), listOf(ChatGroup.Member("", "claude")), s.deviceId))).stdout)
            try {
                assertTrue(made.isBrainstorm && !made.isActive)
                assertEquals(listOf(made.id), Groups.groups(conn.run(Groups.list(s, box.projectDir)).stdout).filter { it.id == made.id }.map { it.id })
                assertNotNull("read back by its id", Groups.group(conn.run(Groups.get(s, made.id)).stdout))

                val words = "what should we build first? ${UUID.randomUUID().toString().take(6)}"
                val opened = Groups.group(conn.run(Groups.say(s, made.id, words)).stdout)
                assertEquals(1, opened.round.n)
                assertTrue("every member has a run of the round: ${opened.round}", opened.round.isBusy && opened.round.runs.keys == setOf("p", "m0"))
                // A second message while the round is going is refused, in words the page can act on.
                try { Groups.group(conn.run(Groups.say(s, made.id, "and another thing")).stdout); fail("a second round opened over the first") }
                catch (e: GroupRefused) { assertEquals(GroupRefused.Why.RoundBusy, e.why) }

                val done = conn.until(s, made.id, "the round is done") { it.round.state == "done" }
                assertEquals("both answered", setOf("p", "m0"), done.round.answers.keys)
                assertTrue("the primary wrote the round up: ${done.round.synth.take(80)}", done.round.synth.isNotEmpty())
                assertTrue("the counter moved with every change", (done.rev ?: 0) > (opened.rev ?: 0))
                // Each member's conversation now exists. The stand-in agent answers with the first line it was
                // sent, which is the opening of the note the computer puts before a group's message — so its
                // answers show who each message was from: the person's words to both, the write-up asked of the primary.
                assertTrue(done.keyed.all { it.second.session.isNotEmpty() })
                assertTrue("the partner was sent the person's words: ${done.round.answers["m0"]}", done.round.answers["m0"]!!.contains("from=\"human\"") && done.round.answers["m0"]!!.contains("to=\"m0\""))
                assertTrue("the write-up was asked of the primary by the group: ${done.round.synth}", done.round.synth.contains("from=\"synth\"") && done.round.synth.contains("to=\"p\""))
                // A private word to one member opens no round.
                val aside = Groups.group(conn.run(Groups.say(s, made.id, "just you", to = "m0")).stdout)
                assertEquals(1, aside.round.n)
                conn.until(s, made.id, "the private word was answered", 60) { g -> !g.isActive }
            } finally {
                val last = runCatching { Groups.group(conn.run(Groups.get(s, made.id)).stdout) }.getOrNull()
                conn.run(Groups.delete(s, made.id))
                last?.keyed?.map { it.second.session }?.filter { it.isNotEmpty() }?.forEach { conn.run(ChatCommands.delete(s, it)) }
            }
            assertTrue("disbanded", Groups.groups(conn.run(Groups.list(s, "")).stdout).none { it.id == made.id })
        }
    }

    @Test fun aTurnAGroupDeliveredIsShownWithoutItsNote_andSaysWhoItWasFrom() {
        // The stand-in agent keeps only a prompt's first line, so a conversation holding whole group
        // messages is laid down the way Claude Code saves one, and read back through the computer's script.
        val box = Sandbox.require()
        val s = TurnSettings(launcherDir = box.launcherDir, projectDir = box.projectDir, permissionMode = "default", deviceId = "android-test-phone", origin = "android-test-origin")
        val session = UUID.randomUUID().toString()
        val folder = "\$HOME/.claude/projects/" + box.projectDir.replace(Regex("[^A-Za-z0-9]"), "-")
        fun user(from: String, words: String) = buildJsonObject {
            put("type", "user"); put("cwd", box.projectDir); put("sessionId", session); put("uuid", UUID.randomUUID().toString()); put("timestamp", "2026-11-26T12:00:00.000Z")
            put("message", buildJsonObject { put("role", "user"); put("content", "<pervio-group id=\"g1\" from=\"$from\" role=\"主对话\" round=\"1\" to=\"p\">\n你在 Pervio 的一个「组」里。\n</pervio-group>\n$words") })
        }.toString()
        fun reply(words: String) = buildJsonObject {
            put("type", "assistant"); put("cwd", box.projectDir); put("sessionId", session); put("uuid", UUID.randomUUID().toString()); put("timestamp", "2026-11-26T12:00:01.000Z")
            put("message", buildJsonObject { put("role", "assistant"); put("content", buildJsonArray { add(buildJsonObject { put("type", "text"); put("text", words) }) }) })
        }.toString()
        val lines = listOf(user("human", "which first?"), reply("the parser"), user("synth", "write the round up"), reply("both say the parser"), user("critique", "judge this"), reply("it holds"))
        val file = "$folder/$session.jsonl"
        Ssh.connect(box.target).use { conn ->
            conn.run("mkdir -p \"$folder\" && printf '%s\\n' ${lines.joinToString(" ") { shq(it) }} > \"$file\"")
            try {
                val turns = ChatDecoding.transcript(conn.run(ChatCommands.transcript(s, session)).stdout).filter { it.role == "user" }
                assertEquals("the note the computer put before each message is not shown", listOf("which first?", "write the round up", "judge this"), turns.map { it.text })
                assertEquals(listOf("human", "synth", "critique"), turns.map { it.via })
                assertEquals("what the group put in, as against what the person typed", listOf(false, true, true), turns.map { GroupVia.isInjected(it.via) })
                val shown = Conversation().loaded(ChatDecoding.transcript(conn.run(ChatCommands.transcript(s, session)).stdout)).messages.filter { it.role == Role.User }
                assertEquals("and the page's own rows carry it", listOf("human", "synth", "critique"), shown.map { it.via })
            } finally { conn.run("rm -f \"$file\"") }
        }
    }

    @Test fun inTheSandboxTwoWindowsAnswerOnTheirOwn_andOneIsHandedTheOthersLastReplyToJudge() {
        val box = Sandbox.require()
        val s = TurnSettings(launcherDir = box.launcherDir, projectDir = box.projectDir, permissionMode = "default", deviceId = "android-test-phone", origin = "android-test-origin")
        Ssh.connect(box.target).use { conn ->
            val made = Groups.group(conn.run(Groups.create(s, box.projectDir, Groups.createPayload("duo", ChatGroup.Member("", "claude"), listOf(ChatGroup.Member("", "claude")), s.deviceId))).stdout)
            try {
                // Nothing to judge before anything was said.
                try { Groups.group(conn.run(Groups.critique(s, made.id, "p", "m0")).stdout); fail("judged a reply that does not exist") }
                catch (e: GroupRefused) { assertEquals(GroupRefused.Why.NothingToCritique, e.why) }
                val one = Groups.group(conn.run(Groups.say(s, made.id, "window two only", to = "m0")).stdout)
                assertTrue("only that window is answering: ${one.duo}", one.isLive("m0") && !one.isLive("p"))
                val idle = conn.until(s, made.id, "the window answered") { !it.duoActive }
                assertTrue(idle.hasReply("m0") && !idle.hasReply("p"))
                // The one thing that crosses: the first window is handed the second's last reply.
                val judging = Groups.group(conn.run(Groups.critique(s, made.id, "p", "m0", "be strict")).stdout)
                assertTrue(judging.isLive("p"))
                val judged = conn.until(s, made.id, "the judgement is in") { !it.duoActive }
                assertTrue(judged.hasReply("p"))
                val said = ChatDecoding.transcript(conn.run(ChatCommands.transcript(s, judged.primary.session)).stdout).last().text
                assertTrue("it was handed over as something to judge: $said", said.contains("from=\"critique\""))
            } finally {
                val last = runCatching { Groups.group(conn.run(Groups.get(s, made.id)).stdout) }.getOrNull()
                conn.run(Groups.delete(s, made.id))
                last?.keyed?.map { it.second.session }?.filter { it.isNotEmpty() }?.forEach { conn.run(ChatCommands.delete(s, it)) }
            }
        }
    }

    @Test fun inTheSandboxASupervisedTaskEndsOnTheWatchersWord_andWithNoVerdictItAsksThePerson() {
        val box = Sandbox.require()
        val s = TurnSettings(launcherDir = box.launcherDir, projectDir = box.projectDir, permissionMode = "default", deviceId = "android-test-phone", origin = "android-test-origin")
        Ssh.connect(box.target).use { conn ->
            val made = Groups.group(conn.run(Groups.create(s, box.projectDir, Groups.createPayload("watch", ChatGroup.Member("", "claude"), listOf(ChatGroup.Member("", "claude")), s.deviceId))).stdout)
            try {
                assertTrue(made.isWatch && made.task == null)
                val started = Groups.group(conn.run(Groups.say(s, made.id, "make the tests pass", to = "p")).stdout)
                assertEquals("working" to 1, started.task?.state to started.task?.round)
                assertEquals("make the tests pass", started.task?.goal)
                // While the loop runs nothing more is taken: only a stop.
                try { Groups.group(conn.run(Groups.say(s, made.id, "one more thing", to = "p")).stdout); fail("a second task opened over the first") } catch (e: GroupRefused) { }
                // The stand-in agent's reply carries no verdict line: the watcher is asked once more, and then the person is.
                val ended = conn.until(s, made.id, "the task ended", 120) { it.task?.isBusy == false }
                assertEquals("with no verdict, the person is asked rather than a verdict-less text passed on", "waiting", ended.task?.state)
                assertTrue("a round with both the work and the review: ${ended.task?.rounds}", ended.task!!.rounds.first().let { it.p.isNotEmpty() && it.w.isNotEmpty() })
            } finally {
                conn.run(Groups.stop(s, made.id))
                val last = runCatching { Groups.group(conn.run(Groups.get(s, made.id)).stdout) }.getOrNull()
                conn.run(Groups.delete(s, made.id))
                last?.keyed?.map { it.second.session }?.filter { it.isNotEmpty() }?.forEach { conn.run(ChatCommands.delete(s, it)) }
            }
        }
    }
}
