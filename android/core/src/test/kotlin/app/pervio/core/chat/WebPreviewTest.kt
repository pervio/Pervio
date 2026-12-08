package app.pervio.core.chat

import app.pervio.core.ssh.LocalForward
import app.pervio.core.ssh.PreviewGate
import app.pervio.core.ssh.Sandbox
import app.pervio.core.ssh.Ssh
import app.pervio.core.ssh.run
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * The web preview: which links mean "a page on the computer", and — for real
 * — a page served on the sandbox computer's loopback read on this side
 * through the SSH connection, several requests at once, and gone when closed.
 */
class WebPreviewTest {
    @Test fun aLinkToThePageOnTheComputerItselfIsToldFromOneOnTheWeb() {
        for (local in listOf("http://localhost:3000", "http://127.0.0.1:8080/docs", "https://localhost/x", "http://[::1]:5173/", "http://0.0.0.0:4000", "HTTP://LOCALHOST:3000/a"))
            assertTrue(local, WebPreview.isLocal(local))
        for (other in listOf("https://example.com", "http://localhost.example.com:3000", "ftp://localhost/x", "localhost:3000", "http://192.168.1.5:3000", "/Users/me/x", ""))
            assertFalse(other, WebPreview.isLocal(other))
        assertEquals(3000, WebPreview.port("http://localhost:3000/a"))
        assertEquals(80, WebPreview.port("http://localhost/a"))
        assertEquals(443, WebPreview.port("https://127.0.0.1"))
        assertEquals("/", WebPreview.path("http://localhost:3000"))
        assertEquals("/docs/a%20b?x=1&y=2", WebPreview.path("http://localhost:3000/docs/a%20b?x=1&y=2#top"))
        assertEquals("http://127.0.0.1:49152/docs?x=1", WebPreview.localAddress(49152, "/docs?x=1"))
        // The iOS app's own list of names.
        val ios = File("../../ios/Sources/Views/WebPreviewView.swift").readText()
        assertTrue(ios.contains("""["localhost", "127.0.0.1", "::1", "[::1]", "0.0.0.0"]"""))
    }

    @Test fun whatIsListeningIsReadNewestFirst_andARowWithNoPortIsDropped() {
        val got = WebPreview.listening("""banner
[{"port": 5173, "bind": "loopback", "process": "node", "pid": 812, "since": 1795000000}, {"port": 8000, "bind": "all", "process": "python3.12", "pid": 77, "since": 0}, {"port": 0, "process": "x"}]""")
        assertEquals(listOf(5173, 8000), got.map { it.port })
        assertEquals(listOf(true, false), got.map { it.isLoopback })
        assertEquals("node", got[0].process)
        assertEquals("~/.pervio/bin/pervio-ports list", WebPreview.listCommand(TurnSettings()))
    }

    @Test fun aComputerThatRefusesToCarryConnectionsIsToldFromOneThatCannotBeReached() {
        assertTrue(WebPreview.forwardRefused(RuntimeException("Opening `direct-tcpip` channel failed: administratively prohibited")))
        assertTrue(WebPreview.forwardRefused(RuntimeException("wrapped", RuntimeException("open failed"))))
        assertFalse(WebPreview.forwardRefused(java.net.ConnectException("Connection refused")))
    }

    /** The word of the pipe under test: what the preview's own page would carry. */
    private var word: String? = null

    /** Ask for [address] as the preview's page would (with the pipe's [word] as its cookie), or as another app would (with another, or none). */
    private fun get(address: String, word: String? = this.word): Pair<Int, String> {
        val c = URL(address).openConnection() as HttpURLConnection
        c.connectTimeout = 5000; c.readTimeout = 10000
        if (word != null) c.setRequestProperty("Cookie", "theme=dark; ${PreviewGate.NAME}=$word")
        return try {
            val code = c.responseCode
            code to (if (code >= 400) c.errorStream else c.inputStream).bufferedReader().readText()
        } finally { c.disconnect() }
    }

    // ---- who may come through

