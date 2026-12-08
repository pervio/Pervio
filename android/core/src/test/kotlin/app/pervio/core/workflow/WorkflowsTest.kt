package app.pervio.core.workflow

import app.pervio.core.chat.TurnSettings
import app.pervio.core.sessions.AgentBackend
import app.pervio.core.ssh.Sandbox
import app.pervio.core.ssh.Ssh
import app.pervio.core.ssh.lines
import app.pervio.core.ssh.run
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume
import org.junit.Test
import java.io.File
import java.util.Base64
import java.util.UUID

/**
 * Workflows as the computer keeps them: how each record is read (from the
 * outputs the iOS tests are held to), what is sent for each thing the pages
 * do (held to the iOS app's own lines), and — in the sandbox — a workflow
 * started, followed to its end, read back and deleted; a template saved,
 * listed and removed; a schedule made, moved, paused, fired and removed.
 */
class WorkflowsTest {
    private val s = TurnSettings(launcherDir = "~/.pervio/bin", deviceId = "phone-1", origin = "entry-1")
    private fun fixture(name: String) = File("../../ios/Tests/Fixtures/$name").readText()
    private fun decoded(b64: String) = String(Base64.getDecoder().decode(b64))

    // ---- reading

    @Test fun theLibraryIsReadAsTheComputerListsIt() {
        val templates = Workflows.templates(fixture("templates.json"))
        assertEquals(4, templates.size)
        val brief = templates.first { it.file == "daily-brief.json" }
        assertTrue(brief.ok); assertEquals("每日晨报", brief.name); assertEquals(2, brief.steps)
        val spec = brief.spec!!
        assertEquals(listOf("fetch", "write"), spec.steps.map { it.id })
        assertEquals("pervio-arxiv-fetch --since 1d", spec.steps[0].command)
        assertTrue(spec.steps[0].isCommand)
        assertEquals(listOf("原始数据"), spec.display?.collapseSections)
        assertEquals("pervio-arxiv-fetch --id {1} --mode {choice}", spec.actions?.single()?.run)
        assertEquals("a workflow that keeps dated issues is a publication", "~/.pervio/archives/daily-brief", spec.publicationNotice?.archiveDir)
        // A file that did not parse is listed with why, and opens nothing.
        templates.filter { !it.ok }.forEach { assertNull(it.spec); assertTrue("${it.file} says why", !it.error.isNullOrEmpty()) }
        // A playbook is a text to load into a conversation, never a workflow to start.
        templates.filter { it.isPlaybook }.forEach { assertTrue(it.isUsablePlaybook == (it.ok && !it.body.isNullOrEmpty())) }
    }

    @Test fun publicationsAndSchedulesAreReadAsTheComputerListsThem() {
        val archives = Workflows.archives(fixture("archives.json"))
        assertEquals(2, archives.size)
        val brief = archives.first { it.name == "每日晨报" }
        assertEquals("~/.pervio/archives/daily-brief", brief.dir)
        assertEquals(listOf("2026-08-01.md", "2026-07-31.md"), brief.files.map { it.file })
        assertEquals("5ced0000a11e", brief.scheduleId); assertEquals(true, brief.scheduleEnabled); assertEquals("done", brief.lastStatus)
        assertEquals(listOf("精读", "存档"), brief.actions?.single()?.menu)

        val schedule = Workflows.schedules(fixture("schedules.json")).single()
        assertEquals("5ced0000a11e", schedule.id); assertEquals("06:30", schedule.time); assertTrue(schedule.enabled)
        assertEquals(7, schedule.keepRuns); assertEquals(1785652200L, schedule.nextDue); assertEquals("wf0000000001", schedule.lastWfId)
        assertEquals("done", schedule.lastStatus); assertEquals("+0000", schedule.tz)
    }

