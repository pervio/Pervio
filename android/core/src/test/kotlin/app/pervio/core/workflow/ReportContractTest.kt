package app.pervio.core.workflow

import app.pervio.core.sessions.AgentBackend
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The buttons a report offers must land in the same places on every screen.
 *
 * One spec's `actions` drives three readers: the iOS app, this app, and the
 * computer's own (`server/bin/pervio-view`). The computer's half is frozen in
 * ios/Tests/Fixtures/reports/actions-contract.json — made by rendering the
 * real issues beside it through the real pervio-view — and the iOS app's tests
 * hold its reader to that file. These hold this app's to the same file, on the
 * same issues: how many button groups, which paper each scores, on what kind
 * of block, in what order, offering which words.
 */
class ReportContractTest {
    private val dir = File("../../ios/Tests/Fixtures/reports")
    private val contract = Json.parseToJsonElement(File(dir, "actions-contract.json").readText()).jsonObject
    private val all = listOf("papers-2026-07-18", "papers-2026-08-04", "papers-2026-08-06", "github-2026-08-04", "hostile-injection", "kinds-sampler")
    /** The fold the paper digest's spec really ships. */
    private val realCollapse = listOf("扫过")

    private fun actions(o: JsonObject): List<WorkflowAction> = o["actions"]!!.jsonArray.map { WorkflowAction.from(it.jsonObject) }
    private val shipped = Json.parseToJsonElement(File(dir, "actions.json").readText()).jsonArray.map { WorkflowAction.from(it.jsonObject) }
    private fun strings(a: Any?) = (a as JsonArray).map { it.jsonPrimitive.content }

    private data class Hit(val kind: String, val groups: List<String>, val menu: List<String>)
    private fun hits(markdown: String, actions: List<WorkflowAction>, collapse: List<String> = emptyList()): List<Hit> {
        var blocks = ReportMarkdown.blocks(markdown)
        if (collapse.isNotEmpty()) blocks = ReportMarkdown.collapsed(blocks, collapse) { "Expand $it entries" }
        return ReportMarkdown.actionHits(blocks, CompiledAction.compile(actions)).map { (target, hit) -> Hit(target.kind.wire, hit.groups, hit.action.menu) }
    }

    @Test fun theSpecReadHereIsTheOneTheComputerRenderedWith() {
        assertEquals(actions(contract), shipped)
        assertEquals("https://arxiv\\.org/abs/(\\d{4}\\.\\d{4,5})", shipped.single().match)
        assertEquals(listOf("👍", "👎", "少看", "多看"), shipped.single().menu)
        assertEquals(contract["compiledActionCount"]!!.jsonPrimitive.content.toInt(), CompiledAction.compile(shipped).size)
    }

    /** A spec the computer's reader refuses is refused here too, shape for shape: buttons on one screen and none on the other is the worst there is. */
    @Test fun aBrokenActionIsDroppedExactlyWhereTheComputerDropsIt() {
        val cases = contract["compileCases"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("the shipped spec", "no match", "no menu", "no run", "unparsable regex", "blank-only run", "empty label in menu", "run with an unbalanced quote", "two good, one broken"),
            cases.map { it["label"]!!.jsonPrimitive.content })
        val computer = cases.map { it["keptCount"]!!.jsonPrimitive.content.toInt() }
        assertEquals(listOf(1, 0, 0, 0, 0, 0, 0, 0, 2), computer)
        assertEquals("this app keeps what the computer keeps", computer, cases.map { CompiledAction.compile(actions(it)).size })
        // The rule is the computer's own, read from its script.
        val view = File("../../server/bin/pervio-view").readText()
        for (piece in listOf("isinstance(pat, str) and pat and isinstance(run, str) and run.strip()", "all(isinstance(x, str) and x for x in menu)", "toks = shlex.split(run)"))
            assertTrue("pervio-view has: $piece", view.contains(piece))
        // What counts as a command line, a little further than the frozen cases.
        for (good in listOf("cmd", "cmd --id {1}", "a 'b c' \"d e\"", "a\\ b", "say \"it's\"", "x 'it'\\''s'")) assertTrue(good, CompiledAction.readsAsACommandLine(good))
        for (bad in listOf("", "   ", "cmd 'oops", "cmd \"oops", "cmd \\", "'")) assertFalse(bad, CompiledAction.readsAsACommandLine(bad))
    }

