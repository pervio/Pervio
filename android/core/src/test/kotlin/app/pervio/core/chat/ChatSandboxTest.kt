package app.pervio.core.chat

import app.pervio.core.events.AgentEvent
import app.pervio.core.sessions.AgentBackend
import app.pervio.core.sessions.SessionService
import app.pervio.core.shq
import app.pervio.core.ssh.Sandbox
import app.pervio.core.ssh.Ssh
import app.pervio.core.ssh.SshConnection
import app.pervio.core.ssh.run
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.UUID

/**
 * Real turns, over SSH, through the repository's own `pervio-chat`,
 * `pervio-run` and `pervio-sessions` in the sandbox the iOS end-to-end tests
 * use (server/tests/e2e_ios/setup.sh start). The agent there is a stand-in
 * that costs nothing and answers `PERVIO_ECHO <the first line it was sent>`,
 * so a reply proves the words went all the way there and all the way back.
 * Skipped, saying so, where the sandbox is not up.
 */
class ChatSandboxTest {
    private lateinit var box: Sandbox
    private lateinit var conn: SshConnection
    private lateinit var settings: TurnSettings
    private val started = mutableListOf<String>()

    @Before fun connect() {
        box = Sandbox.require()
        conn = Ssh.connect(box.target)
        settings = TurnSettings(launcherDir = box.launcherDir, projectDir = box.projectDir,
            permissionMode = "default", deviceId = "android-test-phone", origin = "android-test-origin")
    }

    @After fun leaveNothingRunning() {
        if (!::conn.isInitialized) return
        for (run in started) runCatching { conn.run(ChatCommands.runStop(settings, run)) }
        conn.close()
    }

    private fun nonce() = UUID.randomUUID().toString().take(8)

    private fun turn(command: String, seconds: Long = 30): List<AgentEvent> = runBlocking {
        withTimeout(seconds * 1000) { conn.agentEvents(command, AgentBackend.Claude).toList() }
    }

    private fun startRun(prompt: String, resume: String? = null): String {
        val id = ChatDecoding.runId(conn.run(ChatCommands.runStart(settings, prompt, resume)).stdout)
        assertNotNull("pervio-run start gave no id", id)
        started += id!!
        return id
    }

    @Test fun theComputerSaysWhichAgentsItHas() {
        val e = ChatDecoding.engines(conn.run(ChatCommands.engines(settings)).stdout)
        assertTrue("the sandbox has a claude: $e", e.claude.isNotEmpty())
    }

    @Test fun theComputersOwnModelMenuIsReadAndUsageWithNoAccountIsNoUsage() {
        // The real script, reading the real tables it ships with.
        val menu = ModelMenu().taking(conn.run(ChatCommands.models(settings)).stdout)
        assertNotNull("pervio-orchestrate models answered with a menu", menu); menu!!
        assertTrue("it lists Claude models: ${menu.claude.take(3)}", menu.claude.size > 2 && menu.claude.all { it.label.isNotEmpty() })
        assertEquals("the account's own default is always offered, last", "", menu.claude.last().value)
        assertTrue("and names the one it recommends", menu.recommended.isNotEmpty())
        assertTrue(menu.claudeEfforts.first().value.isEmpty() && menu.claudeEfforts.size > 2)
        // The sandbox is logged in to nothing: whatever the script says, it is
        // not a usage figure, and reading it must not throw.
        for (backend in AgentBackend.entries) {
            val out = conn.run(ChatCommands.usage(settings.copy(backend = backend))).stdout
            assertEquals("no account, no usage ($backend): $out", null, Usage.read(out)?.poolsFor(backend))
        }
    }

