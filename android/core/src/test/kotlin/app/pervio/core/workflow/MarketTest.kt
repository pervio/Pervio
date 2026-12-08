package app.pervio.core.workflow

import app.pervio.core.sessions.AgentBackend
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The market's rules: what a workflow may do, which shelf it is on, whose a subscription is, and what a pasted workflow must be to be taken. */
class MarketTest {
    private fun item(id: String, name: String, vararg steps: WorkflowStep, time: String? = null) = MarketItem(id, name.ifEmpty { id }, spec = WorkflowSpec(name, steps = steps.toList()), suggestedTime = time)
    private fun step(id: String = "a", backend: AgentBackend = AgentBackend.Claude) = WorkflowStep(id, backend, prompt = "p")
    private fun schedule(name: String) = WorkflowSchedule("s-$name", name, "06:30")

    @Test fun whatAWorkflowMayDoIsSaidFromHowItsStepsReallyRun() {
        // A Claude step that names no permission asks before each edit: unwatched it changes nothing, and nothing is warned of.
        assertTrue(item("x", "n", step()).isReadOnly)
        // A Codex step that names no sandbox can write the folder.
        assertEquals(listOf("Some steps can edit files and run commands in the working directory."), item("x", "n", step(backend = AgentBackend.Codex)).warnings)
        assertTrue(item("x", "n", step(backend = AgentBackend.Codex).copy(sandbox = "read-only")).isReadOnly)
        val all = item("x", "n",
            step("a").copy(perm = "bypassPermissions", verify = "make test", allowNetwork = true, allowDispatch = true),
            step("b", AgentBackend.Codex).copy(sandbox = "danger-full-access", fanout = WorkflowFanout("{{a.output}}")),
            step("c").copy(command = "git push")).warnings
        assertEquals(listOf(
            "A step runs Claude in Bypass (yolo) mode — it can run anything without asking.",
            "A step runs Codex with full access (no sandbox).",
            "A step has a verify command that runs in your server's shell — read it before running.",
            "A step runs a shell command on your server (no agent) — read it before running.",
            "A step reaches the internet (WebFetch) to fetch a URL / API.",
            "A step fans out — one child agent turn per list item, so cost scales with the list.",
            "A step may spawn helper agents (pervio-dispatch) — extra agent turns, budget-capped.",
            "Some steps can edit files and run commands in the working directory."), all)
        // A step with no limits at all: nothing unlocks until every step has been read.
        assertTrue(item("x", "n", step().copy(perm = "bypassPermissions")).needsAcknowledgement)
        assertTrue(item("x", "n", step(backend = AgentBackend.Codex).copy(sandbox = "danger-full-access")).needsAcknowledgement)
        assertFalse(item("x", "n", step().copy(perm = "acceptEdits")).needsAcknowledgement)
        assertEquals(listOf(AgentBackend.Claude, AgentBackend.Codex), item("x", "n", step("a"), step("b", AgentBackend.Codex), step("c")).backends)
        val ios = File("../../ios/Sources/Models/WorkflowMarket.swift").readText()
        for (w in all) assertTrue("the iOS app says: $w", ios.contains("w.append(\"$w\")"))
    }

