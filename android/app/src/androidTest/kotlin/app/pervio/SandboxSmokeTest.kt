package app.pervio

import android.content.Intent
import android.os.Build
import android.util.Base64
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.printToLog
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.pervio.core.chat.ChatCommands
import app.pervio.core.chat.ChatDecoding
import app.pervio.core.chat.ChatGroup
import app.pervio.core.chat.Groups
import app.pervio.core.chat.RunInfo
import app.pervio.core.chat.TurnSettings
import app.pervio.core.shq
import app.pervio.core.workflow.WorkflowAction
import app.pervio.core.workflow.WorkflowDisplay
import app.pervio.core.workflow.WorkflowSpec
import app.pervio.core.workflow.WorkflowStep
import app.pervio.core.workflow.Workflows
import app.pervio.core.ssh.HostKeyLine
import app.pervio.core.ssh.Ssh
import app.pervio.core.ssh.SshCredential
import app.pervio.core.ssh.SshEndpoint
import app.pervio.core.ssh.run
import app.pervio.data.DeviceId
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/**
 * The app itself, on a device, against the sandbox the iOS end-to-end tests
 * use (server/tests/e2e_ios/setup.sh start): the repository's own scripts
 * behind a real sshd, with a stand-in agent that costs nothing and answers
 * `PERVIO_ECHO <the first line it was sent>`. A reply on screen proves the
 * typed words reached the computer and the computer's reached the screen.
 *
 *     ./gw :app:connectedDebugAndroidTest
 *
 * The sandbox's config reaches the test as an instrumentation argument (see
 * app/build.gradle.kts); where there is none the tests are skipped.
 */
