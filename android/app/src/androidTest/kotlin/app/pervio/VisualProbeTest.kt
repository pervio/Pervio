package app.pervio

import androidx.compose.ui.unit.dp
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.padding
import app.pervio.core.chat.ChatGroup
import app.pervio.core.chat.TranscriptTurn
import app.pervio.ui.GroupActions
import app.pervio.ui.GroupCreateSheet
import app.pervio.ui.GroupCreateSource
import app.pervio.ui.GroupRow
import app.pervio.ui.GroupScreen
import app.pervio.ui.GroupUi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.pervio.core.chat.Conversation
import app.pervio.core.events.AgentEvent
import app.pervio.core.events.BackgroundTask
import app.pervio.core.events.TaskKind
import app.pervio.core.events.ToolCall
import app.pervio.core.provision.ProvisionOutcome
import app.pervio.core.sessions.AgentBackend
import app.pervio.core.sessions.SessionSummary
import app.pervio.data.ServerProfile
import app.pervio.ui.AddComputerScreen
import app.pervio.ui.AddComputerUi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import app.pervio.core.chat.Usage
import app.pervio.ui.ChatActions
import app.pervio.ui.ChatConfig
import app.pervio.ui.ChatScreen
import app.pervio.ui.ChatUi
import app.pervio.ui.HomeScreen
import app.pervio.ui.HomeState
import app.pervio.ui.PervioTheme
import app.pervio.ui.RunBadge
import org.junit.Assume
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Locale

/**
 * Pictures of the pages in states that take a real agent to reach, for a
 * person (or a model) to look at: each is saved as a PNG beside the test
 * results (app/build/outputs/connected_android_test_additional_output). They
 * assert nothing; what they are for is being seen.
 */
@RunWith(AndroidJUnit4::class)
class VisualProbeTest {
    @get:Rule val compose = createComposeRule()

    private val out: File? = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")?.let(::File)

    private fun picture(name: String, locale: Locale, content: @Composable () -> Unit) {
        Assume.assumeTrue("nowhere to put pictures", out != null)
        compose.setContent {
            val base = LocalContext.current
            val config = Configuration(LocalConfiguration.current).apply { setLocale(locale) }
            CompositionLocalProvider(LocalContext provides base.createConfigurationContext(config), LocalConfiguration provides config) {
                PervioTheme(content = content)
            }
        }
        save(name)
    }