    @Test fun aLedgerLineIsRead_andALineThatIsNotOneIsPassedOver() {
        val line = """{"wfId": "wf1", "name": "build", "dir": "/w", "status": "running", "startedAt": 1795000000, "steps": [
            {"id": "plan", "backend": "claude", "status": "done", "output": "three parts", "error": "", "bytes": 11, "dependsOn": [], "inputs": []},
            {"id": "each", "backend": "codex", "status": "running", "output": "", "error": "", "bytes": 0, "dependsOn": ["plan"], "inputs": ["plan"], "fanoutOk": 2, "fanoutFail": 1, "fanoutTotal": 5},
            {"id": "check", "backend": "claude", "status": "pending", "command": true, "dependsOn": ["each"]}, "not a step"],
            "git": {"branch": "pervio/wf1", "merged": false, "note": "left on its branch: your tree had changes"}, "somethingNew": [1]}"""
        val ledger = Workflows.ledger(line)!!
        assertTrue(ledger.isRunning && !ledger.isOver)
        assertEquals(listOf("plan", "each", "check"), ledger.steps.map { it.id })
        assertTrue(ledger.steps[0].isDone)
        ledger.steps[1].let { assertTrue(it.isRunning && it.isFanout); assertEquals(AgentBackend.Codex, it.backend); assertEquals(listOf("plan"), it.inputs); assertEquals(5, it.fanoutTotal) }
        assertTrue(ledger.steps[2].isCommand)
        assertEquals("pervio/wf1", ledger.git?.branch); assertEquals(false, ledger.git?.merged)
        // A heartbeat, half a line, another shape: not a ledger, and never a blank one.
        for (junk in listOf("", "   ", "{", """{"hb": 1}""", """{"wfId": ""}""", "[1]", "pervio-orchestrate: no such workflow")) assertNull(junk, Workflows.ledger(junk))
    }

    // ---- a spec survives being opened and saved

    @Test fun aSpecIsWrittenBackAsItWasRead_withWhatThisAppHasNoFieldFor() {
        val text = """{"name":"digest","dir":"~/w","setup":"make deps","futureKey":{"a":1},"steps":[
            {"id":"fetch","backend":"claude","prompt":"","dependsOn":[],"command":"fetch --since 1d","stdin":"{{x.output}}","retry":2,"optional":true,"timeoutSec":90},
            {"id":"each","backend":"codex","prompt":"read {{item}}","dependsOn":["fetch"],"sandbox":"read-only","model":"gpt-6.1-sol","effort":"high",
             "fanout":{"over":"{{fetch.output}}","split":"lines","as":"paper","max":20,"maxParallel":3,"minSuccessRate":0.5,"timeoutSec":300,"tolerateAllFail":true}},
            {"id":"write","backend":"claude","prompt":"write it up","dependsOn":["each"],"perm":"acceptEdits","verify":"test -s out.md","allowNetwork":true,"allowDispatch":false,
             "dir":"~/.pervio/papers","publish":true,"outputSchema":{"type":"object","required":["title"]}},
            {"id":"copy","backend":"claude","prompt":"p","dependsOn":[],"publish":"~/Desktop/out"},
            {"id":"quiet","backend":"cursor","prompt":"p","dependsOn":[],"publish":false}],
            "display":{"collapseSections":["Raw"],"archiveDir":"~/a"},"actions":[{"match":"#(\\d+)","menu":["open"],"run":"gh issue view {1}"}]}"""
        val spec = Workflows.specOf(text)!!
        assertEquals(listOf("fetch", "each", "write", "copy", "quiet"), spec.steps.map { it.id })
        spec.steps[1].fanout!!.let { assertEquals("paper", it.asVar); assertEquals(0.5, it.minSuccessRate!!, 0.0); assertEquals(true, it.tolerateAllFail) }
        spec.steps[2].let { assertTrue(it.publishEnabled); assertNull("the computer's own shelf", it.publishDir); assertEquals(true, it.allowNetwork); assertEquals(false, it.allowDispatch) }
        spec.steps[3].let { assertTrue(it.publishEnabled); assertEquals("~/Desktop/out", it.publishDir) }
        assertFalse(spec.steps[4].publishEnabled); assertEquals(AgentBackend.Cursor, spec.steps[4].backend)
        assertEquals(true, spec.steps[0].isOptional); assertEquals(2, spec.steps[0].retry)

        // Written back, every key that came in goes out — the ones this app shows and the ones it has never heard of.
        val before = Json.parseToJsonElement(text).jsonObject
        val after = spec.toJson()
        assertEquals(before.keys, after.keys)
        assertEquals(before["setup"], after["setup"]); assertEquals(before["futureKey"], after["futureKey"])
        assertEquals(before["display"], after["display"]); assertEquals(before["actions"], after["actions"])
        val stepsBefore = (before["steps"] as kotlinx.serialization.json.JsonArray).map { it.jsonObject }
        val stepsAfter = (after["steps"] as kotlinx.serialization.json.JsonArray).map { it.jsonObject }
        for ((b, a) in stepsBefore.zip(stepsAfter)) {
            // `publish: false` says what leaving the key out says, and is left out — as the iOS app writes it.
            assertEquals("step ${b["id"]}", JsonObject(b.filterKeys { !(it == "publish" && b[it]?.jsonPrimitive?.content == "false") }), a)
        }
        assertEquals("an unknown step key is kept", "90", stepsAfter[0]["timeoutSec"]!!.jsonPrimitive.content)
        // A step changed in the editor keeps the rest.
        val edited = spec.copy(steps = spec.steps.map { if (it.id == "fetch") it.copy(command = "fetch --since 2d") else it }).toJson()
        assertEquals("90", (edited["steps"] as kotlinx.serialization.json.JsonArray)[0].jsonObject["timeoutSec"]!!.jsonPrimitive.content)
        // What is not a spec is not read as an empty one.
        for (junk in listOf("", "[]", "{}", """{"name": "x"}""", "pervio-orchestrate: no such workflow")) assertNull(junk, Workflows.specOf(junk))
    }