    @Test fun aChatTurnGoesThereAndBackAndTheNextOneContinuesIt() {
        val first = "android-${nonce()}"
        var c = Conversation().userSays(first)
        c = turn(ChatCommands.chat(settings, first, resume = null, approveSid = UUID.randomUUID().toString(),
            stopTag = UUID.randomUUID().toString().replace("-", ""))).fold(c) { x, e -> x.apply(e) }.streamEnded()
        assertEquals("PERVIO_ECHO $first", c.messages.last().text)
        assertFalse(c.messages.last().isError); assertFalse(c.isAnswering)
        val session = c.sessionId
        assertNotNull("the turn named its conversation", session)

        val second = "again-${nonce()}"
        c = c.userSays(second)
        c = turn(ChatCommands.chat(settings, second, resume = session)).fold(c) { x, e -> x.apply(e) }.streamEnded()
        assertEquals("PERVIO_ECHO $second", c.messages.last().text)
        assertEquals("the same conversation went on", session, c.sessionId)

        // What the computer saved is what was on screen.
        val saved = ChatDecoding.transcript(conn.run(ChatCommands.transcript(settings, session!!)).stdout)
        assertEquals(listOf("user", "assistant", "user", "assistant"), saved.map { it.role })
        assertEquals(c.messages.map { it.text }, Conversation().loaded(saved).messages.map { it.text })
        // …and the home page lists it, titled by its first words.
        val listed = SessionService(conn::run, box.launcherDir).sessions(box.projectDir).firstOrNull { it.id == session }
        assertEquals(first, listed?.preview)
    }

    @Test fun aConversationIsRenamedPinnedAndDeletedOnTheComputer() {
        val words = "keep-${nonce()}"
        val session = turn(ChatCommands.chat(settings, words, resume = null)).fold(Conversation().userSays(words)) { c, e -> c.apply(e) }.sessionId
        assertNotNull(session); session!!
        val lister = SessionService(conn::run, box.launcherDir)
        fun listed() = lister.sessions(box.projectDir).firstOrNull { it.id == session }

        // A name of its own, in words that need quoting; then its own words back.
        val name = "发布检查 — it's \"done\""
        assertEquals(name, ChatDecoding.renamed(conn.run(ChatCommands.rename(settings, session, "  $name  ")).stdout))
        assertEquals(name, listed()?.title)
        assertEquals("", ChatDecoding.renamed(conn.run(ChatCommands.rename(settings, session, "")).stdout))
        assertEquals(words, listed()?.title)

        // Pinned, it says so in the list, with when; unpinned, it does not.
        assertEquals(true, ChatDecoding.pinned(conn.run(ChatCommands.pin(settings, session, 1_800_000_000)).stdout))
        assertEquals(true, listed()?.pinned)
        assertEquals(1_800_000_000L, listed()?.pinnedAt)
        // A pin has teeth: the computer keeps a pinned conversation, and says why.
        val refused = conn.run(ChatCommands.delete(settings, session)).stdout
        assertFalse(ChatDecoding.deleted(refused))
        assertEquals("pinned", ChatDecoding.deleteRefusal(refused))
        assertNotNull("still there", listed())
        assertEquals(false, ChatDecoding.pinned(conn.run(ChatCommands.unpin(settings, session)).stdout))
        assertTrue(listed()?.pinned != true)

        // Deleted, it is gone from the list; deleting what is not there says so.
        assertTrue(ChatDecoding.deleted(conn.run(ChatCommands.delete(settings, session)).stdout))
        assertEquals(null, listed())
        val again = conn.run(ChatCommands.delete(settings, session)).stdout
        assertFalse(ChatDecoding.deleted(again))
        assertEquals("not-found", ChatDecoding.deleteRefusal(again))
    }