    /**
     * The cases both apps are held to — the same file the iOS app's tests read
     * (ios/Tests/Store/PreviewGateCases.json): what is let through, what is
     * refused, and what is still waited for.
     */
    @Test fun theGateLetsInWhatTheIosAppsGateLetsIn() {
        val doc = app.pervio.core.parseJsonOrNull(File("../../ios/Tests/Store/PreviewGateCases.json").readText()) as kotlinx.serialization.json.JsonObject
        val token = (doc["token"] as kotlinx.serialization.json.JsonPrimitive).content
        val cases = doc["cases"] as kotlinx.serialization.json.JsonArray
        assertTrue(cases.size >= 21)
        for (c in cases) {
            c as kotlinx.serialization.json.JsonObject
            val name = (c["name"] as kotlinx.serialization.json.JsonPrimitive).content
            val bytes = (c["bytes"] as kotlinx.serialization.json.JsonPrimitive).content.toByteArray(Charsets.UTF_8)
            val expect = (c["expect"] as kotlinx.serialization.json.JsonPrimitive).content
            assertEquals(name, expect, PreviewGate.verdict(bytes, bytes.size, token).name.lowercase())
            // Arriving a byte at a time, the answer is the same and is not given early.
            val fed = PreviewGate.read(object : java.io.InputStream() {
                var i = 0
                override fun read(): Int = if (i < bytes.size) bytes[i++].toInt() and 0xff else -1
                override fun read(b: ByteArray, off: Int, len: Int): Int = if (i < bytes.size) { b[off] = bytes[i++]; 1 } else -1
            }, token)
            assertEquals("$name, a byte at a time", if (expect == "more") "refuse" else expect, fed.first.name.lowercase())   // the stream ending before the head does is a refusal
            if (expect == "admit") assertTrue("$name: what was read is the start of what is carried", bytes.copyOf(fed.second.size).contentEquals(fed.second))
        }
    }

    @Test fun aWordIsMadeAnewEachTimeAndIsNotAdmittedWhenShort() {
        val a = PreviewGate.newToken(); val b = PreviewGate.newToken()
        assertTrue(a.matches(Regex("[0-9a-f]{32}")) && b.matches(Regex("[0-9a-f]{32}")) && a != b)
        assertEquals("${PreviewGate.NAME}=$a; Path=/; HttpOnly", PreviewGate.cookie(a))
        // A pipe opened with no word, or a short one, lets nobody in — not everybody.
        for (short in listOf("", "abc")) {
            val head = "GET / HTTP/1.1\r\nCookie: ${PreviewGate.NAME}=$short\r\n\r\n".toByteArray()
            assertEquals(PreviewGate.Verdict.Refuse, PreviewGate.verdict(head, head.size, short))
        }
        // A head that never ends is not waited for beyond the limit.
        val endless = ("GET / HTTP/1.1\r\n" + "X: ".padEnd(PreviewGate.MAX_HEAD, 'a')).toByteArray()
        assertEquals(PreviewGate.Verdict.Refuse, PreviewGate.verdict(endless, endless.size, a))
        // What a stranger is told says how long it is.
        val refusal = String(PreviewGate.REFUSAL, Charsets.ISO_8859_1)
        assertEquals(refusal.substringAfter("\r\n\r\n").length.toString(), Regex("Content-Length: (\\d+)").find(refusal)!!.groupValues[1])
    }

    /**
     * A side that has already gone ends the carrying; it throws nothing. The
     * app was ended by exactly this (2026-12-08, on the emulator): the far end
     * answered and closed, both sides were ended, and the thread carrying the
     * phone's side then asked the closed socket for its stream — "Socket is
     * closed", on a thread of its own, caught by nobody.
     */
    @Test fun aSideThatIsAlreadyClosedEndsTheCarryingAndThrowsNothing() {
        val gone = java.net.Socket().apply { close() }
        try { gone.getInputStream(); org.junit.Assert.fail("a closed socket was expected to refuse its stream") } catch (e: java.net.SocketException) { /* what the thread met */ }
        LocalForward.pump({ gone.getInputStream() }, { java.io.ByteArrayOutputStream() })
        LocalForward.pump({ java.io.ByteArrayInputStream(byteArrayOf(1, 2, 3)) }, { gone.getOutputStream() })
        // …and two sides that are there are carried whole.
        val out = java.io.ByteArrayOutputStream()
        LocalForward.pump({ java.io.ByteArrayInputStream("abc".toByteArray()) }, { out })
        assertEquals("abc", out.toString())
    }