    @Test fun aWorkflowThatKeepsDatedIssuesIsAPublication_whateverTimeItNames() {
        assertFalse(item("x", "n", step()).isPublication)
        assertTrue(item("x", "n", step().copy(publishEnabled = true)).isPublication)
        assertTrue(MarketItem("x", "t", spec = WorkflowSpec("n", steps = listOf(step()), display = WorkflowDisplay(archiveDir = "~/a"))).isPublication)
        // The time it is subscribed at is its own when it names one, the shared default when it does not.
        assertEquals("06:30", item("x", "n", step()).subscribeTime); assertEquals("12:30", item("x", "n", step(), time = "12:30").subscribeTime)
        // A template of the person's own is judged the same way — and a playbook, or a file that did not parse, never is one.
        val spec = WorkflowSpec("晨报", steps = listOf(step().copy(publishEnabled = true)))
        assertTrue(ServerTemplate("a.json", "晨报", ok = true, spec = spec).isPublication)
        assertFalse(ServerTemplate("a.json", "晨报", ok = false, spec = spec).isPublication)
        assertFalse(ServerTemplate("a.json", "晨报", ok = true, spec = spec, kind = "playbook").isPublication)
        // As a market row it is known by its FILE: two templates may be called the same.
        ServerTemplate("papers-a.json", "论文晨报", ok = true, spec = spec, summary = "daily", suggestedTime = "12:30").marketItem!!.let {
            assertEquals("tpl-papers-a.json", it.id); assertEquals("论文晨报", it.title); assertEquals("me", it.author); assertEquals("12:30", it.subscribeTime)
        }
        assertEquals("a file with no name of its own is called by its file", "x.json", ServerTemplate("x.json", "", ok = true, spec = spec).marketItem!!.title)
        assertNull(ServerTemplate("p.json", "p", ok = true, kind = "playbook", body = "…").marketItem)
        assertNull(ServerTemplate("bad.json", "bad", ok = false, error = "not JSON").marketItem)
    }

    @Test fun aSubscriptionIsOnlySaidToBeThisRowsWhenItCanBe() {
        val pub = step().copy(publishEnabled = true)
        val a = item("tpl-a.json", "论文晨报", pub)
        val b = item("tpl-b.json", "论文晨报", pub)
        val other = item("tpl-c.json", "GitHub 日报", pub)
        val nameless = item("tpl-d.json", "", pub)
        // Nothing runs under the name: not subscribed.
        assertEquals(SubscriptionState.None, Market.subscriptionState(a, emptyList(), listOf(a, other)))
        // A schedule of that name, and this is the only row that could own it.
        assertEquals(SubscriptionState.Subscribed, Market.subscriptionState(a, listOf(schedule("论文晨报")), listOf(a, other)))
        // Two rows of the same name: the schedule cannot be said to be either's.
        assertEquals(SubscriptionState.NameTaken(2), Market.subscriptionState(a, listOf(schedule("论文晨报")), listOf(a, b, other)))
        assertEquals(SubscriptionState.NameTaken(2), Market.subscriptionState(b, listOf(schedule("论文晨报")), listOf(a, b, other)))
        // …unless it was made from this page a moment ago: that needs no working out.
        assertEquals(SubscriptionState.Subscribed, Market.subscriptionState(a, listOf(schedule("论文晨报")), listOf(a, b), made = setOf("tpl-a.json")))
        // A row with no name would be scheduled under the name every nameless workflow gets: a match there proves nothing about this one.
        assertEquals("Scheduled workflow", nameless.scheduleName)
        assertEquals(SubscriptionState.UnnamedBucket, Market.subscriptionState(nameless, listOf(schedule("Scheduled workflow")), listOf(nameless)))
        assertEquals(SubscriptionState.None, Market.subscriptionState(nameless, emptyList(), listOf(nameless)))
        // A row that does not publish is no rival for the name.
        assertEquals(SubscriptionState.Subscribed, Market.subscriptionState(a, listOf(schedule("论文晨报")), listOf(a, item("tpl-e.json", "论文晨报", step()))))
        // What a subscription is made from: the person's own folder for a template's "~", and a name where the spec had none.
        assertEquals("~/app", Market.specFor(a, "~/app").dir)
        assertEquals("/srv/x", Market.specFor(a.copy(spec = a.spec.copy(dir = "/srv/x")), "~/app").dir)
        assertEquals("Scheduled workflow", Market.specFor(nameless, "~").name)
        // An agent the computer does not have: the first one missing, or nothing when nothing is known.
        val two = item("x", "n", step("a"), step("b", AgentBackend.Codex))
        assertEquals(AgentBackend.Codex, Market.missingAgent(two) { it == AgentBackend.Claude })
        assertNull(Market.missingAgent(two) { true }); assertNull(Market.missingAgent(two, null))
    }