    /**
     * Save the screen itself (so that a sheet, a window of its own, is in the
     * picture) as [name].png. The page being settled does not mean it has
     * reached the screen: a picture taken in that gap is the window's bare
     * ground and nothing else — which is how a picture came out blank now and
     * then (seen 2026-11-26: one all-white picture in a run of 24). So the
     * screen is looked at, and taken again until something is drawn on it.
     */
    private fun save(name: String) {
        compose.waitForIdle()
        var image: Bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        var tries = 0
        while (isBare(image) && tries++ < 30) {
            Thread.sleep(100)
            image = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        }
        org.junit.Assert.assertFalse("the picture $name is a bare screen: nothing was drawn in 3 s", isBare(image))
        out!!.mkdirs()
        File(out, "$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** One colour everywhere below the status bar: nothing has been drawn yet. */
    private fun isBare(image: Bitmap): Boolean {
        val first = image.getPixel(image.width / 2, image.height / 2)
        for (y in image.height / 8 until image.height * 15 / 16 step 23) for (x in 8 until image.width step 17) if (image.getPixel(x, y) != first) return false
        return true
    }

    private val noActions = ChatActions({}, {}, {}, {}, { _, _ -> }, {}, {}, {}, {}, {})

    private fun reply(zh: Boolean): Conversation {
        val words = if (zh) "把登录页的超时从 30 秒改成 60 秒" else "Raise the login page's timeout from 30 to 60 seconds"
        val answer = if (zh)
            "## 改好了\n\n超时在 `LoginConfig.kt` 里，原来是 **30 秒**，现在是 60 秒。测试也跟着改了：\n\n```kotlin\nconst val LOGIN_TIMEOUT_SECONDS = 60\n```\n\n跑了一遍 `./gradlew test`，112 项全部通过。"
        else
            "## Done\n\nThe timeout lives in `LoginConfig.kt`. It was **30 seconds** and is now 60; the test that pinned it follows:\n\n```kotlin\nconst val LOGIN_TIMEOUT_SECONDS = 60\n```\n\nI ran `./gradlew test`: all 112 pass."
        return Conversation().userSays(words)
            .apply(AgentEvent.Initialized("s1", "claude-opus-5"))
            .apply(AgentEvent.ThinkingDelta("The constant is probably in a config file; search first."))
            .apply(AgentEvent.ToolUse(ToolCall("Grep", "Grep  LOGIN_TIMEOUT")))
            .apply(AgentEvent.ToolUse(ToolCall("Edit", "Edit  .../config/LoginConfig.kt", filePath = "/srv/app/src/config/LoginConfig.kt",
                oldString = "const val LOGIN_TIMEOUT_SECONDS = 30", newString = "const val LOGIN_TIMEOUT_SECONDS = 60", toolUseId = "t2")))
            .apply(AgentEvent.ToolUse(ToolCall("Bash", "Bash  ./gradlew test", command = "./gradlew test", toolUseId = "t3")))
            .apply(AgentEvent.TextDelta(answer))
            .apply(AgentEvent.Result("", "s1", 0.04, false, 200_000))
    }

    private fun withTasks(c: Conversation) = c.copy(board = c.board.copy(running = listOf(
        BackgroundTask("a1", "Review the diff", 0, TaskKind.Agent), BackgroundTask("b1", "npm run build", 0, TaskKind.Command))))

    private fun replyPicture(tag: String, locale: Locale, zh: Boolean) = picture("chat-reply-$tag", locale) {
        ChatScreen(ChatUi(conversation = withTasks(reply(zh)), title = reply(zh).messages[0].text, projectDir = "~/app", runMode = true, runId = "r1"), noActions)
    }

    @Test fun aReplyInEnglish() = replyPicture("en", Locale.ENGLISH, zh = false)

    @Test fun aReplyInChinese() = replyPicture("zh", Locale.SIMPLIFIED_CHINESE, zh = true)

    @Test fun aStoppedTool() {
        val ask = AgentEvent.PermissionRequest("r1", ToolCall("Bash", "Bash  rm -rf build && ./gradlew assembleRelease",
            command = "rm -rf build && ./gradlew assembleRelease", toolUseId = "t9"))
        picture("chat-approval-zh", Locale.SIMPLIFIED_CHINESE) {
            ChatScreen(ChatUi(conversation = reply(true).userSays("打一个正式包").apply(AgentEvent.TextDelta("先清掉旧的构建产物。")).apply(ask),
                title = "打一个正式包", projectDir = "~/app", permissionMode = "default", busy = true), noActions)
        }
    }

    private fun homePicture(name: String, locale: Locale, zh: Boolean) {
        val profile = ServerProfile(name = "Mac mini", host = "192.168.1.20", username = "me", pinnedHostKey = "x", projectDir = "~/app")
        // A fixed clock, so the greeting and the "5 minutes ago" under each row
        // are the same in every picture: a Wednesday afternoon.
        val now = java.util.GregorianCalendar(2026, java.util.Calendar.AUGUST, 12, 15, 4).timeInMillis
        val ago = { minutes: Int -> now / 1000 - minutes * 60L }
        val sessions = listOf(
            SessionSummary("s1", if (zh) "把登录页的超时从 30 秒改成 60 秒" else "Raise the login page's timeout to 60 seconds", modified = ago(5), backend = AgentBackend.Claude),
            SessionSummary("s2", if (zh) "打一个正式包" else "Build a release", modified = ago(62), backend = AgentBackend.Claude),
            SessionSummary("s3", if (zh) "查一下上周的崩溃日志" else "Look through last week's crash logs", modified = ago(130), backend = AgentBackend.Codex),
            SessionSummary("s4", if (zh) "给设置页加一个开关" else "Add a switch to the settings page", modified = ago(60 * 26), backend = AgentBackend.Cursor))
        picture(name, locale) {
            HomeScreen(HomeState.Ready(profile, ProvisionOutcome.UpToDate, sessions, mapOf("s1" to RunBadge.Running, "s2" to RunBadge.Waiting)),
                listOf(profile), {}, {}, {}, {}, {}, {}, {}, now = now)
        }
    }

    @Test fun home() = homePicture("home-zh", Locale.SIMPLIFIED_CHINESE, zh = true)

    @Test fun homeInEnglish() = homePicture("home-en", Locale.ENGLISH, zh = false)

    @Test fun noComputerYet() = picture("home-empty-zh", Locale.SIMPLIFIED_CHINESE) {
        HomeScreen(HomeState.NoComputer, emptyList(), {}, {}, {}, {}, {}, {}, {})
    }

    @Test fun aNewConversation() = picture("chat-new-zh", Locale.SIMPLIFIED_CHINESE) {
        ChatScreen(ChatUi(projectDir = "~/app", config = ChatConfig(model = "claude-opus-5")), noActions)
    }

    private val usage = Usage(Usage.Window(38.0, "2026-08-01T12:00:00Z"), Usage.Window(51.0, "2026-08-05T00:00:00Z"))

    private fun settingsPicture(name: String, ui: ChatUi) {
        Assume.assumeTrue("nowhere to put pictures", out != null)
        compose.setContent { PervioTheme { ChatScreen(ui, noActions) } }
        compose.onNodeWithTag("chat-agent").performClick()
        compose.onNodeWithTag("chat-settings").performClick()
        save(name)
    }

    @Test fun aPlanToReview() = picture("chat-plan", Locale.ENGLISH) {
        ChatScreen(ChatUi(conversation = reply(false), projectDir = "~/app", permissionMode = "plan",
            plan = "## Raise the login timeout\n\n1. Change `LOGIN_TIMEOUT_SECONDS` from **30** to **60** in `LoginConfig.kt`\n2. Update the test that pins it\n3. Run `./gradlew test`\n\nNothing else reads the constant."), noActions)
    }

    @Test fun theTaskList() {
        Assume.assumeTrue("nowhere to put pictures", out != null)
        val now = System.currentTimeMillis()
        val board = app.pervio.core.events.BackgroundBoard(
            running = listOf(
                BackgroundTask("a1", "Review the diff", now - 138_000, TaskKind.Agent, agentType = "code-reviewer", tokens = 12_300, toolUses = 4, activity = "Reading LoginConfig.kt"),
                BackgroundTask("b1", "npm run build", now - 20_000, TaskKind.Command, parentId = "a1"),
                BackgroundTask("a2", "Check the changelog", now - 61_000, TaskKind.Agent, agentType = "general-purpose", tokens = 3_100, toolUses = 2)),
            done = listOf(
                app.pervio.core.events.BackgroundTaskRecord("c1", "Run the linter", 62.0, "completed", TaskKind.Command, summary = "No problems found."),
                app.pervio.core.events.BackgroundTaskRecord("c2", "Fetch the release notes", 9.0, "failed", TaskKind.Agent, agentType = "Explore", tokens = 800)))
        compose.setContent { PervioTheme { ChatScreen(ChatUi(conversation = reply(true).copy(board = board), projectDir = "~/app", runMode = true, runId = "r1", busy = true, usage = usage), noActions) } }
        compose.onNodeWithTag("chat-tasks").performClick()
        save("chat-tasks-zh")
    }

    @Test fun aRichReply() = picture("chat-rich", Locale.ENGLISH) {
        val answer = "## Results\n\nThree things changed, *none* of them risky:\n\n1. The timeout is **60 s**\n2. The test follows\n   - it reads the constant\n3. ~~The old flag~~ is gone\n\n" +
            "| File | Lines | Note |\n|---|---:|---|\n| `LoginConfig.kt` | 1 | the constant |\n| `LoginTest.kt` | 4 | see [the PR](https://example.com/pr/12) |\n\n" +
            "> Nothing else reads it.\n\n---\n\n$$\nt_{new} = 2 \\cdot t_{old}\n$$"
        ChatScreen(ChatUi(conversation = Conversation().userSays("What changed?").apply(AgentEvent.TextDelta(answer)).streamEnded(), projectDir = "~/app"), noActions)
    }

    @Test fun anEditOpened() {
        Assume.assumeTrue("nowhere to put pictures", out != null)
        val edit = ToolCall("Edit", "Edit  .../config/LoginConfig.kt", filePath = "/srv/app/src/config/LoginConfig.kt",
            oldString = "object LoginConfig {\n    // seconds\n    const val LOGIN_TIMEOUT_SECONDS = 30\n    const val RETRIES = 3\n}",
            newString = "object LoginConfig {\n    // seconds\n    const val LOGIN_TIMEOUT_SECONDS = 60\n    const val RETRIES = 3\n    const val BACKOFF = true\n}", toolUseId = "t2")
        compose.setContent { PervioTheme { ChatScreen(ChatUi(conversation = reply(false), projectDir = "~/app", detail = edit), noActions) } }
        save("chat-diff")
    }

    @Test fun attachments() = picture("chat-attachments-zh", Locale.SIMPLIFIED_CHINESE) {
        val c = Conversation(sessionId = "s").userSays("这两个文件里写了什么？", chips = listOf("🖼 image-ab12cd.jpg", "📎 发布说明.md"), wire = "…")
            .apply(AgentEvent.TextDelta("一张登录页的截图，和这次发布的说明。")).streamEnded()
        ChatScreen(ChatUi(conversation = c, projectDir = "~/app", uploading = 0.42f,
            attachments = listOf(app.pervio.core.chat.Attachment("x", "/home/u/.pervio/uploads/0123456789abcdef0123456789abcdef-设计稿.png", isImage = true))), noActions)
    }

    /** A solid-colour picture standing in for a photo's thumbnail. */
    private fun swatch(): Bitmap = Bitmap.createBitmap(40, 40, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF4F8FBF.toInt()) }

    @Test fun foldersAndWhatIsWaitingAboveTheField() = picture("chat-folders-zh", Locale.SIMPLIFIED_CHINESE) {
        val photo = app.pervio.core.chat.Attachment("image-ab12cd.jpg", "/home/u/.pervio/uploads/0123456789abcdef0123456789abcdef-image-ab12cd.jpg", isImage = true)
        val c = Conversation(sessionId = "s").userSays("把官网首页的页头改一下", chips = listOf("📁 site"), wire = "附带目录:/home/u/work/site\n…\n\n把官网首页的页头改一下")
            .apply(AgentEvent.TextDelta("改好了，页头的高度从 72 改成了 64。")).streamEnded()
        ChatScreen(ChatUi(conversation = c, projectDir = "~/app", dirs = listOf("/home/u/work/site", "/home/u/work/docs"), namedDirs = listOf("/home/u/old/landing"),
            attachments = listOf(app.pervio.core.chat.Attachments.directory("/home/u/work/assets"), photo,
                app.pervio.core.chat.Attachment("🧵 app · 帮我把登录流程理一…", "/home/u/.pervio/uploads/x-context-1a2b3c4d.md", isContext = true),
                app.pervio.core.chat.Attachment("📄 CLAUDE.md", "/home/u/.pervio/uploads/y-CLAUDE.md.md", isContext = true)),
            thumbs = mapOf(photo.path to swatch())), noActions)
    }

    private val contextSource: app.pervio.ui.ContextSource get() {
        val now = System.currentTimeMillis() / 1000
        return app.pervio.ui.ContextSource(
            projects = { listOf(app.pervio.core.sessions.ProjectInfo("/home/u/work/site", 12, now - 1800), app.pervio.core.sessions.ProjectInfo("/home/u/app", 3, now - 86_400),
                app.pervio.core.sessions.ProjectInfo("/home/u/a-folder-with-a-very-long-name-that-cannot-fit-on-one-line/notes", 1, now - 400_000)) },
            sessions = { listOf(
                app.pervio.core.sessions.SessionSummary("s-now", preview = "把登录页的超时从 30 秒改成 60 秒", modified = now - 60),
                app.pervio.core.sessions.SessionSummary("s-a", preview = "帮我把 Pervio 的登录流程理一遍，看看哪里会卡住，尤其是换了密钥以后第一次连接的时候", modified = now - 7200),
                app.pervio.core.sessions.SessionSummary("s-b", preview = "codex 也看看连接层", modified = now - 90_000, backend = AgentBackend.Codex)) },
            docs = { listOf(
                app.pervio.core.sessions.ProjectDoc("/home/u/app/CLAUDE.md", "claude-md", "CLAUDE.md", 4200),
                app.pervio.core.sessions.ProjectDoc("/home/u/app/AGENTS.md", "agents-md", "AGENTS.md", 900),
                app.pervio.core.sessions.ProjectDoc("/home/u/.claude/projects/-home-u-app/memory/MEMORY.md", "memory", "MEMORY.md", 1300)) },
            search = { listOf(
                app.pervio.core.sessions.SessionSearchHit("/home/u/work/site", "h1", AgentBackend.Codex, now - 500, "…先把登录页的超时改掉，再看首页的页头为什么在窄屏上会换行，顺便把按钮的颜色对一下…", "首页页头"),
                app.pervio.core.sessions.SessionSearchHit("/home/u/app", "s-now", null, now - 60, "把登录页的超时从 30 秒改成 60 秒", "把登录页的超时从 30 秒改成 60 秒")) },
        )
    }

    /** The Context page, in three states: the folders, inside one with things ticked, and a search's hits. */
    private fun contextPicture(name: String, then: () -> Unit) {
        Assume.assumeTrue("nowhere to put pictures", out != null)
        val actions = ChatActions({}, {}, {}, {}, { _, _ -> }, {}, {}, {}, {}, {}, context = contextSource)
        compose.setContent { PervioTheme { ChatScreen(ChatUi(conversation = reply(true).copy(sessionId = "s-now"), projectDir = "/home/u/app"), actions) } }
        compose.onNodeWithTag("chat-plus").performClick()
        compose.onNodeWithTag("attach-context").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("context-project").fetchSemanticsNodes().isNotEmpty() }
        then()
        save(name)
    }

    @Test fun theContextPage() = contextPicture("context-folders-zh") {}

