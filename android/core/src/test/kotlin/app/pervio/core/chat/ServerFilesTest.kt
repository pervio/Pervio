package app.pervio.core.chat

import app.pervio.core.shq
import app.pervio.core.ssh.Sandbox
import app.pervio.core.ssh.Ssh
import app.pervio.core.ssh.run
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.UUID

/** A file a reply linked by its path: which links are ours to open, the command that fetches one, and — for real — its bytes arriving whole. */
class ServerFilesTest {
    @Test fun aLinkToAPathOnTheComputerIsToldFromEveryOtherLink() {
        assertTrue(ServerFiles.isServerPath("/Users/me/exp/output/comparison.png"))
        assertTrue(ServerFiles.isServerPath("~/notes/plan.md"))
        assertTrue("a name with spaces and other scripts", ServerFiles.isServerPath("/srv/报告 一.pdf"))
        assertFalse(ServerFiles.isServerPath("https://example.com/a.png"))
        assertFalse(ServerFiles.isServerPath("file:///etc/passwd"))
        assertFalse("a name beside the file is not a place on the computer", ServerFiles.isServerPath("docs/plan.md"))
        assertFalse(ServerFiles.isServerPath("//host/share"))
        assertFalse(ServerFiles.isServerPath("~"))
        assertFalse(ServerFiles.isServerPath("mailto:me@example.com"))
    }

    @Test fun theCommandIsTheIosAppsOwn_andOnlyALeadingTildeIsLeftToTheShell() {
        assertEquals("f='/srv/it'\\''s here/a.png'; if [ ! -f \"\$f\" ]; then echo PERVIO-NOFILE; elif [ \$(wc -c < \"\$f\") -gt 25000000 ]; then echo PERVIO-TOOBIG; else base64 < \"\$f\"; fi",
            ServerFiles.readCommand("/srv/it's here/a.png"))
        assertEquals("\"\$HOME\"'/notes/a b.md'", ServerFiles.quoted("~/notes/a b.md"))
        assertEquals("a tilde anywhere else is a character", "'/srv/~/x'", ServerFiles.quoted("/srv/~/x"))
        val ios = File("../../ios/Sources/Services/SSHService.swift").readText()
        for (piece in listOf("if [ ! -f \\\"\$f\\\" ]; then echo PERVIO-NOFILE; \"", "\"elif [ \$(wc -c < \\\"\$f\\\") -gt \\(maxBytes) ]; then echo PERVIO-TOOBIG; \"", "\"else base64 < \\\"\$f\\\"; fi\"", "maxBytes: Int = 25_000_000"))
            assertTrue("the iOS app sends: $piece", ios.contains(piece))
    }

    @Test fun whatComesBackIsTheFileOrOneOfThreeWaysItIsNot() {
        assertEquals(ServerFiles.Read.Missing, ServerFiles.read("PERVIO-NOFILE\n"))
        assertEquals(ServerFiles.Read.TooBig, ServerFiles.read("\nPERVIO-TOOBIG\n"))
        assertEquals(ServerFiles.Read.Failed, ServerFiles.read("bash: base64: command not found"))
        val bytes = ByteArray(300) { (it * 7).toByte() }
        // As a shell prints it: wrapped at 76 characters.
        val wrapped = java.util.Base64.getMimeEncoder().encodeToString(bytes)
        assertArrayEquals(bytes, (ServerFiles.read(wrapped + "\n") as ServerFiles.Read.Bytes).data)
        assertArrayEquals(ByteArray(0), (ServerFiles.read("") as ServerFiles.Read.Bytes).data)
    }

    @Test fun whatAFileIsShownAsIsItsNameAndFailingThatItsBytes() {
        assertEquals(ServerFiles.Kind.Image, ServerFiles.kind("Shot.PNG", ByteArray(4)))
        assertEquals(ServerFiles.Kind.Pdf, ServerFiles.kind("paper.pdf", ByteArray(4)))
        assertEquals("a PDF with no such name says so itself", ServerFiles.Kind.Pdf, ServerFiles.kind("download", "%PDF-1.7\n".toByteArray()))
        assertEquals(ServerFiles.Kind.Text, ServerFiles.kind("Makefile", "all:\n\techo 你好\n".toByteArray()))
        assertEquals(ServerFiles.Kind.Text, ServerFiles.kind("notes.md", ByteArray(0)))
        assertEquals(ServerFiles.Kind.Other, ServerFiles.kind("a.out", byteArrayOf(0x7f, 0x45, 0x4c, 0x46, 0, 0, 1)))
        assertEquals(ServerFiles.Kind.Other, ServerFiles.kind("latin1.txt", byteArrayOf(0x63, 0x61, 0x66, 0xE9.toByte())))
        // A character cut in two by the 8 KB mark does not make text into something else.
        val long = ("é".repeat(5000)).toByteArray()
        assertTrue(long.size > 8192 && ServerFiles.looksLikeText(long))
    }

    @Test fun inTheSandboxAFilesBytesArriveWhole_andAMissingOrOversizedOneSaysWhich() {
        val box = Sandbox.require()
        Ssh.connect(box.target).use { conn ->
            val name = "preview ${UUID.randomUUID().toString().take(6)} 图.bin"
            val path = box.projectDir + "/" + name
            val bytes = ByteArray(70_001) { (it * 31 + 5).toByte() }
            try {
                // Put there by the computer's own tools, from a description of the bytes: nothing of this test's transport.
                conn.run("python3 -c 'import sys;open(sys.argv[1],\"wb\").write(bytes((i*31+5)%256 for i in range(70001)))' ${shq(path)}")
                val got = ServerFiles.read(conn.run(ServerFiles.readCommand(path)).stdout)
                assertArrayEquals("every byte, a name with a space and another script and all", bytes, (got as ServerFiles.Read.Bytes).data)
                // From home, the way a reply may write it.
                val home = conn.run("printf %s \"\$HOME\"").stdout.trim()
                if (path.startsWith("$home/")) assertArrayEquals(bytes, (ServerFiles.read(conn.run(ServerFiles.readCommand("~/" + path.removePrefix("$home/"))).stdout) as ServerFiles.Read.Bytes).data)
                assertEquals(ServerFiles.Read.TooBig, ServerFiles.read(conn.run(ServerFiles.readCommand(path, maxBytes = 70_000)).stdout))
                assertEquals(ServerFiles.Read.Missing, ServerFiles.read(conn.run(ServerFiles.readCommand("$path.gone")).stdout))
                assertEquals("a folder is not a file", ServerFiles.Read.Missing, ServerFiles.read(conn.run(ServerFiles.readCommand(box.projectDir)).stdout))
            } finally {
                conn.run("rm -f ${shq(path)}")
            }
        }
    }
}