    @Test fun theShelvesAndWhatARowsKeySays() {
        val pub = step().copy(publishEnabled = true)
        val digest = ServerTemplate("paper-digest.json", "论文晨报", ok = true, steps = 1, spec = WorkflowSpec("论文晨报", steps = listOf(pub)), suggestedTime = "12:30")
        val audit = ServerTemplate("deep-audit.json", "Deep code audit", ok = true, steps = 1, spec = WorkflowSpec("audit", steps = listOf(step())))
        val broken = ServerTemplate("broken.json", "broken", ok = false, error = "not JSON")
        val playbook = ServerTemplate("ctx.json", "取背景", ok = true, kind = "playbook", body = "读记忆…")
        val empty = ServerTemplate("empty.json", "空", ok = true, kind = "playbook", body = "")
        val all = listOf(audit, digest, broken, playbook, empty)
        // A row is on the first shelf exactly when it wears the chip; everything else — a broken file too — stays in sight on the second.
        assertEquals(listOf(digest), Market.publications(all)); assertEquals(listOf(audit, broken, playbook, empty), Market.capabilities(all))
        assertEquals(listOf("tpl-paper-digest.json"), Market.subscribable(all).map { it.id })
        assertEquals(listOf(false, false, true, false, true), all.map(Market::isBroken))
        // What stands in the way of a subscription, when something does.
        val item = digest.marketItem!!
        assertNull(Market.block(SubscriptionState.None, item, null)); assertNull(Market.block(SubscriptionState.Subscribed, item) { true })
        assertEquals(SubscribeBlock.NameConflict, Market.block(SubscriptionState.NameTaken(2), item) { true })
        assertEquals(SubscribeBlock.NameFirst, Market.block(SubscriptionState.UnnamedBucket, item) { true })
        assertEquals(SubscribeBlock.AgentMissing(AgentBackend.Claude), Market.block(SubscriptionState.None, item) { false })
        // How a step is said to run: by what it would really run under.
        assertEquals(listOf("shell", "workspace-write", "read-only", "default", "plan"), listOf(step().copy(command = "ls"), step(backend = AgentBackend.Codex),
            step(backend = AgentBackend.Codex).copy(sandbox = "read-only"), step(), step().copy(perm = "plan")).map(Market::modeLabel))
        // What a spec says about how its report is shown.
        assertTrue(Market.presentation(audit.spec!!).isEmpty)
        val shown = WorkflowSpec("论文晨报", steps = listOf(pub), display = WorkflowDisplay(collapseSections = listOf("细读", "速览")),
            actions = listOf(WorkflowAction("x", listOf("a"), "y {1}")))
        assertEquals(Presentation(PublicationTarget.archiveDir("论文晨报", null), listOf("细读", "速览"), 1), Market.presentation(shown))
    }

    @Test fun anInstalledItemLandsInAFileOfItsOwn_asTheWrapperTheLibraryKnows() {
        // Named from the item's id: two Chinese-named workflows must not land on the one file a name of no ASCII letters gives.
        val a = MarketItem("shared-1a2b3c4d", "论文晨报", summary = "每天一期", spec = WorkflowSpec("论文晨报", "~", listOf(step())))
        val b = MarketItem("shared-9z8y7x6w", "热点日报", spec = WorkflowSpec("热点日报", "~", listOf(step())))
        assertEquals("shared-1a2b3c4d.json", a.templateFile); assertEquals("shared-9z8y7x6w.json", b.templateFile)
        assertEquals("workflow", Workflows.templateSlug(a.spec.name))
        // The file is what `templates list` reads back as this workflow.
        val o = app.pervio.core.parseJsonOrNull(a.templateJson) as kotlinx.serialization.json.JsonObject
        assertEquals(listOf("name", "spec", "summary"), o.keys.toList())
        assertEquals("每天一期", (o["summary"] as kotlinx.serialization.json.JsonPrimitive).content)
        assertEquals(a.spec, WorkflowSpec.from(o["spec"] as kotlinx.serialization.json.JsonObject))
        // Its shape, drawn: what each step waits for, and whose output its words take in.
        val two = MarketItem("x", "t", spec = WorkflowSpec("n", steps = listOf(step("a"), step("b").copy(prompt = "from {{a.output}}", dependsOn = listOf("a")))))
        assertEquals(listOf("a"), two.graphNodes[1].dependsOn); assertEquals(listOf("a"), two.graphNodes[1].inputs); assertEquals("", two.graphNodes[0].status)
        // A shell step is drawn as one, and a step fanned out over another's list takes that list in.
        val shaped = MarketItem("x", "t", spec = WorkflowSpec("n", steps = listOf(step("list").copy(command = "ls"), step("each").copy(prompt = "read {{item}}", dependsOn = listOf("list"), fanout = WorkflowFanout("{{list.output}}")))))
        assertTrue(shaped.graphNodes[0].isCommand); assertFalse(shaped.graphNodes[1].isCommand); assertEquals(listOf("list"), shaped.graphNodes[1].inputs)
    }