    @Test fun aNewStepIsWrittenAsTheIosAppWritesIt() {
        val step = WorkflowStep("a", prompt = "say hi")
        assertEquals("""{"id":"a","backend":"claude","prompt":"say hi","dependsOn":[]}""", step.toJson().toString())
        assertEquals("""{"name":"n","dir":"~","steps":[]}""", WorkflowSpec(name = "n").toJson().toString())
        val ios = File("../../ios/Sources/Models/Workflow.swift").readText()
        for (piece in listOf("case isOptional = \"optional\"", "case asVar = \"as\"", "case isCommand = \"command\"", "if let d = publishDir { try c.encode(d, forKey: .publish) }",
            "static let unnamedScheduleName = \"Scheduled workflow\"")) assertTrue("the iOS app has: $piece", ios.contains(piece))
        assertEquals("Scheduled workflow", WorkflowSpec().scheduleName); assertEquals("nightly", WorkflowSpec(name = "nightly").scheduleName)
    }

    // ---- what is sent

    @Test fun theCommandsAreTheIosAppsOwn() {
        val spec = WorkflowSpec(name = "n", steps = listOf(WorkflowStep("a", prompt = "it's \"quoted\"")))
        val start = Workflows.start(s, spec)
        assertTrue(start, start.startsWith("~/.pervio/bin/pervio-orchestrate start --spec-b64 '") && start.endsWith("' --device 'phone-1' --origin 'entry-1'"))
        assertEquals(spec.toJson().toString(), decoded(start.substringAfter("--spec-b64 '").substringBefore("'")))
        assertEquals("~/.pervio/bin/pervio-orchestrate tail --wf 'wf 1'", Workflows.tail(s, "wf 1"))
        assertEquals("~/.pervio/bin/pervio-orchestrate status --wf 'wf1'", Workflows.status(s, "wf1"))
        assertEquals("~/.pervio/bin/pervio-orchestrate list", Workflows.list(s))
        assertEquals("~/.pervio/bin/pervio-orchestrate spec --wf 'wf1'", Workflows.spec(s, "wf1"))
        assertEquals("~/.pervio/bin/pervio-orchestrate delete --wf 'wf1'", Workflows.delete(s, "wf1"))
        assertEquals("~/.pervio/bin/pervio-orchestrate templates list", Workflows.templatesList(s))
        assertEquals("~/.pervio/bin/pervio-orchestrate templates remove --file 'daily-digest.json'", Workflows.templateRemove(s, "daily-digest.json"))
        assertEquals("~/.pervio/bin/pervio-orchestrate archives list", Workflows.archivesList(s))
        assertEquals("~/.pervio/bin/pervio-orchestrate schedule list --device 'phone-1'", Workflows.scheduleList(s))
        assertEquals("~/.pervio/bin/pervio-orchestrate schedule enable --id 'x'", Workflows.scheduleEnable(s, "x", true))
        assertEquals("~/.pervio/bin/pervio-orchestrate schedule disable --id 'x'", Workflows.scheduleEnable(s, "x", false))
        assertEquals("~/.pervio/bin/pervio-orchestrate schedule remove --id 'x'", Workflows.scheduleRemove(s, "x"))
        assertEquals("~/.pervio/bin/pervio-orchestrate schedule fire --id 'x'", Workflows.scheduleFire(s, "x"))
        val update = Workflows.scheduleUpdateTime(s, "x", "07:45")
        assertEquals("""{"id":"x","time":"07:45"}""", decoded(update.substringAfter("--b64 '").substringBefore("'")))
        val add = Workflows.scheduleAdd(s, spec, "n", "06:30")
        assertTrue(add.startsWith("~/.pervio/bin/pervio-orchestrate schedule add --b64 '"))
        Json.parseToJsonElement(decoded(add.substringAfter("--b64 '").substringBefore("'"))).jsonObject.let { p ->
            assertEquals(setOf("name", "time", "keepRuns", "spec", "device", "origin"), p.keys)
            assertEquals("7", p["keepRuns"]!!.jsonPrimitive.content); assertEquals("phone-1", p["device"]!!.jsonPrimitive.content); assertEquals(spec.toJson(), p["spec"])
        }
        assertEquals("cat \"\$HOME\"'/.pervio/archives/daily'/'2026-08-01.md'", Workflows.archiveRead("~/.pervio/archives/daily", "2026-08-01.md"))
        assertEquals("head -c 600 '/srv/a b'/'2026-08-01.md'", Workflows.archiveRead("/srv/a b", "2026-08-01.md", 600))
        assertEquals("~/.pervio/bin/pervio-view --dir \"\$HOME\"'/a' --file '2026-08-01.md' --idle 600 --detach --open", Workflows.desktopView(s, "~/a", "2026-08-01.md"))
        assertTrue(Workflows.desktopView(s, "~/a", "x.md", 5).contains("--idle 60 ")); assertTrue(Workflows.desktopView(s, "~/a", "x.md", 99999).contains("--idle 3600 "))
        assertEquals("{ pervio-feedback --id '2611.01234' ; } 2>&1; printf '\\n__PERVIO_RC=%d' \$?", Workflows.adhoc("pervio-feedback --id '2611.01234'"))

        val ios = File("../../ios/Sources/Services/SSHService.swift").readText()
        for (piece in listOf("start --spec-b64 \\(shq(b64))\"", "\" --device \\(shq(PushTokenStore.currentDeviceId)) --origin \\(shq(profile.id.uuidString))\"",
            "tail --wf \\(self.shq(wfId))", "status --wf \\(shq(wfId))", "orchestrateLauncher) list\"", "spec --wf \\(shq(wfId))", "delete --wf \\(shq(wfId))",
            "templates list\"", "templates remove --file \\(shq(file))", "\"mkdir -p ~/.pervio/templates && printf '%s' \\(b64) | base64 -d\"", "\" > ~/.pervio/templates/\\(shq(name))\"",
            "archives list\"", "limitBytes.map { \"head -c \\(\$0) \\(path)\" } ?? \"cat \\(path)\"", "\" --file \\(shq(file)) --idle \\(max(60, min(idleSeconds, 3600))) --detach --open\"",
            "schedule add --b64 \\(shq(b64))", "schedule list --device \\(shq(PushTokenStore.currentDeviceId))", "schedule \\(verb) --id \\(shq(id))", "schedule remove --id \\(shq(id))",
            "schedule update --b64 \\(shq(payload.base64EncodedString()))", "schedule fire --id \\(shq(id))", "r.url.hasPrefix(\"http://127.0.0.1:\")"))
            assertTrue("the iOS app sends: $piece", ios.contains(piece))
        assertTrue(File("../../ios/Sources/Services/WorkflowStore.swift").readText().contains("""let wrapped = "{ " + command + " ; } 2>&1; printf '\\n__PERVIO_RC=%d' $?""""))
    }

    @Test fun whatCouldCarryACommandInIsNeverSent() {
        // A file name is only ever a bare, dated name; a time is only ever a time.
        for (bad in listOf("../x.md", "a b.md", "x.md; rm -rf ~", "-rf.md ", "x.txt", "", "a/b.md")) {
            try { Workflows.archiveRead("~/a", bad); fail("read \"$bad\"") } catch (_: IllegalArgumentException) {}
            try { Workflows.desktopView(s, "~/a", bad); fail("viewed \"$bad\"") } catch (_: IllegalArgumentException) {}
        }
        for (bad in listOf("../x.json", "x.json; id", ".hidden.json", "x", "a/b.json", "")) try { Workflows.templateRemove(s, bad); fail("removed \"$bad\"") } catch (_: IllegalArgumentException) {}
        for (bad in listOf("7:45", "25:00x", "07:60", "0745", "07:45; id", "")) try { Workflows.scheduleUpdateTime(s, "x", bad); fail("set \"$bad\"") } catch (_: IllegalArgumentException) {}
        assertTrue(Workflows.isTime("06:30") && Workflows.isTime("23:59"))
        // The address to open on the computer is only ever one on its own loopback.
        assertEquals("http://127.0.0.1:8431/2026-08-01", Workflows.desktopViewUrl("""{"url": "http://127.0.0.1:8431/2026-08-01", "pid": 9}"""))
        for (bad in listOf("""{"url": "http://evil.example/x"}""", """{"url": "https://127.0.0.1:1/"}""", "{}", "no")) assertNull(bad, Workflows.desktopViewUrl(bad))
    }

    @Test fun aTemplatesFileIsNamedAsTheIosAppNamesIt() {
        assertEquals("daily-digest.json", Workflows.templateFilename("Daily Digest"))
        assertEquals("daily-digest.json", Workflows.templateFilename("  Daily Digest  "))
        // Where making the name plain lost characters, six hex digits of the whole name keep two names apart.
        // (The digits were worked out on their own, by the iOS app's rule: FNV-1a over the name's UTF-8.)
        assertEquals("github-da3de4.json", Workflows.templateFilename("GitHub 热点日报"))
        assertEquals("github-3096b7.json", Workflows.templateFilename("GitHub 周报"))
        assertEquals("workflow-fa6aa2.json", Workflows.templateFilename("论文晨报"))
        assertEquals("workflow-9beace.json", Workflows.templateFilename("会议放榜速览"))
        assertEquals("an empty name still gets a file of its own", "workflow-222325.json", Workflows.templateFilename(""))
        assertEquals("a--b c!!".let { "a-b-c" }, Workflows.templateSlug("a--b c!!"))
        // A clean name is saved as it is; anything else is made clean first.
        assertTrue(Workflows.templateSave("my-flow.json", "{}").endsWith("> ~/.pervio/templates/'my-flow.json'"))
        assertTrue(Workflows.templateSave("论文晨报.json", "{}").endsWith("> ~/.pervio/templates/'workflow-fa6aa2.json'"))
        assertTrue(Workflows.templateSave("../../.ssh/authorized_keys", "{}").endsWith("> ~/.pervio/templates/'ssh-authorized-keys.json'"))
    }

    @Test fun aPublicationsFolderIsNamedAsTheComputerNamesIt() {
        assertEquals("论文晨报", PublicationTarget.slug("论文晨报"))
        assertEquals("github-热点日报", PublicationTarget.slug("GitHub 热点日报"))
        assertEquals("a-b", PublicationTarget.slug("  A -- b!! "))
        assertEquals("workflow", PublicationTarget.slug("—— !!"))
        assertEquals("~/.pervio/archives/论文晨报", PublicationTarget.archiveDir("论文晨报", null))
        assertEquals("~/Desktop/out", PublicationTarget.archiveDir("论文晨报", " ~/Desktop/out "))
        // Which step prints it, and where — or nothing at all, never a guess.
        assertNull(WorkflowSpec(name = "x", steps = listOf(WorkflowStep("a"))).publicationNotice)
        assertEquals(PublicationNotice("b", "~/.pervio/archives/x", false),
            WorkflowSpec(name = "x", steps = listOf(WorkflowStep("a"), WorkflowStep("b", publishEnabled = true))).publicationNotice)
        assertEquals(PublicationNotice("b", "/srv/out", true), WorkflowSpec(name = "x", steps = listOf(WorkflowStep("b", publishEnabled = true, publishDir = "/srv/out"))).publicationNotice)
        assertEquals(PublicationNotice("", "~/old", true), WorkflowSpec(name = "x", display = WorkflowDisplay(archiveDir = "~/old")).publicationNotice)
        // Held to the computer's own rule, with its own script.
        val asked = listOf("论文晨报", "GitHub 热点日报", "  A -- b!! ", "—— !!", "Ⅷ ½ ² x", "𠀀𠀁 rare", "İstanbul")
        val script = "import re,sys,json\nout=[]\nfor name in json.loads(sys.argv[1]):\n    n=name.lower()\n    s=re.sub(r'-{2,}','-',''.join(c if c.isalnum() else '-' for c in n)).strip('-')\n    out.append(s or 'workflow')\nprint(json.dumps(out))"
        val p = ProcessBuilder("python3", "-c", script, kotlinx.serialization.json.JsonArray(asked.map { kotlinx.serialization.json.JsonPrimitive(it) }).toString()).start()
        val theirs = (Json.parseToJsonElement(p.inputStream.readBytes().decodeToString()) as kotlinx.serialization.json.JsonArray).map { it.jsonPrimitive.content }
        assertEquals(theirs, asked.map(PublicationTarget::slug))
        assertTrue(File("../../server/bin/pervio-orchestrate").readText().contains("\"\".join(c if c.isalnum() else \"-\" for c in name)).strip(\"-\")"))
    }

    @Test fun aPlaybookIsLoadedWithTheFixedOpeningLine() {
        assertEquals("【载入剧本:n】以下是本对话要遵循的剧本,读完直接开始执行第一步,不要复述剧本内容:\n\nb", ServerTemplate.playbookLoadText("n", "b", chinese = true))
        assertTrue(ServerTemplate.playbookLoadText("deep-review", "STEP ONE", chinese = false).let { it.startsWith("[Load playbook: deep-review] ") && it.endsWith("\n\nSTEP ONE") })
        assertNull("a workflow is not a playbook", ServerTemplate(file = "a.json", ok = true, body = "x").playbookLoadText(true))
        assertNull("a playbook with no text loads nothing", ServerTemplate(file = "a.json", ok = true, kind = "playbook", body = "").playbookLoadText(true))
        val ios = File("../../ios/Sources/Models/Workflow.swift").readText()
        assertTrue(ios.contains("return \"【载入剧本:\\(name)】以下是本对话要遵循的剧本,读完直接开始执行第一步,不要复述剧本内容:\\n\\n\" + body"))
        assertTrue(ios.contains("return \"[Load playbook: \\(name)] The following is the playbook this \""))
    }

    @Test fun aLineOfThePersonsOwnComesBackWithHowItEnded() {
        assertEquals("saved\n", Workflows.adhocResult("saved\n\n__PERVIO_RC=0"))
        assertEquals("with no mark, what was printed", "half", Workflows.adhocResult("half"))
        try { Workflows.adhocResult("no such paper\n\n__PERVIO_RC=3"); fail("a failure read as a result") } catch (e: WorkflowRefused) { assertEquals("no such paper (exit 3)", e.message) }
        // Output that happens to hold the mark does not fool it: the last one is the command's own.
        assertEquals("x\n__PERVIO_RC=9 printed by the tool", Workflows.adhocResult("x\n__PERVIO_RC=9 printed by the tool\n__PERVIO_RC=0"))
    }

    // ---- for real

    @Test fun inTheSandboxAWorkflowIsStartedFollowedToItsEndReadBackAndDeleted() = runBlocking {
        val box = Sandbox.require()
        val settings = TurnSettings(launcherDir = box.launcherDir, projectDir = box.projectDir, deviceId = "android-test-phone", origin = "android-test-origin")
        val name = "wf-${UUID.randomUUID().toString().take(6)}"
        // Two shell steps, the second fed the first's output: nothing here costs anything or needs an agent.
        val spec = WorkflowSpec(name = name, dir = box.projectDir, steps = listOf(
            WorkflowStep("a", command = "printf alpha"),
            WorkflowStep("b", command = "cat", stdin = "{{a.output}} beta", dependsOn = listOf("a"))))
        Ssh.connect(box.target).use { conn ->
            val id = Workflows.startedId(conn.run(Workflows.start(settings, spec)).stdout)
            try {
                // The ledger arrives as it changes and the stream ends when the workflow does.
                val seen = withTimeout(90_000) { conn.lines(Workflows.tail(settings, id)).toList() }.mapNotNull(Workflows::ledger)
                assertTrue("at least one ledger came down the stream", seen.isNotEmpty())
                val last = Workflows.ledger(conn.run(Workflows.status(settings, id)).stdout)!!
                assertEquals("done", last.status); assertEquals(name, last.name); assertEquals(id, last.wfId)
                assertEquals(listOf("a" to "done", "b" to "done"), last.steps.map { it.id to it.status })
                assertEquals("alpha", last.steps[0].output.trim()); assertEquals("alpha beta", last.steps[1].output.trim())
                assertTrue("both are shell steps", last.steps.all { it.isCommand })
                assertEquals("the second waits for the first, and takes its output in", listOf("a"), last.steps[1].dependsOn)
                // It is in the list, and the spec it was started from comes back whole.
                val row = Workflows.summaries(conn.run(Workflows.list(settings)).stdout).first { it.wfId == id }
                assertEquals(name to "done", row.name to row.status); assertFalse(row.isScheduled)
                val back = Workflows.specOf(conn.run(Workflows.spec(settings, id)).stdout)!!
                assertEquals(spec.steps.map { it.toJson() }, back.steps.map { it.toJson() }); assertEquals(name, back.name)
            } finally {
                conn.run(Workflows.delete(settings, id))
            }
            assertTrue("deleted", Workflows.summaries(conn.run(Workflows.list(settings)).stdout).none { it.wfId == id })
            // A workflow that is not there: no ledger, and `start` with nothing to run is refused in words.
            assertNull(Workflows.ledger(conn.run(Workflows.status(settings, "nope")).stdout))
            try { Workflows.startedId(conn.run(Workflows.start(settings, WorkflowSpec(name = "empty")) + " 2>&1").stdout); fail("started nothing") } catch (e: WorkflowRefused) { assertTrue(e.message!!.isNotEmpty()) }
        }
    }

    @Test fun inTheSandboxAStepThatFailsIsSaidSo_andWhatDependsOnItIsSkipped() = runBlocking {
        val box = Sandbox.require()
        val settings = TurnSettings(launcherDir = box.launcherDir, projectDir = box.projectDir, deviceId = "android-test-phone", origin = "android-test-origin")
        val spec = WorkflowSpec(name = "fails-${UUID.randomUUID().toString().take(6)}", dir = box.projectDir, steps = listOf(
            WorkflowStep("a", command = "echo no >&2; exit 3"), WorkflowStep("b", command = "echo never", dependsOn = listOf("a"))))
        Ssh.connect(box.target).use { conn ->
            val id = Workflows.startedId(conn.run(Workflows.start(settings, spec)).stdout)
            try {
                withTimeout(90_000) { conn.lines(Workflows.tail(settings, id)).toList() }
                val last = Workflows.ledger(conn.run(Workflows.status(settings, id)).stdout)!!
                assertEquals("failed", last.status); assertTrue(last.isOver)
                assertEquals("failed", last.steps[0].status); assertTrue("why it failed is kept: ${last.steps[0].error}", last.steps[0].error.isNotEmpty())
                assertTrue("what waited for it did not run", last.steps[1].isFailed && last.steps[1].output.isEmpty())
            } finally { conn.run(Workflows.delete(settings, id)) }
        }
    }

    @Test fun inTheSandboxATemplateIsSavedListedAndRemoved() {
        val box = Sandbox.require()
        val settings = TurnSettings(launcherDir = box.launcherDir, projectDir = box.projectDir, deviceId = "android-test-phone", origin = "android-test-origin")
        val name = "安卓模板 ${UUID.randomUUID().toString().take(6)}"
        val file = Workflows.templateFilename(name)
        val spec = WorkflowSpec(name = name, steps = listOf(WorkflowStep("a", command = "echo it's \"here\"; printf '%s' \$HOME")))
        Ssh.connect(box.target).use { conn ->
            try {
                assertEquals(0, conn.run(Workflows.templateSave(file, spec.toJson().toString())).exitStatus)
                val listed = Workflows.templates(conn.run(Workflows.templatesList(settings)).stdout).first { it.file == file }
                assertTrue(listed.ok); assertEquals(name, listed.name); assertEquals(1, listed.steps)
                assertEquals("the text went up untouched by the shell", spec.steps[0].command, listed.spec!!.steps[0].command)
                assertNotNull(Json.parseToJsonElement(conn.run(Workflows.templateRemove(settings, file)).stdout.trim()).jsonObject["removed"])
                assertTrue(Workflows.templates(conn.run(Workflows.templatesList(settings)).stdout).none { it.file == file })
            } finally { conn.run("rm -f ~/.pervio/templates/'$file'") }
        }
    }

    @Test fun inTheSandboxAScheduleIsMadeMovedPausedFiredAndRemoved() = runBlocking {
        val box = Sandbox.require()
        val settings = TurnSettings(launcherDir = box.launcherDir, projectDir = box.projectDir, deviceId = "android-test-phone", origin = "android-test-origin")
        Ssh.connect(box.target).use { conn ->
            // Making a schedule sets the computer's own clock (launchd, cron). Never from a test: this runs only where
            // the computer says it skips that step — as the Android sandbox does (dev/env.sh) — and nowhere else.
            Assume.assumeTrue("this computer would really register the schedule with its clock", conn.run("echo \$PERVIO_SCHED_HOOK").stdout.trim() == "skip")
            val name = "sched-${UUID.randomUUID().toString().take(6)}"
            val spec = WorkflowSpec(name = name, dir = box.projectDir, steps = listOf(WorkflowStep("a", command = "echo fired")))
            fun rows() = Workflows.schedules(conn.run(Workflows.scheduleList(settings)).stdout)
            val id = Workflows.scheduleId(conn.run(Workflows.scheduleAdd(settings, spec, spec.scheduleName, "06:30")).stdout)
            try {
                rows().first { it.id == id }.let { row ->
                    assertEquals(name, row.name); assertEquals("06:30", row.time); assertTrue(row.enabled); assertEquals(7, row.keepRuns)
                    assertTrue("when it is next due: ${row.nextDue}", row.nextDue > System.currentTimeMillis() / 1000)
                    assertTrue("the computer's own offset: ${row.tz}", Regex("^[+-]\\d{4}$").matches(row.tz))
                    assertEquals("nothing fired yet", "", row.lastWfId)
                }
                // A schedule another phone made is not this phone's to see.
                assertTrue(Workflows.schedules(conn.run(Workflows.scheduleList(settings.copy(deviceId = "some-other-phone"))).stdout).none { it.id == id })
                conn.run(Workflows.scheduleUpdateTime(settings, id, "07:45"))
                assertEquals("07:45", rows().first { it.id == id }.time)
                conn.run(Workflows.scheduleEnable(settings, id, false))
                assertFalse(rows().first { it.id == id }.enabled)
                conn.run(Workflows.scheduleEnable(settings, id, true))
                assertTrue(rows().first { it.id == id }.enabled)
                // Fired by hand, once: a run like any other, marked as the schedule's.
                val wf = Workflows.startedId(conn.run(Workflows.scheduleFire(settings, id)).stdout)
                try {
                    withTimeout(90_000) { conn.lines(Workflows.tail(settings, wf)).toList() }
                    val last = Workflows.ledger(conn.run(Workflows.status(settings, wf)).stdout)!!
                    assertEquals("done", last.status); assertEquals("fired", last.steps.single().output.trim())
                    val row = Workflows.summaries(conn.run(Workflows.list(settings)).stdout).first { it.wfId == wf }
                    assertTrue(row.isScheduled); assertEquals(id, row.scheduleId)
                    assertEquals("the schedule remembers its last run", wf, rows().first { it.id == id }.lastWfId)
                } finally { conn.run(Workflows.delete(settings, wf)) }
            } finally {
                conn.run(Workflows.scheduleRemove(settings, id))
            }
            assertTrue("removed", rows().none { it.id == id })
        }
    }
}