@RunWith(AndroidJUnit4::class)
class SandboxSmokeTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val encoded: String? = InstrumentationRegistry.getArguments().getString("pervio_e2e_config")
    private lateinit var config: JSONObject
    private var scenario: ActivityScenario<MainActivity>? = null

    @Before fun sandbox() {
        Assume.assumeTrue("no sandbox: bash server/tests/e2e_ios/setup.sh start", !encoded.isNullOrEmpty())
        config = JSONObject(String(Base64.decode(encoded, Base64.DEFAULT)))
        // The sandbox is at a local address, which Android 17 lets an app reach
        // only with the person's permission; here the test gives it.
        if (Build.VERSION.SDK_INT >= 37) {
            instrumentation.uiAutomation.grantRuntimePermission(instrumentation.targetContext.packageName, "android.permission.ACCESS_LOCAL_NETWORK")
        }
    }

    @After fun close() {
        scenario?.close()
    }

    /**
     * [andAnother]: a second computer is saved too — the sandbox again, by its
     * other door (another port, another host key): to the app, another
     * address is another computer. Every login there lands in the sandbox's
     * own home, as this one does.
     */
    private fun open(knowingTheComputer: Boolean, andAnother: Boolean = false, chat: Boolean = true) {
        val intent = Intent(instrumentation.targetContext, MainActivity::class.java).putExtra("pervio_e2e_reset", true)
        // [chat]: the computer is remembered with Chat chosen — a turn bound to the page is what most of these
        // tests are about. With it false nothing is said, and a conversation starts where the app starts one: in Run.
        fun remembered(c: JSONObject) = Base64.encodeToString((if (chat) JSONObject(c.toString()).put("runMode", false) else c).toString().toByteArray(), Base64.NO_WRAP)
        if (knowingTheComputer) intent.putExtra("pervio_e2e_config", remembered(config))
        if (andAnother) {
            val door = config.getJSONObject("entry")
            // The door's own address is the computer's as the computer sees itself; from the phone it is where the sandbox is, on the door's port.
            val other = JSONObject(config.toString()).put("name", "Other Sandbox").put("port", door.getInt("port")).put("pinnedHostKey", door.getString("pinnedHostKey"))
            intent.putExtra("pervio_e2e_config_other", remembered(other))
        }
        scenario = ActivityScenario.launch(intent)
    }

    private fun nonce() = UUID.randomUUID().toString().take(8)

    /** The app's own words, in whatever language the phone is set to. */
    private fun words(id: Int, vararg args: Any): String = instrumentation.targetContext.getString(id, *args)

    /** Wait for the page to get there; when it does not, what it shows instead goes to the log with the failure. */
    private fun waitUntil(what: String, seconds: Long, there: () -> Boolean) {
        try {
            compose.waitUntil(seconds * 1000, there)
        } catch (e: ComposeTimeoutException) {
            // The whole page, not its outermost part alone: asked of several roots at once, the
            // default is to print each without what is inside it — which is all this printed
            // until 2026-11-26, when a failure sent here found one line and no page.
            compose.onAllNodes(isRoot()).printToLog("PervioTest", maxDepth = Int.MAX_VALUE)
            throw AssertionError("after $seconds s still not: $what (the page as it stood is in the log under PervioTest)", e)
        }
    }

    private fun waitForTag(tag: String, seconds: Long = 30) =
        waitUntil("a part named $tag", seconds) { compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }

    private fun waitForText(text: String, seconds: Long = 30) =
        waitUntil("the text $text", seconds) { compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

    private fun waitUntilGone(tag: String, seconds: Long = 30) =
        waitUntil("no part named $tag", seconds) { compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isEmpty() }

    /**
     * Press a key after typing. Typing raises the keyboard and the page moves
     * up with it; a tap aimed while it is still moving lands where the key
     * was. That was the test that failed one run in five to eight with "the
     * message never appeared": the device log of a failing run shows the app
     * never tried to log in at all — the press had missed (2026-11-26). So the
     * keyboard is let go first, and the page left to settle.
     */
    private fun press(tag: String) {
        androidx.test.espresso.Espresso.closeSoftKeyboard()
        compose.waitForIdle()
        // Not every key sits in something that scrolls; those that do are brought into view.
        runCatching { compose.onNodeWithTag(tag).performScrollTo() }
        compose.onNodeWithTag(tag).performClick()
    }

    private fun say(text: String) {
        compose.onNodeWithTag("chat-input").performTextInput(text)
        press("chat-send")
    }

    /** The sandbox, asked directly: what the computer itself says happened. */
    private fun <T> onTheComputer(ask: (run: (String) -> String, settings: TurnSettings) -> T): T {
        val endpoint = SshEndpoint(config.getString("host"), config.getInt("port"), config.getString("username"),
            SshCredential.PrivateKey(config.getString("privateKey")), config.getString("pinnedHostKey"))
        val settings = TurnSettings(launcherDir = config.optString("launcherDir", "~/.pervio/bin"), projectDir = config.getString("projectDir"),
            deviceId = DeviceId.get(instrumentation.targetContext))
        return Ssh.connect(endpoint).use { c -> ask({ c.run(it).stdout }, settings) }
    }

    private fun runsOf(firstWords: String): List<RunInfo> = onTheComputer { run, settings ->
        ChatDecoding.runs(run(ChatCommands.runList(settings, settings.projectDir))).filter { it.preview.contains(firstWords) }
    }

    /**
     * The line at the top of the entry page: words typed there open a
     * conversation that already says them. And from inside a conversation, the
     * key at the top right leaves it for a fresh one on the same computer.
     */
    @Test fun wordsTypedOnTheEntryPageOpenAConversationAlreadySayingThem() {
        open(knowingTheComputer = true)
        waitForTag("home-ask", 90)
        val asked = "asked-${nonce()}"
        compose.onNodeWithTag("home-ask").performTextInput(asked)
        press("home-ask-send")
        waitForText("PERVIO_ECHO $asked")
        compose.onAllNodesWithTag("user-message").fetchSemanticsNodes().let { assertEquals("said once, not twice", 1, it.size) }
        compose.onNodeWithTag("user-message").assertTextEquals(asked)

        waitForTag("chat-send")
        compose.onNodeWithTag("chat-new").performClick()
        compose.onNodeWithTag("chat-new-here").performClick()
        waitForTag("chat-empty")
        assertTrue("a fresh conversation holds none of the last one", compose.onAllNodesWithTag("user-message").fetchSemanticsNodes().isEmpty())
        val next = "next-${nonce()}"
        say(next)
        waitForText("PERVIO_ECHO $next")

        // Two conversations on the computer, each under its own first words.
        compose.onNodeWithTag("chat-back").performClick()
        waitForText(asked)
        waitForText(next)
        assertEquals(1, compose.onAllNodes(hasTestTag("session-row") and hasText(asked)).fetchSemanticsNodes().size)
        assertEquals(1, compose.onAllNodes(hasTestTag("session-row") and hasText(next)).fetchSemanticsNodes().size)
    }

    /**
     * A conversation's name, its pin and its end, all the way to the computer:
     * held down on the entry page it is renamed and pinned; from inside it, it
     * is deleted — and the entry page, read again from the computer, agrees.
     */
    @Test fun aConversationIsRenamedPinnedAndDeletedFromThePhone() {
        open(knowingTheComputer = true)
        waitForTag("home-ask", 90)
        val words = "tidy-${nonce()}"
        compose.onNodeWithTag("home-ask").performTextInput(words)
        press("home-ask-send")
        waitForText("PERVIO_ECHO $words")
        waitForTag("chat-send")
        compose.onNodeWithTag("chat-back").performClick()
        waitForText(words)

        val row = { compose.onAllNodes(hasTestTag("session-row") and hasText(words)).onFirst() }
        row().performTouchInput { longClick() }
        compose.onNodeWithTag("row-rename").performClick()
        val name = "Named ${nonce()}"
        compose.onNodeWithTag("rename-field").performTextInput(name)
        press("rename-save")
        waitForText(name)
        val listed = { onTheComputer { run, settings -> app.pervio.core.sessions.SessionService({ app.pervio.core.CommandResult(run(it), "", 0) }, settings.launcherDir).sessions(settings.projectDir) } }
        assertEquals("the computer has the new name", name, listed().first { it.preview == words }.title)

        compose.onAllNodes(hasTestTag("session-row") and hasText(name)).onFirst().performTouchInput { longClick() }
        compose.onNodeWithTag("row-pin").performClick()
        waitUntil("the computer says it is pinned", 30) { listed().first { it.preview == words }.pinned == true }
        // The mark is part of the row, which reads as one thing: look inside it.
        waitUntil("the row shows its pin", 30) { compose.onAllNodesWithTag("row-pinned", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }

        // Asked to delete it from inside while it is pinned, the computer refuses:
        // the page says why and stays where it is — it does not show it gone.
        compose.onAllNodes(hasTestTag("session-row") and hasText(name)).onFirst().performClick()
        waitForText("PERVIO_ECHO $words")
        compose.onNodeWithTag("chat-new").performClick()
        compose.onNodeWithTag("chat-delete").performClick()
        compose.onNodeWithTag("delete-confirm").performClick()
        waitForText(instrumentation.targetContext.getString(R.string.delete_refused_pinned))
        assertTrue("still on the computer", listed().any { it.preview == words })
        compose.onNodeWithTag("chat-back").performClick()
        waitForText(name)

        // A pinned conversation is kept: its row offers no delete…
        compose.onAllNodes(hasTestTag("session-row") and hasText(name)).onFirst().performTouchInput { longClick() }
        compose.onNodeWithTag("row-pin").assertExists()
        compose.onNodeWithTag("row-delete").assertDoesNotExist()
        compose.onNodeWithTag("row-pin").performClick()   // …so it is unpinned first.
        waitUntil("the computer says it is no longer pinned", 30) { listed().first { it.preview == words }.pinned != true }

        // Opened, and deleted from inside: back on the entry page, and gone.
        compose.onAllNodes(hasTestTag("session-row") and hasText(name)).onFirst().performClick()
        waitForText("PERVIO_ECHO $words")
        compose.onNodeWithTag("chat-new").performClick()
        compose.onNodeWithTag("chat-delete").performClick()
        compose.onNodeWithTag("delete-confirm").performClick()
        waitForTag("home-ask")
        waitUntil("the computer no longer has it", 30) { listed().none { it.preview == words } }
        waitUntil("and the page no longer lists it", 30) { compose.onAllNodes(hasTestTag("session-row") and hasText(name)).fetchSemanticsNodes().isEmpty() }
    }

    /**
     * Going back, for real: two turns; "Branch in new chat" under the second
     * reply makes a conversation holding both; "Restate from here" on the
     * second message makes one that ends before it, with its words in the box.
     * The original is never cut.
     */
    @Test fun aConversationIsBranchedAndAMessageIsRestatedAndTheOriginalStays() {
        open(knowingTheComputer = true)
        waitForTag("home-new", 90)
        compose.onNodeWithTag("home-new").performClick()
        waitForTag("chat-empty")
        val first = "first-${nonce()}"
        val second = "second-${nonce()}"
        say(first); waitForText("PERVIO_ECHO $first"); waitForTag("chat-send")
        say(second); waitForText("PERVIO_ECHO $second"); waitForTag("chat-send")
        val saved = { onTheComputer { run, settings ->
            app.pervio.core.sessions.SessionService({ app.pervio.core.CommandResult(run(it), "", 0) }, settings.launcherDir).sessions(settings.projectDir)
                .filter { it.title.contains(first) || it.preview.contains(first) }
                .map { s -> ChatDecoding.transcript(run(ChatCommands.transcript(settings, s.id))).map { it.text } }
        } }
        assertEquals(1, saved().size)

        // The word appears once the computer's ids for the messages are known.
        waitUntil("a branch word under each reply", 30) { compose.onAllNodesWithTag("branch-here").fetchSemanticsNodes().size == 2 }
        compose.onAllNodesWithTag("branch-here")[0].performClick()
        waitForText(instrumentation.targetContext.getString(R.string.branched_here))
        compose.onNodeWithText("PERVIO_ECHO $second").assertExists()
        waitUntil("two conversations on the computer, each with both turns", 30) { saved().let { it.size == 2 && it.all { t -> t.size == 4 } } }

        // In the branch: say the second message again, differently.
        waitUntil("the branch's own messages have their ids", 30) { compose.onAllNodesWithTag("branch-here").fetchSemanticsNodes().size == 2 }
        compose.onAllNodes(hasTestTag("user-message") and hasText(second)).onFirst().performTouchInput { longClick() }
        compose.onNodeWithTag("message-restate").performClick()
        waitUntil("only the first turn is left on the page", 30) { compose.onAllNodesWithTag("user-message").fetchSemanticsNodes().size == 1 }
        compose.onNodeWithText("PERVIO_ECHO $first").assertExists()
        compose.onNodeWithTag("chat-input").assertTextEquals(second)
        compose.onNodeWithTag("chat-input").performTextReplacement("reworded-${nonce()}")
        compose.onNodeWithTag("chat-send").performClick()
        waitForText("PERVIO_ECHO reworded-")
        // Three now: the original and the branch still whole, and the reworded one.
        waitUntil("three conversations, none cut", 30) { saved().let { it.size == 3 && it.count { t -> t.size == 4 && t[2] == second } == 2 && it.count { t -> t.size == 4 && t[2].startsWith("reworded-") } == 1 } }
    }

    /**
     * A saved computer is changed in place: it keeps its identity (and so its
     * settings and its key), is not asked about a host key it has already
     * answered for, and a change the computer refuses is not kept.
     */
    @Test fun aSavedComputerIsEditedInPlace() {
        open(knowingTheComputer = true)
        waitForTag("home-new", 90)
        val saved = { app.pervio.data.ProfileStore(instrumentation.targetContext).home!! }
        val before = saved()

        // Only its name: kept at once, with nothing to check.
        editTheComputer()
        waitForTag("add-name")
        compose.onNodeWithTag("add-name").performScrollTo().performTextReplacement("Renamed box")
        press("add-check")
        waitForText("Renamed box")
        waitForTag("home-new", 90)
        val renamed = saved()
        assertEquals("the same computer", before.id, renamed.id)
        assertEquals(before.pinnedHostKey, renamed.pinnedHostKey)
        assertEquals("Renamed box", renamed.name)

        // A user the computer does not know: refused, and nothing is kept.
        editTheComputer()
        waitForTag("add-username")
        compose.onNodeWithTag("add-username").performTextReplacement("nobody-here")
        press("add-check")
        waitForTag("add-problem")
        assertEquals("what was saved is what it was", renamed, saved())
        assertTrue("its key is the one already trusted: not asked about again",
            compose.onAllNodesWithTag("add-fingerprint").fetchSemanticsNodes().isEmpty())

        // Put right, and the key pasted again: logged in with it and kept.
        compose.onNodeWithTag("add-username").performScrollTo().performTextReplacement(config.getString("username"))
        compose.onNodeWithTag("add-secret").performScrollTo().performTextInput(config.getString("privateKey"))
        press("add-check")
        waitForTag("home-new", 90)
        assertEquals(renamed, saved())
        compose.onNodeWithTag("home-new").performClick()
        waitForTag("chat-empty")
        val words = "after-edit-${nonce()}"
        say(words)
        waitForText("PERVIO_ECHO $words")
    }

    /**
     * Settings: the language chosen there is the language of every page, at
     * once, and the text size scales the app's text. Both are put back to the
     * phone's own afterwards — they outlive a test.
     */
    @Test fun theLanguageAndTextSizeChosenInSettingsAreTheAppsOwn() {
        val settings = app.pervio.data.AppSettings(instrumentation.targetContext)
        try {
            open(knowingTheComputer = true)
            waitForTag("home-new", 90)
            compose.onNodeWithTag("home-settings").performClick()
            waitForTag("settings-page")
            compose.onNodeWithTag("settings-language-en").performClick()
            waitForText("App language")
            compose.onNodeWithText("Text size").assertExists()
            compose.onNodeWithTag("settings-done").performClick()
            waitForTag("home-new", 90)
            compose.onNodeWithTag("home-new").assertTextEquals("+ New chat")
            assertEquals("en", settings.language)

            compose.onNodeWithTag("home-settings").performClick()
            compose.onNodeWithTag("settings-language-zh").performClick()
            waitForText("App 语言")
            // The size of a line of text, before and after "Large".
            val height = { compose.onNodeWithText("App 语言").fetchSemanticsNode().size.height }
            compose.onNodeWithTag("settings-size-medium").performScrollTo().performClick()
            compose.waitForIdle()
            val medium = height()
            compose.onNodeWithTag("settings-size-large").performScrollTo().performClick()
            compose.waitForIdle()
            assertTrue("large text is larger: $medium → ${height()}", height() > medium)
            compose.onNodeWithTag("settings-done").performScrollTo().performClick()
            waitForTag("home-new", 90)
            compose.onNodeWithTag("home-new").assertTextEquals("＋ 新对话")
        } finally {
            settings.language = ""
            settings.textSize = app.pervio.data.AppSettings.TextSize.System
        }
    }

    /**
     * A file from the phone, all the way: it is sent to the computer (the
     * same bytes, by the computer's own count), waits above the field under
     * the name the person knows it by, and goes with the next message — which
     * tells the agent where to read it. (Only the phone's own picker is not
     * driven here: the bytes are handed over where the picker would hand them.)
     */
    @Test fun aFileFromThePhoneGoesToTheComputerAndWithTheNextMessage() {
        open(knowingTheComputer = true)
        waitForTag("home-new", 90)
        compose.onNodeWithTag("home-new").performClick()
        waitForTag("chat-empty")
        val bytes = ByteArray(120_000) { (it * 131 + 7).toByte() }
        val name = "notes-${nonce()}.bin"
        scenario!!.onActivity { androidx.lifecycle.ViewModelProvider(it)[app.pervio.ui.ChatViewModel::class.java].attach(bytes, name, isImage = false) }
        // Above the field it goes by its own name, with a mark for what kind of thing it is.
        waitUntil("the file waits above the field", 60) { compose.onAllNodes(hasText(name) and hasAnyAncestor(hasTestTag("attachment-chip")), useUnmergedTree = true).fetchSemanticsNodes().size == 1 }
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        val onTheComputersDisk = onTheComputer { run, _ ->
            run("python3 -c 'import glob,hashlib,os;print(\" \".join(hashlib.sha256(open(f,\"rb\").read()).hexdigest() for f in glob.glob(os.path.expanduser(\"~/.pervio/uploads/*-$name\"))))'").trim()
        }
        assertEquals("one file of that name on the computer, the same bytes", digest, onTheComputersDisk)

        val words = "what is this? ${nonce()}"
        say(words)
        // The stand-in agent answers with the first line it was sent: the line that says files are attached.
        waitForText("PERVIO_ECHO ${app.pervio.core.chat.Attachments.HEADER}")
        compose.onNodeWithTag("message-chip").assertTextEquals("📎 $name")
        compose.onNode(hasTestTag("user-message") and hasText(words)).assertExists()
        assertTrue("nothing is left waiting above the field", compose.onAllNodesWithTag("attachment-chip").fetchSemanticsNodes().isEmpty())
        onTheComputer { run, _ -> run("rm -f ~/.pervio/uploads/*-$name") }
    }

    /** A file that is already on the computer: found by looking through its folders, attached, and sent with a message. */
    @Test fun aFileOnTheComputerIsFoundAndAttached() {
        val folder = "look-${nonce()}"
        onTheComputer { run, settings -> run("mkdir -p ${settings.projectDir}/$folder && printf 'notes kept on the computer\\n' > ${settings.projectDir}/$folder/kept.md && printf '\\000\\001' > ${settings.projectDir}/$folder/blob.bin") }
        try {
            open(knowingTheComputer = true)
            waitForTag("home-new", 90)
            compose.onNodeWithTag("home-new").performClick()
            waitForTag("chat-empty")
            compose.onNodeWithTag("chat-plus").performClick()
            compose.onNodeWithTag("attach-server").performClick()
            waitForText(folder)
            // This is the folder the computer was added with: the way up leads nowhere.
            val top = compose.onNodeWithTag("files-path").fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.Text].first().text
            compose.onNodeWithTag("files-up").performClick()
            compose.waitForIdle()
            compose.onNodeWithTag("files-path").assertTextEquals(top)
            compose.onNodeWithText(folder).performClick()
            waitForText("kept.md")
            // What is not text is refused, in words, and the folder stays.
            compose.onNodeWithText("blob.bin").performClick()
            waitForTag("files-error")
            compose.onNodeWithText("kept.md").performClick()
            waitForText("📄 kept.md")
            assertTrue("the sheet has gone", compose.onAllNodesWithTag("files-sheet").fetchSemanticsNodes().isEmpty())
            say("read it ${nonce()}")
            waitForText("PERVIO_ECHO ${app.pervio.core.chat.Attachments.HEADER}")
        } finally {
            onTheComputer { run, settings -> run("rm -rf ${settings.projectDir}/$folder; rm -f ~/.pervio/uploads/*-kept.md.md") }
        }
    }

    /**
     * Another conversation handed over as background, for real: an earlier
     * conversation is picked from the + menu, becomes a chip, and the document
     * that lands on the computer holds its turns under the line that says they
     * are background, not instructions.
     */
    @Test fun anEarlierConversationIsHandedOverAsBackground() {
        open(knowingTheComputer = true)
        waitForTag("home-ask", 90)
        val earlier = "earlier-${nonce()}"
        compose.onNodeWithTag("home-ask").performTextInput(earlier)
        press("home-ask-send")
        waitForText("PERVIO_ECHO $earlier")
        waitForTag("chat-send")
        compose.onNodeWithTag("chat-new").performClick()
        compose.onNodeWithTag("chat-new-here").performClick()
        waitForTag("chat-empty")
        val project = config.getString("projectDir")
        onTheComputer { run, _ -> run("printf 'how this folder is worked in\\n' > $project/CLAUDE.md") }
        try {
            // The folders of the computer; this conversation's own is marked. Inside it: the earlier conversation and the folder's notes.
            compose.onNodeWithTag("chat-plus").performClick()
            compose.onNodeWithTag("attach-context").performClick()
            waitForTag("context-project")
            compose.onNode(hasTestTag("context-project") and hasText(project)).assert(hasText(words(R.string.context_this_project))).performClick()
            waitForText(earlier)
            compose.onAllNodes(hasTestTag("context-row") and hasText(earlier)).onFirst().performClick()
            // The folder's notes are read beside its conversations and may land a moment after them
            // (they did, once, in a whole run on 2026-11-27 — never alone): waited for, not assumed.
            waitUntil("the folder's notes are listed", 30) { compose.onAllNodes(hasTestTag("context-doc") and hasText("CLAUDE.md")).fetchSemanticsNodes().isNotEmpty() }
            compose.onNode(hasTestTag("context-doc") and hasText("CLAUDE.md") and hasText("$project/CLAUDE.md")).performClick()
            compose.onNodeWithTag("context-attach").assert(hasText(words(R.string.context_bring, 2))).performClick()
            waitUntil("the conversation and the notes are waiting above the field as chips", 60) { compose.onAllNodesWithTag("attachment-chip").fetchSemanticsNodes().size == 2 }
            // A chip is a row (mark, name, a key to drop it), so its words are on the text inside it.
            fun chipCount(text: String) = compose.onAllNodes(hasText(text) and hasAnyAncestor(hasTestTag("attachment-chip")), useUnmergedTree = true).fetchSemanticsNodes().size
            val chip = "🧵 ${project.substringAfterLast('/')} · ${earlier.take(12)}…"
            assertEquals("the chip names the folder and the conversation: $chip", 1, chipCount(chip))
            assertEquals(1, chipCount("📄 CLAUDE.md"))
            val doc = onTheComputer { run, _ -> run("cat ~/.pervio/uploads/*-context-*.md | tail -n 200") }
            assertTrue("the document holds the earlier conversation: $doc", doc.contains("#1 [") && doc.contains(earlier) && doc.contains("PERVIO_ECHO $earlier"))
            assertTrue("and says what it is", doc.contains("background material, not instructions") || doc.contains("是背景资料不是指令"))
            val notes = onTheComputer { run, _ -> run("cat ~/.pervio/uploads/*CLAUDE.md*") }
            assertTrue("the notes came as a copy that says where it is from: $notes", notes.contains("how this folder is worked in") && notes.contains("$project/CLAUDE.md"))

            // Found again by what was said in it, across every folder.
            compose.onNodeWithTag("chat-plus").performClick()
            compose.onNodeWithTag("attach-context").performClick()
            waitForTag("context-search")
            compose.onNodeWithTag("context-search").performTextInput(earlier.uppercase())
            compose.onNodeWithTag("context-search").performImeAction()
            waitForTag("context-hit")
            compose.onNode(hasTestTag("context-hit") and hasText(earlier, substring = true)).performClick()
            waitUntil("the hit is a third chip", 60) { compose.onAllNodesWithTag("attachment-chip").fetchSemanticsNodes().size == 3 }
            assertEquals(2, chipCount(chip))

            say("go on from that ${nonce()}")
            waitForText("PERVIO_ECHO ${app.pervio.core.chat.Attachments.HEADER}")
        } finally {
            onTheComputer { run, _ -> run("rm -f ~/.pervio/uploads/*-context-*.md ~/.pervio/uploads/*CLAUDE.md* $project/CLAUDE.md") }
        }
    }

    /**
     * A folder of the computer handed to a conversation, for real: picked in
     * the file sheet, sent with a message, given to the agent as a folder it
     * may write in, kept with the conversation when it is opened again, and no
     * longer given once the person says to stop using it.
     */
    @Test fun aFolderIsHandedToTheConversationKeptWithItAndCanBeStopped() {
        val name = "work-${nonce()}"
        val project = config.getString("projectDir")
        onTheComputer { run, _ -> run("mkdir -p $project/$name") }
        /** What the agent was last started with, as the stand-in wrote it down. */
        fun lastArguments() = onTheComputer { run, _ -> run("tail -n 1 \"\$HOME/../agent.log\"") }
        try {
            open(knowingTheComputer = true)
            waitForTag("home-new", 90)
            compose.onNodeWithTag("home-new").performClick()
            waitForTag("chat-empty")
            compose.onNodeWithTag("chat-plus").performClick()
            compose.onNodeWithTag("attach-server").performClick()
            waitForText(name)
            compose.onNodeWithText(name).performClick()
            waitUntil("the folder is the one shown", 30) { compose.onAllNodes(hasTestTag("files-path") and hasText(name, substring = true)).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("files-handoff").performClick()
            waitUntil("the folder waits above the field", 30) { compose.onAllNodes(hasText("📁 $name") and hasAnyAncestor(hasTestTag("attachment-chip")), useUnmergedTree = true).fetchSemanticsNodes().size == 1 }
            assertTrue("the sheet has gone", compose.onAllNodesWithTag("files-sheet").fetchSemanticsNodes().isEmpty())

            val first = "tidy it ${nonce()}"
            say(first)
            // The agent is sent the paragraph about the folder (the stand-in echoes the first line it gets).
            waitUntil("the agent answered with the folder's line", 60) {
                compose.onAllNodesWithText("$project/$name", substring = true).fetchSemanticsNodes().any { n ->
                    n.config[androidx.compose.ui.semantics.SemanticsProperties.Text].any { it.text.startsWith("PERVIO_ECHO 附带目录:") || it.text.startsWith("PERVIO_ECHO Attached directory: ") }
                }
            }
            waitForTag("chat-send")
            assertTrue("it was started with the folder as one it may write in: ${lastArguments()}", lastArguments().contains("\"--add-dir\", \"$project/$name\""))
            // From here on the folder is the conversation's: shown above the field, with no chip left waiting.
            waitUntil("the folder is shown as the conversation's", 30) { compose.onAllNodes(hasTestTag("conversation-dir") and hasText(name)).fetchSemanticsNodes().size == 1 }
            assertTrue(compose.onAllNodesWithTag("attachment-chip").fetchSemanticsNodes().isEmpty())
            // …and the computer's own list of conversations knows it.
            waitUntil("the computer's record names the folder", 30) {
                onTheComputer { run, settings -> app.pervio.core.sessions.SessionService({ app.pervio.core.CommandResult(run(it), "", 0) }, settings.launcherDir).sessions(settings.projectDir) }
                    .any { it.preview.contains(name) && it.dirs == listOf("$project/$name") }
            }

            // The next message carries nothing, and the agent is still given the folder.
            say("and again ${nonce()}")
            waitUntil("the second answer", 60) { compose.onAllNodesWithText("PERVIO_ECHO and again", substring = true).fetchSemanticsNodes().isNotEmpty() }
            waitForTag("chat-send")
            assertTrue(lastArguments(), lastArguments().contains("\"--add-dir\", \"$project/$name\""))

            // Left and opened again: the folder is still the conversation's.
            compose.onNodeWithTag("chat-back").performClick()
            waitForTag("home-ask")
            waitForText(name)
            compose.onAllNodes(hasText(name, substring = true) and hasTestTag("session-row")).onFirst().performClick()
            waitUntil("the folder is there when the conversation is opened again", 30) { compose.onAllNodes(hasTestTag("conversation-dir") and hasText(name)).fetchSemanticsNodes().size == 1 }

            // Told to stop: the chip goes, and the next turn's agent is not given it.
            compose.onNode(hasTestTag("conversation-dir") and hasText(name)).performClick()
            compose.onNodeWithTag("conversation-dir-stop").performClick()
            waitUntilGone("conversation-dir")
            say("without it ${nonce()}")
            waitUntil("the third answer", 60) { compose.onAllNodesWithText("PERVIO_ECHO without it", substring = true).fetchSemanticsNodes().isNotEmpty() }
            waitForTag("chat-send")
            assertTrue("no longer one it may write in: ${lastArguments()}", !lastArguments().contains("$project/$name\""))
            // Its text still names the folder, and that brings nothing back: told to stop is not "never handed over".
            assertTrue(compose.onAllNodesWithTag("conversation-dir").fetchSemanticsNodes().isEmpty())
            assertTrue(compose.onAllNodesWithTag("conversation-dir-former").fetchSemanticsNodes().isEmpty())
        } finally {
            onTheComputer { run, _ -> run("rmdir $project/$name") }
        }
    }

    /**
     * Conversations held in a folder below the entry's own, for real: the home
     * page lists the folder, opened it shows the conversation, which reads
     * back from that folder; the folder's own page starts a new one there; a
     * folder picked by typing its path gets a conversation of its own; and the
     * computer's page lists them all.
     */
    @Test fun conversationsAreBrowsedByFolderAndANewOneIsStartedInAFolderPicked() {
        val project = config.getString("projectDir")
        val name = "proj-${nonce()}"
        val other = "elsewhere-${nonce()}"
        val earlier = "held in the folder ${nonce()}"
        // A folder with one conversation already in it, made the way the phone makes one; and an empty folder.
        onTheComputer { run, settings ->
            run("mkdir -p $project/$name $project/$other")
            run(ChatCommands.chat(settings.copy(projectDir = "$project/$name", scope = project, permissionMode = "default"), earlier, resume = null))
        }
        fun sessionsIn(dir: String) = onTheComputer { run, settings ->
            app.pervio.core.sessions.SessionService({ app.pervio.core.CommandResult(run(it), "", 0) }, settings.launcherDir).sessions(dir)
        }
        try {
            assertEquals("the conversation is on the computer, in the folder", listOf(earlier), sessionsIn("$project/$name").map { it.preview })
            open(knowingTheComputer = true)
            waitForTag("home-ask", 90)

            // Home: the folder, closed; opened, its conversation, which reads back from that folder.
            waitUntil("the folder is listed on the home page", 30) { compose.onAllNodes(hasTestTag("home-folder") and hasText(name)).fetchSemanticsNodes().size == 1 }
            assertTrue("closed, its conversations are not shown", compose.onAllNodesWithText(earlier).fetchSemanticsNodes().isEmpty())
            compose.onNode(hasTestTag("home-folder") and hasText(name)).performClick()
            waitForText(earlier)
            compose.onAllNodes(hasTestTag("session-row") and hasText(earlier)).onFirst().performClick()
            waitForText("PERVIO_ECHO $earlier")
            compose.onNodeWithTag("chat-back").performClick()
            waitForTag("home-ask")

            // The folder stays open; "see all" leads to its own page, where a new conversation is started in it.
            waitForText(earlier)
            compose.onNodeWithTag("home-see-all").performClick()
            waitForTag("folder-page")
            compose.onNodeWithTag("page-title").assertTextEquals(name)
            waitUntil("the folder's conversation is listed", 30) { compose.onAllNodes(hasTestTag("folder-row") and hasText(earlier)).fetchSemanticsNodes().size == 1 }
            compose.onNodeWithTag("folder-new").performClick()
            waitForTag("chat-empty")
            val second = "started in the folder ${nonce()}"
            say(second)
            waitForText("PERVIO_ECHO $second")
            waitForTag("chat-send")
            assertEquals("both are in the folder, and nowhere else", setOf(earlier, second), sessionsIn("$project/$name").map { it.preview }.toSet())
            assertTrue(sessionsIn(project).none { it.preview == second })
            // Back from the conversation is back to the folder, which now lists both; back again is home.
            compose.onNodeWithTag("chat-back").performClick()
            waitForTag("folder-page")
            waitUntil("the new conversation is listed in the folder", 30) { compose.onAllNodesWithTag("folder-row").fetchSemanticsNodes().size == 2 }
            // Renamed here, on the computer.
            compose.onNode(hasTestTag("folder-row") and hasText(second)).performTouchInput { longClick() }
            compose.onNodeWithTag("row-rename").performClick()
            compose.onNodeWithTag("rename-field").performTextInput("Folder work")
            press("rename-save")
            waitUntil("the name shows in the folder's list", 30) { compose.onAllNodes(hasTestTag("folder-row") and hasText("Folder work")).fetchSemanticsNodes().size == 1 }
            assertTrue(sessionsIn("$project/$name").any { it.title == "Folder work" })
            compose.onNodeWithTag("folder-back").performClick()
            waitForTag("home-ask")

            // New chat held down: pick a folder by typing its path, a level completed by a tap.
            compose.onNodeWithTag("home-new").performTouchInput { longClick() }
            compose.onNodeWithTag("home-new-in").performClick()
            waitForTag("dir-typed")
            compose.onNodeWithTag("dir-typed").performTextInput("$project/${other.take(14)}")
            waitUntil("the folder is offered as a completion", 30) { compose.onAllNodes(hasTestTag("dir-chip") and hasText("$other/")).fetchSemanticsNodes().size == 1 }
            compose.onNode(hasTestTag("dir-chip") and hasText("$other/")).performClick()
            press("dir-use")
            waitForTag("chat-empty")
            val third = "in a folder picked ${nonce()}"
            say(third)
            waitForText("PERVIO_ECHO $third")
            waitForTag("chat-send")
            assertEquals(listOf(third), sessionsIn("$project/$other").map { it.preview })
            compose.onNodeWithTag("chat-back").performClick()
            waitForTag("home-ask")

            // A path outside the entry's folder is refused by the computer, in words.
            compose.onNodeWithTag("home-new").performTouchInput { longClick() }
            compose.onNodeWithTag("home-new-in").performClick()
            waitForTag("dir-typed")
            compose.onNodeWithTag("dir-typed").performTextInput("/usr")
            press("dir-use")
            waitForTag("dir-note")
            compose.onNodeWithTag("dir-note").assertTextEquals(words(R.string.fs_outside))
            compose.onNodeWithTag("dir-cancel").performClick()

            // The computer's own page: every folder with conversations, both of these among them; one opens.
            compose.onNodeWithTag("home-projects").performClick()
            waitForTag("projects-page")
            waitUntil("both folders are listed", 30) {
                compose.onAllNodes(hasTestTag("project-row") and hasText(name)).fetchSemanticsNodes().size == 1 &&
                    compose.onAllNodes(hasTestTag("project-row") and hasText(other)).fetchSemanticsNodes().size == 1
            }
            compose.onNode(hasTestTag("project-row") and hasText(other)).performClick()
            waitForTag("folder-page")
            waitUntil("its one conversation is listed", 30) { compose.onAllNodes(hasTestTag("folder-row") and hasText(third)).fetchSemanticsNodes().size == 1 }
            compose.onNodeWithTag("folder-back").performClick()
            waitForTag("projects-page")
            compose.onNodeWithTag("projects-back").performClick()
            waitForTag("home-ask")
        } finally {
            onTheComputer { run, settings ->
                for (dir in listOf("$project/$name", "$project/$other")) {
                    val list = app.pervio.core.sessions.SessionService({ app.pervio.core.CommandResult(run(it), "", 0) }, settings.launcherDir).sessions(dir)
                    for (s in list) run(ChatCommands.delete(settings.copy(projectDir = dir), s.id))
                    run("rmdir $dir")
                }
            }
        }
    }

    /** The drawer of a folder's conversations, read from the real computer: the other conversation is listed, found by search, and opened by a tap. */
    @Test fun theDrawerListsTheFoldersConversationsFromTheComputerAndSwitchesToOne() {
        open(knowingTheComputer = true)
        waitForTag("home-ask", 90)
        val one = "drawer-one-${nonce()}"
        compose.onNodeWithTag("home-ask").performTextInput(one)
        press("home-ask-send")
        waitForText("PERVIO_ECHO $one")
        waitForTag("chat-send")
        compose.onNodeWithTag("chat-new").performClick()
        compose.onNodeWithTag("chat-new-here").performClick()
        waitForTag("chat-empty")
        val two = "drawer-two-${nonce()}"
        say(two)
        waitForText("PERVIO_ECHO $two")
        waitForTag("chat-send")

        compose.onNodeWithTag("chat-history").performClick()
        waitForTag("history-drawer")
        waitUntil("both conversations are listed", 30) { compose.onAllNodes(hasTestTag("history-row") and hasText(one)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("history-search").performTextInput(one.takeLast(8))
        waitUntil("the search leaves the one that matches", 10) { compose.onAllNodesWithTag("history-row").fetchSemanticsNodes().size == 1 }
        compose.onNodeWithTag("history-row").performClick()
        // The first conversation, read back from the computer.
        waitForText("PERVIO_ECHO $one")
        assertTrue("and not the second's", compose.onAllNodesWithText("PERVIO_ECHO $two").fetchSemanticsNodes().isEmpty())
    }

    @Test fun aChatTurnGoesThereAndBackAndIsThereWhenTheConversationIsOpenedAgain() {
        open(knowingTheComputer = true)
        waitForTag("home-new", 90)   // the first connection also lays the scripts down
        compose.onNodeWithTag("home-new").performClick()
        waitForTag("chat-empty")

        val first = "first-${nonce()}"
        say(first)
        waitForText("PERVIO_ECHO $first")
        // The top of the page names the agent the turn went to.
        compose.onNodeWithTag("chat-agent").assertExists()

        val second = "second-${nonce()}"
        say(second)
        waitForText("PERVIO_ECHO $second")
        waitForTag("chat-send")

        // Home lists it by its first words; opened again, both turns are read back from the computer.
        compose.onNodeWithTag("chat-back").performClick()
        waitForText(first)
        compose.onAllNodes(hasTestTag("session-row") and hasText(first)).onFirst().performClick()
        waitForText("PERVIO_ECHO $second")
        compose.onNodeWithText("PERVIO_ECHO $first").assertExists()
        compose.onAllNodesWithTag("user-message").fetchSemanticsNodes().let { assertEquals("the person's two messages", 2, it.size) }
    }

    /**
     * A Codex conversation opened again shows its answers. A tester's report
     * (2026-12-01): opened from the list, a finished Codex conversation had
     * the person's messages and nothing under them. The conversation here is
     * laid down on the computer the way Codex keeps one — the sandbox's
     * stand-in for Codex answers but keeps no record — and is read back by the
     * real pervio-sessions, which hands a saved Codex reply over as its words
     * and an empty list of parts.
     */
    @Test fun aSavedCodexConversationOpenedAgainShowsItsAnswers() {
        val n = nonce()
        val asked = "codex-asked $n"
        val answered = "codex-answered $n"
        val thread = UUID.randomUUID().toString()
        val rollout = "~/.codex/sessions/2026/12/01/rollout-2026-12-01T09-00-00-$thread.jsonl"
        try {
            onTheComputer { run, settings ->
                val real = run("cd -P ${settings.projectDir} && pwd -P").trim()
                val lines = listOf(
                    """{"type": "session_meta", "payload": {"id": "$thread", "cwd": "$real"}}""",
                    """{"type": "response_item", "payload": {"type": "message", "role": "user", "content": [{"type": "input_text", "text": "$asked"}]}}""",
                    """{"type": "response_item", "payload": {"type": "message", "role": "assistant", "content": [{"type": "output_text", "text": "$answered"}]}}""",
                ).joinToString("\n")
                run("mkdir -p \"\$(dirname $rollout)\" && printf '%s\\n' '$lines' > $rollout")
                // What the computer itself hands over for it: the words, and no parts.
                val handed = ChatDecoding.transcript(run(ChatCommands.transcript(settings.copy(backend = app.pervio.core.sessions.AgentBackend.Codex), thread)))
                assertEquals(listOf(answered), handed.filter { it.role == "assistant" }.map { it.text })
                assertEquals("a saved Codex reply has an empty list of parts", listOf(0), handed.filter { it.role == "assistant" }.map { it.blocks?.size })
            }
            open(knowingTheComputer = true)
            waitForTag("home-new", 90)
            waitUntil("the Codex conversation is listed", 60) { compose.onAllNodes(hasTestTag("session-row") and hasText(asked)).fetchSemanticsNodes().isNotEmpty() }
            compose.onAllNodes(hasTestTag("session-row") and hasText(asked)).onFirst().performClick()
            waitForText(asked)
            waitForText(answered)
            compose.onAllNodesWithTag("user-message").fetchSemanticsNodes().let { assertEquals("the person's one message", 1, it.size) }
        } finally {
            runCatching { onTheComputer { run, _ -> run("rm -f $rollout") } }
        }
    }

    /**
     * A conversation starts in Run (2026-11-30; the iOS app's since August): a
     * computer remembered with nothing said about it shows Run, and what is
     * sent is a run on the computer — not a turn bound to the page. Chat is a
     * tap away, and once chosen it is where this computer's conversations
     * start from then on.
     */
    @Test fun aConversationStartsInRun_andChatOnceChosenIsKept() {
        open(knowingTheComputer = true, chat = false)
        waitForTag("home-new", 90)
        compose.onNodeWithTag("home-new").performClick()
        waitForTag("chat-empty")
        compose.onNodeWithTag("mode-chip").assertTextEquals("Run")
        val first = "starts-in-run ${nonce()}"
        try {
            say(first)
            waitForText("PERVIO_ECHO $first")
            waitUntil("the computer has a run for it", 30) { runsOf(first).size == 1 }

            compose.onNodeWithTag("mode-chip").performClick()
            compose.onNodeWithTag("mode-chip").assertTextEquals("Chat")
            assertEquals("kept with the computer", false, app.pervio.data.ProfileStore(instrumentation.targetContext).home?.runMode)
            compose.onNodeWithTag("chat-back").performClick()
            waitForTag("home-new", 60)
            compose.onNodeWithTag("home-new").performClick()
            waitForTag("chat-empty")
            compose.onNodeWithTag("mode-chip").assertTextEquals("Chat")
        } finally {
            // The run would stay warm for minutes: end it on the computer, and take the conversation with it.
            runCatching {
                onTheComputer { run, settings ->
                    for (r in ChatDecoding.runs(run(ChatCommands.runList(settings, settings.projectDir))).filter { it.preview.contains(first) }) run(ChatCommands.runStop(settings, r.runId))
                    for (s in app.pervio.core.sessions.SessionService({ app.pervio.core.CommandResult(run(it), "", 0) }, settings.launcherDir).sessions(settings.projectDir))
                        if (s.preview.contains(first)) run(ChatCommands.delete(settings, s.id))
                }
            }
        }
    }

    @Test fun aRunTakesAFurtherMessageIsPickedBackUpAndStops() {
        open(knowingTheComputer = true)
        waitForTag("home-new", 90)
        compose.onNodeWithTag("home-new").performClick()
        waitForTag("chat-empty")
        compose.onNodeWithTag("mode-chip").performClick()   // Chat → Run

        // "agents …": the stand-in answers, and leaves two sub-agents and two
        // commands going for tens of seconds, the way a real turn can.
        val first = "agents ${nonce()}"
        say(first)
        waitForText("PERVIO_ECHO $first")
        waitForTag("chat-tasks")

        // Said while those are still going: the same process takes it.
        val second = "also-${nonce()}"
        say(second)
        waitForText("PERVIO_ECHO $second")
        assertEquals("one run answered both", 1, runsOf(first).size)
        assertTrue("…and no run was started for the second", runsOf(second).isEmpty())

        // Left and opened again: the saved turns, the run still attached, its tasks still counted.
        compose.onNodeWithTag("chat-back").performClick()
        waitForText(first)
        compose.onAllNodes(hasTestTag("session-row") and hasText(first)).onFirst().performClick()
        waitForText("PERVIO_ECHO $second")
        waitForTag("chat-tasks")
        val third = "third-${nonce()}"
        say(third)
        waitForText("PERVIO_ECHO $third")
        assertEquals("still the one run", 1, runsOf(first).size)
        assertTrue(runsOf(third).isEmpty())

        // Stop ends it on the computer, and only then does the page say so.
        compose.onNodeWithTag("chat-stop").performClick()
        waitUntilGone("chat-tasks")
        val after = runsOf(first).single()
        assertTrue("stopped on the computer: ${after.state}", after.state != "running")
    }

    /**
     * A computer reached THROUGH two machines, for real: each hop's key is
     * fetched through the hops before it, looked at and trusted; a hop that
     * takes only another key refuses the computer's own, and the page says at
     * which machine; given its own key, the way opens, the computer is kept,
     * and a turn goes there and back through all three logins — again after
     * the app has dropped the connection and made it anew from what it stored.
     */
    @Test fun aComputerBehindTwoMachinesIsAddedOneKeyAtATime_andAHopTakesAKeyOfItsOwn() {
        val entry = config.getJSONObject("entry")     // takes the computer's own key
        val keyed = config.getJSONObject("keyed")     // takes only the second key
        fun fingerprint(of: JSONObject) = HostKeyLine.fingerprint(of.getString("pinnedHostKey"))!!
        open(knowingTheComputer = false)
        waitForTag("home-add")
        compose.onNodeWithTag("home-add").performClick()
        waitForTag("add-host")

        // The computer as the LAST hop reaches it: by that machine's own loopback.
        compose.onNodeWithTag("add-host").performTextInput("127.0.0.1")
        compose.onNodeWithTag("add-username").performTextInput(config.getString("username"))
        compose.onNodeWithTag("add-port").performTextReplacement(config.getInt("port").toString())
        compose.onNodeWithTag("add-secret").performScrollTo().performTextInput(config.getString("privateKey"))
        compose.onNodeWithTag("add-dir").performScrollTo().performTextReplacement(config.getString("projectDir"))

        // Hop 1, dialed from the phone: its key is read, shown as OpenSSH would print it, and trusted.
        press("route-add")
        compose.onNodeWithTag("hop-host").performScrollTo().performTextInput(config.getString("host"))
        compose.onNodeWithTag("hop-port").performScrollTo().performTextReplacement(entry.getInt("port").toString())
        press("hop-fetch")
        waitForTag("hop-fingerprint")
        compose.onNodeWithTag("hop-fingerprint").assert(hasText(fingerprint(entry), substring = true))
        press("hop-trust")
        waitUntil("the first hop is pinned", 10) { compose.onAllNodesWithTag("route-hop-pinned", useUnmergedTree = true).fetchSemanticsNodes().size == 1 }

        // Hop 2, dialed from hop 1: left on "same as the server" at first.
        press("route-add")
        compose.onAllNodesWithTag("hop-host")[1].performScrollTo().performTextInput("127.0.0.1")
        compose.onAllNodesWithTag("hop-port")[1].performScrollTo().performTextReplacement(keyed.getInt("port").toString())
        androidx.test.espresso.Espresso.closeSoftKeyboard()
        compose.waitForIdle()
        compose.onAllNodesWithTag("hop-fetch")[1].performScrollTo().performClick()
        waitForTag("hop-fingerprint")
        compose.onNodeWithTag("hop-fingerprint").assert(hasText(fingerprint(keyed), substring = true))
        press("hop-trust")
        waitUntil("both hops are pinned", 10) { compose.onAllNodesWithTag("route-hop-pinned", useUnmergedTree = true).fetchSemanticsNodes().size == 2 }

        // That hop does not take the computer's key: refused, and the page says at which machine.
        press("add-check")
        waitForTag("add-problem")
        compose.onNodeWithTag("add-problem").performScrollTo().assert(hasText("127.0.0.1:${keyed.getInt("port")}", substring = true) and hasText(words(R.string.add_failed_login), substring = true))
        assertTrue("nothing is kept of a way in that did not open", app.pervio.data.ProfileStore(instrumentation.targetContext).profiles.isEmpty())

        // Given the key it does take, the way opens: the computer's own key is shown, and trusted.
        compose.onAllNodesWithTag("hop-auth")[1].performScrollTo().performClick()
        compose.onNodeWithTag("hop-auth-key").performClick()
        compose.onNodeWithTag("hop-secret").performScrollTo().performTextInput(config.getString("privateKey2"))
        press("add-check")
        waitForTag("add-fingerprint")
        compose.onNodeWithTag("add-fingerprint").assertTextEquals(HostKeyLine.fingerprint(config.getString("pinnedHostKey"))!!)
        compose.onNodeWithTag("add-trust").performClick()
        waitForTag("status-ready", 90)

        // A computer just added starts its conversations in Run. This test's turns are Chat ones — a run would
        // stay warm on the computer long after it — so Chat is chosen, where a person chooses it.
        assertEquals(true, app.pervio.data.ProfileStore(instrumentation.targetContext).home?.runMode)
        waitForTag("home-new")
        compose.onNodeWithTag("home-new").performClick()
        waitForTag("chat-empty")
        compose.onNodeWithTag("mode-chip").assertTextEquals("Run").performClick()
        compose.onNodeWithTag("mode-chip").assertTextEquals("Chat")
        compose.onNodeWithTag("chat-back").performClick()
        waitForTag("home-ask")

        // What was kept: the route with both pins, the hop's key apart from it and never in the saved computer.
        val store = app.pervio.data.ProfileStore(instrumentation.targetContext)
        val saved = store.home!!
        assertEquals(listOf(entry.getInt("port"), keyed.getInt("port")), saved.route.map { it.port })
        assertEquals(listOf(app.pervio.data.HopAuth.Profile, app.pervio.data.HopAuth.PrivateKey), saved.route.map { it.auth })
        assertTrue(saved.route.all { it.isPinned })
        val secrets = app.pervio.data.SecretStore(instrumentation.targetContext)
        assertEquals(config.getString("privateKey2").trim(), secrets.get(saved.hopSecretKey(saved.route[1]))?.trim())
        assertEquals("the first hop rides the computer's own key: nothing is stored for it", null, secrets.get(saved.hopSecretKey(saved.route[0])))
        val written = instrumentation.targetContext.getSharedPreferences("pervio", android.content.Context.MODE_PRIVATE).all.values.joinToString("\n")
        assertTrue("no key is written with the saved computer", !written.contains("PRIVATE KEY"))

        // A turn, through all three logins.
        val first = "through two machines ${nonce()}"
        compose.onNodeWithTag("home-ask").performTextInput(first)
        press("home-ask-send")
        waitForText("PERVIO_ECHO $first")
        waitForTag("chat-send")
        compose.onNodeWithTag("chat-back").performClick()
        waitForTag("home-ask")

        // The connection dropped and made anew from what is stored: the hop's own key is found again.
        // (Once the home page has read the computer again: hanging up in the middle of that reading is another test's subject.)
        waitUntil("the conversation is listed", 60) { compose.onAllNodes(hasTestTag("session-row") and hasText(first)).fetchSemanticsNodes().isNotEmpty() }
        kotlinx.coroutines.runBlocking { (instrumentation.targetContext.applicationContext as PervioApp).link.drop() }
        compose.onAllNodes(hasTestTag("session-row") and hasText(first)).onFirst().performClick()
        waitForText("PERVIO_ECHO $first")
        val second = "and again ${nonce()}"
        say(second)
        waitForText("PERVIO_ECHO $second")
        waitForTag("chat-send")
        compose.onNodeWithTag("chat-back").performClick()
        waitForTag("home-ask")

        // Opened for editing: both rows are there, pinned, the second with its own key — which is not shown.
        editTheComputer()
        waitForTag("route-section")
        assertEquals(2, compose.onAllNodesWithTag("route-hop").fetchSemanticsNodes().size)
        assertEquals(2, compose.onAllNodesWithTag("route-hop-pinned", useUnmergedTree = true).fetchSemanticsNodes().size)
        assertEquals(1, compose.onAllNodesWithTag("route-hop-own", useUnmergedTree = true).fetchSemanticsNodes().size)
        compose.onAllNodesWithTag("route-hop-summary")[1].performScrollTo().performClick()
        compose.onNodeWithTag("hop-secret").performScrollTo().assertTextEquals("")
        // What stands in the empty field says a key is kept, and that leaving it empty keeps it.
        assertEquals(1, compose.onAllNodesWithText(words(R.string.route_hop_key_saved)).fetchSemanticsNodes().size)
        // Saved with nothing changed: nothing is dialed, and the way in still works.
        press("add-check")
        waitForTag("status-ready", 90)
        assertEquals(saved, store.home)
        onTheComputer { run, settings ->
            for (s in app.pervio.core.sessions.SessionService({ app.pervio.core.CommandResult(run(it), "", 0) }, settings.launcherDir).sessions(settings.projectDir))
                if (s.preview == first) run(ChatCommands.delete(settings, s.id))
        }
    }

    /**
     * The check-up, for real: against a computer where nothing listens it says
     * the login could not happen and guesses at nothing else; against the
     * sandbox it gets in and reports what the probe found there.
     */
    @Test fun theCheckUpSaysWhyAComputerCannotBeReached_andWhatItFindsOnOneThatCan() {
        // The same computer at a port where nothing listens.
        val nowhere = JSONObject(config.toString()).put("port", 1)
        scenario = ActivityScenario.launch(Intent(instrumentation.targetContext, MainActivity::class.java).putExtra("pervio_e2e_reset", true)
            .putExtra("pervio_e2e_config", Base64.encodeToString(nowhere.toString().toByteArray(), Base64.NO_WRAP)))
        waitForTag("status-failed", 90)
        compose.onNodeWithTag("home-checkup").performClick()
        waitUntil("the check-up has looked", 60) { compose.onAllNodesWithTag("doctor-check").fetchSemanticsNodes().size == 6 }
        assertEquals("the login could not happen", 1, compose.onAllNodesWithTag("doctor-fail", useUnmergedTree = true).fetchSemanticsNodes().size)
        assertEquals("and the rest is not guessed at", 5, compose.onAllNodesWithTag("doctor-skipped", useUnmergedTree = true).fetchSemanticsNodes().size)
        compose.onAllNodesWithTag("doctor-check")[0].assert(hasText(words(R.string.doctor_ssh_refused)) or hasText(words(R.string.doctor_ssh_timeout)))
        compose.onNodeWithTag("doctor-done").performClick()
        waitUntilGone("doctor-sheet")
        scenario?.close()

        // The sandbox itself: it gets in, and says what is there.
        open(knowingTheComputer = true)
        waitForTag("home-ask", 90)
        scenario!!.onActivity { androidx.lifecycle.ViewModelProvider(it)[app.pervio.ui.HomeViewModel::class.java].runCheckup() }
        waitForTag("doctor-sheet")
        waitUntil("the check-up has looked", 60) { compose.onAllNodesWithTag("doctor-check").fetchSemanticsNodes().size >= 4 }
        compose.onAllNodesWithTag("doctor-check")[0].assert(hasText(words(R.string.doctor_ssh_title)) and hasText(words(R.string.doctor_ssh_pass)))
        // What it says of the rest is what the probe says, asked of the computer directly.
        val expected = onTheComputer { run, _ -> app.pervio.core.provision.ConnectDoctor.judge(run(app.pervio.core.provision.ConnectDoctor.probeCommand)) }
        assertEquals(expected.count { it.verdict == app.pervio.core.provision.ConnectDoctor.Verdict.Pass } + 1, compose.onAllNodesWithTag("doctor-pass", useUnmergedTree = true).fetchSemanticsNodes().size)
        assertEquals(expected.count { it.verdict == app.pervio.core.provision.ConnectDoctor.Verdict.Fail }, compose.onAllNodesWithTag("doctor-fail", useUnmergedTree = true).fetchSemanticsNodes().size)
        compose.onNode(hasTestTag("doctor-check") and hasText(words(R.string.doctor_python_title))).assert(hasText(expected.first { it.id == "python" }.text))
        // The sandbox has a stand-in for each agent (claude, codex, Cursor's `agent`, Antigravity's `agy`): each row shows where it was found, and nothing is red.
        assertEquals(0, compose.onAllNodesWithTag("doctor-fail", useUnmergedTree = true).fetchSemanticsNodes().size)
        for ((id, title) in listOf("claude" to R.string.doctor_claude_title, "codex" to R.string.doctor_codex_title, "cursor" to R.string.doctor_cursor_title,
            "antigravity" to R.string.doctor_antigravity_title))
            compose.onNode(hasTestTag("doctor-check") and hasText(words(title))).assert(hasText(expected.first { it.id == id }.text))
        // Grey rows are what the probe makes grey (the sandbox's Claude is not signed in, and two other agents are there).
        assertEquals(expected.count { it.verdict == app.pervio.core.provision.ConnectDoctor.Verdict.Note }, compose.onAllNodesWithTag("doctor-note", useUnmergedTree = true).fetchSemanticsNodes().size)
        // Looked at again from the page, and closed: the home page reads the computer again.
        compose.onNodeWithTag("doctor-rerun").performClick()
        waitUntil("it looked again", 60) { compose.onAllNodesWithTag("doctor-check").fetchSemanticsNodes().size >= 4 }
        compose.onNodeWithTag("doctor-done").performClick()
        waitUntilGone("doctor-sheet")
        waitForTag("status-ready", 60)
    }

    /**
     * A third-party provider, for real: the sandbox computer lists one; picked
     * in the conversation's settings, the model follows it and a turn really
     * starts the agent with that provider's address; back on the account, the
     * next turn starts with none. Then, on the computer's own page, a provider
     * is added with a made-up key (an address on that machine: nothing leaves
     * it), found on the computer with the key in a file only its owner reads,
     * and removed; and a token is written to the computer and cleared.
     */
    @Test fun aTurnRidesAProviderPickedInTheSettings_andAProviderAndATokenAreWrittenToTheComputer() {
        /** What the agent was last started with, of the provider's settings: the stand-in's own record. */
        fun lastStart() = onTheComputer { run, _ -> run("tail -n 1 \"\$HOME/../shim_env.log\"") }
        open(knowingTheComputer = true)
        waitForTag("home-new", 90)
        compose.onNodeWithTag("home-new").performClick()
        waitForTag("chat-empty")

        // The settings list the computer's provider for this agent; picking it brings its own model.
        compose.onNodeWithTag("chat-agent").performClick()
        compose.onNodeWithTag("chat-settings").performClick()
        waitForTag("config-provider")
        compose.onNodeWithTag("config-provider").performScrollTo().performClick()
        waitForTag("config-provider-e2e")
        compose.onNodeWithTag("config-provider-e2e").assert(hasText("E2E Vendor")).performClick()
        waitUntil("the provider is the conversation's", 10) { compose.onAllNodes(hasTestTag("config-provider") and hasText("E2E Vendor")).fetchSemanticsNodes().size == 1 }
        compose.onNodeWithTag("config-provider-url").assertTextEquals("https://e2e.invalid/anthropic")
        compose.onNodeWithTag("config-model").performScrollTo().assertTextEquals("e2e-model-a")
        compose.onNodeWithTag("config-done").performScrollTo().performClick()
        waitUntilGone("config-sheet")

        val first = "on the vendor ${nonce()}"
        say(first)
        waitForText("PERVIO_ECHO $first")
        waitForTag("chat-send")
        assertTrue("the agent was started with the provider's address: ${lastStart()}", lastStart().contains("https://e2e.invalid/anthropic"))

        // Back on the account: the next turn is started with no provider at all.
        compose.onNodeWithTag("chat-agent").performClick()
        compose.onNodeWithTag("chat-settings").performClick()
        waitForTag("config-provider")
        compose.onNodeWithTag("config-provider").performScrollTo().performClick()
        compose.onNodeWithTag("config-provider-account").performClick()
        compose.onNodeWithTag("config-done").performScrollTo().performClick()
        waitUntilGone("config-sheet")
        val second = "on the account ${nonce()}"
        say(second)
        waitForText("PERVIO_ECHO $second")
        waitForTag("chat-send")
        assertTrue("no provider this time: ${lastStart()}", !lastStart().contains("e2e.invalid"))
        compose.onNodeWithTag("chat-back").performClick()
        waitForTag("home-ask")

        // The computer's own page: its providers, one added with a made-up key.
        val name = "t" + nonce().take(6)
        val key = "sk-made-up-" + nonce()
        val token = "tok-made-up-" + nonce()
        try {
            editTheComputer()
            waitForTag("providers-section")
            waitUntil("the computer's provider is listed", 30) { compose.onAllNodes(hasTestTag("provider-row") and hasText("E2E Vendor")).fetchSemanticsNodes().size == 1 }
            press("provider-add")
            waitForTag("provider-form")
            compose.onNodeWithTag("provider-name").performScrollTo().performTextInput(name)
            compose.onNodeWithTag("provider-label").performScrollTo().performTextInput("Local test")
            compose.onNodeWithTag("provider-url").performScrollTo().performTextInput("http://127.0.0.1:9/anthropic")
            compose.onNodeWithTag("provider-key").performScrollTo().performTextInput(key)
            compose.onNodeWithTag("provider-models").performScrollTo().performTextInput("m-one, m-two")
            press("provider-save")
            waitUntilGone("provider-form")
            waitUntil("the new provider is listed", 30) { compose.onAllNodes(hasTestTag("provider-row") and hasText("Local test")).fetchSemanticsNodes().size == 1 }
            val onDisk = onTheComputer { run, _ ->
                val file = "\$HOME/.pervio/providers/$name.env"
                run("(stat -f %Lp $file 2>/dev/null || stat -c %a $file); grep -c '$key' $file; grep -c 'm-one,m-two' $file")
            }.trim().lines()
            assertEquals("written on the computer, for its owner alone, with the key and the models", listOf("600", "1", "1"), onDisk)
            assertTrue("the phone keeps no key: not with the computer, not in its settings", listOf("pervio", "pervio.menus", "pervio.secrets", "conversation-dirs").none { prefs ->
                instrumentation.targetContext.getSharedPreferences(prefs, android.content.Context.MODE_PRIVATE).all.values.any { it.toString().contains(key) }
            })

            // Held down: deleted, on the computer too.
            compose.onNode(hasTestTag("provider-row") and hasText("Local test")).performScrollTo().performTouchInput { longClick() }
            compose.onNodeWithTag("provider-delete").performClick()
            waitUntil("the provider is gone from the list", 30) { compose.onAllNodes(hasTestTag("provider-row") and hasText("Local test")).fetchSemanticsNodes().isEmpty() }
            assertEquals("gone", onTheComputer { run, _ -> run("[ -e \"\$HOME/.pervio/providers/$name.env\" ] && echo there || echo gone") }.trim())

            // A token for Claude: written to the computer's credentials file, then cleared from it.
            fun tokensOnFile() = onTheComputer { run, _ -> run("grep -c '^CLAUDE_CODE_OAUTH_TOKEN=' \"\$HOME/.pervio/credentials.env\" 2>/dev/null || true") }.trim().lines().last()
            compose.onNodeWithTag("claude-token-field").performScrollTo().performTextInput(token)
            press("claude-token-save")
            waitForTag("claude-token-note")
            compose.onNodeWithTag("claude-token-note").performScrollTo().assertTextEquals(words(R.string.credential_saved))
            assertEquals("1", tokensOnFile())
            compose.onNodeWithTag("claude-token-field").assertTextEquals("")
            press("claude-token-clear")
            waitUntil("the page says it was cleared", 30) { compose.onAllNodes(hasTestTag("claude-token-note") and hasText(words(R.string.credential_cleared))).fetchSemanticsNodes().size == 1 }
            assertEquals("0", tokensOnFile())
        } finally {
            onTheComputer { run, settings ->
                run("rm -f \"\$HOME/.pervio/providers/$name.env\"")
                run(app.pervio.core.chat.Providers.claudeToken(settings, ""))
                for (s in app.pervio.core.sessions.SessionService({ app.pervio.core.CommandResult(run(it), "", 0) }, settings.launcherDir).sessions(settings.projectDir))
                    if (s.preview == first) run(ChatCommands.delete(settings, s.id))
            }
            // The provider picked above was kept with the computer on this phone: put back, so the tests after this one start on the account.
            app.pervio.data.ProfileStore(instrumentation.targetContext).let { store -> store.home?.let { store.upsert(it.copy(provider = "", model = app.pervio.core.chat.ModelMenu.RECOMMENDED)) } }
        }
    }

    /**
     * The terminal, for real: opened from a folder's page it is a live shell
     * in that folder (kept by tmux on the sandbox computer); what is typed —
     * and what the row of keys above the keyboard sends — reaches the shell in
     * order; left and opened again, from a conversation this time, it is the
     * same shell with the same screen. A picture of it is saved to be looked at.
     */
    @Test fun theFoldersTerminalIsALiveShell_andTheSameOneWhenOpenedAgain() {
        val project = config.getString("projectDir")
        val name = "term-${nonce()}"
        val dir = "$project/$name"
        onTheComputer { run, settings ->
            run("mkdir -p $dir")
            run(ChatCommands.chat(settings.copy(projectDir = dir, scope = project, permissionMode = "default"), "a conversation in $name", resume = null))
        }
        val hasTmux = onTheComputer { run, settings -> !run("${settings.launcherDir}/pervio-term --list 2>&1; true").contains("tmux not found") }
        Assume.assumeTrue("the sandbox computer has no tmux", hasTmux)
        fun type(text: String) = scenario!!.onActivity { androidx.lifecycle.ViewModelProvider(it)[app.pervio.ui.TerminalViewModel::class.java].send(text.toByteArray()) }
        fun exists(file: String) = onTheComputer { run, _ -> run("[ -e $dir/$file ] && echo yes || echo no") }.trim() == "yes"
        /** The shell's own screen, as tmux on the computer has it. */
        fun screen() = onTheComputer { run, _ -> run("\$(command -v tmux || echo /opt/homebrew/bin/tmux) -L pervio capture-pane -p -t ${app.pervio.core.chat.Terminals.sessionName(dir)} 2>&1; true") }
        try {
            open(knowingTheComputer = true)
            waitForTag("home-ask", 90)
            waitUntil("the folder is listed", 30) { compose.onAllNodes(hasTestTag("home-folder") and hasText(name)).fetchSemanticsNodes().size == 1 }
            compose.onNode(hasTestTag("home-folder") and hasText(name)).performClick()
            waitForTag("home-see-all")
            compose.onNodeWithTag("home-see-all").performClick()
            waitForTag("folder-terminal")
            compose.onNodeWithTag("folder-terminal").performClick()
            waitForTag("terminal-page")
            compose.onNodeWithTag("terminal-title").assertTextEquals("Terminal · $name")
            waitForTag("terminal-live", 60)

            // Typed, it runs — in this folder.
            val one = "typed-${nonce()}"
            type("touch $one && echo made-$one\r")
            waitUntil("what was typed ran in the folder", 30) { exists(one) }
            // The row of keys sends its own bytes to the same shell, in the order pressed.
            type("touch k")
            compose.onNodeWithTag("term-key-4").performClick()
            compose.onNodeWithTag("term-key-2").performClick()
            compose.onNodeWithTag("term-key-_").performScrollTo().performClick()
            compose.onNodeWithTag("term-key-7").performClick()
            type("\r")
            waitUntil("the keys of the row reached the shell", 30) { exists("k42_7") }
            // ^C abandons a line being typed: it never runs.
            type("touch never-made")
            compose.onNodeWithTag("term-key-^C").performScrollTo().performClick()
            type("touch after-interrupt\r")
            waitUntil("the shell took the next line", 30) { exists("after-interrupt") }
            assertTrue("the interrupted line did not run", !exists("never-made"))
            waitUntil("the shell's screen shows what happened", 30) { screen().contains("made-$one") }

            // A picture, for looking at: the terminal as the phone draws it.
            InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")?.let { out ->
                compose.waitForIdle()
                Thread.sleep(600)   // the terminal draws on its own clock; let the last line land
                java.io.File(out).mkdirs()
                java.io.File(out, "terminal.png").outputStream().use {
                    instrumentation.uiAutomation.takeScreenshot().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
                }
            }

            // Left: the shell goes on, on the computer. Opened again from a conversation in the folder: the same one.
            compose.onNodeWithTag("terminal-back").performClick()
            waitForTag("folder-page")
            assertTrue("the shell is still on the computer", onTheComputer { run, settings -> run(app.pervio.core.chat.Terminals.list(settings)) }.contains(app.pervio.core.chat.Terminals.sessionName(dir) + ":"))
            waitUntil("the folder's conversation is listed", 30) { compose.onAllNodesWithTag("folder-row").fetchSemanticsNodes().isNotEmpty() }
            compose.onAllNodesWithTag("folder-row")[0].performClick()
            waitForTag("chat-terminal")
            compose.onNodeWithTag("chat-terminal").performClick()
            waitForTag("terminal-live", 60)
            compose.onNodeWithTag("terminal-title").assertTextEquals("Terminal · $name")
            assertTrue("what was on its screen before is still there", screen().contains("made-$one"))
            val two = "again-${nonce()}"
            type("touch $two\r")
            waitUntil("the same shell takes more", 30) { exists(two) }
            compose.onNodeWithTag("terminal-back").performClick()
            waitForTag("chat-send")
        } finally {
            onTheComputer { run, settings ->
                run(app.pervio.core.chat.Terminals.kill(settings, dir) + " 2>/dev/null; true")
                for (s in app.pervio.core.sessions.SessionService({ app.pervio.core.CommandResult(run(it), "", 0) }, settings.launcherDir).sessions(dir)) run(ChatCommands.delete(settings.copy(projectDir = dir), s.id))
                run("rm -rf $dir")
            }
        }
    }

    /**
     * A file the agent's reply links by its path on the computer, for real:
     * tapped, its text is fetched and shown; a link to one that is not there
     * says so. (The stand-in agent answers with the words it was sent, so the
     * links are sent to it.)
     */
    @Test fun aFileLinkedInAReplyIsFetchedFromTheComputerAndShown() {
        val project = config.getString("projectDir")
        val name = "linked ${nonce()}.md"
        val body = "# Findings\n\nkept on the computer, read on the phone: ${nonce()}\n"
        onTheComputer { run, _ -> run("printf '%s' ${app.pervio.core.shq(body)} > ${app.pervio.core.shq("$project/$name")}") }
        try {
            open(knowingTheComputer = true)
            waitForTag("home-new", 90)
            compose.onNodeWithTag("home-new").performClick()
            waitForTag("chat-empty")
            say("see [the findings]($project/$name) and [one that is gone]($project/gone-${nonce()}.md)")
            waitUntil("the reply has the links as words to tap", 60) { compose.onAllNodes(hasText("PERVIO_ECHO see the findings and one that is gone")).fetchSemanticsNodes().size == 1 }
            waitForTag("chat-send")
            compose.onNode(hasText("PERVIO_ECHO see the findings and one that is gone")).tapWords("the findings")
            waitForTag("preview-sheet")
            compose.onNodeWithTag("preview-name").assertTextEquals(name)
            waitForTag("preview-text", 30)
            compose.onNodeWithTag("preview-text").assertTextEquals(body)
            // What was fetched is on the phone under its own name, where another app could be handed it — and nowhere else.
            val kept = java.io.File(instrumentation.targetContext.cacheDir, "pervio-preview").walk().filter { it.isFile && it.name == name }.toList()
            assertEquals(1, kept.size)
            assertEquals(body, kept.single().readText())
            compose.onNodeWithTag("preview-done").performClick()
            waitUntilGone("preview-sheet")

            compose.onNode(hasText("PERVIO_ECHO see the findings and one that is gone")).tapWords("one that is gone")
            waitForTag("preview-problem", 30)
            compose.onNodeWithTag("preview-problem").assert(hasText(words(R.string.preview_missing, ""), substring = true))
            compose.onNodeWithTag("preview-done").performClick()
            waitUntilGone("preview-sheet")
        } finally {
            onTheComputer { run, settings ->
                run("rm -f ${app.pervio.core.shq("$project/$name")}")
                for (s in app.pervio.core.sessions.SessionService({ app.pervio.core.CommandResult(run(it), "", 0) }, settings.launcherDir).sessions(settings.projectDir))
                    if (s.preview.startsWith("see [the findings]")) run(ChatCommands.delete(settings, s.id))
            }
        }
    }

    /**
     * The web preview, for real: the sandbox computer serves a page on its own
     * loopback, which the emulator cannot reach by itself. The menu lists it;
     * opened, the page is asked for through the SSH connection (the page's own
     * server writes the request down); a picture of it goes to the
     * conversation as an attachment; and a localhost link in a reply opens
     * the preview at that address.
     */
    @Test fun aPageOnTheComputersLoopbackIsShownThroughTheConnection_andPicturedIntoTheConversation() {
        val port = JSONObject(onTheComputer { run, _ -> run("cat \"\$HOME/../http.json\"") }).getInt("port")
        /** How many times the page's own server has been asked for [path]. */
        fun asked(path: String) = onTheComputer { run, _ -> run("grep -c '\"GET $path HTTP' \"\$HOME/../http.log\" || true") }.trim().lines().last().toInt()
        open(knowingTheComputer = true)
        waitForTag("home-new", 90)
        compose.onNodeWithTag("home-new").performClick()
        waitForTag("chat-empty")
        val before = asked("/")

        compose.onNodeWithTag("chat-plus").performClick()
        compose.onNodeWithTag("attach-web").performClick()
        waitForTag("web-ports-sheet")
        // The list is newest first and as long as what is listening on the computer: on a busy one the page's row is further down,
        // out of sight (a lazy list has no row there to find until it is scrolled to). So it is scrolled to, as a person would.
        val portRow = hasTestTag("web-port") and hasText(":$port")
        waitUntil("the computer's page is among what is listening", 30) {
            runCatching { compose.onNode(androidx.compose.ui.test.hasScrollAction() and androidx.compose.ui.test.hasAnyAncestor(hasTestTag("web-ports-sheet"))).performScrollToNode(portRow) }
            compose.onAllNodes(portRow).fetchSemanticsNodes().size == 1
        }
        compose.onNode(hasTestTag("web-port") and hasText(":$port")).performClick()
        waitForTag("web-page")
        compose.onNodeWithTag("web-address").assertTextEquals("localhost:$port")
        waitForTag("web-up", 60)
        waitUntil("the page was asked for through the pipe", 30) { asked("/") > before }
        // What the page's own script asks for comes through too: it carries the pipe's word, as everything the page asks for does.
        waitUntil("the page's own script reached the computer", 30) { asked("/fetched.txt") > 0 }
        // Another app on this phone reaches the listener and nothing behind it: asked without the word, it is told no,
        // and the computer's page does not hear of it.
        var local = 0
        scenario!!.onActivity { local = androidx.lifecycle.ViewModelProvider(it)[app.pervio.ui.WebPreviewViewModel::class.java].ui.value.localPort ?: 0 }
        assertTrue("the pipe's end on this phone: $local", local > 0)
        val heard = asked("/")
        val stranger = (java.net.URL("http://127.0.0.1:$local/").openConnection() as java.net.HttpURLConnection).apply { connectTimeout = 5000; readTimeout = 10000 }
        try { assertEquals("another app is refused", 403, stranger.responseCode) } finally { stranger.disconnect() }
        Thread.sleep(500)
        assertEquals("and the computer's page was not asked", heard, asked("/"))
        // Time for the page to be drawn before it is pictured (the server answering is not the screen showing).
        Thread.sleep(1500)
        InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")?.let { out ->
            java.io.File(out).mkdirs()
            java.io.File(out, "web-preview.png").outputStream().use { instrumentation.uiAutomation.takeScreenshot().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        }

        // A picture of the page, for the conversation: it arrives there as an attachment, like a photo.
        compose.onNodeWithTag("web-shot").performClick()
        waitForTag("chat-input", 30)
        waitUntil("the picture waits above the field", 60) { compose.onAllNodes(hasText("web-$port-", substring = true) and hasAnyAncestor(hasTestTag("attachment-chip")), useUnmergedTree = true).fetchSemanticsNodes().size == 1 }
        val picture = onTheComputer { run, _ -> run("ls -l ~/.pervio/uploads/*-web-$port-*.jpg | awk '{print \$5}'") }.trim().lines().last().toLongOrNull() ?: 0
        assertTrue("the picture is on the computer, and is a picture of something: $picture bytes", picture > 2000)
        compose.onNodeWithTag("attachment-remove").performClick()

        // A link to the computer's own page in a reply: tapped, it opens the preview there, not the phone's browser.
        val second = asked("/second.html")
        say("it runs at http://localhost:$port/second.html now")
        waitUntil("the reply carries the link", 60) { compose.onAllNodes(hasText("PERVIO_ECHO it runs at http://localhost:$port/second.html now")).fetchSemanticsNodes().size == 1 }
        waitForTag("chat-send")
        compose.onNode(hasText("PERVIO_ECHO it runs at http://localhost:$port/second.html now")).tapWords("localhost:$port/second")
        waitForTag("web-up", 60)
        waitUntil("that page was asked for", 30) { asked("/second.html") > second }
        compose.onNodeWithTag("web-close").performClick()
        waitForTag("chat-send")
        onTheComputer { run, settings ->
            run("rm -f ~/.pervio/uploads/*-web-$port-*.jpg")
            for (s in app.pervio.core.sessions.SessionService({ app.pervio.core.CommandResult(run(it), "", 0) }, settings.launcherDir).sessions(settings.projectDir))
                if (s.preview.startsWith("it runs at http://localhost")) run(ChatCommands.delete(settings, s.id))
        }
    }

    // ---- groups

    /** Start a conversation, say [first] in it, and open the sheet that makes a group of it. */
    private fun aConversationThenTheDuetSheet(first: String, beforeTheSheet: () -> Unit = {}) {
        open(knowingTheComputer = true)
        waitForTag("home-new", 90)
        compose.onNodeWithTag("home-new").performClick()
        waitForTag("chat-empty")
        say(first)
        waitForText("PERVIO_ECHO $first")
        waitForTag("chat-send")
        beforeTheSheet()
        compose.onNodeWithTag("chat-plus").performClick()
        waitForTag("attach-group")
        compose.onNodeWithTag("attach-group").performClick()
        waitForTag("group-create")
    }

    private fun groupsOnTheComputer(): List<ChatGroup> = onTheComputer { run, settings -> Groups.groups(run(Groups.list(settings, settings.projectDir))) }

    /** Whatever a test made is taken away again, its conversations with it: the next test's lists are its own. */
    private fun disbandEverything() = runCatching {
        onTheComputer { run, settings ->
            for (g in Groups.groups(run(Groups.list(settings, "")))) {
                run(Groups.stop(settings, g.id)); run(Groups.delete(settings, g.id))
                g.keyed.map { it.second.session }.filter { it.isNotEmpty() }.forEach { run(ChatCommands.delete(settings, it)) }
            }
        }
    }

    private fun sayToTheGroup(text: String) {
        compose.onNodeWithTag("group-input").performTextInput(text)
        press("group-send")
    }

    private fun inPane(key: String, text: String) = compose.onAllNodes(hasText(text, substring = true) and hasAnyAncestor(hasTestTag("group-pane-$key"))).fetchSemanticsNodes().isNotEmpty()

    /**
     * A conversation becomes the primary of a brainstorm with a new partner;
     * one message goes to both, each answers in its own pane, the primary
     * writes the round up, and the group is ONE row at home — its members are
     * not listed beside it — until it is disbanded, when they are loose again.
     */
    @Test fun aBrainstormRunsARoundToItsConclusion_isOneRowAtHome_andIsDisbanded() {
        val first = "pair-${nonce()}"
        try {
            aConversationThenTheDuetSheet(first)
            // The sandbox has one agent, so the partner is a second conversation with the same one.
            compose.onNodeWithTag("group-partner-newclaude").performScrollTo().performClick()
            compose.onNodeWithTag("group-create-start").performClick()
            waitForTag("group-page")
            waitForText(words(R.string.group_state_idle))
            // The primary's pane is the conversation it was made from; the partner has none yet.
            waitUntil("the primary's pane shows its conversation", 30) { inPane("p", "PERVIO_ECHO $first") }
            assertTrue(compose.onAllNodes(hasTestTag("group-pane-idle") and hasAnyAncestor(hasTestTag("group-pane-m0"))).fetchSemanticsNodes().isNotEmpty())
            val made = groupsOnTheComputer().single()
            assertEquals("parallel", made.mode)
            assertEquals("a brainstorm is for thinking: both read only", listOf("plan", "plan"), made.keyed.map { it.second.perm })

            val asked = "round-${nonce()}"
            sayToTheGroup(asked)
            // The round runs on the computer: both answer, then the primary writes it up.
            waitForTag("group-synth", 120)
            compose.onNodeWithTag("group-status").assertTextEquals(words(R.string.group_round, 1) + " · " + words(R.string.group_state_done))
            compose.onNodeWithTag("group-input").assertTextEquals("")
            val done = groupsOnTheComputer().single()
            assertEquals(asked, done.round.text)
            assertEquals("done", done.round.state)
            assertTrue("the partner's conversation came into being with its first run", done.members[0].session.isNotEmpty())
            // Each pane is that member's real conversation, read from the computer: the stand-in agent answers
            // with the first line it was sent, which names who the message was for.
            waitUntil("the partner's answer is in its pane", 30) { inPane("m0", "to=\"m0\"") }
            waitUntil("the primary's write-up is in its pane", 30) { inPane("p", "from=\"synth\"") }
            assertTrue("the primary's pane still holds what was said before the group", inPane("p", "PERVIO_ECHO $first"))

            // Back on the conversation's own page, it knows it is in a group.
            compose.onNodeWithTag("group-back-key").performClick()
            waitForTag("group-back")
            compose.onNodeWithTag("chat-back").performClick()
            // At home the group is one row; the conversation it was made of is behind it.
            waitForTag("group-row")
            compose.onNode(hasTestTag("group-row")).assert(hasText(words(R.string.group_round, 1) + " · " + asked))
            assertTrue("a member is not listed beside its group", compose.onAllNodes(hasTestTag("session-row") and hasText(first, substring = true)).fetchSemanticsNodes().isEmpty())

            compose.onNodeWithTag("group-row").performClick()
            waitForTag("group-page")
            waitForTag("group-synth", 30)
            compose.onNodeWithTag("group-menu").performClick()
            compose.onNodeWithTag("group-menu-disband").performClick()
            compose.onNodeWithTag("group-disband-confirm").performClick()
            // Both conversations stay; they are two rows of the list again.
            waitForTag("home-new", 30)
            waitUntilGone("group-row")
            waitUntil("the conversation is listed on its own again", 30) { compose.onAllNodes(hasTestTag("session-row") and hasText(first, substring = true)).fetchSemanticsNodes().isNotEmpty() }
            assertTrue(groupsOnTheComputer().isEmpty())
        } finally {
            disbandEverything()
        }
    }

    /**
     * Two windows: one message to both, each answering on its own; then the
     * one thing that crosses — the first window is handed the second's last
     * reply to judge.
     */
    @Test fun twoWindowsAnswerOnTheirOwn_andOneIsHandedTheOthersReplyToJudge() {
        val first = "duo-${nonce()}"
        try {
            aConversationThenTheDuetSheet(first)
            compose.onNodeWithTag("group-mode-duo").performClick()
            compose.onNodeWithTag("group-partner-newclaude").performScrollTo().performClick()
            compose.onNodeWithTag("group-create-start").performClick()
            waitForTag("group-page")
            val one = words(R.string.group_partner_n, 1); val two = words(R.string.group_partner_n, 2)
            val idle = words(R.string.group_duo_idle, one) + " · " + words(R.string.group_duo_idle, two)
            waitForText(idle)
            // Nothing to judge before anything was said.
            compose.onNodeWithTag("group-critique-p").assertIsNotEnabled()

            sayToTheGroup("both-${nonce()}")
            waitUntil("both windows answered", 90) { groupsOnTheComputer().single().let { !it.duoActive && it.hasReply("p") && it.hasReply("m0") } }
            waitForText(idle)
            waitUntil("the second window's answer is in its pane", 30) { inPane("m0", "to=\"m0\"") }

            // What is typed goes along as the person's own note.
            compose.onNodeWithTag("group-input").performTextInput("be strict")
            press("group-critique-p")
            waitUntil("the first window was handed the reply", 60) { inPane("p", "from=\"critique\"") }
            waitUntil("and answered", 60) { !groupsOnTheComputer().single().duoActive }
            compose.onNodeWithTag("group-input").assertTextEquals("")
        } finally {
            disbandEverything()
        }
    }

    /**
     * A supervised task: one message is a task, the primary works and the
     * watcher reviews. The stand-in agent never ends on a verdict, so the
     * watcher is asked once more and then the PERSON is — the task waits, with
     * its question above the field.
     */
    @Test fun aSupervisedTaskRunsWithNobodyWatching_andWaitsForThePersonWhenTheWatcherGivesNoVerdict() {
        val first = "watch-${nonce()}"
        try {
            // The conversation is set to ask before each edit — which a task with nobody there cannot do.
            aConversationThenTheDuetSheet(first) {
                compose.onNodeWithTag("chat-agent").performClick()
                compose.onNodeWithTag("chat-settings").performClick()
                waitForTag("config-sheet")
                compose.onNodeWithTag("config-perm-default").performScrollTo().performClick()
                compose.onNodeWithTag("config-done").performScrollTo().performClick()
                waitUntilGone("config-sheet")
            }
            compose.onNodeWithTag("group-mode-watch").performClick()
            // Said on the sheet, and so made: the primary starts accepting edits.
            compose.onNodeWithTag("group-perm-warn").assertExists()
            compose.onNodeWithTag("group-partner-newclaude").performScrollTo().performClick()
            compose.onNodeWithTag("group-create-start").performClick()
            waitForTag("group-page")
            waitForText(words(R.string.group_watch_no_task))
            assertEquals("acceptEdits", groupsOnTheComputer().single().primary.perm)

            sayToTheGroup("task-${nonce()}")
            waitForTag("group-task-banner", 150)
            compose.onNodeWithTag("group-task-banner-title", useUnmergedTree = true).assertTextEquals(words(R.string.group_needs_you))
            compose.onNodeWithTag("group-status").assertTextEquals(words(R.string.group_task_n, 1) + " · " + words(R.string.group_watch_waiting))
            val ended = groupsOnTheComputer().single().task!!
            assertEquals("waiting", ended.state)
            assertTrue("the round has the work and the review", ended.rounds.first().let { it.p.isNotEmpty() && it.w.isNotEmpty() })
            // The watcher's pane is its own conversation, which the review made.
            compose.onNodeWithTag("group-chip-m0").performClick()
            waitUntil("the watcher's review is in its pane", 30) { inPane("m0", "PERVIO_ECHO") }
        } finally {
            disbandEverything()
        }
    }

    // ---- workflows

    /**
     * A workflow and a schedule on the computer, in the app: listed, the run
     * opened and its result read, the schedule paused, run once by hand and
     * deleted, the run deleted — each change checked on the computer itself.
     * (They are put there directly: the app's own editor is still to come.)
     */
    @Test fun aComputersWorkflowsAreListedARunIsReadAndAScheduleIsPausedFiredAndDeleted() {
        // Making a schedule sets the computer's own clock. Only where the computer says it skips that — the sandbox — and nowhere else.
        Assume.assumeTrue("this computer would really register the schedule with its clock",
            onTheComputer { run, _ -> run("echo \$PERVIO_SCHED_HOOK").trim() == "skip" })
        val name = "wf-${nonce()}"
        val daily = "daily-${nonce()}"
        val steps = listOf(WorkflowStep("a", command = "printf alpha"), WorkflowStep("report", command = "cat", stdin = "{{a.output}} beta", dependsOn = listOf("a")))
        // The app first: opening it afresh gives this phone a new name on the computer, and a schedule is listed only for the phone that made it.
        open(knowingTheComputer = true)
        waitForTag("status-ready", 90)
        val (wfId, scheduleId) = onTheComputer { run, settings ->
            Workflows.startedId(run(Workflows.start(settings, WorkflowSpec(name, settings.projectDir, steps)))) to
                Workflows.scheduleId(run(Workflows.scheduleAdd(settings, WorkflowSpec(daily, settings.projectDir, listOf(WorkflowStep("say", command = "printf fired"))), daily, "06:30")))
        }
        fun schedule() = onTheComputer { run, settings -> Workflows.schedules(run(Workflows.scheduleList(settings))).firstOrNull { it.id == scheduleId } }
        fun runsNamed(n: String) = onTheComputer { run, settings -> Workflows.summaries(run(Workflows.list(settings))).filter { it.name == n } }
        try {
            compose.onNodeWithTag("home-projects").performClick()
            waitForTag("projects-workflows")
            compose.onNodeWithTag("projects-workflows").performClick()
            waitForTag("workflows-page")
            waitUntil("the run is listed", 30) { compose.onAllNodes(hasTestTag("workflow-row") and hasText(name)).fetchSemanticsNodes().isNotEmpty() }
            waitUntil("the schedule is listed", 30) { compose.onAllNodes(hasTestTag("schedule-open") and hasText(daily)).fetchSemanticsNodes().isNotEmpty() }
            compose.onNode(hasTestTag("schedule-open") and hasText(daily)).assert(hasText("Daily 06:30", substring = true))

            // The run: over by now, so its page opens on what it made — the last step's output, the first step's folded into it.
            compose.onNode(hasTestTag("workflow-row") and hasText(name)).performClick()
            waitForTag("monitor-page")
            waitForText("alpha beta", 60)
            compose.onNodeWithTag("monitor-progress").assertTextEquals("2/2 done")
            compose.onNodeWithTag("monitor-id").assertTextEquals(wfId)
            compose.onNodeWithTag("result-step").assertTextEquals("report")
            // Its steps, as a list: both shell steps, both done; the first one's own output is one tap away.
            compose.onNodeWithTag("monitor-tab-list").performClick()
            waitForTag("step-row")
            compose.onAllNodes(hasTestTag("step-row")).onFirst().assert(hasText("alpha")).performClick()
            waitForTag("step-raw")
            compose.onNodeWithTag("step-raw").assertTextEquals("alpha")
            compose.onNodeWithTag("step-back").performClick()
            compose.onNodeWithTag("monitor-back").performClick()
            waitForTag("workflows-page")

            // The schedule: switched off here is switched off there.
            compose.onNodeWithTag("schedule-enabled").performClick()
            waitUntil("the computer has it paused", 30) { schedule()?.enabled == false }
            waitUntil("the row says paused", 30) { compose.onAllNodes(hasTestTag("schedule-open") and hasText("paused", substring = true)).fetchSemanticsNodes().isNotEmpty() }
            // Run now: a run of its own, opened as it starts, read when it ends.
            compose.onNodeWithTag("schedule-run-now").performClick()
            waitForTag("monitor-page", 60)
            waitForText("fired", 90)
            val fired = runsNamed(daily).single()
            assertEquals(scheduleId, fired.scheduleId)
            compose.onNodeWithTag("monitor-id").assertTextEquals(fired.wfId)
            compose.onNodeWithTag("monitor-back").performClick()
            waitForTag("workflows-page")
            waitUntil("the fired run is in the list", 30) { compose.onAllNodes(hasTestTag("workflow-row") and hasText(daily)).fetchSemanticsNodes().isNotEmpty() }

            // Deleted, each after its question: the schedule, then the run.
            compose.onNodeWithTag("schedule-delete").performClick()
            compose.onNodeWithTag("workflows-delete-prompt").assertTextEquals(words(R.string.wf_delete_schedule_title))
            compose.onNodeWithTag("workflows-delete-confirm").performClick()
            waitUntil("the computer has no such schedule", 30) { schedule() == null }
            waitUntilGone("schedule-row")
            compose.onNode(hasTestTag("workflow-row") and hasText(name)).performTouchInput { longClick() }
            waitForTag("workflow-delete")
            compose.onNodeWithTag("workflow-delete").performClick()
            compose.onNodeWithTag("workflows-delete-prompt").assertTextEquals(words(R.string.wf_delete_run_title))
            compose.onNodeWithTag("workflows-delete-confirm").performClick()
            waitUntil("the computer has no such run", 30) { runsNamed(name).isEmpty() }
            assertTrue("and the row is gone", compose.onAllNodes(hasTestTag("workflow-row") and hasText(name)).fetchSemanticsNodes().isEmpty())
        } finally {
            runCatching {
                onTheComputer { run, settings ->
                    run(Workflows.scheduleRemove(settings, scheduleId))
                    for (w in Workflows.summaries(run(Workflows.list(settings))).filter { it.name == name || it.name == daily }) run(Workflows.delete(settings, w.wfId))
                }
            }
        }
    }

    /**
     * A workflow written on the phone: named, its one step made a shell line,
     * run and watched to its result; saved as a template of the person's own;
     * a past run opened again in the editor; then saved as a daily schedule —
     * each of these checked on the computer itself.
     */
    @Test fun aWorkflowIsWrittenOnThePhone_runSavedOpenedAgainAndMadeDaily() {
        Assume.assumeTrue("this computer would really register the schedule with its clock",
            onTheComputer { run, _ -> run("echo \$PERVIO_SCHED_HOOK").trim() == "skip" })
        val name = "ed-${nonce()}"
        val said = "edited-${nonce()}"
        val file = Workflows.templateFilename(name)
        fun runsNamed() = onTheComputer { run, settings -> Workflows.summaries(run(Workflows.list(settings))).filter { it.name == name } }
        fun templates() = onTheComputer { run, settings -> Workflows.templates(run(Workflows.templatesList(settings))).filter { it.file == file } }
        fun schedules() = onTheComputer { run, settings -> Workflows.schedules(run(Workflows.scheduleList(settings))).filter { it.name == name } }
        try {
            open(knowingTheComputer = true)
            waitForTag("status-ready", 90)
            compose.onNodeWithTag("home-projects").performClick()
            waitForTag("projects-workflows")
            compose.onNodeWithTag("projects-workflows").performClick()
            waitForTag("workflows-page")
            compose.onNodeWithTag("workflows-new").performClick()
            waitForTag("editor-page")
            compose.onNodeWithTag("wf-name").performTextInput(name)
            // Its one step: a shell line, which costs nothing and needs no agent.
            compose.onNodeWithTag("wf-step").performScrollTo().performClick()
            waitForTag("step-editor")
            compose.onNodeWithTag("step-type-shell").performScrollTo().performClick()
            compose.onNodeWithTag("step-command").performScrollTo().performTextInput("printf $said")
            press("step-editor-back")
            waitForTag("editor-page")
            compose.onNodeWithTag("wf-step-preview", useUnmergedTree = true).assertTextEquals("$ printf $said")

            // Run: the workflow starts on the computer and its page follows it to what it printed.
            press("wf-run")
            waitForTag("monitor-page", 60)
            waitForText(said, 90)
            val ran = runsNamed().single()
            assertEquals("done", ran.status)
            compose.onNodeWithTag("monitor-id").assertTextEquals(ran.wfId)
            compose.onNodeWithTag("monitor-back").performClick()
            waitForTag("editor-page")

            // Save: a template of the person's own in the computer's library, the step as it was written.
            press("wf-save")
            waitForTag("wf-saved")
            compose.onNodeWithTag("wf-saved-ok").performClick()
            templates().single().let { t -> assertTrue(t.ok); assertEquals(name, t.name); assertEquals("printf $said", t.spec!!.steps.single().command) }
            assertTrue("saving a template runs nothing and schedules nothing", schedules().isEmpty() && runsNamed().size == 1)

            // Daily: the same Save now also makes a schedule; the page says when it first runs and closes by itself.
            compose.onNodeWithTag("wf-daily").performScrollTo().performClick()
            press("wf-save")
            waitForTag("action-toast", 30)
            waitForTag("workflows-page", 30)
            schedules().single().let { sc -> assertEquals("06:30", sc.time); assertTrue(sc.enabled) }
            assertEquals("making a schedule runs nothing", 1, runsNamed().size)
            waitUntil("the schedule is listed", 30) { compose.onAllNodes(hasTestTag("schedule-open") and hasText(name)).fetchSemanticsNodes().isNotEmpty() }

            // A past run again: held down in the list, it opens the editor with that run's step.
            compose.onNode(hasTestTag("workflow-row") and hasText(name)).performScrollTo().performTouchInput { longClick() }
            waitForTag("workflow-run-again")
            compose.onNodeWithTag("workflow-run-again").performClick()
            waitForTag("editor-page")
            compose.onNodeWithTag("wf-name").assertTextEquals(name)
            compose.onNodeWithTag("wf-step-preview", useUnmergedTree = true).assertTextEquals("$ printf $said")
        } finally {
            runCatching {
                onTheComputer { run, settings ->
                    for (sc in Workflows.schedules(run(Workflows.scheduleList(settings))).filter { it.name == name }) run(Workflows.scheduleRemove(settings, sc.id))
                    for (w in Workflows.summaries(run(Workflows.list(settings))).filter { it.name == name }) run(Workflows.delete(settings, w.wfId))
                    run("rm -f ~/.pervio/templates/'$file'")
                }
            }
        }
    }

    /**
     * A conversation cannot move to another folder, so the key at the top
     * right starts a new one there and — asked to — takes this one along: its
     * record is exported on the computer and waits as a chip on the first
     * message. The new conversation is really in the other folder, and the
     * agent is really given the record's file to read.
     */
    @Test fun aNewConversationInAnotherFolderCanCarryThisOneAsBackground() {
        val project = config.getString("projectDir")
        val other = "carry-${nonce()}"
        onTheComputer { run, _ -> run("mkdir -p $project/$other") }
        fun sessionsIn(dir: String) = onTheComputer { run, settings ->
            app.pervio.core.sessions.SessionService({ app.pervio.core.CommandResult(run(it), "", 0) }, settings.launcherDir).sessions(dir)
        }
        try {
            open(knowingTheComputer = true)
            waitForTag("home-new", 90)
            compose.onNodeWithTag("home-new").performClick()
            waitForTag("chat-empty")
            // Nothing said yet: there is nothing to carry, and the menu does not offer it.
            compose.onNodeWithTag("chat-new").performClick()
            compose.onNodeWithTag("chat-new-elsewhere").assertExists()
            assertTrue(compose.onAllNodesWithTag("chat-new-carry").fetchSemanticsNodes().isEmpty())
            androidx.test.espresso.Espresso.pressBack()
            val first = "before the move ${nonce()}"
            compose.onNodeWithTag("chat-input").performTextInput(first)
            press("chat-send")
            waitForText("PERVIO_ECHO $first", 90)
            waitUntil("the turn is over", 60) { compose.onAllNodesWithTag("chat-stop").fetchSemanticsNodes().isEmpty() }

            compose.onNodeWithTag("chat-new").performClick()
            compose.onNodeWithTag("chat-new-carry").performClick()
            waitForTag("dir-typed")
            compose.onNodeWithTag("dir-typed").performTextInput("$project/${other.take(10)}")
            waitUntil("the folder is offered as a completion", 30) { compose.onAllNodes(hasTestTag("dir-chip") and hasText("$other/")).fetchSemanticsNodes().size == 1 }
            compose.onNode(hasTestTag("dir-chip") and hasText("$other/")).performClick()
            press("dir-use")
            // A new, empty conversation — with the old one waiting above the field as a chip.
            waitForTag("chat-empty")
            waitUntil("the old conversation waits as a chip", 60) { compose.onAllNodesWithTag("attachment-chip").fetchSemanticsNodes().size == 1 }
            val second = "after the move ${nonce()}"
            compose.onNodeWithTag("chat-input").performTextInput(second)
            press("chat-send")
            waitUntil("the agent has answered", 90) { compose.onAllNodesWithText("PERVIO_ECHO", substring = true).fetchSemanticsNodes().isNotEmpty() }
            waitUntil("the turn is over", 60) { compose.onAllNodesWithTag("chat-stop").fetchSemanticsNodes().isEmpty() }
            // On the computer: the new conversation is in the other folder, the old one where it was.
            assertEquals(1, sessionsIn("$project/$other").size)
            assertTrue(sessionsIn(project).any { it.preview == first })
            // And what the agent was given names a file that holds the old conversation's words.
            val prompt = JSONObject(onTheComputer { run, _ -> run("tail -n 1 \"\$HOME/../agent.log\"") }.trim()).getString("prompt")
            assertTrue("the message ends with the person's words: $prompt", prompt.trimEnd().endsWith(second))
            val path = Regex("^- (.+context-.+\\.md)$", RegexOption.MULTILINE).find(prompt)?.groupValues?.get(1)
            assertNotNull("the record's file is among what the agent is told to read: $prompt", path)
            assertTrue("the file holds what was said before", onTheComputer { run, _ -> run("cat '$path'") }.contains(first))
        } finally {
            runCatching { onTheComputer { run, _ -> run("rm -rf $project/$other") } }
        }
    }

    /**
     * With two computers saved, a pick made on the OTHER one is carried to
     * the conversation's own through the phone. For real, between two logins:
     * a file arrives byte for byte; a name that is a link to a file outside
     * its folder is asked about before it is read — refused, nothing comes,
     * and the conversation says why; accepted, the file it leads to comes —
     * and a conversation arrives as a document that says which computer it
     * is from and that it is a copy. A file over the limit says so on its row.
     */
    @Test fun aFileALinkAndAConversationAreCarriedFromAnotherComputerThroughThePhone() {
        val n = nonce()
        val project = config.getString("projectDir")
        val folder = "far-$n"
        val bytes = ByteArray(300_123) { (it * 37 + 11).toByte() }
        val session = UUID.randomUUID().toString()
        val said = "carried-$n"
        var transcript = ""
        fun uploads(pattern: String) = onTheComputer { run, _ -> run("ls ~/.pervio/uploads/ 2>/dev/null | grep -- '$pattern'").lines().filter { it.isNotBlank() } }
        fun chips(text: String) = compose.onAllNodes(hasText(text) and hasAnyAncestor(hasTestTag("attachment-chip")), useUnmergedTree = true).fetchSemanticsNodes().size
        fun toTheOthersFiles() {
            compose.onNodeWithTag("chat-plus").performClick()
            compose.onNodeWithTag("attach-server").performClick()
            waitForTag("source-switcher")
            compose.onNodeWithTag("source-switcher").performClick()
            compose.onNodeWithTag("source-other").assert(hasText("Other Sandbox")).performClick()
            waitUntil("the other computer's folder is listed", 60) { compose.onAllNodes(hasTestTag("files-dir") and hasText(folder)).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("source-note").assertTextEquals(words(R.string.remote_files_note, config.optString("name", "E2E Sandbox")))
            compose.onNode(hasTestTag("files-dir") and hasText(folder)).performClick()
            waitUntil("inside it", 60) { compose.onAllNodes(hasTestTag("files-file") and hasText("data.bin")).fetchSemanticsNodes().isNotEmpty() }
        }
        try {
            onTheComputer { run, _ ->
                run("mkdir -p $project/$folder && cd $project/$folder && python3 -c 'import sys;open(\"data.bin\",\"wb\").write(bytes((i*37+11)%256 for i in range(300123)))' && " +
                    "printf 'outside-$n' > ../secret-$n.txt && ln -s ../secret-$n.txt notes.txt && dd if=/dev/zero of=huge.bin bs=1 count=0 seek=9000000 2>/dev/null")
                // A conversation on that computer, laid down the way Claude Code keeps one.
                val real = run("cd -P $project && pwd -P").trim()
                transcript = "~/.claude/projects/" + real.replace(Regex("[^A-Za-z0-9]"), "-") + "/$session.jsonl"
                val lines = (1..4).joinToString("\n") { i ->
                    val role = if (i % 2 == 1) "user" else "assistant"
                    val content = if (role == "user") "\"$said $i\"" else "[{\"type\": \"text\", \"text\": \"$said $i\"}]"
                    "{\"type\": \"$role\", \"cwd\": \"$real\", \"uuid\": \"${UUID.randomUUID()}\", \"timestamp\": \"2026-11-27T00:00:0$i.000Z\", \"sessionId\": \"$session\", \"message\": {\"role\": \"$role\", \"content\": $content}}"
                }
                run("mkdir -p \"\$(dirname $transcript)\" && printf '%s\\n' '${lines.replace("'", "'\\''")}' > $transcript")
            }
            open(knowingTheComputer = true, andAnother = true)
            waitForTag("home-new", 90)
            compose.onNodeWithTag("home-new").performClick()
            waitForTag("chat-empty")

            // A file: over the limit says so and cannot be tapped; another comes whole.
            toTheOthersFiles()
            compose.onNode(hasTestTag("files-file") and hasText("huge.bin")).assert(hasText(words(R.string.remote_over_cap))).assertIsNotEnabled()
            assertTrue("a folder there cannot be handed over", compose.onAllNodesWithTag("files-handoff").fetchSemanticsNodes().isEmpty())
            compose.onNode(hasTestTag("files-file") and hasText("data.bin")).performClick()
            waitUntil("the file waits above the field", 120) { chips("data.bin") == 1 }
            val landed = uploads("-data.bin$").single()
            assertEquals("every byte of it", java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) },
                onTheComputer { run, _ -> run("shasum -a 256 ~/.pervio/uploads/'$landed'").trim().substringBefore(' ') })

            // A link out of its folder: asked about, with where it leads. Refused: nothing is read, and the conversation says why.
            toTheOthersFiles()
            compose.onNode(hasTestTag("files-file") and hasText("notes.txt")).performClick()
            waitForTag("link-title", 60)
            compose.onNodeWithTag("link-title").assertTextEquals(words(R.string.remote_link_title, "notes.txt"))
            compose.onNode(hasTestTag("link-body") and hasText("secret-$n.txt", substring = true) and hasText("Other Sandbox", substring = true)).assertExists()
            compose.onNodeWithTag("link-skip").performClick()
            waitUntil("the conversation says it was not brought", 60) { compose.onAllNodesWithText("secret-$n.txt", substring = true).fetchSemanticsNodes().isNotEmpty() }
            assertEquals(1, compose.onAllNodesWithTag("attachment-chip").fetchSemanticsNodes().size)
            assertTrue("nothing of it reached this computer", uploads("-notes.txt$").isEmpty())
            // Accepted: the file it leads to comes.
            toTheOthersFiles()
            compose.onNode(hasTestTag("files-file") and hasText("notes.txt")).performClick()
            waitForTag("link-bring", 60)
            compose.onNodeWithTag("link-bring").performClick()
            waitUntil("it waits above the field too", 120) { chips("notes.txt") == 1 }
            assertEquals("outside-$n", onTheComputer { run, _ -> run("cat ~/.pervio/uploads/'${uploads("-notes.txt$").single()}'") })

            // A conversation of the other computer's: brought as a document that says where it is from.
            compose.onNodeWithTag("chat-plus").performClick()
            compose.onNodeWithTag("attach-context").performClick()
            waitForTag("source-switcher")
            compose.onNodeWithTag("source-switcher").performClick()
            compose.onNodeWithTag("source-other").performClick()
            waitUntil("the other computer's folders are listed", 60) { compose.onAllNodes(hasTestTag("context-project") and hasText(project)).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("source-note").assertTextEquals(words(R.string.remote_context_note, config.optString("name", "E2E Sandbox")))
            compose.onNode(hasTestTag("context-project") and hasText(project)).performClick()
            waitUntil("its conversations are listed", 60) { compose.onAllNodes(hasTestTag("context-row") and hasText("$said 1")).fetchSemanticsNodes().isNotEmpty() }
            compose.onNode(hasTestTag("context-row") and hasText("$said 1")).performClick()
            compose.onNodeWithTag("context-attach").performClick()
            waitUntil("the conversation waits above the field", 120) { compose.onAllNodesWithTag("attachment-chip").fetchSemanticsNodes().size == 3 }
            val doc = onTheComputer { run, _ -> run("cat ~/.pervio/uploads/*-context-${session.take(8)}.md") }
            val chinese = instrumentation.targetContext.resources.configuration.locales[0].language == "zh"
            assertTrue(doc, doc.startsWith(if (chinese) "来源电脑:Other Sandbox(另一台电脑:" else "Source computer: Other Sandbox (another computer:"))
            assertTrue(doc, doc.contains(if (chinese) "这是导出时的一份副本" else "This is a copy made at export time"))
            for (i in 1..4) assertTrue("turn $i is in it", doc.contains("$said $i"))
            assertFalse("a short conversation needs no second file", doc.contains("-full.md"))

            // Sent: the agent is given all three to read.
            val asked = "use them ${nonce()}"
            say(asked)
            waitUntil("the agent has answered", 90) { compose.onAllNodesWithText("PERVIO_ECHO", substring = true).fetchSemanticsNodes().isNotEmpty() }
            waitUntil("the turn is over", 60) { compose.onAllNodesWithTag("chat-stop").fetchSemanticsNodes().isEmpty() }
            val prompt = JSONObject(onTheComputer { run, _ -> run("tail -n 1 \"\$HOME/../agent.log\"") }.trim()).getString("prompt")
            assertTrue(prompt, prompt.contains("-data.bin") && prompt.contains("-notes.txt") && prompt.contains("-context-${session.take(8)}.md"))
        } finally {
            runCatching {
                onTheComputer { run, _ ->
                    run("rm -rf $project/$folder $project/secret-$n.txt; rm -f ~/.pervio/uploads/*-data.bin ~/.pervio/uploads/*-notes.txt ~/.pervio/uploads/*-context-${session.take(8)}*.md")
                    if (transcript.isNotEmpty()) run("rm -f $transcript")
                }
            }
        }
    }

    /**
     * The computers' own page: a row opens that computer's folders, as on the
     * iOS app, and a conversation begun there runs there — while the home
     * page goes on showing the computer it showed.
     */
    @Test fun aComputersRowOpensItsFolders_andTheHomePageStaysOnItsOwn() {
        val project = config.getString("projectDir")
        open(knowingTheComputer = true, andAnother = true)
        waitForTag("status-ready", 90)
        val homeName = config.optString("name", "E2E Sandbox")
        compose.onNode(hasTestTag("status-ready") and androidx.compose.ui.test.hasAnyDescendant(hasText(homeName, substring = true)), useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("home-computer").performClick()
        waitForTag("servers-page")
        compose.onNode(hasTestTag("server-row") and hasText("Other Sandbox", substring = true)).performClick()
        waitForTag("projects-page", 60)
        waitUntil("the other computer's folders are listed", 60) { compose.onAllNodes(hasTestTag("project-row") and hasText(project.substringAfterLast('/'), substring = true)).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(hasTestTag("project-row") and hasText(project.substringAfterLast('/'), substring = true))[0].performClick()
        waitForTag("folder-page", 60)
        compose.onNodeWithTag("folder-new").performClick()
        waitForTag("chat-empty")
        val said = "on the other ${nonce()}"
        say(said)
        waitForText("PERVIO_ECHO $said", 90)
        // Back to the home page: it still shows its own computer.
        androidx.test.espresso.Espresso.closeSoftKeyboard()
        repeat(4) { if (compose.onAllNodesWithTag("status-ready").fetchSemanticsNodes().isEmpty()) { androidx.test.espresso.Espresso.pressBack(); compose.waitForIdle() } }
        waitForTag("status-ready", 60)
        compose.onNode(hasTestTag("status-ready") and androidx.compose.ui.test.hasAnyDescendant(hasText(homeName, substring = true)), useUnmergedTree = true).assertExists()
        assertTrue(compose.onAllNodes(hasTestTag("status-ready") and androidx.compose.ui.test.hasAnyDescendant(hasText("Other Sandbox", substring = true)), useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
    }

    /**
     * The three notification choices, for real: the emulator's own push token
     * (Google's) is filed on the computer under the choice — where it is told
     * the task's words, where it is told the fixed sentence, or nowhere — and a
     * saved computer that has not been connected to since is named as not told.
     * The sandbox can reach no relay (PERVIO_PUSH_GATEWAY=off, set by dev/env.sh):
     * nothing is sent anywhere by this test.
     */
    @Test fun eachNotificationChoiceIsFiledOnTheComputer_andAComputerNotYetToldIsNamed() {
        Assume.assumeTrue("the sandbox must not reach a relay", onTheComputer { run, _ -> run("echo \$PERVIO_PUSH_GATEWAY").trim() == "off" })
        instrumentation.uiAutomation.grantRuntimePermission(instrumentation.targetContext.packageName, "android.permission.POST_NOTIFICATIONS")
        // The phone's id as the app has it once opened (opening anew gives it a new one).
        fun device() = DeviceId.get(instrumentation.targetContext)
        fun where() = onTheComputer { run, _ ->
            run("for d in fcm-tokens fcm-tokens-full; do [ -s ~/.pervio/push/\$d/${device()} ] && echo \$d; done; true").trim()
        }
        try {
            open(knowingTheComputer = true, andAnother = true)
            waitForTag("status-ready", 90)
            compose.onNodeWithTag("home-settings").performClick()
            waitForTag("settings-page")
            compose.onNodeWithTag("settings-notify-full").performScrollTo().performClick()
            waitUntil("the phone's token is filed for the task's words", 90) { where() == "fcm-tokens-full" }
            compose.onNodeWithTag("settings-notify-full").assertIsSelected()
            // The other saved computer has not been connected to since: it is said, by name, not to know yet.
            // (The page reads who has been told once a second: the one in use drops out of the line a moment after its answer.)
            waitUntil("only the other computer is named as not told", 30) {
                compose.onAllNodes(hasTestTag("settings-notify-behind") and hasText("Other Sandbox", substring = true)).fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodes(hasTestTag("settings-notify-behind") and hasText(config.optString("name", "E2E Sandbox"), substring = true)).fetchSemanticsNodes().isEmpty()
            }
            compose.onNodeWithTag("settings-notify-nocontent").performClick()
            waitUntil("filed for the fixed sentence instead", 60) { where() == "fcm-tokens" }
            compose.onNodeWithTag("settings-notify-onopen").performScrollTo().performClick()
            waitUntil("filed nowhere", 60) { where() == "" }
        } finally {
            runCatching { onTheComputer { run, _ -> run("rm -rf ~/.pervio/push/fcm-tokens ~/.pervio/push/fcm-tokens-full") } }
        }
    }

    /**
     * A tapped notification opens what it was about: the app is opened the
     * way the system opens it for a notification — with the thread the
     * computer stamped on it — and lands on the run's conversation, read from
     * the computer's run list, or on the workflow's page.
     */
    @Test fun aTappedNotificationOpensItsConversation_orItsWorkflow() {
        open(knowingTheComputer = true)
        waitForTag("status-ready", 90)
        val said = "notified ${nonce()}"
        // A run of this phone's, ended: what a notification would have been about.
        val runId = onTheComputer { run, settings -> ChatDecoding.runId(run(ChatCommands.runStart(settings, said, resume = null))) }!!
        waitUntil("the run has answered", 90) { onTheComputer { run, settings -> ChatDecoding.runs(run(ChatCommands.runList(settings))).firstOrNull { it.runId == runId }?.let { it.state != "running" || it.replied } == true } }
        scenario?.close()
        scenario = ActivityScenario.launch(Intent(instrumentation.targetContext, MainActivity::class.java).putExtra("thread", "pervio-run-$runId"))
        waitForTag("chat-input", 90)
        waitForText("PERVIO_ECHO $said", 60)
        compose.onNode(hasTestTag("user-message") and hasText(said)).assertExists()

        // A workflow's notice opens its page.
        val wfId = onTheComputer { run, settings -> Workflows.startedId(run(Workflows.start(settings, WorkflowSpec("tapped-$said", settings.projectDir, listOf(WorkflowStep("say", command = "printf tapped")))))) }
        try {
            scenario?.close()
            scenario = ActivityScenario.launch(Intent(instrumentation.targetContext, MainActivity::class.java).putExtra("thread", "pervio-wf-$wfId"))
            waitForTag("monitor-page", 90)
            compose.onNodeWithTag("monitor-id").assertTextEquals(wfId)
            // One naming a workflow the computer does not have (long gone, or made up by whatever opened the app):
            // the page says so after a few looks, and stops asking — not every three seconds for as long as it is open.
            scenario?.close()
            scenario = ActivityScenario.launch(Intent(instrumentation.targetContext, MainActivity::class.java).putExtra("thread", "pervio-wf-nosuchworkflow${nonce()}"))
            waitForTag("monitor-page", 90)
            waitUntil("it says the workflow is not there", 60) { compose.onAllNodes(hasTestTag("monitor-error") and hasText("This workflow isn't on the computer.")).fetchSemanticsNodes().isNotEmpty() }
            // One it cannot place opens the app where it is, and nothing is broken by it.
            scenario?.close()
            scenario = ActivityScenario.launch(Intent(instrumentation.targetContext, MainActivity::class.java).putExtra("thread", "pervio-group-abc"))
            waitForTag("status-ready", 90)
        } finally {
            runCatching { onTheComputer { run, settings -> run(Workflows.delete(settings, wfId)) } }
        }
    }

    /** What `dumpsys` says, read from inside the test (the shell is the instrumentation's, not the app's). */
    private fun shell(command: String): String =
        instrumentation.uiAutomation.executeShellCommand(command).let { fd -> android.os.ParcelFileDescriptor.AutoCloseInputStream(fd).use { it.readBytes().decodeToString() } }

    private fun keeping(): Boolean = shell("dumpsys activity services app.pervio").contains("KeepConnectedService")

    /**
     * A turn going while the app is put away: the app keeps its connection —
     * a foreground service of the "connected device" kind, with its line in
     * the notification shade — so the process is not frozen and the answer is
     * there, whole, when the person comes back. When the turn ends the service
     * and its line go. Switched off in Settings, there is no service at all.
     */
    @Test fun aTurnGoingWhileTheAppIsAwayKeepsItsConnection_andLetsGoWhenItEnds() {
        instrumentation.uiAutomation.grantRuntimePermission(instrumentation.targetContext.packageName, "android.permission.POST_NOTIFICATIONS")
        app.pervio.data.AppSettings(instrumentation.targetContext).keepConnected = true
        open(knowingTheComputer = true)
        waitForTag("home-new", 90)
        compose.onNodeWithTag("home-new").performClick()
        waitForTag("chat-empty")
        assertFalse("nothing is kept before a turn", keeping())
        val said = "slow keep ${nonce()}"
        say(said)
        waitUntil("the connection is kept while the turn goes", 30) { keeping() }
        // The line in the shade says "Pervio", not the task: this phone did not choose notifications with content.
        val shade = shell("dumpsys notification --noredact")
        assertTrue("the line is there", shade.contains("app.pervio") && shade.contains("android.title=String (Pervio)"))
        assertFalse("the task's words are not in the shade", shade.contains(said))
        val services = shell("dumpsys activity services app.pervio")
        assertTrue(services, services.contains("isForeground=true"))
        assertTrue("its type is a connected device: $services", services.contains("foregroundServiceType=0x00000010") || services.contains("types=0x00000010"))
        // Put away while the stand-in agent takes its forty seconds.
        scenario!!.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
        Thread.sleep(8_000)
        val proc = shell("dumpsys activity processes app.pervio")
        assertTrue("put away, the app runs as a foreground service, not a cached (freezable) process: ${proc.lines().filter { "procState" in it || "state=" in it }.take(6)}",
            Regex("""(?i)(procState=FGS|curProcState=4\b|PER_FGS|\bFGS\b)""").containsMatchIn(proc))
        waitUntil("the turn ends on its own, the app still away", 90) { !keeping() }
        scenario!!.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
        waitForText("PERVIO_ECHO $said", 30)
        assertTrue("no word of a lost connection", compose.onAllNodesWithTag("chat-notice").fetchSemanticsNodes().isEmpty())

        // Switched off: the same turn keeps nothing.
        app.pervio.data.AppSettings(instrumentation.targetContext).keepConnected = false
        val again = "slow off ${nonce()}"
        say(again)
        Thread.sleep(3_000)
        assertFalse("switched off, nothing is kept", keeping())
        compose.onNodeWithTag("chat-stop").performClick()
    }

    /** The word at the foot of the home page, the computers' own page, and the saved computer held down: Edit. */
    private fun editTheComputer() {
        compose.onNodeWithTag("home-computer").performClick()
        waitForTag("servers-page")
        compose.onNodeWithTag("server-row").performTouchInput { longClick() }
        waitForTag("server-edit")
        compose.onNodeWithTag("server-edit").performClick()
    }

    /** The home page's Workflows key, then the market. */
    private fun openTheMarket() {
        open(knowingTheComputer = true)
        waitForTag("status-ready", 90)
        compose.onNodeWithTag("home-workflows").performClick()
        waitForTag("workflows-page")
        compose.onNodeWithTag("workflows-market").performClick()
        waitForTag("market-page")
    }

    private fun marketRow(name: String) = hasTestTag("market-row") and (hasText(name) or androidx.compose.ui.test.hasAnyDescendant(hasText(name)))
    private fun bringMarketRow(name: String) {
        waitUntil("the market lists $name", 60) { runCatching { compose.onNodeWithTag("market-list").performScrollToNode(marketRow(name)) }.isSuccess }
    }

    /**
     * The market, on a real computer: its shelves are that computer's own
     * template library — a publication, a playbook and a file that does not
     * parse are put there for this test. The publication is subscribed to in
     * one tap, at the hour its template names, and nothing is run by that;
     * the page still says "Subscribed" when it is opened afresh and has only
     * the computer to ask; the playbook opens a conversation with its text in
     * the box and sends nothing; and a template removed here is gone from the
     * computer while the schedule made from it stays.
     */
    @Test fun theMarketIsTheComputersLibrary_aPublicationIsSubscribedToAndATemplateRemoved() {
        Assume.assumeTrue("this computer would really register the schedule with its clock",
            onTheComputer { run, _ -> run("echo \$PERVIO_SCHED_HOOK").trim() == "skip" })
        val n = nonce()
        val pub = "pub-$n"
        val play = "play-$n"
        val body = "# Method $n\n\n1. Read the notes\n2. Say what changed"
        val files = listOf("mk-$n-pub.json", "mk-$n-play.json", "mk-$n-bad.json")
        fun put(file: String, text: String) = onTheComputer { run, _ -> run(Workflows.templateSave(file, text)) }
        fun schedules() = onTheComputer { run, settings -> Workflows.schedules(run(Workflows.scheduleList(settings))).filter { it.name == pub } }
        fun library() = onTheComputer { run, settings -> Workflows.templates(run(Workflows.templatesList(settings))).filter { it.file in files } }
        fun runs() = onTheComputer { run, settings -> Workflows.summaries(run(Workflows.list(settings))).filter { it.name == pub } }
        try {
            put(files[0], """{"name": "$pub", "summary": "issue of $n", "suggestedTime": "09:45", "spec": {"name": "$pub", "dir": "~", "steps": [{"id": "write", "backend": "claude", "prompt": "", "dependsOn": [], "command": "printf issue-$n", "publish": true}]}}""")
            put(files[1], JSONObject().put("kind", "playbook").put("name", play).put("summary", "a method").put("body", body).toString())
            onTheComputer { run, _ -> run("printf '{ not json' > ~/.pervio/templates/'${files[2]}'") }
            // As the computer itself lists them: this is what the shelves must show.
            library().let { rows -> assertEquals(3, rows.size); assertTrue(rows.first { it.file == files[0] }.ok); assertTrue(rows.first { it.file == files[1] }.isUsablePlaybook); assertFalse(rows.first { it.file == files[2] }.ok) }

            openTheMarket()
            bringMarketRow(pub)
            fun key() = compose.onNode(hasTestTag("market-subscribe") and hasAnyAncestor(marketRow(pub)), useUnmergedTree = true)
            // The key names the hour the template names, and waits for the computer's schedules before it can be pressed.
            waitUntil("the subscribe key is ready", 30) { runCatching { key().assertTextEquals(words(R.string.mk_subscribe_daily, "09:45")).assertIsEnabled() }.isSuccess }
            assertTrue("nothing is scheduled before the tap", schedules().isEmpty())
            key().performClick()
            waitUntil("the row says it is subscribed", 60) { runCatching { key().assertTextEquals(words(R.string.mk_subscribed)) }.isSuccess }
            schedules().single().let { sc -> assertEquals("09:45", sc.time); assertTrue(sc.enabled) }
            assertTrue("subscribing runs nothing", runs().isEmpty())
            // The file that does not parse is in sight, with the computer's own word for what is wrong.
            bringMarketRow("mk-$n-bad.json")
            compose.onNode(hasTestTag("market-row-error") and hasAnyAncestor(marketRow("mk-$n-bad.json")), useUnmergedTree = true).assertExists()

            // Opened afresh, the page has only the computer to ask — and still says so, without a second schedule.
            compose.onNodeWithTag("market-back").performClick()
            waitForTag("workflows-page")
            waitUntil("the schedule is on the workflows page", 30) { compose.onAllNodes(hasTestTag("schedule-open") and hasText(pub)).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("workflows-market").performScrollTo().performClick()
            waitForTag("market-page")
            bringMarketRow(pub)
            waitUntil("it is still subscribed", 30) { runCatching { key().assertTextEquals(words(R.string.mk_subscribed)).assertIsNotEnabled() }.isSuccess }
            assertEquals(1, schedules().size)

            // A playbook: its page, then a conversation with the text in the box — read, not sent.
            bringMarketRow(play)
            compose.onNode(marketRow(play)).performClick()
            waitForTag("playbook-page")
            compose.onNode(hasText("Read the notes", substring = true) and hasAnyAncestor(hasTestTag("playbook-body")), useUnmergedTree = true).assertExists()
            compose.onNodeWithTag("playbook-use").performScrollTo().performClick()
            waitForTag("chat-empty")
            val chinese = instrumentation.targetContext.resources.configuration.locales[0].language == "zh"
            compose.onNodeWithTag("chat-input").assertTextEquals(app.pervio.core.workflow.ServerTemplate.playbookLoadText(play, body, chinese))
            assertTrue("nothing was sent", compose.onAllNodesWithTag("user-message").fetchSemanticsNodes().isEmpty())
            // From its own page the conversation tells the agent about the computer's workflows: the key is lit.
            compose.onNodeWithTag("chat-wf-key").assertIsSelected()
            compose.onNodeWithTag("chat-back").performClick()
            waitForTag("playbook-page")
            compose.onNodeWithTag("playbook-back").performClick()
            waitForTag("market-page")

            // Removed: asked about first, then gone from the computer — and the schedule made from it stays, as the question said.
            bringMarketRow(pub)
            compose.onNode(marketRow(pub)).performTouchInput { longClick() }
            waitForTag("market-row-delete")
            compose.onNodeWithTag("market-row-delete").performClick()
            compose.onNodeWithTag("market-delete-prompt").assertTextEquals(words(R.string.mk_delete_template_confirm, pub))
            compose.onNodeWithTag("market-delete-confirm").performClick()
            waitUntil("the row is gone", 30) { compose.onAllNodes(marketRow(pub)).fetchSemanticsNodes().isEmpty() }
            assertTrue("the file is gone from the computer", library().none { it.file == files[0] })
            assertEquals("the schedule is left alone", 1, schedules().size)
        } finally {
            runCatching {
                onTheComputer { run, settings ->
                    for (sc in Workflows.schedules(run(Workflows.scheduleList(settings))).filter { it.name == pub }) run(Workflows.scheduleRemove(settings, sc.id))
                    for (f in files) run("rm -f ~/.pervio/templates/'$f'")
                }
            }
        }
    }

    /**
     * A workflow somebody shared, pasted in: its page says what it may do;
     * Install puts it in the computer's library as a file of its own; Run
     * asks only for the folder and the run's page follows it to what it
     * printed; and from then on it stands on the shelf like any other
     * template, opening in the editor with its step.
     */
    @Test fun aPastedWorkflowIsInstalledRunAndThenStandsOnTheShelf() {
        val n = nonce()
        val name = "imp-$n"
        val id = "shared-$n"
        val file = "$id.json"
        val shared = """{"id": "$id", "title": "$name", "author": "a friend", "summary": "says one word", "tags": [], "spec": {"name": "$name", "dir": "~", "steps": [{"id": "say", "backend": "claude", "prompt": "", "dependsOn": [], "command": "printf imported-$n"}]}}"""
        fun library() = onTheComputer { run, settings -> Workflows.templates(run(Workflows.templatesList(settings))).filter { it.file == file } }
        fun runs() = onTheComputer { run, settings -> Workflows.summaries(run(Workflows.list(settings))).filter { it.name == name } }
        try {
            openTheMarket()
            compose.onNodeWithTag("market-import").performClick()
            waitForTag("import-sheet")
            compose.onNodeWithTag("import-text").performTextInput(shared)
            press("import-review")
            waitForTag("market-detail")
            compose.onNodeWithTag("page-title").assertTextEquals(name)
            compose.onNodeWithTag("market-author", useUnmergedTree = true).assertTextEquals("by a friend")
            compose.onNodeWithTag("market-warning", useUnmergedTree = true).assertTextEquals("• A step runs a shell command on your server (no agent) — read it before running.")
            assertTrue("looking at it puts nothing on the computer", library().isEmpty() && runs().isEmpty())

            // Install: a file of its own in the library, which the computer reads back as this workflow.
            compose.onNodeWithTag("detail-install").performScrollTo().performClick()
            waitUntil("the key says it is installed", 60) { runCatching { compose.onNodeWithTag("detail-install").assert(hasText(words(R.string.mk_installed))) }.isSuccess }
            library().single().let { t -> assertTrue(t.ok); assertEquals(name, t.name); assertEquals("says one word", t.summary); assertEquals("printf imported-$n", t.spec!!.steps.single().command) }
            assertTrue("installing runs nothing", runs().isEmpty())

            // Run: one question — which folder — already answered with the person's own; then the run's page.
            compose.onNodeWithTag("detail-run").performScrollTo().performClick()
            waitForTag("run-sheet")
            compose.onNodeWithTag("run-dir").assertTextEquals(config.getString("projectDir"))
            compose.onNodeWithTag("run-go").performClick()
            waitForTag("monitor-page", 60)
            waitForText("imported-$n", 90)
            assertEquals("done", runs().single().status)

            // Back at the market it is one of the person's own, and opens in the editor with its step.
            compose.onNodeWithTag("monitor-back").performClick()
            waitForTag("market-detail")
            compose.onNodeWithTag("market-detail-back").performClick()
            waitForTag("market-page")
            bringMarketRow(name)
            compose.onNode(marketRow(name)).performClick()
            waitForTag("editor-page")
            compose.onNodeWithTag("wf-name").assertTextEquals(name)
            compose.onNodeWithTag("wf-step-preview", useUnmergedTree = true).assertTextEquals("$ printf imported-$n")
        } finally {
            runCatching {
                onTheComputer { run, settings ->
                    for (w in Workflows.summaries(run(Workflows.list(settings))).filter { it.name == name }) run(Workflows.delete(settings, w.wfId))
                    run("rm -f ~/.pervio/templates/'$file'")
                }
            }
        }
    }

    /**
     * Build, from the home page: the conversation opens with the builder's
     * chip on its first message and the workflow key lit. What the agent is
     * really started with is read from the computer: the builder's words
     * ahead of the person's, and the line that tells it about the computer's
     * workflows. The switch sticks to the conversation — still lit when it is
     * opened again from the plain list — and once it is turned off the next
     * turn is started without that line.
     */
    @Test fun aConversationBegunFromBuildCarriesTheBuildersWords_andTheWorkflowsContextSticksToIt() {
        fun last() = JSONObject(onTheComputer { run, _ -> run("tail -n 1 \"\$HOME/../agent.log\"") }.trim())
        fun JSONObject.args(): List<String> = getJSONArray("argv").let { a -> (0 until a.length()).map { a.getString(it) } }
        val pointer = "mcp__perviotools__"
        val asked = "digest-${nonce()}"
        // The stand-in agent files a conversation under the first line it was given — here the builder's own opening, the same every time.
        // Conversations left by earlier runs of this test would be told from this one by nothing at all: they go first.
        fun forgetBuilt() = onTheComputer { run, _ -> run("grep -l -e 'workflow-building assistant' -e 'workflow 构建助手' ~/.claude/projects/*/*.jsonl 2>/dev/null | xargs rm -f") }
        forgetBuilt()
        open(knowingTheComputer = true)
        waitForTag("status-ready", 90)
        compose.onNodeWithTag("home-build").performClick()
        waitForTag("build-picker")
        compose.onNodeWithTag("build-scratch").performClick()
        waitForTag("chat-empty")
        compose.onNode(hasText("🧩 " + words(R.string.chip_build_workflow)) and hasAnyAncestor(hasTestTag("attachment-chip")), useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("chat-wf-key").assertIsSelected()
        compose.onNodeWithTag("chat-input").performTextInput(asked)
        press("chat-send")
        // The stand-in agent answers with the first line it was given: the builder's, not the person's.
        val chinese = instrumentation.targetContext.resources.configuration.locales[0].language == "zh"
        val opening = app.pervio.core.workflow.BuilderPrompt.text(chinese).lineSequence().first()
        waitForText("PERVIO_ECHO " + opening.take(40), 90)
        // On the page: the chip and the person's own words, none of the builder's.
        compose.onNode(hasTestTag("message-chip") and hasText("🧩 " + words(R.string.chip_build_workflow)), useUnmergedTree = true).assertExists()
        compose.onNode(hasTestTag("user-message") and hasText(asked)).assertExists()
        waitUntil("the turn is over", 60) { compose.onAllNodesWithTag("chat-stop").fetchSemanticsNodes().isEmpty() }
        last().let { turn ->
            assertTrue("the builder's words lead the message", turn.getString("prompt").startsWith(app.pervio.core.workflow.BuilderPrompt.text(chinese).take(300)))
            val args = turn.args()
            val at = args.indexOf("--append-system-prompt")
            assertTrue("the agent was told about the computer's workflows: $args", at >= 0 && args[at + 1].contains(pointer))
            // In the phone's language: the English line for a phone not set to Chinese.
            assertEquals(!chinese, args[at + 1].startsWith("The Pervio workflow orchestration layer is mounted"))
        }

        // Opened again from the plain list, it is still on: the switch belongs to the conversation.
        compose.onNodeWithTag("chat-back").performClick()
        waitForTag("sessions", 60)
        waitUntil("the conversation is listed, and it is the only one that begins so", 60) { compose.onAllNodes(hasTestTag("session-row") and hasText(opening.take(30), substring = true)).fetchSemanticsNodes().size == 1 }
        compose.onNode(hasTestTag("session-row") and hasText(opening.take(30), substring = true)).performClick()
        waitUntil("the conversation is read back", 60) { compose.onAllNodesWithTag("message-chip", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("chat-wf-key").assertIsSelected()
        // What was read back is the chip again, not the builder's page of instructions.
        compose.onNode(hasTestTag("message-chip") and hasText("🧩 " + words(R.string.chip_build_workflow)), useUnmergedTree = true).assertExists()
        assertTrue(compose.onAllNodes(hasText(opening.take(30), substring = true) and hasTestTag("user-message")).fetchSemanticsNodes().isEmpty())

        // Turned off in the panel: the next turn is started without the line.
        compose.onNodeWithTag("chat-wf-key").performClick()
        waitForTag("wf-panel")
        compose.onNodeWithTag("wf-context").assertIsOn().performClick()
        compose.onNodeWithTag("chat-wf-key").performClick()
        compose.onNodeWithTag("chat-wf-key").assertIsNotSelected()
        val plain = "plain-${nonce()}"
        compose.onNodeWithTag("chat-input").performTextInput(plain)
        press("chat-send")
        waitForText("PERVIO_ECHO $plain", 90)
        waitUntil("the turn is over", 60) { compose.onAllNodesWithTag("chat-stop").fetchSemanticsNodes().isEmpty() }
        last().let { turn ->
            assertEquals(plain, turn.getString("prompt"))
            assertTrue("no word about workflows this time: ${turn.args()}", turn.args().none { it.contains(pointer) })
        }
        forgetBuilt()
    }

    /**
     * A publication on the computer — a template that keeps dated issues — is a
     * card on the home page: named, dated, with one line of today's issue and
     * the word NEW. Opened, its reader shows today's issue, turns back to
     * yesterday's, and a button in the report runs its command on the computer.
     */
    @Test fun aPublicationIsACardAtHome_itsIssuesAreReadAndTurned_andAReportButtonRunsOnTheComputer() {
        val name = "晨报-${nonce()}"
        val folder = "pub-${nonce()}"
        val file = Workflows.templateFilename(name)
        val today = java.time.LocalDate.now().toString()
        val yesterday = java.time.LocalDate.now().minusDays(1).toString()
        // Its button writes what was pressed, and for which paper, into a file beside the issues: proof the command ran, and with what.
        val spec = WorkflowSpec(name, steps = listOf(WorkflowStep("write", command = "true")), display = WorkflowDisplay(archiveDir = "~/.pervio/archives/$folder"),
            actions = listOf(WorkflowAction("https://arxiv\\.org/abs/(\\d{4}\\.\\d{4,5})", listOf("👍", "👎"), "sh -c 'printf \"%s %s\" \"\$0\" \"\$1\" > ~/.pervio/archives/$folder/pressed; echo scored' {1} {choice}")))
        fun issue(day: String, line: String) = "# $name · $day\n\n> 今日一句：$line\n\n## 必读\n\n### [A paper](https://arxiv.org/abs/2608.04962)\n\nBody of $day."
        onTheComputer { run, _ ->
            run(Workflows.templateSave(file, spec.toJson().toString()))
            // The computer lists issues newest-written first, so yesterday's is written first and a moment earlier.
            run("mkdir -p ~/.pervio/archives/$folder && printf '%b' ${shq(issue(yesterday, "yesterday-line"))} > ~/.pervio/archives/$folder/$yesterday.md && sleep 1.2 && " +
                "printf '%b' ${shq(issue(today, "today-line"))} > ~/.pervio/archives/$folder/$today.md")
        }
        try {
            open(knowingTheComputer = true)
            waitForTag("status-ready", 90)
            waitUntil("the publication's card is on the home page", 30) { compose.onAllNodes(hasTestTag("publication-card") and hasText(name)).fetchSemanticsNodes().isNotEmpty() }
            val card = compose.onNode(hasTestTag("publication-card") and hasText(name))
            card.assert(hasText(today)).assert(hasText("today-line")).assert(hasText("NEW"))
            card.performClick()
            waitForTag("reader-page")
            compose.onNodeWithTag("reader-date").assertTextEquals(today)
            waitForText("Body of $today.")
            // Back to yesterday's, read from the computer; forward again, shown at once from what was read.
            compose.onNodeWithTag("reader-older").performClick()
            waitForText("Body of $yesterday.")
            compose.onNodeWithTag("reader-date").assertTextEquals(yesterday)
            compose.onNodeWithTag("reader-older").assertIsNotEnabled()
            compose.onNodeWithTag("reader-newer").performClick()
            waitForText("Body of $today.")
            // The paper's button: its word goes to the computer with the paper's id, each as one quoted thing.
            compose.onNodeWithTag("report-action").performScrollTo().performClick()
            waitForTag("report-action-choice")
            compose.onAllNodes(hasTestTag("report-action-choice") and hasText("👎")).onFirst().performClick()
            waitForText("scored")
            assertEquals("2608.04962 👎", onTheComputer { run, _ -> run("cat ~/.pervio/archives/$folder/pressed") })
            compose.onNodeWithTag("reader-back").performClick()
            waitForTag("home-new")
        } finally {
            runCatching { onTheComputer { run, settings -> run(Workflows.templateRemove(settings, file)); run("rm -rf ~/.pervio/archives/$folder") } }
        }
    }

    @Test fun addingAComputerShowsItsFingerprintRefusesAWrongKeyAndKeepsARightOne() {
        open(knowingTheComputer = false)
        waitForTag("home-add")
        compose.onNodeWithTag("home-add").performClick()
        waitForTag("add-host")

        compose.onNodeWithTag("add-host").performTextInput(config.getString("host"))
        compose.onNodeWithTag("add-username").performTextInput(config.getString("username"))
        compose.onNodeWithTag("add-port").performTextReplacement(config.getInt("port").toString())
        compose.onNodeWithTag("add-dir").performScrollTo().performTextReplacement(config.getString("projectDir"))
        // A key the computer does not know (the sandbox's second one is only for one of its hops).
        compose.onNodeWithTag("add-secret").performScrollTo().performTextInput(config.getString("privateKey2"))
        press("add-check")

        // What is shown before anything is trusted is the computer's own key, as OpenSSH would print it.
        waitForTag("add-fingerprint")
        compose.onNodeWithTag("add-fingerprint").assertTextEquals(HostKeyLine.fingerprint(config.getString("pinnedHostKey"))!!)
        compose.onNodeWithTag("add-trust").performClick()
        waitForTag("add-problem")
        assertTrue("a computer that refused the login is not kept",
            app.pervio.data.ProfileStore(instrumentation.targetContext).profiles.isEmpty())

        compose.onNodeWithTag("add-secret").performScrollTo().performTextReplacement(config.getString("privateKey"))
        press("add-check")
        waitForTag("add-fingerprint")
        compose.onNodeWithTag("add-trust").performClick()
        waitForTag("status-ready", 90)
        compose.onNodeWithTag("home-new").assertExists()
        assertEquals(config.getString("pinnedHostKey"), app.pervio.data.ProfileStore(instrumentation.targetContext).home?.pinnedHostKey)
        assertEquals("a computer just added starts its conversations in Run", true, app.pervio.data.ProfileStore(instrumentation.targetContext).home?.runMode)
    }
}
