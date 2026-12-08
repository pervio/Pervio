package app.pervio.core.chat

import app.pervio.core.events.AgentEvent
import app.pervio.core.sessions.AgentBackend
import app.pervio.core.shq
import app.pervio.core.ssh.Sandbox
import app.pervio.core.ssh.Ssh
import app.pervio.core.ssh.run
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.util.Base64
import java.util.UUID

/**
 * Third-party providers: what is sent to add one (the key once, and never
 * anywhere else), how the computer's list reads, and — in the sandbox, with a
 * made-up key and an address on the machine itself — that a provider really
 * is written there, edited, and removed, and that a turn sent on one really
 * runs with that provider's address.
 */
class ProvidersTest {
    private val settings = TurnSettings(launcherDir = "~/.pervio/bin")

    @Test fun whatIsSentToAddAProviderIsWhatWasTypedAndNothingElse() {
        val sent = Providers.payload(" GLM ", AgentBackend.Claude, " 智谱 GLM ", " https://open.example/api/anthropic ", "sk-secret", "glm-5, glm-5-air ,", " glm-5 ", "chat")
        assertEquals("""{"name":"glm","engine":"claude","label":"智谱 GLM","baseUrl":"https://open.example/api/anthropic","models":["glm-5","glm-5-air"],"defaultModel":"glm-5","wireApi":"chat","apiKey":"sk-secret"}""", sent)
        // A change that leaves the key alone sends no key at all: the computer keeps the one it has.
        assertFalse(Providers.payload("glm", AgentBackend.Claude, "GLM", "https://x/anthropic", "", "", "", "chat").contains("apiKey"))
    }

    @Test fun aVendorFromTheTableBringsItsRegionAndAsksForTheLiveModelList() {
        val vendor = ProviderPreset("kimi", "Kimi", models = listOf("k2"), defaultModel = "k2", regions = listOf(
            ProviderPreset.Region("cn", "China", "https://cn.example/anthropic", "https://cn.example/v1", "https://cn.example/v1/models"),
            ProviderPreset.Region("intl", "International", "https://intl.example/anthropic", "https://intl.example/v1", "")))
        assertTrue("two regions: the person picks, nothing is assumed", vendor.needsRegion)
        assertNull(vendor.url(AgentBackend.Claude, ""))
        assertEquals("https://cn.example/anthropic", vendor.url(AgentBackend.Claude, "cn"))
        assertEquals("https://intl.example/v1", vendor.url(AgentBackend.Codex, "intl"))
        val cn = Providers.payload("kimi", AgentBackend.Codex, "Kimi", "https://cn.example/v1", "k", "k2", "k2", "chat", vendor, "cn")
        assertTrue(cn, cn.contains(""""preset":"kimi","region":"cn","modelsUrl":"https://cn.example/v1/models","fetchModels":true"""))
        val intl = Providers.payload("kimi", AgentBackend.Codex, "Kimi", "https://intl.example/v1", "k", "k2", "k2", "chat", vendor, "intl")
        assertFalse("a region with nowhere to ask is not asked", intl.contains("fetchModels"))
        // One region only: it is the region, picked or not.
        assertEquals("https://one.example/v1", ProviderPreset("one", "One", regions = listOf(ProviderPreset.Region("g", "Global", "", "https://one.example/v1"))).url(AgentBackend.Codex, ""))
    }

