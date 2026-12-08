package app.pervio.core.chat

import app.pervio.core.shq

/**
 * The in-app terminal: a shell on the computer, kept alive there by tmux
 * (`pervio-term`), so a connection that drops does not end what is running —
 * opening the terminal again shows the same live screen. One terminal per
 * folder, named after it.
 */
object Terminals {
    /**
     * The tmux session a folder's terminal lives in: the folder's path with
     * everything that is not a letter or a digit turned into "-" (the iOS
     * app's rule, so both phones land in the same session). Never empty.
     */
    fun sessionName(dir: String): String =
        dir.map { if (it.isLetterOrDigit()) it else '-' }.joinToString("").trim('-').ifEmpty { "main" }

    /** What the terminal's channel runs: attach to the folder's session, making it first if it is not there. */
    fun command(s: TurnSettings, dir: String = s.projectDir): String =
        "exec ${s.safeLauncherDir}/pervio-term --session ${shq(sessionName(dir))} --dir ${shq(dir)}"

    fun list(s: TurnSettings): String = "${s.safeLauncherDir}/pervio-term --list"
    fun kill(s: TurnSettings, dir: String): String = "${s.safeLauncherDir}/pervio-term --session ${shq(sessionName(dir))} --kill"

    /** A key of the row above the keyboard: what it is called, and what it sends — bytes, or a named key the terminal turns into the right ones for the mode it is in. */
    data class Key(val title: String, val bytes: ByteArray? = null, val named: Named? = null)

    /** Keys whose bytes depend on the terminal's mode (a full-screen program asks for other arrow bytes than a shell). */
    enum class Named { Up, Down, Left, Right, Home, End, PageUp, PageDown }

    private fun key(title: String, vararg b: Int) = Key(title, ByteArray(b.size) { b[it].toByte() })

    /** The digits, always there: a phone keyboard hides them a layer down. */
    val digits: List<Key> = "1234567890".map { key(it.toString(), it.code) }

    /** The keys a phone keyboard does not have, in the iOS app's order. */
    val shortcuts: List<Key> = listOf(
        key("esc", 0x1b), key("tab", 0x09),
        Key("←", named = Named.Left), Key("↓", named = Named.Down), Key("↑", named = Named.Up), Key("→", named = Named.Right),
        key("^C", 0x03), key("^D", 0x04), key("^Z", 0x1a), key("^R", 0x12), key("^L", 0x0c),
        key("/", 0x2f), key("-", 0x2d), key("_", 0x5f), key(".", 0x2e), key(",", 0x2c), key("|", 0x7c), key("~", 0x7e),
        Key("Home", named = Named.Home), Key("End", named = Named.End), Key("PgUp", named = Named.PageUp), Key("PgDn", named = Named.PageDown),
    )

    /**
     * An answer to a question about the window's size, as a terminal sends it
     * back (CSI 8;rows;cols t, CSI 4;h;w t, CSI 6;h;w t, CSI 9;rows;cols t).
     * tmux asks when it is attached to and knows the size already from the
     * terminal itself; an answer that arrives after it has stopped waiting is
     * typed into the shell as if it were keys (";25;52t: command not found").
     * So these are never sent on.
     */
    fun isSizeReport(bytes: ByteArray): Boolean = SIZE_REPORT.matches(String(bytes, Charsets.ISO_8859_1))

    private val SIZE_REPORT = Regex("\u001b\\[[4689];\\d+;\\d+t")
}
