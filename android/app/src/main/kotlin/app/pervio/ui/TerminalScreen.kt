package app.pervio.ui

import android.app.Application
import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.pervio.PervioApp
import app.pervio.R
import app.pervio.core.chat.Terminals
import app.pervio.core.ssh.SshExec
import app.pervio.data.DeviceId
import app.pervio.data.ServerProfile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.connectbot.terminal.Terminal
import org.connectbot.terminal.TerminalEmulator
import org.connectbot.terminal.TerminalEmulatorFactory
import org.connectbot.terminal.VTermKey

// This is the one file that knows the terminal library (org.connectbot:termlib):
// the screen that draws a terminal and the emulator behind it. Everything else
// in the app sees bytes in and bytes out.

/** The terminal's colours: Catppuccin Mocha, the iOS app's own (TermTheme). */
private object TermTheme {
    val background = Color(0xFF1E1E2E)
    val foreground = Color(0xFFCDD6F4)
    /** The sixteen named colours a program asks for by number: eight plain, eight bright. */
    val ansi = intArrayOf(
        0xFF45475A.toInt(), 0xFFF38BA8.toInt(), 0xFFA6E3A1.toInt(), 0xFFF9E2AF.toInt(), 0xFF89B4FA.toInt(), 0xFFF5C2E7.toInt(), 0xFF94E2D5.toInt(), 0xFFBAC2DE.toInt(),
        0xFF585B70.toInt(), 0xFFF38BA8.toInt(), 0xFFA6E3A1.toInt(), 0xFFF9E2AF.toInt(), 0xFF89B4FA.toInt(), 0xFFF5C2E7.toInt(), 0xFF94E2D5.toInt(), 0xFFA6ADC8.toInt(),
    )
}

/** What the terminal page shows besides the terminal itself. */
data class TerminalUi(val dir: String = "", val live: Boolean = false, val ended: Ended? = null) {
    /** The shell's own end, or a connection that dropped (the shell lives on in tmux: opening the terminal again finds it). */
    enum class Ended { Session, Disconnected }
}

/**
 * One terminal: a channel to the folder's shell on the computer (`pervio-term`,
 * kept alive there by tmux) and the emulator that turns what it prints into a
 * screen. Bytes from the computer are fed in as they come; keys go out in the
 * order they were pressed; the computer is told whenever the screen's size
 * in characters changes, so a full-screen program draws at the right width.
 */
class TerminalViewModel(app: Application) : AndroidViewModel(app) {
    private val link = (app as PervioApp).link
    private val deviceId = DeviceId.get(app)

    private val _ui = MutableStateFlow(TerminalUi())
    val ui: StateFlow<TerminalUi> = _ui

    /** The emulator on screen; null until a terminal is opened. Internal: only this file's page draws it. */
    internal var emulator: TerminalEmulator? = null
        private set

    private var exec: SshExec? = null
    private var job: Job? = null
    /**
     * What goes to the computer, in the order it happened: keys, and the
     * screen's new size. One writer sends them, off the main thread — the
     * emulator reports both on it, and anything sent to the network from
     * there breaks the whole connection (seen 2026-11-26: the first resize
     * hung up on the computer a quarter of a second after the shell appeared).
     */
    private sealed interface Out {
        class Keys(val bytes: ByteArray) : Out
        class Size(val cols: Int, val rows: Int) : Out
    }
    private var outgoing = Channel<Out>(Channel.UNLIMITED)
    @Volatile private var size = 80 to 24