    @Test fun thisAppAndTheComputersReaderAgreeOnEveryButtonGroup() {
        val reports = contract["reports"]!!.jsonObject
        assertEquals(all.map { "$it.md" }.toSet(), reports.keys)
        val counts = ArrayList<Int>()
        for (name in all) {
            val markdown = File(dir, "$name.md").readText()
            val theirs = reports["$name.md"]!!.jsonObject
            val groups = theirs["buttonGroups"]!!.jsonArray.map { it.jsonObject }
            val mine = hits(markdown, shipped, realCollapse)
            // How many papers can be scored on this issue.
            assertEquals("$name: button groups", theirs["buttonGroupCount"]!!.jsonPrimitive.content.toInt(), mine.size)
            assertEquals("$name: the contract's own two counts", theirs["buttonGroupCount"], theirs["rawSpanCount"])
            // The same paper, in the same place, in the same order: this is what makes a MOVED button fail, not only a missing one.
            assertEquals("$name: the papers offered, in the page's order", groups.map { strings(it["groups"]) }, mine.map { it.groups })
            assertEquals("$name: the kind of block each hangs off", groups.map { it["kind"]!!.jsonPrimitive.content }, mine.map { it.kind })
            assertEquals("$name: the words each offers", groups.map { strings(it["buttons"]) }, mine.map { it.menu })
            counts += mine.size
        }
        // Not agreement on nothing: a digest with 66 papers, one with a single link, one with 20, an issue with none, the hostile report's 2, one of each kind.
        assertEquals(listOf(66, 1, 20, 0, 2, 5), counts)
        assertEquals(listOf("paragraph", "heading", "quote", "listItem", "paragraph"), hits(File(dir, "kinds-sampler.md").readText(), shipped).map { it.kind })
    }

    /** Folding a section away is a way of showing it and must not cost a paper its buttons. */
    @Test fun foldingASectionChangesNoButton() {
        val synthetic = "## 扫过\n\n- [一](https://arxiv.org/abs/2608.04828) `★3.5`\n- [二](https://arxiv.org/abs/2608.04761) `★3.5`\n- [三](https://arxiv.org/abs/2608.04746) `★3.0`"
        val plain = ReportMarkdown.blocks(synthetic)
        val folded = ReportMarkdown.collapsed(plain, realCollapse) { "展开 $it 篇" }
        assertTrue(plain.none { it is ReportBlock.Details })
        assertEquals("the section is folded behind a line that counts it", "展开 3 篇", (folded.single { it is ReportBlock.Details } as ReportBlock.Details).summary)
        assertEquals(hits(synthetic, shipped), hits(synthetic, shipped, realCollapse))
        assertEquals(3, hits(synthetic, shipped, realCollapse).size)
        for (name in all) File(dir, "$name.md").readText().let { assertEquals("$name: folding changed the buttons", hits(it, shipped), hits(it, shipped, realCollapse)) }
        // A section with no list is left alone; so is one that already folds part of itself; so is one named a little differently.
        assertEquals(ReportMarkdown.blocks("## 扫过\n\nnothing listed"), ReportMarkdown.collapsed(ReportMarkdown.blocks("## 扫过\n\nnothing listed"), realCollapse) { "" })
        val own = ReportMarkdown.blocks("## 扫过\n\n- a\n\n<details>\n<summary>more</summary>\n\n- b\n\n</details>")
        assertEquals(own, ReportMarkdown.collapsed(own, realCollapse) { "" })
        val named = ReportMarkdown.blocks("## 一句话扫过\n\n- a")
        assertEquals(named, ReportMarkdown.collapsed(named, realCollapse) { "" })
    }