    @Test fun insideAFolderOnTheContextPage() = contextPicture("context-folder-zh") {
        compose.onAllNodesWithTag("context-project")[0].performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("context-row").fetchSemanticsNodes().size == 3 }
        compose.onAllNodesWithTag("context-doc")[0].performClick()
        compose.onAllNodesWithTag("context-row")[1].performClick()
    }

    @Test fun aSearchOnTheContextPage() = contextPicture("context-search-zh") {
        compose.onNodeWithTag("context-search").performTextInput("登录页")
        compose.onNodeWithTag("context-search").performImeAction()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("context-hit").fetchSemanticsNodes().size == 2 }
        androidx.test.espresso.Espresso.closeSoftKeyboard()
    }

    @Test fun theComputersFiles() {
        Assume.assumeTrue("nowhere to put pictures", out != null)
        val now = System.currentTimeMillis() / 1000
        val listing = app.pervio.core.chat.ServerFs.Listing("/home/u/work/site", listOf(
            app.pervio.core.chat.ServerFs.Entry("src", isDir = true, mtime = now - 3600),
            app.pervio.core.chat.ServerFs.Entry("shared", isDir = true, mtime = now - 86_400, link = "/home/u/work/shared-components"),
            app.pervio.core.chat.ServerFs.Entry("README.md", isDir = false, size = 2100, mtime = now - 7200),
            app.pervio.core.chat.ServerFs.Entry("a-file-with-a-very-long-name-that-will-not-fit-on-one-line.config.json", isDir = false, size = 1_480_000, mtime = now - 400_000),
            app.pervio.core.chat.ServerFs.Entry(".env", isDir = false, size = 120, mtime = now - 500)), total = 5)
        compose.setContent { PervioTheme { ChatScreen(ChatUi(conversation = reply(true), projectDir = "~/app", files = listing), noActions) } }
        save("files-zh")
    }

    // ---- looking through a computer's folders

    private val folderRows: List<SessionSummary> get() {
        val now = System.currentTimeMillis() / 1000
        return listOf(
            SessionSummary("k", preview = "发布前的检查清单", modified = now - 99_000, pinned = true, pinnedAt = 5),
            SessionSummary("n", preview = "把官网首页的页头改一下，窄屏上不要换行，按钮的颜色也对一下", modified = now - 60, dirs = listOf("/home/u/work/site", "/home/u/work/assets")),
            SessionSummary("c", preview = "codex 看了一遍构建脚本", modified = now - 4000, backend = AgentBackend.Codex))
    }

    @Test fun homeWithFolders() = picture("home-folders-zh", Locale.SIMPLIFIED_CHINESE) {
        val now = System.currentTimeMillis()
        val profile = app.pervio.data.ServerProfile(name = "书房的电脑", host = "studio.local", username = "me", projectDir = "~", pinnedHostKey = "k")
        val site = app.pervio.core.sessions.HomeProject("/home/u/work/site", 12, now / 1000 - 600, folderRows.take(2))
        val docs = app.pervio.core.sessions.HomeProject("/home/u/work/docs", 1, now / 1000 - 90_000, emptyList())
        HomeScreen(HomeState.Ready(profile, ProvisionOutcome.UpToDate, listOf(SessionSummary("h", preview = "今天天气怎么样", modified = now / 1000 - 120)),
            mapOf("n" to RunBadge.Running), projects = listOf(site, docs), openFolders = setOf(site.path)), listOf(profile), {}, {}, {}, {}, {}, {}, {}, now = now)
    }

    @Test fun aFoldersConversations() = picture("folder-zh", Locale.SIMPLIFIED_CHINESE) {
        app.pervio.ui.FolderScreen(app.pervio.ui.FolderUi("/home/u/work/site", folderRows, runs = mapOf("n" to RunBadge.Waiting)), {}, {}, { _, _ -> }, { _, _ -> }, {}, {}, {})
    }

    private val dirSource: app.pervio.ui.DirSource get() {
        val now = System.currentTimeMillis() / 1000
        return app.pervio.ui.DirSource(
            list = { app.pervio.core.chat.ServerFs.Listing("/home/u", listOf(app.pervio.core.chat.ServerFs.Entry("Documents", isDir = true), app.pervio.core.chat.ServerFs.Entry("Downloads", isDir = true)), 2) },
            recent = { listOf(app.pervio.core.sessions.ProjectInfo("/home/u/work/site", 12, now - 600), app.pervio.core.sessions.ProjectInfo("/home/u/app", 3, now - 90_000)) })
    }

    @Test fun aComputersFolders() = picture("projects-zh", Locale.SIMPLIFIED_CHINESE) {
        app.pervio.ui.ProjectsScreen(app.pervio.ui.ProjectsUi("书房的电脑", listOf(app.pervio.core.sessions.ProjectInfo("/home/u/work/site", 12, 0), app.pervio.core.sessions.ProjectInfo("/home/u/app", 3, 0),
            app.pervio.core.sessions.ProjectInfo("/home/u/a-folder-with-a-very-long-name-that-cannot-fit-on-one-line/notes", 1, 0)), defaultDir = "/home/u/app"), dirSource, {}, {}, {}, {})
    }

    @Test fun choosingADirectory() {
        Assume.assumeTrue("nowhere to put pictures", out != null)
        compose.setContent { PervioTheme { app.pervio.ui.DirectoryPickerSheet(dirSource, "/home/u/app", {}, {}) } }
        compose.onNodeWithTag("dir-typed").performTextInput("~/Do")
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("dir-chip").fetchSemanticsNodes().size == 2 }
        androidx.test.espresso.Espresso.closeSoftKeyboard()
        save("dir-picker-zh")
    }

    @Test fun aRouteOfTwoHops() {
        Assume.assumeTrue("nowhere to put pictures", out != null)
        compose.setContent {
            PervioTheme {
                app.pervio.ui.AddComputerScreen(app.pervio.ui.AddComputerUi(name = "机房的电脑", host = "10.0.0.9", username = "me", projectDir = "~/work", editing = true,
                    route = listOf(
                        app.pervio.ui.HopForm(id = "h1", host = "bastion.example.com", port = "2222", pinnedHostKey = "ssh-ed25519 AAAA", open = false),
                        app.pervio.ui.HopForm(id = "h2", host = "10.0.0.7", username = "ops", auth = app.pervio.data.HopAuth.PrivateKey, saved = true,
                            probed = "ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIOjw9Qli3RiUHPRvZPH1SsJmDWuqA4zvR3LAPvW2NfSR"))), {}, {}, {}, {}, {}, {})
            }
        }
        // The route sits below the first screenful: brought up for the picture.
        compose.onNodeWithTag("hop-remove").performScrollTo()
        save("route-zh")
    }

    private val providerEngines: app.pervio.core.chat.Engines get() = app.pervio.core.chat.Engines("/opt/homebrew/bin/claude", "/opt/homebrew/bin/codex", "/usr/local/bin/agent", "",
        providers = listOf(
            app.pervio.core.chat.ProviderInfo("glm", "claude", "智谱 GLM", "https://open.bigmodel.cn/api/anthropic", listOf("glm-5", "glm-5-air"), "glm-5", hasKey = true, modelsSource = "live"),
            app.pervio.core.chat.ProviderInfo("kimi", "codex", "Kimi", "https://api.moonshot.cn/v1", listOf("kimi-k2"), "kimi-k2", hasKey = false, modelsSource = "preset"),
            app.pervio.core.chat.ProviderInfo("claude-settings", "claude", "From settings.json", "https://corp.example/anthropic", listOf("corp-1"), "corp-1", hasKey = true, source = "claude-settings")),
        presets = listOf(app.pervio.core.chat.ProviderPreset("kimi", "Kimi", note = "Moonshot 的编程套餐，按地区发钥匙。", models = listOf("kimi-k2"), defaultModel = "kimi-k2", regions = listOf(
            app.pervio.core.chat.ProviderPreset.Region("cn", "中国区", "https://api.moonshot.cn/anthropic", "https://api.moonshot.cn/v1", "https://api.moonshot.cn/v1/models"),
            app.pervio.core.chat.ProviderPreset.Region("intl", "国际版", "https://api.moonshot.ai/anthropic", "https://api.moonshot.ai/v1", "")))), cursorKey = false, cursorLogin = false)

    @Test fun aComputersProvidersAndSignIns() {
        Assume.assumeTrue("nowhere to put pictures", out != null)
        compose.setContent {
            PervioTheme {
                app.pervio.ui.AddComputerScreen(app.pervio.ui.AddComputerUi(name = "书房的电脑", host = "studio.local", username = "me", editing = true), {}, {}, {}, {}, {}, {},
                    providers = app.pervio.ui.ProviderActions(app.pervio.ui.ProvidersUi(providerEngines, claudeNote = app.pervio.ui.ProvidersUi.Outcome(true))))
            }
        }
        compose.onNodeWithTag("cursor-login").performScrollTo()
        save("computer-providers-zh")
    }

    @Test fun addingAProvider() {
        Assume.assumeTrue("nowhere to put pictures", out != null)
        compose.setContent { PervioTheme { app.pervio.ui.ProviderFormSheet(app.pervio.ui.ProviderActions(app.pervio.ui.ProvidersUi(providerEngines)), null, AgentBackend.Claude, {}, {}) } }
        compose.onNodeWithTag("provider-vendor").performClick()
        compose.onNodeWithTag("provider-vendor-1").performClick()
        compose.onNodeWithTag("provider-region").performClick()
        compose.onNodeWithTag("provider-region-0").performClick()
        compose.onNodeWithTag("provider-url").performScrollTo().performTextInput("")
        androidx.test.espresso.Espresso.closeSoftKeyboard()
        save("provider-form-zh")
    }

    @Test fun settingsOnAProvider() {
        Assume.assumeTrue("nowhere to put pictures", out != null)
        val on = ChatActions({}, {}, {}, {}, { _, _ -> }, {}, {}, {}, {}, {}, providers = app.pervio.ui.ProviderActions(app.pervio.ui.ProvidersUi(providerEngines)))
        compose.setContent {
            PervioTheme {
                ChatScreen(ChatUi(conversation = reply(true), projectDir = "~/app", providers = providerEngines.providers(AgentBackend.Claude),
                    config = app.pervio.ui.ChatConfig(model = "glm-5", provider = "glm")), on)
            }
        }
        compose.onNodeWithTag("chat-agent").performClick()
        compose.onNodeWithTag("chat-settings").performClick()
        compose.onNodeWithTag("config-model-pick").performScrollTo()
        save("chat-settings-provider-zh")
    }

    @Test fun theCheckUp() {
        Assume.assumeTrue("nowhere to put pictures", out != null)
        val checks = listOf(app.pervio.core.provision.ConnectDoctor.Check("ssh", app.pervio.core.provision.ConnectDoctor.Verdict.Pass, app.pervio.core.provision.ConnectDoctor.Finding.SshPass)) +
            app.pervio.core.provision.ConnectDoctor.judge("CLAUDE=/opt/homebrew/bin/claude\nCREDS=no\nPYTHON=\nSCRIPTS=no\n")
        compose.setContent { PervioTheme { app.pervio.ui.DoctorSheet(app.pervio.ui.DoctorUi(checks), {}, {}) } }
        save("doctor-zh")
    }

    /** The check-up of a computer with Codex alone (no red), and of one with no agent at all (three red rows with how to install each). */
    @Test fun theCheckUpWithCodexAlone_andWithNoAgent() {
        Assume.assumeTrue("nowhere to put pictures", out != null)
        val ssh = app.pervio.core.provision.ConnectDoctor.Check("ssh", app.pervio.core.provision.ConnectDoctor.Verdict.Pass, app.pervio.core.provision.ConnectDoctor.Finding.SshPass)
        var probe by androidx.compose.runtime.mutableStateOf("CLAUDE=\nCREDS=no\nCODEX=/Users/me/.local/bin/codex\nCURSOR=\nPYTHON=/usr/bin/python3\nSCRIPTS=yes\n")
        compose.setContent { PervioTheme { app.pervio.ui.DoctorSheet(app.pervio.ui.DoctorUi(listOf(ssh) + app.pervio.core.provision.ConnectDoctor.judge(probe)), {}, {}) } }
        save("doctor-codex-only-zh")
        probe = "CLAUDE=\nCREDS=no\nCODEX=\nCURSOR=\nPYTHON=/usr/bin/python3\nSCRIPTS=yes\n"
        // The page has changed when its four red marks are there; a frame later they are on the screen (taken sooner, the picture was the page before).
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("doctor-fail", useUnmergedTree = true).fetchSemanticsNodes().size == 4 }
        Thread.sleep(400)
        save("doctor-no-agent-zh")
    }

    @Test fun settings() = picture("settings-zh", Locale.SIMPLIFIED_CHINESE) {
        app.pervio.ui.SettingsScreen("", app.pervio.data.AppSettings.TextSize.System, notifyMode = app.pervio.push.NotifyMode.NoContent, onLanguage = {}, onTextSize = {}, onNotifyMode = {}, onPrivacy = {}, onDone = {}, notifyBehind = listOf("studio"))
    }

    @Test fun conversationSettings() = settingsPicture("chat-settings-claude",
        ChatUi(conversation = reply(false), projectDir = "~/app", usage = usage, config = ChatConfig(model = "claude-opus-5", effort = "high")))

    @Test fun conversationSettingsForAntigravity() = settingsPicture("chat-settings-antigravity",
        ChatUi(agent = AgentBackend.Antigravity, projectDir = "~/app", config = ChatConfig(model = "gemini-4-neon-high"), permissionMode = "plan"))

    /** A short exchange in which the agent has said which model it runs (the other pictures' reply names Claude's). */
    private fun said(model: String) = Conversation().userSays("Raise the login page's timeout from 30 to 60 seconds.")
        .apply(AgentEvent.Initialized("s-vendor", model)).apply(AgentEvent.TextDelta("Done — the timeout is 60 seconds now.")).apply(AgentEvent.Result("", "s-vendor", 0.0, false, 0))

    /** The top of the page with someone else behind the agent: a Gemini model under Antigravity, a Claude one under Cursor, a third-party provider under Claude Code. */
    @Test fun theMakersMarkBesideTheModel() {
        picture("chat-vendor-antigravity", Locale.ENGLISH) {
            ChatScreen(ChatUi(agent = AgentBackend.Antigravity, conversation = said("gemini-4-neon-high"), projectDir = "~/app", config = ChatConfig(model = "gemini-4-neon-high")), noActions)
        }
    }

    @Test fun theMakersMarkBesideACursorModel() {
        picture("chat-vendor-cursor", Locale.ENGLISH) {
            ChatScreen(ChatUi(agent = AgentBackend.Cursor, conversation = said("claude-opus-5-thinking-high"), projectDir = "~/app", config = ChatConfig(model = "claude-opus-5-thinking-high")), noActions)
        }
    }

    @Test fun aProvidersMarkBesideTheModel() {
        val glm = app.pervio.core.chat.ProviderInfo("glm", "claude", "智谱 GLM", "https://open.bigmodel.cn/api/anthropic", listOf("glm-5"), "glm-5", hasKey = true, preset = "glm")
        picture("chat-vendor-provider", Locale.ENGLISH) {
            ChatScreen(ChatUi(conversation = reply(false), projectDir = "~/app", providers = listOf(glm), config = ChatConfig(model = "glm-5", provider = "glm")), noActions)
        }
    }

    @Test fun conversationSettingsForCodex() = settingsPicture("chat-settings-codex",
        ChatUi(agent = AgentBackend.Codex, projectDir = "~/app", config = ChatConfig(model = "gpt-5.6-sol", codexSandbox = "workspace-write")))

    @Test fun aRunningTurn() {
        val going = reply(true).userSays("顺便把 CHANGELOG 也更新一下")
            .apply(AgentEvent.ToolUse(ToolCall("Edit", "Edit  CHANGELOG.md", filePath = "/srv/app/CHANGELOG.md", oldString = "", newString = "x", toolUseId = "t7")))
            .apply(AgentEvent.TextDelta("好，CHANGELOG.md 已补上这条修复。测试还在跑。"))
        picture("chat-running-zh", Locale.SIMPLIFIED_CHINESE) {
            ChatScreen(ChatUi(conversation = withTasks(going).apply(AgentEvent.ContextUsage(84_000)), projectDir = "~/app", runMode = true, runId = "r1", busy = true, usage = usage), noActions)
        }
    }

    @Test fun aStoppedEditInEnglish() {
        val ask = AgentEvent.PermissionRequest("r1", ToolCall("Edit", "Edit  .../config/LoginConfig.kt", filePath = "/srv/app/src/config/LoginConfig.kt",
            oldString = "const val LOGIN_TIMEOUT_SECONDS = 30", newString = "const val LOGIN_TIMEOUT_SECONDS = 60", toolUseId = "t9"))
        picture("chat-approval-en", Locale.ENGLISH) {
            ChatScreen(ChatUi(conversation = Conversation().userSays("Raise the timeout").apply(AgentEvent.TextDelta("Changing the constant.")).apply(ask),
                title = "Raise the timeout", projectDir = "~/app", permissionMode = "default", busy = true), noActions)
        }
    }

    @Test fun addingAComputer() {
        val form = AddComputerUi(host = "192.168.1.20", username = "me", secret = "x",
            hostKey = "ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAILFdFVhp9mJiK1Acxaejx0/MogpVPYsYTbT0bvSR60Dn")
        picture("add-form-zh", Locale.SIMPLIFIED_CHINESE) { AddComputerScreen(form.copy(secret = "", problem = AddComputerUi.Problem.Missing), {}, {}, {}, {}, {}, {}) }
    }

    @Test fun confirmingAComputer() {
        val form = AddComputerUi(host = "192.168.1.20", username = "me", secret = "x", step = AddComputerUi.Step.Confirm,
            hostKey = "ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAILFdFVhp9mJiK1Acxaejx0/MogpVPYsYTbT0bvSR60Dn")
        picture("add-confirm-zh", Locale.SIMPLIFIED_CHINESE) { AddComputerScreen(form, {}, {}, {}, {}, {}, {}) }
    }

    // ---- groups

    private fun groupMember(session: String, backend: String, perm: String? = null, sandbox: String? = null) = ChatGroup.Member(session, backend, perm = perm, sandbox = sandbox)
    private fun groupPane(session: String, agent: AgentBackend, vararg turns: TranscriptTurn) = ChatUi(conversation = Conversation(sessionId = session).loaded(turns.toList()), agent = agent)
    private val noGroupActions = GroupActions({}, {}, {}, { _, _ -> }, {}, { _, _ -> }, {}, {}, {})

    private fun groupPicture(name: String, locale: Locale, group: ChatGroup, panes: Map<String, ChatUi?>, draft: String = "") = picture(name, locale) {
        GroupScreen(GroupUi(group, draft = draft), panes, paneActions = { noActions }, composer = ChatUi(), composerOn = noActions, on = noGroupActions)
    }

    @Test fun aBrainstormWithItsConclusion() {
        val asked = "登录超时先改前端还是先改网关？"
        val group = ChatGroup(id = "g1", dir = "~/app", mode = "parallel", primary = groupMember("s-p", "claude", perm = "plan"), members = listOf(groupMember("s-m", "codex", sandbox = "read-only")),
            round = ChatGroup.Round(1, "done", asked, mapOf("p" to "r1", "m0" to "r2"), mapOf("p" to "a", "m0" to "b"), "r3",
                "分歧：Claude 主张先改网关（前端只是读它的值），Codex 主张两边同时改、用一个开关切换。\n结论：先改网关并加开关，前端下一版跟上；两边都同意 60 秒这个数。"))
        groupPicture("group-brainstorm-zh", Locale.SIMPLIFIED_CHINESE, group, mapOf(
            "p" to groupPane("s-p", AgentBackend.Claude, TranscriptTurn("user", asked, via = "human"),
                TranscriptTurn("assistant", "先改网关。前端的 30 秒只是照着网关的值写的，网关不动，前端改了也会被它先断开。"),
                TranscriptTurn("user", "汇总这一轮：先列分歧，再给结论。", via = "synth"), TranscriptTurn("assistant", "分歧在于要不要同时改两边。结论见上。")),
            "m0" to groupPane("s-m", AgentBackend.Codex, TranscriptTurn("user", asked, via = "human"),
                TranscriptTurn("assistant", "两边一起改更稳：网关和前端各加一个开关，先在预发布打开，观察一天再全量。"))))
    }

    @Test fun aBrainstormRoundGoingInEnglish() {
        val asked = "Raise the login timeout in the gateway first, or in the web app?"
        val group = ChatGroup(id = "g1", dir = "~/app", mode = "parallel", primary = groupMember("s-p", "claude", perm = "plan"), members = listOf(groupMember("", "codex", sandbox = "read-only")),
            round = ChatGroup.Round(1, "answering", asked, runs = mapOf("p" to "r1", "m0" to "r2"), answers = mapOf("p" to "a")))
        groupPicture("group-brainstorm-going-en", Locale.ENGLISH, group, mapOf(
            "p" to groupPane("s-p", AgentBackend.Claude, TranscriptTurn("user", asked, via = "human"),
                TranscriptTurn("assistant", "The gateway first. The web app's 30 seconds only mirrors the gateway's; raise it alone and the gateway still cuts the request.")),
            "m0" to null), draft = "and the mobile app?")
    }

    @Test fun aSupervisedTaskThatNeedsThePerson() {
        val task = ChatGroup.WatchTask(n = 2, goal = "把超时改成 60 秒", round = 2, state = "waiting",
            rounds = listOf(ChatGroup.WatchRound(1, "r1", "r2", "继续", "测试没跟着改"), ChatGroup.WatchRound(2, "r3", "r4", "需要你", "…")),
            question = "旧的 30 秒常量还有两处在用：一起改掉，还是留一个版本再删？")
        val group = ChatGroup(id = "g2", dir = "~/app", mode = "watch", autoSynth = false, primary = groupMember("s-p", "claude", perm = "acceptEdits"),
            members = listOf(groupMember("s-w", "codex", sandbox = "read-only")), watch = ChatGroup.Watch(task))
        groupPicture("group-watch-waiting-zh", Locale.SIMPLIFIED_CHINESE, group, mapOf(
            "p" to groupPane("s-p", AgentBackend.Claude, TranscriptTurn("user", "把超时改成 60 秒", via = "human"),
                TranscriptTurn("assistant", "改好了：`LoginConfig.kt` 里的常量和它的测试。"),
                TranscriptTurn("user", "监督者的意见：测试没跟着改。", via = "watcher"), TranscriptTurn("assistant", "测试已补上，112 项全部通过。")),
            "m0" to groupPane("s-w", AgentBackend.Codex, TranscriptTurn("assistant", "需要你"))))
    }

    @Test fun aSupervisedTaskGoingRound() {
        val task = ChatGroup.WatchTask(n = 1, goal = "Raise the timeout to 60 seconds", round = 2, state = "reviewing",
            rounds = listOf(ChatGroup.WatchRound(1, "r1", "r2", "继续", "the test still pins 30"), ChatGroup.WatchRound(2, "r3", "r4")))
        val group = ChatGroup(id = "g2", dir = "~/app", mode = "watch", autoSynth = false, primary = groupMember("s-p", "claude", perm = "acceptEdits"),
            members = listOf(groupMember("s-w", "codex", sandbox = "read-only")), watch = ChatGroup.Watch(task))
        groupPicture("group-watch-going-en", Locale.ENGLISH, group, mapOf(
            "p" to groupPane("s-p", AgentBackend.Claude, TranscriptTurn("user", "Raise the timeout to 60 seconds", via = "human"),
                TranscriptTurn("assistant", "Done: the constant in `LoginConfig.kt`."),
                TranscriptTurn("user", "The watcher's feedback: the test still pins 30.", via = "watcher"), TranscriptTurn("assistant", "The test follows now; all 112 pass.")),
            "m0" to groupPane("s-w", AgentBackend.Codex, TranscriptTurn("assistant", "继续"))))
    }

    @Test fun twoWindows() {
        val group = ChatGroup(id = "g3", dir = "~/app", mode = "duo", primary = groupMember("s-p", "claude", perm = "auto"), members = listOf(groupMember("s-m", "codex")),
            duo = ChatGroup.Duo(live = mapOf("m0" to "r9"), last = mapOf("p" to "r1", "m0" to "r2")))
        groupPicture("group-duo-zh", Locale.SIMPLIFIED_CHINESE, group, mapOf(
            "p" to groupPane("s-p", AgentBackend.Claude, TranscriptTurn("user", "缓存放在哪一层？", via = "human"), TranscriptTurn("assistant", "放在网关后面、服务前面：一处失效，处处生效。")),
            "m0" to groupPane("s-m", AgentBackend.Codex, TranscriptTurn("user", "缓存放在哪一层？", via = "human"), TranscriptTurn("assistant", "放在服务内部，按用户分片；网关层的缓存分不清登录态。"),
                TranscriptTurn("user", "对方的回复：放在网关后面……请点评。", via = "critique"))))
    }

    private fun createPicture(name: String, locale: Locale, tap: String?) {
        compose.setContent {
            val base = LocalContext.current
            val config = Configuration(LocalConfiguration.current).apply { setLocale(locale) }
            CompositionLocalProvider(LocalContext provides base.createConfigurationContext(config), LocalConfiguration provides config) {
                PervioTheme { GroupCreateSheet(GroupCreateSource({ emptyList() }, { _, _, _, _ -> error("not made here") }, { true }), AgentBackend.Claude, "default", "s-1", {}) {} }
            }
        }
        compose.onNodeWithTag("group-create").assertExists()
        if (tap != null) compose.onNodeWithTag(tap).performClick()
        save(name)
    }

    @Test fun makingABrainstorm() = createPicture("group-create-brainstorm-zh", Locale.SIMPLIFIED_CHINESE, null)
    @Test fun makingASupervisedGroup() = createPicture("group-create-watch-zh", Locale.SIMPLIFIED_CHINESE, "group-mode-watch")
    @Test fun makingTwoWindows() = createPicture("group-create-duo-zh", Locale.SIMPLIFIED_CHINESE, "group-mode-duo")

    @Test fun aMembersOwnPage() = picture("group-member-page-zh", Locale.SIMPLIFIED_CHINESE) {
        val group = ChatGroup(id = "g1", dir = "~/app", mode = "parallel", primary = groupMember("s-p", "claude", perm = "plan"), members = listOf(groupMember("s-m", "codex")))
        ChatScreen(ChatUi(conversation = Conversation(sessionId = "s-p").loaded(listOf(TranscriptTurn("user", "登录超时先改前端还是先改网关？", via = "human"),
            TranscriptTurn("assistant", "先改网关。"), TranscriptTurn("user", "汇总这一轮：先列分歧，再给结论。", via = "synth"), TranscriptTurn("assistant", "分歧在于要不要同时改两边。"))),
            title = "登录超时", projectDir = "~/app", memberOf = group, groupGuard = true, draft = "那就先改网关吧"), noActions.let {
                ChatActions({}, {}, {}, {}, { _, _ -> }, {}, {}, {}, {}, {}, openGroup = { _, _ -> })
            })
    }

    @Test fun groupsInAList() = picture("group-rows-zh", Locale.SIMPLIFIED_CHINESE) {
        val a = ChatGroup(id = "g1", dir = "~/app", mode = "parallel", primary = groupMember("s-p", "claude"), members = listOf(groupMember("s-m", "codex")),
            round = ChatGroup.Round(2, "answering", "缓存放在哪一层？", runs = mapOf("p" to "r")))
        val b = ChatGroup(id = "g2", dir = "~/app", mode = "watch", primary = groupMember("s-p", "claude"), members = listOf(groupMember("s-w", "codex")),
            watch = ChatGroup.Watch(ChatGroup.WatchTask(n = 1, goal = "g", round = 1, state = "waiting", question = "旧常量一起改掉，还是留一个版本？")))
        val c = ChatGroup(id = "g3", dir = "~/app", mode = "duo", primary = groupMember("s-p", "claude"), members = listOf(groupMember("s-m", "cursor")), duo = ChatGroup.Duo())
        androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.fillMaxSize().background(app.pervio.ui.Palette.bg).safeDrawingPadding()) {
            for (g in listOf(a, b, c)) GroupRow(g) {}
        }
    }

    @Test fun aWorkflowWaitingToBeAllowed() {
        val spec = android.util.Base64.encodeToString("""{"name":"整理一下笔记","dir":"~/notes","steps":[{"id":"read","backend":"claude","perm":"plan","prompt":"…"},
            {"id":"fix","backend":"claude","perm":"acceptEdits","prompt":"…","verify":"make check"},{"id":"cx","backend":"codex","prompt":"…"},
            {"id":"push","command":"git push origin main","dir":"~/notes/site"}]}""".toByteArray(), android.util.Base64.NO_WRAP)
        val ask = AgentEvent.PermissionRequest("r1", ToolCall("mcp__perviotools__pervio_start", "pervio_start", mcpInput = mapOf("spec_b64" to spec), toolUseId = "t9"))
        picture("chat-approval-workflow-zh", Locale.SIMPLIFIED_CHINESE) {
            ChatScreen(ChatUi(conversation = Conversation().userSays("把笔记整理一下，然后发布").apply(AgentEvent.TextDelta("我分四步来做。")).apply(ask),
                title = "整理笔记", projectDir = "~/notes", busy = true), noActions)
        }
    }

    @Test fun aWorkflowThatCannotBeAllowed() {
        val ask = AgentEvent.PermissionRequest("r1", ToolCall("mcp__perviotools__pervio_start", "pervio_start", mcpInput = mapOf("template" to "nightly"), shownSpec = "!!!", toolUseId = "t9"))
        picture("chat-approval-workflow-unreadable-zh", Locale.SIMPLIFIED_CHINESE) {
            ChatScreen(ChatUi(conversation = Conversation().userSays("跑一下 nightly").apply(ask), title = "nightly", projectDir = "~/notes", busy = true), noActions)
        }
    }

    // ---- workflows

    private val wfNow = System.currentTimeMillis() / 1000
    private fun wfStep(id: String, status: String, output: String = "", deps: List<String> = emptyList(), inputs: List<String> = deps, command: Boolean = false,
                       backend: AgentBackend = AgentBackend.Claude, fan: Triple<Int, Int, Int>? = null) =
        app.pervio.core.workflow.WorkflowStepState(id, backend, status, output, dependsOn = deps, inputs = inputs, fanoutOk = fan?.first, fanoutFail = fan?.second, fanoutTotal = fan?.third, isCommand = command)

    @Test fun theWorkflowsList() = picture("workflows-list-zh", Locale.SIMPLIFIED_CHINESE) {
        val schedules = listOf(
            app.pervio.core.workflow.WorkflowSchedule("s1", "论文晨报", "06:30", enabled = true, nextDue = wfNow + 5 * 3600, lastFiredAt = wfNow - 19 * 3600, lastWfId = "wf-9", lastStatus = "done", tz = "+0800"),
            app.pervio.core.workflow.WorkflowSchedule("s2", "夜间构建", "23:00", enabled = false, lastStatus = "failed", lastError = "step build failed: exit 2"))
        val runs = listOf(app.pervio.core.workflow.WorkflowSummary("wf-1", "发布说明", "running", wfNow - 90),
            app.pervio.core.workflow.WorkflowSummary("wf-9", "论文晨报", "done", wfNow - 19 * 3600, scheduleId = "s1"), app.pervio.core.workflow.WorkflowSummary("wf-3", "夜间构建", "failed", wfNow - 2 * 86400, scheduleId = "s2"))
        app.pervio.ui.WorkflowsScreen(app.pervio.ui.WorkflowsUi("mini", runs, schedules, publishing = setOf("s1")),
            app.pervio.ui.WorkflowsActions(back = {}, newWorkflow = {}, market = {}, open = {}, openRun = { _, _ -> }, runAgain = {}, delete = {}, runNow = {}, setEnabled = { _, _ -> },
                setTime = { _, _ -> }, removeSchedule = {}, retry = {}))
    }

    @Test fun aWorkflowRunning() = picture("workflow-running-en", Locale.ENGLISH) {
        val ledger = app.pervio.core.workflow.WorkflowLedger("wf1a2b3c4d5e", "paper digest", "~", "running", wfNow - 140, listOf(
            wfStep("fetch", "done", "40 papers", command = true), wfStep("profile", "done", "interests", command = true),
            wfStep("rank", "done", "ranked", deps = listOf("fetch", "profile")), wfStep("read", "running", deps = listOf("rank"), backend = AgentBackend.Codex, fan = Triple(5, 1, 12)),
            wfStep("figures", "running", deps = listOf("rank"), command = true), wfStep("digest", "pending", deps = listOf("read", "figures")),
            wfStep("commit", "pending", deps = listOf("digest"), inputs = emptyList(), command = true)))
        app.pervio.ui.WorkflowMonitorScreen(app.pervio.ui.MonitorUi("paper digest", "wf1a2b3c4d5e", ledger, app.pervio.ui.MonitorUi.Status.Running), app.pervio.ui.MonitorActions(back = {}, discuss = {}, runAgain = {}))
    }

    @Test fun aWorkflowsResult() = picture("workflow-result-zh", Locale.SIMPLIFIED_CHINESE) {
        val report = InstrumentationRegistry.getInstrumentation().context.assets.open("kinds-sampler.md").use { it.readBytes().decodeToString() }
        val ledger = app.pervio.core.workflow.WorkflowLedger("wf1a2b3c4d5e", "论文晨报", "~", "done", wfNow - 900, listOf(wfStep("fetch", "done", "raw", command = true), wfStep("digest", "done", report, deps = listOf("fetch"))))
        val spec = app.pervio.core.workflow.WorkflowSpec("论文晨报", actions = listOf(app.pervio.core.workflow.WorkflowAction("https://arxiv\\.org/abs/(\\d{4}\\.\\d{4,5})", listOf("👍", "👎", "少看", "多看"), "x {1} {choice}")))
        app.pervio.ui.WorkflowMonitorScreen(app.pervio.ui.MonitorUi("论文晨报", "wf1a2b3c4d5e", ledger, app.pervio.ui.MonitorUi.Status.Done, finished = true, spec = spec), app.pervio.ui.MonitorActions(back = {}, discuss = {}, runAgain = {}))
    }

    private fun editorSpec() = app.pervio.core.workflow.WorkflowSpec("paper digest", "~/papers", listOf(
        app.pervio.core.workflow.WorkflowStep("fetch", prompt = "", command = "python3 fetch.py --since 1d", retry = 2),
        app.pervio.core.workflow.WorkflowStep("profile", prompt = "", command = "cat interests.md"),
        app.pervio.core.workflow.WorkflowStep("rank", prompt = "Rank these papers against my interests:\n{{fetch.output}}\n\nInterests:\n{{profile.output}}", dependsOn = listOf("fetch", "profile"), perm = "default"),
        app.pervio.core.workflow.WorkflowStep("read", AgentBackend.Codex, "Read {{item}} and say what is new in it.", dependsOn = listOf("rank"), sandbox = "read-only",
            fanout = app.pervio.core.workflow.WorkflowFanout("{{rank.output}}")),
        app.pervio.core.workflow.WorkflowStep("digest", prompt = "Write today's digest from:\n{{read.output}}", dependsOn = listOf("read"), perm = "acceptEdits", publishEnabled = true)),
        actions = listOf(app.pervio.core.workflow.WorkflowAction("https://arxiv\\.org/abs/(\\d{4}\\.\\d{4,5})", listOf("👍", "👎"), "python3 feedback.py {1} {choice}")))

    private fun editorPicture(name: String, locale: Locale, ui: app.pervio.ui.EditorUi, then: () -> Unit = {}) {
        Assume.assumeTrue("nowhere to put pictures", out != null)
        compose.setContent {
            val base = LocalContext.current
            val config = Configuration(LocalConfiguration.current).apply { setLocale(locale) }
            CompositionLocalProvider(LocalContext provides base.createConfigurationContext(config), LocalConfiguration provides config) {
                PervioTheme { app.pervio.ui.WorkflowEditorScreen(ui, app.pervio.ui.EditorActions(back = {}, edit = {}, editStep = { _, _ -> }, schedule = {}, scheduleTime = {}, run = {}, save = {}, dismissSaved = {})) }
            }
        }
        then()
        save(name)
    }

    @Test fun aWorkflowBeingWritten() = editorPicture("editor-zh", Locale.SIMPLIFIED_CHINESE,
        app.pervio.ui.EditorUi(app.pervio.core.workflow.WorkflowDraft.from(editorSpec(), "~/papers"), schedOn = true, schedTime = "06:30"))

    @Test fun aWorkflowBeingWrittenFurtherDown() = editorPicture("editor-lower-en", Locale.ENGLISH,
        app.pervio.ui.EditorUi(app.pervio.core.workflow.WorkflowDraft.from(editorSpec(), "~/papers"), schedOn = true, schedTime = "06:30")) {
        compose.onNodeWithTag("wf-add-stage").performScrollTo()
    }

    @Test fun aNewWorkflowThatCannotRunYet() = editorPicture("editor-new-en", Locale.ENGLISH, app.pervio.ui.EditorUi(app.pervio.core.workflow.WorkflowDraft.fresh("~/app", AgentBackend.Claude)))

    @Test fun anAgentsStepBeingWritten() = editorPicture("editor-step-agent-en", Locale.ENGLISH, app.pervio.ui.EditorUi(app.pervio.core.workflow.WorkflowDraft.from(editorSpec(), "~/papers"))) {
        compose.onAllNodesWithTag("wf-step")[2].performScrollTo().performClick()
        compose.waitForIdle()
    }

    @Test fun anAgentsStepsSettings() = editorPicture("editor-step-settings-zh", Locale.SIMPLIFIED_CHINESE, app.pervio.ui.EditorUi(app.pervio.core.workflow.WorkflowDraft.from(editorSpec(), "~/papers"))) {
        compose.onAllNodesWithTag("wf-step")[4].performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("step-publish").performScrollTo()
    }

    @Test fun aShellStepBeingWritten() = editorPicture("editor-step-shell-en", Locale.ENGLISH, app.pervio.ui.EditorUi(app.pervio.core.workflow.WorkflowDraft.from(editorSpec(), "~/papers"))) {
        compose.onAllNodesWithTag("wf-step")[0].performScrollTo().performClick()
        compose.waitForIdle()
    }

    @Test fun aFannedOutStep() = editorPicture("editor-step-fanout-en", Locale.ENGLISH, app.pervio.ui.EditorUi(app.pervio.core.workflow.WorkflowDraft.from(editorSpec(), "~/papers"))) {
        compose.onAllNodesWithTag("wf-step")[3].performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("step-fanout").performScrollTo()
    }

    // ---- the market

    private fun mkStep(id: String, backend: AgentBackend = AgentBackend.Claude) = app.pervio.core.workflow.WorkflowStep(id, backend, prompt = "p")
    private fun mkTemplates(): List<app.pervio.core.workflow.ServerTemplate> {
        val publishing = mkStep("digest").copy(publishEnabled = true)
        fun spec(name: String, vararg steps: app.pervio.core.workflow.WorkflowStep) = app.pervio.core.workflow.WorkflowSpec(name, "~", steps.toList())
        return listOf(
            app.pervio.core.workflow.ServerTemplate("paper-digest.json", "Daily paper digest · 论文晨报", ok = true, steps = 20, summary = "每天一期：按你的口味从 arXiv 挑论文，精读、配图、写成晨报。", mtime = wfNow - 3 * 3600,
                spec = spec("论文晨报", mkStep("fetch").copy(command = "fetch"), publishing), suggestedTime = "12:30"),
            app.pervio.core.workflow.ServerTemplate("github-daily.json", "GitHub 热点日报", ok = true, steps = 5, summary = "Trending、HN、Product Hunt 三处的热点，每天早上一页。", mtime = wfNow - 2 * 86400,
                spec = spec("GitHub 热点日报", publishing), suggestedTime = "07:30"),
            app.pervio.core.workflow.ServerTemplate("deep-audit.json", "Deep code audit · 深度代码审计", ok = true, steps = 4, summary = "整个仓库的深度审计：先扫结构，再分维度并行审，最后合并成一份带证据的报告。", mtime = wfNow - 5 * 86400,
                spec = spec("Deep code audit", mkStep("scan").copy(command = "git ls-files"), mkStep("audit").copy(dependsOn = listOf("scan")))),
            app.pervio.core.workflow.ServerTemplate("background.json", "取背景", ok = true, summary = "把相关项目的记忆和个人地图读一遍，再开始干活。", kind = "playbook",
                body = "# 取背景\n\n开始之前，先把背景读清楚：\n\n1. 读这个项目的记忆文件\n2. 在个人地图里找出相关的项目\n3. 用三句话说出你现在知道了什么\n\n读完再动手，不要边读边改。", mtime = wfNow - 86400),
            app.pervio.core.workflow.ServerTemplate("broken.json", "broken", ok = false, error = "Expecting ',' delimiter: line 14 column 5 (char 412)"))
    }
    private val noMarket = app.pervio.ui.MarketActions(back = {}, refresh = {}, build = {}, openTemplate = {}, openPlaybook = {}, usePlaybook = {}, subscribe = {}, deleteTemplate = {}, imported = {})

    @Test fun theMarket() = picture("market-zh", Locale.SIMPLIFIED_CHINESE) {
        app.pervio.ui.MarketScreen(app.pervio.ui.MarketUi("mini", "~/app", mkTemplates(), schedules = listOf(app.pervio.core.workflow.WorkflowSchedule("s1", "论文晨报", "12:30"))), noMarket)
    }

    @Test fun theMarketFurtherDownInEnglish() {
        Assume.assumeTrue("nowhere to put pictures", out != null)
        compose.setContent {
            val base = LocalContext.current
            val config = Configuration(LocalConfiguration.current).apply { setLocale(Locale.ENGLISH) }
            CompositionLocalProvider(LocalContext provides base.createConfigurationContext(config), LocalConfiguration provides config) {
                PervioTheme {
                    // Two files of one name, and a computer with no Claude: what a key says when it cannot be pressed.
                    val twins = mkTemplates().let { t -> listOf(t[0], t[0].copy(file = "paper-digest-copy.json"), t[1].copy(spec = t[1].spec!!.copy(steps = listOf(mkStep("d", AgentBackend.Codex).copy(publishEnabled = true)))), t[2], t[3], t[4]) }
                    app.pervio.ui.MarketScreen(app.pervio.ui.MarketUi("mini", "~/app", twins, schedules = listOf(app.pervio.core.workflow.WorkflowSchedule("s1", "论文晨报", "12:30")),
                        engines = app.pervio.core.chat.Engines(claude = "/opt/claude", codex = "", cursor = "", tmux = "")), noMarket)
                }
            }
        }
        compose.onNodeWithTag("market-list").performScrollToNode(androidx.compose.ui.test.hasTestTag("market-shelf-cap"))
        save("market-lower-en")
    }

    private fun mkDetail(name: String, locale: Locale, item: app.pervio.core.workflow.MarketItem, ui: app.pervio.ui.MarketUi = app.pervio.ui.MarketUi("mini", "~/app"), then: () -> Unit = {}) {
        Assume.assumeTrue("nowhere to put pictures", out != null)
        compose.setContent {
            val base = LocalContext.current
            val config = Configuration(LocalConfiguration.current).apply { setLocale(locale) }
            CompositionLocalProvider(LocalContext provides base.createConfigurationContext(config), LocalConfiguration provides config) {
                PervioTheme { app.pervio.ui.MarketDetailScreen(ui, item, listOf("~/app", "~/site"), app.pervio.ui.MarketDetailActions(back = {}, subscribe = {}, runIssueNow = {}, install = {}, run = {}, customize = {})) }
            }
        }
        then()
        save(name)
    }

    private fun sharedFixer() = app.pervio.core.workflow.MarketItem("shared-9z8y7x6w", "Nightly fixer", "a friend", "Runs the tests every night and fixes what broke.", listOf("ci", "writes"),
        app.pervio.core.workflow.WorkflowSpec("Nightly fixer", "~", listOf(
            mkStep("test").copy(command = "make test 2>&1 | tail -80"),
            mkStep("fix").copy(prompt = "These tests fail:\n{{test.output}}\n\nFind the cause of each and fix it. Do not touch the tests themselves.", dependsOn = listOf("test"), perm = "bypassPermissions", verify = "make test"),
            mkStep("note", AgentBackend.Codex).copy(prompt = "Say in five lines what was changed:\n{{fix.output}}", dependsOn = listOf("fix"), sandbox = "read-only"))))

    @Test fun aSharedWorkflowThatCanRunAnything() = mkDetail("market-detail-locked-en", Locale.ENGLISH, sharedFixer())

    @Test fun aSharedWorkflowsKeys() = mkDetail("market-detail-keys-zh", Locale.SIMPLIFIED_CHINESE, sharedFixer()) {
        compose.onNodeWithTag("market-acknowledge").performScrollTo().performClick()
        compose.onNodeWithTag("detail-customize-note", useUnmergedTree = true).performScrollTo()
    }

    @Test fun aSharedPublication() = mkDetail("market-detail-publication-zh", Locale.SIMPLIFIED_CHINESE,
        app.pervio.core.workflow.MarketItem("shared-5e6f7a8b", "Issue digest", "a friend", "New issues, every morning.", emptyList(), app.pervio.core.workflow.WorkflowSpec("Issue digest", "~", listOf(
            mkStep("fetch").copy(command = "gh issue list --json number,title"), mkStep("write").copy(prompt = "Write a digest of:\n{{fetch.output}}", dependsOn = listOf("fetch"), perm = "plan", publishEnabled = true)),
            actions = listOf(app.pervio.core.workflow.WorkflowAction("#(\\d+)", listOf("open"), "gh issue view {1}"))), suggestedTime = "08:15"),
        app.pervio.ui.MarketUi("mini", "~/app", made = setOf("shared-5e6f7a8b"), schedules = listOf(app.pervio.core.workflow.WorkflowSchedule("s1", "Issue digest", "08:15")))) {
        compose.onNodeWithTag("detail-customize-note", useUnmergedTree = true).performScrollTo()
    }

    @Test fun theOneQuestionBeforeARun() = mkDetail("market-run-sheet-zh", Locale.SIMPLIFIED_CHINESE, sharedFixer()) {
        compose.onNodeWithTag("market-acknowledge").performScrollTo().performClick()
        compose.onNodeWithTag("detail-run").performScrollTo().performClick()
        compose.waitForIdle()
    }

    @Test fun pastingAWorkflowIn() {
        Assume.assumeTrue("nowhere to put pictures", out != null)
        compose.setContent { PervioTheme { app.pervio.ui.MarketScreen(app.pervio.ui.MarketUi("mini", "~/app", mkTemplates()), noMarket) } }
        compose.onNodeWithTag("market-import").performClick()
        compose.onNodeWithTag("import-text").performTextInput("{\"steps\": [{\"id\": \"a\", \"dependsOn\": [\"ghost\"]}]}")
        androidx.test.espresso.Espresso.closeSoftKeyboard(); compose.waitForIdle()
        compose.onNodeWithTag("import-review").performClick()
        save("market-import-en")
    }

    @Test fun aPlaybook() = picture("playbook-zh", Locale.SIMPLIFIED_CHINESE) { app.pervio.ui.PlaybookScreen(mkTemplates()[3], onUse = {}, onBack = {}) }

    @Test fun theWorkflowPanelOverTheMessageField() {
        Assume.assumeTrue("nowhere to put pictures", out != null)
        val chip = app.pervio.core.chat.Attachments.workflowRevise("论文晨报", "paper-digest.json", chinese = true, app.pervio.core.chat.BuilderWords("搭建工作流") { "修订：$it" })
        compose.setContent {
            val base = LocalContext.current
            val config = Configuration(LocalConfiguration.current).apply { setLocale(Locale.SIMPLIFIED_CHINESE) }
            CompositionLocalProvider(LocalContext provides base.createConfigurationContext(config), LocalConfiguration provides config) {
                PervioTheme {
                    ChatScreen(ChatUi(conversation = reply(zh = true), agent = AgentBackend.Claude, workflows = true, attachments = listOf(chip), draft = "推荐数改成 5 篇",
                        wfTemplates = mkTemplates().filter { !it.isPlaybook }, wfLoaded = true), on = noActions)
                }
            }
        }
        compose.onNodeWithTag("chat-wf-key").performClick()
        save("chat-wf-panel-zh")
    }

    @Test fun homeWithItsWorkflowKeys() {
        Assume.assumeTrue("nowhere to put pictures", out != null)
        val profile = app.pervio.data.ServerProfile(id = "p1", name = "mini", host = "mini.local", username = "me", projectDir = "~", pinnedHostKey = "ssh-ed25519 AAAA")
        compose.setContent {
            val base = LocalContext.current
            val config = Configuration(LocalConfiguration.current).apply { setLocale(Locale.SIMPLIFIED_CHINESE) }
            CompositionLocalProvider(LocalContext provides base.createConfigurationContext(config), LocalConfiguration provides config) {
                PervioTheme {
                    HomeScreen(HomeState.Ready(profile, ProvisionOutcome.UpToDate, listOf(SessionSummary("s1", preview = "把登录页的超时改成 60 秒", modified = wfNow - 300))), listOf(profile),
                        {}, {}, {}, {}, {}, {}, {}, onWorkflows = {}, build = app.pervio.ui.BuildSource(templates = { mkTemplates().filter { !it.isPlaybook } }) {})
                }
            }
        }
        save("home-keys-zh")
        compose.onNodeWithTag("home-build").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("build-template").fetchSemanticsNodes().isNotEmpty() }
        save("build-picker-zh")
    }

    // ---- the saved computers, code in a reply, and another computer's files

    @Test fun theSavedComputers() = picture("servers-zh", Locale.SIMPLIFIED_CHINESE) {
        val mini = app.pervio.data.ServerProfile(id = "p1", name = "mini", host = "mini.local", port = 2222, username = "me", projectDir = "~", pinnedHostKey = "k")
        val studio = app.pervio.data.ServerProfile(id = "p2", name = "studio", host = "10.0.0.7", username = "dev", projectDir = "~/code", pinnedHostKey = "k")
        app.pervio.ui.ServersScreen(listOf(mini, studio), "p1", { if (it == "p1") app.pervio.core.chat.Engines(claude = "/opt/claude", codex = "/opt/codex", cursor = "", tmux = "/usr/bin/tmux") else null },
            app.pervio.ui.ServersActions(back = {}, add = {}, open = {}, setHome = {}, edit = {}, delete = {}))
    }

    @Test fun codeInAReply() = picture("chat-code-en", Locale.ENGLISH) {
        val answer = "Two places needed it.\n\n```kotlin\n// The timeout, in seconds.\nconst val LOGIN_TIMEOUT_SECONDS = 60\n\nfun retry(times: Int = 3): Boolean {\n    for (i in 0 until times) if (login(\"me\")) return true\n    return false /* gave up */\n}\n```\n\nAnd the script:\n\n```sh\n#!/bin/sh\n# run the tests\n./gradlew test --tests 'LoginTest' && echo \"all 112 pass\"\n```"
        ChatScreen(ChatUi(conversation = Conversation().userSays("Raise the timeout and add a retry").apply(AgentEvent.Initialized("s1", "claude-opus-5")).apply(AgentEvent.TextDelta(answer))
            .apply(AgentEvent.Result("", "s1", 0.04, false, 200_000)), agent = AgentBackend.Claude), on = noActions)
    }

    @Test fun anotherComputersFiles() {
        Assume.assumeTrue("nowhere to put pictures", out != null)
        val mini = app.pervio.data.ServerProfile(id = "p1", name = "mini", host = "mini.local", username = "me", projectDir = "~", pinnedHostKey = "k")
        val studio = app.pervio.data.ServerProfile(id = "p2", name = "studio", host = "10.0.0.7", username = "dev", projectDir = "~/code", pinnedHostKey = "k")
        val listing = app.pervio.core.chat.ServerFs.Listing("/Users/someone/code/site", listOf(app.pervio.core.chat.ServerFs.Entry("docs", isDir = true),
            app.pervio.core.chat.ServerFs.Entry("design.pdf", isDir = false, size = 2_400_000), app.pervio.core.chat.ServerFs.Entry("notes.txt", isDir = false, size = 96, link = "/Users/someone/.ssh/id_ed25519"),
            app.pervio.core.chat.ServerFs.Entry("recording.mov", isDir = false, size = 96_000_000)), total = 4)
        compose.setContent {
            val base = LocalContext.current
            val config = Configuration(LocalConfiguration.current).apply { setLocale(Locale.SIMPLIFIED_CHINESE) }
            CompositionLocalProvider(LocalContext provides base.createConfigurationContext(config), LocalConfiguration provides config) {
                PervioTheme { ChatScreen(ChatUi(conversation = reply(zh = true), agent = AgentBackend.Claude, here = mini, others = listOf(studio), files = listing, filesFrom = "p2"),
                    on = ChatActions({}, {}, {}, {}, { _, _ -> }, {}, {}, {}, {}, {}, contextFrom = { _ -> app.pervio.ui.ContextSource({ emptyList() }, { emptyList() }, { emptyList() }, { emptyList() }) })) }
            }
        }
        save("files-other-computer-zh")
    }

    @Test fun aPickOnItsWayFromAnotherComputer_andTheQuestionAboutALink() {
        Assume.assumeTrue("nowhere to put pictures", out != null)
        compose.setContent {
            val base = LocalContext.current
            val config = Configuration(LocalConfiguration.current).apply { setLocale(Locale.SIMPLIFIED_CHINESE) }
            CompositionLocalProvider(LocalContext provides base.createConfigurationContext(config), LocalConfiguration provides config) {
                PervioTheme { ChatScreen(ChatUi(conversation = reply(zh = true), agent = AgentBackend.Claude, uploading = 0.42f, transfer = app.pervio.ui.TransferStage.Reading("studio"),
                    linkQuestion = app.pervio.ui.LinkQuestion("notes.txt", "/Users/someone/.ssh/id_ed25519", "studio")), on = noActions) }
            }
        }
        save("link-question-zh")
    }

    @Test fun formulasInAReply() = picture("chat-math-zh", Locale.SIMPLIFIED_CHINESE) {
        val answer = "均值的 95% 置信区间大致为：\n\\[\n\\text{mean}\\pm1.96\\frac{\\text{SD}}{\\sqrt n}\n\\]\n" +
            "所以样本量 \\(n\\) 越大，\$\\sqrt n\$ 越大，区间越窄。误差项是 \$\\epsilon_i\$，方差 \$\\sigma^2\$；咖啡 \$5 和 \$8 一杯不是公式。\n\n" +
            "目标函数：\n\$\$V^*=\\arg\\max_{V\\in\\mathcal F(D)} P\\bigl(\\text{读者正确理解目标 }I\\mid \\operatorname{render}(D,V),C\\bigr)\$\$\n\n" +
            "积分：\n\$\$\\int_0^1 x^2\\,dx = \\frac{1}{3}\$\$\n\n解析不了的：\n\$\$\\frac{a}{\$\$"
        ChatScreen(ChatUi(conversation = Conversation().userSays("置信区间怎么算").apply(AgentEvent.Initialized("s1", "gpt-6.1-sol")).apply(AgentEvent.TextDelta(answer))
            .apply(AgentEvent.Result("", "s1", 0.04, false, 200_000)), agent = AgentBackend.Codex), on = noActions)
    }

    @Test fun aRealDigest() = picture("report-digest-zh", Locale.SIMPLIFIED_CHINESE) {
        val report = InstrumentationRegistry.getInstrumentation().context.assets.open("papers-2026-08-06.md").use { it.readBytes().decodeToString() }
        androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.fillMaxSize().background(app.pervio.ui.Palette.bg).safeDrawingPadding().padding(16.dp).verticalScroll(androidx.compose.foundation.rememberScrollState())) {
            app.pervio.ui.ReportText(report, actions = listOf(app.pervio.core.workflow.WorkflowAction("https://arxiv\\.org/abs/(\\d{4}\\.\\d{4,5})", listOf("👍", "👎"), "x {1} {choice}")), onAction = {})
        }
    }

    /** A made-up figure laid down where the phone keeps them, so the picture needs no arxiv: three boxes and the arrows between them. */
    private fun keepAFigure(paper: String) {
        val b = Bitmap.createBitmap(1200, 520, Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(b)
        c.drawColor(android.graphics.Color.WHITE)
        val fill = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        val ink = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF333333.toInt(); strokeWidth = 6f; textSize = 44f }
        listOf(0xFFBFD7F5, 0xFFF5D9BF, 0xFFC8EBC8).forEachIndexed { i, colour ->
            fill.color = colour.toInt()
            val x = 60f + i * 400f
            c.drawRoundRect(x, 170f, x + 280f, 350f, 24f, 24f, fill)
            c.drawText(listOf("Encoder", "Planner", "Decoder")[i], x + 50f, 275f, ink)
            if (i < 2) c.drawLine(x + 290f, 260f, x + 390f, 260f, ink)
        }
        val dir = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "report-figures").apply { mkdirs() }
        File(dir, paper).outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun aReplyWithAFoldAndAFigure() {
        Assume.assumeTrue("nowhere to put pictures", out != null)
        keepAFigure("2411.01234")
        val answer = "读完了，方法部分最关键的是这张图：\n\n![图 1：编码、规划、解码三段](https://arxiv.org/html/2411.01234v1/x1.png)\n\n" +
            "三段各自训练，最后一起微调。\n\n<details>\n<summary>完整的实验设置（**8 张卡**）</summary>\n\n- 学习率 `3e-4`，余弦退火\n- 批大小 256\n\n```sh\npython train.py --stage all\n```\n</details>\n\n<details>\n没写标题的折叠\n</details>\n\n要我把训练脚本也跑一遍吗？"
        // Made once: a conversation made again on every drawing would be new rows each time, and a row opened would close.
        val ui = ChatUi(conversation = Conversation().userSays("这篇论文的方法是什么").apply(AgentEvent.TextDelta(answer)).streamEnded(), projectDir = "~/papers")
        compose.setContent {
            val base = LocalContext.current
            val config = Configuration(LocalConfiguration.current).apply { setLocale(Locale.SIMPLIFIED_CHINESE) }
            CompositionLocalProvider(LocalContext provides base.createConfigurationContext(config), LocalConfiguration provides config) {
                PervioTheme { ChatScreen(ui, noActions) }
            }
        }
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("figure-image").fetchSemanticsNodes().isNotEmpty() }
        Thread.sleep(300)   // the picture is in the page; give the screen a frame to show it
        save("chat-fold-zh")
        compose.onAllNodesWithTag("reply-fold")[0].performClick()
        save("chat-fold-open-zh")
        compose.onNodeWithTag("figure-image").performClick()
        // The page draws only when the test lets it settle: settled, the window has its first frame; then it fades in on its own.
        compose.waitForIdle()
        Thread.sleep(700)
        save("figure-viewer-zh")
    }

    @Test fun theLicences() {
        picture("licenses-zh", Locale.SIMPLIFIED_CHINESE) { app.pervio.ui.LicensesScreen(onBack = {}) }
        compose.onNode(androidx.compose.ui.test.hasTestTag("license-row") and androidx.compose.ui.test.hasText("FreeType")).performScrollTo().performClick()
        compose.waitUntil(3_000) { compose.onAllNodesWithTag("license-text").fetchSemanticsNodes().isNotEmpty() }
        save("license-freetype-zh")
    }
}
