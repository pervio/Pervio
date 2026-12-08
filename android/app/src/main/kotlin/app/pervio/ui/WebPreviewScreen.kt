package app.pervio.ui

import android.annotation.SuppressLint
import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.http.SslError
import android.util.Log
import android.webkit.CookieManager
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.pervio.PervioApp
import app.pervio.R
import app.pervio.core.chat.WebPreview
import app.pervio.core.ssh.LocalForward
import app.pervio.core.ssh.PreviewGate
import app.pervio.core.ssh.SshConnection
import app.pervio.data.DeviceId
import app.pervio.data.ServerProfile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

/** One preview: which of the computer's ports, where on it, and how the pipe to it stands. */
data class WebPreviewUi(
    val port: Int = 0,
    val path: String = "/",
    val phase: Phase = Phase.Connecting,
    /** What is listening on the computer, for the menu; null while it is being asked. */
    val ports: List<WebPreview.ListeningPort>? = null,
) {
    sealed interface Phase {
        data object Connecting : Phase
        /**
         * The pipe is up: the page is served on this port of the phone's own loopback, to whoever shows [token] —
         * which the page's WebView is given as a cookie before it asks for anything (PreviewGate), and no other app has.
         */
        data class Up(val localPort: Int, val token: String = "") : Phase
        /** The app left the screen: nothing is kept open behind the person's back. */
        data object Paused : Phase
        data class Down(val why: Why, val detail: String = "") : Phase
    }
    enum class Why { Closed, ForwardRefused, Other }

    val localPort: Int? get() = (phase as? Phase.Up)?.localPort
}

/**
 * The web preview's pipe and what is asked of the computer for it. A preview
 * has an SSH connection of its own — a page's many requests never ride with a
 * conversation's — and a listener on the phone's loopback carried to ONE port
 * of the computer's. Both are closed when the page is left or the app goes to
 * the background, and put back when it returns.
 */
class WebPreviewViewModel(app: Application) : AndroidViewModel(app) {
    private val link = (app as PervioApp).link
    private val deviceId = DeviceId.get(app)
    private var profile: ServerProfile? = null
    private var connection: SshConnection? = null
    private var forward: LocalForward? = null
    private var job: Job? = null

    private val _ui = MutableStateFlow(WebPreviewUi())
    val ui: StateFlow<WebPreviewUi> = _ui

    /** Ask the computer what is listening on it. */
    fun listPorts(profile: ServerProfile) {
        this.profile = profile
        _ui.update { it.copy(ports = null) }
        viewModelScope.launch {
            val listed = try {
                WebPreview.listening(link.run(profile, WebPreview.listCommand(profile.turnSettings(deviceId))))
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                Log.w(TAG, "could not ask what is listening", t)
                emptyList()
            }
            _ui.update { it.copy(ports = listed) }
        }
    }

    /** Show [port] of [profile]'s computer, at [path]. */
    fun open(profile: ServerProfile, port: Int, path: String = "/") {
        this.profile = profile
        _ui.update { it.copy(port = port, path = path, phase = WebPreviewUi.Phase.Connecting) }
        connect()
    }

    fun connect() {
        val profile = profile ?: return
        val port = _ui.value.port
        job?.cancel()
        _ui.update { it.copy(phase = WebPreviewUi.Phase.Connecting) }
        job = viewModelScope.launch {
            tearDown()
            val phase = withContext(Dispatchers.IO) {
                try {
                    val conn = link.separate(profile)
                    connection = conn
                    // Only the computer's own loopback is ever the far end: a port is chosen, never a host.
                    // A stream that cannot be opened ends that one request; whether the computer carries streams
                    // at all is asked once, now, so that a refusal is said as what it is.
                    conn.openTunnel("127.0.0.1", port).close()
                    val pipe = LocalForward(PreviewGate.newToken()) { conn.openTunnel("127.0.0.1", port) }
                    forward = pipe
                    WebPreviewUi.Phase.Up(pipe.start(preferred = port), pipe.token)
                } catch (c: CancellationException) {
                    throw c
                } catch (t: Throwable) {
                    Log.w(TAG, "the preview's pipe did not open", t)
                    // Nothing listening on that port also refuses the first stream: told apart by what the computer said.
                    if (WebPreview.forwardRefused(t) && !nothingListens(t)) WebPreviewUi.Phase.Down(WebPreviewUi.Why.ForwardRefused)
                    else WebPreviewUi.Phase.Down(WebPreviewUi.Why.Other, t.message.orEmpty())
                }
            }
            if (phase is WebPreviewUi.Phase.Down) tearDown()
            _ui.update { it.copy(phase = phase) }
        }
    }