    /** The paper named on the button is the paper the command scores, and whatever is put into the command is one quoted word. */
    @Test fun theCommandBuiltForARealPaperNamesThatPaper() {
        val blocks = ReportMarkdown.blocks(File(dir, "papers-2026-08-06.md").readText())
        val hits = ReportMarkdown.actionHits(blocks, CompiledAction.compile(shipped))
        val first = hits.first().second
        assertEquals(listOf("2608.04788"), first.groups)
        assertEquals("~/.pervio/bin/pervio-feedback --id '2608.04788' --verdict '👍'", ActionCommand.build(first.action.run, first.groups, "👍"))
        assertEquals(listOf(listOf("2608.04788"), listOf("2608.04962"), listOf("2608.05080"), listOf("2608.04405")), hits.take(4).map { it.second.groups })
        // Whatever a report's text holds, it reaches the shell as one word and nothing more.
        assertEquals("cmd 'it'\\''s; rm -rf ~' '\$(id)'", ActionCommand.build("cmd {1} {choice}", listOf("it's; rm -rf ~"), "\$(id)"))
        // One pass over the template: what was put in is not read again.
        assertEquals("cmd '{choice}' '{1}'", ActionCommand.build("cmd {1} {choice}", listOf("{choice}"), "{1}"))
        assertEquals("a group the pattern did not have is empty, never the next thing along", "cmd '' 'x'", ActionCommand.build("cmd {3} {choice}", listOf("a"), "x"))
        assertEquals("what is not a placeholder stays as written", "echo {0} {10} {a} {", ActionCommand.build("echo {0} {10} {a} {", emptyList(), "x"))
    }

    /** A report written to break out — an id that is an option, a quote, a command — scores only what its pattern allows, on both screens the same. */
    @Test fun aHostileReportGetsTheSameButtonsHereAsOnTheComputer() {
        val safety = contract["argvSafety"]!!.jsonObject
        val mine = hits(safety["markdown"]!!.jsonPrimitive.content, actions(safety))
        // The pattern is found twice — once in "[--force]" — and here, as on the iOS page, each place it is found gets its menu.
        assertEquals(safety["regexHitCount"]!!.jsonPrimitive.content.toInt(), mine.size)
        assertEquals(safety["regexHitGroups"]!!.jsonArray.map { strings(it) }, mine.map { it.groups })
        // What "--force" becomes when its button is pressed: a quoted word after --id, which no program reads as an option of its own.
        assertEquals("pervio-feedback --id '--force'", ActionCommand.build(actions(safety).single().run, mine[0].groups, "👍"))
    }

    /** A table is one block here and a paragraph on the computer; both offer one menu, for the first paper in it. */
    @Test fun aTableOffersOneMenuForItsFirstPaper() {
        val table = contract["tableCase"]!!.jsonObject
        val markdown = table["markdown"]!!.jsonPrimitive.content
        assertTrue(ReportMarkdown.blocks(markdown).let { it[0] is ReportBlock.Heading && it[1] is ReportBlock.Table && (it[1] as ReportBlock.Table).rows.size == 2 })
        val mine = hits(markdown, actions(contract))
        assertEquals(table["buttonGroupCount"]!!.jsonPrimitive.content.toInt(), mine.size)
        assertEquals(table["buttonGroups"]!!.jsonArray.map { strings(it.jsonObject["groups"]) }, mine.map { it.groups })
        assertEquals(listOf("table"), mine.map { it.kind })
    }

    /**
     * Known, and the iOS app's too: two addresses on lines next to each other
     * are one paragraph on the phones and two blocks on the computer, so the
     * computer offers both papers and the phones the first. No published
     * issue does this yet.
     */
    @Test fun knownDifference_addressesOnAdjacentLinesAreOneMenuOnThePhones() {
        val case = contract["bareURLRunCase"]!!.jsonObject
        assertEquals(2, case["buttonGroupCount"]!!.jsonPrimitive.content.toInt())
        val mine = hits(case["markdown"]!!.jsonPrimitive.content, actions(contract))
        assertEquals("one paragraph, one menu, the first paper", listOf(Hit("paragraph", listOf("2608.04788"), listOf("👍", "👎", "少看", "多看"))), mine)
        // …though both addresses are shown, each as its own key.
        val paragraph = ReportMarkdown.blocks(case["markdown"]!!.jsonPrimitive.content).filterIsInstance<ReportBlock.Paragraph>().single()
        assertEquals(listOf(ReportPiece.Link("https://arxiv.org/abs/2608.04788", "arxiv.org"), ReportPiece.Link("https://arxiv.org/abs/2608.04962", "arxiv.org")), ReportMarkdown.pieces(paragraph.text))
    }

    // ---- the reading itself