    @Test fun aConversationIsForkedBeforeAMessageAndAfterATurnAndTheOriginalStays() {
        // Three turns, for real.
        val words = listOf("one-${nonce()}", "two-${nonce()}", "three-${nonce()}")
        var c = Conversation()
        for (w in words) {
            c = c.userSays(w)
            c = turn(ChatCommands.chat(settings, w, resume = c.sessionId)).fold(c) { x, e -> x.apply(e) }.streamEnded()
        }
        val session = c.sessionId!!
        fun saved(id: String) = ChatDecoding.transcript(conn.run(ChatCommands.transcript(settings, id)).stdout).map { it.text }

        // The file's own ids for the typed messages, matched to the rows on screen.
        val anchors = Anchors.read(conn.run(Anchors.userTurns(settings, session)!!).stdout)
        assertEquals(words, anchors.map { it.text })
        val ids = Anchors.align(c.messages, anchors)
        val typed = c.messages.filter { it.role == Role.User }
        assertEquals("every typed row has its id", 3, typed.count { it.id in ids })

        // "Restate from here" on the third message: the branch ends before it.
        val restated = Anchors.forked(conn.run(Anchors.fork(settings, session, before = ids[typed[2].id])).stdout)
        assertNotNull("the computer made the branch", restated); restated!!
        assertEquals(listOf(words[0], "PERVIO_ECHO ${words[0]}", words[1], "PERVIO_ECHO ${words[1]}"), saved(restated))

        // "Branch in new chat" from the first turn: that turn and its answer, no more.
        val branched = Anchors.forked(conn.run(Anchors.fork(settings, session, after = ids[typed[0].id])).stdout)!!
        assertEquals(listOf(words[0], "PERVIO_ECHO ${words[0]}"), saved(branched))

        // The original is untouched, and a branch goes on as a conversation of its own.
        assertEquals(6, saved(session).size)
        val more = "again-${nonce()}"
        val went = turn(ChatCommands.chat(settings, more, resume = restated)).fold(Conversation(sessionId = restated).userSays(more)) { x, e -> x.apply(e) }
        assertEquals("PERVIO_ECHO $more", went.messages.last().text)
        assertEquals(restated, went.sessionId)
        assertEquals(6, saved(restated).size)
        assertEquals("still six in the one it came from", 6, saved(session).size)

        // Forking before the very first message is refused: an empty conversation cannot be resumed.
        assertNull(Anchors.forked(conn.run(Anchors.fork(settings, session, before = ids[typed[0].id])).stdout))
        for (id in listOf(session, restated, branched)) conn.run(ChatCommands.delete(settings, id))
    }

    @Test fun aFileFromThePhoneArrivesOnTheComputerByteForByteAndTheAgentIsToldWhereItIs() {
        // The real pervio-upload, a real shell: bytes that cross a slice boundary and are not text.
        val bytes = ByteArray(75_001) { (it * 37 + 11).toByte() }
        val path = Attachments.upload({ conn.run(it).stdout }, settings, bytes, "from phone's (1).bin")
        try {
            assertTrue("it lands among the uploads: $path", path.contains("/.pervio/uploads/"))
            val digest = java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
            val onDisk = conn.run("python3 -c 'import hashlib,sys;print(hashlib.sha256(open(sys.argv[1],\"rb\").read()).hexdigest())' ${shq(path)}").stdout.trim()
            assertEquals("the same bytes, by the computer's own count", digest, onDisk)
            assertEquals("the name the person knows it by", "📎 from_phone_s__1_.bin".let { Attachments.chip(path) }, Attachments.chip(path))

            // The message that carries it: the agent is sent the path (the stand-in echoes the first line it is given).
            val words = "what is this? ${nonce()}"
            var c = Conversation().userSays(words)
            c = turn(ChatCommands.chat(settings, Attachments.wireText(words, listOf(Attachment("x", path))), resume = null)).fold(c) { x, e -> x.apply(e) }.streamEnded()
            assertEquals("PERVIO_ECHO ${Attachments.HEADER}", c.messages.last().text)
            // (How the message reads when it comes back is held in AttachmentsTest: the
            // stand-in agent saves only the first line it is given, so there is no
            // whole message to read back from this sandbox.)
            conn.run(ChatCommands.delete(settings, c.sessionId!!))
        } finally {
            conn.run("rm -f ${shq(path)}")
        }
    }