    @Test fun theCommandsAreTheIosAppsOwn_andTheKeyRidesOneOfThemOnce() {
        val payload = Providers.payload("glm", AgentBackend.Claude, "GLM", "https://x/anthropic", "sk-secret", "", "", "chat")
        val add = Providers.add(settings, payload)
        assertEquals("~/.pervio/bin/pervio-provider add --b64 ${Base64.getEncoder().encodeToString(payload.toByteArray())} 2>&1; true", add)
        assertFalse("never in the clear on a command line", add.contains("sk-secret"))
        assertEquals("~/.pervio/bin/pervio-provider refresh --name 'glm' 2>&1; true", Providers.refresh(settings, "glm"))
        assertEquals("~/.pervio/bin/pervio-provider remove --name 'glm'", Providers.remove(settings, "glm"))
        assertEquals("~/.pervio/bin/pervio-provider claude-token --b64 ${Base64.getEncoder().encodeToString("tok".toByteArray())} 2>&1; true", Providers.claudeToken(settings, "tok"))
        assertEquals("~/.pervio/bin/pervio-provider claude-token --clear 2>&1; true", Providers.claudeToken(settings, ""))
        assertEquals("~/.pervio/bin/pervio-provider cursor-key --clear 2>&1; true", Providers.cursorKey(settings, ""))
        assertEquals("~/.pervio/bin/pervio-provider cursor-login --start 2>&1; true", Providers.cursorLogin(settings, "start"))
        // Held to the iOS source: the same verbs, the same flags.
        val ios = File("../../ios/Sources/Services/SSHService.swift").readText()
        for (piece in listOf("add --b64 \\(payload.base64EncodedString()) 2>&1; true", "refresh --name \\(shq(name)) 2>&1; true", "remove --name \\(shq(name))",
            "verb: \"claude-token\"", "verb: \"cursor-key\"", "\"--clear\" : \"--b64 ")) assertTrue("the iOS app sends: $piece", ios.contains(piece))
    }

    @Test fun aRefusalIsGivenInTheComputersOwnWords() {
        try {
            Providers.roster("pervio-provider: add: name must be [a-z0-9][a-z0-9_-]{0,31}\n", "add"); fail("read a refusal as a list")
        } catch (e: ProviderRefused) {
            assertTrue(e.why, e.why.contains("name must be"))
        }
        try { Providers.roster("something else entirely", "add"); fail() } catch (e: ProviderRefused) { assertTrue(e.why.contains("something else")) }
        assertEquals(listOf("glm"), Providers.roster("""[{"name": "glm", "engine": "claude", "hasKey": true}]""", "add").map { it.name })
        assertTrue(Providers.credentialOnFile("noise\n{\"claudeToken\": true}\n", "claude-token", "claudeToken"))
        assertFalse(Providers.credentialOnFile("{\"claudeToken\": false}", "claude-token", "claudeToken"))
        try { Providers.credentialOnFile("pervio-provider: claude-token: token looks wrong (empty or has spaces)", "claude-token", "claudeToken"); fail() } catch (e: ProviderRefused) { assertTrue(e.why.contains("looks wrong")) }
    }

    @Test fun anAddressThatDoesNotSuitTheAgentIsToldApartByItsPathAlone() {
        assertEquals(ProviderUrlShape.Anthropic, ProviderUrlShape.guess("https://open.bigmodel.cn/api/anthropic"))
        assertEquals(ProviderUrlShape.OpenAi, ProviderUrlShape.guess("https://api.example.com/v1"))
        assertEquals(ProviderUrlShape.OpenAi, ProviderUrlShape.guess("https://open.bigmodel.cn/api/paas/v4"))
        assertEquals(ProviderUrlShape.OpenAi, ProviderUrlShape.guess(" HTTPS://dashscope.example/compatible-mode/v1 "))
        assertNull("a bare path says nothing", ProviderUrlShape.guess("https://openrouter.ai/api"))
        assertNull(ProviderUrlShape.guess("not a url"))
        assertNull("the host's own name does not count", ProviderUrlShape.guess("https://anthropic.example.com/api"))
    }