    @Test fun aReportIsCutIntoTheBlocksTheIosAppCutsItInto() {
        val blocks = ReportMarkdown.blocks("# Digest\n\nintro line\nsecond line\n\n## Picks\n\n1. one\n2. two\n\n- a\n- b\n* c\n\n> quoted\n> more\n\n---\n\n" +
            "| a | b |\n|---|:-:|\n| 1 | 2 |\n\n![fig](https://arxiv.org/html/2608.1/x1.png)\n\n![not](https://example.com/x.png)\n\n```py\n# not a heading\n- not a list\n```\n\n5) five\n6) six\n\n####### seven hashes\n#nospace")
        assertEquals(listOf(
            ReportBlock.Heading(1, "Digest"), ReportBlock.Paragraph("intro line\nsecond line"), ReportBlock.Heading(2, "Picks"),
            ReportBlock.Items(true, 1, listOf("one", "two")), ReportBlock.Items(false, 1, listOf("a", "b", "c")), ReportBlock.Quote("quoted\nmore"), ReportBlock.Rule,
            ReportBlock.Table(listOf("a", "b"), listOf(listOf("1", "2"))), ReportBlock.Image("fig", "https://arxiv.org/html/2608.1/x1.png"),
            // A picture from anywhere else stays words; what is fenced is code, not read at all.
            ReportBlock.Paragraph("![not](https://example.com/x.png)"),
            ReportBlock.Items(true, 5, listOf("five", "six")), ReportBlock.Paragraph("####### seven hashes\n#nospace")), blocks)
        assertEquals(listOf("Prose", "Code", "Prose"), ReportMarkdown.segments("a\n```sh\nls\n```\nb").map { it::class.simpleName })
        assertEquals(ReportSegment.Code("sh", "ls\necho"), ReportMarkdown.segments("```sh\nls\necho").single())
        assertEquals(listOf(ReportSegment.Prose("a"), ReportSegment.Math("x^2"), ReportSegment.Math("y = 1\nz = 2"), ReportSegment.Prose("\$\$\nnever closed")),
            ReportMarkdown.segments("a\n\$\$ x^2 \$\$\n\\[\ny = 1\nz = 2\n\\]\n\$\$\nnever closed"))
        // A line set in under a list item is its own paragraph, as on the iOS page — and so offers its own button.
        assertEquals(listOf(ReportBlock.Items(false, 1, listOf("title")), ReportBlock.Paragraph("  https://arxiv.org/abs/2608.04788")), ReportMarkdown.blocks("- title\n  https://arxiv.org/abs/2608.04788"))
        // The wide space of Chinese text at a line's ends is taken off like any other.
        assertEquals(listOf(ReportBlock.Heading(2, "标题"), ReportBlock.Items(false, 1, listOf("条目"))), ReportMarkdown.blocks("　## 标题　\n　- 条目"))
        assertEquals("a full-width number is not a list's", listOf(ReportBlock.Paragraph("１. x")), ReportMarkdown.blocks("１. x"))
    }

    @Test fun aFoldIsReadWithItsOneLineSummary_andOneInsideAnotherIsNot() {
        val blocks = ReportMarkdown.blocks("before\n\n<details>\n<summary>Scanned (2)</summary>\n\n- a\n- b\n\n<details>\ninner\n</details>\nafter the inner\n</details>\n\nafter", "详情")
        // The first closing mark closes the fold: one written inside another ends it early, and what follows comes out as words.
        assertEquals(listOf(ReportBlock.Paragraph("before"), blocks[1], ReportBlock.Paragraph("after the inner\n</details>"), ReportBlock.Paragraph("after")), blocks)
        val fold = blocks[1] as ReportBlock.Details
        assertEquals("Scanned (2)", fold.summary)
        assertEquals(listOf(ReportBlock.Items(false, 1, listOf("a", "b")), ReportBlock.Paragraph("<details>\ninner")), fold.blocks)
        // No summary: the app's own word. Never closed: it runs to the end and is still shown.
        val open = ReportMarkdown.blocks("<details>\n\n- only", "详情").single() as ReportBlock.Details
        assertEquals("详情", open.summary); assertEquals(listOf(ReportBlock.Items(false, 1, listOf("only"))), open.blocks)
        // What is folded still offers its buttons.
        assertEquals(1, hits("<details>\n<summary>s</summary>\n\n- [x](https://arxiv.org/abs/2608.04788)\n\n</details>", shipped).size)
    }