    /** Open [dir]'s terminal on [profile]; the one that was open is left (its shell goes on in tmux). */
    fun open(profile: ServerProfile, dir: String) {
        close()
        outgoing = Channel(Channel.UNLIMITED)
        val out = outgoing
        val made = TerminalEmulatorFactory.create(
            initialRows = size.second, initialCols = size.first, defaultForeground = TermTheme.foreground, defaultBackground = TermTheme.background,
            // What the person types, and what the emulator answers a program with. An answer about the window's
            // size is not sent on: tmux asks when attached to, knows the size already, and types a late answer into the shell.
            onKeyboardInput = { bytes -> if (!Terminals.isSizeReport(bytes)) out.trySend(Out.Keys(bytes)) },
            onResize = { d -> size = d.columns to d.rows; out.trySend(Out.Size(d.columns, d.rows)) },
        )
        made.setAnsiPalette(TermTheme.ansi)
        made.setDefaultColors(TermTheme.foreground.toArgb(), TermTheme.background.toArgb())
        emulator = made
        _ui.value = TerminalUi(dir)
        val settings = profile.turnSettings(deviceId)
        job = viewModelScope.launch {
            val end = withContext(Dispatchers.IO) {
                try {
                    val (cols, rows) = size
                    val channel = link.connection(profile).execOnTerminal(Terminals.command(settings, dir), cols.coerceAtLeast(20), rows.coerceAtLeast(8))
                    exec = channel
                    // The size the screen has NOW: it may have been laid out while the channel was opening.
                    size.let { (c, r) -> channel.resize(c, r) }
                    _ui.value = TerminalUi(dir, live = true)
                    val writer = launch {
                        for (item in out) when (item) {
                            is Out.Keys -> { channel.stdin.write(item.bytes); channel.stdin.flush() }
                            is Out.Size -> try { channel.resize(item.cols, item.rows) } catch (t: Throwable) { Log.w(TAG, "could not tell the computer the screen's size", t) }
                        }
                    }
                    val buffer = ByteArray(16 * 1024)
                    try {
                        while (true) {
                            val n = channel.stdout.read(buffer)
                            if (n < 0) break
                            if (n > 0) made.writeInput(buffer, 0, n)
                        }
                    } finally {
                        writer.cancel()
                    }
                    TerminalUi.Ended.Session
                } catch (c: CancellationException) {
                    throw c
                } catch (t: Throwable) {
                    Log.w(TAG, "the terminal's connection ended", t)
                    TerminalUi.Ended.Disconnected
                }
            }
            runCatching { made.writeInput((if (end == TerminalUi.Ended.Session) "\r\n[session ended]\r\n" else "\r\n[disconnected]\r\n").toByteArray()) }
            _ui.value = TerminalUi(dir, live = false, ended = end)
        }
    }

    /** Bytes straight to the shell: the keys of the row above the keyboard. */
    fun send(bytes: ByteArray) { outgoing.trySend(Out.Keys(bytes)) }

    /** A key whose bytes depend on the terminal's mode: the emulator knows which, and sends them the same way typed keys go. */
    fun press(key: Terminals.Named) {
        val code = when (key) {
            Terminals.Named.Up -> VTermKey.UP; Terminals.Named.Down -> VTermKey.DOWN; Terminals.Named.Left -> VTermKey.LEFT; Terminals.Named.Right -> VTermKey.RIGHT
            Terminals.Named.Home -> VTermKey.HOME; Terminals.Named.End -> VTermKey.END; Terminals.Named.PageUp -> VTermKey.PAGEUP; Terminals.Named.PageDown -> VTermKey.PAGEDOWN
        }
        runCatching { emulator?.dispatchKey(0, code) }
    }

    /** Leave the terminal. The shell is not stopped: it lives in tmux on the computer and is found again next time. */
    fun close() {
        job?.cancel(); job = null
        outgoing.close()
        exec?.let { e -> runCatching { e.close() } }; exec = null
        emulator?.let { e -> runCatching { e.close() } }; emulator = null
        _ui.value = TerminalUi()
    }

    override fun onCleared() = close()

    private companion object { const val TAG = "Pervio" }
}

/**
 * The terminal page (the iOS app's TerminalScreen): the folder's live shell,
 * and above the keyboard the keys a phone keyboard does not have — the digits
 * always, then escape, tab, the arrows, the control keys and the rest in a
 * row that scrolls, with a key at its end that puts the keyboard away.
 */
