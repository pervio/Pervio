package app.pervio.core.ssh

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HostKeyLineTest {
    // A key made for this test and thrown away; its fingerprint is what
    // `ssh-keygen -lf` printed for it.
    private val line = "ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAILFdFVhp9mJiK1Acxaejx0/MogpVPYsYTbT0bvSR60Dn"

    @Test fun theFingerprintIsTheOneOpenSshPrints() {
        assertEquals("SHA256:KYrf+UG1cL38nr560bBM8HhfCtA3zsBdiZzlA0YQ700", HostKeyLine.fingerprint(line))
        assertEquals("a comment after the key changes nothing", HostKeyLine.fingerprint(line), HostKeyLine.fingerprint("  $line  my-laptop "))
    }

    @Test fun whatIsNotAKeyHasNone() {
        assertNull(HostKeyLine.fingerprint(""))
        assertNull(HostKeyLine.fingerprint("ssh-ed25519"))
        assertNull(HostKeyLine.fingerprint("ssh-ed25519 not*base64"))
    }
}