    @Test fun aSectionSitsOnACard_andARuleAtItsEdgeIsDropped() {
        val blocks = ReportMarkdown.blocks("intro\n\n---\n\n# Title\n\nlead\n\n## One\n\ntext\n\n---\n\n## Two\n\nmore\n\n---\n\n<details>\n<summary>appendix</summary>\n\n- x\n\n</details>")
        val sections = ReportMarkdown.sections(blocks)
        assertEquals(listOf(false, false, true, true, false), sections.map { it.card })
        assertEquals("the rule under the intro is gone", listOf(ReportBlock.Paragraph("intro")), sections[0].blocks)
        assertEquals(listOf(ReportBlock.Heading(2, "One"), ReportBlock.Paragraph("text")), sections[2].blocks)
        assertTrue("a rule and a fold after a section is the report's appendix, not the section's", sections[4].blocks.single() is ReportBlock.Details)
        assertEquals("a rule inside a section stays", listOf(ReportBlock.Heading(2, "A"), ReportBlock.Paragraph("x"), ReportBlock.Rule, ReportBlock.Paragraph("y")),
            ReportMarkdown.sections(ReportMarkdown.blocks("## A\n\nx\n\n---\n\ny")).single().blocks)
    }

    @Test fun aParagraphsLinesAreToldApart() {
        assertEquals(listOf(ReportPiece.Text("A repository worth a look."), ReportPiece.Link("https://github.com/acme/widget", "acme/widget"),
            ReportPiece.Data("Rust · ⭐9,336 · +2,524 今日"), ReportPiece.Text("And a closing line.\nOn two lines.")),
            ReportMarkdown.pieces("A repository worth a look.\nhttps://github.com/acme/widget\n<!-- item:3 -->\nRust · ⭐9,336 · +2,524 今日\nAnd a closing line.\nOn two lines."))
        assertEquals("example.com", ReportMarkdown.linkLabel("https://www.example.com/a/b"))
        assertEquals("github.com", ReportMarkdown.linkLabel("https://github.com/acme"))
        assertNull("an address with words after it is a sentence", ReportMarkdown.bareUrl("https://example.com see this"))
        assertNull(ReportMarkdown.bareUrl("ftp://example.com/x"))
        // A line of figures is short, cut by " · ", and not a sentence or a link.
        assertTrue(ReportMarkdown.isDataLine("Python · ⭐120 · +8"))
        for (not in listOf("no figures · here", "这是一句话 · 有 3 个。", "see https://x.y · 3", "[a](b) · 3", "x".repeat(60) + " · 12345")) assertFalse(not, ReportMarkdown.isDataLine(not))
        // A paragraph that was only a template's mark shows nothing.
        assertTrue(ReportMarkdown.pieces("<!-- item:1 -->").isEmpty())
    }

    @Test fun whatAFinishedWorkflowOpensOnIsTheStepNobodyTookFrom() {
        fun step(id: String, inputs: List<String> = emptyList(), output: String = "x", command: Boolean = false) =
            WorkflowStepState(id, AgentBackend.Claude, "done", output, inputs = inputs, isCommand = command)
        // fetch → digest → commit: the tidy-up step runs after the digest but takes nothing from it, and must not hide it.
        assertEquals(listOf("digest"), WorkflowResult.terminalSteps(listOf(step("fetch", command = true), step("digest", listOf("fetch")), step("commit", output = "", command = true))).map { it.id })
        // Two reports nobody consumed: both. A silent one is dropped while another has something to show.
        assertEquals(listOf("a", "b"), WorkflowResult.terminalSteps(listOf(step("a"), step("b"))).map { it.id })
        assertEquals(listOf("b"), WorkflowResult.terminalSteps(listOf(step("a", output = "  \n"), step("b"))).map { it.id })
        // Only shell steps: the one nobody took from. Everything consumed in a ring: the last step, never nothing.
        assertEquals(listOf("y"), WorkflowResult.terminalSteps(listOf(step("x", command = true), step("y", listOf("x"), command = true))).map { it.id })
        assertEquals(listOf("q"), WorkflowResult.terminalSteps(listOf(step("p", listOf("q")), step("q", listOf("p")))).map { it.id })
        assertTrue(WorkflowResult.terminalSteps(emptyList()).isEmpty())
        // What is shown for a moment after a button's command: the line it says it wrote, else what it printed.
        assertEquals("2608.04788 👍", ActionCommand.feedbackLine("""{"ok": true, "line": "2608.04788 👍"}""" + "\n"))
        assertEquals("saved", ActionCommand.feedbackLine("  saved \n")); assertEquals("Done", ActionCommand.feedbackLine("  \n")); assertEquals(120, ActionCommand.feedbackLine("x".repeat(500)).length)
    }