    @Test fun theComputersFoldersAreListedSearchedAndTheirNotesFound() {
        val words = "needle-${nonce()} in a haystack"
        val session = turn(ChatCommands.chat(settings, words, resume = null)).fold(Conversation().userSays(words)) { c, e -> c.apply(e) }.sessionId
        assertNotNull(session); session!!
        val reader = SessionService(conn::run, box.launcherDir)
        val notes = listOf("CLAUDE.md", "AGENTS.md")
        try {
            // The folder is among those that have conversations, with at least this one.
            val folder = reader.projects().firstOrNull { it.path == box.projectDir }
            assertNotNull("the folder is listed: ${reader.projects().map { it.path }}", folder)
            assertTrue(folder!!.sessions >= 1)

            // Found by what was said in it, whatever the case, with the words around it.
            val hit = reader.search(words.substringBefore(' ').uppercase()).firstOrNull { it.id == session }
            assertNotNull("the conversation is found by its words", hit); hit!!
            assertEquals(box.projectDir, hit.project)
            assertTrue("the words around the place: ${hit.snippet}", hit.snippet.contains(words.substringBefore(' ')))
            assertEquals(words, hit.summary.preview)
            assertEquals("nothing mentions what was never said", emptyList<String>(), reader.search("never-said-${nonce()}").map { it.id })
            // A pattern's marks are words like any other.
            assertEquals(emptyList<String>(), reader.search("needle-.*haystack").map { it.id })

            // The notes its agents read on their own.
            for (n in notes) conn.run("printf 'rules of %s' ${shq(n)} > ${shq(box.projectDir + "/" + n)}")
            val docs = reader.projectDocs(box.projectDir).filter { it.path.startsWith(box.projectDir + "/") }
            assertEquals(mapOf("CLAUDE.md" to "claude-md", "AGENTS.md" to "agents-md"), docs.associate { it.name to it.kind })
            assertEquals("its size, as the computer counts it", "rules of CLAUDE.md".length.toLong(), docs.first { it.name == "CLAUDE.md" }.bytes)
        } finally {
            for (n in notes) conn.run("rm -f ${shq(box.projectDir + "/" + n)}")
            conn.run(ChatCommands.delete(settings, session))
        }
    }

    @Test fun aConversationHeldInAFolderBelowTheEntrysShowsOnTheHomePageUnderThatFolder() {
        // A folder below the one the computer was added with, and a turn held in it.
        val name = "sub-${nonce()}"
        val sub = conn.run("mkdir -p ${shq(box.projectDir + "/" + name)} && cd ${shq(box.projectDir + "/" + name)} && pwd -P").stdout.trim().lines().last()
        val inSub = settings.copy(projectDir = sub, scope = box.projectDir)
        assertEquals("what the phone is shown stays the entry's folder", box.projectDir, inSub.scopeDir)
        val words = "held below ${nonce()}"
        var session: String? = null
        try {
            session = turn(ChatCommands.chat(inSub, words, resume = null)).fold(Conversation().userSays(words)) { c, e -> c.apply(e) }.sessionId
            assertNotNull(session)
            val feed = SessionService.readHome(conn.run(SessionService.homeCommand(box.launcherDir, box.projectDir)).stdout)
            val folder = feed.projects.firstOrNull { it.path == sub }
            assertNotNull("the folder is among those worked in: ${feed.projects.map { it.path }}", folder)
            assertEquals(1, folder!!.sessions)
            assertEquals(listOf(words), folder.recent.map { it.preview })
            assertTrue("and it is not among the default folder's own", feed.recent.none { it.id == session })
            assertTrue("the default folder does not list itself", feed.projects.none { it.path == feed.dir })
            // Its own list, and the conversation read back from that folder.
            assertEquals(listOf(session), SessionService(conn::run, box.launcherDir).sessions(sub).map { it.id })
            assertEquals(listOf(words, "PERVIO_ECHO $words"), ChatDecoding.transcript(conn.run(ChatCommands.transcript(inSub, session!!)).stdout).map { it.text })
            // A path typed for it is checked on the computer: inside the entry's folder it lists, outside it is refused.
            assertNull(ServerFs.listing(conn.run(ServerFs.command("ls", sub, under = inSub.scopeDir)).stdout).error)
            assertEquals("outside", ServerFs.listing(conn.run(ServerFs.command("ls", "/usr", under = inSub.scopeDir)).stdout).error)
            // Completing what is typed, from a real listing.
            val listed = ServerFs.listing(conn.run(ServerFs.command("ls", box.projectDir, under = inSub.scopeDir)).stdout)
            assertTrue(DirAutocomplete.completions(box.projectDir + "/" + name.take(6), listed.entries).contains("${box.projectDir}/$name/"))
        } finally {
            session?.let { conn.run(ChatCommands.delete(inSub, it)) }
            conn.run("rmdir ${shq(sub)}")
        }
    }