    /**
     * No stream to the computer is opened for a connection that is not the
     * preview's own — not "opened and then closed": the far end is counted.
     */
    @Test fun aStrangerNeverCausesAStreamToTheComputer_andThePreviewsOwnPageDoes() {
        val opened = java.util.concurrent.atomic.AtomicInteger(0)
        val forward = LocalForward(PreviewGate.newToken()) { opened.incrementAndGet(); throw java.io.IOException("no far end in this test") }
        val local = forward.start()
        try {
            for (asked in listOf(null, "f".repeat(32))) assertEquals(403, get(WebPreview.localAddress(local, "/"), word = asked).first)
            // Not a request at all: closed without a word.
            java.net.Socket("127.0.0.1", local).use { s ->
                s.soTimeout = 5000
                s.getOutputStream().apply { write(byteArrayOf(0x16, 0x03, 0x01, 0x02, 0x00)); flush() }
                assertEquals("closed, nothing said", -1, s.getInputStream().read())
            }
            assertEquals("nobody was carried", 0, opened.get())
            // The preview's own request is: the far end is asked for (and here there is none, so the connection ends).
            // (Sent on a socket of the test's own: Java's HTTP client asks a second time, by itself, when a connection ends unanswered.)
            java.net.Socket("127.0.0.1", local).use { s ->
                s.soTimeout = 5000
                s.getOutputStream().apply { write("GET / HTTP/1.1\r\nHost: 127.0.0.1\r\nCookie: ${PreviewGate.NAME}=${forward.token}\r\n\r\n".toByteArray()); flush() }
                assertEquals("ended, as a far end that is not there ends it", -1, s.getInputStream().read())
            }
            assertEquals(1, opened.get())
        } finally {
            forward.close()
        }
    }

    @Test fun inTheSandboxAPageOnTheComputersLoopbackIsReadOnThisSideThroughTheConnection() {
        val box = Sandbox.require()
        val port = Sandbox.pagePort()
        Ssh.connect(box.target).use { conn ->
            // The computer lists it among what is listening.
            val listed = WebPreview.listening(conn.run(WebPreview.listCommand(TurnSettings(launcherDir = box.launcherDir))).stdout)
            assertTrue("the sandbox's page is listed: $listed", listed.any { it.port == port })

            val expected = File(Sandbox.configFile.parentFile, "www/index.html").readText()
            val forward = LocalForward(PreviewGate.newToken()) { conn.openTunnel("127.0.0.1", port) }
            word = forward.token
            val local = forward.start()
            try {
                assertTrue(local > 0)
                // Another app on the phone: it reaches the listener, and that is all it reaches. It is told no, in
                // whatever way it asks, and the computer's page never hears of it (its own server writes down every request).
                val log = File(Sandbox.configFile.parentFile, "http.log")
                val before = log.readText().lines().size
                for (asked in listOf(null, "0".repeat(32), forward.token + "x")) {
                    val (refused, said) = get(WebPreview.localAddress(local, "/"), word = asked)
                    assertEquals("asked with ${asked ?: "no word"}", 403, refused)
                    assertFalse("nothing of the page comes back: $said", said.contains("PERVIO_WEB_PAGE"))
                }
                assertEquals("the word in the address is not the word in the cookie", 403, get(WebPreview.localAddress(local, "/?${PreviewGate.NAME}=${forward.token}"), word = null).first)
                Thread.sleep(300)
                assertEquals("the computer's page was not asked for anything", before, log.readText().lines().size)

                val (code, body) = get(WebPreview.localAddress(local, "/"))
                assertEquals(200, code)
                assertEquals("the page, byte for byte", expected, body)
                assertEquals(File(Sandbox.configFile.parentFile, "www/second.html").readText(), get(WebPreview.localAddress(local, "/second.html")).second)
                // A page asks for many things at once: each is its own stream through the one connection.
                val results = java.util.concurrent.ConcurrentLinkedQueue<String>()
                (1..8).map { Thread { results += get(WebPreview.localAddress(local, "/")).second } }.onEach { it.start() }.forEach { it.join(15_000) }
                assertEquals(8, results.size)
                assertTrue(results.all { it == expected })
                // The same port on this side, when it is free: a page's own links to localhost:<port> keep working.
            } finally {
                forward.close()
            }
            // Closed: nothing listens there any more.
            try { get(WebPreview.localAddress(local, "/")); org.junit.Assert.fail("the listener outlived the preview") } catch (e: java.io.IOException) { /* refused, as it should be */ }
            // A port where nothing listens on the computer: the page's connection simply ends, the listener stays up for the next one.
            val nowhere = LocalForward(PreviewGate.newToken()) { conn.openTunnel("127.0.0.1", 1) }
            word = nowhere.token
            val at = nowhere.start()
            try {
                try { get(WebPreview.localAddress(at, "/")); org.junit.Assert.fail("read a page from a port where nothing listens") } catch (e: java.io.IOException) { }
            } finally { nowhere.close() }
            // Asked for a port of its own choosing that is free, it takes it.
            val free = java.net.ServerSocket(0).use { it.localPort }
            val chosen = LocalForward(PreviewGate.newToken()) { conn.openTunnel("127.0.0.1", port) }
            try { assertEquals(free, chosen.start(preferred = free)) } finally { chosen.close() }
        }
    }
}