    /** The rules here are the iOS app's own lines. */
    @Test fun theReadingIsTheIosAppsOwn() {
        val ios = File("../../ios/Sources/Views/RichMessageText.swift").readText()
        for (piece in listOf("for marker in [\"- \", \"* \", \"+ \"] where s.hasPrefix(marker)", "guard level >= 1, level <= 6, s.count > level,", "if allowDetails, trimmed == \"<details>\"",
            "guard urlStr.hasPrefix(\"https://arxiv.org/\"), !alt.contains(\"]\"),", "guard case .heading(let l, let t) = block, l == 2,", "guard count > 0 else { i += 1; continue }",
            "guard trimmed.contains(\" · \"), trimmed.count <= 64,", "if host == \"github.com\" {", "if run[i...].hasPrefix(\"{choice}\") {", "(1...9).contains(d)",
            "\"'\" + s.replacingOccurrences(of: \"'\", with: \"'\\\\''\") + \"'\"", "card = (level == 2)"))
            assertTrue("the iOS app has: $piece", ios.contains(piece))
        val monitor = File("../../ios/Sources/Views/WorkflowMonitorView.swift").readText()
        for (piece in listOf("let consumed = Set(steps.flatMap { \$0.inputs })", "let agents = terms.filter { !\$0.isCommand }", "return terms.isEmpty ? Array(steps.suffix(1)) : terms", "return t.isEmpty ? \"Done\" : String(t.prefix(120))"))
            assertTrue("the iOS monitor has: $piece", monitor.contains(piece))
    }
}

/** The flow diagram's layout: the iOS app's, number for number. */
class WorkflowGraphTest {
    private fun node(id: String, vararg deps: String, inputs: List<String>? = null, status: String = "") =
        GraphNode(id, AgentBackend.Claude, status, deps.toList(), inputs ?: deps.toList())

    @Test fun stepsSitInRowsBelowWhatTheyWaitFor_andSideBySideInTheOrderWritten() {
        // plan → (a, b) → merge, with a tidy-up that only runs after merge.
        val layout = WorkflowGraph.layout(listOf(node("plan", status = "done"), node("a", "plan", status = "running"), node("b", "plan"), node("merge", "a", "b"),
            node("tidy", "merge", inputs = emptyList())))
        val c = layout.centers
        // Two side by side at the widest: 2 × 126 + 14 + 2 × 14.
        assertEquals(294f, layout.width, 0.01f)
        // Four rows: 4 × 68 + 3 × 42 + 2 × 14.
        assertEquals(426f, layout.height, 0.01f)
        assertEquals(WorkflowGraph.Point(147f, 48f), c["plan"])
        assertEquals(WorkflowGraph.Point(77f, 158f), c["a"]); assertEquals(WorkflowGraph.Point(217f, 158f), c["b"])
        assertEquals(WorkflowGraph.Point(147f, 268f), c["merge"]); assertEquals(WorkflowGraph.Point(147f, 378f), c["tidy"])
        // A line is data: plan feeds a and b, they feed merge; tidy takes nothing in, so no line reaches it though it sits below.
        assertEquals(4, layout.edges.size)
        assertEquals(listOf(true, true, false, false), layout.edges.map { it.done })
        assertEquals(WorkflowGraph.Edge(WorkflowGraph.Point(147f, 75f), WorkflowGraph.Point(77f, 131f), true), layout.edges[0])
    }

    @Test fun aRingOrAStepThatIsNotThereNeverHangsTheLayout() {
        val ring = WorkflowGraph.layout(listOf(node("a", "b"), node("b", "a"), node("c", "ghost", "c")))
        assertEquals(setOf("a", "b", "c"), ring.centers.keys)
        assertTrue(ring.width > 0 && ring.height > 0)
        assertTrue("a step that names itself draws no line to itself", ring.edges.none { it.from == it.to })
        assertEquals(WorkflowGraph.Layout(emptyMap(), emptyList(), 0f, 0f), WorkflowGraph.layout(emptyList()))
        // The same name twice is one step.
        assertEquals(1, WorkflowGraph.layout(listOf(node("x"), node("x"))).centers.size)
    }