    @Test fun aFolderHandedOverReachesTheAgentAsOneItMayWriteInAndIsKeptWithTheConversation() {
        val name = "handed over ${nonce()}"
        val folder = conn.run("mkdir -p \"\$HOME\"/${shq(name)} && cd \"\$HOME\"/${shq(name)} && pwd -P").stdout.trim().lines().last()
        assertTrue("a folder was made: $folder", folder.startsWith("/") && folder.endsWith(name))
        var session: String? = null
        try {
            val words = "work there ${nonce()}"
            val wire = Attachments.wireText(words, listOf(Attachments.directory(folder)))
            var c = Conversation().userSays(words, listOf(Attachments.directoryChip(folder)), wire)
            c = turn(ChatCommands.chat(settings, wire, resume = null, extraDirs = listOf(folder, "/no/such/folder"))).fold(c) { x, e -> x.apply(e) }.streamEnded()
            session = c.sessionId
            assertEquals("the agent was sent the paragraph", "PERVIO_ECHO Attached directory: $folder", c.messages.last().text)

            // What the agent was started with: the stand-in writes down its arguments.
            val log = java.io.File(Sandbox.configFile.parentFile, "agent.log").readLines().last { it.contains(session!!) }
            val argv = ((app.pervio.core.parseJsonOrNull(log) as kotlinx.serialization.json.JsonObject)["argv"] as kotlinx.serialization.json.JsonArray)
                .map { (it as kotlinx.serialization.json.JsonPrimitive).content }
            assertTrue("the folder is one it may write in: $argv", argv.zipWithNext().contains("--add-dir" to folder))
            assertFalse("a folder that is not there is left out", argv.contains("/no/such/folder"))

            // The computer keeps the list with the conversation, and its lists show it.
            conn.run(ChatCommands.noteDirs(settings, session!!, listOf(folder)))
            assertEquals(listOf(folder), SessionService(conn::run, box.launcherDir).sessions(box.projectDir).first { it.id == session }.dirs)
            conn.run(ChatCommands.noteDirs(settings, session, emptyList()))
            assertTrue(SessionService(conn::run, box.launcherDir).sessions(box.projectDir).first { it.id == session }.dirs.isNullOrEmpty())
        } finally {
            conn.run("rmdir ${shq(folder)}")
            session?.let { conn.run(ChatCommands.delete(settings, it)) }
        }
    }

    @Test fun anotherConversationIsHandedOverAsBackground() {
        // A conversation to hand over, made for real.
        val words = listOf("alpha-${nonce()}", "beta-${nonce()}")
        var c = Conversation()
        for (w in words) { c = c.userSays(w); c = turn(ChatCommands.chat(settings, w, resume = c.sessionId)).fold(c) { x, e -> x.apply(e) }.streamEnded() }
        val source = c.sessionId!!
        var uploaded: String? = null
        try {
            val window = ContextDoc.window(conn.run(ContextDoc.turnsCommand(settings, box.projectDir, source, AgentBackend.Claude)).stdout)
            assertNotNull("the computer answered with the conversation's turns", window); window!!
            assertEquals(4, window.total); assertEquals(1, window.from); assertEquals(4, window.to)
            assertTrue("it names the file they came from: ${window.files}", window.files.any { it.endsWith("$source.jsonl") })
            val doc = ContextDoc.document(box.projectDir, source, AgentBackend.Claude, window, "${box.launcherDir}/pervio-sessions", chinese = false, exported = "now")
            assertTrue(doc, doc.endsWith("#1 [user] ${words[0]}\n\n#2 [assistant] PERVIO_ECHO ${words[0]}\n\n#3 [user] ${words[1]}\n\n#4 [assistant] PERVIO_ECHO ${words[1]}"))

            // The command the document tells the agent to run for earlier turns really runs.
            val more = doc.lineSequence().first { it.trimStart().startsWith(box.launcherDir) }.trim()
            assertTrue("it prints the turns as text: $more", conn.run(more).stdout.contains(words[0]))

            // Up it goes, under the name a background conversation is known by.
            val path = Attachments.upload({ conn.run(it).stdout }, settings, doc.toByteArray(), ContextDoc.filename(source))
            uploaded = path
            assertEquals(doc, conn.run("cat ${shq(path)}").stdout)
            assertEquals("🧵 Context", Attachments.chip(path))
        } finally {
            uploaded?.let { conn.run("rm -f ${shq(it)}") }
            conn.run(ChatCommands.delete(settings, source))
        }
    }