@Composable
fun TerminalScreen(ui: TerminalUi, vm: TerminalViewModel, onBack: () -> Unit) {
    val keyboard = LocalSoftwareKeyboardController.current
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    val focus = remember { FocusRequester() }
    var showKeyboard by remember { mutableStateOf(true) }
    Column(Modifier.fillMaxSize().background(TermTheme.background).safeDrawingPadding().imePadding().testTag("terminal-page")) {
        Box(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 2.dp), contentAlignment = Alignment.Center) {
            Text("Terminal · " + ui.dir.trimEnd('/').substringAfterLast('/').ifEmpty { ui.dir }, color = TermTheme.foreground, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.MiddleEllipsis, modifier = Modifier.padding(horizontal = 56.dp).testTag("terminal-title"))
            val back = stringResource(R.string.chat_back)
            Box(Modifier.align(Alignment.CenterStart).size(44.dp).clip(CircleShape).clickable(onClick = onBack).semantics { contentDescription = back }.testTag("terminal-back"),
                contentAlignment = Alignment.Center) { Icon(Glyph.chevronLeft, contentDescription = null, tint = TermTheme.foreground, modifier = Modifier.size(24.dp)) }
            // Said beside the title, so a test (and a person) can tell a live shell from one still being reached.
            Box(Modifier.align(Alignment.CenterEnd).padding(end = 14.dp).size(8.dp).clip(CircleShape).background(if (ui.live) Palette.green else Palette.tertiary)
                .testTag(when { ui.live -> "terminal-live"; ui.ended != null -> "terminal-ended"; else -> "terminal-connecting" }))
        }
        val emulator = vm.emulator
        // A little room at the sides, so the text does not sit on the screen's edge; the ground behind it is the terminal's own.
        Box(Modifier.fillMaxWidth().weight(1f).padding(start = 10.dp, end = 10.dp, top = 6.dp)) {
            if (emulator != null) Terminal(emulator, Modifier.fillMaxSize().testTag("terminal-screen"), initialFontSize = 12.sp,
                backgroundColor = TermTheme.background, foregroundColor = TermTheme.foreground, keyboardEnabled = true, showSoftKeyboard = showKeyboard,
                focusRequester = focus, onTerminalTap = { showKeyboard = true; keyboard?.show() }, onImeVisibilityChanged = { showKeyboard = it },
                // "Paste" from the terminal's own menu: what the phone holds goes in as if typed (a program that asks for pasted text to be marked gets it marked).
                onPasteRequest = { clipboard.getText()?.text?.takeIf { it.isNotEmpty() }?.let { text -> runCatching { emulator.pasteText(text) } } })
        }
        KeyBar(onKey = { key -> key.bytes?.let(vm::send) ?: key.named?.let(vm::press) }, onHide = { showKeyboard = false; keyboard?.hide() })
    }
}

@Composable
private fun KeyBar(onKey: (Terminals.Key) -> Unit, onHide: () -> Unit) {
    Column(Modifier.fillMaxWidth().background(Color(0xFF181825)).padding(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for (k in Terminals.digits) BarKey(k.title, Modifier.weight(1f), "term-key-${k.title}") { onKey(k) }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for (k in Terminals.shortcuts) BarKey(k.title, Modifier.width(if (k.title.length > 2) 52.dp else 40.dp), "term-key-${k.title}") { onKey(k) }
            }
            // Outside the row that scrolls, so it is always within reach.
            val hide = "Hide keyboard"
            Box(Modifier.padding(start = 6.dp).size(46.dp, 38.dp).clip(RoundedCornerShape(7.dp)).background(Color.White.copy(alpha = 0.18f)).clickable(onClick = onHide)
                .semantics { contentDescription = hide }.testTag("term-hide-keyboard"), contentAlignment = Alignment.Center) {
                Icon(Glyph.chevronDown, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun BarKey(title: String, modifier: Modifier, tag: String, onClick: () -> Unit) {
    Box(modifier.height(38.dp).clip(RoundedCornerShape(7.dp)).background(Color.White.copy(alpha = 0.10f)).clickable(onClick = onClick).testTag(tag), contentAlignment = Alignment.Center) {
        Text(title, color = Color.White, fontSize = 14.sp, fontFamily = FontFamily.Monospace, maxLines = 1)
    }
}