    @Test fun cursorsSignInIsStartedItsLinkOpenedAndAskedAboutUntilItIsDone() = runBlocking {
        val asked = mutableListOf<String>()
        val opened = mutableListOf<String>()
        val answers = ArrayDeque(listOf("""{"state": "waiting", "url": "https://cursor.example/login?x=1"}""", "noise", """{"state": "waiting"}""", """{"state": "done", "account": "me@example.com", "login": true}"""))
        val done = CursorLoginFlow.run(run = { asked += it; answers.removeFirst() }, open = { opened += it }, wait = {})
        assertEquals(CursorLoginState.Phase.Done, done.phase)
        assertEquals("me@example.com", done.account)
        assertEquals(listOf("start", "status", "status", "status"), asked)
        assertEquals("the link is handed over once", listOf("https://cursor.example/login?x=1"), opened)

        // Already signed in: nothing to open. No answer at all: said so. Time runs out: stopped on the computer too.
        assertEquals(CursorLoginState.Phase.Done, CursorLoginFlow.run({ """{"state":"done"}""" }, { fail("nothing to open") }, wait = {}).phase)
        assertEquals("cursor-login: no answer from the computer", CursorLoginFlow.run({ "command not found" }, {}, wait = {}).error)
        var clock = 0L
        val late = mutableListOf<String>()
        val gaveUp = CursorLoginFlow.run({ late += it; """{"state": "waiting", "url": "https://x"}""" }, {}, pollMs = 10, timeoutMs = 25, now = { clock }, wait = { clock += it })
        assertEquals("timed out waiting for the sign-in", gaveUp.error)
        assertEquals("cancel", late.last())
        assertEquals("login stopped", CursorLoginFlow.run({ if (it == "start") """{"state":"waiting","url":"u"}""" else """{"state":"idle"}""" }, {}, wait = {}).error)
    }

    // ---- for real

