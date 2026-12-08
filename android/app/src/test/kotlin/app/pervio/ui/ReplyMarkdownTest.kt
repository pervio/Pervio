package app.pervio.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplyMarkdownTest {
    @Test fun aReplyIsCutIntoParagraphsHeadingsAndCode() {
        val blocks = ReplyMarkdown.blocks("## 改好了\n\n超时在 `LoginConfig.kt` 里。\n第二行。\n\n```kotlin\nval a = 1\n\nval b = 2\n```\n\n完。")
        assertEquals(listOf(
            TextBlock.Heading(2, "改好了"),
            TextBlock.Paragraph("超时在 `LoginConfig.kt` 里。\n第二行。"),
            TextBlock.Code("val a = 1\n\nval b = 2", "kotlin"),
            TextBlock.Paragraph("完。"),
        ), blocks)
    }

    @Test fun aFenceStillOpenIsCodeToItsEnd() {
        // What the page shows while the reply is still being written.
        assertEquals(listOf(TextBlock.Paragraph("Run:"), TextBlock.Code("npm test\n# not finished", "sh")),
            ReplyMarkdown.blocks("Run:\n```sh\nnpm test\n# not finished"))
    }

    @Test fun whatIsNotMarkdownIsShownAsWritten() {
        // A # with no space after it, a row of cells with no line of dashes under it: neither is what it resembles.
        assertEquals(listOf(TextBlock.Paragraph("#hashtag is not a heading\n| a | table | too |")),
            ReplyMarkdown.blocks("#hashtag is not a heading\n| a | table | too |"))
        assertTrue(ReplyMarkdown.blocks("").isEmpty())
        assertTrue(ReplyMarkdown.blocks("\n\n  \n").isEmpty())
    }

    @Test fun listsKeepTheirOrderTheirNumbersAndWhatIsSetInUnderAnItem() {
        val blocks = ReplyMarkdown.blocks("Steps:\n1. Change the constant\n2. Update the test\n   that pins it\n\n3. Run it\n\nAlso:\n- one\n  - under one\n* two")
        assertEquals(listOf(
            TextBlock.Paragraph("Steps:"),
            TextBlock.Items(ordered = true, items = listOf(
                TextBlock.Item("Change the constant", 0, 1), TextBlock.Item("Update the test\nthat pins it", 0, 2), TextBlock.Item("Run it", 0, 3))),
            TextBlock.Paragraph("Also:"),
            TextBlock.Items(ordered = false, items = listOf(TextBlock.Item("one"), TextBlock.Item("under one", depth = 1), TextBlock.Item("two"))),
        ), blocks)
    }

    @Test fun aBulletSetInUnderANumberedItemIsStillABullet() {
        // Seen in a picture of the page: the bullet under item 2 was drawn as a second "2."
        val list = ReplyMarkdown.blocks("1. one\n2. two\n   - under two\n3. three").single() as TextBlock.Items
        assertEquals(listOf("1.", "2.", "•", "3."), list.items.map(ReplyMarkdown::marker))
        assertEquals(listOf(0, 0, 1, 0), list.items.map { it.depth })
    }

    @Test fun aTableIsItsHeadersAndItsRowsWhateverTheOuterBarsDo() {
        val blocks = ReplyMarkdown.blocks("| File | Lines |\n|---|---:|\n| `a.kt` | 12 |\n| b \\| c | 3 |\nafter")
        assertEquals(listOf(
            TextBlock.Table(listOf("File", "Lines"), listOf(listOf("`a.kt`", "12"), listOf("b | c", "3"))),
            TextBlock.Paragraph("after"),
        ), blocks)
        // Written without the outer bars, it is the same table.
        assertEquals(TextBlock.Table(listOf("a", "b"), listOf(listOf("1", "2"))), ReplyMarkdown.blocks("a | b\n--- | ---\n1 | 2").single())
    }

    @Test fun quotesRulesAndFormulasOnTheirOwnLines() {
        val blocks = ReplyMarkdown.blocks("> first line\n> second\n\n---\n\n$$\nE = mc^2\n$$\n\n\\[ a^2 + b^2 = c^2 \\]\n\nIt costs $5 and $$ is not a formula here.")
        assertEquals(listOf(
            TextBlock.Quote("first line\nsecond"), TextBlock.Rule, TextBlock.Math("E = mc^2"), TextBlock.Math("a^2 + b^2 = c^2"),
            TextBlock.Paragraph("It costs $5 and $$ is not a formula here."),
        ), blocks)
    }

    @Test fun italicStruckAndLinksAndAnUnderscoreInsideAWordIsNotAMark() {
        val s = ReplyMarkdown.inline("An *important* and _quiet_ point, ~~gone~~; see [the docs](https://pervio.dev/docs.html) or https://example.com/a_b. snake_case_name stays.", Color.Red)
        assertEquals("An important and quiet point, gone; see the docs or https://example.com/a_b. snake_case_name stays.", s.text)
        val italic = s.spanStyles.filter { it.item.fontStyle == androidx.compose.ui.text.font.FontStyle.Italic }.map { s.text.substring(it.start, it.end) }
        assertEquals(listOf("important", "quiet"), italic)
        val struck = s.spanStyles.filter { it.item.textDecoration == androidx.compose.ui.text.style.TextDecoration.LineThrough }.map { s.text.substring(it.start, it.end) }
        assertEquals(listOf("gone"), struck)
        val links = s.getLinkAnnotations(0, s.length).map { s.text.substring(it.start, it.end) to (it.item as androidx.compose.ui.text.LinkAnnotation.Url).url }
        assertEquals(listOf("the docs" to "https://pervio.dev/docs.html", "https://example.com/a_b" to "https://example.com/a_b"), links)
    }

    @Test fun aLinkThatIsNotAWebAddressIsLeftAsWritten() {
        // Only http(s) is made tappable: a reply cannot hand the phone another kind of address to open.
        val s = ReplyMarkdown.inline("[tap](javascript:alert(1)) and [file](file:///etc/passwd)", Color.Red)
        assertTrue(s.getLinkAnnotations(0, s.length).isEmpty())
        assertEquals("[tap](javascript:alert(1)) and [file](file:///etc/passwd)", s.text)
    }

    @Test fun boldAndInlineCodeLoseTheirMarksAndKeepTheirStyle() {
        val s = ReplyMarkdown.inline("原来是 **30 秒**，见 `a*b` 和 **`both`**。", Color.Red)
        assertEquals("原来是 30 秒，见 a*b 和 both。", s.text)
        val bold = s.spanStyles.filter { it.item.fontWeight == FontWeight.SemiBold }.map { s.text.substring(it.start, it.end) }
        val code = s.spanStyles.filter { it.item.fontFamily == FontFamily.Monospace }.map { s.text.substring(it.start, it.end) }
        assertEquals(listOf("30 秒", "both"), bold)
        assertEquals(listOf("a*b", "both"), code)
    }

    @Test fun marksLeftOpenAreJustCharacters() {
        assertEquals("2 ** 3 and a ` alone", ReplyMarkdown.inline("2 ** 3 and a ` alone", Color.Red).text)
        assertEquals("**\nacross lines**", ReplyMarkdown.inline("**\nacross lines**", Color.Red).text)
    }
    @Test fun aLinkToAPathOnTheComputerIsALinkOnlyWhereItCanBeOpened() {
        val text = "see [the plot](/Users/me/out/plot.png), [notes](~/n.md) and [the docs](https://example.com)"
        val opened = mutableListOf<String>()
        val with = ReplyMarkdown.inline(text, Color.White, Color.Red, ReplyLinks(file = { opened += it }))
        assertEquals("see the plot, notes and the docs", with.text)
        val links = with.getLinkAnnotations(0, with.length)
        assertEquals(3, links.size)
        // The two paths are opened by the page; the web address is the system's to open.
        val clickable = links.map { it.item }.filterIsInstance<androidx.compose.ui.text.LinkAnnotation.Clickable>()
        assertEquals(2, clickable.size)
        clickable.forEach { it.linkInteractionListener?.onClick(it) }
        assertEquals(listOf("/Users/me/out/plot.png", "~/n.md"), opened)
        // With nothing to open them, the paths stay as they were written: not links that lead nowhere.
        val without = ReplyMarkdown.inline(text, Color.White, Color.Red)
        assertEquals("see [the plot](/Users/me/out/plot.png), [notes](~/n.md) and the docs", without.text)
        assertEquals(1, without.getLinkAnnotations(0, without.length).size)
    }
    @Test fun aLinkToAPageOnTheComputerItselfIsShownThroughTheConnectionWhereThatCanBeDone() {
        val text = "running at http://localhost:5173/app and [the docs](http://127.0.0.1:8000/guide?x=1); upstream is https://example.com"
        val opened = mutableListOf<String>()
        val with = ReplyMarkdown.inline(text, Color.White, Color.Red, ReplyLinks(local = { opened += it }))
        assertEquals("running at http://localhost:5173/app and the docs; upstream is https://example.com", with.text)
        val links = with.getLinkAnnotations(0, with.length).map { it.item }
        assertEquals(3, links.size)
        links.filterIsInstance<androidx.compose.ui.text.LinkAnnotation.Clickable>().forEach { it.linkInteractionListener?.onClick(it) }
        assertEquals(listOf("http://localhost:5173/app", "http://127.0.0.1:8000/guide?x=1"), opened)
        assertEquals("the address on the web stays the browser's", listOf("https://example.com"), links.filterIsInstance<androidx.compose.ui.text.LinkAnnotation.Url>().map { it.url })
        // With no preview to show them in, all three are the browser's, as they were.
        assertEquals(3, ReplyMarkdown.inline(text, Color.White, Color.Red).getLinkAnnotations(0, text.length).map { it.item }.filterIsInstance<androidx.compose.ui.text.LinkAnnotation.Url>().size)
    }

    // ---- code, and its colours

    @Test fun aFenceNamesItsLanguage_andOneThatNamesNoneIsJustCode() {
        assertEquals(listOf(TextBlock.Code("val a = 1", "kotlin"), TextBlock.Code("ls -la"), TextBlock.Code("x", "c++")),
            ReplyMarkdown.blocks("```kotlin\nval a = 1\n```\n```\nls -la\n```\n``` c++ \nx\n```"))
    }

    @Test fun codeIsColouredByTheIosAppsRulesInItsOrder() {
        fun colour(code: String, of: String) = SyntaxHighlight.colours(code)[code.indexOf(of)]
        val swift = "func add(a: Int) -> Int { return a + 42 } // sums\nlet s = \"if x\""
        assertEquals(SyntaxHighlight.keyword, colour(swift, "func")); assertEquals(SyntaxHighlight.keyword, colour(swift, "return"))
        assertEquals(SyntaxHighlight.number, colour(swift, "42"))
        assertEquals(SyntaxHighlight.base, colour(swift, "add"))
        assertEquals(SyntaxHighlight.comment, colour(swift, "// sums")); assertEquals(SyntaxHighlight.comment, colour(swift, "sums"))
        // A keyword inside a string is the string's colour: strings are painted after keywords.
        assertEquals(SyntaxHighlight.string, colour(swift, "\"if x\"")); assertEquals(SyntaxHighlight.string, colour(swift, "if x"))
        // A `#` line is a comment only where it reads as one.
        val py = "#!/usr/bin/env python3\n# count\nn = 0x1f  #fff\n#include <x>\n  # indented\n#"
        assertEquals(SyntaxHighlight.comment, colour(py, "#!/usr")); assertEquals(SyntaxHighlight.comment, colour(py, "# count")); assertEquals(SyntaxHighlight.comment, colour(py, "# indented"))
        assertEquals(SyntaxHighlight.base, colour(py, "#fff")); assertEquals(SyntaxHighlight.base, colour(py, "#include"))
        assertEquals(SyntaxHighlight.comment, SyntaxHighlight.colours(py).last())
        // A block comment over several lines, and a number with a fraction and an exponent.
        val c = "/* a\n   b */ x = 1_000.5e-3;"
        assertEquals(SyntaxHighlight.comment, colour(c, "b */")); assertEquals(SyntaxHighlight.number, colour(c, "1_000.5e-3")); assertEquals(SyntaxHighlight.number, colour(c, "e-3"))
        // The drawing carries exactly those colours, and every character of the code.
        val drawn = SyntaxHighlight.highlight(swift)
        assertEquals(swift, drawn.text)
        assertEquals(SyntaxHighlight.keyword, drawn.spanStyles.first { it.start == 0 }.item.color)
        // The patterns and the palette are the iOS app's own.
        val ios = java.io.File("../../ios/Sources/Views/RichMessageText.swift").readText()
        for (line in listOf("\"func|let|var|const|if|else|elif|for|while|return|class|struct|enum|protocol|extension|\"", "rgb(0xC0, 0xCA, 0xF5)", "rgb(0xBB, 0x9A, 0xF7)", "rgb(0x9E, 0xCE, 0x6A)",
            "rgb(0x56, 0x5F, 0x89)", "rgb(0xFF, 0x9E, 0x64)", "color(\"//[^\\\\n]*\", comment)", "\"^[ \\\\t]*#(?= |!|$)[^\\\\n]*\""))
            assertTrue("the iOS app has: $line", ios.contains(line))
    }

    @Test fun aFoldedPartIsOneBlockWithItsLineAndWhatItHolds() {
        val blocks = ReplyMarkdown.blocks("Done.\n\n<details>\n<summary>The **whole** log</summary>\n\n- first\n- second\n\n```sh\nmake\n</details>\n```\n</details>\nAfter.", "详情")
        assertEquals(listOf(
            TextBlock.Paragraph("Done."),
            TextBlock.Details("The **whole** log", listOf(
                TextBlock.Items(ordered = false, items = listOf(TextBlock.Item("first"), TextBlock.Item("second"))),
                // A closing line inside a piece of code is the code's, not the fold's end.
                TextBlock.Code("make\n</details>", "sh"))),
            TextBlock.Paragraph("After."),
        ), blocks)
    }

    @Test fun aFoldWithNoLineOfItsOwnSaysDetails_andOneStillBeingWrittenRunsToTheEnd() {
        assertEquals(listOf(TextBlock.Details("详情", listOf(TextBlock.Paragraph("body")))),
            ReplyMarkdown.blocks("<details>\nbody\n</details>", "详情"))
        assertEquals(listOf(TextBlock.Details("详情", listOf(TextBlock.Paragraph("body")))),
            ReplyMarkdown.blocks("<details>\n<summary></summary>\nbody", "详情"))
        assertEquals(listOf(TextBlock.Paragraph("Look:"), TextBlock.Details("Steps", listOf(TextBlock.Paragraph("one")))),
            ReplyMarkdown.blocks("Look:\n<details>\n<summary>Steps</summary>\none", "详情"))
    }

    @Test fun aFoldInsideAFoldIsWords_andTheTagsOnlyCountAloneOnTheirLine() {
        // The outer fold ends at the first closing line — the inner one's — as on the iOS page; what follows is words.
        assertEquals(listOf(TextBlock.Details("Outer", listOf(TextBlock.Paragraph("<details>\ninner"))), TextBlock.Paragraph("rest\n</details>")),
            ReplyMarkdown.blocks("<details>\n<summary>Outer</summary>\n<details>\ninner\n</details>\nrest\n</details>"))
        assertEquals(listOf(TextBlock.Paragraph("rest\n</details>")), ReplyMarkdown.blocks("rest\n</details>"))
        assertEquals(listOf(TextBlock.Paragraph("Use <details> for that.")), ReplyMarkdown.blocks("Use <details> for that."))
        assertEquals(listOf(TextBlock.Code("<details>\nx\n</details>", "html")), ReplyMarkdown.blocks("```html\n<details>\nx\n</details>\n```"))
    }

    @Test fun onlyAnArxivPictureOnALineOfItsOwnIsAFigure() {
        assertEquals(listOf(TextBlock.Paragraph("Method:"), TextBlock.Image("Figure 1: the model", "https://arxiv.org/html/2411.01234v1/x1.png"), TextBlock.Paragraph("Text.")),
            ReplyMarkdown.blocks("Method:\n  ![Figure 1: the model](https://arxiv.org/html/2411.01234v1/x1.png)  \nText."))
        for (words in listOf("![a](https://example.com/x.png)", "![a](http://arxiv.org/x.png)", "see ![a](https://arxiv.org/x.png)", "![a]b](https://arxiv.org/x.png)"))
            assertEquals(words, listOf(TextBlock.Paragraph(words)), ReplyMarkdown.blocks(words))
    }

    /**
     * Where a reply folds and where its figures are, read as the report reader
     * reads them — and that reader is the iOS app's own, line for line
     * (ReportMarkdown, held to ios/Tests/Fixtures/reports). The two readers lay
     * out other things differently (a reply's lists nest, a report's do not),
     * so what is held equal is the folds' lines and the figures.
     */
    @Test fun foldsAndFiguresFallWhereTheIOSReaderPutsThem() {
        val samples = listOf(
            "Intro\n<details>\n<summary>Log</summary>\nline\n</details>\nafter",
            "<details>\n\n\n<summary>  Spaced  </summary>\nx\n</details>",
            "<details>\nno summary\n</details>",
            "<details>\n<summary>never closed</summary>\nx\ny",
            "a\n<details>\n<summary>one</summary>\n</details>\n<details>\n<summary>two</summary>\n![f](https://arxiv.org/abs/2401.00001)\n</details>",
            "![Figure 2](https://arxiv.org/html/2411.01234v1/x2.png)\n![no](https://arxiv.org.evil.com/x.png)",
            "<details>\n<summary>Outer</summary>\n<details>\ninner\n</details>",
            "\t<details>\t\n<summary>Tabbed</summary>\nx\n </details> ",
        )
        fun mine(b: List<TextBlock>): List<String> = b.flatMap { when (it) {
            is TextBlock.Details -> listOf("fold:" + it.summary) + mine(it.blocks)
            is TextBlock.Image -> listOf("figure:" + it.alt + "|" + it.url)
            else -> emptyList()
        } }
        fun theirs(b: List<app.pervio.core.workflow.ReportBlock>): List<String> = b.flatMap { when (it) {
            is app.pervio.core.workflow.ReportBlock.Details -> listOf("fold:" + it.summary) + theirs(it.blocks)
            is app.pervio.core.workflow.ReportBlock.Image -> listOf("figure:" + it.alt + "|" + it.url)
            else -> emptyList()
        } }
        for (text in samples)
            assertEquals(text, theirs(app.pervio.core.workflow.ReportMarkdown.parse(text, "详情")), mine(ReplyMarkdown.blocks(text, "详情")))
    }
}