    @Test fun whatAStepTakesInIsReadFromItsPrompt() {
        assertEquals(listOf("fetch", "rank-2"), WorkflowGraph.outputRefs("Use {{fetch.output}} and {{ rank-2.output }}, then {{fetch.output}} again; not {{x.json}} or {{.output}}."))
        assertTrue(WorkflowGraph.outputRefs("nothing here").isEmpty())
        val ios = File("../../ios/Sources/Views/WorkflowGraphView.swift").readText()
        for (piece in listOf("private let nodeW: CGFloat = 108", "private let nodeH: CGFloat = 54", "private let hGap: CGFloat = 14", "private let vGap: CGFloat = 42", "private let pad: CGFloat = 14",
            "\"\\\\{\\\\{\\\\s*([A-Za-z0-9_-]+)\\\\.output\\\\s*\\\\}\\\\}\"", "let l = deps.isEmpty ? 0 : 1 + (deps.map { layer(\$0) }.max() ?? 0)", "from: CGPoint(x: src.x, y: src.y + cellH / 2 - 7)"))
            assertTrue("the iOS app has: $piece", ios.contains(piece))
    }
}

/** A publication on the home page and in its reader: the iOS app's rules. */
class PublicationsTest {
    private val zone = java.time.ZoneId.of("Asia/Shanghai")
    private fun at(day: String, time: String = "09:00") = java.time.LocalDateTime.parse("${day}T$time").atZone(zone).toInstant()
    private fun pub(latest: String?, scheduleId: String? = "s1", enabled: Boolean? = true, status: String? = "done", firedAt: java.time.Instant? = null) =
        ArchivePublication("晨报", "~/a", files = listOfNotNull(latest).map { ArchiveFile(it, 0) }, scheduleId = scheduleId, scheduleEnabled = enabled, lastStatus = status,
            lastFiredAt = firedAt?.epochSecond)

    @Test fun aCardSaysWhetherTodaysIssueIsInOrDidNotPrint() {
        val now = at("2026-11-27")
        assertEquals(CardState.FreshToday, Publications.cardState(pub("2026-11-27.md"), now, zone))
        assertEquals(CardState.Normal, Publications.cardState(pub("2026-11-26.md"), now, zone))
        assertEquals(CardState.Normal, Publications.cardState(pub(null), now, zone))
        // Its schedule ran today and failed: missed — and that wins even when a good issue came in this morning.
        assertEquals(CardState.MissedToday, Publications.cardState(pub("2026-11-26.md", status = "failed", firedAt = at("2026-11-27", "06:30")), now, zone))
        assertEquals(CardState.MissedToday, Publications.cardState(pub("2026-11-27.md", status = "failed", firedAt = at("2026-11-27", "08:00")), now, zone))
        // Yesterday's failure is not today's; a paused schedule is not expected to print; no schedule, no verdict.
        assertEquals(CardState.Normal, Publications.cardState(pub("2026-11-26.md", status = "failed", firedAt = at("2026-11-26", "06:30")), now, zone))
        assertEquals(CardState.Normal, Publications.cardState(pub("2026-11-26.md", enabled = false, status = "failed", firedAt = at("2026-11-27", "06:30")), now, zone))
        assertEquals(CardState.Normal, Publications.cardState(pub("2026-11-26.md", scheduleId = null, status = "failed", firedAt = at("2026-11-27", "06:30")), now, zone))
        // "Today" is the phone's day: the same moment is already tomorrow further east.
        assertEquals(CardState.FreshToday, Publications.cardState(pub("2026-11-28.md"), at("2026-11-27", "23:30"), java.time.ZoneId.of("Pacific/Auckland")))
        assertEquals("2026-07-30", Publications.issueTitle("2026-07-30.md")); assertEquals("notes", Publications.issueTitle("notes"))
    }