    @Test fun aPastedWorkflowIsTakenAsAnItem_orRefusedInWords() {
        fun ok(text: String) = (MarketItem.import(text) { "shared-test" } as MarketItem.Imported.Ok).item
        fun refused(text: String) = (MarketItem.import(text) as MarketItem.Imported.Refused).why
        // A whole item, as another phone copied it.
        val exported = WorkflowShare.exportJson(WorkflowSpec("nightly", "/Users/me/code", listOf(step("a"), step("b").copy(dependsOn = listOf("a"), dir = "/Users/me/secret"))), id = "shared-abc")
        ok(exported).let {
            assertEquals("shared-abc", it.id); assertEquals("nightly", it.title); assertEquals("me", it.author)
            assertEquals("what left the other phone named none of its folders", "~", it.spec.dir); assertNull(it.spec.steps[1].dir)
            assertEquals(listOf("a"), it.spec.steps[1].dependsOn)
        }
        // A bare spec: given a title and marked as brought in.
        ok("""{"name": "", "steps": [{"id": "only", "prompt": "p"}]}""").let {
            assertEquals("shared-test", it.id); assertEquals("Shared workflow", it.title); assertEquals("imported", it.author); assertEquals(listOf("imported"), it.tags)
        }
        assertEquals("an item that names no author is marked as brought in", "imported", ok("""{"id": "x", "title": "t", "spec": {"steps": [{"id": "a"}]}}""").author)
        // What is not a workflow, or would be nonsense as one.
        val unreadable = "Couldn't read a workflow from that JSON — expected a market item or a spec with steps."
        for (junk in listOf("", "hello", "[1,2]", "{}", """{"spec": {"steps": []}}""", """{"steps": []}""", """{"name": "x"}""")) assertEquals(junk, unreadable, refused(junk))
        assertEquals("Duplicate step ids.", refused("""{"steps": [{"id": "a"}, {"id": "a"}]}"""))
        assertEquals("A step id contains invalid characters.", refused("""{"steps": [{"id": "my step"}]}"""))
        assertEquals("“item” is a reserved step id.", refused("""{"steps": [{"id": "item"}]}"""))
        assertEquals("A step depends on an id that doesn't exist.", refused("""{"steps": [{"id": "a", "dependsOn": ["ghost"]}]}"""))
        val ios = File("../../ios/Sources/Models/WorkflowMarket.swift").readText()
        for (line in listOf(unreadable, "Duplicate step ids.", "A step id contains invalid characters.", "“item” is a reserved step id.", "A step depends on an id that doesn't exist."))
            assertTrue("the iOS app says: $line", ios.contains("fail(\"$line\")"))
        // A whole item survives being written out and read back.
        val round = MarketItem("id-1", "t", "me", "s", listOf("x"), WorkflowSpec("n", steps = listOf(step())), "07:30", "daily", 3)
        assertEquals(round, ok(round.toJson().toString()))
    }
}