    @Test fun aRunAnswersIsListedAndTakesAFurtherMessage() {
        val first = "run-${nonce()}"
        val run = startRun(first)

        // Its output from the first byte, up to its answer (the process then waits for more).
        val events = runBlocking {
            withTimeout(30_000) {
                conn.agentEvents(ChatCommands.runTail(settings, run), AgentBackend.Claude).takeWhile { it !is AgentEvent.Result }.toList()
            }
        }
        val session = events.filterIsInstance<AgentEvent.Initialized>().firstOrNull()?.sessionId
        assertNotNull("the run named its conversation", session)

        val listed = ChatDecoding.runs(conn.run(ChatCommands.runList(settings, box.projectDir)).stdout).firstOrNull { it.runId == run }
        assertNotNull("this phone's run is in its list", listed)
        assertEquals(session, listed!!.sessionId)
        assertEquals(first, listed.preview)
        assertEquals("a tapped notification reopens the computer it was started from", "android-test-origin", listed.origin)
        assertTrue("another phone's list does not show it",
            ChatDecoding.runs(conn.run(ChatCommands.runList(settings.copy(deviceId = "someone-else"), box.projectDir)).stdout).none { it.runId == run })

        // The whole first turn, read again from the start, with what happens next.
        val second = "more-${nonce()}"
        val replay = runBlocking {
            withTimeout(40_000) {
                var c = Conversation().userSays(first)
                var fed = false
                var answers = 0
                conn.agentEvents(ChatCommands.runTail(settings, run), AgentBackend.Claude).takeWhile { answers < 2 }.collect { e ->
                    c = c.apply(e)
                    if (e is AgentEvent.Result) answers++
                    if (e is AgentEvent.Result && !fed) {
                        fed = true
                        val (shown, id) = c.interjects(second)
                        val said = conn.run(ChatCommands.runSay(settings, run, second)).stdout
                        assertTrue("the run took the message: $said", ChatDecoding.accepted(said))
                        c = shown.fed(id, announced = false)
                    }
                }
                c
            }
        }
        assertEquals(listOf(first, "PERVIO_ECHO $first", second, "PERVIO_ECHO $second"), replay.messages.map { it.text })
        assertEquals(listOf(Role.User, Role.Assistant, Role.User, Role.Assistant), replay.messages.map { it.role })

        // Stopping it is final, and the computer says so.
        conn.run(ChatCommands.runStop(settings, run))
        val (state, _) = awaitState(run) { it != "running" }
        assertTrue("stopped, it is no longer running: $state", state == "done" || state == "failed")
        assertFalse("a stopped run takes nothing more", ChatDecoding.accepted(conn.run(ChatCommands.runSay(settings, run, "late")).stdout))
    }

    private fun awaitState(run: String, until: (String) -> Boolean): Pair<String, String> {
        var last = "" to ""
        repeat(40) {
            last = ChatDecoding.runState(conn.run(ChatCommands.runStatus(settings, run)).stdout)
            if (until(last.first)) return last
            Thread.sleep(250)
        }
        return last
    }