    @Test fun theCardsOneLineIsTheIssuesOpeningQuote_elseItsFirstRealLine() {
        assertEquals("用减法把成功率从 73% 拉到 87%", Publications.previewLine("# 论文晨报 · 2026-08-06\n\n> 今日一句：用减法把成功率从 73% 拉到 87%\n\n## 必读"))
        assertEquals("plain quote", Publications.previewLine("---\n# T\n> plain quote\nbody"))
        assertEquals("the first real line", Publications.previewLine("# Title\n\n---\n\nthe first real line\nmore"))
        assertEquals("a quote that is only its label is passed over", "body", Publications.previewLine("> 今日一句:\nbody"))
        assertEquals("", Publications.previewLine("# only a heading\n\n---"))
        // On a real issue.
        val real = File("../../ios/Tests/Fixtures/reports/papers-2026-08-06.md").readText().take(2048)
        assertTrue(Publications.previewLine(real), Publications.previewLine(real).startsWith("用") && !Publications.previewLine(real).startsWith("今日一句"))
        assertEquals("请先读 ~/a/2026-08-06.md 这期报告,读完等我提问。我的问题:", Publications.discussPrompt("~/a", "2026-08-06.md", chinese = true))
        assertTrue(File("../../ios/Sources/Models/PromptLanguage.swift").readText().contains("return \"请先读 \\(dir)/\\(file) 这期报告,读完等我提问。我的问题:\""))
    }

    @Test fun aFigureIsKnownByItsPapersId_andOnlyAWholeOneIsKept() {
        val text = "![a](https://arxiv.org/html/2608.04788v1/x1.png)\n![b](https://arxiv.org/html/2608.04962v2/fig.jpg) and again https://arxiv.org/html/2608.04788v1/x2.png, not https://arxiv.org/abs/2608.05080"
        assertEquals(listOf("2608.04788", "2608.04962"), Figures.ids(text))
        assertEquals("2608.04788", Figures.paperId("https://arxiv.org/html/2608.04788v1/x1.png"))
        assertNull(Figures.paperId("https://arxiv.org/abs/2608.04788")); assertNull(Figures.paperId("https://evil.example/html/2608.04788v1/x.png"))
        // A PNG must carry its end mark in its last bytes, a JPEG must close; a cut-off one is not kept.
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47) + ByteArray(80) + byteArrayOf(0, 0, 0, 0, 0x49, 0x45, 0x4e, 0x44, 0xae.toByte(), 0x42, 0x60, 0x82.toByte())
        val jpeg = byteArrayOf(0xff.toByte(), 0xd8.toByte()) + ByteArray(80) + byteArrayOf(0xff.toByte(), 0xd9.toByte())
        assertTrue(Figures.looksComplete(png)); assertTrue(Figures.looksComplete(jpeg))
        assertFalse(Figures.looksComplete(png.copyOf(png.size - 20))); assertFalse(Figures.looksComplete(jpeg.copyOf(jpeg.size - 1))); assertFalse(Figures.looksComplete(ByteArray(10)))
        // One command for a whole issue's figures; an id that is not an id is never part of it.
        val command = Figures.bulkCommand(listOf("2608.04788", "\$(id)", "2608.04962; rm -rf ~", "12345"))!!
        assertTrue(command, command.startsWith("for i in 2608.04788; do f=\$(ls \"\$HOME/.pervio/papers/figures/\$i\".* 2>/dev/null | head -1); "))
        assertNull(Figures.bulkCommand(listOf("nope")))
        // Each line says how many bytes it carries; a line that is short of that — a dropped connection — is left out.
        val b64 = java.util.Base64.getEncoder().encodeToString(jpeg)
        val got = Figures.bulk("2608.04788 ${jpeg.size} $b64\n2608.04962 ${jpeg.size} ${b64.take(40)}\njunk\n2608.05080 x $b64\n")
        assertEquals(setOf("2608.04788"), got.keys); assertTrue(got.getValue("2608.04788").contentEquals(jpeg))
        val ios = File("../../ios/Sources/Views/ArchiveReaderView.swift").readText()
        for (piece in listOf("\"f=\$(ls \\\"\$HOME/.pervio/papers/figures/\$i\\\".* 2>/dev/null | head -1); \",", "\"done; true\",", "\"^[0-9.]{9,10}\$\""))
            assertTrue("the iOS app has: $piece", ios.contains(piece))
    }
}
