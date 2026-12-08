package app.pervio.core.workflow

import app.pervio.core.chat.Attachment
import app.pervio.core.chat.Attachments
import app.pervio.core.chat.BuilderWords
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * "Build a workflow with Claude": the words that go to the agent are the iOS
 * app's, byte for byte — read here out of its Swift source — and they ride a
 * message as a chip, ahead of what the person types.
 */
class BuilderPromptTest {
    private val swift = File("../../ios/Sources/Models/WorkflowBuilderPrompt.swift").readText()

    /** A Swift multi-line string as Swift reads it: the lines between the quotes, a line ending in a backslash joined to the next. */
    private fun literal(after: String): String {
        val from = swift.indexOf(after).also { assertTrue("the Swift file no longer has: $after", it >= 0) }
        val open = swift.indexOf("\"\"\"\n", from) + 4
        val close = swift.indexOf("\n\"\"\"", open)
        return swift.substring(open, close).replace("\\\n", "")
    }

    @Test fun theBuildersWordsAreTheIosAppsInBothLanguages() {
        assertEquals(literal("static let textZH = "), BuilderPrompt.ZH)
        assertEquals(literal("static let textEN = "), BuilderPrompt.EN)
        assertEquals(BuilderPrompt.ZH, BuilderPrompt.text(chinese = true)); assertEquals(BuilderPrompt.EN, BuilderPrompt.text(chinese = false))
        // What the computer is told to do, and how the person's own ask is marked off: the contract both carry.
        for (text in listOf(BuilderPrompt.ZH, BuilderPrompt.EN)) {
            assertTrue(text.contains("~/.pervio/templates/")); assertTrue(text.contains("`~/.pervio/bin/pervio-orchestrate templates list`")); assertTrue(text.contains("\$PERVIO_WF_DIR/ledger.json"))
        }
        assertTrue(BuilderPrompt.ZH.endsWith("我的需求:")); assertTrue(BuilderPrompt.EN.endsWith("My request:"))
    }

    @Test fun theRevisersWordsNameTheTemplateAndItsFile() {
        fun swiftRevise(after: String, name: String, file: String) = literal(after).replace("\\(name)", name).replace("\\(path)", "~/.pervio/templates/$file")
        assertEquals(swiftRevise("if language == .english {", "paper digest", "paper-digest.json"), BuilderPrompt.revise("paper digest", "paper-digest.json", chinese = false))
        assertEquals(swiftRevise("        }\n        return ", "论文晨报", "paper-digest.json"), BuilderPrompt.revise("论文晨报", "paper-digest.json", chinese = true))
        assertTrue(BuilderPrompt.revise("论文晨报", "a.json", true).startsWith("你是 Pervio 的 workflow 修订助手。要改的模板是「论文晨报」,文件在 ~/.pervio/templates/a.json。"))
    }

    @Test fun thePromptRidesAheadOfTheWords_andIsNeverAFileToRead() {
        val build = Attachments.workflowBuilder(chinese = false)
        assertEquals("🧩 Build a workflow", build.name); assertEquals("", build.path); assertTrue(build.isContext)
        // The person's ask follows the "My request:" line, on the next one.
        assertEquals(BuilderPrompt.EN + "\na digest of new issues every morning", Attachments.wireText("a digest of new issues every morning", listOf(build)))
        // With a file as well: the prompt first, then the list of what to read, then the words.
        val file = Attachment("notes.md", "/Users/me/.pervio/uploads/notes.md")
        assertEquals(BuilderPrompt.EN + "\n" + Attachments.HEADER + "\n- /Users/me/.pervio/uploads/notes.md\n\nfrom these notes", Attachments.wireText("from these notes", listOf(build, file)))
        // No words at all: the prompt alone, and no "please look at the attached files" for a prompt that is no file.
        assertEquals(BuilderPrompt.EN + "\n", Attachments.wireText("", listOf(build)))
        // In the phone's language, with the phone's words on the chip.
        val zh = Attachments.workflowBuilder(chinese = true, BuilderWords("搭建工作流") { "修订:$it" })
        assertEquals("🧩 搭建工作流", zh.name); assertEquals(BuilderPrompt.ZH, zh.inlinePrompt)
        val revise = Attachments.workflowRevise("论文晨报", "paper-digest.json", chinese = true, BuilderWords("搭建工作流") { "修订:$it" })
        assertEquals("🧩 修订:论文晨报", revise.name)
        assertEquals(BuilderPrompt.revise("论文晨报", "paper-digest.json", true) + "\n把推荐数改成 5 篇", Attachments.wireText("把推荐数改成 5 篇", listOf(revise)))
        // The iOS app joins them the same way.
        val ios = File("../../ios/Sources/Services/ChatStore.swift").readText()
        assertTrue(ios.contains("return prompts.joined(separator: \"\\n\\n\") + \"\\n\" + body"))
    }

    @Test fun aRecordedBuildingMessageReadsBackAsItsChipAndThePersonsOwnWords() {
        val words = BuilderWords("搭建工作流") { "修订:$it" }
        // Whichever language it was begun in, on whichever phone.
        for (chinese in listOf(true, false)) {
            val sent = Attachments.wireText("每天早上汇总新 issue", listOf(Attachments.workflowBuilder(chinese)))
            assertEquals(Attachments.Folded(listOf("🧩 搭建工作流"), "每天早上汇总新 issue"), Attachments.fold(sent, builder = words))
            val revised = Attachments.wireText("推荐 5 篇", listOf(Attachments.workflowRevise("论文晨报", "paper-digest.json", chinese)))
            assertEquals(Attachments.Folded(listOf("🧩 修订:论文晨报"), "推荐 5 篇"), Attachments.fold(revised, builder = words))
        }
        // Sent with a file: both chips, and the words.
        val both = Attachments.wireText("from these", listOf(Attachments.workflowBuilder(false), Attachment("notes.md", "/Users/me/.pervio/uploads/0123456789abcdef0123456789abcdef-notes.md")))
        assertEquals(Attachments.Folded(listOf("🧩 Build a workflow", "📎 notes.md"), "from these"), Attachments.fold(both))
        // Sent with no words: the chip alone.
        assertEquals(Attachments.Folded(listOf("🧩 Build a workflow"), ""), Attachments.fold(Attachments.wireText("", listOf(Attachments.workflowBuilder(false)))))
        // A message that only talks about building one is the person's own, shown whole.
        assertNull(Attachments.foldWorkflowPrompt("How does the workflow-building assistant work?"))
        assertEquals(Attachments.Folded(emptyList(), "My request: none"), Attachments.fold("My request: none"))
        // The openings the fold knows are the openings the prompts have.
        assertTrue(BuilderPrompt.ZH.startsWith("你是 Pervio 的 workflow 构建助手")); assertTrue(BuilderPrompt.EN.startsWith("You are Pervio's workflow-building assistant"))
        assertTrue(BuilderPrompt.revise("n", "f.json", true).startsWith("你是 Pervio 的 workflow 修订助手")); assertTrue(BuilderPrompt.revise("n", "f.json", false).startsWith("You are Pervio's workflow-revision assistant"))
    }
}