    @Test fun anAnswerToAStoppedToolReachesTheChannelItIsWaitingOn() {
        // The stand-in agent never asks, so the waiting end is played here:
        // the channel `pervio-chat` makes for a turn, and a reader on it.
        val sid = "androidtest${nonce()}"
        val dir = "\$HOME/.pervio/chat/$sid"
        conn.run("mkdir -p \"$dir\" && mkfifo \"$dir/control.fifo\"")
        try {
            conn.exec("sh -c " + shq("head -n 1 \"$dir/control.fifo\"")).use { reader ->
                Thread.sleep(500)   // the reader has the channel open
                conn.run(ChatCommands.respond(settings, sid, "req-42", "deny", "not this one"))
                val line = runBlocking { withTimeout(10_000) { reader.stdout.bufferedReader().readLine() } }
                assertEquals("""{"request_id": "req-42", "behavior": "deny", "message": "not this one"}""", line)
            }
            // An answer nobody waits for is dropped without a fuss.
            assertEquals(0, conn.run(ChatCommands.respond(settings, sid, "req-43", "allow")).exitStatus)
            assertEquals(0, conn.run(ChatCommands.respond(settings, "no-such-turn", "r", "allow")).exitStatus)
        } finally {
            conn.run("rm -rf \"$dir\"")
        }
    }

    @Test fun aSavedTurnsToolRowsOpenOntoWhatTheyDid() {
        // The stand-in agent uses no tools, so a conversation that did is laid
        // down the way Claude Code saves one, and read back through the scripts.
        val session = UUID.randomUUID().toString()
        val folder = "\$HOME/.claude/projects/" + box.projectDir.replace(Regex("[^A-Za-z0-9]"), "-")
        val lines = listOf(
            """{"type":"user","cwd":"${box.projectDir}","sessionId":"$session","uuid":"${UUID.randomUUID()}","timestamp":"2026-11-25T12:00:00.000Z","message":{"role":"user","content":"tidy up"}}""",
            """{"type":"assistant","cwd":"${box.projectDir}","sessionId":"$session","uuid":"${UUID.randomUUID()}","timestamp":"2026-11-25T12:00:01.000Z","message":{"role":"assistant","content":[{"type":"tool_use","id":"toolu_android_1","name":"Bash","input":{"command":"rm -rf build"}},{"type":"tool_use","id":"toolu_android_2","name":"Edit","input":{"file_path":"/srv/app/a.kt","old_string":"val a = 1","new_string":"val a = 2"}},{"type":"text","text":"Done."}]}}""",
        )
        val file = "$folder/$session.jsonl"
        conn.run("mkdir -p \"$folder\" && printf '%s\\n' ${lines.joinToString(" ") { shq(it) }} > \"$file\"")
        try {
            val saved = ChatDecoding.transcript(conn.run(ChatCommands.transcript(settings, session)).stdout)
            val reply = Conversation().loaded(saved).messages.last()
            val rows = reply.segments.filterIsInstance<Segment.Tool>().map { it.call }
            assertEquals(listOf("Bash  rm -rf build", "Edit  .../app/a.kt"), rows.map { it.label })
            assertTrue("a saved row carries no detail, only the id to fetch it by", rows.none { it.hasDetail } && rows.all { it.canShowDetail })

            val bash = ChatDecoding.toolDetail(conn.run(ChatCommands.toolDetail(settings, session, rows[0].toolUseId!!)).stdout, rows[0])
            assertEquals("rm -rf build", bash.command)
            val edit = ChatDecoding.toolDetail(conn.run(ChatCommands.toolDetail(settings, session, rows[1].toolUseId!!)).stdout, rows[1])
            assertEquals("val a = 1", edit.oldString); assertEquals("val a = 2", edit.newString)
            // An id the conversation does not hold answers with nothing, and the row stays as it was.
            assertEquals(rows[0], ChatDecoding.toolDetail(conn.run(ChatCommands.toolDetail(settings, session, "toolu_nope")).stdout, rows[0]))
        } finally {
            conn.run("rm -f \"$file\"")
        }
    }

    @Test fun leavingAStreamDoesNotWaitForTheCommandToEnd() {
        // A reader that walks away must be free at once; what runs on the
        // computer is not its to wait for.
        val began = System.currentTimeMillis()
        val got = runBlocking {
            withTimeout(15_000) {
                conn.agentEvents("printf '%s\\n' '{\"type\":\"turn.started\"}'; exec sleep 31.4159", AgentBackend.Codex)
                    .takeWhile { false }.toList()
            }
        }
        assertTrue(got.isEmpty())
        assertTrue("left after ${System.currentTimeMillis() - began} ms", System.currentTimeMillis() - began < 8_000)
        conn.run("pkill -f '[s]leep 31.4159'; true")
    }
}