    private fun nothingListens(t: Throwable): Boolean =
        generateSequence(t) { it.cause }.take(6).any { (it.message ?: "").contains("connect failed", ignoreCase = true) || (it.message ?: "").contains("Connection refused", ignoreCase = true) }

    /** A link to another port of the computer's: the same preview, aimed there. */
    fun retarget(port: Int, path: String) {
        _ui.update { it.copy(port = port, path = path) }
        connect()
    }

    /** The app left the screen: every stream is closed now. */
    fun pause() {
        if (_ui.value.phase !is WebPreviewUi.Phase.Up && _ui.value.phase !is WebPreviewUi.Phase.Connecting) return
        job?.cancel()
        viewModelScope.launch { tearDown(); _ui.update { it.copy(phase = WebPreviewUi.Phase.Paused) } }
    }

    fun resume() { if (_ui.value.phase == WebPreviewUi.Phase.Paused) connect() }

    /** Leave the preview: the pipe and its connection are closed, and a development site's cookies do not outlive it. */
    fun close() {
        job?.cancel()
        viewModelScope.launch { tearDown() }
        runCatching { CookieManager.getInstance().removeAllCookies(null) }
        _ui.update { it.copy(phase = WebPreviewUi.Phase.Down(WebPreviewUi.Why.Closed)) }
    }

    private suspend fun tearDown() = withContext(Dispatchers.IO) {
        runCatching { forward?.close() }; forward = null
        runCatching { connection?.close() }; connection = null
    }

    override fun onCleared() { runCatching { forward?.close() }; runCatching { connection?.close() } }

    private companion object { const val TAG = "Pervio" }
}

