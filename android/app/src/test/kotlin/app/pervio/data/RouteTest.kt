package app.pervio.data

import app.pervio.core.ssh.SshCredential
import app.pervio.net.RouteRefused
import app.pervio.net.routeEndpoints
import app.pervio.ui.AddComputerUi
import app.pervio.ui.HopForm
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * The machines on the way to a computer: what is saved of them, which key
 * opens each, and the three ways a route is refused before anything is
 * dialed. The rules are the iOS app's (ServerProfile.swift, SSHService).
 */
class RouteTest {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val bastion = JumpHop(id = "h1", host = " bastion.example ", port = 2222, pinnedHostKey = "ssh-ed25519 AAAAbastion")
    private val inner = JumpHop(id = "h2", host = "10.0.0.7", username = "ops", pinnedHostKey = "ssh-ed25519 AAAAinner", auth = HopAuth.PrivateKey)
    private val profile = ServerProfile(id = "p1", host = "10.0.0.9", username = "me", pinnedHostKey = "ssh-ed25519 AAAAtarget", route = listOf(bastion, inner))

    private fun refusal(p: ServerProfile, hopSecret: (JumpHop) -> String? = { "own-key" }): RouteRefused? =
        try { p.routeEndpoints("main-key", hopSecret); null } catch (r: RouteRefused) { r }

    @Test fun eachHopIsLoggedInToAsItselfWithTheKeyThatOpensIt() {
        val asked = mutableListOf<String>()
        val hops = profile.routeEndpoints("main-key") { asked += it.id; "inner-own-key" }
        assertEquals(listOf("bastion.example" to 2222, "10.0.0.7" to 22), hops.map { it.host to it.port })
        assertEquals("a hop with no name of its own is logged in to as the computer's user", listOf("me", "ops"), hops.map { it.username })
        assertEquals(SshCredential.PrivateKey("main-key"), hops[0].credential)
        assertEquals(SshCredential.PrivateKey("inner-own-key"), hops[1].credential)
        assertEquals("each must show ITS key", listOf("ssh-ed25519 AAAAbastion", "ssh-ed25519 AAAAinner"), hops.map { it.pinnedHostKey })
        assertEquals("only the hop with a key of its own is looked up", listOf("h2"), asked)
    }

    @Test fun aHopsOwnPasswordIsAPasswordWhateverTheComputerUses() {
        val hops = profile.copy(route = listOf(bastion.copy(auth = HopAuth.Password))).routeEndpoints("main-key") { "hop-password" }
        assertEquals(SshCredential.Password("hop-password"), hops[0].credential)
    }

    @Test fun aRowWithNoAddressIsNotAHop() {
        assertEquals(listOf("10.0.0.7"), profile.copy(route = listOf(JumpHop(id = "blank", host = "  "), inner)).routeHops.map { it.host })
        assertEquals(emptyList<Any>(), ServerProfile(host = "h", username = "u").routeEndpoints("k") { null })
    }

    @Test fun aHopWithNoPinnedKeyIsNotDialed() {
        val r = refusal(profile.copy(route = listOf(bastion, inner.copy(pinnedHostKey = " "))))
        assertEquals(RouteRefused.Why.Unpinned to 2, r?.why to r?.hop)
        assertEquals("named as its row names it", "10.0.0.7:22", r?.at)
    }

    @Test fun aHopIsNeverHandedTheComputersPassword() {
        val byPassword = profile.copy(authKind = AuthKind.Password)
        val r = refusal(byPassword)
        assertEquals("the first hop is on \"same as the server\"", RouteRefused.Why.SharedPassword to 1, r?.why to r?.hop)
        // With a password of its own — the same one, if the person types it there — it is their decision.
        assertNull(refusal(byPassword.copy(route = listOf(bastion.copy(auth = HopAuth.Password), inner))))
        // A key is another matter: proving a key does not hand it over.
        assertNull(refusal(profile))
    }

    @Test fun aHopThatIsToUseItsOwnSecretAndHasNoneSaysSo() {
        val r = refusal(profile) { null }
        assertEquals(RouteRefused.Why.MissingSecret to 2, r?.why to r?.hop)
        assertEquals(RouteRefused.Why.MissingSecret, refusal(profile) { "" }?.why)
    }