    @Test fun inTheSandboxAProviderIsWrittenListedEditedAndRemoved_andATurnOnOneRunsWithItsAddress() {
        val box = Sandbox.require()
        val s = TurnSettings(launcherDir = box.launcherDir, projectDir = box.projectDir, permissionMode = "default", deviceId = "android-test-phone", origin = "android-test-origin")
        val name = "t" + UUID.randomUUID().toString().take(6)
        val key = "sk-made-up-" + UUID.randomUUID().toString().take(8)
        Ssh.connect(box.target).use { conn ->
            fun engines() = ChatDecoding.engines(conn.run(ChatCommands.engines(s)).stdout)
            try {
                // What the computer says it has: its seeded provider, and its table of vendors.
                val before = engines()
                val seeded = before.provider("e2e")
                assertEquals("E2E Vendor" to "https://e2e.invalid/anthropic", seeded?.label to seeded?.baseUrl)
                assertEquals(listOf("e2e-model-a", "e2e-model-b"), seeded?.models)
                assertTrue("it has a key, and the list never says what it is", seeded!!.hasKey)
                assertTrue("the table of vendors came too: ${before.probeError}", before.presets.isNotEmpty() && before.presets.all { it.id.isNotEmpty() && it.regions.isNotEmpty() })

                // Written on the computer: an address on that machine itself, a made-up key, and no vendor asked.
                val added = Providers.roster(conn.run(Providers.add(s, Providers.payload(name, AgentBackend.Codex, "Local test", "http://127.0.0.1:9/v1", key, "m-one, m-two", "", "responses"))).stdout, "add")
                val mine = added.first { it.name == name }
                // (A provider typed by hand comes back with no vendor and no region — as empty words, not as nothing.)
                assertEquals(ProviderInfo(name, "codex", "Local test", "http://127.0.0.1:9/v1", listOf("m-one", "m-two"), "m-one", hasKey = true, source = "pervio", wireApi = "responses", modelsSource = "manual"),
                    mine.copy(preset = mine.preset?.ifEmpty { null }, region = mine.region?.ifEmpty { null }))
                assertEquals(AgentBackend.Codex, mine.agent)
                val file = "\$HOME/.pervio/providers/$name.env"
                assertEquals("the file is the person's alone", "600", conn.run("stat -f %Lp $file 2>/dev/null || stat -c %a $file").stdout.trim())
                assertTrue("the key is on the computer", conn.run("grep -c ${shq(key)} $file").stdout.trim() == "1")
                assertFalse("and nowhere in what the phone is told", conn.run(ChatCommands.engines(s)).stdout.contains(key))
                assertEquals(listOf(name), engines().providers(AgentBackend.Codex).filter { it.isOurs && it.name == name }.map { it.name })
                assertTrue("Cursor has none", engines().providers(AgentBackend.Cursor).isEmpty())

                // Changed with no key sent: the address moves, the key stays.
                val edited = Providers.roster(conn.run(Providers.add(s, Providers.payload(name, AgentBackend.Codex, "Local test 2", "http://127.0.0.1:9/v2/v1", "", "m-one, m-two", "m-two", "chat"))).stdout, "add").first { it.name == name }
                assertEquals(listOf("Local test 2", "http://127.0.0.1:9/v2/v1", "m-two", "chat"), listOf(edited.label, edited.baseUrl, edited.defaultModel, edited.wireApi))
                assertTrue(edited.hasKey)
                assertTrue(conn.run("grep -c ${shq(key)} $file").stdout.trim() == "1")

                // The computer's own refusals come back in its words.
                try { Providers.roster(conn.run(Providers.add(s, Providers.payload("Bad Name!", AgentBackend.Claude, "x", "https://x/anthropic", "k", "", "", "chat"))).stdout, "add"); fail("a bad name was taken") }
                catch (e: ProviderRefused) { assertTrue(e.why, e.why.contains("name must be")) }
                try { Providers.roster(conn.run(Providers.add(s, Providers.payload("nokey$name", AgentBackend.Claude, "x", "https://x/anthropic", "", "", "", "chat"))).stdout, "add"); fail("a provider with no key was taken") }
                catch (e: ProviderRefused) { assertTrue(e.why, e.why.contains("apiKey is required")) }
                try { Providers.roster(conn.run(Providers.refresh(s, name)).stdout, "refresh"); fail("refreshed with nowhere to ask") }
                catch (e: ProviderRefused) { assertTrue(e.why, e.why.contains("no models URL")) }

                // A turn on the seeded provider: the agent is started with that provider's address, by the stand-in's own record.
                val words = "on a provider ${UUID.randomUUID().toString().take(8)}"
                val events = runBlocking { withTimeout(30_000) { conn.agentEvents(ChatCommands.chat(s.copy(provider = "e2e", model = "e2e-model-b"), words, resume = null), AgentBackend.Claude).toList() } }
                val session = events.filterIsInstance<AgentEvent.Initialized>().firstOrNull()?.sessionId
                assertTrue("it answered: $events", events.any { it is AgentEvent.Result })
                val env = File(Sandbox.configFile.parentFile, "shim_env.log").readLines().last { it.isNotBlank() }
                assertTrue("started with the provider's address: $env", env.contains("https://e2e.invalid/anthropic"))
                // …and a turn on the account itself is started with none.
                runBlocking { withTimeout(30_000) { conn.agentEvents(ChatCommands.chat(s, "on the account", resume = null), AgentBackend.Claude).toList() } }
                    .filterIsInstance<AgentEvent.Initialized>().firstOrNull()?.sessionId?.let { conn.run(ChatCommands.delete(s, it)) }
                assertFalse(File(Sandbox.configFile.parentFile, "shim_env.log").readLines().last { it.isNotBlank() }.contains("e2e.invalid"))
                session?.let { conn.run(ChatCommands.delete(s, it)) }

                // Removed: gone from the list and from the computer.
                assertTrue(Providers.roster(conn.run(Providers.remove(s, name)).stdout, "remove").none { it.name == name })
                assertEquals("gone", conn.run("[ -e $file ] && echo there || echo gone").stdout.trim())
                assertTrue("the seeded one is untouched", engines().provider("e2e") != null)
            } finally {
                conn.run(Providers.remove(s, name))
            }
        }
    }
}
