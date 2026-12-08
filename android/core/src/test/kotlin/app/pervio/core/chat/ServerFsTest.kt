package app.pervio.core.chat

import app.pervio.core.ssh.Sandbox
import app.pervio.core.ssh.Ssh
import app.pervio.core.ssh.run
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The computer's files, seen from the phone. The answers are read from the
 * same frozen samples the iOS app's tests read; the two scripts the app sends
 * along with its commands are held to the iOS app's own, byte for byte; and
 * the whole thing is run for real against the sandbox.
 */
class ServerFsTest {
    private fun fixture(name: String) = File("../../ios/Tests/Fixtures/$name").readText()

    @Test fun aListingIsReadFromTheSampleTheIosAppReads() {
        val l = ServerFs.listing(fixture("serverfs-ls.json"))
        assertNull(l.error)
        assertEquals("/home/pervio/browse", l.path)
        assertEquals(ServerFs.Entry("docs", isDir = true, size = 0, mtime = 1785556400), l.entries.first())
        assertTrue("names with quotes, brackets, a line break, other scripts", l.entries.map { it.name }.containsAll(listOf("it's [a] tricky.md", "two\nline.md", "设计 稿 v2.md")))
        assertTrue(l.entries.filter { it.isDir }.size < l.entries.size)
    }

    @Test fun aPathThatIsNotThereSaysSoInTheComputersWord() {
        assertEquals("not-found", ServerFs.listing(fixture("serverfs-ls-missing.json")).error)
        assertEquals("unreadable", ServerFs.listing("python3: command not found").error)
        assertEquals("binary", ServerFs.taken(fixture("serverfs-file-binary.json")).error)
    }

    @Test fun aTakenFileIsItsCopysPathAndItsOwnName() {
        val t = ServerFs.taken(fixture("serverfs-file.json"))
        assertNull(t.error)
        assertEquals("notes.md", t.name)
        assertTrue(t.path.contains("/.pervio/uploads/"))
        assertFalse(t.truncated)
    }

    @Test fun theFolderAbove() {
        assertEquals("/home/u", ServerFs.parent("/home/u/app"))
        assertEquals("/home/u", ServerFs.parent("/home/u/app/"))
        assertEquals("/", ServerFs.parent("/home"))
        assertNull(ServerFs.parent("/"))
    }

    /** A Swift multi-line string as its text: between the opener and the closer, the closer's own indentation taken off each line. */
    private fun swiftLiteral(source: String, opener: String, closer: String): String {
        val from = source.indexOf(opener).also { assertTrue("$opener is still in the iOS source", it >= 0) } + opener.length
        val to = source.indexOf(closer, from)
        return source.substring(from, to).trimStart('\n').split('\n').joinToString("\n") { it.removePrefix("    ") }
    }

    @Test fun theScriptsSentWithCommandsAreTheIosAppsOwnByteForByte() {
        // Both apps read the same files on the same computer with them: a line
        // changed in one and not the other shifts which message is which, or
        // what counts as a text file.
        val ios = File("../../ios/Sources/Services/SSHService.swift").readText()
        assertEquals(swiftLiteral(ios, "private static let serverFsScript = #\"\"\"", "\n    \"\"\"#"),
            ServerFs::class.java.getResource("/app/pervio/core/serverfs.py")!!.readText())
        assertEquals(swiftLiteral(ios, "private static let userUuidScript = \"\"\"", "\n    \"\"\"").trimEnd('\n'), Anchors.USER_UUID_SCRIPT.trimEnd('\n'))
    }

    @Test fun aFolderIsListedAndATextFileTakenOnARealComputer() {
        val box = Sandbox.require()
        Ssh.connect(box.target).use { conn ->
            val dir = "${box.projectDir}/browse-${System.nanoTime()}"
            conn.run("mkdir -p '$dir/sub' && printf 'hello from the computer\\n' > '$dir/读我 (1).md' && printf '\\000\\001\\002' > '$dir/blob.bin' && printf x > '$dir/.hidden'")
            try {
                val l = ServerFs.listing(conn.run(ServerFs.command("ls", dir, under = box.projectDir)).stdout)
                assertNull("${l.error}", l.error)
                assertEquals(listOf("sub", "blob.bin", "读我 (1).md", ".hidden"), l.entries.map { it.name })
                assertTrue(l.entries.first().isDir)
                assertFalse("inside the fence, not at it", l.atRoot)
                assertTrue("the fence itself says there is no further up", ServerFs.listing(conn.run(ServerFs.command("ls", box.projectDir, under = box.projectDir)).stdout).atRoot)
                assertEquals("outside the fence is refused", "outside", ServerFs.listing(conn.run(ServerFs.command("ls", "/", under = box.projectDir)).stdout).error)

                val taken = ServerFs.taken(conn.run(ServerFs.command("file", "$dir/读我 (1).md", under = box.projectDir)).stdout)
                assertNull("${taken.error}", taken.error)
                assertEquals("读我 (1).md", taken.name)
                val copy = conn.run("cat '${taken.path}'").stdout
                assertTrue("the copy carries the file: $copy", copy.contains("hello from the computer"))
                assertTrue("and says where it came from", copy.contains(dir))
                assertEquals("📎 读我__1_.md.md".let { Attachments.chip(taken.path) }, Attachments.chip(taken.path))
                assertEquals("what is not text is not taken", "binary", ServerFs.taken(conn.run(ServerFs.command("file", "$dir/blob.bin", under = box.projectDir)).stdout).error)
                assertEquals("not-file", ServerFs.taken(conn.run(ServerFs.command("file", "$dir/sub", under = box.projectDir)).stdout).error)
                conn.run("rm -f '${taken.path}'")
            } finally {
                conn.run("rm -rf '$dir'")
            }
        }
    }
}