    @Test fun whereAHopsSecretIsKeptCanNeverBeAnotherComputersEntry() {
        assertEquals("p1/hop/h2", profile.hopSecretKey(inner))
        assertFalse(profile.hopSecretKey(inner) == profile.id)
        assertTrue(profile.hopSecretKey(inner) != profile.copy(id = "p2").hopSecretKey(inner))
    }

    @Test fun aComputerSavedBeforeRoutesExistedStillReads_andARouteIsWrittenAndReadBack() {
        val old = json.decodeFromString(ServerProfile.serializer(), """{"id":"p0","host":"h","username":"u","pinnedHostKey":"k"}""")
        assertEquals(emptyList<JumpHop>(), old.route)
        val back = json.decodeFromString(ServerProfile.serializer(), json.encodeToString(ServerProfile.serializer(), profile))
        assertEquals(profile, back)
        assertFalse("no key or password is ever part of what is written", json.encodeToString(ServerProfile.serializer(), profile).contains("secret"))
    }

    // ---- the form's own rules, said before anything is dialed

    private val form = AddComputerUi(host = "10.0.0.9", username = "me", secret = "main-key",
        route = listOf(HopForm(id = "h1", host = "bastion.example", pinnedHostKey = "ssh-ed25519 AAAA"), HopForm(id = "h2", host = "10.0.0.7", pinnedHostKey = "ssh-ed25519 BBBB")))

    @Test fun aRouteThatCanBeUsedHasNothingStandingInItsWay() {
        assertNull(form.routeProblem)
        assertNull(AddComputerUi(host = "h", username = "u").routeProblem)
    }

    @Test fun aBlankRowAHopWithoutItsSecretASharedPasswordAndAnUnpinnedHopEachStopTheSave() {
        assertEquals(AddComputerUi.Problem.RouteBlank, form.copy(route = form.route + HopForm(id = "h3")).routeProblem)
        assertEquals(AddComputerUi.Problem.RouteNoCredential, form.copy(route = listOf(form.route[0].copy(auth = HopAuth.PrivateKey))).routeProblem)
        assertNull("typed now", form.copy(route = listOf(form.route[0].copy(auth = HopAuth.PrivateKey, secret = "k"))).routeProblem)
        assertNull("stored before, for the same method", form.copy(route = listOf(form.route[0].copy(auth = HopAuth.Password, saved = true))).routeProblem)
        assertEquals(AddComputerUi.Problem.RouteSharedPassword, form.copy(authKind = AuthKind.Password).routeProblem)
        assertEquals(AddComputerUi.Problem.RouteUnpinned, form.copy(route = listOf(form.route[0], form.route[1].copy(pinnedHostKey = ""))).routeProblem)
    }

    @Test fun aHopsKeyIsOnlyFetchedThroughHopsAlreadyPinned() {
        val unpinnedFirst = form.copy(route = listOf(form.route[0].copy(pinnedHostKey = ""), form.route[1]))
        assertNull("the first hop is reached directly", unpinnedFirst.firstUnpinnedAbove(0))
        assertEquals("the second travels through the first", 0, unpinnedFirst.firstUnpinnedAbove(1))
        assertNull(form.firstUnpinnedAbove(1))
        // A row not filled in yet is not a machine anything travels through.
        assertNull(form.copy(route = listOf(HopForm(id = "blank"), form.route[1])).firstUnpinnedAbove(1))
    }

    @Test fun whatIsTypedForAHopIsNotPartOfTheHopThatIsSaved() {
        val hop = HopForm(id = "h9", host = " 10.1.1.1 ", port = "2200", username = " ops ", pinnedHostKey = "ssh-ed25519 CCCC", auth = HopAuth.Password, secret = "typed-password").toHop()
        assertEquals(JumpHop("h9", "10.1.1.1", 2200, "ops", "ssh-ed25519 CCCC", HopAuth.Password), hop)
        try {
            assertFalse(Json.encodeToString(JumpHop.serializer(), hop).contains("typed-password"))
        } catch (t: Throwable) {
            fail(t.toString())
        }
    }
}