/**
 * "Web preview": what is listening on the computer, each with the program
 * behind it, to be opened by a tap — or a port typed by hand. The iOS app's
 * WebPreviewSheet.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WebPortsSheet(ports: List<WebPreview.ListeningPort>?, onOpen: (Int) -> Unit, onClose: () -> Unit) {
    var typed by rememberSaveable { mutableStateOf("") }
    fun openTyped() { typed.toIntOrNull()?.takeIf { it in 1..65535 }?.let(onOpen) }
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Palette.bg) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.92f).testTag("web-ports-sheet")) {
            Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp).padding(bottom = 4.dp), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.web_preview), color = Palette.primary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.cancel), color = Palette.accent, fontSize = 16.sp,
                    modifier = Modifier.align(Alignment.CenterStart).clip(RoundedCornerShape(8.dp)).clickable(onClick = onClose).padding(8.dp).testTag("web-ports-cancel"))
            }
            LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                item { SectionHeader(stringResource(R.string.web_listening)) }
                when {
                    ports == null -> item { Waiting(stringResource(R.string.web_loading)) }
                    ports.isEmpty() -> item {
                        Box(Modifier.padding(horizontal = 12.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Palette.surface)) {
                            Text(stringResource(R.string.web_none), color = Palette.secondary, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.padding(14.dp).testTag("web-ports-none"))
                        }
                    }
                    else -> card(ports, key = { it.port }) { p ->
                        Row(Modifier.fillMaxWidth().clickable { onOpen(p.port) }.padding(horizontal = 14.dp, vertical = 10.dp).semantics(mergeDescendants = true) {}.testTag("web-port"),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Icon(Glyph.globe, contentDescription = null, tint = Palette.accent, modifier = Modifier.size(20.dp))
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(":" + p.port, color = Palette.primary, fontSize = 16.sp, fontFamily = FontFamily.Monospace)
                                // Who is behind it, whether only the computer itself can see it, and since when.
                                val parts = listOfNotNull(p.process.takeIf { it.isNotEmpty() }, if (p.isLoopback) stringResource(R.string.web_only_computer) else null,
                                    p.since.takeIf { it > 0 }?.let { relativeTime(it) })
                                if (parts.isNotEmpty()) Text(parts.joinToString(" · "), color = Palette.secondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Icon(Glyph.chevronRight, contentDescription = null, tint = Palette.tertiary, modifier = Modifier.size(13.dp))
                        }
                    }
                }
                item {
                    Box(Modifier.height(18.dp))
                    Box(Modifier.padding(horizontal = 12.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Palette.surface)) {
                        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Box(Modifier.weight(1f)) {
                                if (typed.isEmpty()) Text(stringResource(R.string.web_port_field), color = Palette.tertiary, fontSize = 15.sp)
                                BasicTextField(typed, { typed = it.filter(Char::isDigit).take(5) }, singleLine = true, textStyle = TextStyle(color = Palette.primary, fontSize = 15.sp, fontFamily = FontFamily.Monospace),
                                    cursorBrush = SolidColor(Palette.accent), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
                                    keyboardActions = KeyboardActions(onGo = { openTyped() }), modifier = Modifier.fillMaxWidth().testTag("web-port-typed"))
                            }
                            val ready = typed.toIntOrNull()?.let { it in 1..65535 } == true
                            Text(stringResource(R.string.web_open), color = Palette.accent, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.alpha(if (ready) 1f else 0.4f).clip(RoundedCornerShape(8.dp)).then(if (ready) Modifier.clickable { openTyped() } else Modifier).testTag("web-port-open"))
                        }
                    }
                }
            }
        }
    }
}

/**
 * The page itself (the iOS app's WebPreviewPage): a bar with the way back
 * through the page's own history, where it is, reload, a picture of it for
 * the conversation, and close; the page; and a line saying how the pipe stands.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun WebPreviewScreen(ui: WebPreviewUi, onReconnect: () -> Unit, onRetarget: (port: Int, path: String) -> Unit, onOpenBrowser: (String) -> Unit,
                     onShot: ((jpeg: ByteArray, port: Int) -> Unit)?, onClose: () -> Unit) {
    val context = LocalContext.current
    var address by remember { mutableStateOf("") }
    var canGoBack by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var shot by remember { mutableStateOf(false) }
    val external = address.isNotEmpty() && !WebPreview.isLocal(address)
    val state = remember { mutableStateOf(ui) }.also { it.value = ui }

    val web = remember {
        WebView(context).apply {
            settings.javaScriptEnabled = true          // a development site is an app: without scripts most show nothing
            settings.domStorageEnabled = true
            settings.setSupportMultipleWindows(false)  // a link that asks for a new window opens here
            webViewClient = object : WebViewClient() {
                /** Links back to the computer keep riding the pipe; a link to another of its ports re-aims the preview; the rest of the web loads here like any page. */
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val url = request.url.toString()
                    if (!WebPreview.isLocal(url)) return false
                    val now = state.value
                    val wanted = WebPreview.port(url)
                    val local = now.localPort
                    if (local != null && request.url.host == "127.0.0.1" && wanted == local) return false   // already this phone's end of the pipe
                    if (wanted == now.port && local != null) view.loadUrl(WebPreview.localAddress(local, WebPreview.path(url)))   // the page named the computer's port
                    else onRetarget(wanted, WebPreview.path(url))
                    return true
                }
                override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) { address = url.orEmpty(); canGoBack = view.canGoBack() }
                override fun onPageFinished(view: WebView, url: String?) { address = url.orEmpty(); canGoBack = view.canGoBack() }
                override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) { loadError = null }
                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                    if (request.isForMainFrame) loadError = error.description?.toString().orEmpty()
                }
                /** A development server's own certificate is taken only at the pipe's end on this phone; everywhere else the check stays as strict as it is. */
                @SuppressLint("WebViewClientOnReceivedSslError")
                override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
                    if (WebPreview.isLocal(error.url.orEmpty())) handler.proceed() else handler.cancel()
                }
            }
        }
    }
    DisposableEffect(web) { onDispose { web.stopLoading(); web.destroy() } }
    // The pipe came up (or came up again, somewhere else): the page is asked for through it — once the WebView
    // holds the pipe's word. Asked for sooner, the page's first request would arrive without it and be refused.
    LaunchedEffect(ui.phase, ui.port, ui.path) {
        val up = ui.phase as? WebPreviewUi.Phase.Up ?: return@LaunchedEffect
        val cookies = CookieManager.getInstance()
        cookies.setAcceptCookie(true)
        var pending = 2
        for (host in listOf("http://127.0.0.1", "http://localhost")) cookies.setCookie(host, PreviewGate.cookie(up.token)) {
            if (--pending == 0) web.loadUrl(WebPreview.localAddress(up.localPort, ui.path))
        }
    }

    Column(Modifier.fillMaxSize().background(Palette.bg).safeDrawingPadding().testTag("web-page")) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            WebKey(Glyph.chevronLeft, stringResource(R.string.web_back), "web-back", enabled = canGoBack) { web.goBack() }
            Text(if (external) runCatching { java.net.URI(address).host }.getOrNull() ?: address else "localhost:${ui.port}", color = Palette.primary, fontSize = 15.sp,
                fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.MiddleEllipsis, textAlign = TextAlign.Center, modifier = Modifier.weight(1f).testTag("web-address"))
            // Somewhere else on the web, a link the page sent us to: the phone's own browser is one tap away.
            if (external) WebKey(Glyph.arrowUpRight, stringResource(R.string.web_open_browser), "web-open-browser") { onOpenBrowser(address) }
            WebKey(Glyph.reload, stringResource(R.string.web_reload), "web-reload") { loadError = null; web.reload() }
            if (onShot != null) WebKey(if (shot) Glyph.check else Glyph.camera, stringResource(R.string.web_shot), "web-shot", enabled = ui.localPort != null && !shot) {
                picture(web)?.let { shot = true; onShot(it, ui.port) }
            }
            WebKey(Glyph.xSmall, stringResource(R.string.web_close), "web-close", onClick = onClose)
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.hairline))
        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            AndroidView({ web }, Modifier.fillMaxSize().testTag("web-view"))
            val phase = ui.phase
            when {
                phase == WebPreviewUi.Phase.Connecting -> Notice { CircularProgressIndicator(color = Palette.secondary, trackColor = Palette.hairline, strokeWidth = 1.6.dp, modifier = Modifier.size(20.dp)); Text(stringResource(R.string.web_connecting), color = Palette.secondary, fontSize = 14.sp) }
                phase is WebPreviewUi.Phase.Down && phase.why != WebPreviewUi.Why.Closed -> Notice {
                    Text(if (phase.why == WebPreviewUi.Why.ForwardRefused) stringResource(R.string.web_forward_refused) else phase.detail.ifEmpty { stringResource(R.string.web_load_failed) },
                        color = Palette.primary, fontSize = 14.sp, lineHeight = 20.sp, textAlign = TextAlign.Center, modifier = Modifier.testTag("web-down"))
                    Text(stringResource(R.string.web_retry), color = Palette.accent, fontSize = 15.sp, modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onReconnect).padding(8.dp).testTag("web-retry"))
                }
                loadError != null -> Notice {
                    Text(stringResource(R.string.web_load_failed), color = Palette.primary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("web-load-failed"))
                    Text(loadError.orEmpty(), color = Palette.secondary, fontSize = 12.sp, textAlign = TextAlign.Center)
                    Text(stringResource(R.string.web_retry), color = Palette.accent, fontSize = 15.sp, modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { loadError = null; web.reload() }.padding(8.dp).testTag("web-load-retry"))
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.hairline))
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp).testTag("web-status"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            when (val phase = ui.phase) {
                WebPreviewUi.Phase.Connecting -> Text(stringResource(R.string.web_connecting), color = Palette.secondary, fontSize = 12.sp)
                is WebPreviewUi.Phase.Up -> {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(Palette.green))
                    // The port on the phone is said only when it is not the computer's own.
                    Text(stringResource(R.string.web_tunnel_on, ui.port) + if (phase.localPort != ui.port) " · :${phase.localPort}" else "", color = Palette.secondary, fontSize = 12.sp, modifier = Modifier.testTag("web-up"))
                }
                WebPreviewUi.Phase.Paused -> Text(stringResource(R.string.web_paused), color = Palette.secondary, fontSize = 12.sp)
                is WebPreviewUi.Phase.Down -> {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(Palette.red))
                    Text(stringResource(R.string.web_tunnel_off), color = Palette.secondary, fontSize = 12.sp, modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = onReconnect).testTag("web-reconnect"))
                }
            }
        }
    }
}

@Composable
private fun Notice(content: @Composable () -> Unit) =
    Column(Modifier.padding(24.dp).clip(RoundedCornerShape(14.dp)).background(Palette.surface).padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)) { content() }

@Composable
private fun WebKey(glyph: ImageVector, label: String, tag: String, enabled: Boolean = true, onClick: () -> Unit) =
    Box(Modifier.size(38.dp).clip(CircleShape).alpha(if (enabled) 1f else 0.35f).then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier)
        .semantics { contentDescription = label }.testTag(tag), contentAlignment = Alignment.Center) {
        Icon(glyph, contentDescription = null, tint = Palette.primary, modifier = Modifier.size(20.dp))
    }

/** The page as it is drawn now, as a JPEG: what the agent is shown when the person says "it looks like this". */
private fun picture(web: WebView): ByteArray? {
    if (web.width <= 0 || web.height <= 0) return null
    return runCatching {
        val bitmap = Bitmap.createBitmap(web.width, web.height, Bitmap.Config.ARGB_8888)
        web.draw(Canvas(bitmap))
        ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
    }.getOrNull()
}
